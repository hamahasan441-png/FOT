package com.fot.core.p23

import com.fot.core.model.AssetClass
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.quant.AggressorSide
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.QuantTimeframe
import com.fot.core.p23.quant.replay.BigTradeSink
import com.fot.core.p23.quant.replay.CapabilityGate
import com.fot.core.p23.quant.replay.CatalogEventSource
import com.fot.core.p23.quant.replay.EngineSink
import com.fot.core.p23.quant.replay.EventReplayer
import com.fot.core.p23.quant.replay.FootprintSink
import com.fot.core.p23.quant.replay.ListEventSource
import com.fot.core.p23.quant.replay.LiquiditySink
import com.fot.core.p23.quant.replay.ProfileSink
import com.fot.core.p23.quant.replay.ReplayBook
import com.fot.core.p23.quant.replay.ReplayCapabilities
import com.fot.core.p23.quant.replay.ReplayEngine
import com.fot.core.p23.quant.replay.ReplayEngineConfig
import com.fot.core.p23.quant.replay.ReplayError
import com.fot.core.p23.quant.replay.ReplayEvent
import com.fot.core.p23.quant.replay.ReplayEventSource
import com.fot.core.p23.quant.replay.ReplayIdentity
import com.fot.core.p23.quant.replay.ReplayLayerQuality
import com.fot.core.p23.quant.replay.ReplayQuote
import com.fot.core.p23.quant.replay.ReplayState
import com.fot.core.p23.quant.replay.ReplayTrade
import com.fot.core.p23.quant.replay.SinkSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.math.BigDecimal
import java.nio.file.Files
import java.util.Locale
import java.util.Random

/** V5 H03: tick and trade-level historical replay into the order-flow engines. */
class EventReplayTest {
    private val t0 = 1_767_225_600_000L
    private val now = 1_797_292_900_000L
    private val identity = ReplayIdentity("BTCUSD", "test-venue", "test-provider", "ds-test", isSynthetic = true, licenceLabel = "test")
    private val config = ReplayEngineConfig(tickSize = BigDecimal("0.5"), timeframe = QuantTimeframe.M1, marketType = QuantMarketType.CRYPTO)

    private fun trades(n: Int, withSide: Boolean = true, seed: Long = 11, zeroEvery: Int = 0): List<ReplayEvent> {
        val r = Random(seed)
        var p = 50_000.0
        return List(n) { i ->
            p = maxOf(1.0, p + (r.nextInt(9) - 4) * 0.5)
            val size = if (zeroEvery > 0 && i % zeroEvery == 0) 0.0 else (1 + r.nextInt(20)) * if (r.nextInt(50) == 0) 40.0 else 0.05
            // Several events share a timestamp: ordering falls back to sequence.
            ReplayTrade(t0 + (i / 3) * 400L, i.toLong(), "e$i", p, size, if (withSide) (if (r.nextBoolean()) AggressorSide.BUY else AggressorSide.SELL) else null)
        }
    }

    private fun quotes(n: Int, seed: Long = 5): List<ReplayEvent> {
        val r = Random(seed)
        var mid = 1.1
        return List(n) { i -> mid += (r.nextInt(7) - 3) * 0.00001; ReplayQuote(t0 + i * 250L, i.toLong(), "q$i", mid - 0.00005, mid + 0.00005) }
    }

    private fun books(n: Int): List<ReplayEvent> = List(n) { i ->
        val mid = 100.0 + (i % 7) * 0.5
        ReplayBook(t0 + i * 1_000L, i.toLong(), "b$i", bids = (1..5).map { mid - it * 0.5 to (10.0 + (i + it) % 9) }, asks = (1..5).map { mid + it * 0.5 to (12.0 + (i * it) % 7) },
            bookSequence = if (i == n / 2) 1L else (i + 10).toLong())
    }

    private fun sinks(source: ReplayEventSource): List<EngineSink<*>> = listOf(
        FootprintSink(source.identity, source.capabilities, config), BigTradeSink(source.identity, config), ProfileSink(source.identity, config), LiquiditySink(source.identity, config),
    )

