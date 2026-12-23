package com.fot.core.autonomous

import com.fot.core.autonomous.execution.SharedExecutionResult
import com.fot.core.autonomous.evolution.ContinuousLearningPipeline
import com.fot.core.autonomous.evolution.LearningCycleRequest
import com.fot.core.autonomous.evolution.LearningStore
import com.fot.core.autonomous.evolution.LearningStoreResult
import com.fot.core.autonomous.evolution.StrategyVersionStore
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.WalkForwardConfig
import com.fot.core.autonomous.execution.WindowMode
import com.fot.core.autonomous.research.HypothesisEngine
import com.fot.core.autonomous.research.HypothesisResearchContext
import com.fot.core.autonomous.research.HypothesisTemplates
import com.fot.core.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HypothesisHardeningTest {
    private val baseTime = P22TestFixtures.BASE_TIME
    private val laterTime = baseTime + 86_400_000L

    private fun wfoConfig(): WalkForwardConfig = WalkForwardConfig(
        mode = WindowMode.ROLLING,
        inSampleBars = 100,
        testBars = 30,
        trainValidationRatios = listOf(0.7),
        warmUpBars = 50,
        minTrades = 1,
        minEvaluatedWindows = 1,
        maxDrawdownConstraintPct = 30.0,
        monteCarloRuns = 8,
        monteCarloSeed = 5L,
    )

    @Test fun rerunning_same_hypothesis_at_a_later_clock_is_idempotent_and_config_changes_get_new_ids() {
        val engine = HypothesisEngine()
        val template = HypothesisTemplates.byId("sweep_displacement_quality")!!
        val hypothesis = HypothesisTemplates.toHypothesis(template, baseTime)
        val series = P22TestFixtures.series(Timeframe.H1, 200)
        val context = HypothesisResearchContext(
            primarySeries = series,
            initialEquity = 100_000.0,
            costs = P22TestFixtures.realisticCosts(),
            wfoConfig = wfoConfig(),
            generatedAtEpochMs = baseTime,
        )
        val first = engine.runExperiment(hypothesis, context)
        assertTrue(first.appendedNewRecord)
        assertFalse(first.wasAlreadyRecorded)
        assertEquals(baseTime, first.record.createdAtEpochMs)

        val rerun = engine.runExperiment(hypothesis, context.copy(generatedAtEpochMs = laterTime))
        assertTrue("rerun at a later clock must reuse the immutable record", rerun.wasAlreadyRecorded)
        assertFalse(rerun.appendedNewRecord)
        assertEquals(first.record, rerun.record)
        assertEquals(first.record.recordHash, rerun.record.recordHash)
        assertEquals(1, engine.experimentStore.all().size)

        // A changed configuration must get a different experiment id instead of colliding with the immutable record.
        val changed = engine.runExperiment(hypothesis, context.copy(costs = P22TestFixtures.zeroCosts(), generatedAtEpochMs = laterTime))
        assertTrue("changed config must append a new record", changed.appendedNewRecord)
        assertNotEquals(first.record.experimentId, changed.record.experimentId)
        assertEquals(2, engine.experimentStore.all().size)

        // Initial equity changes sizing and metrics, so it is part of the experiment configuration fingerprint.
        val changedEquity = engine.runExperiment(hypothesis, context.copy(initialEquity = 50_000.0, generatedAtEpochMs = laterTime))
        assertTrue("changed initial equity must append a new record", changedEquity.appendedNewRecord)
        assertNotEquals(first.record.experimentId, changedEquity.record.experimentId)
        assertNotEquals(changed.record.experimentId, changedEquity.record.experimentId)
        assertEquals(3, engine.experimentStore.all().size)
        assertTrue(first.record.reproducibleRef.contains("engine=${SharedExecutionResult.ENGINE_VERSION}"))

        // LearningStore must accept the identical result on rerun and reject a different result for the same hypothesis.
        val learning = LearningStore()
        assertTrue(learning.enqueueHypothesis(hypothesis) is LearningStoreResult.Ok)
        val firstOutcome = learning.recordExperimentOutcome(first, baseTime)
        assertTrue(firstOutcome.none { it is LearningStoreResult.Error })
        val rerunOutcome = learning.recordExperimentOutcome(rerun, laterTime)
        assertTrue("rerun must not produce RESULT_IMMUTABLE: $rerunOutcome", rerunOutcome.none { it is LearningStoreResult.Error })
        assertEquals(1, learning.allResults().size)
        assertEquals(first.result, learning.result(hypothesis.id))
    }

    @Test fun pipeline_rerun_with_later_clock_is_idempotent_and_reuses_frozen_hypothesis() {
        val series = P22TestFixtures.series(Timeframe.H1, 240)
        val strategy = P22TestFixtures.simpleStrategy()
        val bt = BacktestLabEngine.run(
            BacktestLabRequest(
                strategy = strategy,
                series = series,
                initialEquity = 100_000.0,
                costs = P22TestFixtures.realisticCosts(),
                warmUpBars = 50,
                generatedAtEpochMs = baseTime,
            ),
        )
        val hypothesisEngine = HypothesisEngine()
        val learningStore = LearningStore()
        val versionStore = StrategyVersionStore()
        val pipeline = ContinuousLearningPipeline(hypothesisEngine, learningStore, versionStore)
        val request = LearningCycleRequest(
            trades = bt.trades,
            series = series,
            researchContext = HypothesisResearchContext(
                primarySeries = series,
                initialEquity = 100_000.0,
                costs = P22TestFixtures.realisticCosts(),
                wfoConfig = wfoConfig(),
                generatedAtEpochMs = baseTime,
            ),
            baseStrategy = strategy,
            maxExperiments = 1,
            nowMs = baseTime,
        )
        val first = pipeline.runCycle(request)
        val experimentsAfterFirst = hypothesisEngine.experimentStore.all().size
        val resultsAfterFirst = learningStore.allResults().size
        val hypothesesAfterFirst = learningStore.allHypotheses().size
        val recordsAfterFirst = learningStore.allRecords().size
        assertTrue(first.experiments.isNotEmpty())

        val second = pipeline.runCycle(request.copy(nowMs = laterTime))
        assertEquals(first.cycleId, second.cycleId)
        assertEquals(first.derivedHypothesis, second.derivedHypothesis)
        assertEquals(baseTime, second.derivedHypothesis.createdAtEpochMs)
        assertEquals(first.experiments.map { it.experimentId }, second.experiments.map { it.experimentId })
        assertEquals(experimentsAfterFirst, hypothesisEngine.experimentStore.all().size)
        assertEquals(resultsAfterFirst, learningStore.allResults().size)
        assertEquals(hypothesesAfterFirst, learningStore.allHypotheses().size)
        assertEquals(recordsAfterFirst, learningStore.allRecords().size)
        if (first.candidateVersionId != null) {
            assertEquals("ALREADY_RECORDED", second.outcome)
            assertEquals(first.candidateVersionId, second.candidateVersionId)
            assertFalse(second.autoPromoted)
        } else {
            assertEquals(first.outcome, second.outcome)
        }
    }
}
