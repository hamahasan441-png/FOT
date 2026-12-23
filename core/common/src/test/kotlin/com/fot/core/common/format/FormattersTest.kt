package com.fot.core.common.format

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/** V5 D04 table-driven formatter cases (`06 §7`). */
class FormattersTest {
    @Test
    fun digitsOfOtherKeyboardsAreReadAsPlainDigits() {
        assertEquals("2024-01-05 12:30", plainDigits("٢٠٢٤-٠١-٠٥ ١٢:٣٠"))
        assertEquals("0.25", plainDigits("۰٫۲۵"))
        assertEquals("ئاڵتون 5m", plainDigits("ئاڵتون ٥m"))
    }

    private fun ms(iso: String): Long = ZonedDateTime.parse(iso).toInstant().toEpochMilli()

    @Test
    fun prices() {
        data class Case(val price: Double?, val precision: Int, val tick: Double?, val grouping: Boolean, val expected: String)
        val cases = listOf(
            Case(1.08527, 5, null, false, "1.08527"),
            Case(1.0, 5, null, false, "1.00000"),
            Case(1.085274, 5, 0.00001, false, "1.08527"),
            Case(1.085275, 5, 0.00001, false, "1.08528"),
            Case(4512.37, 2, 0.25, false, "4512.25"),
            Case(4512.38, 2, 0.25, false, "4512.50"),
            Case(4512.0, 0, 0.25, false, "4512.00"),
            Case(152.347, 2, 0.01, false, "152.35"),
            Case(-0.0042, 5, null, false, "-0.00420"),
            Case(-12.5, 1, 0.5, false, "-12.5"),
            Case(2345.6789, 2, null, true, "2,345.68"),
            Case(1234567.0, 0, null, true, "1,234,567"),
            Case(Double.NaN, 5, null, false, MissingValue.DASH),
            Case(Double.POSITIVE_INFINITY, 2, null, false, MissingValue.DASH),
            Case(null, 2, null, false, MissingValue.DASH),
            Case(1.08527, 20, null, false, "1.0852700000"),
        )
        cases.forEach { c -> assertEquals(c.toString(), c.expected, PriceFormatter.format(c.price, c.precision, c.tick, c.grouping)) }
        assertEquals("2.345,68", PriceFormatter.format(2345.6789, 2, grouping = true, locale = Locale.GERMANY))
        // Exact decimals (order-flow engines) never pass through Double.
        assertEquals("1.08528", PriceFormatter.format(java.math.BigDecimal("1.085275"), 5))
        assertEquals("12345678901234.6", PriceFormatter.format(java.math.BigDecimal("12345678901234.56"), 1))
        assertEquals("0.00", PriceFormatter.format(java.math.BigDecimal("-0.001"), 2))
        assertEquals(MissingValue.DASH, PriceFormatter.format(null as java.math.BigDecimal?, 2))
    }

    @Test
    fun `a price in a sentence keeps the digits that count`() {
        val cases = listOf(
            1.08527 to "1.08527", 4512.3 to "4512.30000", 0.12345678 to "0.12346", 0.0 to "0.00000", -0.0042 to "-0.00420", 0.00012 to "0.00012",
            0.00000712 to "0.00000712", 0.0000071251234 to "0.0000071251", 0.00012345 to "0.00012345", 0.0712349 to "0.071235", 3.21e-8 to "0.0000000321",
            0.099999999 to "0.10000", 1e-20 to "0.00000", Double.NaN to MissingValue.DASH,
        )
        for ((price, expected) in cases) {
            assertEquals(expected, PriceFormatter.text(price))
            if (price.isFinite()) assertEquals("exact $expected", expected, PriceFormatter.text(java.math.BigDecimal.valueOf(price)))
        }
        assertEquals(MissingValue.DASH, PriceFormatter.text(null as Double?))
        assertEquals(MissingValue.DASH, PriceFormatter.text(null as java.math.BigDecimal?))
    }

