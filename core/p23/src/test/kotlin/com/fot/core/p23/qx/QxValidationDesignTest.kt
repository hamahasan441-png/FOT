package com.fot.core.p23.qx

import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.DatasetSourceResolver
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketStress
import com.fot.core.autonomous.research.ImmutableExperimentStore
import com.fot.core.autonomous.stats.TestSight
import com.fot.core.autonomous.stats.TrialRegistry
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
import com.fot.core.p23.v4.OptimizationCancellation
import com.fot.core.p23.v4.protocol.ProtocolRunOptions
import com.fot.core.p23.v4.protocol.ProtocolRunStatus
import com.fot.core.p23.v4.protocol.ProtocolRunStore
import com.fot.core.p23.v4.protocol.ResearchDossier
import com.fot.core.p23.v4.protocol.ResearchProtocol
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Random

/** The designs of the protocol from 2 on: a fixed candidate can be accepted, prices without an effect are not, and an old plan keeps its record. */
class QxValidationDesignTest {
    @get:Rule val tmp = TemporaryFolder()
    private val step = 300_000L
    private val start = 1_600_000_000_000L - 1_600_000_000_000L % step

    /** Test prices that return to 1000 by the share [pull] of the distance, twelve moves in a bar. */
    private inner class Lab(val bars: Int, pull: Double, seed: Long) {
        val catalog = FileDatasetCatalog(tmp.newFolder())
        val id: String
        val bridge = QxResearchBridge(DatasetSourceResolver(CatalogSeriesProvider(catalog)))

        init {
            val random = Random(seed)
            var price = 1_000.0
            val text = StringBuilder("timestamp,open,high,low,close,volume\n")
            for (i in 0 until bars) {
                val open = price
                var high = price
                var low = price
                repeat(12) { price += 0.5 * random.nextGaussian() - pull * (price - 1_000.0); high = maxOf(high, price); low = minOf(low, price) }
                text.append("${start + i * step},$open,$high,$low,$price,100\n")
            }
            val request = CsvImportRequest(instrument = "COIN", assetClass = AssetClass.CRYPTO, venue = "T", source = "test", licence = DatasetLicence.PUBLIC_TERMS,
                timeframe = Timeframe.M5, volumeSemantics = DatasetVolumeSemantics.EXCHANGE, isSynthetic = false, instrumentType = InstrumentType.SPOT)
            id = (CsvDatasetImporter(catalog).import(text.toString().byteInputStream(), request) as ImportResult.Success).manifest.datasetId
        }

        val prepared get() = prepared(2)
        fun prepared(design: Int) = ready(bridge, request(id, bars, design))
        fun protocol() = ResearchProtocol(ImmutableExperimentStore(null), ResearchMemoryStore(null) { start }, ProtocolRunStore(), catalog)
    }

    private fun request(id: String, bars: Int, design: Int = 2) = QxResearchRequest(DatasetSource.Catalog(id, start, start + (bars - 1) * step), QxResearchIdea.ATR_STOP_COMPARISON,
        AssetClass.CRYPTO, ExecutionCosts(spreadTicks = 1.0, tickSize = 0.01, slippagePct = 0.002), start + bars * step, start + bars * step, design = design,
        aiDraft = QxAiDraft(id, "COIN", Timeframe.M5, "test/model", "audit", QxStrategyRecipe(QxRecipeFamily.LEVEL_BOUNCE, 20, 50, 14, 50, atrMultiple = 1.5, targetR = 2.0,
            hypothesis = "A support that holds is followed by a rise of the price.", alternative = "The rise is chance and the costs are larger.")))

    private fun ready(b: QxResearchBridge, r: QxResearchRequest) = b.prepare(r).let { it as? QxResearchPreparation.Ready ?: throw AssertionError("$it") }
    private fun ResearchDossier.result() = steps.first { it.step == 12 }.reason
    private fun ResearchDossier.outcome(name: String) = verdicts.last { it.name == name }.outcome