    private fun outputs(r: EventReplayer, sinks: List<EngineSink<*>>): List<Any?> = sinks.map { r.output(it).value }

    // ---------------------------------------------------------------- parity

    @Test
    fun eventByEventReplayEqualsBatchProcessingForEveryEngine() {
        val events = trades(3_000) + books(40).map { it as ReplayBook }.map { it.copy(timestampMs = it.timestampMs + 7) }
        val source = ListEventSource(events, identity)
        val s = sinks(source)
        val replayer = EventReplayer(source, s, checkpointEvery = 97)
        // An irregular path: steps, play/advance, pause, seeks back and forth, then to the end.
        replayer.step(10); replayer.play(); replayer.advance(5_000); replayer.pause(); replayer.seek(t0 + 100_000); replayer.step(333)
        replayer.seekToPosition(50); replayer.setSpeed(8.0); replayer.play(); replayer.advance(60_000); replayer.seekToPosition(source.size)
        assertEquals(ReplayState.ENDED, replayer.state)
        val all = (0 until source.size).map { source[it] }
        val caps = source.capabilities
        assertEquals(FootprintSink.batch(identity, caps, config, all), replayer.output(s[0] as FootprintSink).value)
        assertEquals(BigTradeSink.batch(identity, config, all), replayer.output(s[1] as BigTradeSink).value)
        assertEquals(ProfileSink.batch(identity, config, all), replayer.output(s[2] as ProfileSink).value)
        assertEquals(LiquiditySink.batch(identity, config, all), replayer.output(s[3] as LiquiditySink).value)
        assertTrue(replayer.decisions().map { it.quality }.all { it == ReplayLayerQuality.GENUINE })
        assertTrue(replayer.output(s[3] as LiquiditySink).value!!.warnings.any { it.contains("sequence reset") })
    }

    @Test
    fun quoteOnlyParityAndInferredSideParity() {
        val q = ListEventSource(quotes(4_000), identity)
        val qs = FootprintSink(q.identity, q.capabilities, config)
        EventReplayer(q, listOf(qs), checkpointEvery = 50).apply { step(1_234); seekToPosition(10); seekToPosition(q.size) }.let { r ->
            assertEquals(FootprintSink.batch(identity, q.capabilities, config, (0 until q.size).map(q::get)), r.output(qs).value)
        }
        val t = ListEventSource(trades(2_000, withSide = false), identity)
        val ts = listOf(FootprintSink(t.identity, t.capabilities, config), BigTradeSink(t.identity, config))
        val r = EventReplayer(t, ts, checkpointEvery = 64).apply { step(900); seekToPosition(100); seekToPosition(t.size) }
        val all = (0 until t.size).map(t::get)
        assertEquals(FootprintSink.batch(identity, t.capabilities, config, all), r.output(ts[0] as FootprintSink).value)
        assertEquals(BigTradeSink.batch(identity, config, all), r.output(ts[1] as BigTradeSink).value)
        assertEquals(ReplayLayerQuality.INFERRED, r.decisions()[0].quality)
        // Tick rule, never provider side: every footprint input trade is marked estimated.
        assertTrue(r.output(ts[0] as FootprintSink).value!!.bars.isNotEmpty())
    }

    // ---------------------------------------------------------------- seek ≡ play

    @Test
    fun seekingToAnyTimeYieldsTheSameStateAsPlayingToThatTime() {
        val source = ListEventSource(trades(2_500) + books(30), identity)
        val seeker = sinks(source)
        val sr = EventReplayer(source, seeker, checkpointEvery = 100)
        sr.buildCheckpoints()
        val r = Random(3)
        val targets = List(12) { t0 + r.nextInt(400_000).toLong() } + listOf(t0 - 1, t0, t0 + 10_000_000)
        for (target in targets) {
            sr.seek(target)
            val player = sinks(source)
            val pr = EventReplayer(source, player, checkpointEvery = 1_000_000)
            while (pr.position < source.size && source.timestampMs(pr.position) <= target) pr.step(1)
            assertEquals("position at $target", pr.position, sr.position)
            assertEquals("outputs at $target", outputs(pr, player), outputs(sr, seeker))
        }
        // Seek beyond the end lands on the end.
        sr.seek(Long.MAX_VALUE)
        assertEquals(source.size, sr.position)
        assertEquals(ReplayState.ENDED, sr.state)
    }

