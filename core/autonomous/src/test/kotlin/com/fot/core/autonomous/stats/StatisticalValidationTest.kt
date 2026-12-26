package com.fot.core.autonomous.stats

import com.fot.core.autonomous.P22TestFixtures
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.FoldPlan
import com.fot.core.autonomous.execution.MetricsCalculator
import com.fot.core.autonomous.execution.MetricsSnapshot
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.WalkForwardConfig
import com.fot.core.autonomous.execution.WalkForwardOptimizationRequest
import com.fot.core.autonomous.execution.WalkForwardOptimizer
import com.fot.core.autonomous.execution.WalkForwardVariant
import com.fot.core.autonomous.execution.WindowMode
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.model.Timeframe
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Locale
import kotlin.random.Random

/** V5 R02: known-answer, insufficient-sample, determinism and integration tests for the statistics suite. */
class StatisticalValidationTest {
    @get:Rule val tmp = TemporaryFolder()
    private val policy = StatPolicy.DEFAULT

    private fun gaussian(seed: Long, n: Int, mean: Double = 0.0, sd: Double = 1.0): DoubleArray {
        val r = java.util.Random(seed)
        return DoubleArray(n) { mean + sd * r.nextGaussian() }
    }

    // ------------------------------------------------------------------ numerics

    @Test
    fun normalCdfAndQuantileMatchReferenceValues() {
        assertEquals(0.975, StatMath.normalCdf(1.959963984540054), 2e-7)
        assertEquals(0.5, StatMath.normalCdf(0.0), 2e-7) // documented approximation error < 1.2e-7
        assertEquals(1.959963984540054, StatMath.normalQuantile(0.975), 1e-8)
        assertEquals(-2.326347874040841, StatMath.normalQuantile(0.01), 1e-8)
        assertTrue(StatMath.normalQuantile(0.0).isNaN())
    }

    // ------------------------------------------------------------------ deflated Sharpe

    @Test
    fun deflatedSharpeReproducesThePapersWorkedExample() {
        // Bailey and López de Prado (2014) §4: annual SR 2.5 over 5 years of daily data (T = 1250),
        // N = 100 trials with annualised Sharpe variance 0.5, skew −3, kurtosis 10 → DSR ≈ 0.9004.
        val r = DeflatedSharpe.fromMoments(
            sharpe = 2.5 / kotlin.math.sqrt(250.0),
            observations = 1250,
            skewness = -3.0,
            kurtosis = 10.0,
            trials = 100,
            sharpeVarianceAcrossTrials = 0.5 / 250.0,
        )
        assertEquals(0.1132, r.benchmarkSharpe!!, 1e-4)
        assertEquals(0.9004, r.deflatedSharpe!!, 5e-4)
        assertEquals(StatOutcome.FAIL, r.verdict.outcome) // 0.90 < PROVISIONAL threshold 0.95
        assertEquals(StatPolicy.VERSION, r.verdict.policyVersion)
        assertEquals(1250, r.verdict.sampleSize)
        assertEquals(0.15811, r.rawSharpe!!, 1e-5) // raw Sharpe is kept beside the deflated one
    }

    @Test
    fun deflatedSharpeIsInconclusiveOnDegenerateInput() {
        assertEquals(StatOutcome.INCONCLUSIVE, DeflatedSharpe.evaluate(DoubleArray(50) { 0.01 }, trials = 5).verdict.outcome)
        assertEquals(StatOutcome.INCONCLUSIVE, DeflatedSharpe.evaluate(doubleArrayOf(0.1, 0.2), trials = 5).verdict.outcome)
        assertEquals(StatOutcome.INCONCLUSIVE, DeflatedSharpe.evaluate(doubleArrayOf(0.1, Double.NaN, 0.2, 0.3, 0.1), trials = 5).verdict.outcome)
        val returns = gaussian(3, 200, mean = 0.2)
        assertEquals(StatOutcome.INCONCLUSIVE, DeflatedSharpe.evaluate(returns, trials = 5, trialCountVerified = false).verdict.outcome)
        // A heavy-tailed sample (kurtosis > 20) still yields a finite, bounded result.
        val heavy = gaussian(4, 400, mean = 0.1).also { it[7] = 40.0; it[90] = -35.0 }
        val dsr = DeflatedSharpe.evaluate(heavy, trials = 10)
        assertTrue(StatMath.kurtosis(heavy) > 20.0)
        assertTrue(dsr.deflatedSharpe == null || dsr.deflatedSharpe!! in 0.0..1.0)
    }

