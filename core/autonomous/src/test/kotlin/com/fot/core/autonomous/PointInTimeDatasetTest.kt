package com.fot.core.autonomous

import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.CatalogDatasetProvider
import com.fot.core.autonomous.execution.CatalogLoad
import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.autonomous.execution.DatasetResolveResult
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.DatasetSourceResolver
import com.fot.core.autonomous.execution.DslSignalModel
import com.fot.core.autonomous.execution.ExecutionConfig
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.PointInTimeGuard
import com.fot.core.autonomous.execution.ReplayStrategySession
import com.fot.core.autonomous.execution.ResolvedDataset
import com.fot.core.autonomous.execution.SignalModel
import com.fot.core.autonomous.execution.StrategySignal
import com.fot.core.autonomous.execution.WalkForwardConfig
import com.fot.core.autonomous.execution.WalkForwardOptimizationRequest
import com.fot.core.autonomous.execution.WalkForwardOptimizer
import com.fot.core.autonomous.execution.WalkForwardVariant
import com.fot.core.autonomous.execution.WalkForwardVerdict
import com.fot.core.autonomous.execution.WindowMode
import com.fot.core.autonomous.research.ExperimentDatasetRef
import com.fot.core.autonomous.research.ExperimentRecord
import com.fot.core.autonomous.research.HypothesisEngine
import com.fot.core.autonomous.research.HypothesisResearchContext
import com.fot.core.autonomous.research.HypothesisTemplates
import com.fot.core.autonomous.research.ImmutableExperimentStore
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** V5 H02: one point-in-time dataset path for every research engine, with provenance and look-ahead detection. */
class PointInTimeDatasetTest {
    private val now = P22TestFixtures.AS_OF

    @After
    fun restoreGuard() {
        PointInTimeGuard.enabled = true
    }

    /** Reads the next bar: invisible on a prefix, so the guard must catch it at any sampled bar. */
    private val lookAhead = SignalModel { c -> List(c.size) { i -> StrategySignal(i, c[i].openTimeEpochMs, longEntry = i + 1 < c.size && c[i + 1].close > 0.0) } }

    /** Uses bars 0..i only. */
    private val causal = SignalModel { c -> List(c.size) { i -> StrategySignal(i, c[i].openTimeEpochMs, longEntry = i > 0 && c[i].close > c[i - 1].close) } }

    private fun catalogSeries(id: String, count: Int = 240): MarketSeries = P22TestFixtures.series(Timeframe.H1, count).copy(
        feedId = "catalog-import", feedLabel = "Imported dataset $id", isSynthetic = false, datasetId = id,
    )

    private fun provider(vararg ids: String, quarantined: Set<String> = emptySet()) = CatalogDatasetProvider { id ->
        when {
            id in quarantined -> CatalogLoad.Quarantined("test quarantine")
            id in ids -> {
                val s = catalogSeries(id)
                CatalogLoad.Found(s, DatasetProvenance(id, "EURUSD H1 · test", 2, "fp2:" + id.padEnd(16, '0'), "PUBLIC_TERMS", false))
            }
            else -> CatalogLoad.Missing
        }
    }

    private fun resolved(r: DatasetResolveResult): ResolvedDataset {
        assertTrue("expected Resolved, got $r", r is DatasetResolveResult.Resolved)
        return (r as DatasetResolveResult.Resolved).dataset
    }

    private fun unavailable(r: DatasetResolveResult, code: String) {
        assertTrue("expected Unavailable($code), got $r", r is DatasetResolveResult.Unavailable)
        assertEquals(code, (r as DatasetResolveResult.Unavailable).code)
    }

    // ------------------------------------------------------------------ DatasetSource resolution

    @Test
    fun syntheticSourceIsDeterministicAndLabelledSynthetic() {
        val src = DatasetSource.Synthetic(seed = 7L, label = "demo")
        val a = resolved(DatasetSourceResolver().resolve(src))
        val b = resolved(DatasetSourceResolver().resolve(src))
        assertEquals(a.series.candles, b.series.candles)
        assertEquals(a.provenance.fingerprint, b.provenance.fingerprint)
        assertTrue(a.series.isSynthetic && a.provenance.isSynthetic)
        assertEquals("synthetic:7", a.provenance.datasetId)
        assertEquals(DatasetProvenance.LICENCE_SYNTHETIC, a.provenance.licence)
        assertTrue(a.provenance.label.contains("SYNTHETIC"))
        assertNotEquals(a.provenance.fingerprint, resolved(DatasetSourceResolver().resolve(src.copy(seed = 8L))).provenance.fingerprint)
    }

