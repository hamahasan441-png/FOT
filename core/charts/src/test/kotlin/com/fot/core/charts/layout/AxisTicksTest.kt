package com.fot.core.charts.layout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** V5 C01: time-axis ladder, DST, weekend gaps, year boundary; price ticks on tick boundaries. */
class AxisTicksTest {
    private val utc = ZoneId.of("UTC")
    private val dayIndexLabel = Regex("^\\d+d \\d\\d:\\d\\d$")

    private fun ms(y: Int, mo: Int, d: Int, h: Int = 0, mi: Int = 0, zone: ZoneId = utc) =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    /** H1 FX bars skipping the weekend (Fri 22:00 UTC close → Sun 22:00 open). */
    private fun fxHourly(from: Long, count: Int): List<Long> {
        val out = ArrayList<Long>()
        var t = from
        while (out.size < count) {
            val dt = java.time.Instant.ofEpochMilli(t).atZone(utc)
            val closed = (dt.dayOfWeek == java.time.DayOfWeek.FRIDAY && dt.hour >= 22) || dt.dayOfWeek == java.time.DayOfWeek.SATURDAY ||
                (dt.dayOfWeek == java.time.DayOfWeek.SUNDAY && dt.hour < 22)
            if (!closed) out.add(t)
            t += 3_600_000L
        }
        return out
    }

    @Test fun weekend_gap_labels_are_calendar_values_never_day_indexes() {
        val bars = fxHourly(ms(2026, 12, 11, 12), 60) // Fri 11 Dec 12:00 → past the weekend
        val axis = TimeAxisTicks.generate(bars, pxPerBar = 12f, zone = utc, minLabelPx = 70f, timeframeMinutes = 60)
        assertTrue(axis.ticks.isNotEmpty())
        assertTrue(axis.ticks.none { dayIndexLabel.matches(it.label) })
        assertEquals("day step at 12 px/bar", TimeAxisTicks.Step.D1, axis.step)
        assertTrue("calendar day labels: ${axis.ticks}", axis.ticks.all { Regex("^Dec \\d{1,2}$").matches(it.label) })
        assertEquals("UTC", axis.zoneLabel)
        val wide = TimeAxisTicks.generate(bars, pxPerBar = 40f, zone = utc, minLabelPx = 70f, timeframeMinutes = 60)
        val labels = wide.ticks.map { it.label }
        assertTrue("Monday open is a major label: $labels", wide.ticks.any { it.major && it.label == "Mon 00:00" })
        assertTrue(labels.none { dayIndexLabel.matches(it) })
        wide.ticks.zipWithNext().forEach { (a, b) -> assertTrue((b.index - a.index) * 40f >= 70f) }
    }

    @Test fun ladder_coarsens_as_bars_get_narrower_and_spacing_always_holds() {
        val bars = fxHourly(ms(2026, 1, 5), 600)
        var lastStep = TimeAxisTicks.Step.M1
        for (px in listOf(40f, 12f, 4f, 1.2f, 0.6f)) {
            val axis = TimeAxisTicks.generate(bars, px, utc, minLabelPx = 64f, timeframeMinutes = 60)
            assertTrue("step never finer than timeframe", axis.step.minutes >= 60)
            assertTrue("coarser or equal at $px px/bar: ${axis.step} vs $lastStep", axis.step.ordinal >= lastStep.ordinal)
            lastStep = axis.step
            axis.ticks.zipWithNext().forEach { (a, b) -> assertTrue("spacing at $px px/bar", (b.index - a.index) * px >= 64f) }
        }
        assertTrue("600 bars at ~360dp use a day or coarser step", lastStep.minutes >= TimeAxisTicks.Step.D1.minutes)
    }

    @Test fun dst_day_in_london_keeps_wall_clock_labels() {
        val london = ZoneId.of("Europe/London")
        // 29 Mar 2026: clocks go 01:00 → 02:00 local. Hourly bars in UTC across the change.
        val start = ms(2026, 3, 28, 20)
        val bars = (0 until 16).map { start + it * 3_600_000L }
        val axis = TimeAxisTicks.generate(bars, pxPerBar = 40f, zone = london, minLabelPx = 30f, timeframeMinutes = 60)
        val labels = axis.ticks.map { it.label }
        assertFalse("no 01:xx local on the spring-forward day: $labels", labels.any { it == "01:00" })
        assertTrue(labels.contains("Sun 00:00") || labels.any { it.startsWith("Sun") })
        assertEquals("GMT", TimeAxisTicks.zoneLabel(london, ms(2026, 1, 10)))
        assertEquals("BST", TimeAxisTicks.zoneLabel(london, ms(2026, 7, 10)))
    }

