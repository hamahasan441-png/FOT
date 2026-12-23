package com.fot.core.common.format

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/*
 * V5 D04 presentation layer (`fot-v5/06 §7`). Pure functions: formatting only, never parsing of
 * persisted data, never throwing. Invalid input renders as [MissingValue.DASH].
 */

/** Arabic and Persian digits, as a Kurdish, Arabic or Persian keyboard writes them, as 0–9 with a decimal point. */
fun plainDigits(text: String): String = if (text.all { it.code < 128 }) text
else text.map { c -> if (c.isDigit()) Character.digit(c, 10).digitToChar() else if (c == '\u066B') '.' else c }.joinToString("")

/** Missing values are shown as "—", never as 0 and never as "n/a" without a reason. */
object MissingValue {
    const val DASH = "—"

    /** A missing value with the reason a tooltip or disclosure shows. */
    data class Missing(val reason: String) {
        val display: String get() = DASH
        val accessibleLabel: String get() = "Not available: $reason"
    }

    fun of(reason: String): Missing = Missing(reason)

    /** True when [value] cannot be shown as a number. */
    fun isInvalid(value: Double?): Boolean = value == null || value.isNaN() || value.isInfinite()
}

/** Prices use the instrument's tick size and precision; they are never truncated (`1.08527`, not `1.0`). */
object PriceFormatter {
    const val MAX_PRECISION = 10

    /**
     * @param precision decimals the instrument quotes in (`Instrument.pricePrecision`).
     * @param tickSize when > 0, the price is rounded to the nearest tick and shown with at least the
     *   tick's decimals (0.25 → 2, 0.00001 → 5).
     * @param grouping thousands separators for [locale].
     */
    fun format(price: Double?, precision: Int, tickSize: Double? = null, grouping: Boolean = false, locale: Locale = Locale.US): String {
        if (MissingValue.isInvalid(price)) return MissingValue.DASH
        val p = price!!
        val tick = tickSize?.takeIf { it > 0.0 && it.isFinite() }
        var decimals = precision.coerceIn(0, MAX_PRECISION)
        var value = BigDecimal.valueOf(p)
        if (tick != null) {
            val tickBd = BigDecimal.valueOf(tick)
            decimals = maxOf(decimals, tickBd.stripTrailingZeros().scale().coerceIn(0, MAX_PRECISION))
            value = value.divide(tickBd, 0, RoundingMode.HALF_UP).multiply(tickBd)
        }
        val scaled = value.setScale(decimals, RoundingMode.HALF_UP)
        if (!grouping) return scaled.toPlainString().let { if (it.startsWith("-") && scaled.signum() == 0) it.substring(1) else it }
        return decimalFormat(decimals, locale).format(scaled)
    }

    /** Exact decimal prices (order-flow engines keep BigDecimal): scaled HALF_UP, never via Double. */
    fun format(price: BigDecimal?, decimals: Int): String {
        if (price == null) return MissingValue.DASH
        val scaled = price.setScale(decimals.coerceIn(0, MAX_PRECISION), RoundingMode.HALF_UP)
        return scaled.toPlainString().let { if (it.startsWith("-") && scaled.signum() == 0) it.substring(1) else it }
    }

    /**
     * A price in a sentence, where the step of the instrument is not at hand: five decimals, and at least
     * [TEXT_DIGITS] digits that count for a price below 0.1. With five decimals alone a coin at 0.00000712
     * would read 0.00001.
     */
    fun text(price: Double?): String = when {
        MissingValue.isInvalid(price) -> MissingValue.DASH
        price == 0.0 || abs(price!!) >= 0.1 -> String.format(Locale.ROOT, "%.5f", price)
        else -> text(BigDecimal.valueOf(price))
    }

    fun text(price: BigDecimal?): String {
        if (price == null) return MissingValue.DASH
        // The power of ten of the first digit is precision - scale - 1.
        val decimals = if (price.signum() == 0) TEXT_DECIMALS else (TEXT_DIGITS - price.precision() + price.scale()).coerceIn(TEXT_DECIMALS, MAX_TEXT_DECIMALS)
        val short = price.setScale(decimals, RoundingMode.HALF_UP).stripTrailingZeros()
        return if (short.scale() < TEXT_DECIMALS) short.setScale(TEXT_DECIMALS).toPlainString() else short.toPlainString()
    }

    private const val TEXT_DECIMALS = 5
    private const val TEXT_DIGITS = 5
    private const val MAX_TEXT_DECIMALS = 14

