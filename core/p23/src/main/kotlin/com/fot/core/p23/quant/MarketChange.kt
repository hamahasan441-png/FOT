package com.fot.core.p23.quant

import com.fot.core.autonomous.execution.RegimeClassifier
import com.fot.core.autonomous.stats.StatMath
import com.fot.core.model.Candle
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/** One property of the latest bars against every earlier period of the same length. */
@Serializable
data class MarketChange(val measure: String, val now: Double, val low: Double, val middle: Double, val high: Double, val periods: Int) {
    /** Outside of everything that happened in the earlier periods. */
    val unusual: Boolean get() = now < low || now > high
}

/**
 * Has the market changed? The history is cut into periods as long as the recent one. No fixed threshold
 * says what is much: a value counts as unusual only when none of the earlier periods had it. When nothing
 * changed, that still happens once in (periods + 1) / 2 comparisons.
 */
object MarketChanges {
    const val MIN_PERIODS = 20
    private const val MIN_BARS = 200

    /** Empty when there are too few bars for [MIN_PERIODS] periods. */
    fun compare(history: List<Candle>, recent: List<Candle>): List<MarketChange> {
        val length = minOf(recent.size, history.size / MIN_PERIODS)
        if (length < MIN_BARS) return emptyList()
        val now = measures(recent.takeLast(length))
        // Only full periods, the newest ones.
        val count = history.size / length
        val start = history.size - count * length
        val earlier = List(count) { p -> measures(history.subList(start + p * length, start + (p + 1) * length)) }
        return now.map { (name, value) ->
            val all = earlier.map { it.getValue(name) }.sorted()
            MarketChange(name, value, all.first(), all[all.size / 2], all.last(), count)
        }.filter { listOf(it.now, it.low, it.middle, it.high).all(Double::isFinite) }
    }

    private fun measures(bars: List<Candle>): Map<String, Double> {
        val moves = DoubleArray(bars.size - 1) { ln(bars[it + 1].close / bars[it].close) }
        val mean = moves.average()
        val size = sqrt(moves.sumOf { (it - mean) * (it - mean) } / moves.size)
        val regimes = RegimeClassifier.classifySeries(bars).filter { it != RegimeClassifier.UNKNOWN }
        return linkedMapOf(
            "Size of a move in %" to size * 100,
            "Range of a bar in %" to bars.sumOf { (it.high - it.low) / it.close } / bars.size * 100,
            "Memory of the moves" to StatMath.autocorrelation(moves, 1),
            "Net distance in usual moves" to if (size == 0.0) 0.0 else abs(moves.sum()) / (size * sqrt(moves.size.toDouble())),
            "Share of bars in a trend" to if (regimes.isEmpty()) Double.NaN else regimes.count { it == RegimeClassifier.TRENDING_UP || it == RegimeClassifier.TRENDING_DOWN }.toDouble() / regimes.size,
        )
    }
}
