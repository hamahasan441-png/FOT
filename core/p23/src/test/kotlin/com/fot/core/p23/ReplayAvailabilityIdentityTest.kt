package com.fot.core.p23

import com.fot.core.model.AssetClass
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.quant.AggressorSide
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.QuantTimeframe
import com.fot.core.p23.quant.replay.AvailabilityOrderedSource
import com.fot.core.p23.quant.replay.CatalogEventSource
import com.fot.core.p23.quant.replay.EngineSink
import com.fot.core.p23.quant.replay.EventReplayer
import com.fot.core.p23.quant.replay.ListEventSource
import com.fot.core.p23.quant.replay.ProfileSink
import com.fot.core.p23.quant.replay.ReplayAvailabilityReport
import com.fot.core.p23.quant.replay.ReplayConversions
import com.fot.core.p23.quant.replay.ReplayEngine
import com.fot.core.p23.quant.replay.ReplayEngineConfig
import com.fot.core.p23.quant.replay.ReplayError
import com.fot.core.p23.quant.replay.ReplayEvent
import com.fot.core.p23.quant.replay.ReplayIdentity
import com.fot.core.p23.quant.replay.ReplayQuote
import com.fot.core.p23.quant.replay.ReplayState
import com.fot.core.p23.quant.replay.ReplayTrade
import com.fot.core.p23.quant.replay.SinkSnapshot
import com.fot.core.p23.quant.replay.UnknownAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.math.BigDecimal
import java.nio.file.Files

/** Phase 04: replay identity carries instrument type and source revision; replay respects availability time. */
class ReplayAvailabilityIdentityTest {
    private val t0 = 1_767_225_600_000L
    private val now = 1_797_292_900_000L
    private val identity = ReplayIdentity("GC", "COMEX", "test-provider", "ds-test", isSynthetic = false, licenceLabel = "test")
    private val config = ReplayEngineConfig(tickSize = BigDecimal("0.1"), timeframe = QuantTimeframe.M1, marketType = QuantMarketType.FOREX)

    private fun trade(offsetMs: Long, seq: Long, availability: Long? = null): ReplayTrade =
        ReplayTrade(t0 + offsetMs, seq, "e$seq", 2_650.0 + seq, 1.0, AggressorSide.BUY, availability)

    @Test
    fun catalogReplayIdentityCarriesInstrumentTypeAndSourceRevision() {
        val dir = Files.createTempDirectory("fot-p04-replay-").toFile()
        val csv = File(dir, "gc_trades.csv")
        csv.writeText("timestamp,price,size,side\n${t0},2650.0,2.0,buy\n${t0 + 1000},2650.5,1.0,sell\n")
        val catalog = FileDatasetCatalog(File(dir, "catalog")) { now }
        val imported = CsvDatasetImporter(catalog) { now }.importFile(
            csv,
            CsvImportRequest(
                instrument = "GC", assetClass = AssetClass.FX, venue = "COMEX", source = "file-import:gc_trades.csv",
                licence = DatasetLicence.PUBLIC_TERMS, timeframe = null, isSynthetic = false,
                instrumentType = InstrumentType.FUTURES, sourceRevision = "rev-2026-12-01",
            ),
        )
        assertTrue("import: $imported", imported is ImportResult.Success)
        val manifest = (imported as ImportResult.Success).manifest
        val source = CatalogEventSource.of(manifest, catalog.records(manifest.datasetId)!!).getOrThrow()
        assertEquals(InstrumentType.FUTURES, source.identity.instrumentType)
        assertEquals("rev-2026-12-01", source.identity.sourceRevision)
        assertEquals("COMEX", source.identity.venue)
        // Catalog rows carry no availability time yet: the field stays null, never a guessed time.
        assertNull(source[0].availableAtMs)
        val provenance = ReplayConversions.provenance(source.identity)
        assertTrue(provenance.notes.contains("Source revision: rev-2026-12-01."))
    }

    @Test
    fun provenanceHasNoRevisionNoteWhenIdentityHasNone() {
        val notes = ReplayConversions.provenance(identity).notes
        assertEquals(listOf("Historical replay of ds-test."), notes)
    }