    @Test
    fun checkpointsStayBoundedAndSeekNeverReplaysFromTheStartOnceCovered() {
        val source = ListEventSource(trades(5_000), identity)
        val counting = CountingSink()
        val r = EventReplayer(source, listOf(counting), checkpointEvery = 10, maxCheckpoints = 8)
        r.buildCheckpoints()
        assertTrue("checkpoints ${r.checkpointCount}", r.checkpointCount <= 8)
        assertTrue(r.checkpointInterval > 10)
        counting.accepted = 0
        r.seekToPosition(4_900)
        assertTrue("replayed ${counting.accepted} events for a seek", counting.accepted <= r.checkpointInterval)
        counting.accepted = 0
        r.seekToPosition(1_234)
        assertTrue("replayed ${counting.accepted} events for a backward seek", counting.accepted <= r.checkpointInterval)
        assertEquals(1_234, counting.count)
    }

    // ---------------------------------------------------------------- gating

    @Test
    fun capabilityGatingTableCoversEveryCombinationAndNeverGivesGenuineFootprintWithoutSide() {
        var combos = 0
        for (bits in 0 until 64) {
            val c = ReplayCapabilities(bits and 1 != 0, bits and 2 != 0, bits and 4 != 0, bits and 8 != 0, bits and 16 != 0, bits and 32 != 0)
            combos++
            val fp = CapabilityGate.decide(ReplayEngine.FOOTPRINT, c).quality
            val expectedFp = when {
                c.hasTrades && c.tradesHaveSize && c.tradesHaveSide -> ReplayLayerQuality.GENUINE
                c.hasTrades && c.tradesHaveSize -> ReplayLayerQuality.INFERRED
                c.hasQuotes -> ReplayLayerQuality.APPROXIMATED
                else -> ReplayLayerQuality.UNAVAILABLE
            }
            assertEquals("footprint $c", expectedFp, fp)
            if (!c.tradesHaveSide) assertNotEquals("footprint GENUINE without side: $c", ReplayLayerQuality.GENUINE, fp)
            val bt = CapabilityGate.decide(ReplayEngine.BIG_TRADE, c)
            assertEquals(if (c.hasTrades && c.tradesHaveSize) (if (c.tradesHaveSide) ReplayLayerQuality.GENUINE else ReplayLayerQuality.INFERRED) else ReplayLayerQuality.UNAVAILABLE, bt.quality)
            if (bt.quality == ReplayLayerQuality.UNAVAILABLE) assertEquals("No trade sizes in this dataset.", bt.reason)
            assertEquals(if (c.hasBookDepth) ReplayLayerQuality.GENUINE else ReplayLayerQuality.UNAVAILABLE, CapabilityGate.decide(ReplayEngine.LIQUIDITY_HEAT, c).quality)
            assertEquals(if (c.hasTrades && c.tradesHaveSize) ReplayLayerQuality.GENUINE else ReplayLayerQuality.UNAVAILABLE, CapabilityGate.decide(ReplayEngine.PROFILE, c).quality)
            ReplayEngine.values().forEach { assertTrue(CapabilityGate.decide(it, c).reason.isNotBlank()) }
        }
        assertEquals(64, combos)
    }