    // ------------------------------------------------------------------ CSCV / PBO

    @Test
    fun pboOfPureNoiseIsAboutOneHalf() {
        val values = (1L..5L).map { seed ->
            val r = java.util.Random(seed)
            val noise = Array(640) { DoubleArray(10) { r.nextGaussian() } }
            Cscv.pbo(noise, policy).pbo!!
        }
        val mean = values.average()
        assertEquals(0.5, mean, 0.12)
    }

    @Test
    fun pboOfADominantConfigurationIsAboutZero() {
        val r = Random(11)
        val matrix = Array(640) { DoubleArray(10) { c -> (if (c == 3) 0.8 else 0.0) + (r.nextDouble() - 0.5) } }
        val result = Cscv.pbo(matrix, policy)
        assertEquals(12_870, result.combinations) // C(16, 8)
        assertTrue("pbo=${result.pbo}", result.pbo!! < 0.02)
        assertEquals(StatOutcome.PASS, result.verdict.outcome)
        assertEquals(StatPolicy.PBO_LABEL, result.label)
        assertFalse(result.disclosure.contains("chance of profit") && !result.disclosure.contains("not the chance of profit"))
    }

    @Test
    fun pboIsInconclusiveWithoutEnoughConfigurationsOrObservations() {
        assertEquals(StatOutcome.INCONCLUSIVE, Cscv.pbo(Array(100) { DoubleArray(1) { it.toDouble() } }, policy).verdict.outcome)
        assertEquals(StatOutcome.INCONCLUSIVE, Cscv.pbo(Array(31) { DoubleArray(4) { 0.1 * it } }, policy).verdict.outcome)
        assertEquals(StatOutcome.INCONCLUSIVE, Cscv.pbo(Array(64) { r -> DoubleArray(3) { if (r == 5) Double.NaN else 0.1 } }, policy).verdict.outcome)
        assertNull(Cscv.pbo(Array(10) { DoubleArray(4) }, policy).pbo)
    }

    // ------------------------------------------------------------------ tail metrics

    @Test
    fun cvarMatchesTheClosedFormNormalExpectedShortfall() {
        val sample = gaussian(21, 400_000)
        // ES_α of N(0,1) lower tail = −φ(Φ⁻¹(α)) / (1 − α): −2.0627 at 95 %, −2.6652 at 99 %.
        assertEquals(-2.0627, TailMetrics.cvar(sample, 0.95)!!, 0.02)
        assertEquals(-2.6652, TailMetrics.cvar(sample, 0.99)!!, 0.03)
        // The worst five of a hundred, and not six because of a rounded share.
        assertEquals(-98.0, TailMetrics.cvar(DoubleArray(100) { -1.0 - it }, 0.95)!!, 1e-12)
    }

    @Test
    fun tailMetricsAreNullWhenNotComputableAndOldSnapshotsStillDecode() {
        val small = TailMetrics.compute(doubleArrayOf(1.0, -2.0), doubleArrayOf(100.0, 101.0, 99.0), 3)
        assertNull(small.cvar95PerTrade)
        assertNull(small.cvar99PerTrade)
        assertNull(small.cvar95PerPeriodPct)
        assertEquals(listOf(-2.0, 1.0), small.worstTrades)
        val empty = TailMetrics.compute(DoubleArray(0), DoubleArray(0), 0)
        assertNull(empty.worstTrades)
        assertNull(empty.ulcerIndex)
        assertNull(empty.tradesPerPeriod)
        assertNull(empty.tradeSkewness)

        val snapshot = MetricsCalculator.compute(100_000.0, emptyList(), listOf(100_000.0, 100_000.0), 2, 0)
        assertNotNull(snapshot.tail)
        val json = Json { ignoreUnknownKeys = true; allowSpecialFloatingPointValues = true }
        val encoded = json.encodeToJsonElement(MetricsSnapshot.serializer(), snapshot).jsonObject
        val preR02 = JsonObject(encoded.filterKeys { it != "tail" })
        val decoded = json.decodeFromJsonElement(MetricsSnapshot.serializer(), preR02)
        assertNull(decoded.tail)
        assertEquals(snapshot.copy(tail = null), decoded)
    }