    @Test
    fun quantitiesPercentRatiosDurations() {
        val q = listOf(
            Triple(12.0, false, "12"), Triple(12.345, false, "12.35"), Triple(1_250_000.0, true, "1.25M"),
            Triple(3_400.0, true, "3.4K"), Triple(7.2e12, true, "7.2T"), Triple(999.0, true, "999"), Triple(-2_500_000.0, true, "-2.5M"),
        )
        q.forEach { (v, compact, e) -> assertEquals("qty $v", e, QuantityFormatter.format(v, compact = compact)) }
        assertEquals(MissingValue.DASH, QuantityFormatter.format(Double.NaN))

        val p = listOf(4.23 to "4.2%", 128.4 to "128%", 99.96 to "100.0%", 0.0 to "0.0%", -3.14 to "-3.1%", -0.01 to "0.0%")
        p.forEach { (v, e) -> assertEquals("pct $v", e, PercentFormatter.format(v)) }
        assertEquals("+4.2%", PercentFormatter.format(4.23, signed = true))
        assertEquals("4.23%", PercentFormatter.format(4.23, decimals = 2))
        assertEquals(MissingValue.DASH, PercentFormatter.format(null))

        val r = listOf(1.4249 to "1.42", 1.425 to "1.43", -0.5 to "-0.50", 0.0 to "0.00")
        r.forEach { (v, e) -> assertEquals("ratio $v", e, RatioFormatter.format(v)) }
        assertEquals(MissingValue.DASH, RatioFormatter.format(Double.NEGATIVE_INFINITY))

        val d = listOf(45_000L to "45s", 725_000L to "12m 05s", 7_500_000L to "2h 05m", 288_000_000L to "3d 8h", 0L to "0s")
        d.forEach { (v, e) -> assertEquals("dur $v", e, DurationFormatter.format(v)) }
        assertEquals(MissingValue.DASH, DurationFormatter.format(-1))
    }

    @Test
    fun axisLabelsShowDatesAtDayBoundariesAndTimesOtherwise() {
        val utc = TimeFormatter(TimeFormatter.UTC)
        val h = 60
        assertEquals("Tue 17 Dec", utc.axis(ms("2024-12-17T06:00:00Z"), null, h))
        assertEquals("06:00", utc.axis(ms("2024-12-17T06:00:00Z"), ms("2024-12-17T01:00:00Z"), h))
        assertEquals("14:30", utc.axis(ms("2024-12-17T14:30:00Z"), ms("2024-12-17T06:00:00Z"), 30))
        assertEquals("Wed 18 Dec", utc.axis(ms("2024-12-18T02:00:00Z"), ms("2024-12-17T22:00:00Z"), h))
        assertEquals("Tue 17 Dec", utc.axis(ms("2024-12-17T00:00:00Z"), ms("2024-12-16T00:00:00Z"), 1440))
        // Year boundary shows the year.
        assertEquals("1 Jan 2025", utc.axis(ms("2025-01-01T03:00:00Z"), ms("2024-12-31T21:00:00Z"), h))
        // The same instant is a different day in New York.
        val ny = TimeFormatter(ZoneId.of("America/New_York"))
        assertEquals("21:00", ny.axis(ms("2024-12-18T02:00:00Z"), ms("2024-12-17T22:00:00Z"), h))
        assertEquals("Tue 17 Dec 06:00", utc.crosshair(ms("2024-12-17T06:00:00Z"), h))
        assertEquals("Tue 17 Dec 2024", utc.crosshair(ms("2024-12-17T00:00:00Z"), 1440))
    }

    @Test
    fun dstTransitionsUseTheZoneRules() {
        val london = TimeFormatter(ZoneId.of("Europe/London"))
        // 2024-03-31 01:00 UTC: clocks go forward, 01:00 UTC is 02:00 BST.
        assertEquals("Sun 31 Mar", london.axis(ms("2024-03-31T00:00:00Z"), ms("2024-03-30T23:00:00Z"), 60))
        assertEquals("02:00", london.axis(ms("2024-03-31T01:00:00Z"), ms("2024-03-31T00:00:00Z"), 60))
        // 2024-10-27 01:00 UTC: clocks go back, 01:00 UTC is 01:00 GMT again.
        assertEquals("01:00", london.axis(ms("2024-10-27T00:00:00Z"), ms("2024-10-26T23:00:00Z"), 60))
        assertEquals("01:00", london.axis(ms("2024-10-27T01:00:00Z"), ms("2024-10-27T00:00:00Z"), 60))
        assertEquals("2024-07-01 13:00 BST", london.record(ms("2024-07-01T12:00:00Z")))
        assertEquals("2024-12-01 12:00 GMT", london.record(ms("2024-12-01T12:00:00Z")))
    }