    private fun decimalFormat(decimals: Int, locale: Locale): DecimalFormat =
        DecimalFormat(if (decimals == 0) "#,##0" else "#,##0." + "0".repeat(decimals), DecimalFormatSymbols.getInstance(locale)).apply {
            roundingMode = RoundingMode.HALF_UP
        }
}

/** Quantities: plain with up to [maxDecimals] decimals, or compact (`1.25M`) for very large values. */
object QuantityFormatter {
    fun format(quantity: Double?, maxDecimals: Int = 2, compact: Boolean = false): String {
        if (MissingValue.isInvalid(quantity)) return MissingValue.DASH
        val q = quantity!!
        if (compact) {
            val a = abs(q)
            val (div, suffix) = when {
                a >= 1e12 -> 1e12 to "T"
                a >= 1e9 -> 1e9 to "B"
                a >= 1e6 -> 1e6 to "M"
                a >= 1e3 -> 1e3 to "K"
                else -> 1.0 to ""
            }
            if (suffix.isNotEmpty()) return trim(BigDecimal.valueOf(q / div).setScale(2, RoundingMode.HALF_UP)) + suffix
        }
        return trim(BigDecimal.valueOf(q).setScale(maxDecimals.coerceIn(0, 10), RoundingMode.HALF_UP))
    }

    private fun trim(v: BigDecimal): String {
        val s = v.stripTrailingZeros()
        return (if (s.scale() < 0) s.setScale(0) else s).toPlainString()
    }
}

/**
 * Percentages (`06 §7`): one decimal under 100 %, none from 100 % up (`4.2%`, `128%`). [decimals]
 * forces a fixed number of decimals where a screen needs it (research tables).
 */
object PercentFormatter {
    fun format(percent: Double?, decimals: Int? = null, signed: Boolean = false): String {
        if (MissingValue.isInvalid(percent)) return MissingValue.DASH
        val p = percent!!
        val d = decimals?.coerceIn(0, 10) ?: if (abs(p) >= 100.0) 0 else 1
        val body = BigDecimal.valueOf(p).setScale(d, RoundingMode.HALF_UP).toPlainString()
        val clean = if (body.startsWith("-") && body.trim('-', '0', '.').isEmpty()) body.substring(1) else body
        return (if (signed && p > 0.0) "+" else "") + clean + "%"
    }
}

/** Ratios: two decimals (`PF 1.42`). */
object RatioFormatter {
    fun format(ratio: Double?, decimals: Int = 2): String {
        if (MissingValue.isInvalid(ratio)) return MissingValue.DASH
        val body = BigDecimal.valueOf(ratio!!).setScale(decimals.coerceIn(0, 10), RoundingMode.HALF_UP).toPlainString()
        return if (body.startsWith("-") && body.trim('-', '0', '.').isEmpty()) body.substring(1) else body
    }
}

/** Durations: `45s`, `12m 05s`, `2h 05m`, `3d 4h`. */
object DurationFormatter {
    fun format(durationMs: Long?): String {
        if (durationMs == null || durationMs < 0) return MissingValue.DASH
        val totalSeconds = durationMs / 1000
        val days = totalSeconds / 86_400
        val hours = (totalSeconds % 86_400) / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return when {
            days > 0 -> "${days}d ${hours}h"
            hours > 0 -> "${hours}h ${minutes.toString().padStart(2, '0')}m"
            minutes > 0 -> "${minutes}m ${seconds.toString().padStart(2, '0')}s"
            else -> "${seconds}s"
        }
    }
}

/**
 * Time in an explicit zone (session or exchange zone; UTC by default and labelled as such).
 *
 * - **Axis** labels show the calendar date at a day boundary (`Tue 17 Dec`) and the time otherwise
 *   (`06:00`). Daily and slower bars always show the date. Labels are cached by bucket, so drawing
 *   the same axis again allocates nothing ([axis] returns the same String instance).
 * - **Record** labels are ISO date, time and zone abbreviation (`2026-12-17 21:04 UTC`).
 * - **Relative** labels are used under 24 h (`5 min ago`), otherwise the record label.
 */
class TimeFormatter(val zone: ZoneId = UTC, private val locale: Locale = Locale.US) {
    private val dayFormat = DateTimeFormatter.ofPattern("EEE d MMM", locale)
    private val dayYearFormat = DateTimeFormatter.ofPattern("d MMM yyyy", locale)
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", locale)
    private val recordFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", locale)
    private val clockFormat = DateTimeFormatter.ofPattern("HH:mm:ss", locale)
    private val zoneFormat = DateTimeFormatter.ofPattern("zzz", locale)