    // ------------------------------------------------------------------ block bootstrap

    @Test
    fun stationaryBootstrapPreservesLagOneAutocorrelationOfAnAr1Series() {
        val r = java.util.Random(99)
        val x = DoubleArray(2_000)
        for (i in 1 until x.size) x[i] = 0.7 * x[i - 1] + r.nextGaussian()
        val block = BlockBootstrap.optimalMeanBlockLength(x)
        assertTrue("block=$block", block > 3.0)
        val random = Random(5)
        val stationary = (0 until 40).map { StatMath.autocorrelation(BlockBootstrap.resample(x, block, random), 1) }.average()
        val iid = (0 until 40).map { StatMath.autocorrelation(BlockBootstrap.resample(x, 1.0, random), 1) }.average()
        assertTrue("stationary lag-1 $stationary", stationary > 0.5)
        assertTrue("iid lag-1 $iid", kotlin.math.abs(iid) < 0.05)
        assertTrue(BlockBootstrap.optimalMeanBlockLength(gaussian(7, 2_000)) < 3.0)
    }

    @Test
    fun bootstrapIsDeterministicAndInconclusiveOnSmallSamples() {
        val values = gaussian(8, 200, mean = 0.1)
        val a = BlockBootstrap.run(values, 500, 42L, policy)
        val b = BlockBootstrap.run(values, 500, 42L, policy)
        assertEquals(a, b)
        assertEquals(BlockBootstrap.STATIONARY, a.method)
        val iid = BlockBootstrap.run(values, 500, 42L, policy, method = BlockBootstrap.IID)
        assertEquals(1.0, iid.meanBlockLength!!, 0.0)
        assertEquals(StatOutcome.INCONCLUSIVE, BlockBootstrap.run(gaussian(1, 10), 500, 1L, policy).verdict.outcome)
        assertEquals(StatOutcome.INCONCLUSIVE, BlockBootstrap.run(DoubleArray(40) { Double.NaN }, 500, 1L, policy).verdict.outcome)
    }

    // ------------------------------------------------------------------ purge and embargo

    private val fold = FoldPlan(0, WindowMode.ROLLING, 0.7, trainStart = 0, trainEnd = 83, validationStart = 84, validationEnd = 119, testStart = 120, testEnd = 159)

    @Test
    fun purgeAndEmbargoTrimInSampleSlicesAndNeverTouchTheTestSlice() {
        val rule = PurgedSplits.forHolding(5, policy)
        assertEquals(PurgeEmbargo(5, 5, true), rule)
        val p = PurgedSplits.apply(fold, rule, policy)
        assertTrue(p.usable)
        assertEquals(78, p.purged.trainEnd)
        assertEquals(84, p.purged.validationStart)
        assertEquals(109, p.purged.validationEnd)
        assertEquals(120, p.purged.testStart)
        assertEquals(159, p.purged.testEnd)
        // Holding period longer than the validation slice → fold unusable, verdict INCONCLUSIVE.
        val long = PurgedSplits.apply(fold, PurgedSplits.forHolding(40, policy), policy)
        assertFalse(long.usable)
        assertEquals(StatOutcome.INCONCLUSIVE, PurgedSplits.verdict(listOf(long), PurgedSplits.forHolding(40, policy), policy).outcome)
        // Unknown holding period: nothing trimmed, but purge cannot be guaranteed.
        val unknown = PurgedSplits.forHolding(null, policy)
        assertEquals(fold, PurgedSplits.apply(fold, unknown, policy).purged)
        assertEquals(StatOutcome.INCONCLUSIVE, PurgedSplits.verdict(listOf(PurgedSplits.apply(fold, unknown, policy)), unknown, policy).outcome)
        val three = List(3) { PurgedSplits.apply(fold, rule, policy) }
        assertEquals(StatOutcome.PASS, PurgedSplits.verdict(three, rule, policy).outcome)
    }

