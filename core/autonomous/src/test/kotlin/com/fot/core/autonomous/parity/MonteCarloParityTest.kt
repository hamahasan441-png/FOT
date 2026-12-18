package com.fot.core.autonomous.parity

import com.fot.core.autonomous.execution.MonteCarloEngine
import com.fot.core.autonomous.execution.MonteCarloPolicy
import com.fot.core.autonomous.execution.MonteCarloResult
import com.fot.core.autonomous.execution.SimulatedTrade
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * V5 R01: the consolidated [MonteCarloEngine.simulate] must reproduce the pre-R01 implementation
 * exactly. [legacySimulate] is a verbatim copy of that implementation (commit b61b08d).
 */
class MonteCarloParityTest {
    private val seeds = listOf(0L, 7L, 42L, 20261216L, -3L)
    private val runCounts = listOf(-1, 0, 1, 2, 12, 100, 2000, 5000)

    @Test
    fun canonicalSimulateMatchesPreR01ImplementationExactly() {
        var cases = 0
        for ((name, trades) in R01Fixtures.tradeSets()) for (seed in seeds) for (runs in runCounts) {
            val expected = legacySimulate(trades, runs, seed)
            val actual = MonteCarloEngine.simulate(trades, runs, seed)
            assertEquals("$name seed=$seed runs=$runs", expected, actual)
            cases++
        }
        assertEquals(6 * 5 * 8, cases)
    }

    @Test
    fun equityViewCapsRunsByPolicyAndReportsNullRFields() {
        val trades = R01Fixtures.tradeSets().getValue("mixed40")
        val capped = MonteCarloEngine.simulateEquityReturns(trades, 100_000.0, 50_000, 1L)!!
        assertEquals(MonteCarloPolicy.DEFAULT_MAX_RUNS, capped.runs)
        val extended = MonteCarloEngine.simulateEquityReturns(trades, 100_000.0, 50_000, 1L, allowExtendedRuns = true)!!
        assertEquals(MonteCarloPolicy.EXTENDED_MAX_RUNS, extended.runs)
        assertNull(capped.meanTotalR)
        assertEquals(100_000.0, capped.initialEquity!!, 0.0)
        assertTrue(capped.p05FinalReturnPct!! <= capped.medianFinalReturnPct!! && capped.medianFinalReturnPct!! <= capped.p95FinalReturnPct!!)
        assertNull(MonteCarloEngine.simulateEquityReturns(emptyList(), 100_000.0, 10, 1L))
        assertNull(MonteCarloEngine.simulateEquityReturns(trades, 0.0, 10, 1L))
    }

    @Test
    fun persistedPreR01MonteCarloJsonStillLoads() {
        val old = """{"runs":12,"tradeCount":3,"seed":5,"meanTotalR":1.5,"p05TotalR":-0.5,"p50TotalR":1.4,"p95TotalR":3.0,"probabilityOfLoss":0.25,"medianMaxDrawdownR":0.7,"worstMaxDrawdownR":2.1,"note":"old"}"""
        val decoded = Json.decodeFromString(MonteCarloResult.serializer(), old)
        assertEquals(0.25, decoded.probabilityOfLoss!!, 0.0)
        assertNull(decoded.medianFinalReturnPct)
        assertNull(decoded.initialEquity)
        val roundTrip = Json.decodeFromString(MonteCarloResult.serializer(), Json.encodeToString(MonteCarloResult.serializer(), decoded))
        assertEquals(decoded, roundTrip)
    }

    @Test
    fun negativeShareLabelIsNotAProbabilityClaim() {
        assertTrue(MonteCarloPolicy.NEGATIVE_SHARE_LABEL.contains("not a forecast"))
        assertTrue(!MonteCarloPolicy.NEGATIVE_SHARE_LABEL.contains("probability", ignoreCase = true))
    }

    /** Verbatim pre-R01 `MonteCarloEngine.simulate` (reference only; do not edit). */
    private fun legacySimulate(trades: List<SimulatedTrade>, runs: Int, seed: Long): MonteCarloResult {
        val sample = trades.map { it.rMultiple }.filter { it.isFinite() }
        if (sample.isEmpty() || runs <= 0) {
            return MonteCarloResult(
                runs = 0, tradeCount = sample.size, seed = seed, meanTotalR = null, p05TotalR = null, p50TotalR = null,
                p95TotalR = null, probabilityOfLoss = null, medianMaxDrawdownR = null, worstMaxDrawdownR = null,
                note = "No out-of-sample trades: Monte Carlo bootstrap was not performed.",
            )
        }
        val cappedRuns = runs.coerceIn(1, 2000)
        val rng = Random(seed)
        val totals = DoubleArray(cappedRuns)
        val maxDds = DoubleArray(cappedRuns)
        var lossRuns = 0
        for (run in 0 until cappedRuns) {
            var total = 0.0
            var peak = 0.0
            var maxDd = 0.0
            for (i in sample.indices) {
                val r = sample[rng.nextInt(sample.size)]
                total += r
                if (total > peak) peak = total
                val dd = peak - total
                if (dd > maxDd) maxDd = dd
            }
            totals[run] = total
            maxDds[run] = maxDd
            if (total < 0.0) lossRuns++
        }
        totals.sort()
        maxDds.sort()
        fun percentile(sorted: DoubleArray, p: Double): Double {
            val idx = ((sorted.size - 1) * p).toInt().coerceIn(0, sorted.size - 1)
            return sorted[idx]
        }
        return MonteCarloResult(
            runs = cappedRuns, tradeCount = sample.size, seed = seed, meanTotalR = totals.average(),
            p05TotalR = percentile(totals, 0.05), p50TotalR = percentile(totals, 0.50), p95TotalR = percentile(totals, 0.95),
            probabilityOfLoss = lossRuns.toDouble() / cappedRuns, medianMaxDrawdownR = percentile(maxDds, 0.50),
            worstMaxDrawdownR = maxDds.last(),
            note = "Bootstrap resampling of out-of-sample trade R multiples with replacement ($cappedRuns runs, seed $seed). Assumes trades are independent; path ordering and regime clustering are not modelled.",
        )
    }
}
