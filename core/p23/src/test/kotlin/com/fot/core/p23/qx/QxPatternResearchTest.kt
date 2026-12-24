package com.fot.core.p23.qx

import com.fot.core.autonomous.stats.TrialMarket
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeSubject
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale
import java.util.Random

class QxPatternResearchTest {
    @get:Rule val tmp = TemporaryFolder()
    private val catalog by lazy { FileDatasetCatalog(tmp.newFolder("catalog")) }
    private val registry by lazy { TrialRegistry(File(tmp.root, "trials.jsonl")) { 1L } }
    private val memory by lazy { ResearchMemoryStore(null) { start + 20_000 * step } }
    private val ledger by lazy { KnowledgeLedger(memory) { start + 20_000 * step } }
    private val step = 3_600_000L
    private val start = 1_600_000_000_000L - 1_600_000_000_000L % step

    /** Random test prices, stored with the metadata of imported exchange data. */
    private fun import(name: String, bars: Int, frame: Timeframe = Timeframe.H1): String {
        val random = Random(name.hashCode().toLong())
        var price = 1_000.0
        val rows = List(bars) { i ->
            val open = price
            var high = price
            var low = price
            repeat(12) { price += 0.4 * random.nextGaussian(); high = maxOf(high, price); low = minOf(low, price) }
            "${start + i * frame.minutes * 60_000L}," + listOf(open, high, low, price, 100.0 + random.nextInt(100)).joinToString(",") { "%.6f".format(Locale.ROOT, it) }
        }
        val request = CsvImportRequest(instrument = name, assetClass = AssetClass.CRYPTO, venue = "T", source = "test", licence = DatasetLicence.PUBLIC_TERMS, timeframe = frame,
            volumeSemantics = DatasetVolumeSemantics.EXCHANGE, isSynthetic = false, instrumentType = InstrumentType.SPOT)
        return (CsvDatasetImporter(catalog).import(("timestamp,open,high,low,close,volume\n" + rows.joinToString("\n")).byteInputStream(), request) as ImportResult.Success).manifest.datasetId
    }

    private fun research(limit: (String) -> Long? = { Long.MAX_VALUE }) = QxPatternResearch(catalog, registry, limit)
    private fun tried(name: String, bars: Int) = registry.count(TrialRegistry.ANY, QxPatternResearch.HYPOTHESIS, TrialMarket(name, "1H", start, start + (bars - 1) * step)).trials

    @Test fun oneMarketIsCountedAndItsAnswerIsStored() {
        val id = import("A", 6_000)
        assertEquals(1, research().markets(id))
        val done = research().run(id, 24) as QxPatternResearch.Result.Done
        assertEquals(done.study.tested.size, done.trials!!.trials)
        assertTrue(done.study.tested.size > 10)
        assertEquals("the same test again tries nothing new", done.trials!!.trials, (research().run(id, 24) as QxPatternResearch.Result.Done).trials!!.trials)
        val more = research().run(id, 48) as QxPatternResearch.Result.Done
        assertEquals("only patterns that depend on the size are new", done.trials!!.trials + more.study.tested.count { it.kind.sized }, more.trials!!.trials)

        assertEquals(1 + done.study.held.size, research().remember(done, ledger, memory))
        assertEquals("nothing twice", 0, research().remember(done, ledger, memory))
        val answer = memory.all().first { it.strategyVersion == "pattern:named" }
        assertEquals("A", answer.symbol)
        assertEquals(done.study.held.isEmpty(), answer.category == ResearchMemoryCategory.REJECTED_HYPOTHESIS && answer.subject == KnowledgeSubject.NEGATIVE)

        val case = done.study.results.first().last
        val drawing = QxPatternResearch.drawing(done.study.markets.single(), case.event, 5L)
        assertEquals(DrawingTool.PATH, drawing.tool)
        assertEquals("the same case has the same name", drawing.id, QxPatternResearch.drawing(done.study.markets.single(), case.event, 9L).id)
    }

    @Test fun allMarketsOfOneKindAreTestedTogetherAndEveryOneIsCounted() {
        val id = import("A", 6_000)
        import("B", 6_000)
        import("C", 5_000)
        import("SHORT", 1_500)
        import("OTHER", 6_000, Timeframe.M15)
        assertEquals("the short one is only seen when it is read", 4, research().markets(id))
        val alone = (research().run(id, 24) as QxPatternResearch.Result.Done).study
        val done = research().run(id, 24, all = true) as QxPatternResearch.Result.Done
        assertEquals("the chosen one is the first", listOf("A", "B", "C"), done.study.markets.map { it.symbol })
        assertTrue(done.study.tested.size >= alone.tested.size)
        assertEquals("a test of its own on the prices of A", alone.tested.size + done.study.tested.size, tried("A", 6_000))
        assertEquals(done.study.tested.size, tried("B", 6_000))
        assertEquals(done.study.tested.size, tried("C", 5_000))
        assertEquals(0, tried("SHORT", 1_500))
        assertTrue(QxPatternResearch.answer(done.study).contains("in 3 markets together"))

        research().remember(done, ledger, memory)
        val answer = memory.all().single { it.strategyVersion == "pattern:named" }
        assertEquals("it is about no single market", "", answer.symbol)
        val all = done.study.tested.first { it.markets.size == 3 }
        assertTrue(QxPatternResearch.details(all).any { (name, value) -> name == "Same direction in" && value.endsWith("of 3 markets") })
    }

    @Test fun reservedBarsOfOneMarketAreNotReadInAnyOfThem() {
        val id = import("A", 6_000)
        val other = import("B", 6_000)
        val limit = start + 5_000 * step
        val limits: (String) -> Long? = { if (it == other) limit else Long.MAX_VALUE }
        val together = research(limits).run(id, 24, all = true) as QxPatternResearch.Result.Done
        assertEquals(listOf(limit - step, limit - step), together.study.markets.map { it.candles.last().openTimeEpochMs })
        val alone = research(limits).run(id, 24) as QxPatternResearch.Result.Done
        assertEquals(start + 5_999 * step, alone.study.markets.single().candles.last().openTimeEpochMs)
    }

    @Test fun aStudyThatCannotRunSaysWhyAndCountsNothing() {
        val short = import("SHORT", 1_500)
        import("A", 6_000)
        fun reason(r: QxPatternResearch.Result) = (r as QxPatternResearch.Result.Unavailable).reason
        assertTrue(reason(research().run(short, 24)).contains("1500 may be read"))
        assertTrue("other markets do not replace the chosen one", reason(research().run(short, 24, all = true)).contains("1500 may be read"))
        assertTrue(reason(research { null }.run(short, 24)).contains("Cannot verify"))
        assertTrue(reason(research().run("missing", 24)).contains("not in the catalog"))
        assertEquals(0, tried("A", 6_000))
        val stopped = runCatching { research().run(short, 24, all = true) { true } }
        assertTrue(stopped.exceptionOrNull() is InterruptedException)
        assertNull(memory.all().firstOrNull())
    }
}