    @Test
    fun catalogSourceFailuresAreTypedAndNeverFallBackToSynthetic() {
        val resolver = DatasetSourceResolver(provider("ds-aaaaaaaaaaaaaaaa", quarantined = setOf("ds-bbbbbbbbbbbbbbbb")))
        unavailable(resolver.resolve(DatasetSource.Catalog("ds-cccccccccccccccc")), DatasetSourceResolver.DATASET_UNAVAILABLE)
        unavailable(resolver.resolve(DatasetSource.Catalog("ds-bbbbbbbbbbbbbbbb")), DatasetSourceResolver.DATASET_QUARANTINED)
        unavailable(resolver.resolve(DatasetSource.Catalog("../etc/passwd")), DatasetSourceResolver.INVALID_DATASET_ID)
        unavailable(resolver.resolve(DatasetSource.Catalog("")), DatasetSourceResolver.INVALID_DATASET_ID)
        unavailable(DatasetSourceResolver(null).resolve(DatasetSource.Catalog("ds-aaaaaaaaaaaaaaaa")), DatasetSourceResolver.CATALOG_NOT_CONFIGURED)
        unavailable(resolver.resolve(DatasetSource.Catalog("ds-aaaaaaaaaaaaaaaa", fromMs = 1L, toMs = 2L)), DatasetSourceResolver.RANGE_OUTSIDE_DATASET)
        unavailable(resolver.resolve(DatasetSource.Catalog("ds-aaaaaaaaaaaaaaaa", fromMs = 5L, toMs = 2L)), DatasetSourceResolver.RANGE_OUTSIDE_DATASET)
        val throwing = DatasetSourceResolver { error("disk gone") }
        unavailable(throwing.resolve(DatasetSource.Catalog("ds-aaaaaaaaaaaaaaaa")), DatasetSourceResolver.DATASET_UNAVAILABLE)
    }

    @Test
    fun catalogRangeIsAViewWithItsOwnFingerprintAndKeepsTheDatasetId() {
        val resolver = DatasetSourceResolver(provider("ds-aaaaaaaaaaaaaaaa"))
        val full = resolved(resolver.resolve(DatasetSource.Catalog("ds-aaaaaaaaaaaaaaaa")))
        val from = full.series.candles[50].openTimeEpochMs
        val to = full.series.candles[149].openTimeEpochMs
        val part = resolved(resolver.resolve(DatasetSource.Catalog("ds-aaaaaaaaaaaaaaaa", from, to)))
        assertEquals(100, part.series.candles.size)
        assertEquals(full.series.candles.subList(50, 150), part.series.candles)
        assertEquals("ds-aaaaaaaaaaaaaaaa", part.provenance.datasetId)
        assertEquals("ds-aaaaaaaaaaaaaaaa", part.series.datasetId)
        assertNotEquals(full.provenance.fingerprint, part.provenance.fingerprint)
        assertFalse(part.provenance.isSynthetic)
    }

    @Test
    fun datasetSourceAndProvenanceSerializeForExperimentRecords() {
        val json = Json { encodeDefaults = true }
        val sources = listOf<DatasetSource>(DatasetSource.Catalog("ds-aaaaaaaaaaaaaaaa", 1L, 2L), DatasetSource.Synthetic(3L, "demo"))
        sources.forEach { s -> assertEquals(s, json.decodeFromString(DatasetSource.serializer(), json.encodeToString(DatasetSource.serializer(), s))) }
        val p = DatasetProvenance("ds-x", "n", 2, "fp2:abc", "UNKNOWN", false, sources[0])
        assertEquals(p, json.decodeFromString(DatasetProvenance.serializer(), json.encodeToString(DatasetProvenance.serializer(), p)))
    }

    // ------------------------------------------------------------------ look-ahead detection, per engine

