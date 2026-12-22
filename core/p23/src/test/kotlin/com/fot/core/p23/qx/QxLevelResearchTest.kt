package com.fot.core.p23.qx

import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.DatasetSourceResolver
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.research.ImmutableExperimentStore
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeTier
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.quant.level.LevelFeature
import com.fot.core.p23.v4.protocol.ProtocolRunStore
import com.fot.core.p23.v4.protocol.ResearchProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale
import java.util.Random

class QxLevelResearchTest {
    @get:Rule val tmp = TemporaryFolder()
    private val catalog by lazy { FileDatasetCatalog(tmp.newFolder("catalog")) }
    private val registry by lazy { TrialRegistry(File(tmp.root, "trials.jsonl")) { 1L } }
    private val step = 3_600_000L
    private val start = 1_600_000_000_000L - 1_600_000_000_000L % step
    private val bars = 9_000

    /** A test fixture whose price returns to 1000, stored with the metadata of imported exchange data. */
    private fun import(pull: Double, synthetic: Boolean = false): String {
        val random = Random(11)
        var price = 1_000.0
        val rows = List(bars) { i ->
            val open = price
            var high = price
            var low = price
            repeat(24) { price += 0.2 * random.nextGaussian() - pull * (price - 1_000.0); high = maxOf(high, price); low = minOf(low, price) }
            "${start + i * step}," + listOf(open, high, low, price, 100.0 + random.nextInt(100)).joinToString(",") { "%.6f".format(Locale.ROOT, it) }
        }
        val request = CsvImportRequest(instrument = "COIN", assetClass = AssetClass.CRYPTO, venue = "T", source = "test", licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.H1,
            volumeSemantics = if (synthetic) DatasetVolumeSemantics.SYNTHETIC else DatasetVolumeSemantics.EXCHANGE, isSynthetic = synthetic, instrumentType = InstrumentType.SPOT)
        val text = "timestamp,open,high,low,close,volume\n" + rows.joinToString("\n")
        return CsvDatasetImporter(catalog).import(text.byteInputStream(), request).let { it as? ImportResult.Success ?: throw AssertionError("$it") }.manifest.datasetId
    }

    private fun research(limit: Long = Long.MAX_VALUE) = QxLevelResearch(catalog, registry) { limit }

    @Test fun aFindingIsStoredAndItsRuleRunsThroughTheProtocol() {
        val id = import(pull = 0.004)
        val done = research().run(id) as QxLevelResearch.Result.Done
        assertTrue(QxLevelResearch.answer(done.study), done.study.overallHolds)
        assertEquals("ten features and the overall share", 11, done.study.tried.size)
        assertEquals(11, done.trials!!.trials)
        assertEquals("the same study tries nothing new", 11, (research().run(id) as QxLevelResearch.Result.Done).trials!!.trials)

        val memory = ResearchMemoryStore(File(tmp.root, "memory.json")) { start + 20_000 * step }
        val ledger = KnowledgeLedger(memory) { start + 20_000 * step }
        assertTrue(research().remember(done, ledger, memory) >= 2)
        assertEquals(0, research().remember(done, ledger, memory))
        val claim = memory.all().first { it.strategyVersion == "level:visit" }
        assertEquals(KnowledgeTier.T2_STATISTICAL_DISCOVERY, claim.tier)
        assertEquals("COIN", claim.symbol)
        assertEquals(start + bars * step, claim.evidenceContext!!.dataToMs)

        val trend = done.study.features.first { it.feature == LevelFeature.TREND }
        val filtered = QxLevelResearch.test(done, trend)!!
        assertTrue(filtered.draft.recipe.summary(), filtered.draft.recipe.summary().contains("-1 * ((close - mean(close, 50))"))
        assertNull("a strategy cannot compute the age of a level", QxLevelResearch.test(done, done.study.features.first { it.feature == LevelFeature.AGE }))
        val plain = QxLevelResearch.test(done)!!
        assertNotEquals(plain.draft.recipe.configurationKey(), filtered.draft.recipe.configurationKey())

        val bridge = QxResearchBridge(DatasetSourceResolver(CatalogSeriesProvider(catalog)))
        val plans = QxFrozenPlanStore(tmp.newFolder("plans"), bridge)
        // Part of the history is kept back here, because the fixture has no later bars.
        val reserved = start + 7_000 * step
        val request = QxResearchRequest(DatasetSource.Catalog(id, start, reserved - step), QxResearchIdea.ATR_STOP_COMPARISON, AssetClass.CRYPTO,
            ExecutionCosts(spreadTicks = 1.0, tickSize = 0.01, slippagePct = 0.02), reserved, start + 20_000 * step, aiDraft = filtered.draft)
        val saved = plans.freeze(request).let { it as? QxPlanResult.Saved ?: throw AssertionError("$it") }
        val ready = plans.restore(saved.plan.specHash) as QxPlanResult.Ready
        val dossier = bridge.run(ready.prepared, ResearchProtocol(ImmutableExperimentStore(File(tmp.root, "experiments.json")), memory, ProtocolRunStore(File(tmp.root, "runs.json")), catalog, trials = registry))
        assertEquals("the baseline and the recipe add two", 13.0, dossier.verdicts.single { it.name == "TRIAL_COUNT" }.value!!, 0.0)
    }

    @Test fun aNegativeAnswerIsStoredToo() {
        val done = research().run(import(pull = 0.0)) as QxLevelResearch.Result.Done
        val memory = ResearchMemoryStore(null) { start + 20_000 * step }
        research().remember(done, KnowledgeLedger(memory) { start + 20_000 * step }, memory)
        assertTrue(done.study.held.isEmpty() && !done.study.overallHolds && !done.study.model.better)
        assertEquals(setOf("level:visit", "level:model"), memory.all().filter { it.category == ResearchMemoryCategory.REJECTED_HYPOTHESIS }.mapTo(HashSet()) { it.strategyVersion })
    }

    @Test fun reservedBarsAndDataThatIsNoEvidenceAreNotRead() {
        val id = import(pull = 0.0)
        val limit = start + 6_000 * step
        val done = research(limit).run(id) as QxLevelResearch.Result.Done
        assertEquals(limit - step, done.series.candles.last().openTimeEpochMs)
        assertTrue(QxLevelResearch(catalog, registry) { null }.run(id) is QxLevelResearch.Result.Unavailable)
        assertTrue(research().run("missing") is QxLevelResearch.Result.Unavailable)
        val synthetic = research().run(import(pull = 0.001, synthetic = true)) as QxLevelResearch.Result.Unavailable
        assertTrue(synthetic.reason, synthetic.reason.contains("Synthetic"))
        assertNotNull(QxLevelResearch.test(done))
    }
}
