package com.fot.core.autonomous.execution

import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.sqrt

/** Documentation for every metric reported by the Backtest Lab. */
data class MetricDefinition(
    val key: String,
    val title: String,
    val formula: String,
    val limitations: String,
)

object MetricDefinitions {
    val all: List<MetricDefinition> = listOf(
        MetricDefinition("totalReturnPct", "Total return", "(finalEquity - initialEquity) / initialEquity * 100", "Single synthetic path; not a forecast and not annualized unless stated."),
        MetricDefinition("netReturnPct", "Net return after costs", "sum(netPnl) / initialEquity * 100", "Includes modelled spread, slippage, commission and swap; equals total return when there are no external cash flows."),
        MetricDefinition("winRatePct", "Win rate", "winning trades / closed trades * 100", "Does not measure payoff size; high win rate can hide large losses."),
        MetricDefinition("lossRatePct", "Loss rate", "losing trades / closed trades * 100", "Zero-PnL trades are neither wins nor losses."),
        MetricDefinition("profitFactor", "Profit factor", "gross profit / gross loss", "Undefined (null) with no losing trades; sensitive to one outlier."),
        MetricDefinition("expectancy", "Expectancy (currency)", "sum(netPnl) / tradeCount", "Sample-size dependent; small samples are noise."),
        MetricDefinition("expectancyR", "Expectancy (R)", "mean(netPnl / initialRiskAmount)", "R uses planned initial risk; partial fills and gaps can change realized risk."),
        MetricDefinition("avgWin", "Average win", "mean(netPnl of winning trades)", "Currency units; not comparable across instruments/sizes."),
        MetricDefinition("avgLoss", "Average loss", "mean(|netPnl| of losing trades)", "Currency units; shown as positive magnitude."),
        MetricDefinition("maxDrawdownPct", "Maximum drawdown", "max peak-to-trough decline of the mark-to-market equity curve", "Bar-close equity curve only; intrabar drawdown may be larger."),
        MetricDefinition("recoveryFactor", "Recovery factor", "totalReturnPct / maxDrawdownPct", "Undefined with zero drawdown."),
        MetricDefinition("sharpeRatio", "Sharpe ratio", "mean(per-bar equity returns) / stddev(per-bar returns) * sqrt(barsPerYear)", "No risk-free rate; assumes i.i.d. returns and a fixed bar annualization; synthetic only."),
        MetricDefinition("sortinoRatio", "Sortino ratio", "mean(per-bar equity returns) / downside deviation * sqrt(barsPerYear)", "Undefined when there are no negative bar returns; no risk-free rate."),
        MetricDefinition("calmarRatio", "Calmar ratio", "annualized return % / maxDrawdownPct", "Annualization from bar count assumes a constant bars-per-year estimate; undefined with zero drawdown."),
        MetricDefinition("avgMaeR", "Average MAE (R)", "mean(max adverse excursion in R at bar extremes)", "Derived from OHLC extremes; tick-level path unknown."),
        MetricDefinition("avgMfeR", "Average MFE (R)", "mean(max favourable excursion in R at bar extremes)", "Derived from OHLC extremes; does not imply the move was capturable."),
        MetricDefinition("avgTradeDurationBars", "Average trade duration", "mean(exitIndex - entryIndex + 1)", "Bars, not clock time; session breaks are not modelled."),
        MetricDefinition("maxConsecutiveWins", "Maximum consecutive wins", "longest streak of netPnl > 0", "Small samples make streaks unreliable."),
        MetricDefinition("maxConsecutiveLosses", "Maximum consecutive losses", "longest streak of netPnl < 0", "Small samples make streaks unreliable."),
        MetricDefinition("exposurePct", "Exposure", "bars with an open position / bars evaluated * 100", "Time-based, not capital-weighted."),
        MetricDefinition("turnover", "Turnover", "(entry notional + exit notional) / initialEquity", "Nominal notional; ignores leverage/margin rules."),
        MetricDefinition("tradeCount", "Number of trades", "count(closed trades)", "Open positions at the final bar are closed at the final close."),
        MetricDefinition("costAttribution", "Cost attribution", "commission, spread, slippage and swap totals", "Model assumptions, not actual broker fills."),
        MetricDefinition("regimePerformance", "Regime-specific performance", "metrics grouped by causal regime at entry", "Regime labels come from a causal ADX/EMA rule and are not objective facts."),
    )
}