    @Test
    fun recordRelativeAndMissingZone() {
        val utc = TimeFormatter.Utc
        val t = ms("2026-12-17T21:04:00Z")
        assertEquals("2026-12-17 21:04 UTC", utc.record(t))
        assertEquals("just now", utc.relative(t, t + 30_000))
        assertEquals("5 min ago", utc.relative(t, t + 5 * 60_000))
        assertEquals("3 h ago", utc.relative(t, t + 3 * 3_600_000))
        assertEquals("in 10 min", utc.relative(t, t - 10 * 60_000))
        assertEquals("2026-12-17 21:04 UTC", utc.relative(t, t + 2 * 86_400_000))
        assertEquals(MissingValue.DASH, utc.record(null))
        assertEquals("21:04:07 UTC", utc.clock(t + 7_000))
        assertEquals("13:00:00 BST", TimeFormatter.forZone("Europe/London").clock(ms("2024-07-01T12:00:00Z")))
        assertEquals(MissingValue.DASH, utc.clock(null))
        assertSame(TimeFormatter.Utc, TimeFormatter.forZone(null))
        assertSame(TimeFormatter.Utc, TimeFormatter.forZone("Not/AZone"))
        assertEquals(ZoneId.of("Asia/Tokyo"), TimeFormatter.forZone("Asia/Tokyo").zone)
    }

    @Test
    fun axisLabelsAreCachedSoRedrawingAllocatesNoNewStrings() {
        val f = TimeFormatter(TimeFormatter.UTC)
        val start = ms("2024-12-17T00:00:00Z")
        val first = (0 until 6).map { i -> f.axis(start + i * 4 * 3_600_000L, if (i == 0) null else start + (i - 1) * 4 * 3_600_000L, 60) }
        val second = (0 until 6).map { i -> f.axis(start + i * 4 * 3_600_000L, if (i == 0) null else start + (i - 1) * 4 * 3_600_000L, 60) }
        first.indices.forEach { assertSame("label $it is reused", first[it], second[it]) }
    }

    @Test
    fun enumLabels() {
        val cases = listOf(
            "LIQUIDITY_SWEEP" to "Liquidity sweep",
            "NOT_CONFIGURED" to "Not configured",
            "HVN_A_BREAKOUT" to "HVN A breakout",
            "VWAP_RECLAIM" to "VWAP reclaim",
            "OOS_VALIDATED" to "OOS validated",
            "fair_value_gap" to "Fair value gap",
            "POC" to "POC",
        )
        cases.forEach { (id, e) -> assertEquals(id, e, EnumLabels.label(id)) }
        assertEquals(MissingValue.DASH, EnumLabels.label(null as String?))

        val seen = mutableListOf<String>()
        EnumLabels.missingReporter = { seen += it }
        try {
            EnumLabels.label("D04_TEST_UNMAPPED_X")
            EnumLabels.label("D04_TEST_UNMAPPED_X")
            assertEquals("an unmapped identifier is reported once", listOf("D04_TEST_UNMAPPED_X"), seen)
            assertTrue("D04_TEST_UNMAPPED_X" in EnumLabels.reportedMissing())
            EnumLabels.register("D04_TEST_MAPPED", "Mapped label")
            assertEquals("Mapped label", EnumLabels.label("D04_TEST_MAPPED"))
            assertFalse("D04_TEST_MAPPED" in seen)
        } finally {
            EnumLabels.missingReporter = null
        }
    }

    @Test
    fun identifiersAndMissingValues() {
        assertEquals("lab_e7de07fd…", IdFormatter.short("lab_e7de07fd4a2c"))
        assertEquals("ds-3f124d72…", IdFormatter.short("ds-3f124d7290a6"))
        assertEquals("short", IdFormatter.short("short"))
        assertEquals(MissingValue.DASH, IdFormatter.short(""))
        val m = MissingValue.of("feed not configured")
        assertEquals("—", m.display)
        assertEquals("Not available: feed not configured", m.accessibleLabel)
    }
}