    @Test fun aStrongEffectPassesEveryGate() {
        val lab = Lab(60_000, pull = 0.003, seed = 1)
        val experiments = ImmutableExperimentStore(null)
        val prepared = lab.prepared(QxResearchBridge.CURRENT_DESIGN)
        val d = lab.bridge.run(prepared, ResearchProtocol(experiments, ResearchMemoryStore(null) { start }, ProtocolRunStore(), lab.catalog))
        assertEquals(ProtocolRunStatus.COMPLETE, d.status)
        assertEquals("PASS", d.outcome(MarketStress.LATENCY))
        assertEquals("PASS", d.outcome(MarketStress.MISSING))
        assertEquals("it is no gate", "RECORDED", d.outcome(MarketStress.SHIFT))
        assertTrue(d.verdicts.joinToString("\n") { "${it.name} ${it.outcome} ${it.reason}" }, d.result().contains("(ACCEPTED)"))
        assertEquals("the comparison does not depend on the length of the windows", 48, d.verdicts.last { it.name == "CANDIDATE_BASELINE_COMPARISON" }.sampleSize)
        assertTrue(d.simulatedOnly && d.noPromotion)
        assertTrue("not a claim about synthetic data", d.verdicts.none { it.reason.contains("synthetic", ignoreCase = true) })
        val checks = ResearchProtocol.experiment(experiments, prepared.spec.hash())!!.acceptanceChecks
        assertTrue("an accepted rule failed no check\n" + checks.joinToString("\n") { "${it.passed} ${it.criterion}" }, checks.size > 8 && checks.all { it.passed })
        assertTrue(d.summary, "${checks.size} of ${checks.size} checks passed" in d.summary)
    }

    @Test fun theWorstMarketStateIsRecordedWithItsChance() {
        val lab = Lab(12_000, pull = 0.003, seed = 1)
        val d = lab.bridge.run(lab.prepared, lab.protocol())
        val state = d.verdicts.single { it.name == ResearchProtocol.MARKET_STATE }
        assertEquals("it is no gate", "RECORDED", state.outcome)
        assertTrue("${state.value}", state.value!! in 0.001..1.0)
        val rows = d.regimeTable.filter { it.avgR != null && it.regime != "UNKNOWN" }
        val row = rows.single { "in the state ${it.regime.lowercase().replace('_', ' ')} did worst" in state.reason }
        assertTrue(state.reason, " in ${row.trades} trades, " in state.reason && " in the other ${d.regimeTable.sumOf { it.trades } - row.trades}." in state.reason)
        assertEquals(state.sampleSize, d.regimeTable.sumOf { it.trades })
    }

    @Test fun pricesWithoutMemoryAreRejected() {
        for (seed in 1L..5L) {
            val lab = Lab(12_000, pull = 0.0, seed = seed)
            val d = lab.bridge.run(lab.prepared, lab.protocol())
            assertTrue(d.result(), !d.result().contains("(ACCEPTED)"))
            assertNotEquals("PASS", d.outcome("DEFLATED_SHARPE"))
        }
    }

    @Test fun anInterruptedRunGivesTheSameResultLater() {
        val lab = Lab(6_000, pull = 0.003, seed = 2)
        val b = lab.bridge
        val prepared = lab.prepared
        val p = lab.protocol()
        assertEquals(ProtocolRunStatus.INCOMPLETE, b.run(prepared, p, ProtocolRunOptions(haltAfterStep = 9)).status)
        val stopped = OptimizationCancellation().also { it.cancel() }
        assertEquals(ProtocolRunStatus.INCOMPLETE, b.run(prepared, p, ProtocolRunOptions(cancellation = stopped)).status)
        val resumed = b.run(prepared, p)
        assertEquals(ProtocolRunStatus.COMPLETE, resumed.status)
        assertEquals(b.run(prepared, lab.protocol()).steps.map { it.recordHash }, resumed.steps.map { it.recordHash })
    }

    @Test fun aLaterSearchDoesNotChangeTheRecordOfATestedPlan() {
        val lab = Lab(6_000, pull = 0.003, seed = 2)
        val trials = TrialRegistry(java.io.File(tmp.root, "trials.jsonl")) { start }
        val p = ResearchProtocol(ImmutableExperimentStore(null), ResearchMemoryStore(null) { start }, ProtocolRunStore(), lab.catalog, trials = trials)
        val first = lab.bridge.run(lab.prepared, p)
        val spec = lab.prepared.spec
        val before = trials.count(spec.strategy.id, spec.hypothesis.id).trials
        assertEquals(before + 2, trials.recordAll(spec.strategy.id, spec.hypothesis.id, listOf("x", "y")).trials)
        val again = lab.bridge.run(lab.prepared, p)
        assertEquals(again.stopReasons.joinToString(), ProtocolRunStatus.COMPLETE, again.status)
        assertEquals(first.steps.map { it.recordHash }, again.steps.map { it.recordHash })
    }

