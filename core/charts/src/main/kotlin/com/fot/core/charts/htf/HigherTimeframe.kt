package com.fot.core.charts.htf

import com.fot.core.model.Candle
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * One higher-timeframe bar built from base bars `[firstIndex, lastIndex]`. [complete] is false for the
 * developing bar: its period has not ended at the as-of bar, so it shows only data seen so far.
 */
data class HtfBar(
    val startMs: Long,
    val endMs: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val firstIndex: Int,
    val lastIndex: Int,
    val complete: Boolean,
)

/**
 * V5 C03: higher-timeframe aggregation for the HTF overlay, point-in-time correct.
 *
 * [aggregate] reads only `candles[0..asOfIndex]`; nothing after the as-of bar can reach any HTF bar.
 * Periods shorter than a day are aligned to UTC epoch multiples. Daily and longer periods are aligned
 * to local midnights in [zone], so a DST change gives a 23 h or 25 h day, not a split or merged one.
 */
object HigherTimeframe {
    const val MINUTE_MS = 60_000L
    const val DAY_MS = 86_400_000L

    /** The default overlay timeframe for a base timeframe (minutes), or null when none is offered. */
    fun defaultFor(baseMinutes: Int): Int? = when {
        baseMinutes <= 0 -> null
        baseMinutes < 15 -> 60
        baseMinutes < 240 -> 240
        baseMinutes < 1440 -> 1440
        else -> null
    }

    fun label(minutes: Int): String = when {
        minutes % 1440 == 0 -> "${minutes / 1440}D"
        minutes % 60 == 0 -> "${minutes / 60}H"
        else -> "${minutes}m"
    }

    /** Start of the HTF period containing [timeMs]. */
    fun periodStart(timeMs: Long, htfMs: Long, zone: ZoneId = ZoneOffset.UTC): Long {
        if (htfMs < DAY_MS || htfMs % DAY_MS != 0L) return Math.floorDiv(timeMs, htfMs) * htfMs
        val days = htfMs / DAY_MS
        val local = Instant.ofEpochMilli(timeMs).atZone(zone).toLocalDate()
        val epochDay = local.toEpochDay()
        val startDay = Math.floorDiv(epochDay, days) * days
        return java.time.LocalDate.ofEpochDay(startDay).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    /** End (exclusive) of the HTF period that starts at [startMs]. */
    fun periodEnd(startMs: Long, htfMs: Long, zone: ZoneId = ZoneOffset.UTC): Long {
        if (htfMs < DAY_MS || htfMs % DAY_MS != 0L) return startMs + htfMs
        val days = htfMs / DAY_MS
        val local = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDate()
        return local.plusDays(days).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    fun aggregate(
        candles: List<Candle>,
        baseMs: Long,
        htfMs: Long,
        asOfIndex: Int = candles.lastIndex,
        zone: ZoneId = ZoneOffset.UTC,
    ): List<HtfBar> {
        if (candles.isEmpty() || asOfIndex < 0 || baseMs <= 0L || htfMs <= baseMs) return emptyList()
        val last = asOfIndex.coerceAtMost(candles.lastIndex)
        val out = ArrayList<HtfBar>()
        var start = periodStart(candles[0].openTimeEpochMs, htfMs, zone)
        var end = periodEnd(start, htfMs, zone)
        var first = 0
        var o = candles[0].open
        var h = candles[0].high
        var l = candles[0].low
        var c = candles[0].close
        var v = candles[0].volume
        for (i in 1..last) {
            val x = candles[i]
            if (x.openTimeEpochMs >= end || x.openTimeEpochMs < start) {
                out += HtfBar(start, end, o, h, l, c, v, first, i - 1, complete = true)
                start = periodStart(x.openTimeEpochMs, htfMs, zone)
                end = periodEnd(start, htfMs, zone)
                first = i
                o = x.open; h = x.high; l = x.low; c = x.close; v = x.volume
            } else {
                if (x.high > h) h = x.high
                if (x.low < l) l = x.low
                c = x.close
                v += x.volume
            }
        }
        // The last bucket is complete only when its final base bar closes at or after the period end.
        val lastClosesAt = candles[last].openTimeEpochMs + baseMs
        out += HtfBar(start, end, o, h, l, c, v, first, last, complete = lastClosesAt >= end)
        return out
    }
}
