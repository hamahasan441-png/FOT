package com.fot.core.p23.parity

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.ExecutionFill
import com.fot.core.autonomous.execution.MonteCarloPolicy
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.research.toScenarioCard
import com.fot.core.model.Direction
import com.fot.core.p23.risk.CostModel
import com.fot.core.p23.v3.MonteCarloResult
import com.fot.core.p23.v3.ResearchEvolution
import com.fot.core.p23.v3.ResearchVerdict
import com.fot.core.p23.v4.CostModelV4
import com.fot.core.p23.v4.V4Hypothesis
import com.fot.core.p23.v4.V4_TEMPLATE_ID
import com.fot.core.p23.v4.toCanonicalHypothesis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** V5 R01 parity tests for the core:p23 adapters onto the canonical engines. */
class R01P23ParityTest {
    private fun trade(i: Int, netPnl: Double): SimulatedTrade = SimulatedTrade(
        id = "t$i", symbol = "EURUSD", timeframeLabel = "1H", strategyId = "parity", strategyVersion = "1.0.0",
        direction = Direction.LONG, entrySignalIndex = i, entryIndex = i + 1, exitIndex = i + 3,
        entryTimeMs = i * 1_000L, exitTimeMs = i * 1_000L + 3_000L, entryPrice = 100.0, exitPrice = 101.0,
        initialStopPrice = 99.0, finalStopPrice = 99.0, targetPrice = 102.0, quantity = 10.0, riskPerUnit = 1.0,
        initialRiskAmount = 10.0, grossPnl = netPnl, commission = 0.0, spreadCost = 0.0, slippageCost = 0.0,
        swapCost = 0.0, netPnl = netPnl, rMultiple = netPnl / 10.0, exitReason = "TEST", ambiguousIntrabar = false,
        intrabarAssumption = "", maeR = null, mfeR = null, durationBars = 2, entryRegime = "UNKNOWN", partialExited = false,
        fills = listOf(ExecutionFill(i + 1, 0L, 100.0, 10.0, "ENTRY", 0.0, 0.0, 0.0, "ENTRY", 1.0)),
    )

    private fun tradeSets(): Map<String, List<SimulatedTrade>> {
        val rng = Random(11)
        return linkedMapOf(
            "empty" to emptyList(),
            "single" to listOf(trade(0, 25.0)),
            "nine" to (0 until 9).map { trade(it, rng.nextDouble(-50.0, 80.0)) },
            "ten" to (0 until 10).map { trade(it, rng.nextDouble(-50.0, 80.0)) },
            "allNegative" to (0 until 15).map { trade(it, -5.0 - it) },
            "allPositive" to (0 until 15).map { trade(it, 5.0 + it) },
            "mixed120" to (0 until 120).map { trade(it, rng.nextDouble(-300.0, 420.0)) },
        )
    }

    @Test
    fun v3MonteCarloDelegatesWithIdenticalResults() {
        var cases = 0
        var maxDeviation = 0.0
        for ((name, trades) in tradeSets()) for (equity in listOf(-1.0, 0.0, 10_000.0, 100_000.0))
            for (trials in listOf(-5, 0, 10, 30, 200, 2_000)) for (seed in listOf(1L, 42L, 7L)) for (synthetic in listOf(true, false)) {
                val expected = legacyV3MonteCarlo(trades, equity, trials, seed, synthetic)
                val actual = ResearchEvolution.monteCarlo(trades, equity, trials, seed, synthetic)
                assertEquals("$name eq=$equity trials=$trials seed=$seed syn=$synthetic", expected, actual)
                listOf(expected.medianFinalReturnPct to actual.medianFinalReturnPct, expected.p05FinalReturnPct to actual.p05FinalReturnPct)
                    .forEach { (a, b) -> if (a != null && b != null) maxDeviation = maxOf(maxDeviation, kotlin.math.abs(a - b)) }
                cases++
            }
        assertEquals(7 * 4 * 6 * 3 * 2, cases)
        assertEquals(0.0, maxDeviation, 0.0)
    }

    @Test
    fun v3TrialCapIsTheSharedPolicyWithExtendedOptIn() {
        val trades = tradeSets().getValue("mixed120")
        assertEquals(MonteCarloPolicy.DEFAULT_MAX_RUNS, ResearchEvolution.monteCarlo(trades, 100_000.0, 20_000, 1L, false).trials)
        val extended = ResearchEvolution.monteCarlo(trades, 100_000.0, 20_000, 1L, false, allowExtendedRuns = true)
        assertEquals(20_000, extended.trials)
        // With the opt-in, the 20,000-trial result is identical to the pre-R01 implementation.
        assertEquals(legacyV3MonteCarlo(trades, 100_000.0, 20_000, 1L, false), extended)
    }