    @Test
    fun backtestLabAbortsWithLookAheadDetected() {
        val series = P22TestFixtures.series(Timeframe.H1, 240)
        val strategy = P22TestFixtures.simpleStrategy()
        val bad = BacktestLabEngine.run(BacktestLabRequest(strategy, series, signalModel = lookAhead))
        assertEquals(PointInTimeGuard.LOOK_AHEAD_DETECTED, bad.status)
        assertNull(bad.metrics)
        assertTrue(bad.errors.single().startsWith(PointInTimeGuard.LOOK_AHEAD_DETECTED))
        assertEquals("OK", BacktestLabEngine.run(BacktestLabRequest(strategy, series, signalModel = causal)).status)
    }

    @Test
    fun walkForwardAbortsBeforeAnyFoldOnLookAhead() {
        val series = P22TestFixtures.series(Timeframe.H1, 360)
        val report = WalkForwardOptimizer.run(
            WalkForwardOptimizationRequest(
                variants = listOf(WalkForwardVariant("v", P22TestFixtures.simpleStrategy())),
                series = series,
                config = WalkForwardConfig(mode = WindowMode.ROLLING, inSampleBars = 120, testBars = 40, trainValidationRatios = listOf(0.7), warmUpBars = 50, monteCarloRuns = 4),
                signalModel = lookAhead,
            ),
        )
        assertNotNull(report.lookAheadViolation)
        assertEquals(WalkForwardVerdict.INCONCLUSIVE, report.overallVerdict)
        assertTrue(report.ratioReports.isEmpty())
        assertTrue(report.verdictReasons.single().contains(PointInTimeGuard.LOOK_AHEAD_DETECTED))
    }

    @Test
    fun hypothesisExperimentAbortIsRecordedInTheAppendOnlyStore() {
        val store = ImmutableExperimentStore(File(P22TestFixtures.tempDir(), "experiments.json")) { now }
        val engine = HypothesisEngine(store) { now }
        val h = HypothesisTemplates.toHypothesis(HypothesisTemplates.byId("sweep_displacement_quality")!!, now)
        val outcome = engine.runExperiment(h, HypothesisResearchContext(primarySeries = P22TestFixtures.series(Timeframe.H1, 200), generatedAtEpochMs = now, signalModel = lookAhead))
        assertEquals("ABORTED_${PointInTimeGuard.LOOK_AHEAD_DETECTED}", outcome.record.experimentType)
        assertEquals("INCONCLUSIVE", outcome.record.verdict)
        assertTrue(outcome.record.summary.contains(PointInTimeGuard.LOOK_AHEAD_DETECTED))
        assertTrue(outcome.appendedNewRecord)
        assertEquals(1, store.all().size)
        assertTrue(store.verifyAll())
        assertTrue(outcome.result.acceptanceChecks.none { it.passed })
    }

    @Test
    fun replayDetectsLookAheadOnceAndReportsItEveryStep() {
        val ds = resolved(DatasetSourceResolver().resolve(DatasetSource.Synthetic(11L, "replay", count = 200)))
        val strategy = P22TestFixtures.simpleStrategy()
        val config = ExecutionConfig(warmUpBars = 20)
        val bad = ReplayStrategySession.fromDataset(strategy, ds, config, signalModel = lookAhead)
        assertNotNull(bad.lookAheadViolation)
        assertEquals(com.fot.core.autonomous.execution.ExecutionStatus.LOOK_AHEAD_DETECTED, bad.snapshot().status)
        assertTrue(bad.stepForward() || true)
        assertEquals(com.fot.core.autonomous.execution.ExecutionStatus.LOOK_AHEAD_DETECTED, bad.snapshot().status)
        val good = ReplayStrategySession.fromDataset(strategy, ds, config)
        assertNull(good.lookAheadViolation)
        assertEquals(ds.provenance, good.provenance)
    }

    @Test
    fun guardIsANoOpWhenDisabledAsInReleaseBuilds() {
        PointInTimeGuard.enabled = false
        val series = P22TestFixtures.series(Timeframe.H1, 240)
        val before = PointInTimeGuard.checksRun
        assertNull(PointInTimeGuard.verify(lookAhead, series.candles, 50, series.candles.lastIndex))
        assertEquals(before, PointInTimeGuard.checksRun)
        assertEquals("OK", BacktestLabEngine.run(BacktestLabRequest(P22TestFixtures.simpleStrategy(), series, signalModel = lookAhead)).status)
    }