    @Test
    fun walkForwardAppliesPurgeAndReportsR02Evidence() {
        val series = P22TestFixtures.series(Timeframe.H1, 360)
        val base = ResearchStrategyFactory.baseTrend()
        val candidate = ResearchStrategyFactory.withFilter(base, "VOLATILITY_FILTER")
        val cfg = WalkForwardConfig(
            mode = WindowMode.ROLLING, inSampleBars = 120, testBars = 40, trainValidationRatios = listOf(0.7),
            warmUpBars = 50, minTrades = 1, minEvaluatedWindows = 1, maxDrawdownConstraintPct = 30.0, monteCarloRuns = 12, monteCarloSeed = 777L,
        )
        fun request(pm: PositionManagement) = WalkForwardOptimizationRequest(
            variants = listOf(WalkForwardVariant("baseline", base), WalkForwardVariant("vol_filter", candidate)),
            series = series, config = cfg, costs = P22TestFixtures.realisticCosts(), positionManagement = pm,
            generatedAtEpochMs = P22TestFixtures.AS_OF,
        )
        val plain = WalkForwardOptimizer.run(request(PositionManagement()))
        val ratio = plain.ratioReports.single()
        assertEquals(PurgeEmbargo(0, 0, false), ratio.purgeEmbargo)
        assertEquals(StatOutcome.INCONCLUSIVE, ratio.purgeVerdict!!.outcome)
        assertNotNull(ratio.consistency)
        assertNotNull(ratio.stationaryMonteCarlo)
        assertNotNull(ratio.deflatedSharpe)
        assertNotNull(plain.pbo)
        assertEquals(2, plain.pbo!!.configurations)

        val purged = WalkForwardOptimizer.run(request(PositionManagement(maxBarsInTrade = 6)))
        val pr = purged.ratioReports.single()
        assertEquals(PurgeEmbargo(6, 6, true), pr.purgeEmbargo)
        for ((orig, fold) in ratio.plans.zip(pr.folds.map { it.plan })) {
            assertEquals(orig.trainEnd - 6, fold.trainEnd)
            assertEquals(orig.validationEnd - 12, fold.validationEnd)
            assertEquals(orig.testStart, fold.testStart)
            assertEquals(orig.testEnd, fold.testEnd)
            assertTrue(fold.validationEnd < fold.testStart - 6)
        }
        // Determinism.
        assertEquals(pr.stationaryMonteCarlo, WalkForwardOptimizer.run(request(PositionManagement(maxBarsInTrade = 6))).ratioReports.single().stationaryMonteCarlo)
    }

    // ------------------------------------------------------------------ consistency, stability, cost stress

    @Test
    fun walkForwardConsistencyKnownAnswers() {
        val folds = listOf(FoldReturn(1.0, 0.6), FoldReturn(1.0, 0.4), FoldReturn(1.0, -0.2), FoldReturn(1.0, 0.8))
        val r = WfoConsistency.evaluate(folds, policy)
        assertEquals(0.75, r.positiveOosShare!!, 1e-12)
        assertEquals(0.4, r.walkForwardEfficiency!!, 1e-12)
        assertEquals(StatOutcome.FAIL, r.verdict.outcome) // efficiency 0.4 < 0.5
        assertEquals(StatOutcome.PASS, WfoConsistency.evaluate(folds.map { it.copy(inSampleReturn = 0.6) }, policy).verdict.outcome)
        assertEquals(StatOutcome.INCONCLUSIVE, WfoConsistency.evaluate(folds.take(2), policy).verdict.outcome)
        assertEquals(StatOutcome.INCONCLUSIVE, WfoConsistency.evaluate(folds.map { it.copy(inSampleReturn = -1.0) }, policy).verdict.outcome)
        assertEquals(StatOutcome.INCONCLUSIVE, WfoConsistency.evaluate(folds + FoldReturn(Double.NaN, 0.1), policy).verdict.outcome)
    }