    /**
     * When this fails, the code gives a plan that a phone already tested another record. If that is wanted, raise
     * [ResearchProtocol.ENGINE] and write the new value here. Otherwise the repeated plan is refused as changed.
     */
    @Test fun anotherRecordForTheSamePlanNeedsANewEngineNumber() {
        val lab = Lab(12_000, pull = 0.003, seed = 1)
        val d = lab.bridge.run(lab.prepared, lab.protocol())
        assertEquals("5:aff072697597d1d3", "${ResearchProtocol.ENGINE}:" + com.fot.core.p23.common.Hashing.sha256(d.steps.joinToString { it.recordHash }).take(16))
        assertTrue("an old plan gets no new checks", d.verdicts.none { it.name in setOf(MarketStress.LATENCY, MarketStress.MISSING, MarketStress.SHIFT) })
        val now = lab.bridge.run(lab.prepared(3), lab.protocol())
        assertEquals("5:38bc8812a5e81891", "${ResearchProtocol.ENGINE}:" + com.fot.core.p23.common.Hashing.sha256(now.steps.joinToString { it.recordHash }).take(16))
        val fourth = lab.bridge.run(lab.prepared(4), lab.protocol())
        assertEquals("5:eb68eef8a332c43c", "${ResearchProtocol.ENGINE}:" + com.fot.core.p23.common.Hashing.sha256(fourth.steps.joinToString { it.recordHash }).take(16))
    }

    @Test fun aReplayShowsTheTradesOfTheStoredTest() {
        val lab = Lab(12_000, pull = 0.003, seed = 1)
        val prepared = lab.prepared
        val experiments = ImmutableExperimentStore(null)
        val dossier = lab.bridge.run(prepared, ResearchProtocol(experiments, ResearchMemoryStore(null) { start }, ProtocolRunStore(), lab.catalog))
        assertEquals(ProtocolRunStatus.COMPLETE, dossier.status)
        val stored = ResearchProtocol.experiment(experiments, prepared.spec.hash())
        fun replay(with: com.fot.core.autonomous.research.ExperimentRecord?) = (lab.bridge.replay(prepared, with) as QxReplayResult.Ready).replay
        val r = replay(stored)
        assertEquals(true, r.sameAsStored)
        assertEquals(stored!!.metrics.getValue("oos.trades").toInt(), r.windows.filter { it.counted }.sumOf { it.trades.size })
        assertEquals("a stored test with other trades is not hidden", false, replay(stored.copy(metrics = stored.metrics + ("oos.trades" to 1.0))).sameAsStored)
        assertEquals(null, replay(null).sameAsStored)

        assertTrue("$r", r.trades > 30 && r.windows.size > 30)
        r.windows.zipWithNext().forEach { (a, b) -> assertEquals("no bar is left out or used twice", a.toMs + step, b.fromMs) }
        r.windows.forEach { w ->
            assertTrue(w.trainFromMs < w.fromMs && w.toMs < prepared.reservedFromMs)
            assertTrue(w.trades.all { it.entryTimeMs >= w.fromMs && it.exitTimeMs <= w.toMs })
            assertEquals("the shown trades are the shown return", w.returnPct, w.trades.sumOf { it.netPnl } / 100_000.0 * 100, 1e-6)
        }
        assertEquals(listOf("Exit: close below Support and resistance levels support", "Target", "Exit after 60 bars").size, r.parts!!.size)
        assertEquals(r.parts, replay(null).parts)
        assertEquals("the numbers are those of the stored test", String.format(java.util.Locale.ROOT, "%+.3f R", stored.metrics.getValue("oos.expectancyR")), r.numbers.single { it.name == "Result of one trade" }.value.substringBefore(","))
        assertEquals("${stored.metrics.getValue("oos.trades").toInt()} in ${r.windows.count { it.counted }} of ${r.windows.size} test windows", r.numbers.first().value)
        assertTrue(r.rule.joinToString(), r.rule.any { it.first == "Stop" && it.second == "1.5 x ATR(14)" })
        assertTrue(lab.bridge.replay(prepared, null) { true } is QxReplayResult.Unavailable)
    }

