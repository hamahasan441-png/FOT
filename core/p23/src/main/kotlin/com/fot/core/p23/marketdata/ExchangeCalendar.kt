package com.fot.core.p23.marketdata

import com.fot.core.p23.marketdata.catalog.SessionCalendarEarlyClose
import com.fot.core.p23.marketdata.catalog.SessionCalendarInfo
import com.fot.core.p23.marketdata.catalog.SessionWindowInfo
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * One trading session in exchange-local time. Minutes from local midnight; [closeMinute] is
 * exclusive, so a 09:00-17:00 session contains the minute 16:59 but not 17:00.
 */
data class TradingSession(val openMinute: Int, val closeMinute: Int) {
    init {
        require(openMinute in 0 until MINUTES_PER_DAY) { "openMinute must be in 0..1439" }
        require(closeMinute in 1..MINUTES_PER_DAY) { "closeMinute must be in 1..1440" }
        require(closeMinute > openMinute) { "closeMinute must be after openMinute; split an overnight session at local midnight" }
    }

    fun contains(minuteOfDay: Int): Boolean = minuteOfDay >= openMinute && minuteOfDay < closeMinute

    val openLabel: String get() = "%02d:%02d".format(Locale.ROOT, openMinute / 60, openMinute % 60)
    val closeLabel: String get() = "%02d:%02d".format(Locale.ROOT, closeMinute / 60, closeMinute % 60)

    companion object {
        const val MINUTES_PER_DAY = 1_440
    }
}

/**
 * Explicit exchange trading calendar (Phase 04).
 *
 * Holidays and early-close days are supplied by the caller together with a [holidaySource] label.
 * No real exchange calendar is bundled, and no holiday is guessed: a date is closed only when the
 * caller lists it, when it is not a trading day, when it is outside the session hours, or when an
 * early-close session has ended. Dates are exchange-local dates. An overnight session must be
 * split at local midnight into two [TradingSession] windows.
 */
data class ExchangeCalendar(
    val id: String,
    val timeZone: ZoneId,
    val sessions: List<TradingSession>,
    val tradingDays: Set<DayOfWeek> = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY),
    val holidays: Set<LocalDate> = emptySet(),
    val earlyCloses: Map<LocalDate, List<TradingSession>> = emptyMap(),
    val holidaySource: String = "owner-supplied",
) : ExpectedClosureRule {
    init {
        require(id.isNotBlank()) { "calendar id must not be blank" }
        require(sessions.isNotEmpty()) { "at least one trading session is required" }
        require(tradingDays.isNotEmpty()) { "at least one trading day is required" }
        require(holidaySource.isNotBlank()) { "holidaySource must not be blank" }
        require(earlyCloses.values.all { it.isNotEmpty() }) { "an early-close day needs at least one session" }
        require(holidays.none { it in earlyCloses }) { "a date cannot be both a holiday and an early-close day" }
    }

    fun localDate(timestampMs: Long): LocalDate = Instant.ofEpochMilli(timestampMs).atZone(timeZone).toLocalDate()

    fun isHoliday(date: LocalDate): Boolean = date in holidays

    fun isEarlyClose(date: LocalDate): Boolean = date in earlyCloses

    /** Sessions for the local date: none on a weekend or holiday, early-close hours on an early-close day. */
    fun sessionsOn(date: LocalDate): List<TradingSession> {
        if (date.dayOfWeek !in tradingDays) return emptyList()
        if (date in holidays) return emptyList()
        return earlyCloses[date] ?: sessions
    }

    /** True when the timestamp lies inside a scheduled session in exchange-local time. */
    fun isOpenAt(timestampMs: Long): Boolean {
        val local = Instant.ofEpochMilli(timestampMs).atZone(timeZone)
        val minute = local.hour * 60 + local.minute
        return sessionsOn(local.toLocalDate()).any { it.contains(minute) }
    }

    /** True when the timestamp is outside every session: weekend, holiday, early close, overnight. */
    fun isExpectedClosure(timestampMs: Long): Boolean = !isOpenAt(timestampMs)

    override fun isClosed(timestampMs: Long): Boolean = isExpectedClosure(timestampMs)

    override fun nextBoundary(timestampMs: Long): Long {
        val local = Instant.ofEpochMilli(timestampMs).atZone(timeZone)
        val date = local.toLocalDate()
        val midnight = date.atStartOfDay()
        val minutes = sessionsOn(date).flatMap { listOf(it.openMinute, it.closeMinute) } + TradingSession.MINUTES_PER_DAY
        val now = local.toLocalDateTime()
        val next = minutes.map { midnight.plusMinutes(it.toLong()) }.filter { it > now }.min()
        return listOfNotNull(ExpectedClosureRule.instantOf(next, local), ExpectedClosureRule.nextTransition(local)).filter { it > timestampMs }.min()
    }

    /** Serializable summary stored in a dataset manifest. */
    fun info(): SessionCalendarInfo = SessionCalendarInfo(
        id = id,
        timeZone = timeZone.id,
        sessions = sessions.map { SessionWindowInfo(it.openMinute, it.closeMinute) },
        tradingDays = tradingDays.sortedBy { it.value }.map { it.name },
        holidays = holidays.sorted().map { it.toString() },
        earlyCloses = earlyCloses.toSortedMap().map { (date, list) ->
            SessionCalendarEarlyClose(date.toString(), list.map { SessionWindowInfo(it.openMinute, it.closeMinute) })
        },
        holidaySource = holidaySource,
    )

    companion object {
        /** The calendar that a dataset was imported with, or null when its record cannot be read. */
        fun of(info: SessionCalendarInfo): ExchangeCalendar? = runCatching {
            fun sessions(list: List<SessionWindowInfo>) = list.map { TradingSession(it.openMinute, it.closeMinute) }
            ExchangeCalendar(info.id, ZoneId.of(info.timeZone), sessions(info.sessions), info.tradingDays.map(DayOfWeek::valueOf).toSet(), info.holidays.map(LocalDate::parse).toSet(),
                info.earlyCloses.associate { LocalDate.parse(it.date) to sessions(it.sessions) }, info.holidaySource)
        }.getOrNull()
    }
}