@Serializable
data class CostAttribution(
    val commission: Double,
    val spread: Double,
    val slippage: Double,
    val swap: Double,
) {
    val total: Double get() = commission + spread + slippage + swap
}

@Serializable
data class RegimePerformance(
    val regime: String,
    val tradeCount: Int,
    val netPnl: Double,
    val winRatePct: Double?,
    val avgR: Double?,
    val totalR: Double,
)

@Serializable
data class ScenarioPerformance(
    val scenario: String,
    val description: String,
    val tradeCount: Int,
    val netPnl: Double,
    val winRatePct: Double?,
    val avgR: Double?,
)

@Serializable
data class MetricsSnapshot(
    val totalReturnPct: Double,
    val netReturnPct: Double,
    val winRatePct: Double?,
    val lossRatePct: Double?,
    val profitFactor: Double?,
    val expectancy: Double?,
    val expectancyR: Double?,
    val avgTradeR: Double?,
    val avgWin: Double?,
    val avgLoss: Double?,
    val grossProfit: Double,
    val grossLoss: Double,
    val netProfit: Double,
    val maxDrawdownPct: Double,
    val recoveryFactor: Double?,
    val sharpeRatio: Double?,
    val sortinoRatio: Double?,
    val calmarRatio: Double?,
    val avgMaeR: Double?,
    val avgMfeR: Double?,
    val avgTradeDurationBars: Double?,
    val maxTradeDurationBars: Int?,
    val maxConsecutiveWins: Int,
    val maxConsecutiveLosses: Int,
    val exposurePct: Double,
    val turnover: Double,
    val tradeCount: Int,
    val sampleSize: Int,
    val costAttribution: CostAttribution,
    val regimePerformance: Map<String, RegimePerformance>,
    val limitations: List<String>,
    /** V5 R02 tail metrics; null in reports written before R02 and when not computed. */
    val tail: com.fot.core.autonomous.stats.TailMetricsSnapshot? = null,
)

object MetricsCalculator {
    private val limitations = listOf(
        "All results come from deterministic synthetic or supplied historical OHLC candles; they are research diagnostics, not forecasts.",
        "OHLC bars cannot reveal intrabar path; stop-first is assumed when stop and target are both inside one bar.",
        "Sharpe/Sortino/Calmar use simple bar annualization without a risk-free rate and assume stationarity.",
        "Costs, latency and partial fills are explicit model assumptions, not broker-specific execution data.",
    )

