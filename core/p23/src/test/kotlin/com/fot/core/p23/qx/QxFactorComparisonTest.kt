package com.fot.core.p23.qx

import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.DatasetSourceResolver
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.research.ImmutableExperimentStore
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.quant.factor.FactorScore
import com.fot.core.p23.quant.factor.FactorScreen
import com.fot.core.p23.quant.factor.RankIc
import com.fot.core.p23.v4.protocol.ProtocolRunStore
import com.fot.core.p23.v4.protocol.ResearchProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale
import java.util.Random

class QxFactorComparisonTest {
    @get:Rule val tmp = TemporaryFolder()
    private val catalog by lazy { FileDatasetCatalog(tmp.newFolder("catalog")) }
    private val registry by lazy { TrialRegistry(File(tmp.root, "trials.jsonl")) { 1L } }
    private val step = 3_600_000L
    private val start = 1_600_000_000_000L - 1_600_000_000_000L % step

    /** A test fixture with random prices, stored with the metadata of imported exchange data. */
    private fun import(k: Int, bars: Int): String {
        val random = Random(100L + k)
        var price = 100.0
        val rows = List(bars) { i ->
            val open = price
            price = open * (1 + 0.005 * random.nextGaussian())
            val high = maxOf(open, price) * (1 + 0.002 * random.nextDouble())
            val low = minOf(open, price) * (1 - 0.002 * random.nextDouble())
            "${start + i * step}," + listOf(open, high, low, price, 100.0 + random.nextInt(100)).joinToString(",") { "%.6f".format(Locale.ROOT, it) }
        }
        val request = CsvImportRequest(instrument = "COIN$k", assetClass = AssetClass.CRYPTO, venue = "T", source = "test",
            licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.H1, volumeSemantics = DatasetVolumeSemantics.EXCHANGE,
            isSynthetic = false, instrumentType = InstrumentType.SPOT)
        val text = "timestamp,open,high,low,close,volume\n" + rows.joinToString("\n")
        return (CsvDatasetImporter(catalog).import(text.byteInputStream(), request) as ImportResult.Success).manifest.datasetId
    }

    private fun compare(id: String, cancelled: () -> Boolean = { false }) =
        QxFactorComparison(catalog, registry) { Long.MAX_VALUE }.run(id, cancelled) as QxFactorComparison.Result.Done

    @Test fun aComparedFactorRunsThroughTheProtocolAndItsSearchIsCounted() {
        val id = (0..4).map { import(it, 900) }.first()
        val done = compare(id)
        assertTrue(done.screen.signalsTried > 100)
        assertEquals(done.screen.signalsTried, done.trials!!.trials)
        assertEquals("a second comparison tries nothing new", done.trials!!.trials, compare(id).trials!!.trials)

        val test = done.screen.scores.firstNotNullOf { QxFactorComparison.test(done.market, done.screen, it) }
        assertEquals("COIN0", test.draft.symbol)
        val bridge = QxResearchBridge(DatasetSourceResolver(CatalogSeriesProvider(catalog)))
        val plans = QxFrozenPlanStore(tmp.newFolder("plans"), bridge)
        val request = QxResearchRequest(DatasetSource.Catalog(id, test.fromMs, test.toMs), QxResearchIdea.ATR_STOP_COMPARISON,
            AssetClass.CRYPTO, ExecutionCosts(spreadTicks = 1.0, tickSize = 0.01, slippagePct = 0.02), test.reservedFromMs,
            start + 2_000 * step, aiDraft = test.draft)
        val saved = plans.freeze(request).let { it as? QxPlanResult.Saved ?: throw AssertionError("$it") }
        val ready = plans.restore(saved.plan.specHash) as QxPlanResult.Ready
        assertTrue(ready.prepared.spec.hypothesis.limitations.any { it.contains("not independent evidence") })
        assertTrue(ready.prepared.spec.hypothesis.limitations.none { it.startsWith("AI hypothesis") })
        val dossier = bridge.run(ready.prepared, ResearchProtocol(ImmutableExperimentStore(File(tmp.root, "experiments.json")),
            ResearchMemoryStore(File(tmp.root, "memory.json")), ProtocolRunStore(File(tmp.root, "runs.json")), catalog, trials = registry))
        val counted = dossier.verdicts.single { it.name == "TRIAL_COUNT" }
        assertEquals("the baseline and the recipe add two", done.trials!!.trials + 2.0, counted.value!!, 0.0)
    }

    @Test fun aStoppedComparisonShowsNothingAndCountsNothing() {
        val id = (0..4).map { import(it, 400) }.first()
        var calls = 0
        val done = compare(id) { ++calls > 3 }
        assertTrue(done.screen.cancelled)
        assertNull(done.trials)
        assertEquals(0, registry.readEntries()!!.size)
    }

    @Test fun aReversedFactorBuysLowValuesAndPanelFormulasGiveNoTest() {
        val id = (0..4).map { import(it, 400) }.first()
        val market = compare(id).market
        fun score(factor: String, mean: Double) = FactorScore(factor, RankIc(50, mean, mean * 50), RankIc(30, mean, mean * 30), 0.01)
        fun test(factor: String, mean: Double) =
            QxFactorComparison.test(market, FactorScreen(emptyList(), List(7) { "$it" }, 0, false), score(factor, mean))
        val high = test("qlib158_kmid", 0.1)!!.draft
        val low = test("qlib158_kmid", -0.1)!!.draft
        assertEquals("qlib158_kmid", high.recipe.formula)
        assertEquals(FactorExpression.parse("-1 * (${FactorLibrary.find("qlib158_kmid")!!.expression.text})").orderFingerprint,
            low.recipe.expression().orderFingerprint)
        assertFalse(high.recipe.configurationKey() == low.recipe.configurationKey())
        assertEquals(7, high.comparedSignals)
        val panelOnly = FactorLibrary.all().first { it.expression.crossSectional }
        assertNull(test(panelOnly.id, 0.1))
        assertNotNull(FactorLibrary.find(panelOnly.id))
    }
}