    @Test
    fun theDslIsCausalUnderTheGuard() {
        val series = P22TestFixtures.series(Timeframe.H1, 300)
        val model = DslSignalModel(P22TestFixtures.simpleStrategy())
        assertNull(PointInTimeGuard.verify(model, series.candles, 0, series.candles.lastIndex, samples = 12))
    }

    // ------------------------------------------------------------------ parity, provenance, reproducibility

    @Test
    fun legacySeriesPathEqualsTheSyntheticSourcePath() {
        val ds = resolved(DatasetSourceResolver().resolve(DatasetSource.Synthetic(42L, "parity", count = 240)))
        val strategy = P22TestFixtures.simpleStrategy(entryThreshold = 1.0, exitThreshold = 0.5)
        val legacy = BacktestLabEngine.run(BacktestLabRequest(strategy, ds.series))
        val viaSource = BacktestLabEngine.run(BacktestLabRequest.on(ds, strategy))
        val explicitDsl = BacktestLabEngine.run(BacktestLabRequest(strategy, ds.series, signalModel = DslSignalModel(strategy)))
        assertEquals(legacy.metrics, viaSource.metrics)
        assertEquals(legacy.trades, viaSource.trades)
        assertEquals(legacy.reproducibility?.configHash, viaSource.reproducibility?.configHash)
        assertEquals(legacy.trades, explicitDsl.trades)
        assertEquals(ds.provenance, viaSource.provenance)
    }

    @Test
    fun catalogRunRecordsProvenanceAndIsReproducible() {
        val resolver = DatasetSourceResolver(provider("ds-aaaaaaaaaaaaaaaa", "ds-dddddddddddddddd"))
        val a = resolved(resolver.resolve(DatasetSource.Catalog("ds-aaaaaaaaaaaaaaaa")))
        val strategy = P22TestFixtures.simpleStrategy()
        val r1 = BacktestLabEngine.run(BacktestLabRequest.on(a, strategy, now))
        val r2 = BacktestLabEngine.run(BacktestLabRequest.on(a, strategy, now))
        val json = Json { encodeDefaults = true; allowSpecialFloatingPointValues = true }
        assertEquals(json.encodeToString(com.fot.core.autonomous.execution.BacktestLabReport.serializer(), r1), json.encodeToString(com.fot.core.autonomous.execution.BacktestLabReport.serializer(), r2))
        assertEquals("ds-aaaaaaaaaaaaaaaa", r1.reproducibility?.datasetId)
        assertEquals("PUBLIC_TERMS", r1.reproducibility?.licence)
        assertEquals(2, r1.reproducibility?.fingerprintVersion)
        assertEquals("ds-aaaaaaaaaaaaaaaa", r1.provenance?.datasetId)
        assertFalse(r1.dataIsSynthetic)
        // Two catalog datasets share a feed ID; their config hashes must still differ.
        val d = resolved(resolver.resolve(DatasetSource.Catalog("ds-dddddddddddddddd")))
        assertNotEquals(r1.reproducibility?.configHash, BacktestLabEngine.run(BacktestLabRequest.on(d, strategy, now)).reproducibility?.configHash)
    }

    @Test
    fun legacyRequestsGetDerivedProvenanceThatStaysSynthetic() {
        val report = BacktestLabEngine.run(BacktestLabRequest(P22TestFixtures.simpleStrategy(), P22TestFixtures.series(Timeframe.H1, 240)))
        assertEquals("synthetic:synthetic-demo-fixture", report.reproducibility?.datasetId)
        assertEquals(DatasetProvenance.LICENCE_SYNTHETIC, report.provenance?.licence)
        assertTrue(report.provenance!!.isSynthetic && report.syntheticResearchOnly)
    }

