package com.fot.core.p23.quant

import com.fot.core.autonomous.stats.StatMath
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * How far the close was from an earlier close after [ahead] bars, up and down alike, in [share] of the cases. It says
 * nothing about the direction.
 *
 * The rule was chosen on eight crypto markets with 10,000 bars each on 1H and 4H. Asked for 80 %, it held in 79 to 81 %
 * of the later cases 6 and 24 bars ahead, and in 76 to 80 % 42 bars ahead. A width that follows the latest volatility did
 * not make it better, and 500 to 1,000 bars of history were better than 4,000. The step `range` of RealDataCheck repeats this.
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

    /** False when it held so rarely that this happens by chance in less than 5 % of the checks. Then the market moves more than before. */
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
            // Every change that was complete at the bar [end].
            fun width(end: Int): Double {
                val from = max(0, end - max(1_000, MIN_CASES * ahead))
                return StatMath.quantileSorted(DoubleArray(end - ahead - from + 1) { abs(logs[from + it + ahead] - logs[from + it]) }.apply { sort() }, share)
            }
            val starts = generateSequence(last - ahead) { it - ahead }.takeWhile { it >= max(ahead, closes.size / 2) }.take(MAX_CHECKS).toList()
            val held = starts.count { abs(logs[it + ahead] - logs[it]) <= width(it) }
            return PriceRange(closes[last], ahead, share, width(last), minOf(last, max(1_000, MIN_CASES * ahead)), starts.size, held)
        }

        private const val MAX_CHECKS = 500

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
