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
data class MarketChange(val measure: String, val now: Double, val low: Double, val middle: Double, val high: Double, val periods: Int,
    /** The answer of the test for all measures together, or null in a record from before there was one. */
    val changed: Boolean? = null) {
    val unusual: Boolean get() = changed ?: (now < low || now > high)
}

/**
 * Has the market changed? The history is cut into periods as long as the recent one. No fixed threshold says what is
 * much. Several measures are looked at, and one of many is soon outside of everything before. So each period, the
 * recent one like all others, is described by the measure in which it is furthest from the middle, and a measure
 * counts as unusual only when it is further out than any earlier period was in any measure. When nothing changed,
 * that happens in one of (periods + 1) comparisons, however many measures there are.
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
        val names = now.keys.filter { name -> now.getValue(name).isFinite() && earlier.all { it.getValue(name).isFinite() } }
        // The recent period takes part in the middle and in the usual distance, so that it is one of many when nothing changed.
        val far = names.map { name ->
            val all = earlier.map { it.getValue(name) } + now.getValue(name)
            val middle = median(all)
            val usual = median(all.map { abs(it - middle) })
            all.map { val d = abs(it - middle); if (d == 0.0) 0.0 else d / usual }
        }
        val most = (0 until count).maxOf { p -> far.maxOfOrNull { it[p] } ?: 0.0 }
        return names.mapIndexed { m, name ->
            val all = earlier.map { it.getValue(name) }.sorted()
            MarketChange(name, now.getValue(name), all.first(), all[all.size / 2], all.last(), count, changed = far[m].last() > most)
        }
    }

    private fun median(values: List<Double>): Double = values.sorted().let { if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 }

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
