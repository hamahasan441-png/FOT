package com.fot.core.p23.marketdata

import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.DatasetResolveResult
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.DatasetSourceResolver
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.ResolvedDataset
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.charts.SyntheticCandles
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetAdapters
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetRecord
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.marketdata.catalog.RecordTable
import com.fot.core.p23.qx.QxDatasetInput
import com.fot.core.p23.qx.QxHistoricalInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Random

/** Phase 03: dataset identity, provenance conflicts, bar publication lag, bounded gap counting and import memory. */
class PointInTimeIdentityRepairTest {
    @get:Rule val tmp = TemporaryFolder()

    private val h = 3_600_000L
    private val t0 = 1_704_067_200_000L // Monday 2024-01-01T00:00:00Z
    private val now = 1_765_000_000_000L
    private var count = 0
    private fun catalog() = FileDatasetCatalog(File(tmp.root, "datasets-${count++}")) { now }

    private fun request(
        revision: String? = null, synthetic: Boolean = false, licence: DatasetLicence = DatasetLicence.PUBLIC_TERMS,
        instrument: String = "BTCUSD", asset: AssetClass = AssetClass.CRYPTO, venue: String = "test",
        volume: DatasetVolumeSemantics = DatasetVolumeSemantics.UNKNOWN, type: InstrumentType = InstrumentType.UNKNOWN,
        maxTableBytes: Long = CsvImportRequest.defaultMaxTableBytes(),
    ) = CsvImportRequest(
        instrument = instrument, assetClass = asset, venue = venue, source = "unit-test", licence = licence, timeframe = Timeframe.H1,
        volumeSemantics = volume, isSynthetic = synthetic, sourceRevision = revision, instrumentType = type, maxTableBytes = maxTableBytes,
    )

    private fun run(c: FileDatasetCatalog, csv: String, r: CsvImportRequest) = CsvDatasetImporter(c) { now }.import(csv.byteInputStream(), r, csv.length.toLong(), null)

    private val candles = SyntheticCandles.generate(count = 600, timeframeMinutes = 60, startPrice = 100.0, seed = 11L)
        .mapIndexed { i, c -> c.copy(openTimeEpochMs = t0 + i * h) }

    private fun csv(lagMs: Long?): String = buildString {
        append("timestamp,open,high,low,close,volume").append(if (lagMs != null) ",available_at\n" else "\n")
        candles.forEach { c ->
            append("${c.openTimeEpochMs},${c.open},${c.high},${c.low},${c.close},${c.volume}")
            if (lagMs != null) append(",${c.openTimeEpochMs + h + lagMs}")
            append('\n')
        }
    }

    private fun resolve(c: FileDatasetCatalog, id: String): ResolvedDataset =
        (DatasetSourceResolver(CatalogSeriesProvider(c)).resolve(DatasetSource.Catalog(id)) as DatasetResolveResult.Resolved).dataset

    @Test
    fun aSecondRevisionOfTheSameContentIsReportedAndAudited() {
        val c = catalog()
        val first = run(c, csv(null), request(revision = "rev-1")) as ImportResult.Success
        assertTrue(first.provenanceDifferences.isEmpty())
        val same = run(c, csv(null), request(revision = "rev-1")) as ImportResult.Success
        assertTrue(same.deduplicated && same.provenanceDifferences.isEmpty())
        val second = run(c, csv(null), request(revision = "rev-2", licence = DatasetLicence.UNKNOWN)) as ImportResult.Success
        assertTrue(second.deduplicated)
        assertEquals("rev-1", second.manifest.sourceRevision)
        assertEquals(listOf("source revision", "licence"), second.provenanceDifferences.map { it.field })
        assertEquals("rev-2", second.provenanceDifferences.first().offered)
        val audit = c.auditLines().filter { it.contains("REIMPORT_DIFFERS") }
        assertEquals(1, audit.size)
        assertTrue(audit.single().contains("rev-1") && audit.single().contains("rev-2"))
    }

    @Test
    fun theSameRecordsCannotBeBothRealAndSynthetic() {
        val c = catalog()
        val real = run(c, csv(null), request()) as ImportResult.Success
        val fake = run(c, csv(null), request(synthetic = true))
        assertEquals("SYNTHETIC_STATUS_CONFLICT", (fake as ImportResult.Rejected).code)
        assertEquals(listOf(real.manifest.datasetId), c.list().map { it.datasetId })
        assertFalse(c.list().single().isSynthetic)
    }

    @Test
    fun aSeparatorInsideANameCannotImitateAnotherIdentity() {
        val c = catalog()
        val a = run(c, csv(null), request(instrument = "A|CRYPTO|B", venue = "C")) as ImportResult.Success
        val b = run(c, csv(null), request(instrument = "A", venue = "B|CRYPTO|C")) as ImportResult.Success
        assertFalse(b.deduplicated)
        assertTrue(a.manifest.datasetId != b.manifest.datasetId)
    }

