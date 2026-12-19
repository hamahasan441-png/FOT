package com.fot.core.charts.layout

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One time-axis label: [index] is the bar's position in the series passed to [TimeAxisTicks.generate]. */
data class TimeTick(val index: Int, val epochMs: Long, val label: String, val major: Boolean)

/** The chosen ladder step and its ticks. */
data class TimeAxis(val step: TimeAxisTicks.Step, val ticks: List<TimeTick>, val zoneLabel: String)

/**
 * V5 C01 time-axis tick generator. The chart's x axis is bar-indexed (weekend and holiday gaps take
 * no space), so ticks are chosen from bar open times rather than a linear time range: a tick sits on
 * the first bar of each new step bucket (in [ZoneId] local time, so DST days have 23 or 25 hours).
 * The smallest step of the fixed ladder with at most one in five gaps (at least one) under `minLabelPx` wins; a
 * greedy pass then guarantees spacing on irregular gaps, keeping major (day/month/year) ticks first.
 */
object TimeAxisTicks {
    enum class Step(val minutes: Long) {
        M1(1), M5(5), M15(15), M30(30), H1(60), H4(240), D1(1_440), W1(10_080), MN1(43_200),
    }

    private val hm = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val dayHm = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.US)
    private val monthDay = DateTimeFormatter.ofPattern("MMM d", Locale.US)
    private val month = DateTimeFormatter.ofPattern("MMM", Locale.US)
    private val year = DateTimeFormatter.ofPattern("yyyy", Locale.US)

    /**
     * @param barTimesMs open times of the visible bars, ascending.
     * @param pxPerBar horizontal pixels per bar.
     * @param minLabelPx minimum distance between two label anchors (widest label plus gap).
     * @param timeframeMinutes the bars' timeframe; steps below it are skipped.
     */
    fun generate(barTimesMs: List<Long>, pxPerBar: Float, zone: ZoneId, minLabelPx: Float, timeframeMinutes: Int): TimeAxis {
        val zoneLabel = zoneLabel(zone, barTimesMs.firstOrNull() ?: 0L)
        if (barTimesMs.isEmpty() || pxPerBar <= 0f) return TimeAxis(Step.H1, emptyList(), zoneLabel)
        val steps = Step.entries.filter { it.minutes >= timeframeMinutes.coerceAtLeast(1) }.ifEmpty { listOf(Step.MN1) }
        val local = barTimesMs.map { ZonedDateTime.ofInstant(Instant.ofEpochMilli(it), zone) }
        var chosen = steps.last()
        var chosenIdx: List<Int> = boundaries(local, chosen)
        for (s in steps) {
            val idx = boundaries(local, s)
            if (idx.isEmpty()) continue
            val gaps = idx.zipWithNext { a, b -> (b - a) * pxPerBar }
            // Irregular gaps (weekends, sessions) make a few ticks tight; the greedy pass drops those.
            if (gaps.count { it < minLabelPx } <= maxOf(1, gaps.size / 5)) {
                chosen = s
                chosenIdx = idx
                break
            }
        }
        val ticks = chosenIdx.map { i ->
            val t = local[i]
            val prev = local.getOrNull(i - 1)
            val major = when {
                prev == null -> true
                chosen.minutes < Step.D1.minutes -> t.toLocalDate() != prev.toLocalDate()
                chosen.minutes < Step.MN1.minutes -> t.monthValue != prev.monthValue || t.year != prev.year
                else -> t.year != prev.year
            }
            TimeTick(i, barTimesMs[i], label(t, chosen, major), major)
        }
        return TimeAxis(chosen, spaced(ticks, pxPerBar, minLabelPx), zoneLabel)
    }

    /** `UTC`, or the zone's short name at [epochMs] (`GMT`/`BST`). */
    fun zoneLabel(zone: ZoneId, epochMs: Long): String =
        if (zone.id == "UTC" || zone.id == "Z" || zone.id == "Etc/UTC") "UTC"
        else ZonedDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone).format(DateTimeFormatter.ofPattern("zzz", Locale.US))

    private fun bucket(t: ZonedDateTime, s: Step): Long = when (s) {
        Step.MN1 -> t.year * 12L + t.monthValue
        Step.W1 -> Math.floorDiv(t.toLocalDate().toEpochDay() - 4, 7) // Monday-based ISO weeks (1970-01-05 is a Monday)
        Step.D1 -> t.toLocalDate().toEpochDay()
        else -> {
            // Local wall-clock minute: DST shifts the bucket grid with the clock, as a trader reads it.
            val localMinute = t.toLocalDate().toEpochDay() * 1_440L + t.hour * 60L + t.minute
            Math.floorDiv(localMinute, s.minutes)
        }
    }

    private fun boundaries(local: List<ZonedDateTime>, s: Step): List<Int> {
        val out = ArrayList<Int>()
        for (i in 1 until local.size) if (bucket(local[i], s) != bucket(local[i - 1], s)) out.add(i)
        return out
    }

    private fun label(t: ZonedDateTime, s: Step, major: Boolean): String = when {
        s.minutes < Step.D1.minutes -> if (major) t.format(dayHm) else t.format(hm)
        s.minutes < Step.MN1.minutes -> t.format(monthDay)
        else -> if (major) t.format(year) else t.format(month)
    }

    /** Greedy spacing: majors first, then minors, each kept only if far enough from every kept tick. */
    private fun spaced(ticks: List<TimeTick>, pxPerBar: Float, minLabelPx: Float): List<TimeTick> {
        val kept = ArrayList<TimeTick>()
        for (t in ticks.sortedWith(compareByDescending<TimeTick> { it.major }.thenBy { it.index })) {
            if (kept.all { kotlin.math.abs(it.index - t.index) * pxPerBar >= minLabelPx }) kept.add(t)
        }
        return kept.sortedBy { it.index }
    }
}