    @Test
    fun parameterSurfaceFlagsIsolatedPeaksButNotPlateaus() {
        val plateau = HashMap<List<Int>, Double?>()
        for (i in 0..4) for (j in 0..4) plateau[listOf(i, j)] = 1.0 + 0.01 * (i + j)
        assertEquals(StatOutcome.PASS, ParameterStabilitySurface.evaluate(plateau, listOf(2, 2), policy).verdict.outcome)
        val peak = HashMap(plateau).apply { put(listOf(2, 2), 3.0) }
        val r = ParameterStabilitySurface.evaluate(peak, listOf(2, 2), policy)
        assertEquals(true, r.fragile)
        assertEquals(StatOutcome.FAIL, r.verdict.outcome)
        assertEquals(24, r.neighbours)
        assertEquals(StatOutcome.INCONCLUSIVE, ParameterStabilitySurface.evaluate(mapOf(listOf(0) to 1.0, listOf(1) to 2.0), listOf(0), policy).verdict.outcome)
        assertEquals(StatOutcome.INCONCLUSIVE, ParameterStabilitySurface.evaluate(mapOf(listOf(0) to null, listOf(1) to 2.0, listOf(2) to 2.0), listOf(0), policy).verdict.outcome)
    }

    @Test
    fun costStressFindsTheBreakEvenMultiple() {
        val base = ExecutionCosts(spreadTicks = 1.0, commissionPerTrade = 2.0, slippagePct = 0.01)
        val stressed = CostStress.stressed(base, 2.0, 1)
        assertEquals(4.0, stressed.spreadTicks, 1e-12)
        assertEquals(4.0, stressed.commissionPerTrade, 1e-12)
        assertEquals(0.02, stressed.slippagePct, 1e-12)
        // net = 10 − 4·(commission/2) − extra spread ticks → positive up to 2× costs.
        val r = CostStress.run(base, policy, sampleSize = 60) { c -> 10.0 - 4.0 * (c.commissionPerTrade / 2.0) - (c.spreadTicks - c.commissionPerTrade / 2.0) }
        assertEquals(20, r.cells.size)
        assertEquals(2.0, r.breakEvenCostMultiple!!, 0.0)
        assertEquals(StatOutcome.PASS, r.verdict.outcome)
        assertEquals(StatOutcome.INCONCLUSIVE, CostStress.run(base, policy, sampleSize = 5) { 1.0 }.verdict.outcome)
        assertEquals(StatOutcome.INCONCLUSIVE, CostStress.run(base, policy, sampleSize = 60) { null }.verdict.outcome)
        assertEquals(StatOutcome.FAIL, CostStress.run(base, policy, sampleSize = 60) { -1.0 }.verdict.outcome)
    }

    // ------------------------------------------------------------------ trial registry

    @Test
    fun trialRegistryCountsDistinctConfigurationsAndFlagsWriteFailures() {
        val registry = TrialRegistry(java.io.File(tmp.root, "trials/registry.jsonl")) { 1L }
        registry.record("trend", "H-1", "cfg-a")
        registry.record("trend", "H-1", "cfg-b")
        val again = registry.record("trend", "H-1", "cfg-a")
        assertEquals(2, again.trials)
        assertTrue(again.verified)
        assertEquals(1, registry.record("trend", "H-2", "cfg-a").trials)
        val lines = java.io.File(tmp.root, "trials/registry.jsonl").readLines()
        assertTrue(lines.first().contains("\"schemaVersion\":1"))
        assertEquals(4, lines.size) // header + 3 distinct entries, append-only
        // A search adds all its configurations at once; one that is known already is not counted again.
        assertEquals(4, registry.recordAll("trend", "H-1", listOf("cfg-a", "cfg-c", "cfg-d", "cfg-c")).trials)
        assertEquals(1, registry.count("trend", "H-2").trials)

        val blocked = tmp.newFolder("blocked")
        val broken = TrialRegistry(blocked) { 1L } // a directory cannot be written as a file
        val failed = broken.record("trend", "H-1", "cfg-a")
        assertFalse(failed.verified)
        assertEquals(StatOutcome.INCONCLUSIVE, DeflatedSharpe.evaluate(gaussian(2, 100, 0.2), failed.trials.coerceAtLeast(1), trialCountVerified = failed.verified).verdict.outcome)
    }

