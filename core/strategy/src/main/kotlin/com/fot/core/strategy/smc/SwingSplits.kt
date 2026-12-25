package com.fot.core.strategy.smc

import com.fot.core.model.Candle
import com.fot.core.model.Direction

/**
 * Two markets that usually move alike disagree at a swing: one went beyond its earlier swing and the other one did not.
 * Traders call it SMT divergence. It is a comparison of prices and says nothing about who traded.
 */
data class SwingSplit(
    /** The side that it speaks for. Highs that disagree speak for a fall, lows for a rise. */
    val side: Direction,
    /** The two swings on the chart. */
    val fromIndex: Int, val index: Int,
    /** The bar at whose close the second swing was confirmed. Before it nobody could know. */
    val knownIndex: Int,
    /** True when the market on the chart went further, false when the other one did. */
    val chartWent: Boolean,
)

object SwingSplits {
    /**
     * [other] has the bar of the other market for each bar of the chart, or null when it did not trade then. With [alike]
     * false the two usually move against each other, so its lows are compared with the highs of the chart.
     */
    fun find(chart: List<Candle>, other: List<Candle?>, alike: Boolean = true, lookback: Int = SmcDetector.DEFAULT_SWING_LOOKBACK): List<SwingSplit> {
        require(chart.size == other.size) { "Every bar of the chart needs its place in the other market." }
        val swings = SmcDetector.findSwings(chart, lookback)
        return listOf(true, false).flatMap { high ->
            swings.filter { it.isHigh == high }.zipWithNext().mapNotNull { (a, b) ->
                val before = extreme(other, a.index, lookback, high == alike) ?: return@mapNotNull null
                val after = extreme(other, b.index, lookback, high == alike) ?: return@mapNotNull null
                if (a.price == b.price || before == after) return@mapNotNull null
                val went = if (high) b.price > a.price else b.price < a.price
                val otherWent = if (high == alike) after > before else after < before
                if (went == otherWent) null else SwingSplit(if (high) Direction.SHORT else Direction.LONG, a.index, b.index, b.index + lookback, went)
            }
        }.sortedWith(compareBy({ it.knownIndex }, { it.side.ordinal }))
    }

    /** The highest or lowest price around a swing of the chart. Null when the other market has a hole there. */
    private fun extreme(bars: List<Candle?>, index: Int, lookback: Int, high: Boolean): Double? {
        val around = bars.subList(index - lookback, index + lookback + 1)
        if (around.any { it == null }) return null
        return if (high) around.maxOf { it!!.high } else around.minOf { it!!.low }
    }
}