    @Test
    fun hypothesisExperimentRecordsCarryTheSourceProvenance() {
        val ds = resolved(DatasetSourceResolver(provider("ds-aaaaaaaaaaaaaaaa")).resolve(DatasetSource.Catalog("ds-aaaaaaaaaaaaaaaa")))
        val store = ImmutableExperimentStore(null) { now }
        val h = HypothesisTemplates.toHypothesis(HypothesisTemplates.byId("sweep_displacement_quality")!!, now)
        val outcome = HypothesisEngine(store) { now }.runExperiment(h, HypothesisResearchContext(primarySeries = ds.series, generatedAtEpochMs = now, primaryProvenance = ds.provenance))
        assertEquals(ds.provenance, outcome.record.datasets.first().provenance)
        assertEquals("ds-aaaaaaaaaaaaaaaa", outcome.record.datasets.first().effectiveProvenance.datasetId)
    }

    // ------------------------------------------------------------------ experiment store schema 1 → 2

    @Test
    fun schemaOneExperimentFileLoadsVerifiesAndIsRewrittenAsTwo() {
        val file = File(P22TestFixtures.tempDir(), "experiments.json")
        val legacyRecord = ExperimentRecord(
            experimentId = "exp-legacy", hypothesisId = "h-1", templateId = "t", experimentType = "BACKTEST", reproducibleRef = "exp://legacy",
            createdAtEpochMs = now, datasets = listOf(ExperimentDatasetRef("EURUSD", "1H", "synthetic-demo-fixture", "Synthetic demo", true, 240, "fp2:abc")),
            strategyConfigurations = listOf("s"), templateConfigurations = emptyList(), baselineComparison = "b", testingMethodology = "m",
            acceptanceCriteria = listOf("a"), rejectionCriteria = listOf("r"), acceptanceChecks = emptyList(), rejectionChecks = emptyList(),
            verdict = "INCONCLUSIVE", summary = "legacy", metrics = mapOf("x" to 1.0), baselineDetail = "", candidateDetail = "", oosDetail = "",
            alternativeExplanations = emptyList(), limitations = emptyList(),
        )
        ImmutableExperimentStore(file) { now }.append(legacyRecord)
        // Turn the file into what pre-H02 code wrote: schema 1 and no provenance key at all.
        val v1 = file.readText().replace("\"schemaVersion\":2", "\"schemaVersion\":1").replace(",\"provenance\":null", "")
        assertFalse(v1.contains("provenance"))
        file.writeText(v1)

        val loaded = ImmutableExperimentStore(file) { now }
        assertEquals(1, loaded.loadedSchemaVersion)
        assertEquals(0, loaded.hashIntegrityIssues)
        assertTrue(loaded.verifyAll())
        val legacy = loaded.find("exp-legacy")!!.datasets.single()
        assertNull(legacy.provenance)
        assertEquals("synthetic:synthetic-demo-fixture", legacy.effectiveProvenance.datasetId)
        assertEquals(2, legacy.effectiveProvenance.fingerprintVersion)

        val withProvenance = legacyRecord.copy(experimentId = "exp-new", datasets = listOf(legacy.copy(provenance = DatasetProvenance("ds-aaaaaaaaaaaaaaaa", "n", 2, "fp2:abc", "UNKNOWN", false))))
        assertTrue(loaded.append(withProvenance) is com.fot.core.autonomous.research.ExperimentAppendResult.Ok)
        assertTrue(file.readText().contains("\"schemaVersion\":2"))
        val reloaded = ImmutableExperimentStore(file) { now }
        assertEquals(2, reloaded.loadedSchemaVersion)
        assertTrue(reloaded.verifyAll())
        assertEquals("ds-aaaaaaaaaaaaaaaa", reloaded.find("exp-new")!!.datasets.single().provenance?.datasetId)
    }

    @Test
    fun windowIsAViewAndHandlesOpenBounds() {
        val candles = (0 until 10).map { Candle(it * 10L, 1.0, 1.0, 1.0, 1.0, 1.0) }
        assertEquals(candles, DatasetSourceResolver.window(candles, null, null))
        assertEquals(candles.subList(3, 10), DatasetSourceResolver.window(candles, 25L, null))
        assertEquals(candles.subList(0, 5), DatasetSourceResolver.window(candles, null, 40L))
        assertTrue(DatasetSourceResolver.window(candles, 200L, null).isEmpty())
    }
}