    @Test
    fun asOfViewSkipsALateEventAndKeepsLaterEventsThatWereAvailable() {
        val events = listOf(
            trade(0, 0, availability = t0),
            trade(100, 1, availability = t0 + 5_000),
            trade(200, 2, availability = t0 + 250),
            trade(300, 3, availability = t0 + 300),
            trade(400, 4, availability = t0 + 400),
        )
        val source = ListEventSource(events, identity)
        val sink = RecordingSink()
        val view = EventReplayer(source, listOf(sink), asOfMs = t0 + 350)
        assertEquals(3, view.step(10))
        // Event 1 is withheld; events 2 and 3 were available and are not lost behind it.
        assertEquals(listOf("e0", "e2", "e3"), sink.ids)
        assertEquals(ReplayAvailabilityReport(applied = 3, withheldNotYetAvailable = 1), view.availability)
        // Event 4 is dated after the as-of time: the replay stops there, without an error.
        assertEquals(4, view.position)
        assertEquals(ReplayState.PAUSED, view.state)
        assertNull(view.error)
        assertEquals(0, view.step(10))
        // Availability equal to the as-of time is available.
        val inclusive = RecordingSink()
        EventReplayer(source, listOf(inclusive), asOfMs = t0 + 5_000).step(10)
        assertEquals(listOf("e0", "e1", "e2", "e3", "e4"), inclusive.ids)
        // Without an as-of time every event applies and nothing is reported as withheld.
        val full = EventReplayer(source, listOf(RecordingSink()))
        assertEquals(5, full.step(10))
        assertEquals(ReplayState.ENDED, full.state)
        assertEquals(ReplayAvailabilityReport(applied = 5), full.availability)
    }

    @Test
    fun unknownAvailabilityIsWithheldUnlessTheCallerAssumesTheEventTime() {
        val events = listOf(trade(0, 0), trade(100, 1, availability = t0 + 100), trade(200, 2))
        val source = ListEventSource(events, identity)
        val strict = RecordingSink()
        val s = EventReplayer(source, listOf(strict), asOfMs = t0 + 1_000)
        s.step(10)
        assertEquals(listOf("e1"), strict.ids)
        assertEquals(2, s.availability.withheldUnknown)
        val assumed = RecordingSink()
        val a = EventReplayer(source, listOf(assumed), asOfMs = t0 + 100, unknownAvailability = UnknownAvailability.ASSUME_EVENT_TIME)
        a.step(10)
        assertEquals(listOf("e0", "e1"), assumed.ids)
        assertEquals(1, a.availability.assumedEventTime)
    }

    @Test
    fun seekingBackRestoresTheAvailabilityCounts() {
        val events = List(60) { i -> trade(i * 100L, i.toLong(), availability = t0 + i * 100L + if (i % 5 == 0) 1_000_000L else 0L) }
        val source = ListEventSource(events, identity)
        val r = EventReplayer(source, listOf(RecordingSink()), checkpointEvery = 7, asOfMs = t0 + 10_000)
        r.seekToPosition(23)
        val at23 = r.availability
        r.seekToPosition(60)
        r.seekToPosition(23)
        assertEquals(at23, r.availability)
        assertEquals(23, at23.applied + at23.withheld)
        assertEquals(5, at23.withheldNotYetAvailable)
    }

