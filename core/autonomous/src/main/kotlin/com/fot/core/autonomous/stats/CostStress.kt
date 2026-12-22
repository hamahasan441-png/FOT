package com.fot.core.autonomous.stats

import com.fot.core.autonomous.execution.ExecutionCosts
import kotlinx.serialization.Serializable

@Serializable
data class CostStressCell(val costMultiple: Double, val extraSlippageTicks: Int, val netReturn: Double?)

@Serializable
data class CostStressResult(
    val cells: List<CostStressCell>,
    /** Largest tested cost multiple (at zero extra slippage) that still has a positive net return; null when even the cheapest fails or nothing was computed. */
    val breakEvenCostMultiple: Double?,
    val verdict: StatVerdict,
)

/**
 * Cost and slippage stress: costs × {0.5, 1, 1.5, 2, 3} and slippage + {0, 1, 2, 4} ticks per fill.
 * Extra ticks are applied as additional spread (each fill pays half the spread, so +k ticks per
 * fill is +2k spread ticks). [evaluate] re-runs the strategy with the stressed costs and returns
 * its net return, or null when the run produced no result.
 */
object CostStress {
    const val METHOD = "COST_STRESS"
    val COST_MULTIPLES = listOf(0.5, 1.0, 1.5, 2.0, 3.0)
    val EXTRA_TICKS = listOf(0, 1, 2, 4)

    fun stressed(base: ExecutionCosts, multiple: Double, extraTicks: Int): ExecutionCosts = base.copy(
        spreadTicks = base.spreadTicks * multiple + 2.0 * extraTicks,
        commissionPerUnit = base.commissionPerUnit * multiple,
        commissionPerTrade = base.commissionPerTrade * multiple,
        commissionPct = base.commissionPct * multiple,
        slippagePct = base.slippagePct * multiple,
        swapPerBar = base.swapPerBar * multiple,
    )

    fun run(base: ExecutionCosts, policy: StatPolicy = StatPolicy.DEFAULT, sampleSize: Int, evaluate: (ExecutionCosts) -> Double?): CostStressResult {
        val cells = ArrayList<CostStressCell>()
        for (m in COST_MULTIPLES) for (k in EXTRA_TICKS) {
            val value = runCatching { evaluate(stressed(base, m, k)) }.getOrNull()?.takeIf { it.isFinite() }
            cells.add(CostStressCell(m, k, value))
        }
        val zeroSlip = cells.filter { it.extraSlippageTicks == 0 }
        if (zeroSlip.any { it.netReturn == null }) {
            return CostStressResult(cells, null, StatVerdict.inconclusive(METHOD, policy, sampleSize, "At least one stressed run produced no result."))
        }
        val breakEven = zeroSlip.filter { (it.netReturn ?: 0.0) > 0.0 }.maxOfOrNull { it.costMultiple }
        val verdict = when {
            sampleSize < policy.minTrades -> StatVerdict.inconclusive(METHOD, policy, sampleSize, "Fewer than ${policy.minTrades} trades.", breakEven)
            breakEven == null -> StatVerdict(METHOD, StatOutcome.FAIL, null, policy.version, sampleSize, "Not profitable even at 0.5× costs.")
            else -> StatVerdict.judge(
                METHOD, policy, sampleSize, breakEven, { it >= policy.minBreakEvenCostMultiple },
                "Still profitable at ${breakEven}× costs.",
                "Profitability disappears above ${breakEven}× costs (policy requires ${policy.minBreakEvenCostMultiple}×).",
            )
        }
        return CostStressResult(cells, breakEven, verdict)
    }
}
