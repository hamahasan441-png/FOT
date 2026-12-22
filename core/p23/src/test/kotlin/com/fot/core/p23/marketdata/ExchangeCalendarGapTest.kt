package com.fot.core.p23.marketdata

import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CorporateActionAdjustment
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.DatasetSemanticsGuard
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** Phase 04: explicit exchange session and holiday calendar for gap detection. */
class ExchangeCalendarGapTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone: ZoneId = ZoneId.of("America/New_York")
    private val now = 1_765_000_000_000L
    private var count = 0

    private val calendar = ExchangeCalendar(
        id = "test-exchange",
        timeZone = zone,
        sessions = listOf(TradingSession(9 * 60, 17 * 60)),
        holidays = setOf(LocalDate.of(2024, 1, 1)),
        earlyCloses = mapOf(LocalDate.of(2024, 1, 3) to listOf(TradingSession(9 * 60, 13 * 60))),
        holidaySource = "unit-test holiday list",
    )

    private fun localMs(month: Int, day: Int, hour: Int, minute: Int = 0): Long =
        ZonedDateTime.of(2024, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun bar(ts: Long) = Candle(ts, 100.0, 101.0, 99.5, 100.5, 1000.0)

    /** Session bars: Jan 2 full, Jan 3 early close (09:00-13:00), Jan 4 full, Jan 5 full; Jan 1 holiday. */
    private val sessionTimestamps: List<Long> = buildList {
        for (hour in 9..16) add(localMs(1, 2, hour))
        for (hour in 9..12) add(localMs(1, 3, hour))
        for (hour in 9..16) add(localMs(1, 4, hour))
        for (hour in 9..16) add(localMs(1, 5, hour))
    }

    private fun csv(timestamps: List<Long>): String = buildString {
        append("timestamp,open,high,low,close,volume\n")
        for (ts in timestamps) append("$ts,100.0,101.0,99.5,100.5,1000\n")
    }

    private fun catalog() = FileDatasetCatalog(File(tmp.root, "datasets-${count++}")) { now }

    private fun request(
        sessionCalendar: ExchangeCalendar? = calendar,
        timezone: String = "America/New_York",
        isSynthetic: Boolean = false,
    ): CsvImportRequest {
        val equity = !isSynthetic
        return CsvImportRequest(
            instrument = if (equity) "AAPL" else "EURUSD",
            assetClass = if (equity) AssetClass.EQUITY else AssetClass.FX,
            venue = "test", source = "unit-test", licence = DatasetLicence.PUBLIC_TERMS,
            timeframe = Timeframe.H1, timezoneOfSession = timezone, isSynthetic = isSynthetic,
            instrumentType = if (equity) InstrumentType.EQUITY else InstrumentType.UNKNOWN,
            corporateActionAdjustment = if (equity) CorporateActionAdjustment.ADJUSTED else CorporateActionAdjustment.NOT_APPLICABLE,
            sessionCalendar = sessionCalendar,
        )
    }

    @Test
    fun calendarChecksLocalSessionsWeekendsHolidaysAndEarlyCloses() {
        assertTrue(calendar.isOpenAt(localMs(1, 2, 9)))
        assertTrue(calendar.isOpenAt(localMs(1, 2, 16, 59)))
        assertFalse(calendar.isOpenAt(localMs(1, 2, 8, 59)))
        assertFalse(calendar.isOpenAt(localMs(1, 2, 17)))
        // Jan 1 is a listed holiday; Jan 6 is a Saturday.
        assertFalse(calendar.isOpenAt(localMs(1, 1, 10)))
        assertTrue(calendar.isHoliday(LocalDate.of(2024, 1, 1)))
        assertFalse(calendar.isOpenAt(localMs(1, 6, 12)))
        // Jan 3 closes at 13:00.
        assertTrue(calendar.isEarlyClose(LocalDate.of(2024, 1, 3)))
        assertTrue(calendar.isOpenAt(localMs(1, 3, 12, 59)))
        assertFalse(calendar.isOpenAt(localMs(1, 3, 13)))
        assertTrue(calendar.sessionsOn(LocalDate.of(2024, 1, 3)).single().closeMinute == 13 * 60)
        assertTrue(calendar.sessionsOn(LocalDate.of(2024, 1, 1)).isEmpty())
        assertTrue(calendar.sessionsOn(LocalDate.of(2024, 1, 6)).isEmpty())
        // Same local time is 14:00 UTC in January; the calendar uses the exchange zone.
        assertEquals(localMs(1, 2, 9), ZonedDateTime.of(2024, 1, 2, 14, 0, 0, 0, ZoneId.of("UTC")).toInstant().toEpochMilli())
        assertFalse(calendar.isExpectedClosure(localMs(1, 2, 12)))
        assertTrue(calendar.isExpectedClosure(localMs(1, 2, 17)))

        // Without the early-close entry the same day trades to 17:00.
        val normalDay = calendar.copy(earlyCloses = emptyMap())
        assertTrue(normalDay.isOpenAt(localMs(1, 3, 14)))
        assertFalse(calendar.isOpenAt(localMs(1, 3, 14)))
        val overnightSplit = TradingSession(20 * 60, 24 * 60)
        assertTrue(overnightSplit.contains(23 * 60 + 59))
        assertFalse(overnightSplit.contains(0))

        for (bad in listOf<() -> Any>(
            { calendar.copy(id = " ") },
            { calendar.copy(sessions = emptyList()) },
            { calendar.copy(tradingDays = emptySet()) },
            { calendar.copy(holidaySource = "") },
            { calendar.copy(earlyCloses = mapOf(LocalDate.of(2024, 1, 2) to emptyList())) },
            { calendar.copy(earlyCloses = mapOf(LocalDate.of(2024, 1, 1) to listOf(TradingSession(9 * 60, 13 * 60)))) },
            { TradingSession(0, 0) },
            { TradingSession(-1, 60) },
            { TradingSession(60, 1_441) },
            { TradingSession(600, 540) },
        )) {
            assertTrue(runCatching { bad() }.isFailure)
        }
        val mondayOnly = ExchangeCalendar("one-day", zone, listOf(TradingSession(9 * 60, 10 * 60)), tradingDays = setOf(DayOfWeek.MONDAY))
        assertTrue(mondayOnly.isOpenAt(localMs(1, 8, 9))) // Monday 8 January 2024
        assertFalse(mondayOnly.isOpenAt(localMs(1, 2, 9))) // Tuesday
    }

    @Test
    fun validatorExcludesHolidayAndAfterHoursSlotsButKeepsOpenDayGaps() {
        val bars = sessionTimestamps.map(::bar)
        val closed = DataQualityValidator.validateSeries(bars, Timeframe.H1, expectedClosure = calendar::isExpectedClosure)
        assertEquals(0, closed.gapCount)
        assertEquals(52, closed.expectedClosureBars)
        assertEquals(DataQualityState.VALID, closed.quality)
        assertFalse(closed.flags.contains(DataQualityState.GAP_DETECTED))
        assertTrue(closed.issues.any { it.contains("52 missing bar(s) fall in the expected market closure") })

        // Without the calendar the same series has gaps (holiday, overnight, early close).
        val plain = DataQualityValidator.validateSeries(bars, Timeframe.H1)
        assertTrue(plain.gapCount > 0)
        assertTrue(plain.flags.contains(DataQualityState.GAP_DETECTED))

        // Missing one bar inside an open session is still a gap.
        val missingOpen = bars.filterNot { it.openTimeEpochMs == localMs(1, 4, 11) }
        val openGap = DataQualityValidator.validateSeries(missingOpen, Timeframe.H1, expectedClosure = calendar::isExpectedClosure)
        assertEquals(1, openGap.gapCount)
        assertTrue(openGap.flags.contains(DataQualityState.GAP_DETECTED))
        assertEquals(52, openGap.expectedClosureBars)
        assertNotEqualsValid(openGap.quality)

        // Missing a whole trading day: only the eight open-session bars count as missing; the rest is closure.
        val missingDay = bars.filterNot { it.openTimeEpochMs in localMs(1, 4, 9)..localMs(1, 4, 16) }
        val dayGap = DataQualityValidator.validateSeries(missingDay, Timeframe.H1, expectedClosure = calendar::isExpectedClosure)
        assertEquals(1, dayGap.gapCount)
        assertEquals(52, dayGap.expectedClosureBars)
        assertTrue(dayGap.flags.contains(DataQualityState.GAP_DETECTED))
    }

    private fun assertNotEqualsValid(quality: DataQualityState) {
        assertTrue("expected a non-VALID quality, got $quality", quality != DataQualityState.VALID)
    }

    @Test
    fun importerAppliesTheCalendarStoresItsSummaryAndRejectsBadUse() {
        val c = catalog()
        val csvText = csv(sessionTimestamps)
        val imported = CsvDatasetImporter(c) { now }.import(csvText.byteInputStream(), request(), csvText.length.toLong(), null)
        assertTrue("import: $imported", imported is ImportResult.Success)
        val m = (imported as ImportResult.Success).manifest
        assertEquals(28L, m.recordCount)
        assertEquals(0, m.qualityReport.gapCount)
        assertEquals(52, m.qualityReport.expectedClosureBars)
        assertEquals(DataQualityState.VALID, m.qualityReport.quality)
        assertTrue(m.qualityReport.issues.any { it.contains("Session calendar 'test-exchange' applied") })
        val info = m.sessionCalendar!!
        assertEquals("test-exchange", info.id)
        assertEquals("America/New_York", info.timeZone)
        assertEquals(listOf("2024-01-01"), info.holidays)
        assertEquals("2024-01-03", info.earlyCloses.single().date)
        assertEquals(13 * 60, info.earlyCloses.single().sessions.single().closeMinute)
        assertEquals("unit-test holiday list", info.holidaySource)
        assertEquals(listOf("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY"), info.tradingDays)

        // Manifest JSON round trip; old JSON without the field decodes as null.
        val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        val full = json.encodeToJsonElement(DatasetManifest.serializer(), m).jsonObject
        assertEquals(info, json.decodeFromJsonElement(DatasetManifest.serializer(), full).sessionCalendar)
        assertEquals(null, json.decodeFromJsonElement(DatasetManifest.serializer(), JsonObject(full - "sessionCalendar")).sessionCalendar)

        // A missing bar inside an open session is reported as a gap.
        val gapCsv = csv(sessionTimestamps.filterNot { it == localMs(1, 4, 11) })
        val gapped = CsvDatasetImporter(catalog()) { now }.import(gapCsv.byteInputStream(), request(), gapCsv.length.toLong(), null) as ImportResult.Success
        assertEquals(1, gapped.manifest.qualityReport.gapCount)
        assertTrue(gapped.manifest.qualityReport.flags.contains(DataQualityState.GAP_DETECTED))

        // The calendar time zone must match the declared session time zone.
        val mismatchCatalog = catalog()
        val mismatch = CsvDatasetImporter(mismatchCatalog) { now }.import(csvText.byteInputStream(), request(timezone = "UTC"), csvText.length.toLong(), null)
        assertTrue(mismatch is ImportResult.Rejected)
        assertEquals(DatasetSemanticsGuard.CALENDAR_TIMEZONE_MISMATCH, (mismatch as ImportResult.Rejected).code)
        assertTrue(mismatchCatalog.list().isEmpty())

        // Synthetic data cannot claim an exchange session calendar.
        val synthetic = CsvDatasetImporter(catalog()) { now }.import(csvText.byteInputStream(), request(isSynthetic = true), csvText.length.toLong(), null)
        assertTrue(synthetic is ImportResult.Rejected)
        assertEquals(DatasetSemanticsGuard.SYNTHETIC_SESSION_CALENDAR, (synthetic as ImportResult.Rejected).code)
    }
}