    @Test
    fun pointInTimeReplayDeliversEveryEventAtItsAvailabilityTime() {
        val rnd = java.util.Random(7)
        val events = List(400) { i ->
            val ts = i * 50L
            trade(ts, i.toLong(), availability = if (i % 11 == 0) null else t0 + ts + rnd.nextInt(3_000))
        }
        val source = ListEventSource(events, identity)
        for (policy in UnknownAvailability.entries) {
            val sink = RecordingSink()
            val r = EventReplayer.pointInTime(source, listOf(sink), policy, checkpointEvery = 16).getOrThrow()
            for (cut in listOf(0L, 700L, 4_000L, 9_999L, 21_000L, 30_000L, 5_000L)) {
                r.seek(t0 + cut)
                // Exactly the events an as-of view shows, and none that was available only later.
                val expected = RecordingSink()
                EventReplayer(source, listOf(expected), asOfMs = t0 + cut, unknownAvailability = policy).seekToPosition(source.size)
                assertEquals("$policy at $cut", expected.ids.toSet(), sink.ids.toSet())
                assertEquals(expected.ids.size, sink.ids.size)
                assertTrue(sink.events.all { (it.availableAtMs ?: it.timestampMs) <= t0 + cut })
            }
        }
        val bad = ListEventSource(listOf(trade(100, 0, availability = t0 + 50)), identity)
        assertTrue(EventReplayer.pointInTime(bad, emptyList()).isFailure)
    }

    @Test
    fun aLateQuoteNeverRewritesAClosedBar() {
        val minute = 60_000L
        fun q(offset: Long, seq: Long, mid: Double, available: Long) = ReplayQuote(t0 + offset, seq, "q$seq", mid - 0.1, mid + 0.1, t0 + available)
        val quotes = listOf(q(0, 0, 100.0, 0), q(30_000, 1, 900.0, 3 * minute), q(minute, 2, 101.0, minute), q(2 * minute, 3, 102.0, 2 * minute))
        val delivered = AvailabilityOrderedSource(ListEventSource(quotes, identity))
        val agg = com.fot.core.p23.quant.replay.QuoteBarAggregator(identity, QuantTimeframe.M1, 4)
        for (i in 0 until delivered.size) agg.add(delivered[i] as ReplayQuote)
        assertEquals(1, agg.lateQuotes)
        assertEquals(3, agg.bars().size)
        assertEquals(3, agg.bars().map { it.openTimeMs }.toSet().size)
        assertTrue(agg.bars().none { it.high > BigDecimal("200") })
    }

    /** Keeps what the replayer handed to it. */
    private class RecordingSink : EngineSink<List<String>> {
        val events = ArrayList<ReplayEvent>()
        val ids: List<String> get() = events.map { it.eventId }
        override val engine = ReplayEngine.PROFILE
        override fun accept(event: ReplayEvent) { events += event }
        override fun snapshot(): SinkSnapshot = Snap(events.toList())
        override fun restore(snapshot: SinkSnapshot) { events.clear(); events += (snapshot as Snap).events }
        override fun output(): List<String> = ids
        private data class Snap(val events: List<ReplayEvent>) : SinkSnapshot
    }

    @Test
    fun availabilityBeforeEventTimeIsACorruptEvent() {
        val events = listOf(trade(0, 0), trade(100, 1, availability = t0 + 50), trade(200, 2))
        val source = ListEventSource(events, identity)
        val replayer = EventReplayer(source, listOf(ProfileSink(source.identity, config)))
        replayer.seekToPosition(source.size)
        assertEquals(ReplayState.ERROR, replayer.state)
        assertEquals(1, replayer.position)
        val error = replayer.error
        assertTrue(error is ReplayError.Corrupt)
        assertTrue(error!!.message, error.message.contains("availability time"))
        // Seeking back before the bad event clears the stop, as with other corrupt events.
        replayer.seekToPosition(0)
        assertNull(replayer.error)
        assertEquals(0, replayer.position)
    }

    @Test
    fun availabilityAppliesToQuotesAndBooksToo() {
        val quote = ReplayQuote(t0, 0, "q0", 2_649.9, 2_650.1, availableAtMs = t0 + 500)
        val source = ListEventSource(listOf(quote), identity)
        val capped = EventReplayer(source, listOf(ProfileSink(source.identity, config)), asOfMs = t0 + 499)
        assertEquals(0, capped.step(1))
        assertEquals(1, capped.availability.withheldNotYetAvailable)
        val open = EventReplayer(source, listOf(ProfileSink(source.identity, config)), asOfMs = t0 + 500)
        assertEquals(1, open.step(1))
        assertEquals(ReplayState.ENDED, open.state)
    }
}