    @Test
    fun p23AndV4CostModelsGiveIdenticalFills() {
        val canonical = ExecutionCosts(spreadTicks = 1.5, tickSize = 0.0001, commissionPerUnit = 0.02, commissionPerTrade = 3.0, slippagePct = 0.03, swapPerBar = 0.1, latencyBars = 1)
        val wrapper = CostModel(canonical, tickSize = 0.0001, source = "fixture", asOfMs = 1L)
        val v4 = CostModelV4(1.5, 0.0001, 0.02, 3.0, 0.03, 0.1, 1, "fixture")
        for (c in listOf(wrapper.toExecutionCosts(), v4.toExecutionCosts()!!)) {
            for (price in listOf(1.0835, 100.0, 64_000.0)) for (dir in listOf(Direction.LONG, Direction.SHORT)) for (entry in listOf(true, false)) {
                assertEquals(canonical.fillPrice(price, dir, entry), c.fillPrice(price, dir, entry), 0.0)
            }
            assertEquals(canonical.commission(12.0, 100.0), c.commission(12.0, 100.0), 0.0)
        }
        assertNull(v4.copy(tickSize = null).toExecutionCosts())
    }

    @Test
    fun v4HypothesisMapsOntoCanonicalWithoutDroppingFields() {
        val v4 = V4Hypothesis(
            hypothesisId = "h1", researchQuestion = "Q?", marketCondition = "RANGE", targetInstrument = "EURUSD", targetTimeframe = "1H",
            observationWindow = "240 bars", hypothesisStatement = "Statement", expectedBehavior = "Effect", alternativeExplanation = "Noise",
            requiredData = listOf("ohlcv"), entryLogic = "entry", exitLogic = "exit", invalidationLogic = "invalid",
            evaluationMetrics = listOf("expectancyR", "tradeCount"), baselineStrategy = "base@1", experimentPlan = "plan",
            transactionCostModel = "explicit", acceptanceCriteria = listOf("acc"), rejectionCriteria = listOf("rej"),
            createdAtMs = 123L, strategyVersion = "base@1", regime = "RANGE", counterHypothesis = "counter",
        )
        val h = v4.toCanonicalHypothesis()
        assertEquals("h1", h.id)
        assertEquals(V4_TEMPLATE_ID, h.templateId)
        assertEquals("Statement", h.proposedExplanation)
        assertEquals("Effect", h.expectedMeasurableEffect)
        assertEquals(listOf("acc"), h.acceptanceCriteria)
        assertEquals(listOf("rej"), h.rejectionCriteria)
        assertEquals(123L, h.createdAtEpochMs)
        assertTrue(h.templateConfigurations.containsAll(listOf("entryLogic=entry", "exitLogic=exit", "invalidationLogic=invalid", "targetInstrument=EURUSD", "evaluationMetrics=expectancyR|tradeCount")))
        assertTrue(h.limitations.any { it.contains("Noise") } && h.limitations.any { it.contains("counter") })
        assertTrue(h.dataFeasibility.startsWith("UNASSESSED"))
        val card = h.toScenarioCard()
        assertEquals("—", card.probabilityLabel)
        assertFalse(card.isCalibrated)
    }

    /** Verbatim pre-R01 `ResearchEvolution.monteCarlo` (commit b61b08d; reference only, do not edit). */
    private fun legacyV3MonteCarlo(trades: List<SimulatedTrade>, initialEquity: Double, trials: Int, seed: Long, isSynthetic: Boolean): MonteCarloResult {
        val safeTrials = trials.coerceIn(10, 20_000)
        if (trades.isEmpty() || initialEquity <= 0.0) {
            return MonteCarloResult(
                safeTrials, seed, trades.size, null, null, null, null, ResearchVerdict.INSUFFICIENT_DATA,
"No closed simulated trades: Monte Carlo cannot be computed (INSUFFICIENT_DATA). No outcome distribution is fabricated; any resampled fraction is a historical sample statistic, not a forecast probability.",
            )
        }
        val rng = Random(seed)
        val pnls = DoubleArray(trades.size) { trades[it].netPnl }
        val outcomes = DoubleArray(safeTrials) { _ ->
            var sum = 0.0
            for (i in 0 until trades.size) sum += pnls[rng.nextInt(pnls.size)]
            sum / initialEquity * 100.0
        }
        val sorted = outcomes.sorted()
        fun pct(q: Double): Double = sorted[((sorted.size - 1) * q).toInt().coerceIn(0, sorted.lastIndex)]
        val negFraction = sorted.count { it < 0.0 }.toDouble() / sorted.size
        val insufficient = trades.size < 10
        val verdict = when {
            insufficient -> ResearchVerdict.INSUFFICIENT_DATA
            isSynthetic -> ResearchVerdict.INCONCLUSIVE
            pct(0.05) > 0.0 -> ResearchVerdict.PASS
            else -> ResearchVerdict.FAIL
        }
        val note = buildString {
            append("Bootstrap resampling of ${trades.size} closed simulated trades with replacement ($safeTrials trials, seed=$seed). ")
            append("Negative-outcome fraction is a historical sample statistic, not a forecast probability. ")
            append(if (isSynthetic) "Synthetic fixture trades: INCONCLUSIVE; cannot establish edge." else "Non-synthetic supplied data only; still not live-performance proof.")
        }
        return MonteCarloResult(
            trials = safeTrials, seed = seed, tradeCount = trades.size,
            medianFinalReturnPct = if (insufficient) null else pct(0.5),
            p05FinalReturnPct = if (insufficient) null else pct(0.05),
            p95FinalReturnPct = if (insufficient) null else pct(0.95),
            negativeReturnSampleFraction = if (insufficient) null else negFraction,
            verdict = verdict, note = note,
        )
    }
}
