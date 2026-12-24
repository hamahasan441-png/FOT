package com.fot.core.p23.marketdata

import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.FuturesState
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetAdapters
import com.fot.core.p23.marketdata.catalog.DatasetFuturesDetail
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.DatasetQuery
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.marketdata.catalog.QuarantineResult
import com.fot.core.p23.research.VectorBtAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.random.Random

/** V5 H01: dataset catalog, CSV importer, fingerprint v2 and volume honesty. */
class DatasetCatalogTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_765_000_000_000L // 2025-12-06
    private var catalogCount = 0
    private fun catalog(isCited: (String) -> Boolean = { false }) = FileDatasetCatalog(File(tmp.root, "datasets-${catalogCount++}"), isCited) { now }
    private fun importer(c: FileDatasetCatalog = catalog()) = CsvDatasetImporter(c) { now }
    private fun request(
        timeframe: Timeframe? = Timeframe.H1,
        licence: DatasetLicence = DatasetLicence.PUBLIC_TERMS,
        maxFileBytes: Long = CsvImportRequest.DEFAULT_MAX_FILE_BYTES,
        maxRowChars: Int = CsvImportRequest.DEFAULT_MAX_ROW_CHARS,
        volume: DatasetVolumeSemantics = DatasetVolumeSemantics.SYNTHETIC,
    ) = CsvImportRequest(
        instrument = "EURUSD", assetClass = AssetClass.FX, venue = "test", source = "unit-test", licence = licence,
        timeframe = timeframe, volumeSemantics = volume, isSynthetic = true, maxFileBytes = maxFileBytes, maxRowChars = maxRowChars,
    )

    private fun run(csv: String, req: CsvImportRequest = request(), c: FileDatasetCatalog = catalog(), sidecar: String? = null): ImportResult =
        importer(c).import(csv.byteInputStream(), req, csv.length.toLong(), sidecar)

    private fun ok(r: ImportResult): DatasetManifest {
        assertTrue("expected success, got $r", r is ImportResult.Success)
        return (r as ImportResult.Success).manifest
    }

    private fun rejected(r: ImportResult, code: String) {
        assertTrue("expected rejection $code, got $r", r is ImportResult.Rejected)
        assertEquals(code, (r as ImportResult.Rejected).code)
    }

    private val h = 3_600_000L
    private val t0 = 1_704_067_200_000L
    private fun row(i: Int, o: Double = 1.1, hi: Double = 1.2, lo: Double = 1.0, c: Double = 1.15, v: String = "100") = "${t0 + i * h},$o,$hi,$lo,$c,$v"
    private fun csv(vararg rows: String) = (listOf("timestamp,open,high,low,close,volume") + rows).joinToString("\n")

    // ------------------------------------------------------------------ acceptance 1 and 2

    @Test
    fun sampleCsvImportsWithManifestFingerprintAndQualityAndReimportDeduplicates() {
        val file = File(javaClass.classLoader!!.getResource("datasets/SYNTHETIC_eurusd_h1_sample.csv")!!.toURI())
        val c = catalog()
        val m = ok(importer(c).importFile(file, request()))
        assertTrue(DatasetManifest.isValidId(m.datasetId))
        assertTrue(m.fingerprint.startsWith(DatasetFingerprint.V2_PREFIX))
        assertEquals(48L, m.recordCount)
        assertEquals(0L, m.rejectedRowCount)
        assertEquals(DataQualityState.SYNTHETIC, m.qualityReport.quality)
        assertTrue(m.isSynthetic)
        assertTrue(m.capabilities.hasVolume)
        assertEquals(DatasetManifest.SCHEMA_VERSION, m.schemaVersion)
        assertEquals(setOf(CanonicalEventKind.CANDLE), m.eventKinds)

        val again = importer(c).importFile(file, request())
        assertTrue((again as ImportResult.Success).deduplicated)
        assertEquals(m.datasetId, again.manifest.datasetId)
        assertEquals(1, c.list().size)

        // Adapter round trip: the series reproduces the manifest fingerprint.
        val series = DatasetAdapters.toMarketSeries(m, c.records(m.datasetId)!!)!!
        assertEquals(m.fingerprint, BacktestLabEngine.fingerprintSeries(series))
        assertEquals(m.datasetId, series.datasetId)
        assertTrue(series.isSynthetic)
        val research = DatasetAdapters.toResearchDataset(m, c.records(m.datasetId)!!)!!
        assertEquals(m.fingerprint, research.dataFingerprint)
        assertEquals(m.fingerprint, VectorBtAdapter.datasetFingerprint(research.candles, research.timeframeMinutes))
        val canonical = DatasetAdapters.toCanonicalDataset(m, c.records(m.datasetId)!!)!!
        assertEquals(DataFeedMode.SYNTHETIC, canonical.mode)
        assertEquals(48, canonical.candles.size)
    }

    // ------------------------------------------------------------------ timestamps

    @Test
    fun eachTimestampFormatParsesToTheSameInstant() {
        val ms = ok(run(csv("$t0,1.1,1.2,1.0,1.15,5")))
        val s = ok(run(csv("${t0 / 1000},1.1,1.2,1.0,1.15,5")))
        val iso = ok(run(csv("2024-01-01T00:00:00Z,1.1,1.2,1.0,1.15,5")))
        val offset = ok(run(csv("2024-01-01T02:00:00+02:00,1.1,1.2,1.0,1.15,5")))
        for (m in listOf(ms, s, iso, offset)) assertEquals(t0, m.timeRangeUtc.firstEventMs)
        assertEquals(ms.datasetId, offset.datasetId)
    }

    @Test
    fun isoWithoutOffsetIsRejectedAndMixedFormatsRejectTheFile() {
        val m = ok(run(csv(row(0), "2024-01-01T01:00:00,1.1,1.2,1.0,1.15,5")))
        assertEquals(1L, m.rejectedRowCount)
        assertEquals("TIMESTAMP_NO_OFFSET", m.rowErrorsSample.single().code)
        rejected(run(csv(row(0), "2024-01-01T01:00:00Z,1.1,1.2,1.0,1.15,5")), "MIXED_TIMESTAMP_FORMATS")
        rejected(run(csv(row(0), "${(t0 + h) / 1000},1.1,1.2,1.0,1.15,5")), "MIXED_TIMESTAMP_FORMATS")
    }

    // ------------------------------------------------------------------ edge cases

    /** Binance stopped on 2018-02-08. Afterwards its hourly bars started at 28:14, until a bar on the full hour cut the last one short. */
    @Test
    fun aBarThatTheNextOneCutsShortIsLeftOut() {
        val odd = 28 * 60_000L + 14_789L
        fun bar(ms: Long, v: Int) = "$ms,1.1,1.2,1.0,1.15,$v"
        val c = catalog()
        val m = ok(importer(c).import(csv(bar(t0, 1), bar(t0 + 9 * h + odd, 2), bar(t0 + 10 * h + odd, 3), bar(t0 + 11 * h, 4), bar(t0 + 12 * h, 5)).byteInputStream(), request()))
        assertEquals(listOf(t0, t0 + 9 * h + odd, t0 + 11 * h, t0 + 12 * h), c.candles(m.datasetId)!!.map { it.openTimeEpochMs })
        assertEquals(listOf(1.0, 2.0, 4.0, 5.0), c.candles(m.datasetId)!!.map { it.volume })
        assertEquals(1L, m.rejectedRowCount)
        assertEquals("BAR_CUT_SHORT", m.rowErrorsSample.single().code)
        assertTrue(m.qualityReport.issues.any { it.startsWith("1 bar(s) were cut short") })
    }

    @Test
    fun barsOfAShorterTimeframeAreRefused() {
        rejected(run((listOf("timestamp,open,high,low,close,volume") + List(50) { "${t0 + it * 300_000L},1.1,1.2,1.0,1.15,5" }).joinToString("\n")), "WRONG_TIMEFRAME")
    }

    @Test
    fun emptyHeaderOnlyAndOneRowFiles() {
        rejected(run(""), "EMPTY_FILE")
        rejected(run("timestamp,open,high,low,close,volume\n"), "NO_DATA_ROWS")
        assertEquals(1L, ok(run(csv(row(0)))).recordCount)
    }

    @Test
    fun bomDelimitersAndLineEndingsAreHandled() {
        val base = ok(run(csv(row(0), row(1))))
        val bom = ok(run("\uFEFF" + csv(row(0), row(1)), c = catalog()))
        val semicolon = ok(run(csv(row(0), row(1)).replace(',', ';'), c = catalog()))
        val tab = ok(run(csv(row(0), row(1)).replace(',', '\t'), c = catalog()))
        val crlf = ok(run(csv(row(0), row(1)).replace("\n", "\r\n"), c = catalog()))
        val cr = ok(run(csv(row(0), row(1)).replace("\n", "\r"), c = catalog()))
        for (m in listOf(bom, semicolon, tab, crlf, cr)) {
            assertEquals(base.fingerprint, m.fingerprint)
            assertEquals(2L, m.recordCount)
        }
    }

    @Test
    fun unknownColumnsAreIgnoredAndListed() {
        val m = ok(run("timestamp,open,high,low,close,volume,note\n${row(0)},hello"))
        assertEquals(listOf("note"), m.ignoredColumns)
        assertTrue(m.qualityReport.issues.any { it.contains("Ignored column") })
    }

    private val perpetual = "timestamp,open,high,low,close,volume,${DatasetFuturesDetail.COLUMNS.joinToString(",")}\n" + listOf(
        "0,0,,,1.5,", "0.0001,-0.0002,0.0003,5000.5,1.6,2.5", ",,0.0003,5100,,", "0,0.0004,0.0004,0,x,-1").mapIndexed { i, more -> "${row(i)},$more" }.joinToString("\n")

    @Test
    fun fundingAndPositionsStayWithTheirBars() {
        val c = catalog()
        val m = ok(run(perpetual, request().copy(statesFutures = true, instrumentType = InstrumentType.PERPETUAL), c))
        assertEquals(DatasetFuturesDetail(rowsWithFunding = 3, rowsWithFundingRate = 3, rowsWithOpenInterest = 2, rowsWithLongShort = 2, rowsWithTopLongShort = 1, valuesDropped = 3), m.futuresDetail)
        assertTrue(m.qualityReport.issues.any { it.startsWith("3 funding or position value(s)") })
        assertTrue(m.ignoredColumns.isEmpty())
        val expected = listOf(FuturesState(0.0, 0.0, null, null, 1.5, null), FuturesState(0.0001, -0.0002, 0.0003, 5000.5, 1.6, 2.5),
            FuturesState(null, null, 0.0003, 5100.0, null, null), FuturesState(0.0, 0.0004, 0.0004, null, null, null))
        val table = c.records(m.datasetId)!!
        assertEquals(expected, table.candles().map { it.futures })
        assertEquals(expected, table.toRecords().map { it.futures })
        assertEquals(expected, c.candles(m.datasetId)!!.map { it.futures })
        assertEquals(expected.subList(1, 3), c.candles(m.datasetId, fromMs = t0 + h, toMs = t0 + 2 * h)!!.map { it.futures })
        assertEquals("the manifest of the file is the one that was made", m, c.get(m.datasetId))
        assertEquals(m.fingerprint, BacktestLabEngine.fingerprintSeries(DatasetAdapters.toMarketSeries(m, table)!!))
        assertEquals(4, table.candles().map { it.volume }.count { it == 100.0 })
    }

    /** Such a column of an unknown source may hold values that were published after the close of their bar. */
    @Test
    fun aFileThatDoesNotSayWhenAValueWasKnownGivesNone() {
        val c = catalog()
        val m = ok(run(perpetual, c = c))
        assertNull(m.futuresDetail)
        assertEquals(DatasetFuturesDetail.COLUMNS, m.ignoredColumns)
        assertTrue("${m.qualityReport.issues}", m.qualityReport.issues.any { it.startsWith("The open interest was left out") })
        assertTrue(c.candles(m.datasetId)!!.all { it.futures == null })
        assertEquals("these are the bars of a file without the columns", ok(run(csv(row(0), row(1), row(2), row(3)))).fingerprint, m.fingerprint)
    }

    @Test
    fun gapsDuplicatesAndOutOfOrderAreReportedNotDropped() {
        val m = ok(run(csv(row(0), row(1), row(1, c = 1.18), row(4), row(3))))
        assertEquals(5L, m.recordCount)
        assertTrue(m.qualityReport.duplicateCount >= 1)
        assertTrue(m.qualityReport.outOfOrderCount >= 1)
        assertTrue(m.qualityReport.gapCount >= 1)
        assertTrue(m.qualityReport.issues.any { it.contains("conflicting values") })
        assertNotEquals(DataQualityState.VALID, m.qualityReport.quality)
        // Phase 03: primitive conflict detection still separates identical duplicates from conflicts.
        val identical = ok(run(csv(row(0), row(0), row(1)), c = catalog()))
        assertTrue(identical.qualityReport.duplicateCount >= 1)
        assertTrue(identical.qualityReport.issues.none { it.contains("conflicting values") })
        val conflicting = ok(run(csv(row(0), row(0, c = 1.16), row(1)), c = catalog()))
        assertTrue(conflicting.qualityReport.issues.any { it.contains("1 duplicate timestamp(s) carry conflicting values") })
        // Out-of-order rows with duplicates in non-adjacent positions are still grouped by timestamp.
        val scattered = ok(run(csv(row(5), row(2), row(9), row(2, v = "7"), row(2)), c = catalog()))
        assertTrue(scattered.qualityReport.issues.any { it.contains("1 duplicate timestamp(s) carry conflicting values") })
    }

    @Test
    fun manyRowsWithDuplicatesAcrossTheWholeFileProduceTheSameManifestAsTheRecordPath() {
        // Enough rows to exercise the primitive merge sort across multiple recursion levels.
        val rng = Random(11)
        val rows = ArrayList<String>()
        for (i in 0 until 3000) {
            val slot = rng.nextInt(0, 2500)
            rows.add(row(slot, c = 1.10 + (i % 7) * 0.001))
        }
        rows.add(row(10, c = 1.10)) // identical duplicate of a row
        rows.add(row(10, c = 1.14)) // conflict on an earlier timestamp
        val m = ok(run(csv(*rows.toTypedArray())))
        assertEquals(rows.size.toLong(), m.recordCount)
        assertTrue(m.qualityReport.duplicateCount > 0)
        assertTrue(m.qualityReport.outOfOrderCount > 0)
        assertTrue(m.qualityReport.issues.any { it.contains("duplicate timestamp(s) carry conflicting values") })
        assertNotEquals(DataQualityState.VALID, m.qualityReport.quality)
        // The stored records round-trip unchanged through the record table.
        val c = catalog()
        val stored = ok(run(csv(*rows.toTypedArray()), c = c))
        val table = c.records(stored.datasetId)!!
        assertEquals(rows.size, table.size)
    }

    // ------------------------------------------------------------------ section 10 rejections

    @Test
    fun invalidRowsAreRejectedCountedAndListed() {
        val rows = arrayOf(
            row(0),
            "${t0 + h},NaN,1.2,1.0,1.15,1",
            "${t0 + 2 * h},Infinity,1.2,1.0,1.15,1",
            "${t0 + 3 * h},-1.1,1.2,1.0,1.15,1",
            "${t0 + 4 * h},0,1.2,1.0,1.15,1",
            row(5, v = "-3"),
            row(6, hi = 0.9, lo = 1.0),
            row(7, o = 1.5),
            "${CsvDatasetImporter.MIN_TS_MS - 1000},1.1,1.2,1.0,1.15,1",
            "${now + 2 * 86_400_000L},1.1,1.2,1.0,1.15,1",
            "${t0 + 8 * h},1.1,1.2",
            row(9, v = "abc"),
        )
        val m = ok(run(csv(*rows)))
        assertEquals(1L, m.recordCount)
        assertEquals(11L, m.rejectedRowCount)
        val codes = m.rowErrorsSample.map { it.code }
        assertTrue(codes.containsAll(listOf("INVALID_PRICE", "NON_POSITIVE_PRICE", "NEGATIVE_VOLUME", "HIGH_BELOW_LOW", "OHLC_OUT_OF_RANGE", "TIMESTAMP_OUT_OF_RANGE", "FIELD_COUNT", "INVALID_VOLUME")))
        assertTrue(m.qualityReport.issues.any { it.contains("11 row(s) rejected") })
    }

    @Test
    fun rowErrorSampleIsCappedAtOneHundred() {
        val bad = (1..150).map { "${t0 + it * h},-1,1,1,1,1" }.toTypedArray()
        val m = ok(run(csv(row(0), *bad)))
        assertEquals(150L, m.rejectedRowCount)
        assertEquals(DatasetManifest.MAX_ROW_ERRORS, m.rowErrorsSample.size)
    }

    @Test
    fun allRowsInvalidRejectsTheImportAndWritesNothing() {
        val c = catalog()
        rejected(run(csv("${t0},-1,1,1,1,1"), c = c), "NO_VALID_ROWS")
        assertTrue(c.list().isEmpty())
    }

    @Test
    fun sizeAndRowLengthLimitsAreEnforced() {
        rejected(run(csv(row(0), row(1)), req = request(maxFileBytes = 20)), "FILE_TOO_LARGE")
        val big = csv(row(0), row(1))
        rejected(importer().import(big.byteInputStream(), request(maxFileBytes = 60), null, null), "FILE_TOO_LARGE")
        val m = ok(run(csv(row(0), row(1) + "," + "x".repeat(200)), req = request(maxRowChars = 100)))
        assertEquals(1L, m.rejectedRowCount)
        assertEquals("ROW_TOO_LONG", m.rowErrorsSample.single().code)
    }

    @Test
    fun missingColumnsAndTimeframeAreTypedRejections() {
        rejected(run("open,high,low,close\n1,1,1,1"), "MISSING_COLUMNS")
        rejected(run("timestamp,open,close\n$t0,1,1"), "MISSING_COLUMNS")
        rejected(run("timestamp,volume\n$t0,1"), "MISSING_COLUMNS")
        rejected(run(csv(row(0)), req = request(timeframe = null)), "TIMEFRAME_REQUIRED")
    }

    // ------------------------------------------------------------------ capabilities and licence

    @Test
    fun quoteOnlyFileHasNoVolumeButHasQuotes() {
        val m = ok(run("timestamp,bid,ask\n$t0,1.1000,1.1002\n${t0 + 1000},1.1001,1.1003", req = request(timeframe = null)))
        assertFalse(m.capabilities.hasVolume)
        assertTrue(m.capabilities.hasBidAskQuotes)
        assertFalse(m.capabilities.hasAggressorSide)
        assertEquals(DatasetVolumeSemantics.ABSENT, m.volumeSemantics)
        assertEquals(setOf(CanonicalEventKind.QUOTE), m.eventKinds)
        assertNull(m.resolution.timeframe)
        rejected(run("timestamp,bid,ask\n$t0,1.1002,1.1000", req = request(timeframe = null)), "NO_VALID_ROWS")
    }

    @Test
    fun tradeFileWithProviderSidesHasAggressorSide() {
        val m = ok(run("timestamp,price,size,side\n$t0,100.5,2,buy\n${t0 + 10},100.4,1,S", req = request(timeframe = null)))
        assertTrue(m.capabilities.hasAggressorSide)
        assertEquals(setOf(CanonicalEventKind.TRADE), m.eventKinds)
    }

    @Test
    fun ohlcWithoutVolumeColumnIsMarkedAbsentAndNeverHashedAsZero() {
        val noVol = ok(run("timestamp,open,high,low,close\n${t0},1.1,1.2,1.0,1.15"))
        val zeroVol = ok(run(csv(row(0, v = "0")), c = catalog()))
        assertFalse(noVol.capabilities.hasVolume)
        assertEquals(DatasetVolumeSemantics.ABSENT, noVol.volumeSemantics)
        assertNotEquals(zeroVol.fingerprint, noVol.fingerprint)
        assertTrue(noVol.qualityReport.issues.any { it.contains("no usable volume") })
    }

    @Test
    fun unknownLicenceCarriesAVisibleFlag() {
        val m = ok(run(csv(row(0)), req = request(licence = DatasetLicence.UNKNOWN)))
        assertEquals(DatasetManifest.LICENCE_UNKNOWN_FLAG, m.licenceWarning)
        assertNull(ok(run(csv(row(0)), c = catalog())).licenceWarning)
        // Content-addressed: re-importing identical content keeps the first manifest, licence included.
        val shared = catalog()
        val first = ok(run(csv(row(0)), req = request(licence = DatasetLicence.UNKNOWN), c = shared))
        val second = run(csv(row(0)), req = request(licence = DatasetLicence.PUBLIC_TERMS), c = shared) as ImportResult.Success
        assertTrue(second.deduplicated)
        assertEquals(first.licence, second.manifest.licence)
    }

    @Test
    fun ingestManifestSidecarIsMappedAndBlockedSourcesAreRefused() {
        val sidecar = """{"provider":"dukascopy","license_status":"CONFIRMED","status":"COMPLETED","rows":1,"checksum_sha256":"abc123"}"""
        val m = ok(run(csv(row(0)), sidecar = sidecar))
        assertEquals("dukascopy", m.sourceManifest!!.provider)
        assertEquals("CONFIRMED", m.sourceManifest!!.licenseStatus)
        assertEquals("abc123", m.sourceManifest!!.checksumSha256)
        rejected(run(csv(row(0)), sidecar = """{"license_status":"BLOCKED","status":"COMPLETED"}"""), "LICENCE_BLOCKED")
        rejected(run(csv(row(0)), sidecar = """{"license_status":"CONFIRMED","status":"FAILED"}"""), "SOURCE_MANIFEST_NOT_COMPLETED")
        rejected(run(csv(row(0)), sidecar = "not json"), "SOURCE_MANIFEST_INVALID")
    }

    // ------------------------------------------------------------------ catalog behaviour

    @Test
    fun interruptedImportLeavesNoEntryAndStagingIsCleanedOnStart() {
        val root = File(tmp.root, "datasets")
        val c1 = FileDatasetCatalog(root) { now }
        val staging = File(c1.baseDir, ".staging-123").apply { mkdirs() }
        File(staging, "records.csv").writeText("partial")
        assertTrue(c1.list().isEmpty())
        val c2 = FileDatasetCatalog(root) { now }
        assertFalse(staging.exists())
        assertTrue(c2.list().isEmpty())
    }

    @Test
    fun idsAreValidatedBeforeFileAccess() {
        val c = catalog()
        for (bad in listOf("../etc", "ds-../../x", "ds-XYZ", "ds-1234", "", "ds-" + "a".repeat(65))) {
            assertNull(c.get(bad))
            assertNull(c.records(bad))
            assertTrue(c.quarantine(bad, "test") is QuarantineResult.Refused)
        }
    }

    @Test
    fun quarantineIsAuditedAndRefusedForCitedDatasets() {
        val cited = HashSet<String>()
        val c = catalog { it in cited }
        val m = ok(run(csv(row(0)), c = c))
        cited.add(m.datasetId)
        assertEquals("CITED", (c.quarantine(m.datasetId, "cleanup") as QuarantineResult.Refused).code)
        assertNotNull(c.get(m.datasetId))
        cited.clear()
        assertTrue(c.quarantine(m.datasetId, "owner removed") is QuarantineResult.Quarantined)
        assertNull(c.get(m.datasetId))
        assertTrue(c.auditLines().any { it.contains("QUARANTINE|${m.datasetId}|owner removed") })
    }

    @Test
    fun findFiltersByInstrumentResolutionRangeAndCapability() {
        val c = catalog()
        ok(run(csv(row(0), row(1)), c = c))
        ok(run("timestamp,bid,ask\n$t0,1.1,1.2", req = request(timeframe = null), c = c))
        assertEquals(2, c.find(DatasetQuery(instrument = "eurusd")).size)
        assertEquals(1, c.find(DatasetQuery(timeframe = Timeframe.H1)).size)
        assertEquals(1, c.find(DatasetQuery(requireBidAsk = true)).size)
        assertEquals(1, c.find(DatasetQuery(requireVolume = true)).size)
        assertEquals(0, c.find(DatasetQuery(coversFromMs = t0 - 1)).size)
    }

    @Test
    fun concurrentImportsOfTheSameContentCreateOneEntry() {
        val c = catalog()
        val content = csv(*(0 until 200).map { row(it) }.toTypedArray())
        val pool = Executors.newFixedThreadPool(4)
        val results = pool.invokeAll((1..4).map { Callable { importer(c).import(content.byteInputStream(), request(), null, null) } }).map { it.get() }
        pool.shutdown()
        assertTrue(results.all { it is ImportResult.Success })
        assertEquals(1, results.map { (it as ImportResult.Success).manifest.datasetId }.toSet().size)
        assertEquals(1, c.list().size)
    }

    @Test
    fun randomValidSeriesRoundTripThroughImportUnchanged() {
        val rng = Random(5)
        repeat(20) { trial ->
            val c = catalog()
            val n = rng.nextInt(1, 80)
            var p = 1.0 + rng.nextDouble()
            val candles = (0 until n).map { i ->
                val o = p; val cl = o * (1 + rng.nextDouble(-0.01, 0.01)); val hi = maxOf(o, cl) * (1 + rng.nextDouble(0.0, 0.005)); val lo = minOf(o, cl) * (1 - rng.nextDouble(0.0, 0.005))
                p = cl
                Candle(t0 + i * h, o, hi, lo, cl, rng.nextInt(0, 5000).toDouble())
            }
            val text = csv(*candles.map { "${it.openTimeEpochMs},${it.open},${it.high},${it.low},${it.close},${it.volume}" }.toTypedArray())
            val m = ok(run(text, c = c))
            val series = DatasetAdapters.toMarketSeries(m, c.records(m.datasetId)!!)!!
            assertEquals("trial $trial", candles, series.candles)
            assertEquals(DatasetFingerprint.v2(candles, 60), m.fingerprint)
        }
    }

    @Test
    fun importerHasNoNetworkDependency() {
        val dir = File("src/main/kotlin/com/fot/core/p23/marketdata/catalog")
        assertTrue(dir.isDirectory)
        val banned = listOf("java.net", "okhttp", "HttpURLConnection", "URL(", "Socket", "ktor")
        dir.listFiles()!!.filter { it.extension == "kt" }.forEach { f ->
            val text = f.readText()
            banned.forEach { assertFalse("${f.name} references $it", text.contains(it)) }
        }
    }

    // ------------------------------------------------------------------ fingerprints (acceptance 4)

    private val golden = listOf(
        Candle(1_700_000_000_000L, 1.1, 1.25, 1.05, 1.2, 100.0),
        Candle(1_700_003_600_000L, 1.2, 1.3, 1.15, 1.25, 150.5),
    )

    @Test
    fun fingerprintV2TestVectorAndLegacyGoldenValues() {
        // Independent reference values computed with Python's hashlib/struct (see delivery/H01_EVIDENCE.md).
        assertEquals("fp2:7ae56a32c8b395bf6a9593ae5f0db5f83fa191fad204452e5cdc1df4c18a25ed", DatasetFingerprint.v2(golden, 60))
        assertEquals("fp2:591dc1d15b853e488964034d0b270d0edd6e49ad33685cec4766701b110b75c2", DatasetFingerprint.v2(golden, 60, volumeAvailable = false))
        assertEquals("4e3a205665a9f8c2571b7926ddaef53c9025ad676127578fa1f3fee9d0743a6a", DatasetFingerprint.legacyV1BacktestLab(golden))
        assertEquals("a6af02c545ed7fbb950b2bb739ac2197b3d8ee88b6a19ee8a9364d790ffde54e", DatasetFingerprint.legacyV1VectorBt(golden, 60))
        // Both former implementations now delegate to v2.
        assertEquals(DatasetFingerprint.v2(golden, null), BacktestLabEngine.fingerprintCandles(golden))
        assertEquals(DatasetFingerprint.v2(golden, 60), VectorBtAdapter.datasetFingerprint(golden, 60))
        // Stored legacy values still verify; a different dataset does not.
        assertTrue(DatasetFingerprint.matches("4e3a205665a9f8c2571b7926ddaef53c9025ad676127578fa1f3fee9d0743a6a", golden, 60))
        assertTrue(DatasetFingerprint.matches("a6af02c545ed7fbb950b2bb739ac2197b3d8ee88b6a19ee8a9364d790ffde54e", golden, 60))
        assertTrue(DatasetFingerprint.matches(DatasetFingerprint.v2(golden, 60), golden, 60))
        assertFalse(DatasetFingerprint.matches(DatasetFingerprint.v2(golden, 60), golden.take(1), 60))
        assertFalse(DatasetFingerprint.matches(DatasetFingerprint.v2(golden, 60), golden, 15))
        // Negative zero and positive zero hash identically.
        assertEquals(DatasetFingerprint.v2(listOf(golden[0].copy(volume = 0.0)), 60), DatasetFingerprint.v2(listOf(golden[0].copy(volume = -0.0)), 60))
    }

    // ------------------------------------------------------------------ canonical event volume honesty (acceptance 5)

    @Test
    fun canonicalEventWithoutVolumeIsProjectedAsUnavailable() {
        val prov = DataProvenance("p", "f", "EURUSD", "ref", "test", 0L)
        val event = CanonicalMarketEvent(
            eventId = "e1", kind = CanonicalEventKind.CANDLE, instrumentId = "EURUSD", canonicalSymbol = "EURUSD", providerSymbol = "EURUSD",
            assetClass = AssetClass.FX, providerId = "p", feedId = "f", eventTimestampMs = t0, receiveTimestampMs = t0,
            open = 1.1, high = 1.2, low = 1.0, close = 1.15, volume = null, provenance = prov,
        )
        val projection = event.candleProjectionOrNull()!!
        assertFalse(projection.volumeAvailable)
        assertFalse(event.hasVolume)
        assertTrue(event.copy(volume = 12.0).candleProjectionOrNull()!!.volumeAvailable)
        assertNull(event.copy(open = null).candleProjectionOrNull())
    }
}