    @Test
    fun aNewFileWithTheSamePricesDoesNotStartAtZero() {
        val file = java.io.File(tmp.root, "markets.jsonl")
        // As an older version wrote it, without prices.
        file.writeText("{\"schemaVersion\":1,\"format\":\"fot-trial-registry\"}\n{\"family\":\"factor#file-1\",\"configurationHash\":\"old\",\"recordedAtMs\":1}\n")
        val registry = TrialRegistry(file) { 1L }
        val year = TrialMarket("COIN", "5m", 0, 1_000)
        assertEquals(3, registry.recordAll("factor", "file-1", listOf("a", "b"), year).trials)
        assertEquals("one more month", 3, registry.recordAll("factor", "file-2", listOf("a", "c"), year.copy(toMs = 1_100)).trials)
        assertEquals("the first file sees them too", 4, registry.count("factor", "file-1", year).trials)
        assertEquals("later prices only", 1, registry.recordAll("factor", "file-3", listOf("a"), year.copy(fromMs = 1_101, toMs = 2_000)).trials)
        assertEquals("another instrument", 1, registry.recordAll("factor", "file-4", listOf("a"), year.copy(instrument = "GOLD")).trials)
        assertEquals("another timeframe of the same prices", 4, registry.recordAll("factor", "file-5", listOf("a"), year.copy(timeframe = "1H")).trials)
        assertEquals("another strategy family", 1, registry.recordAll("level", "file-1", listOf("a"), year).trials)

        // The entry of the older version gets its prices when the same configuration is tried again.
        registry.recordAll("factor", "file-1", listOf("old"), year)
        assertEquals("a, b, c and old, and a on the other timeframe", 5, registry.count("factor", "file-2", year).trials)
        assertEquals(5, registry.count("factor", "file-1", year).trials)

        // Whoever saw the result of a ready strategy can choose it, in every family.
        registry.recordAll(TrialRegistry.ANY, "x", listOf("ready-1", "ready-2"), year)
        assertEquals(7, registry.count("factor", "file-1", year).trials)
        assertEquals(3, registry.count("level", "file-1", year).trials)
        assertEquals("the chosen one is the same trial", 2, registry.recordAll("ready-1", "h", listOf("ready-1"), year).trials)
        assertEquals(1, registry.count("factor", "file-4", year.copy(instrument = "GOLD")).trials)
        assertEquals("the tools count every market alone", 1, registry.recordAll(TrialRegistry.ANY, "x", listOf("ready-3"), year.copy(instrument = "GOLD")).trials)
        assertEquals(2, registry.count(TrialRegistry.ANY, "x", year).trials)
    }

    @Test
    fun theCountOfAPlanStaysAsItWasAtItsFirstTest() {
        val registry = TrialRegistry(java.io.File(tmp.root, "plans.jsonl")) { 1L }
        registry.recordAll("factor", "file", listOf("a", "b", "c"))
        assertEquals("known configurations are not counted twice", 3, registry.recordAll("factor", "file", listOf("a", "b"), plan = "p1").trials)
        registry.recordAll("factor", "file", listOf("d", "e"))
        assertEquals(3, registry.recordAll("factor", "file", listOf("a", "b"), plan = "p1").trials)
        assertEquals("a new plan counts everything before it", 5, registry.recordAll("factor", "file", listOf("a", "b"), plan = "p2").trials)
        assertEquals(5, registry.count("factor", "file").trials)
    }

    // ------------------------------------------------------------------ performance (opt-in, JVM)

    @Test
    fun performanceBudgetsOnJvm() {
        org.junit.Assume.assumeTrue("set FOT_BENCHMARK=1", System.getenv("FOT_BENCHMARK") == "1")
        val rng = java.util.Random(5); val matrix = Array(2_000) { DoubleArray(50) { rng.nextGaussian() } }
        val trades = gaussian(77, 500, 0.05)
        fun median(block: () -> Unit): Double = (0 until 5).map { val t = System.nanoTime(); block(); (System.nanoTime() - t) / 1e9 }.sorted()[2]
        val cscv = median { Cscv.pbo(matrix, policy) }
        val boot = median { BlockBootstrap.run(trades, 2_000, 1L, policy) }
        println("R02 JVM benchmark: CSCV S=16 50x2000 median ${"%.3f".format(Locale.ROOT, cscv)} s (budget 3 s); block bootstrap 2000x500 median ${"%.3f".format(Locale.ROOT, boot)} s (budget 2 s)")
        assertTrue(cscv <= 3.0)
        assertTrue(boot <= 2.0)
    }
}