    @Test
    fun barsPublishedLateDelayEveryBacktestDecision() {
        val c = catalog()
        val onTime = (run(c, csv(0L), request()) as ImportResult.Success).manifest
        val late = (run(c, csv(90 * 60_000L), request()) as ImportResult.Success).manifest
        val plain = (run(c, csv(null), request()) as ImportResult.Success).manifest
        assertEquals(3, setOf(onTime.datasetId, late.datasetId, plain.datasetId).size)

        val lateSeries = resolve(c, late.datasetId).series
        assertEquals(90 * 60_000L, lateSeries.publicationLagMs)
        assertEquals(2, lateSeries.publicationLagBars) // 90 minutes on hourly bars
        assertEquals(0, resolve(c, onTime.datasetId).series.publicationLagBars)
        assertTrue(late.qualityReport.issues.any { it.contains("after their close") })
        assertNull(DatasetAdapters.toResearchDataset(late, c.records(late.datasetId)!!))

        fun report(id: String, latency: Int = 0) = BacktestLabEngine.run(
            BacktestLabRequest.on(resolve(c, id), ResearchStrategyFactory.baseTrend()).copy(costs = ExecutionCosts(latencyBars = latency)),
        )
        val lateReport = report(late.datasetId)
        assertEquals("OK", lateReport.status)
        assertTrue("the fixture must trade", lateReport.trades.isNotEmpty())
        assertTrue(lateReport.trades.all { it.entryIndex >= it.entrySignalIndex + 3 })
        assertTrue(lateReport.warnings.any { it.startsWith("Publication lag: 2") })
        // The lag is the same thing as two bars of latency, and nothing changes for on-time data.
        assertEquals(report(plain.datasetId, latency = 2).trades.map { it.entryIndex to it.netPnl }, lateReport.trades.map { it.entryIndex to it.netPnl })
        assertEquals(report(plain.datasetId).trades.map { it.entryIndex }, report(onTime.datasetId).trades.map { it.entryIndex })
        assertTrue(report(plain.datasetId).runId != lateReport.runId)
    }

    @Test
    fun historicalAnalysisUsesABarOnlyOnceItWasPublished() {
        val c = catalog()
        val late = (run(c, csv(90 * 60_000L), request()) as ImportResult.Success).manifest
        val selection = DatasetSource.Catalog(late.datasetId)
        val asOf = t0 + 300 * h
        val ready = QxHistoricalInput.prepare(selection, resolve(c, late.datasetId), asOf) as QxDatasetInput.Ready
        val lastOpen = ready.request.candles.last().openTimeEpochMs
        assertTrue(lastOpen + h + 90 * 60_000L <= asOf)
        assertTrue(lastOpen + h + h + 90 * 60_000L > asOf) // the next bar was not published yet
    }

    @Test
    fun closedBarCountingEqualsTheBarByBarCountAcrossDaylightSavingChanges() {
        val london = ExchangeCalendar(
            "london-test", ZoneId.of("Europe/London"), listOf(TradingSession(0, 90), TradingSession(8 * 60, 16 * 60 + 30), TradingSession(20 * 60, 24 * 60)),
            holidays = setOf(LocalDate.of(2024, 3, 29), LocalDate.of(2024, 12, 25)),
            earlyCloses = mapOf(LocalDate.of(2024, 12, 24) to listOf(TradingSession(8 * 60, 12 * 60 + 30))),
        )
        val nightly = ExchangeCalendar("ny-night", ZoneId.of("America/New_York"), listOf(TradingSession(60, 150)), tradingDays = java.time.DayOfWeek.entries.toSet())
        val rnd = Random(3)
        for (rule in listOf(MarketSessions.FX_WEEKEND, london, nightly)) {
            for (stepMinutes in listOf(1L, 5L, 15L, 60L, 240L, 1_440L)) repeat(12) {
                val step = stepMinutes * 60_000L
                val from = Math.floorDiv(t0 + (rnd.nextInt(330) * 24L + rnd.nextInt(24)) * h, step) * step
                val bars = 1L + rnd.nextInt(3_000)
                val slow = (0 until bars).count { rule.isClosed(from + it * step) }.toLong()
                assertEquals("$rule step=$stepMinutes from=$from bars=$bars", slow, rule.closedBars(from, step, bars))
            }
            // Around both clock changes, minute by minute.
            for (day in listOf(LocalDateTime.of(2024, 3, 10, 0, 0), LocalDateTime.of(2024, 3, 31, 0, 0), LocalDateTime.of(2024, 10, 27, 0, 0), LocalDateTime.of(2024, 11, 3, 0, 0))) {
                val from = day.minusHours(12).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
                val slow = (0 until 2_880L).count { rule.isClosed(from + it * 60_000L) }.toLong()
                assertEquals("$rule $day", slow, rule.closedBars(from, 60_000L, 2_880L))
            }
        }
    }