    @Test
    fun aQuoteOnlyFxCatalogDatasetReplaysWithApproximatedFootprintAndNoBigTrades() {
        val dir = Files.createTempDirectory("fot-h03-").toFile()
        val csv = File(dir, "eurusd_quotes.csv")
        csv.writeText(buildString {
            append("timestamp,bid,ask\n")
            (quotes(3_000)).forEach { val q = it as ReplayQuote; append("${q.timestampMs},${q.bid},${q.ask}\n") }
        })
        val catalog = FileDatasetCatalog(File(dir, "catalog")) { now }
        val imported = CsvDatasetImporter(catalog) { now }.importFile(csv, CsvImportRequest("EURUSD", AssetClass.FX, "synthetic", "fot-h03-fixture", DatasetLicence.PUBLIC_TERMS, timeframe = null, isSynthetic = true))
        assertTrue("import: $imported", imported is ImportResult.Success)
        val manifest = (imported as ImportResult.Success).manifest
        val source = CatalogEventSource.of(manifest, catalog.records(manifest.datasetId)!!).getOrThrow()
        assertFalse(source.capabilities.hasTrades)
        assertTrue(source.capabilities.hasQuotes)
        val fx = config.copy(tickSize = BigDecimal("0.00001"), marketType = QuantMarketType.FOREX)
        val fp = FootprintSink(source.identity, source.capabilities, fx)
        val bt = BigTradeSink(source.identity, fx)
        val pr = ProfileSink(source.identity, fx)
        val r = EventReplayer(source, listOf(fp, bt, pr), checkpointEvery = 500)
        r.play(); r.advance(60_000); r.pause(); r.seek(source.timestampMs(source.size - 1))
        val fpOut = r.output(fp)
        assertEquals(ReplayLayerQuality.APPROXIMATED, fpOut.decision.quality)
        assertTrue(fpOut.value!!.approximationUsed)
        assertTrue(fpOut.value!!.bars.isNotEmpty())
        val btOut = r.output(bt)
        assertEquals(ReplayLayerQuality.UNAVAILABLE, btOut.decision.quality)
        assertEquals("No trade sizes in this dataset.", btOut.decision.reason)
        assertNull(btOut.value)
        assertEquals(ReplayLayerQuality.UNAVAILABLE, r.output(pr).decision.quality)
        assertEquals("${manifest.datasetId}#0", source[0].eventId)
        // A bar-level dataset is not an event source.
        val bars = CsvDatasetImporter(catalog) { now }.importFile(ResearchProtocolTestResources.barsCsv(dir), CsvImportRequest("EURUSD", AssetClass.FX, "synthetic", "bars", DatasetLicence.PUBLIC_TERMS, timeframe = com.fot.core.model.Timeframe.H1, isSynthetic = true))
        val bm = (bars as ImportResult.Success).manifest
        assertTrue(CatalogEventSource.of(bm, catalog.records(bm.datasetId)!!).exceptionOrNull()!!.message!!.startsWith(CatalogEventSource.NOT_EVENT_LEVEL))
    }

    // ---------------------------------------------------------------- transport and failure behaviour

    @Test
    fun pausingFreezesEverythingAndSpeedScalesTheClock() {
        val source = ListEventSource(trades(3_000), identity)
        val s = sinks(source)
        val r = EventReplayer(source, s)
        assertEquals(0, r.advance(10_000)) // READY: nothing moves until play
        r.play()
        val a = r.advance(1_000)
        assertTrue(a > 0)
        r.pause()
        val frozen = r.position
        val before = outputs(r, s)
        repeat(5) { assertEquals(0, r.advance(60_000)) }
        assertEquals(frozen, r.position)
        assertEquals(before, outputs(r, s))
        // Speed change during play: 10× moves ~10× as far per wall millisecond.
        r.play()
        val p1 = r.position; r.advance(2_000); val slow = r.position - p1
        r.setSpeed(10.0)
        val p2 = r.position; r.advance(2_000); val fast = r.position - p2
        assertTrue("slow $slow fast $fast", fast >= slow * 8)
    }

