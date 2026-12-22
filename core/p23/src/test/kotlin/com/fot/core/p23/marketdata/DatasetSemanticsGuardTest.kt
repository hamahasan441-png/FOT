package com.fot.core.p23.marketdata

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.DatasetSemanticsGuard
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

/** Phase 04: instrument/venue/volume-meaning guard, timezone validation and DST-aware FX session gaps. */
class DatasetSemanticsGuardTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_765_000_000_000L
    private val h = 3_600_000L
    private var catalogCount = 0

    private fun catalog() = FileDatasetCatalog(File(tmp.root, "datasets-${catalogCount++}")) { now }

    private fun request(
        instrument: String = "EURUSD",
        assetClass: AssetClass = AssetClass.FX,
        venue: String = "owner-file",
        source: String = "unit-test",
        timeframe: Timeframe? = Timeframe.H1,
        volume: DatasetVolumeSemantics = DatasetVolumeSemantics.UNKNOWN,
        timezone: String = "UTC",
        isSynthetic: Boolean = false,
        instrumentType: InstrumentType = InstrumentType.UNKNOWN,
    ) = CsvImportRequest(
        instrument = instrument, assetClass = assetClass, venue = venue, source = source,
        licence = DatasetLicence.PUBLIC_TERMS, timeframe = timeframe, volumeSemantics = volume,
        timezoneOfSession = timezone, isSynthetic = isSynthetic, instrumentType = instrumentType,
    )

    private fun csv(times: List<Long>): String = buildString {
        append("timestamp,open,high,low,close,volume\n")
        for (t in times) append(t).append(",100.0,100.5,99.5,100.2,10\n")
    }

    private fun run(text: String, req: CsvImportRequest, c: FileDatasetCatalog = catalog()): ImportResult =
        CsvDatasetImporter(c) { now }.import(text.byteInputStream(), req, text.length.toLong(), null)

    private fun ok(r: ImportResult): DatasetManifest {
        assertTrue("expected success, got $r", r is ImportResult.Success)
        return (r as ImportResult.Success).manifest
    }

    private fun rejected(r: ImportResult, code: String) {
        assertTrue("expected rejection $code, got $r", r is ImportResult.Rejected)
        assertEquals(code, (r as ImportResult.Rejected).code)
    }

    private fun ms(iso: String): Long = Instant.parse(iso).toEpochMilli()

    private val fewBars = csv(listOf(ms("2024-01-02T10:00:00Z"), ms("2024-01-02T11:00:00Z")))

    @Test
    fun sessionTimezoneMustBeUtcOrAnIanaRegion() {
        assertTrue(DatasetSemanticsGuard.isValidSessionTimezone("UTC"))
        assertTrue(DatasetSemanticsGuard.isValidSessionTimezone("Europe/London"))
        assertTrue(DatasetSemanticsGuard.isValidSessionTimezone("America/New_York"))
        for (bad in listOf("", " UTC", "EST", "+02:00", "UTC+02:00", "Mars/Olympus", "europe/london")) {
            assertFalse("'$bad' must be refused", DatasetSemanticsGuard.isValidSessionTimezone(bad))
        }
        val c = catalog()
        rejected(run(fewBars, request(timezone = "Mars/Olympus"), c), DatasetSemanticsGuard.INVALID_TIMEZONE)
        rejected(run(fewBars, request(timezone = "+02:00"), c), DatasetSemanticsGuard.INVALID_TIMEZONE)
        assertTrue(c.list().isEmpty())
        val london = ok(run(fewBars, request(timezone = "Europe/London"), c))
        assertEquals("Europe/London", london.timezoneOfSession)
    }

    @Test
    fun futuresVenueRequiresExplicitFuturesTypeAndSpotExchangeVolumeIsRefused() {
        assertTrue(DatasetSemanticsGuard.isFuturesVenue("COMEX"))
        assertTrue(DatasetSemanticsGuard.isFuturesVenue("cme globex"))
        assertFalse(DatasetSemanticsGuard.isFuturesVenue("owner-file"))
        assertFalse(DatasetSemanticsGuard.isFuturesVenue("dukascopy"))

        val c = catalog()
        rejected(run(fewBars, request(instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "COMEX"), c), DatasetSemanticsGuard.VENUE_INSTRUMENT_TYPE_CONFLICT)
        rejected(run(fewBars, request(instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "COMEX", instrumentType = InstrumentType.SPOT), c), DatasetSemanticsGuard.VENUE_INSTRUMENT_TYPE_CONFLICT)
        rejected(run(fewBars, request(instrument = "EURUSD", assetClass = AssetClass.FX, venue = "CME Globex", instrumentType = InstrumentType.SPOT), c), DatasetSemanticsGuard.VENUE_INSTRUMENT_TYPE_CONFLICT)
        assertTrue(c.list().isEmpty())

        // Spot FX and spot metals cannot claim exchange-reported volume.
        rejected(run(fewBars, request(instrument = "EURUSD", assetClass = AssetClass.FX, venue = "dukascopy", instrumentType = InstrumentType.SPOT, volume = DatasetVolumeSemantics.EXCHANGE), c), DatasetSemanticsGuard.SPOT_EXCHANGE_VOLUME)
        rejected(run(fewBars, request(instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "dukascopy", volume = DatasetVolumeSemantics.EXCHANGE), c), DatasetSemanticsGuard.SPOT_EXCHANGE_VOLUME)
        rejected(run(fewBars, request(instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "owner-cfd", instrumentType = InstrumentType.CFD, volume = DatasetVolumeSemantics.EXCHANGE), c), DatasetSemanticsGuard.SPOT_EXCHANGE_VOLUME)
        assertTrue(c.list().isEmpty())

        // Honest combinations import and keep the declared type.
        val spot = ok(run(fewBars, request(instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "owner-spot", instrumentType = InstrumentType.SPOT, volume = DatasetVolumeSemantics.TICK_COUNT), c))
        assertEquals(InstrumentType.SPOT, spot.instrumentType)
        val futures = ok(run(fewBars, request(instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "COMEX", instrumentType = InstrumentType.FUTURES, volume = DatasetVolumeSemantics.EXCHANGE), c))
        assertEquals(InstrumentType.FUTURES, futures.instrumentType)
        val fxTicks = ok(run(fewBars, request(volume = DatasetVolumeSemantics.TICK_COUNT), c))
        assertEquals(InstrumentType.UNKNOWN, fxTicks.instrumentType)
        assertEquals(3, c.list().size)
    }

    @Test
    fun syntheticFlagsAndVolumeMeaningMustAgreeAndVenueIsRequired() {
        val c = catalog()
        rejected(run(fewBars, request(isSynthetic = true, volume = DatasetVolumeSemantics.EXCHANGE), c), DatasetSemanticsGuard.SYNTHETIC_EXCHANGE_VOLUME)
        rejected(run(fewBars, request(isSynthetic = false, volume = DatasetVolumeSemantics.SYNTHETIC), c), DatasetSemanticsGuard.SYNTHETIC_VOLUME_ON_REAL_DATA)
        rejected(run(fewBars, request(venue = "   "), c), DatasetSemanticsGuard.MISSING_METADATA)
        rejected(run(fewBars, request(instrument = "  "), c), DatasetSemanticsGuard.MISSING_METADATA)
        assertTrue(c.list().isEmpty())
        val synthetic = ok(run(csv(listOf(ms("2024-01-02T23:00:00Z"), ms("2024-01-03T00:00:00Z"))), request(isSynthetic = true, volume = DatasetVolumeSemantics.SYNTHETIC), c))
        assertEquals(DatasetVolumeSemantics.SYNTHETIC, synthetic.volumeSemantics)
        // Synthetic and non-synthetic FX series keep the plain gap rule (no weekend closure filter).
    }

    @Test
    fun sameCandlesForSpotAndFuturesGoldAreSeparateDatasets() {
        val c = catalog()
        val spotReq = request(instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "owner-spot", instrumentType = InstrumentType.SPOT, volume = DatasetVolumeSemantics.TICK_COUNT)
        val futuresReq = request(instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "COMEX", instrumentType = InstrumentType.FUTURES, volume = DatasetVolumeSemantics.EXCHANGE)
        val spot = ok(run(fewBars, spotReq, c))
        val futures = ok(run(fewBars, futuresReq, c))
        assertEquals(spot.fingerprint, futures.fingerprint)
        assertTrue("spot and futures must not collapse into one dataset", spot.datasetId != futures.datasetId)
        assertEquals(2, c.list().size)
        val spotAgain = run(fewBars, spotReq, c) as ImportResult.Success
        assertTrue(spotAgain.deduplicated)
        assertEquals(spot.datasetId, spotAgain.manifest.datasetId)
        // Same venue and type but different declared instrument type also stays separate.
        val unknownType = ok(run(fewBars, spotReq.copy(instrumentType = InstrumentType.UNKNOWN), c))
        assertTrue(unknownType.datasetId != spot.datasetId)
        assertEquals(3, c.list().size)
        assertEquals(DatasetManifest.SCHEMA_VERSION, spot.schemaVersion)
    }

    @Test
    fun fxWeekendClosureIsExcludedFromGapsInWinterAndSummer() {
        // Winter (EST, UTC-5): Friday 17:00 ET = 22:00 UTC, Sunday 17:00 ET = 22:00 UTC.
        val winter = ok(run(
            csv(listOf(ms("2024-01-05T20:00:00Z"), ms("2024-01-05T21:00:00Z"), ms("2024-01-07T22:00:00Z"), ms("2024-01-07T23:00:00Z"))),
            request(timezone = "America/New_York"),
        ))
        assertEquals(0, winter.qualityReport.gapCount)
        assertEquals(48, winter.qualityReport.expectedClosureBars)
        assertFalse(winter.qualityReport.flags.contains(DataQualityState.GAP_DETECTED))
        assertEquals(DataQualityState.VALID, winter.qualityReport.quality)
        assertTrue(winter.qualityReport.issues.any { it.contains("expected market closure") })

        // Summer (EDT, UTC-4): Friday 17:00 ET = 21:00 UTC, Sunday 17:00 ET = 21:00 UTC.
        // A fixed 17:00 UTC rule or a fixed UTC-5 offset would leave open bars inside the gap.
        val summer = ok(run(
            csv(listOf(ms("2024-07-05T20:00:00Z"), ms("2024-07-07T21:00:00Z"), ms("2024-07-07T22:00:00Z"))),
            request(timezone = "America/New_York"),
        ))
        assertEquals(0, summer.qualityReport.gapCount)
        assertEquals(48, summer.qualityReport.expectedClosureBars)
        assertEquals(DataQualityState.VALID, summer.qualityReport.quality)
    }

    @Test
    fun weekdayGapAndNonFxGapStillReportGapDetected() {
        val fx = ok(run(csv(listOf(ms("2024-01-09T10:00:00Z"), ms("2024-01-09T11:00:00Z"), ms("2024-01-09T14:00:00Z"))), request()))
        assertEquals(1, fx.qualityReport.gapCount)
        assertEquals(2, fx.qualityReport.gaps.single().missingBarsEstimate)
        assertEquals(0, fx.qualityReport.expectedClosureBars)
        assertTrue(fx.qualityReport.flags.contains(DataQualityState.GAP_DETECTED))
        assertEquals(DataQualityState.GAP_DETECTED, fx.qualityReport.quality)

        // Futures and synthetic FX data do not get the spot-FX weekend exemption.
        val futures = ok(run(
            csv(listOf(ms("2024-01-05T21:00:00Z"), ms("2024-01-07T22:00:00Z"))),
            request(instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "COMEX", instrumentType = InstrumentType.FUTURES, volume = DatasetVolumeSemantics.EXCHANGE),
        ))
        assertEquals(1, futures.qualityReport.gapCount)
        assertEquals(0, futures.qualityReport.expectedClosureBars)
        assertTrue(futures.qualityReport.flags.contains(DataQualityState.GAP_DETECTED))

        val synthetic = ok(run(
            csv(listOf(ms("2024-01-05T21:00:00Z"), ms("2024-01-07T22:00:00Z"))),
            request(isSynthetic = true, volume = DatasetVolumeSemantics.SYNTHETIC),
        ))
        assertEquals(1, synthetic.qualityReport.gapCount)
        assertEquals(0, synthetic.qualityReport.expectedClosureBars)
    }
}