    @Test(timeout = 20_000)
    fun aDecadesLongGapAndManyDefectsKeepTheReportSmall() {
        val first = 660_000_000_000L / 60_000L * 60_000L // 1990
        val sparse = listOf(first, first + 35L * 365 * 24 * h).map { com.fot.core.model.Candle(it, 1.0, 1.1, 0.9, 1.0, 1.0) }
        val report = DataQualityValidator.validateSeries(sparse, Timeframe.M1, expectedClosure = MarketSessions.FX_WEEKEND)
        assertEquals(1, report.gapCount)
        val missing = 35L * 365 * 24 * 60 - 1
        assertEquals(missing, report.expectedClosureBars + report.gaps.single().missingBarsEstimate.toLong())
        // Two sevenths of the week is the weekend closure.
        assertEquals(2.0 / 7.0, report.expectedClosureBars / missing.toDouble(), 0.001)

        val gappy = List(5_000) { com.fot.core.model.Candle(t0 + it * 2 * 60_000L, 1.0, 1.1, 0.9, 1.0, 1.0) }
        val many = DataQualityValidator.validateSeries(gappy, Timeframe.M1)
        assertEquals(4_999, many.gapCount)
        assertEquals(DataQualityValidator.MAX_LISTED_GAPS, many.gaps.size)
        val backwards = DataQualityValidator.validateSeries(gappy.reversed(), Timeframe.M1)
        assertEquals(4_999, backwards.outOfOrderCount)
        assertTrue(backwards.issues.size < 30)
    }

    @Test
    fun spotGoldHasTheFxWeekendAndACfdHasNoExchangeVolume() {
        // Friday 21:00 UTC is the last hour before the New York close; Sunday 22:00 UTC is the reopening.
        val friday = t0 + (4 * 24 + 21) * h
        val sunday = t0 + (6 * 24 + 22) * h
        val csv = "timestamp,open,high,low,close,volume\n$friday,2000,2001,1999,2000,5\n$sunday,2000,2001,1999,2000,5\n"
        val gold = run(catalog(), csv, request(instrument = "XAUUSD", asset = AssetClass.METAL, volume = DatasetVolumeSemantics.TICK_COUNT)) as ImportResult.Success
        assertEquals(0, gold.manifest.qualityReport.gapCount)
        assertEquals(48, gold.manifest.qualityReport.expectedClosureBars)
        val index = run(catalog(), csv, request(instrument = "US500", asset = AssetClass.INDEX, volume = DatasetVolumeSemantics.EXCHANGE, type = InstrumentType.CFD))
        assertEquals("SPOT_EXCHANGE_VOLUME", (index as ImportResult.Rejected).code)
    }

    @Test
    fun aFileThatDoesNotFitInMemoryIsRefusedAndWritesNothing() {
        val c = catalog()
        val r = run(c, csv(null), request(maxTableBytes = 60_000))
        // 600 rows fit the first 1,024-row block of five price columns and one time column (about 49 KB).
        assertTrue("$r", r is ImportResult.Success)
        val tight = catalog()
        val refused = run(tight, csv(null), request(maxTableBytes = 40_000))
        assertEquals("TOO_LARGE_FOR_MEMORY", (refused as ImportResult.Rejected).code)
        assertTrue(tight.list().isEmpty())
    }

    @Test
    fun aTableOnlyPaysForTheColumnsItUses() {
        val bars = RecordTable()
        repeat(3_000) { bars.add(DatasetRecord(it.toLong(), 1.0, 2.0, 0.5, 1.5, 10.0)) }
        val capacity = bars.allocatedBytes / 48
        assertEquals(capacity * 48, bars.allocatedBytes) // time plus five values, eight bytes each
        assertFalse(bars.hasAvailability)
        // A column that starts late reads as absent for the earlier rows, also after growing.
        val mixed = RecordTable(2)
        mixed.add(DatasetRecord(1L, price = 5.0, size = 1.0))
        mixed.add(DatasetRecord(2L, price = 5.0, size = 1.0, side = "BUY", availableAtMs = 9L))
        mixed.add(DatasetRecord(3L, bid = 4.0, ask = 6.0))
        repeat(10) { mixed.add(DatasetRecord(4L + it, price = 5.0, size = 1.0)) }
        assertNull(mixed.sideAt(0)); assertEquals("BUY", mixed.sideAt(1)); assertNull(mixed.sideAt(12))
        assertNull(mixed.availableAt(0)); assertEquals(9L, mixed.availableAt(1)); assertNull(mixed.availableAt(12))
        assertNull(mixed.value(0, RecordTable.BID)); assertEquals(4.0, mixed.value(2, RecordTable.BID)!!, 0.0); assertNull(mixed.value(12, RecordTable.BID))
        assertNull(mixed.value(2, RecordTable.PRICE))
        assertEquals(DatasetRecord(3L, bid = 4.0, ask = 6.0), mixed[2])
    }
}
