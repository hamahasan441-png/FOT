package com.fot.core.p23.marketdata

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * When a market is expected to be closed. The state is constant between boundaries, so the bars of
 * a gap can be counted boundary by boundary instead of bar by bar.
 */
interface ExpectedClosureRule {
    fun isClosed(timestampMs: Long): Boolean

    /**
     * A time after [timestampMs] up to which [isClosed] is certain not to change. It may be earlier
     * than the real next change, never later.
     */
    fun nextBoundary(timestampMs: Long): Long

    /** Closed bars among [count] bars opening at [firstMs], [firstMs] + [stepMs], and so on. */
    fun closedBars(firstMs: Long, stepMs: Long, count: Long): Long {
        var closed = 0L
        var k = 0L
        while (k < count) {
            val ts = firstMs + k * stepMs
            // Bars opening before the boundary share the state of this one.
            val same = ((nextBoundary(ts) - ts + stepMs - 1) / stepMs).coerceIn(1L, count - k)
            if (isClosed(ts)) closed += same
            k += same
        }
        return closed
    }

    companion object {
        /** The instant of [local], read with the offset in force at [reference] when it occurs twice. */
        internal fun instantOf(local: LocalDateTime, reference: ZonedDateTime): Long =
            ZonedDateTime.ofLocal(local, reference.zone, reference.offset).toInstant().toEpochMilli()

        /** The next daylight-saving change after [reference], or null in a zone without one. */
        internal fun nextTransition(reference: ZonedDateTime): Long? =
            reference.zone.rules.nextTransition(reference.toInstant())?.instant?.toEpochMilli()
    }
}

/**
 * Market session rules used for data-quality classification (Phase 04).
 *
 * Only rules that can be stated without a licensed exchange calendar are included. Holidays and
 * intraday broker rollover breaks are NOT covered here; an explicit [ExchangeCalendar] with
 * caller-supplied sessions, holidays and early closes can be passed to the importer instead.
 */
object MarketSessions {
    /** The spot-FX weekend closure as a rule for gap counting. */
    val FX_WEEKEND: ExpectedClosureRule = object : ExpectedClosureRule {
        override fun isClosed(timestampMs: Long): Boolean = isFxWeekendClosure(timestampMs)
        override fun nextBoundary(timestampMs: Long): Long {
            val local = Instant.ofEpochMilli(timestampMs).atZone(NEW_YORK)
            val five = local.toLocalDate().atTime(17, 0)
            val next = if (local.toLocalDateTime() < five) five else five.plusDays(1)
            return listOfNotNull(ExpectedClosureRule.instantOf(next, local), ExpectedClosureRule.nextTransition(local)).filter { it > timestampMs }.min()
        }
    }

    const val FX_WEEKEND_ID = "FX_WEEKEND"

    /** The trading hours that a contract names, or null when they are not known here. */
    fun byId(id: String): ExpectedClosureRule? = if (id == FX_WEEKEND_ID) FX_WEEKEND else null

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