    @Test
    fun aThrowingEngineStopsOnlyItsOwnSink() {
        val source = ListEventSource(trades(500), identity)
        val bad = object : EngineSink<Int> {
            var n = 0
            override val engine = ReplayEngine.BIG_TRADE
            override fun accept(event: ReplayEvent) { if (++n == 100) error("boom") }
            override fun snapshot(): SinkSnapshot = object : SinkSnapshot {}
            override fun restore(snapshot: SinkSnapshot) = Unit
            override fun output(): Int = n
        }
        val profile = ProfileSink(source.identity, config)
        val r = EventReplayer(source, listOf(bad, profile))
        r.seekToPosition(source.size)
        assertEquals(ReplayState.ENDED, r.state)
        val d = r.output(bad).decision
        assertEquals(ReplayLayerQuality.UNAVAILABLE, d.quality)
        assertTrue(d.reason, d.reason.contains("boom"))
        assertEquals(ProfileSink.batch(identity, config, (0 until source.size).map(source::get)), r.output(profile).value)
    }

    @Test
    fun outOfOrderAndCorruptEventsStopReplayWithATypedErrorAtThatPosition() {
        val good = trades(50)
        val unordered = object : ReplayEventSource {
            override val size = 50
            override val identity = this@EventReplayTest.identity
            override val capabilities = ListEventSource.capabilitiesOf(good)
            override fun timestampMs(index: Int) = if (index == 30) t0 - 5 else good[index].timestampMs
            override fun get(index: Int): ReplayEvent = (good[index] as ReplayTrade).copy(timestampMs = timestampMs(index))
        }
        val r = EventReplayer(unordered, listOf(ProfileSink(identity, config)))
        r.step(100)
        assertEquals(ReplayState.ERROR, r.state)
        assertEquals(30, r.position)
        assertTrue(r.error is ReplayError.OutOfOrder)
        assertEquals(30, r.error!!.position)

        val corrupt = ListEventSource(good.mapIndexed { i, e -> if (i == 12) (e as ReplayTrade).copy(price = Double.NaN) else e }, identity)
        val r2 = EventReplayer(corrupt, listOf(ProfileSink(identity, config)))
        r2.seekToPosition(corrupt.size)
        assertTrue(r2.error is ReplayError.Corrupt)
        assertEquals(12, r2.position)
        // Seeking back before the corrupt event clears the stop; nothing past it is ever applied.
        r2.seekToPosition(5)
        assertNull(r2.error)
        assertEquals(5, r2.position)
    }

    @Test
    fun equalTimestampsOrderBySequenceThenIdZeroSizesAreSkippedAndMixedKindsCoexist() {
        val a = ReplayTrade(t0, 2, "b", 100.0, 1.0, AggressorSide.BUY)
        val b = ReplayTrade(t0, 1, "z", 100.5, 1.0, AggressorSide.SELL)
        val c = ReplayTrade(t0, 1, "a", 101.0, 1.0, AggressorSide.BUY)
        val src = ListEventSource(listOf(a, b, c, ReplayQuote(t0, 0, "q", 99.5, 100.5)), identity)
        assertEquals(listOf("q", "a", "z", "b"), (0 until src.size).map { src[it].eventId })

        val zeros = ListEventSource(trades(300, zeroEvery = 10), identity)
        val fp = FootprintSink(zeros.identity, zeros.capabilities, config)
        val r = EventReplayer(zeros, listOf(fp))
        r.seekToPosition(zeros.size)
        assertEquals(30, fp.zeroOrMissingSizeTrades)
        assertEquals(270, fp.bufferedTrades)
        assertEquals(FootprintSink.batch(identity, zeros.capabilities, config, (0 until zeros.size).map(zeros::get)), r.output(fp).value)
    }

    // ---------------------------------------------------------------- benchmarks (opt-in, JVM)

