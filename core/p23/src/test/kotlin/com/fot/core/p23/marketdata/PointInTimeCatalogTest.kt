package com.fot.core.p23.marketdata

import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.DatasetResolveResult
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.DatasetSourceResolver
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.PointInTimeGuard
import com.fot.core.autonomous.execution.ResolvedDataset
import com.fot.core.autonomous.execution.SignalModel
import com.fot.core.autonomous.execution.StrategySignal
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.ResearchRunCard
import com.fot.core.p23.agent.RunCardBuilder
import com.fot.core.p23.agent.RunCardInput
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.QuarantineResult
import com.fot.core.p23.quant.BacktestVariant
import com.fot.core.p23.quant.InstitutionalBacktester
import com.fot.core.p23.quant.InstitutionalReplayDataset
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.QuantTimeframe
import com.fot.core.p23.quant.SessionDefinition
import com.fot.core.p23.research.ResearchRunManifest
import com.fot.core.strategy.catalog.StrategyCatalog
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.math.BigDecimal

/** V5 H02 over the real catalog (H01): resolution, provenance in artefacts, and the institutional engine's guard. */
class PointInTimeCatalogTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_765_000_000_000L
    private val h = 3_600_000L
    private val t0 = 1_704_067_200_000L

    private fun csv(rows: Int, step: Long = h): String = buildString {
        append("timestamp,open,high,low,close,volume\n")
        for (i in 0 until rows) {
            val o = 1.10 + Math.sin(i / 7.0) * 0.01
            val c = o + Math.cos(i / 3.0) * 0.002
            append(t0 + i * step).append(',').append(o).append(',').append(maxOf(o, c) + 0.001).append(',').append(minOf(o, c) - 0.001).append(',').append(c).append(",100\n")
        }
    }

    private fun import(catalog: FileDatasetCatalog, text: String, licence: DatasetLicence = DatasetLicence.PUBLIC_TERMS, timeframe: Timeframe = Timeframe.H1): DatasetManifest {
        val req = CsvImportRequest(
            instrument = "EURUSD", assetClass = AssetClass.FX, venue = "test", source = "unit-test", licence = licence,
            timeframe = timeframe, volumeSemantics = DatasetVolumeSemantics.TICK_COUNT, isSynthetic = false,
            maxFileBytes = 512L * 1024 * 1024,
        )
        val r = CsvDatasetImporter(catalog) { now }.import(text.byteInputStream(), req, text.length.toLong(), null)
        assertTrue("import failed: $r", r is ImportResult.Success)
        return (r as ImportResult.Success).manifest
    }

    private fun resolved(r: DatasetResolveResult): ResolvedDataset {
        assertTrue("expected Resolved, got $r", r is DatasetResolveResult.Resolved)
        return (r as DatasetResolveResult.Resolved).dataset
    }

    @Test
    fun catalogDatasetResolvesWithProvenanceAndFlowsIntoTheBacktestReport() {
        val catalog = FileDatasetCatalog(File(tmp.root, "ds")) { now }
        val manifest = import(catalog, csv(300), licence = DatasetLicence.UNKNOWN)
        val ds = resolved(DatasetSourceResolver(CatalogSeriesProvider(catalog)).resolve(DatasetSource.Catalog(manifest.datasetId)))
        assertEquals(300, ds.series.candles.size)
        assertEquals(manifest.datasetId, ds.series.datasetId)
        assertEquals(manifest.fingerprint, ds.provenance.fingerprint)
        assertEquals("UNKNOWN", ds.provenance.licence)
        assertFalse(ds.provenance.isSynthetic)
        // Streaming read equals the record-table path.
        assertEquals(catalog.records(manifest.datasetId)!!.candles(), ds.series.candles)

        val strategy = StrategyCatalog.examples().first { Timeframe.H1 in it.supportedTimeframes }
        val r1 = BacktestLabEngine.run(BacktestLabRequest.on(ds, strategy, now))
        val r2 = BacktestLabEngine.run(BacktestLabRequest.on(ds, strategy, now))
        assertEquals(r1.metrics, r2.metrics)
        assertEquals(r1.reproducibility, r2.reproducibility)
        assertEquals(manifest.datasetId, r1.provenance?.datasetId)
        assertTrue(r1.provenance!!.label.contains("licence UNKNOWN"))
        assertTrue(r1.provenance!!.label.contains(manifest.fingerprint.take(16)))
        assertFalse(r1.provenance!!.label.contains("SYNTHETIC"))
    }

    @Test
    fun rangedCatalogRequestResolvesOnlyTheWindowWithItsOwnFingerprint() {
        val catalog = FileDatasetCatalog(File(tmp.root, "ds")) { now }
        val manifest = import(catalog, csv(300))
        val resolver = DatasetSourceResolver(CatalogSeriesProvider(catalog))
        val full = resolved(resolver.resolve(DatasetSource.Catalog(manifest.datasetId)))
        val from = t0 + 50 * h
        val to = t0 + 99 * h
        val ranged = resolved(resolver.resolve(DatasetSource.Catalog(manifest.datasetId, fromMs = from, toMs = to)))
        val expected = full.series.candles.subList(50, 100)
        assertEquals(50, ranged.series.candles.size)
        assertEquals(expected, ranged.series.candles)
        assertEquals(manifest.datasetId, ranged.series.datasetId)
        // A sub-range is different data: its fingerprint is recomputed over the window, not the full series.
        assertEquals(com.fot.core.autonomous.data.DatasetFingerprint.v2(expected, 60, true), ranged.provenance.fingerprint)
        assertFalse(ranged.provenance.fingerprint == manifest.fingerprint)
        assertEquals(2, ranged.provenance.fingerprintVersion)
        // The direct range reader returns the same bars and skips out-of-range rows.
        assertEquals(expected, catalog.candles(manifest.datasetId, manifest.recordCount, from, to))
        assertEquals(full.series.candles.subList(250, 300), catalog.candles(manifest.datasetId, fromMs = t0 + 250 * h))
        assertEquals(full.series.candles.subList(0, 3), catalog.candles(manifest.datasetId, toMs = t0 + 2 * h))
        assertEquals(0, catalog.candles(manifest.datasetId, manifest.recordCount, t0 + 1000 * h, t0 + 2000 * h)!!.size)
        // Empty window still is a typed failure and never falls back to the full series or synthetic data.
        val outside = resolver.resolve(DatasetSource.Catalog(manifest.datasetId, fromMs = t0 + 1000 * h, toMs = t0 + 2000 * h))
        assertEquals(DatasetSourceResolver.RANGE_OUTSIDE_DATASET, (outside as DatasetResolveResult.Unavailable).code)
        // Single-bound ranges behave like window() on the full series.
        val tail = resolved(resolver.resolve(DatasetSource.Catalog(manifest.datasetId, fromMs = t0 + 290 * h)))
        assertEquals(full.series.candles.subList(290, 300), tail.series.candles)
        val head = resolved(resolver.resolve(DatasetSource.Catalog(manifest.datasetId, toMs = t0 + 4 * h)))
        assertEquals(full.series.candles.subList(0, 5), head.series.candles)
    }

    @Test
    fun missingQuarantinedAndEventLevelDatasetsNeverResolveAndNeverFallBack() {
        val catalog = FileDatasetCatalog(File(tmp.root, "ds")) { now }
        val manifest = import(catalog, csv(50))
        val resolver = DatasetSourceResolver(CatalogSeriesProvider(catalog))
        val unknown = resolver.resolve(DatasetSource.Catalog("ds-0123456789abcdef"))
        assertEquals(DatasetSourceResolver.DATASET_UNAVAILABLE, (unknown as DatasetResolveResult.Unavailable).code)
        assertTrue(catalog.quarantine(manifest.datasetId, "test") is QuarantineResult.Quarantined)
        val q = resolver.resolve(DatasetSource.Catalog(manifest.datasetId))
        assertEquals(DatasetSourceResolver.DATASET_QUARANTINED, (q as DatasetResolveResult.Unavailable).code)
    }

    @Test
    fun institutionalEngineAbortsOnLookAheadAndItsOwnBuilderPassesTheGuard() {
        val candles = (0 until 120).map { i ->
            val o = 1.10 + Math.sin(i / 3.0) * 0.0006 + i * 0.000015
            val c = o + Math.cos(i / 2.0) * 0.00025
            com.fot.core.model.Candle(t0 + i * h, o, maxOf(o, c) + 0.0002, minOf(o, c) - 0.0002, c, 150.0)
        }
        val series = MarketSeries("EURUSD", Timeframe.H1, candles, feedId = "synthetic-test-feed", feedLabel = "Synthetic test feed")
        val ds = InstitutionalReplayDataset(
            series = series, symbol = "EURUSD", marketType = QuantMarketType.FOREX, quantTimeframe = QuantTimeframe.H1,
            tickSize = BigDecimal("0.00001"), sessionDefinition = SessionDefinition("test-24h", "Test 24h UTC", QuantMarketType.FOREX, "UTC", 0, 1440, allDay = true),
        )
        val lookAhead = SignalModel { c -> List(c.size) { i -> StrategySignal(i, c[i].openTimeEpochMs, longEntry = i + 1 < c.size) } }
        val bad = InstitutionalBacktester.runVariant(ds, BacktestVariant.G_ADAPTIVE_FULL, signalModel = lookAhead)
        assertEquals(PointInTimeGuard.LOOK_AHEAD_DETECTED, bad.status)
        assertTrue(bad.errors.single().startsWith(PointInTimeGuard.LOOK_AHEAD_DETECTED))
        assertTrue(bad.trades.isEmpty())

        val before = PointInTimeGuard.checksRun
        val good = InstitutionalBacktester.runVariant(ds, BacktestVariant.G_ADAPTIVE_FULL)
        assertTrue("guard must run on the institutional builder", PointInTimeGuard.checksRun > before)
        assertFalse(good.status == PointInTimeGuard.LOOK_AHEAD_DETECTED)
    }

    @Test
    fun runCardsRecordProvenanceAndCardsWrittenBeforeH02StillVerify() {
        val input = RunCardInput(
            runId = "run-h02", researchQuestion = "q", datasetFingerprint = "fp2:abc", instrument = "EURUSD", timeframe = "1H",
            dataSourceIdentity = "catalog", strategyVersion = "s", templateVersion = "t", engineVersion = "e", configurationHash = "c",
            costsAndAssumptions = "x", startedAtMs = 1, finishedAtMs = 2, reproducibilityInfo = "r", syntheticResearchOnly = false,
        )
        val legacy = RunCardBuilder.build(input)
        assertNull(legacy.datasetId)
        // The pre-H02 card format: the same card serialized without the new keys still verifies.
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
        val oldText = json.encodeToString(ResearchRunCard.serializer(), legacy)
        assertFalse(oldText.contains("datasetId"))
        assertTrue(RunCardBuilder.verify(json.decodeFromString(ResearchRunCard.serializer(), oldText)))

        val card = RunCardBuilder.build(input.copy(datasetId = "ds-0123456789abcdef", fingerprintVersion = 2, licence = "PUBLIC_TERMS"))
        assertTrue(RunCardBuilder.verify(card))
        assertEquals("ds-0123456789abcdef", card.datasetId)
        assertFalse(RunCardBuilder.verify(card.copy(licence = "UNKNOWN")))
    }

    @Test
    fun runCardForACatalogBacktestCarriesTheDatasetProvenance() {
        val catalog = FileDatasetCatalog(File(tmp.root, "ds")) { now }
        val manifest = import(catalog, csv(300), licence = DatasetLicence.PUBLIC_TERMS)
        val ds = resolved(DatasetSourceResolver(CatalogSeriesProvider(catalog)).resolve(DatasetSource.Catalog(manifest.datasetId)))
        val strategy = StrategyCatalog.examples().first { Timeframe.H1 in it.supportedTimeframes }
        val report = BacktestLabEngine.run(BacktestLabRequest.on(ds, strategy, now))
        val p = report.provenance!!
        val repro = report.reproducibility!!
        val card = RunCardBuilder.build(
            RunCardInput(
                runId = report.runId, researchQuestion = "H02 evidence: catalog backtest", datasetFingerprint = p.fingerprint,
                instrument = ds.series.symbol, timeframe = ds.series.timeframe.label, dataSourceIdentity = p.label,
                strategyVersion = "${strategy.id}@${strategy.version}", templateVersion = "none", engineVersion = repro.engineVersion,
                configurationHash = repro.configHash, costsAndAssumptions = repro.intrabarAssumption, startedAtMs = now, finishedAtMs = now,
                reproducibilityInfo = "dataset=${p.fingerprintPrefix}; config=${repro.configHash.take(16)}",
                syntheticResearchOnly = p.isSynthetic,
                datasetId = p.datasetId, fingerprintVersion = p.fingerprintVersion, licence = p.licence,
            ),
        )
        assertTrue(RunCardBuilder.verify(card))
        assertEquals(manifest.datasetId, card.datasetId)
        assertEquals(manifest.fingerprint, card.datasetFingerprint)
        assertEquals(2, card.fingerprintVersion)
        assertEquals("PUBLIC_TERMS", card.licence)
        assertFalse(card.syntheticResearchOnly)
        if (System.getenv("FOT_PRINT_EVIDENCE") == "1") {
            println("H02_RUN_CARD " + Json { encodeDefaults = true; explicitNulls = false; prettyPrint = true }.encodeToString(ResearchRunCard.serializer(), card))
        }
    }

    @Test
    fun researchManifestsWrittenBeforeH02StillDecode() {
        val old = """{"runId":"r","requestId":"q","providerId":"p","providerVersion":"1","datasetId":"ds","datasetFingerprint":"fp","strategyId":"s","strategyVersion":"1","engineVersion":"e","translatorVersion":"t","configHash":"c","startedAtMs":1,"finishedAtMs":2,"status":"OK","reproducibility":"x"}"""
        val m = Json { ignoreUnknownKeys = true }.decodeFromString(ResearchRunManifest.serializer(), old)
        assertNull(m.licence)
        assertNull(m.fingerprintVersion)
    }

    @Test
    fun resolveOneMillionBarsBenchmark() {
        assumeTrue("set FOT_BENCHMARK=1 to run", System.getenv("FOT_BENCHMARK") == "1")
        val catalog = FileDatasetCatalog(File(tmp.root, "bench")) { now }
        val manifest = import(catalog, csv(1_000_000, step = 60_000L), timeframe = Timeframe.M1)
        val resolver = DatasetSourceResolver(CatalogSeriesProvider(catalog))
        val times = (1..3).map {
            System.gc()
            val t = System.nanoTime()
            val ds = resolved(resolver.resolve(DatasetSource.Catalog(manifest.datasetId)))
            val ms = (System.nanoTime() - t) / 1_000_000.0
            assertEquals(1_000_000, ds.series.candles.size)
            ms
        }.sorted()
        println("H02 benchmark (JVM): resolve 1,000,000 bars median=${times[1]} ms over 3 runs")
        assertTrue(times[1] <= 5_000.0)
    }
}