    private val cacheKeys = LongArray(CACHE_SIZE) { Long.MIN_VALUE }
    private val cacheValues = arrayOfNulls<String>(CACHE_SIZE)
    private val lock = Any()

    /** Zone label shown next to times: `UTC`, or the zone's short name (`GMT`/`BST` for London). */
    fun zoneLabel(epochMs: Long): String =
        if (zone == UTC || zone.id == "Z") "UTC" else ZonedDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone).format(zoneFormat)

    /**
     * Axis label for a bar at [epochMs]. [previousEpochMs] is the previous label's bar on the same
     * axis (null for the first label); a change of calendar day in [zone] shows the date.
     */
    fun axis(epochMs: Long, previousEpochMs: Long?, timeframeMinutes: Int): String {
        val daily = timeframeMinutes >= 1440
        val newDay = daily || previousEpochMs == null || localDay(previousEpochMs) != localDay(epochMs)
        val newYear = previousEpochMs != null && localYear(previousEpochMs) != localYear(epochMs)
        val mode = when {
            newYear -> 2
            newDay -> 1
            else -> 0
        }
        // Bucket: the minute of the bar, plus the label mode in the low bits.
        val key = (Math.floorDiv(epochMs, 60_000L) shl 2) or mode.toLong()
        val slot = ((key * -7046029254386353131L) ushr (64 - CACHE_BITS)).toInt()
        synchronized(lock) {
            if (cacheKeys[slot] == key) return cacheValues[slot]!!
            val t = ZonedDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone)
            val label = when (mode) {
                2 -> t.format(dayYearFormat)
                1 -> t.format(dayFormat)
                else -> t.format(timeFormat)
            }
            cacheKeys[slot] = key
            cacheValues[slot] = label
            return label
        }
    }

    /** Crosshair label: date and time for intraday bars (`Tue 17 Dec 06:00`), date and year for daily bars. */
    fun crosshair(epochMs: Long, timeframeMinutes: Int): String {
        val t = ZonedDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone)
        return if (timeframeMinutes >= 1440) "${t.format(dayFormat)} ${t.year}" else "${t.format(dayFormat)} ${t.format(timeFormat)}"
    }

    /** Tape/clock label with seconds and zone: `21:04:07 UTC` (trade tape, event rows). */
    fun clock(epochMs: Long?): String {
        if (epochMs == null) return MissingValue.DASH
        return "${ZonedDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone).format(clockFormat)} ${zoneLabel(epochMs)}"
    }

    /** Record label: `2026-12-17 21:04 UTC`. */
    fun record(epochMs: Long?): String {
        if (epochMs == null) return MissingValue.DASH
        val t = ZonedDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone)
        return "${t.format(recordFormat)} ${zoneLabel(epochMs)}"
    }

    /** Relative under 24 h (`just now`, `5 min ago`, `3 h ago`, `in 10 min`), otherwise [record]. */
    fun relative(epochMs: Long?, nowMs: Long): String {
        if (epochMs == null) return MissingValue.DASH
        val delta = nowMs - epochMs
        val a = abs(delta)
        if (a >= DAY_MS) return record(epochMs)
        val text = when {
            a < 60_000L -> return "just now"
            a < 3_600_000L -> "${a / 60_000L} min"
            else -> "${a / 3_600_000L} h"
        }
        return if (delta >= 0) "$text ago" else "in $text"
    }

    private fun localDay(epochMs: Long): Long = ZonedDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone).toLocalDate().toEpochDay()
    private fun localYear(epochMs: Long): Int = ZonedDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone).year

    companion object {
        val UTC: ZoneId = ZoneId.of("UTC")
        private const val CACHE_BITS = 8
        private const val CACHE_SIZE = 1 shl CACHE_BITS
        private const val DAY_MS = 86_400_000L

        /** Shared UTC instance for screens that have no session zone. */
        val Utc: TimeFormatter = TimeFormatter(UTC)

        /** A formatter for [zoneId], falling back to UTC when the zone is missing or unknown. */
        fun forZone(zoneId: String?): TimeFormatter =
            zoneId?.let { runCatching { ZoneId.of(it) }.getOrNull() }?.let { TimeFormatter(it) } ?: Utc
    }
}

/**
 * Display labels for enum and string identifiers (`LIQUIDITY_SWEEP` → `Liquidity sweep`). Unmapped
 * identifiers fall back to sentence case with known acronyms kept, and are reported once to
 * [missingReporter] (the app logs them in debug builds).
 */
