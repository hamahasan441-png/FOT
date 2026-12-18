package com.fot.core.autonomous.parity

import com.fot.core.autonomous.execution.ExecutionFill
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.model.Direction
import kotlin.random.Random

/** Deterministic trade fixtures for the V5 R01 parity tests. */
object R01Fixtures {
    fun trade(i: Int, netPnl: Double, rMultiple: Double): SimulatedTrade = SimulatedTrade(
        id = "t$i", symbol = "EURUSD", timeframeLabel = "1H", strategyId = "parity", strategyVersion = "1.0.0",
        direction = if (i % 2 == 0) Direction.LONG else Direction.SHORT,
        entrySignalIndex = i, entryIndex = i + 1, exitIndex = i + 3, entryTimeMs = i * 1_000L, exitTimeMs = i * 1_000L + 3_000L,
        entryPrice = 100.0, exitPrice = 101.0, initialStopPrice = 99.0, finalStopPrice = 99.0, targetPrice = 102.0,
        quantity = 10.0, riskPerUnit = 1.0, initialRiskAmount = 10.0, grossPnl = netPnl, commission = 0.0,
        spreadCost = 0.0, slippageCost = 0.0, swapCost = 0.0, netPnl = netPnl, rMultiple = rMultiple,
        exitReason = "TEST", ambiguousIntrabar = false, intrabarAssumption = "", maeR = null, mfeR = null,
        durationBars = 2, entryRegime = "UNKNOWN", partialExited = false,
        fills = listOf(ExecutionFill(i + 1, 0L, 100.0, 10.0, "ENTRY", 0.0, 0.0, 0.0, "ENTRY", 1.0)),
    )

    /** Trade lists: empty, one trade, all-negative, mixed, a large sample and one with non-finite R. */
    fun tradeSets(): Map<String, List<SimulatedTrade>> {
        val rng = Random(9)
        val mixed = (0 until 40).map { val r = rng.nextDouble(-1.5, 2.5); trade(it, r * 120.0, r) }
        val large = (0 until 400).map { val r = rng.nextDouble(-1.0, 1.4); trade(it, r * 75.0, r) }
        return linkedMapOf(
            "empty" to emptyList(),
            "single" to listOf(trade(0, 50.0, 0.5)),
            "allNegative" to (0 until 12).map { trade(it, -10.0 - it, -0.1 - it * 0.05) },
            "mixed40" to mixed,
            "large400" to large,
            "withNonFiniteR" to mixed.take(15) + trade(99, 10.0, Double.NaN) + trade(100, 5.0, Double.POSITIVE_INFINITY),
        )
    }
}
