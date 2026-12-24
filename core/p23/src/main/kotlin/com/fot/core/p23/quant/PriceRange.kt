package com.fot.core.p23.quant

import com.fot.core.autonomous.stats.StatMath
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * How far the close goes from its place in [ahead] bars, up and down alike, in [share] of the cases. It says nothing about
 * the direction.
 *
 * The width is one of the earlier moves of the same length. Which one follows the misses: a miss makes the next range
 * wider, a hit makes it a little narrower (adaptive conformal inference, Gibbs and Candès 2021). Calm and wild weeks come
 * in groups, so without this the range was clearly too narrow at a third of all times 1 bar ahead.
 *
 * The rule and its numbers were chosen on eight crypto markets with 10,000 bars each on 1H and 4H; other kinds of market
 * were not tried. Asked for 80 %, it held in 78 to 80 % of the last cases 1 to 42 bars ahead, and in 73 to 81 % of the few
 * cases 100 and 200 bars ahead. The step `range` of RealDataCheck repeats this.
 */
class PriceRange private constructor(
    /** The close that the range starts from. */
    val from: Double,
    val ahead: Int,
    val share: Double,
    /** Largest change of the logarithm of the price that is still inside. */
    val width: Double,
    /** Bars that the width is taken from. */
    val bars: Int,
    /** How often a range from earlier bars only was checked in the later half, and how often it held. These cases do not overlap. */
    val checked: Int,
    val held: Int,
) {
    val low: Double get() = from * exp(-width)
    val high: Double get() = from * exp(width)

    /** False when it held so rarely that this happens by chance in less than 5 % of the checks. Then the market moves far more than before. */
    val fits: Boolean get() = checked == 0 || atMost(held, checked, share) >= 0.05

    companion object {
        const val SHARE = 0.8
        const val MIN_CASES = 20

        /** The range after [ahead] bars, or null when the closes hold fewer than [MIN_CASES] cases that do not overlap. */
        fun of(closes: List<Double>, ahead: Int, share: Double = SHARE): PriceRange? {
            require(ahead >= 1 && share > 0 && share < 1)
            val logs = DoubleArray(closes.size) { ln(closes[it]) }
            val last = logs.lastIndex
            if (last < MIN_CASES.toLong() * ahead) return null
            // The part [level] of all moves that were complete at the bar [end] is not wider.
            fun width(end: Int, level: Double): Double {
                val from = max(0, end - max(1_000, MIN_CASES * ahead))
                return StatMath.quantileSorted(DoubleArray(end - ahead - from + 1) { abs(logs[from + it + ahead] - logs[from + it]) }.apply { sort() }, level)
            }
            val starts = generateSequence(last - ahead) { it - ahead }.takeWhile { it >= max(ahead, closes.size / 2) }.take(MAX_CHECKS).toList().asReversed()
            var level = share
            var held = 0
            for (start in starts) {
                val inside = abs(logs[start + ahead] - logs[start]) <= width(start, level)
                if (inside) held++
                level = (level + STEP * (if (inside) share - 1 else share)).coerceIn(0.0, 1.0)
            }
            return PriceRange(closes[last], ahead, share, width(last, level), minOf(last, max(1_000, MIN_CASES * ahead)), starts.size, held)
        }

        private const val MAX_CHECKS = 500
        /** How fast the level follows the misses. Smaller steps were refused more often, larger ones were less exact 24 and 42 bars ahead. */
        private const val STEP = 0.02

        /** The chance of at most [held] hits in [n] independent tries with the chance [p]. */
        internal fun atMost(held: Int, n: Int, p: Double): Double {
            var term = n * ln(1 - p)
            var sum = exp(term)
            for (k in 1..held) {
                term += ln((n - k + 1.0) / k) + ln(p / (1 - p))
                sum += exp(term)
            }
            return minOf(sum, 1.0)
        }
    }
}
