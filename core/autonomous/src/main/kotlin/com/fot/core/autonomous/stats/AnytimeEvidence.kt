package com.fot.core.autonomous.stats

import kotlin.math.exp
import kotlin.math.ln

/**
 * Evidence that a mean is above zero, which may be looked at after every single value without paying for the looks.
 *
 * Somebody bets a fixed part of their money on each value, and five people do it with five different parts. When the mean
 * is zero or less, whatever came before, their money together does not grow on average, so it becomes 100 times as much
 * with a chance of at most 1 in 100, at any time (Ville 1939; Waudby-Smith and Ramdas 2024). The usual test holds for one
 * look only: looked at after each trade, it calls more than 3 of 10 useless rules good within 1,500 trades.
 */
object AnytimeEvidence {
    /** The largest part loses all its money on a value of -4. In units of the risk of a trade, that is a loss of four times the stop. */
    private val PARTS = doubleArrayOf(0.02, 0.04, 0.08, 0.15, 0.25)

    /** The logarithm of what one unit of money became. Compare it with [limit]. */
    fun above(values: List<Double>): Double {
        val money = PARTS.map { part -> values.sumOf { v -> (1 + part * v).let { if (it > 0) ln(it) else Double.NEGATIVE_INFINITY } } }
        val most = money.max()
        return if (most == Double.NEGATIVE_INFINITY) most else most + ln(money.sumOf { exp(it - most) } / PARTS.size)
    }

    /** The same for a mean below zero. */
    fun below(values: List<Double>): Double = above(values.map { -it })

    /** Evidence above this is luck with a chance of at most [level]. */
    fun limit(level: Double): Double = -ln(level)

    /** About how many values prove the mean of [values] when it stays as it is now, or null when it shows no direction. */
    fun needed(values: List<Double>, level: Double): Int? {
        val x = values.toDoubleArray()
        val size = StatMath.mean(x) * StatMath.mean(x) / StatMath.variance(x)
        return if (size.isFinite() && size > 1e-6) (2 * (limit(level) + 1) / size).toInt() + 1 else null
    }
}
