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
import com.fot.core.p23.quant.replay.CatalogEventSource
import com.fot.core.p23.quant.replay.EventReplayer
import com.fot.core.p23.quant.replay.ListEventSource
import com.fot.core.p23.quant.replay.ProfileSink
import com.fot.core.p23.quant.replay.ReplayConversions
import com.fot.core.p23.quant.replay.ReplayEngineConfig
import com.fot.core.p23.quant.replay.ReplayError
import com.fot.core.p23.quant.replay.ReplayIdentity
import com.fot.core.p23.quant.replay.ReplayQuote
import com.fot.core.p23.quant.replay.ReplayState
import com.fot.core.p23.quant.replay.ReplayTrade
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
    fun asOfCapStopsBeforeAnEventThatIsNotYetAvailable() {
        val events = listOf(
            trade(0, 0, availability = null),
            trade(100, 1, availability = t0 + 150),
            trade(200, 2, availability = t0 + 250),
        )
        val source = ListEventSource(events, identity)
        val sink = { ProfileSink(source.identity, config) }

        val capped = EventReplayer(source, listOf(sink()), asOfMs = t0 + 120)
        assertEquals(1, capped.step(10))
        assertEquals(1, capped.position)
        assertEquals(ReplayState.PAUSED, capped.state)
        assertNull(capped.error)
        assertEquals(0, capped.step(10))
        capped.seek(t0 + 10_000)
        assertEquals(1, capped.position)
        assertNull(capped.error)

        // Availability equal to the cap is allowed (inclusive).
        val inclusive = EventReplayer(source, listOf(sink()), asOfMs = t0 + 150)
        assertEquals(2, inclusive.step(10))
        assertEquals(2, inclusive.position)

        // No cap: all events apply, exactly as before.
        val full = EventReplayer(source, listOf(sink()))
        assertEquals(3, full.step(10))
        assertEquals(ReplayState.ENDED, full.state)
    }

    @Test
    fun eventWithoutAvailabilityUsesItsEventTimeAgainstTheCap() {
        val events = listOf(trade(0, 0), trade(100, 1), trade(200, 2))
        val source = ListEventSource(events, identity)
        val replayer = EventReplayer(source, listOf(ProfileSink(source.identity, config)), asOfMs = t0 + 100)
        assertEquals(2, replayer.step(10))
        assertEquals(2, replayer.position)
        assertNull(replayer.error)
        assertEquals(0, replayer.step(10))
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
        assertEquals(0, capped.position)
        assertEquals(ReplayState.READY, capped.state)
        assertEquals(0, capped.step(1))
        assertEquals(1, source.size)
        val open = EventReplayer(source, listOf(ProfileSink(source.identity, config)), asOfMs = t0 + 500)
        assertEquals(1, open.step(1))
        assertEquals(ReplayState.ENDED, open.state)
    }
}