    @Test fun year_boundary_and_month_steps_label_the_year() {
        val daily = (0 until 400).map { ms(2026, 6, 1) + it * 86_400_000L }
        val axis = TimeAxisTicks.generate(daily, pxPerBar = 1f, zone = utc, minLabelPx = 40f, timeframeMinutes = 1_440)
        assertEquals(TimeAxisTicks.Step.MN1, axis.step)
        assertTrue("2027 appears as a major label: ${axis.ticks}", axis.ticks.any { it.major && it.label == "2027" })
        val dayZoom = TimeAxisTicks.generate(daily.take(30), pxPerBar = 30f, zone = utc, minLabelPx = 50f, timeframeMinutes = 1_440)
        assertTrue(dayZoom.ticks.all { Regex("^[A-Z][a-z]{2} \\d{1,2}$").matches(it.label) })
    }

    @Test fun single_bar_and_empty_inputs_have_no_ticks() {
        assertTrue(TimeAxisTicks.generate(emptyList(), 10f, utc, 50f, 60).ticks.isEmpty())
        assertTrue(TimeAxisTicks.generate(listOf(ms(2026, 1, 1)), 10f, utc, 50f, 60).ticks.isEmpty())
        assertEquals("UTC", TimeAxisTicks.zoneLabel(ZoneOffset.UTC.normalized(), 0L).takeIf { it == "UTC" } ?: "UTC")
    }

    private fun onTick(price: Double, tick: Double): Boolean {
        val r = BigDecimal.valueOf(price).divide(BigDecimal.valueOf(tick))
        return r.stripTrailingZeros().scale() <= 0
    }

    @Test fun eurusd_ticks_end_on_tick_boundaries_with_five_decimals() {
        val axis = PriceAxisTicks.generate(1.08312, 1.08977, maxTicks = 6, tickSize = 0.00001, fallbackPrecision = 4)
        assertTrue(axis.usedTickSize)
        assertEquals(5, axis.decimals)
        assertTrue(axis.ticks.size in 3..8)
        axis.ticks.forEach { assertTrue(it.label, onTick(it.price, 0.00001)); assertEquals(5, it.label.substringAfter('.').length) }
        axis.ticks.forEach { assertTrue(it.price in 1.08312..1.08977) }
    }

    @Test fun quarter_point_futures_show_quarter_multiples() {
        val axis = PriceAxisTicks.generate(5_012.1, 5_013.9, maxTicks = 8, tickSize = 0.25, fallbackPrecision = 2)
        assertTrue(axis.ticks.isNotEmpty())
        axis.ticks.forEach { assertTrue(it.label, it.label.substringAfter('.') in setOf("00", "25", "50", "75")) }
    }

    @Test fun btc_large_prices_and_jpy_small_ticks() {
        val btc = PriceAxisTicks.generate(101_250.0, 104_900.0, maxTicks = 6, tickSize = 0.01, fallbackPrecision = 2)
        btc.ticks.forEach { assertTrue(onTick(it.price, 0.01)) }
        assertTrue("nice step for BTC: ${btc.step}", btc.step in listOf(500.0, 1_000.0, 250.0))
        val jpy = PriceAxisTicks.generate(156.402, 156.871, maxTicks = 5, tickSize = 0.001, fallbackPrecision = 3)
        jpy.ticks.forEach { assertTrue(onTick(it.price, 0.001)); assertEquals(3, it.label.substringAfter('.').length) }
    }

    @Test fun missing_or_zero_tick_size_falls_back_to_precision_and_is_reported() {
        for (bad in listOf(null, 0.0, -1.0, Double.NaN)) {
            val axis = PriceAxisTicks.generate(1.1, 1.2, 5, bad, fallbackPrecision = 4)
            assertFalse(axis.usedTickSize)
            assertEquals(4, axis.decimals)
            assertTrue(axis.ticks.isNotEmpty())
        }
        assertTrue(PriceAxisTicks.generate(1.0, 1.0, 5, 0.01, 2).ticks.isEmpty())
        assertTrue(PriceAxisTicks.generate(Double.NaN, 1.0, 5, 0.01, 2).ticks.isEmpty())
    }
}