    @Test
    fun benchmarkReplayThroughputAndSeek() {
        assumeTrue(System.getenv("FOT_BENCHMARK") == "1")
        val n = 1_000_000
        val src = GeneratedTradeSource(n, identity)
        val fp = FootprintSink(identity, src.capabilities, config.copy(expectedEvents = n))
        val pr = ProfileSink(identity, config)
        val r = EventReplayer(src, listOf(fp, pr), checkpointEvery = 10_000)
        val t = System.nanoTime()
        r.seekToPosition(n)
        val replayMs = (System.nanoTime() - t) / 1e6
        val t2 = System.nanoTime()
        r.output(fp); r.output(pr)
        val outMs = (System.nanoTime() - t2) / 1e6
        val replayRate = n / (replayMs / 1000)
        println("H03 throughput: footprint+profile replay $n events in ${"%.0f".format(Locale.ROOT, replayMs)} ms = ${"%.0f".format(Locale.ROOT, replayRate)} events/s; final outputs ${"%.0f".format(Locale.ROOT, outMs)} ms; end to end ${"%.0f".format(Locale.ROOT, n / ((replayMs + outMs) / 1000))} events/s")
        assertTrue("replay rate $replayRate < 100k/s", replayRate >= 100_000)

        val big = GeneratedTradeSource(10_000_000, identity)
        val prBig = ProfileSink(identity, config)
        val rb = EventReplayer(big, listOf(prBig), checkpointEvery = 50_000, maxCheckpoints = 256)
        val ti = System.nanoTime(); rb.buildCheckpoints(); val indexMs = (System.nanoTime() - ti) / 1e6
        val rnd = Random(9)
        val seeks = List(20) {
            val target = big.timestampMs(rnd.nextInt(big.size))
            val ts = System.nanoTime(); rb.seek(target); (System.nanoTime() - ts) / 1e6
        }.sorted()
        println("H03 seek (10M events, profile sink, ${rb.checkpointCount} checkpoints every ${rb.checkpointInterval}): indexing pass ${"%.0f".format(Locale.ROOT, indexMs)} ms; seek median ${"%.1f".format(Locale.ROOT, seeks[10])} ms, max ${"%.1f".format(Locale.ROOT, seeks.last())} ms")
        assertTrue("seek max ${seeks.last()} ms > 500 ms", seeks.last() <= 500.0)
    }

    private class CountingSink : EngineSink<Int> {
        var count = 0
        var accepted = 0
        override val engine = ReplayEngine.PROFILE
        override fun accept(event: ReplayEvent) { count++; accepted++ }
        override fun snapshot(): SinkSnapshot = Snap(count)
        override fun restore(snapshot: SinkSnapshot) { count = (snapshot as Snap).n }
        override fun output(): Int = count
        data class Snap(val n: Int) : SinkSnapshot
    }

    /** A computed source (no per-event storage), for large benchmarks. */
    private class GeneratedTradeSource(override val size: Int, override val identity: ReplayIdentity) : ReplayEventSource {
        override val capabilities = ReplayCapabilities(hasTrades = true, tradesHaveSide = true, tradesHaveSize = true, hasQuotes = false, hasBookDepth = false, hasVolume = true)
        override fun timestampMs(index: Int): Long = 1_767_225_600_000L + index * 50L
        override fun get(index: Int): ReplayEvent {
            val h = (index.toLong() * 2_654_435_761L) and 0xffff
            val price = 50_000.0 + ((index / 200) % 400) * 0.5 + (h % 9) * 0.5
            return ReplayTrade(timestampMs(index), index.toLong(), "g$index", price, 0.05 * (1 + h % 20), if (h % 2 == 0L) AggressorSide.BUY else AggressorSide.SELL)
        }
    }
}

/** A small bar-level CSV to show that bar datasets are not event sources. */
internal object ResearchProtocolTestResources {
    fun barsCsv(dir: File): File = File(dir, "bars.csv").apply {
        writeText(buildString {
            append("timestamp,open,high,low,close,volume\n")
            for (i in 0 until 10) append("${1_704_067_200_000L + i * 3_600_000L},1.1,1.101,1.099,1.1005,100\n")
        })
    }
}
