package com.fot.core.p23.marketdata

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

/**
 * Market session rules used for data-quality classification (Phase 04).
 *
 * Only rules that can be stated without a licensed exchange calendar are included. Holidays and
 * intraday broker rollover breaks are NOT covered here; an explicit [ExchangeCalendar] with
 * caller-supplied sessions, holidays and early closes can be passed to the importer instead.
 */
object MarketSessions {
    const val FX_WEEKEND_CLOSURE_LABEL = "FX weekend closure (Fri 17:00 to Sun 17:00 America/New_York)"

    private val NEW_YORK: ZoneId = ZoneId.of("America/New_York")

    /**
     * True when [timestampMs] falls in the standard spot-FX weekend closure: Friday 17:00
     * (inclusive) to Sunday 17:00 (exclusive) in New York local time. The boundary uses the
     * America/New_York zone rules, so it moves with US daylight saving time in UTC terms
     * (Friday 22:00 UTC to Sunday 22:00 UTC in winter; 21:00 UTC in summer).
     */
    fun isFxWeekendClosure(timestampMs: Long): Boolean {
        val local = Instant.ofEpochMilli(timestampMs).atZone(NEW_YORK)
        val minuteOfDay = local.hour * 60 + local.minute
        return when (local.dayOfWeek) {
            DayOfWeek.FRIDAY -> minuteOfDay >= 17 * 60
            DayOfWeek.SATURDAY -> true
            DayOfWeek.SUNDAY -> minuteOfDay < 17 * 60
            else -> false
        }
    }
}
