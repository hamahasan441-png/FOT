package com.fot.core.p23.desk

import com.fot.core.autonomous.paper.SharedPaperRisk
import kotlinx.serialization.Serializable

/**
 * What the one account of the desk was worth at [timeMs], and how low it had been since the day, the week and its
 * highest value began. A limit that was reached stays reached until its day or week is over, even when the open
 * trades recover.
 */
@Serializable
data class AccountPoint(
    val timeMs: Long,
    val equity: Double,
    val dayStart: Double = equity,
    val dayLow: Double = equity,
    val weekStart: Double = equity,
    val weekLow: Double = equity,
    val peak: Double = equity,
    val peakLow: Double = equity,
) {
    /** The next point. A bar that ends at midnight still belongs to the day before. */
    fun next(atMs: Long, worth: Double, maxDrawdownPct: Double): AccountPoint {
        val sameDay = dayOf(atMs - 1) == dayOf(timeMs - 1)
        val sameWeek = weekOf(atMs - 1) == weekOf(timeMs - 1)
        // After the largest loss from the peak only the owner starts a new count.
        val newPeak = worth > peak && drawdownPct < maxDrawdownPct
        return AccountPoint(
            timeMs = maxOf(atMs, timeMs), equity = worth,
            dayStart = if (sameDay) dayStart else equity, dayLow = minOf(worth, if (sameDay) dayLow else equity),
            weekStart = if (sameWeek) weekStart else equity, weekLow = minOf(worth, if (sameWeek) weekLow else equity),
            peak = if (newPeak) worth else peak, peakLow = if (newPeak) worth else minOf(worth, peakLow),
        )
    }

    /** The largest loss from the highest value, in percent of that value. */
    val drawdownPct: Double get() = (peak - peakLow) / peak * 100

    /** What counts against the limits for an order made at [atMs], in percent. */
    fun riskAt(atMs: Long): SharedPaperRisk = SharedPaperRisk(
        dailyPnlPct = if (dayOf(atMs) == dayOf(timeMs - 1)) (dayLow - dayStart) / dayStart * 100 else 0.0,
        weeklyPnlPct = if (weekOf(atMs) == weekOf(timeMs - 1)) (weekLow - weekStart) / weekStart * 100 else 0.0,
        drawdownPct = drawdownPct,
    )

    companion object {
        const val DAY_MS = 86_400_000L

        fun dayOf(ms: Long) = Math.floorDiv(ms, DAY_MS)

        /** Weeks begin on Monday, UTC. Day 0 was a Thursday. */
        fun weekOf(ms: Long) = Math.floorDiv(dayOf(ms) + 3, 7L)
    }
}

/** A time in which the owner had stopped the desk. Without an end it is stopped now. */
@Serializable
data class DeskStop(val fromMs: Long, val untilMs: Long? = null) {
    fun covers(ms: Long) = ms >= fromMs && (untilMs == null || ms < untilMs)
}
