package com.fot.core.p23.qx

import com.fot.core.autonomous.stats.TrialMarket
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.charts.drawing.DrawingValidator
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
import java.io.File
import java.util.Locale
import java.util.Random
import kotlin.math.exp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class QxShapeResearchTest {
    @get:Rule val tmp = TemporaryFolder()
    private val catalog by lazy { FileDatasetCatalog(tmp.newFolder("catalog")) }
    private val registry by lazy { TrialRegistry(File(tmp.root, "trials.jsonl")) { 1L } }
    private val memory by lazy { ResearchMemoryStore(null) { start + 20_000 * step } }
    private val ledger by lazy { KnowledgeLedger(memory) { start + 20_000 * step } }
    private val step = 3_600_000L
    private val start = 1_600_000_000_000L - 1_600_000_000_000L % step

    /** Made prices with the metadata of imported exchange data. A sharp shape of 24 bars comes back, and the price rises after it when [works]. */
    private fun import(name: String, bars: Int, works: Boolean = false): String {
        val random = Random(name.hashCode().toLong())
        val shape = DoubleArray(24) { i -> if (i < 12) 0.006 * (if (i % 4 < 2) 1 else -1) else 0.006 * (if (i % 6 < 3) -1 else 1) }
        val moves = ArrayList<Double>()
        while (moves.size < bars) {
            repeat(20 + random.nextInt(30)) { moves += 0.003 * random.nextGaussian() }
            shape.forEach { moves += it + 0.0005 * random.nextGaussian() }
            repeat(14) { moves += (if (works) 0.0015 else 0.0) + 0.003 * random.nextGaussian() }
        }
        var price = 1_000.0
        val rows = List(bars) { i ->
            val open = price
            price *= exp(moves[i])
            "${start + i * step}," + listOf(open, maxOf(open, price) * 1.0004, minOf(open, price) * 0.9996, price, 100.0).joinToString(",") { "%.6f".format(Locale.ROOT, it) }
        }
        val request = CsvImportRequest(instrument = name, assetClass = AssetClass.CRYPTO, venue = "T", source = "test", licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.H1,
            volumeSemantics = DatasetVolumeSemantics.EXCHANGE, isSynthetic = false, instrumentType = InstrumentType.SPOT)
        return (CsvDatasetImporter(catalog).import(("timestamp,open,high,low,close,volume\n" + rows.joinToString("\n")).byteInputStream(), request) as ImportResult.Success).manifest.datasetId
    }

    private fun research(limit: (String) -> Long? = { Long.MAX_VALUE }) = QxShapeResearch(catalog, registry, limit)
    private fun done(r: QxShapeResearch.Result) = r as? QxShapeResearch.Result.Done ?: throw AssertionError((r as QxShapeResearch.Result.Unavailable).reason)
    private fun tried(name: String, bars: Int) = registry.count(TrialRegistry.ANY, QxPatternResearch.HYPOTHESIS, TrialMarket(name, "1H", start, start + (bars - 1) * step)).trials

    @Test fun aShapeThatWorksIsNamedCountedStoredAndDrawn() {
        val done = done(research().run(import("WORKS", 9_000, works = true), 24))
        assertEquals(1 + done.plain.shapes.size + 3 + done.telling.shapes.size, done.tests)
        val best = done.shapes.first(done::holds)
        assertTrue(best.firstEdge > 0 && best.laterEdge > 0)
        assertTrue(QxShapeResearch.answer(done), done.held && "None" !in QxShapeResearch.answer(done).substringBefore("What came"))
        assertEquals(done.tried.toSet().size, done.trials!!.trials)
        assertEquals("the same study again tries nothing new", done.trials!!.trials, done(research().run(catalog.list().single().datasetId, 24)).trials!!.trials)

        val stored = research().remember(done, ledger, memory)
        assertEquals(1 + done.shapes.count(done::holds), stored)
        assertEquals("nothing twice", 0, research().remember(done, ledger, memory))
        assertEquals("a finding of the past, not a proof", setOf(ResearchMemoryCategory.UNTESTED_ASSUMPTION), memory.all().filter { it.strategyVersion.startsWith("pattern:shape") }.map { it.category }.toSet())

        val drawn = QxShapeResearch.drawings(done.series, "Shape 1", best, held = true, nowMs = 5L)
        assertEquals(best.places.takeLast(3), drawn.map { d -> done.series.candles.indexOfFirst { it.openTimeEpochMs == d.anchors.last().timeMs } })
        for (d in drawn) {
            assertEquals(emptyList<String>(), DrawingValidator.validate(d))
            assertEquals(DrawingTool.RECTANGLE, d.tool)
            val inside = done.series.candles.filter { it.openTimeEpochMs in d.anchors[0].timeMs..d.anchors[1].timeMs }
            assertEquals(24, inside.size)
            assertEquals(inside.maxOf { it.high }, d.anchors[0].price, 0.0)
            assertEquals(inside.minOf { it.low }, d.anchors[1].price, 0.0)
            assertEquals("nobody knew the shape before its last bar closed", d.anchors[1].timeMs + step, d.seenUntilMs)
            assertTrue(d.label, d.label.endsWith("after it the price rose more than usual"))
        }
        assertEquals("the same place has the same name", drawn.map { it.id }, QxShapeResearch.drawings(done.series, "Shape 1", best, true, 9L).map { it.id })
        assertEquals(3, drawn.map { it.id }.toSet().size)
    }

    @Test fun aNegativeAnswerIsKnowledgeTooAndSaysSoOnTheChart() {
        val done = done(research().run(import("NOTHING", 9_000), 16))
        // The shape is there. Without an effect after it, only the rest of the shape itself could tell the next move.
        assertTrue(done.plain.shapes.isNotEmpty())
        research().remember(done, ledger, memory)
        val answer = memory.all().single { it.strategyVersion == "pattern:unnamed" }
        assertEquals(!done.held, answer.category == ResearchMemoryCategory.REJECTED_HYPOTHESIS && answer.subject == KnowledgeSubject.NEGATIVE)
        val shape = done.shapes.first()
        assertTrue(QxShapeResearch.drawings(done.series, "Shape 1", shape, false, 5L).all { it.label.endsWith("nothing reliable came after it") })
        assertTrue(QxShapeResearch.line(shape, false).endsWith("Chance alone gives as much."))
    }

    @Test fun reservedBarsAreNotReadAndAStudyThatCannotRunCountsNothing() {
        val id = import("A", 7_500)
        val limit = start + 6_500 * step
        assertEquals(limit - step, done(research { limit }.run(id, 24)).series.candles.last().openTimeEpochMs)
        val before = tried("A", 7_500)
        fun reason(r: QxShapeResearch.Result) = (r as QxShapeResearch.Result.Unavailable).reason
        assertTrue(reason(research { start + 500 * step }.run(id, 24)).contains("500 may be read"))
        assertTrue(reason(research { null }.run(id, 24)).contains("Cannot verify"))
        assertTrue(reason(research().run("missing", 24)).contains("not in the catalog"))
        assertTrue(runCatching { research().run(id, 24) { true } }.exceptionOrNull() is InterruptedException)
        assertEquals(before, tried("A", 7_500))
        assertNull(memory.all().firstOrNull())
        assertFalse(before == 0)
    }
}