/** One price-axis tick: a multiple of the step, which is a multiple of the instrument tick. */
data class PriceTick(val price: Double, val label: String)

data class PriceAxis(val step: Double, val ticks: List<PriceTick>, val decimals: Int, val usedTickSize: Boolean)

/**
 * V5 C01 price-axis ticks: "nice" steps (1, 2, 2.5, 5 × 10ⁿ) that are whole multiples of the
 * instrument's tick size, labelled with the tick's decimals. Without a valid tick size it falls back
 * to [fallbackPrecision] and reports `usedTickSize = false` (shown in diagnostics).
 */
object PriceAxisTicks {
    private val NICE = doubleArrayOf(1.0, 2.0, 2.5, 5.0, 10.0)

    fun generate(low: Double, high: Double, maxTicks: Int, tickSize: Double?, fallbackPrecision: Int): PriceAxis {
        val tick = tickSize?.takeIf { it > 0.0 && it.isFinite() }
        val decimals = if (tick != null) decimalsOf(tick) else fallbackPrecision.coerceIn(0, 10)
        if (!low.isFinite() || !high.isFinite() || high <= low || maxTicks < 1) return PriceAxis(0.0, emptyList(), decimals, tick != null)
        val unit = tick ?: Math.pow(10.0, -decimals.toDouble())
        val raw = (high - low) / maxTicks.coerceAtLeast(1)
        val step = niceStep(raw, unit)
        val startUnits = Math.ceil(low / step - 1e-9)
        val out = ArrayList<PriceTick>()
        var k = startUnits
        while (k * step <= high + step * 1e-9 && out.size <= maxTicks + 2) {
            val p = BigDecimal.valueOf(k).multiply(BigDecimal.valueOf(step)).setScale(decimals, RoundingMode.HALF_UP)
            out.add(PriceTick(p.toDouble(), p.toPlainString()))
            k += 1.0
        }
        return PriceAxis(step, out, decimals, tick != null)
    }

    /** Decimals of a tick size: 0.00001 → 5, 0.25 → 2, 1.0 → 0. */
    fun decimalsOf(tick: Double): Int = BigDecimal.valueOf(tick).stripTrailingZeros().scale().coerceIn(0, 10)

    /** Smallest nice multiple of [unit] (1, 2, 2.5, 5 × 10ⁿ ticks) not below [raw]. */
    private fun niceStep(raw: Double, unit: Double): Double {
        val units = (raw / unit).coerceAtLeast(1.0)
        val mag = Math.pow(10.0, Math.floor(Math.log10(units)))
        for (n in NICE) {
            val candidate = n * mag
            // 2.5 × 10⁰ ticks is not a whole number of ticks.
            if (candidate < 1.0 || Math.abs(candidate - Math.rint(candidate)) > 1e-9) continue
            if (candidate >= units - 1e-9) return candidate * unit
        }
        return 10.0 * mag * unit
    }
}
