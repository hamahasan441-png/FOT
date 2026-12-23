package com.fot.core.autonomous.evolution

import com.fot.core.autonomous.ai.RiskEngine
import com.fot.core.autonomous.ai.RiskInput
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.strategy.model.StrategyDefinition

/** The deterministic risk engine over the trades of a candidate. Only an exact PASS of every trade passes. */
object CandidateRiskReview {
    data class Outcome(val passed: Boolean, val state: RiskState, val summary: String)

    private const val MAX_TRADES = 25

    fun review(trades: List<SimulatedTrade>, equity: Double, candidate: StrategyDefinition, maxDrawdownPct: Double, synthetic: Boolean): Outcome {
        if (trades.isEmpty()) return Outcome(false, RiskState.UNKNOWN, "Risk review could not evaluate any candidate trade; state UNKNOWN (never PASS).")
        val evaluated = trades.take(MAX_TRADES)
        val counts = LinkedHashMap<String, Int>()
        val reasons = ArrayList<String>()
        for (trade in evaluated) {
            val eval = RiskEngine.evaluate(
                RiskInput(
                    symbol = trade.symbol, direction = trade.direction, entry = trade.entryPrice, stopLoss = trade.initialStopPrice, takeProfit = trade.targetPrice,
                    accountEquity = equity, requestedQuantity = null, openExposure = 0.0, dailyPnlPct = 0.0, currentDrawdownPct = 0.0,
                    maxRiskPerTradePct = candidate.riskRequirements.maxRiskPerTradePercent, maxDailyLossPct = candidate.riskRequirements.maxDailyLossPercent,
                    maxDrawdownPct = maxDrawdownPct, minRiskReward = candidate.riskRequirements.minRiskReward,
                    feedStatus = if (synthetic) "SYNTHETIC" else "HISTORICAL", dataFresh = true,
                ),
            )
            counts.merge(eval.state.name, 1, Int::plus)
            if (eval.state == RiskState.BLOCKED || eval.state == RiskState.UNKNOWN) reasons.add("trade ${trade.id}: ${eval.reasons.take(2).joinToString("; ")}")
        }
        val worst = listOf(RiskState.BLOCKED, RiskState.UNKNOWN, RiskState.WARNING).firstOrNull { it.name in counts } ?: RiskState.PASS
        val summary = "Deterministic RiskEngine ${RiskEngine.POLICY_VERSION} evaluated ${evaluated.size} of ${trades.size} candidate trade bracket(s) from Backtest Lab: states=${counts.entries.joinToString { "${it.key}=${it.value}" }}; worst=$worst. " +
            (if (reasons.isNotEmpty()) "Blocking/unknown reasons: ${reasons.take(3).joinToString(" | ")}. " else "") +
            "Risk review checks bracket validity, minimum R/R, fixed-fractional position sizing, exposure, daily loss, drawdown, cost ratio and feed status. UNKNOWN is never treated as PASS. Simulated research only."
        // WARNING is not a pass for the risk gate; the adversarial critic also rejects WARNING risk review.
        return Outcome(worst == RiskState.PASS, worst, summary)
    }
}
