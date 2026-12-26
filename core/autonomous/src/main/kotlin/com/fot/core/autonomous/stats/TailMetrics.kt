package com.fot.core.autonomous.stats

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

/** Tail-risk metrics. Every field is null when it cannot be computed (never 0 in its place). */
@Serializable
data class TailMetricsSnapshot(
    /** Mean of the worst 5% of per-trade net P&L (a loss is negative). */
    val cvar95PerTrade: Double? = null,
    val cvar99PerTrade: Double? = null,
    /** Mean of the worst 5% of per-period (bar-to-bar) equity returns, in percent. */
    val cvar95PerPeriodPct: Double? = null,
    val cvar99PerPeriodPct: Double? = null,
    val tradeSkewness: Double? = null,
    val tradeExcessKurtosis: Double? = null,
    /** Worst five trades by net P&L, most negative first. */
    val worstTrades: List<Double>? = null,
    /** Ulcer index of the equity curve (√ mean of squared percentage drawdowns). */
    val ulcerIndex: Double? = null,
    /** Trades per evaluated period (bar). */
    val tradesPerPeriod: Double? = null,
)

/**
 * Historical (non-parametric) expected shortfall: the mean of the worst ⌈(1 − α)·n⌉ outcomes —
 * Acerbi, C. and Tasche, D. (2002), "On the coherence of expected shortfall", J. Banking & Finance.
 * The Ulcer index follows Martin and McCann (1989).
 */
object TailMetrics {
    fun cvar(values: DoubleArray, confidence: Double): Double? {
        if (values.isEmpty() || !StatMath.allFinite(values) || confidence <= 0.0 || confidence >= 1.0) return null
        val sorted = values.sortedArray()
        // 1.0 - 0.95 is a little more than 0.05, which would count one outcome too many for 100 trades.
        val k = kotlin.math.ceil((1.0 - confidence) * sorted.size - 1e-9).toInt().coerceIn(1, sorted.size)
        var s = 0.0
        for (i in 0 until k) s += sorted[i]
        return s / k
    }

    fun ulcerIndex(equityCurve: DoubleArray): Double? {
        if (equityCurve.size < 2 || !StatMath.allFinite(equityCurve) || equityCurve.any { it <= 0.0 }) return null
        var peak = equityCurve[0]
        var s = 0.0
        for (e in equityCurve) {
            if (e > peak) peak = e
            val dd = (e - peak) / peak * 100.0
            s += dd * dd
        }
        return sqrt(s / equityCurve.size)
    }

    fun compute(tradeNetPnl: DoubleArray, equityCurve: DoubleArray, periods: Int): TailMetricsSnapshot {
        val periodReturns = if (equityCurve.size >= 2 && equityCurve.all { it.isFinite() && it > 0.0 }) {
            DoubleArray(equityCurve.size - 1) { (equityCurve[it + 1] / equityCurve[it] - 1.0) * 100.0 }
        } else DoubleArray(0)
        val trades = tradeNetPnl.takeIf { StatMath.allFinite(it) } ?: DoubleArray(0)
        return TailMetricsSnapshot(
            cvar95PerTrade = if (trades.size >= 20) cvar(trades, 0.95) else null,
            cvar99PerTrade = if (trades.size >= 100) cvar(trades, 0.99) else null,
            cvar95PerPeriodPct = if (periodReturns.size >= 20) cvar(periodReturns, 0.95) else null,
            cvar99PerPeriodPct = if (periodReturns.size >= 100) cvar(periodReturns, 0.99) else null,
            tradeSkewness = StatMath.skewness(trades).takeIf { it.isFinite() },
            tradeExcessKurtosis = StatMath.kurtosis(trades).takeIf { it.isFinite() }?.minus(3.0),
            worstTrades = if (trades.isEmpty()) null else trades.sortedArray().take(5),
            ulcerIndex = ulcerIndex(equityCurve),
            tradesPerPeriod = if (periods > 0) trades.size.toDouble() / periods else null,
        )
    }
}