object EnumLabels {
    private val labels = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val reported = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Called once per unmapped identifier; null in release builds. */
    @Volatile
    var missingReporter: ((String) -> Unit)? = null

    /** Tokens kept upper case by the fallback. */
    val ACRONYMS: Set<String> = setOf(
        "AI", "API", "ATR", "BOS", "CHOCH", "CSCV", "CVD", "DOM", "DSR", "EMA", "FVG", "FX", "HTF", "HVN", "ICT", "ID", "LTF",
        "LVN", "MA", "MACD", "MC", "NY", "OB", "OHLC", "OOS", "P2", "PBO", "PF", "PNL", "POC", "RSI", "SL", "SMA", "SMC", "TP",
        "UI", "US", "USD", "UTC", "VA", "VAH", "VAL", "VWAP", "WFO",
    )

    init {
        registerAll(
            mapOf(
                "NOT_CONFIGURED" to "Not configured",
                "UNKNOWN" to "Unknown",
                "UNAVAILABLE" to "Unavailable",
                "SYNTHETIC" to "Synthetic",
                "LIVE" to "Live",
                "DELAYED" to "Delayed",
                "STALE" to "Stale",
                "PASS" to "Pass",
                "FAIL" to "Fail",
                "BLOCKED" to "Blocked",
                "WARNING" to "Warning",
                "INCONCLUSIVE" to "Inconclusive",
                "RESEARCH_SUPPORTED" to "Research supported",
                "REJECTED" to "Rejected",
                "LONG" to "Long",
                "SHORT" to "Short",
                "NEUTRAL" to "Neutral",
                "BULLISH" to "Bullish",
                "BEARISH" to "Bearish",
                "LIQUIDITY_SWEEP" to "Liquidity sweep",
                "LOOK_AHEAD_DETECTED" to "Look-ahead detected",
                "APPROXIMATED" to "Approximated",
                "INFERRED" to "Inferred",
                "DEGRADED" to "Degraded",
                "VERIFIED" to "Verified",
                "GOOD" to "Good",
                // V5 R05 canonical regime vocabulary and transition phases.
                "TRENDING_UP" to "Trending up",
                "TRENDING_DOWN" to "Trending down",
                "RANGE" to "Range",
                "HIGH_VOLATILITY" to "High volatility",
                "LOW_VOLATILITY" to "Low volatility",
                "BREAKOUT" to "Breakout",
                "BREAKDOWN" to "Breakdown",
                "TRANSITION" to "Transition",
                "TRANSITIONAL" to "Transitional",
                "STABLE" to "Stable",
                "UNKNOWN_REGIME" to "Unknown regime",
            ),
        )
    }

    fun register(id: String, label: String) {
        labels[id] = label
    }

    fun registerAll(entries: Map<String, String>) {
        labels.putAll(entries)
    }

    fun label(value: Enum<*>?): String = if (value == null) MissingValue.DASH else label(value.name)

    fun label(id: String?): String {
        if (id.isNullOrBlank()) return MissingValue.DASH
        labels[id]?.let { return it }
        if (reported.add(id)) missingReporter?.invoke(id)
        return fallback(id)
    }

    /** True when [id] has an explicit label. */
    fun isMapped(id: String): Boolean = labels.containsKey(id)

    /** Sentence case with acronyms kept: `HVN_A_BREAKOUT` → `HVN A breakout`. */
    fun fallback(id: String): String {
        val words = id.split('_', '-', ' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return id
        return words.mapIndexed { i, w ->
            val upper = w.uppercase(Locale.ROOT)
            when {
                upper in ACRONYMS -> upper
                w.length == 1 && i > 0 -> upper
                i == 0 -> upper.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
                else -> w.lowercase(Locale.ROOT)
            }
        }.joinToString(" ")
    }

    /** Identifiers reported as unmapped so far (debug review). */
    fun reportedMissing(): Set<String> = reported.toSet()
}

/** Identifiers shortened to 8 characters plus an ellipsis; the full value stays available to copy. */
object IdFormatter {
    fun short(id: String?, keep: Int = 8): String {
        if (id.isNullOrBlank()) return MissingValue.DASH
        val prefixEnd = id.indexOfFirst { it == '_' || it == '-' }.takeIf { it in 1..6 }?.plus(1) ?: 0
        return if (id.length <= prefixEnd + keep) id else id.substring(0, prefixEnd + keep) + "…"
    }
}