    fun compute(
        initialEquity: Double,
        trades: List<SimulatedTrade>,
        equityCurve: List<Double>,
        barsEvaluated: Int,
        barsInMarket: Int,
        timeframeMinutes: Int? = null,
    ): MetricsSnapshot {
        val finalEquity = equityCurve.lastOrNull() ?: initialEquity
        val netProfit = trades.sumOf { it.netPnl }
        val totalReturnPct = if (initialEquity > 0.0) (finalEquity - initialEquity) / initialEquity * 100.0 else 0.0
        val netReturnPct = if (initialEquity > 0.0) netProfit / initialEquity * 100.0 else 0.0
        val wins = trades.filter { it.netPnl > 0.0 }
        val losses = trades.filter { it.netPnl < 0.0 }
        val winRate = if (trades.isEmpty()) null else wins.size.toDouble() / trades.size * 100.0
        val lossRate = if (trades.isEmpty()) null else losses.size.toDouble() / trades.size * 100.0
        val grossProfit = wins.sumOf { it.netPnl }
        val grossLoss = abs(losses.sumOf { it.netPnl })
        val profitFactor = if (grossLoss > 0.0) grossProfit / grossLoss else null
        val expectancy = if (trades.isEmpty()) null else netProfit / trades.size
        val avgR = if (trades.isEmpty()) null else trades.sumOf { it.rMultiple } / trades.size
        val avgWin = if (wins.isEmpty()) null else wins.sumOf { it.netPnl } / wins.size
        val avgLoss = if (losses.isEmpty()) null else abs(losses.sumOf { it.netPnl }) / losses.size

        var peak = initialEquity
        var maxDd = 0.0
        for (v in equityCurve) {
            if (v > peak) peak = v
            if (peak > 0.0) {
                val dd = (peak - v) / peak * 100.0
                if (dd > maxDd) maxDd = dd
            }
        }
        val recovery = if (maxDd > 0.0) totalReturnPct / maxDd else null

        // Per-bar equity returns for Sharpe/Sortino.
        val returns = ArrayList<Double>()
        if (equityCurve.size >= 2) {
            for (i in 1 until equityCurve.size) {
                val prev = equityCurve[i - 1]
                val cur = equityCurve[i]
                if (prev > 0.0) returns.add((cur - prev) / prev)
            }
        }
        val barsPerYear = if (timeframeMinutes != null && timeframeMinutes > 0) (365.0 * 24.0 * 60.0) / timeframeMinutes else 252.0
        val annualization = sqrt(barsPerYear.coerceAtMost(1_000_000.0))
        val meanReturn = if (returns.isEmpty()) null else returns.average()
        val stdDev = if (returns.size >= 2 && meanReturn != null) {
            sqrt(returns.sumOf { (it - meanReturn) * (it - meanReturn) } / (returns.size - 1))
        } else null
        val sharpe = if (meanReturn != null && stdDev != null && stdDev > 1e-12) meanReturn / stdDev * annualization else null
        val downside = if (returns.size >= 2) {
            val negatives = returns.filter { it < 0.0 }
            if (negatives.isEmpty()) null else sqrt(negatives.sumOf { it * it } / returns.size)
        } else null
        val sortino = if (meanReturn != null && downside != null && downside > 1e-12) meanReturn / downside * annualization else null
        val annualizedReturnPct = if (barsEvaluated > 0) totalReturnPct * (barsPerYear / barsEvaluated) else null
        val calmar = if (annualizedReturnPct != null && maxDd > 0.0) annualizedReturnPct / maxDd else null

        val maeValues = trades.mapNotNull { it.maeR }
        val mfeValues = trades.mapNotNull { it.mfeR }
        val durations = trades.map { it.durationBars }
        var maxWinStreak = 0
        var maxLossStreak = 0
        var curWin = 0
        var curLoss = 0
        for (t in trades) {
            if (t.netPnl > 0.0) {
                curWin++
                curLoss = 0
                if (curWin > maxWinStreak) maxWinStreak = curWin
            } else if (t.netPnl < 0.0) {
                curLoss++
                curWin = 0
                if (curLoss > maxLossStreak) maxLossStreak = curLoss
            } else {
                curWin = 0
                curLoss = 0
            }
        }
        val exposure = if (barsEvaluated > 0) barsInMarket.toDouble() / barsEvaluated * 100.0 else 0.0
        val turnover = if (initialEquity > 0.0) {
            trades.sumOf { t ->
                val entryNotional = t.entryPrice * t.quantity
                val exitNotional = t.fills.filter { it.side == "EXIT" }.sumOf { it.price * it.quantity }
                // The rate of the account, which is 1 in a run without one.
                val units = t.riskPerUnit * t.quantity
                (entryNotional + exitNotional) * if (units > 0.0) t.initialRiskAmount / units else 1.0
            } / initialEquity
        } else 0.0
        val costs = CostAttribution(
            commission = trades.sumOf { it.commission },
            spread = trades.sumOf { it.spreadCost },
            slippage = trades.sumOf { it.slippageCost },
            swap = trades.sumOf { it.swapCost },
        )
        val byRegime = trades.groupBy { it.entryRegime }.mapValues { (regime, list) ->
            val regimeWins = list.count { it.netPnl > 0.0 }
            RegimePerformance(
                regime = regime,
                tradeCount = list.size,
                netPnl = list.sumOf { it.netPnl },
                winRatePct = if (list.isEmpty()) null else regimeWins.toDouble() / list.size * 100.0,
                avgR = if (list.isEmpty()) null else list.sumOf { it.rMultiple } / list.size,
                totalR = list.sumOf { it.rMultiple },
            )
        }
        return MetricsSnapshot(
            totalReturnPct = totalReturnPct,
            netReturnPct = netReturnPct,
            winRatePct = winRate,
            lossRatePct = lossRate,
            profitFactor = profitFactor,
            expectancy = expectancy,
            expectancyR = avgR,
            avgTradeR = avgR,
            avgWin = avgWin,
            avgLoss = avgLoss,
            grossProfit = grossProfit,
            grossLoss = grossLoss,
            netProfit = netProfit,
            maxDrawdownPct = maxDd,
            recoveryFactor = recovery,
            sharpeRatio = sharpe,
            sortinoRatio = sortino,
            calmarRatio = calmar,
            avgMaeR = if (maeValues.isEmpty()) null else maeValues.average(),
            avgMfeR = if (mfeValues.isEmpty()) null else mfeValues.average(),
            avgTradeDurationBars = if (durations.isEmpty()) null else durations.average(),
            maxTradeDurationBars = durations.maxOrNull(),
            maxConsecutiveWins = maxWinStreak,
            maxConsecutiveLosses = maxLossStreak,
            exposurePct = exposure,
            turnover = turnover,
            tradeCount = trades.size,
            sampleSize = trades.size,
            costAttribution = costs,
            regimePerformance = byRegime,
            limitations = limitations,
            tail = com.fot.core.autonomous.stats.TailMetrics.compute(
                trades.map { it.netPnl }.toDoubleArray(),
                equityCurve.toDoubleArray(),
                barsEvaluated,
            ),
        )
    }
}