    @Test fun everyWindowOfAFixedRuleCountsAndTheReplayAgrees() {
        val lab = Lab(12_000, pull = 0.003, seed = 1)
        val prepared = lab.prepared(4)
        val experiments = ImmutableExperimentStore(null)
        val d = lab.bridge.run(prepared, ResearchProtocol(experiments, ResearchMemoryStore(null) { start }, ProtocolRunStore(), lab.catalog))
        assertEquals(d.stopReasons.joinToString(), ProtocolRunStatus.COMPLETE, d.status)
        val stored = ResearchProtocol.experiment(experiments, prepared.spec.hash())!!
        val r = (lab.bridge.replay(prepared, stored) as QxReplayResult.Ready).replay
        assertEquals(true, r.sameAsStored)
        assertTrue(r.windows.size >= 3 && r.windows.all { it.counted })
        r.windows.zipWithNext().forEach { (a, b) -> assertEquals("no bar is left out or used twice", a.toMs + step, b.fromMs) }
        assertEquals("the last window ends with the last bar", start + 11_999 * step, r.windows.last().toMs)
        assertEquals("The rule was fixed before the test, so every window counts.", r.numbers.first().how)
        // The two numbers of the sight are kept with the experiment and are no gate.
        val possible = d.verdicts.single { it.name == TestSight.POSSIBLE }
        assertEquals("RECORDED" to possible.value, possible.outcome to stored.metrics["verdict.${TestSight.POSSIBLE}"])
        assertTrue(possible.reason, possible.reason.startsWith("With ${stored.metrics.getValue("oos.trades").toInt()} trades this test sees an edge from about"))
        assertTrue(stored.acceptanceChecks.none { TestSight.POSSIBLE in it.criterion })
    }

    @Test fun aSlowRuleWithoutEnoughTradesIsNotRejected() {
        val lab = Lab(2_500, pull = 0.0, seed = 3)
        val experiments = ImmutableExperimentStore(null)
        fun verdict(design: Int) = lab.prepared(design).let { p ->
            lab.bridge.run(p, ResearchProtocol(experiments, ResearchMemoryStore(null) { start }, ProtocolRunStore(), lab.catalog))
            ResearchProtocol.experiment(experiments, p.spec.hash())!!
        }
        val now = verdict(4)
        assertTrue("${now.metrics}", now.metrics.getValue("oos.trades") < 30 || now.metrics.getValue("verdict.${TestSight.POSSIBLE}") >= TestSight.WORTH_R)
        assertEquals("INCONCLUSIVE", now.verdict)
    }

    @Test fun savedPlansKeepTheirDesign() {
        val lab = Lab(900, 0.0, 1)
        val b = lab.bridge
        fun request(design: Int) = request(lab.id, lab.bars, design)
        val old = Json.decodeFromString(QxResearchRequest.serializer(), Json { encodeDefaults = false }.encodeToString(QxResearchRequest.serializer(), request(1)))
        assertEquals(1, old.design)
        val first = ready(b, old).spec
        assertEquals(300 to null, first.splitPlan.inSampleBars to first.maxHoldingBars)
        assertTrue(first.stabilityGrid.isEmpty())
        val second = ready(b, request(2)).spec
        assertEquals(QxResearchBridge.DEFAULT_HOLDING_BARS, second.maxHoldingBars)
        assertEquals(9, second.stabilityGrid.size)
        assertNotEquals(first.hash(), second.hash())
        assertNotEquals(second.hash(), second.copy(stabilityGrid = emptyList()).hash())
        val third = ready(b, request(3)).spec
        assertNotEquals(second.hash(), third.hash())
        assertEquals(second.splitPlan to second.stabilityGrid, third.splitPlan to third.stabilityGrid)
        val fourth = ready(b, request(4)).spec
        assertNotEquals(third.hash(), fourth.hash())
        assertEquals("only the length of the windows is new", third.splitPlan, fourth.splitPlan.copy(tradesPerTest = null))
        assertTrue("an old plan keeps its hash", "tradesPerTest" !in Json { encodeDefaults = true }.encodeToString(com.fot.core.autonomous.execution.WalkForwardConfig.serializer(), third.splitPlan))
        assertTrue(b.prepare(request(QxResearchBridge.CURRENT_DESIGN + 1)) is QxResearchPreparation.Blocked)
    }
}