/** Deterministic causal market-regime classifier used for Backtest Lab segmentation. */
object RegimeClassifier {
    const val TRENDING_UP = "TRENDING_UP"
    const val TRENDING_DOWN = "TRENDING_DOWN"
    const val RANGE = "RANGE"
    const val TRANSITION = "TRANSITION"
    const val UNKNOWN = "UNKNOWN"

    val all: List<String> = listOf(TRENDING_UP, TRENDING_DOWN, RANGE, TRANSITION, UNKNOWN)

    fun classifySeries(candles: List<Candle>): List<String> {
        if (candles.isEmpty()) return emptyList()
        val adx = IndicatorRegistry.compute("adx", IndicatorInput(candles, mapOf("period" to 14.0)))?.output("adx") ?: List(candles.size) { null }
        val emaFast = IndicatorRegistry.compute("ema", IndicatorInput(candles, mapOf("period" to 20.0)))?.output("ema") ?: List(candles.size) { null }
        val emaSlow = IndicatorRegistry.compute("ema", IndicatorInput(candles, mapOf("period" to 50.0)))?.output("ema") ?: List(candles.size) { null }
        return List(candles.size) { i ->
            val a = adx.getOrNull(i)
            val f = emaFast.getOrNull(i)
            val s = emaSlow.getOrNull(i)
            val close = candles[i].close
            when {
                a == null || f == null || s == null || a.isNaN() || f.isNaN() || s.isNaN() -> UNKNOWN
                a >= 20.0 && f > s && close > f -> TRENDING_UP
                a >= 20.0 && f < s && close < f -> TRENDING_DOWN
                a < 18.0 -> RANGE
                else -> TRANSITION
            }
        }
    }

    fun scenarioFor(regime: String): String = when (regime) {
        TRENDING_UP -> "BULLISH"
        TRENDING_DOWN -> "BEARISH"
        else -> "NEUTRAL"
    }
}
