package com.fot.core.autonomous.execution

import com.fot.core.autonomous.live.LiveWindows
import com.fot.core.autonomous.live.ResearchProbe
import com.fot.core.autonomous.stats.BlockBootstrap
import com.fot.core.autonomous.stats.BlockBootstrapResult
import com.fot.core.autonomous.stats.Cscv
import com.fot.core.autonomous.stats.DeflatedSharpe
import com.fot.core.autonomous.stats.DeflatedSharpeResult
import com.fot.core.autonomous.stats.FoldReturn
import com.fot.core.autonomous.stats.PboResult
import com.fot.core.autonomous.stats.PurgeEmbargo
import com.fot.core.autonomous.stats.PurgedSplits
import com.fot.core.autonomous.stats.StatPolicy
import com.fot.core.autonomous.stats.StatVerdict
import com.fot.core.autonomous.stats.WfoConsistency
import com.fot.core.autonomous.stats.WfoConsistencyResult

import com.fot.core.model.Timeframe
import com.fot.core.strategy.model.StrategyDefinition
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.sqrt
import kotlin.random.Random

enum class WindowMode(val label: String) { ROLLING("Rolling"), ANCHORED("Anchored") }

@Serializable
data class WalkForwardConfig(
    val mode: WindowMode = WindowMode.ROLLING,
    /** Total in-sample block (optimization + validation), split by each ratio in [trainValidationRatios]. */
    val inSampleBars: Int = 120,
    val testBars: Int = 40,
    /** Advance per fold. Null = non-overlapping default (inSampleBars + testBars for rolling; testBars for anchored). */
    val stepBars: Int? = null,
    val trainValidationRatios: List<Double> = listOf(0.7, 0.75, 0.8),
    val warmUpBars: Int = 50,
    val minTrades: Int = 3,
    val minEvaluatedWindows: Int = 2,
    val maxDrawdownConstraintPct: Double? = null,
    val monteCarloRuns: Int = 100,
    val monteCarloSeed: Long = 20261216L,
    /**
     * For a rule whose numbers are fixed: the test windows become as long as this many of its trades need, and never shorter
     * than [testBars]. Null keeps every window at [testBars].
     */
    @OptIn(ExperimentalSerializationApi::class) @EncodeDefault(EncodeDefault.Mode.NEVER) val tradesPerTest: Int? = null,
) {
    init {
        require(tradesPerTest == null || tradesPerTest > 0) { "tradesPerTest must be positive" }
        require(inSampleBars >= 4) { "inSampleBars must be >= 4" }
        require(testBars >= 2) { "testBars must be >= 2" }
        require(stepBars == null || stepBars > 0) { "stepBars must be positive" }
        require(trainValidationRatios.isNotEmpty() && trainValidationRatios.all { it > 0.0 && it < 1.0 }) { "trainValidationRatios must be in (0,1)" }
        require(warmUpBars >= 0 && minTrades >= 1 && minEvaluatedWindows >= 1) { "invalid WFO thresholds" }
        require(maxDrawdownConstraintPct == null || maxDrawdownConstraintPct > 0.0) { "drawdown constraint must be positive" }
        require(monteCarloRuns in 0..MonteCarloPolicy.DEFAULT_MAX_RUNS) { "monteCarloRuns must be in 0..${MonteCarloPolicy.DEFAULT_MAX_RUNS}" }
    }
}

data class WalkForwardVariant(
    val label: String,
    val definition: StrategyDefinition,
    val parameterValues: Map<String, Double> = emptyMap(),
)

data class FoldPlan(
    val index: Int,
    val mode: WindowMode,
    val ratio: Double,
    val trainStart: Int,
    val trainEnd: Int,
    val validationStart: Int,
    val validationEnd: Int,
    val testStart: Int,
    val testEnd: Int,
)

/** Builds rolling or anchored walk-forward folds. All indices are inclusive and size-bounded. */
object WalkForwardPlanner {
    fun plan(totalBars: Int, config: WalkForwardConfig, ratio: Double): List<FoldPlan> {
        if (totalBars < 4 || ratio <= 0.0 || ratio >= 1.0) return emptyList()
        val folds = ArrayList<FoldPlan>()
        val autoStep = if (config.mode == WindowMode.ROLLING) config.inSampleBars + config.testBars else config.testBars
        val step = (config.stepBars ?: autoStep).coerceAtLeast(1)
        var fold = 0
        while (fold < 10_000) {
            val blockStart: Int
            val blockLen: Int
            if (config.mode == WindowMode.ROLLING) {
                blockStart = fold * step
                blockLen = config.inSampleBars
            } else {
                blockStart = 0
                blockLen = config.inSampleBars + fold * step
            }
            val blockEnd = blockStart + blockLen - 1
            val trainLen = kotlin.math.floor(blockLen * ratio).toInt()
            val validationLen = blockLen - trainLen
            if (trainLen < 2 || validationLen < 1) break
            val trainStart = blockStart
            val trainEnd = trainStart + trainLen - 1
            val validationStart = trainEnd + 1
            val validationEnd = blockEnd
            val testStart = blockEnd + 1
            val testEnd = testStart + config.testBars - 1
            if (testEnd > totalBars - 1) break
            folds.add(
                FoldPlan(
                    index = fold,
                    mode = config.mode,
                    ratio = ratio,
                    trainStart = trainStart,
                    trainEnd = trainEnd,
                    validationStart = validationStart,
                    validationEnd = validationEnd,
                    testStart = testStart,
                    testEnd = testEnd,
                ),
            )
            fold++
            if (config.mode == WindowMode.ANCHORED && blockLen + config.testBars >= totalBars) break
        }
        return folds
    }

    /**
     * Windows for a rule whose numbers are fixed before the run. Training chooses nothing then, so the bars before a window are
     * only compared with it: the training slice holds them up to [gap] bars before the window, and the validation slice is that
     * gap. With [WalkForwardConfig.tradesPerTest] every bar after the first block belongs to exactly one window, all windows
     * are equally long, and their number follows from [trades], the trades of the rule in all bars.
     */
    fun fixedRule(totalBars: Int, config: WalkForwardConfig, ratio: Double, gap: Int, trades: Int): List<FoldPlan> {
        val wanted = config.tradesPerTest ?: return plan(totalBars, config, ratio).map { it.before(it.trainStart, gap) }
        val span = totalBars - config.inSampleBars
        val most = span / config.testBars
        if (most < 1) return emptyList()
        val count = (trades.toLong() * span / totalBars / wanted).toInt().coerceIn(minOf(config.minEvaluatedWindows, most), most)
        fun start(w: Int) = config.inSampleBars + (span.toLong() * w / count).toInt()
        return List(count) { w ->
            FoldPlan(w, config.mode, ratio, 0, 0, 0, 0, start(w), start(w + 1) - 1).before((start(w) - gap - span / count).coerceAtLeast(0), gap)
        }
    }

    private fun FoldPlan.before(from: Int, gap: Int) = copy(trainStart = from, trainEnd = testStart - 1 - gap, validationStart = testStart - gap, validationEnd = testStart - 1)
}

/** One train/test fold with inclusive indices (no validation slice). */
data class TrainTestFold(
    val index: Int,
    val trainStart: Int,
    val trainEnd: Int,
    val testStart: Int,
    val testEnd: Int,
)

/**
 * Single source of walk-forward fold boundaries for train/test (two-segment) walk-forwards
 * (V5 R01). Used by the institutional research engine and the terminal adapter; the full
 * train/validation/test optimizer uses [WalkForwardPlanner.plan].
 */
object TrainTestFoldPlanner {
    /**
     * Rolling folds: train `[s, s+trainBars-1]`, test `[s+trainBars, s+trainBars+testBars-1]`,
     * with `s` starting at [firstBar] and advancing by [stepBars]. A fold is emitted only when
     * its whole test window fits inside `[0, totalBars-1]`. All indices are inclusive.
     */
    fun rolling(totalBars: Int, trainBars: Int, testBars: Int, stepBars: Int = testBars, firstBar: Int = 0): List<TrainTestFold> {
        require(trainBars > 0 && testBars > 0 && stepBars > 0) { "trainBars, testBars and stepBars must be positive" }
        require(firstBar >= 0) { "firstBar must be non-negative" }
        val folds = ArrayList<TrainTestFold>()
        var start = firstBar
        while (true) {
            val trainEnd = start + trainBars - 1
            val testStart = trainEnd + 1
            val testEnd = testStart + testBars - 1
            if (testEnd > totalBars - 1) break
            folds.add(TrainTestFold(folds.size, start, trainEnd, testStart, testEnd))
            start += stepBars
        }
        return folds
    }
}

data class WalkForwardFoldResult(
    val plan: FoldPlan,
    val trainReports: Map<String, BacktestLabReport>,
    val trainScores: Map<String, Double?>,
    val selectedVariant: String?,
    val validationReport: BacktestLabReport?,
    val validationPassed: Boolean,
    val validationReason: String,
    val testReport: BacktestLabReport?,
    val testEvaluations: Int,
)

@Serializable
data class ParameterStability(
    val key: String,
    val selectedValues: List<Double>,
    val mean: Double?,
    val stdDev: Double?,
    val min: Double?,
    val max: Double?,
)

@Serializable
data class MonteCarloResult(
    val runs: Int,
    val tradeCount: Int,
    val seed: Long,
    val meanTotalR: Double?,
    val p05TotalR: Double?,
    val p50TotalR: Double?,
    val p95TotalR: Double?,
    /**
     * Share of resampled runs ending negative. Historical resample statistic, not a forecast;
     * display it with [MonteCarloPolicy.NEGATIVE_SHARE_LABEL]. Field name kept for serialized compatibility.
     */
    val probabilityOfLoss: Double?,
    val medianMaxDrawdownR: Double?,
    val worstMaxDrawdownR: Double?,
    val note: String,
    /** Percent-of-equity view (V5 R01); null unless produced by [MonteCarloEngine.simulateEquityReturns]. */
    val initialEquity: Double? = null,
    val medianFinalReturnPct: Double? = null,
    val p05FinalReturnPct: Double? = null,
    val p95FinalReturnPct: Double? = null,
)

data class WalkForwardDiagnostics(
    val selectionCounts: Map<String, Int>,
    val selectionStabilityRatio: Double?,
    val parameterStability: List<ParameterStability>,
    val variantMeanTrainScores: Map<String, Double>,
    val trainSensitivityRange: Double?,
    val meanTrainScore: Double?,
    val meanValidationScore: Double?,
    val meanTestScore: Double?,
    val returnDegradationPct: Double?,
    val drawdownIncreasePct: Double?,
    val overfitWarning: Boolean,
    val notes: List<String>,
)

data class WalkForwardRatioReport(
    val ratioLabel: String,
    val ratio: Double,
    val plans: List<FoldPlan>,
    val folds: List<WalkForwardFoldResult>,
    val windowCount: Int,
    val validationPassedCount: Int,
    val evaluatedTestWindows: Int,
    val totalTestTrades: Int,
    val outOfSampleWinRatePct: Double?,
    val compoundedTestReturnPct: Double?,
    val averageTestReturnPct: Double?,
    val worstTestDrawdownPct: Double?,
    val evaluationRatePct: Double?,
    val aggregateTestMetrics: MetricsSnapshot?,
    val aggregateTestScore: Double?,
    val oosScenarioAnalysis: Map<String, ScenarioPerformance>,
    val oosRegimePerformance: Map<String, RegimePerformance>,
    val diagnostics: WalkForwardDiagnostics,
    /** IID trade bootstrap, kept as the labelled comparison to [stationaryMonteCarlo]. */
    val monteCarlo: MonteCarloResult,
    val verdict: WalkForwardVerdict,
    val verdictReasons: List<String>,
    /** V5 R02 evidence. None of these change [verdict]; gates cite them. */
    val purgeEmbargo: PurgeEmbargo? = null,
    val purgeVerdict: StatVerdict? = null,
    val consistency: WfoConsistencyResult? = null,
    /** Default Monte Carlo since R02: stationary block bootstrap of out-of-sample trade R. */
    val stationaryMonteCarlo: BlockBootstrapResult? = null,
    val deflatedSharpe: DeflatedSharpeResult? = null,
)

@Serializable
enum class WalkForwardVerdict { RESEARCH_SUPPORTED, REJECTED, INCONCLUSIVE }

data class WalkForwardOptimizationRequest(
    val variants: List<WalkForwardVariant>,
    val series: MarketSeries,
    val config: WalkForwardConfig = WalkForwardConfig(),
    val initialEquity: Double = 100_000.0,
    val costs: ExecutionCosts = ExecutionCosts(),
    val positionManagement: PositionManagement = PositionManagement(),
    val generatedAtEpochMs: Long = 0L,
    /** V5 R02 thresholds (PROVISIONAL until V5-DEC-06). */
    val statPolicy: StatPolicy = StatPolicy.DEFAULT,
    /** Configurations tried in this hypothesis family (trial registry); null = variants × ratios of this run. */
    val familyTrialCount: Int? = null,
    /** False when the trial registry could not be written; DSR is then INCONCLUSIVE. */
    val trialCountVerified: Boolean = true,
    /** V5 H02: where [series] came from. Null on the legacy path: derived from the series. */
    val provenance: DatasetProvenance? = null,
    /** V5 H02: custom signal model used for every variant (default: each variant's DSL). */
    val signalModel: SignalModel? = null,
    /** Strategies that are compared with [variants] for the probability of overfitting but are never selected. */
    val comparison: List<WalkForwardVariant> = emptyList(),
    /**
     * Smallest share of folds that must pass validation. Null is the older rule: one failed fold rejects
     * the candidate, which no strategy survives over many folds.
     */
    val minValidationShare: Double? = null,
    val workspace: SeriesWorkspace? = null,
    /**
     * The numbers of the only variant are fixed before the run. Training then chooses nothing, and a validation could only
     * throw away windows, so every window is tested and counts. See [WalkForwardPlanner.fixedRule].
     */
    val fixedRule: Boolean = false,
) {
    init { require(!fixedRule || variants.size == 1) { "A fixed rule is one variant." } }
}

data class WalkForwardOptimizationReport(
    val symbol: String,
    val timeframeLabel: String,
    val feedLabel: String,
    val dataIsSynthetic: Boolean,
    val variantLabels: List<String>,
    val config: WalkForwardConfig,
    val ratioReports: List<WalkForwardRatioReport>,
    val recommendedRatio: String?,
    val overallVerdict: WalkForwardVerdict,
    val verdictReasons: List<String>,
    val testIsolationProof: String,
    val syntheticResearchOnly: Boolean,
    val lookAheadGuard: Boolean = true,
    val engineVersion: String = "fot-walk-forward-2.2.1",
    /** V5 R02: CSCV over the variants' full-series per-bar returns. */
    val pbo: PboResult? = null,
    /** V5 H02: dataset provenance. */
    val provenance: DatasetProvenance? = null,
    /** V5 H02: set when a variant's signal model read future bars; the run was aborted. */
    val lookAheadViolation: String? = null,
)

/**
 * Genuine walk-forward optimizer:
 * - For each fold the training slice selects the best variant using a risk-adjusted objective
 *   (with minimum sample and drawdown constraints).
 * - The validation slice is evaluated once with the frozen selection; it never chooses a parameter.
 * - Only after validation passes is the independent test slice evaluated once. The test slice is
 *   never used for selection, and rolling defaults to non-overlapping folds.
 * - Results aggregate out-of-sample test windows, measure parameter/selection stability,
 *   degradation, training-only sensitivity, and run a deterministic Monte Carlo bootstrap.
 */
object WalkForwardOptimizer {
    const val NOTE =
        "Walk-forward research is synthetic-only. Out-of-sample support does not prove future performance and never promotes a strategy automatically."

    private const val HISTORICAL_NOTE = "Out-of-sample support does not prove future performance and never promotes a strategy automatically."

    private fun note(series: MarketSeries) = if (series.isSynthetic) NOTE else HISTORICAL_NOTE

    fun run(input: WalkForwardOptimizationRequest): WalkForwardOptimizationReport {
        val request = if (input.workspace != null) input else input.copy(workspace = SeriesWorkspace(input.series))
        val work = checkNotNull(request.workspace)
        val variants = request.variants
        val series = request.series
        if (variants.isEmpty()) {
            return WalkForwardOptimizationReport(
                symbol = series.symbol,
                timeframeLabel = series.timeframe.label,
                feedLabel = series.feedLabel,
                dataIsSynthetic = series.isSynthetic,
                variantLabels = emptyList(),
                config = request.config,
                ratioReports = emptyList(),
                recommendedRatio = null,
                overallVerdict = WalkForwardVerdict.INCONCLUSIVE,
                verdictReasons = listOf("No strategy variants were supplied."),
                testIsolationProof = "No test run performed.",
                syntheticResearchOnly = series.isSynthetic,
            )
        }
        val provenance = request.provenance ?: DatasetProvenance.fromSeries(series)
        // V5 H02: one up-front look-ahead check per variant over the whole series; a violation aborts the run.
        variants.forEach { variant ->
            work.signals(variant.definition, request.signalModel).second?.let { violation ->
                return WalkForwardOptimizationReport(
                    symbol = series.symbol,
                    timeframeLabel = series.timeframe.label,
                    feedLabel = series.feedLabel,
                    dataIsSynthetic = series.isSynthetic,
                    variantLabels = variants.map { it.label },
                    config = request.config,
                    ratioReports = emptyList(),
                    recommendedRatio = null,
                    overallVerdict = WalkForwardVerdict.INCONCLUSIVE,
                    verdictReasons = listOf("Run aborted for variant '${variant.label}': ${violation.message}"),
                    testIsolationProof = "No test run performed: look-ahead detected before any fold ran.",
                    syntheticResearchOnly = series.isSynthetic,
                    provenance = provenance,
                    lookAheadViolation = violation.message,
                )
            }
        }
        val ratioReports = request.config.trainValidationRatios.map { ratio -> ResearchProbe.market(series.live) { runRatio(request, ratio) } }
        val supported = ratioReports.filter { it.verdict == WalkForwardVerdict.RESEARCH_SUPPORTED }
        val recommended = supported
            .filter { it.aggregateTestScore != null }
            .maxByOrNull { it.aggregateTestScore ?: Double.NEGATIVE_INFINITY }
            ?.ratioLabel
        val overall = when {
            supported.isNotEmpty() -> WalkForwardVerdict.RESEARCH_SUPPORTED
            ratioReports.isNotEmpty() && ratioReports.all { it.verdict == WalkForwardVerdict.REJECTED } -> WalkForwardVerdict.REJECTED
            ratioReports.isNotEmpty() && ratioReports.all { it.evaluatedTestWindows == 0 } -> WalkForwardVerdict.INCONCLUSIVE
            ratioReports.any { it.verdict == WalkForwardVerdict.REJECTED } -> WalkForwardVerdict.REJECTED
            else -> WalkForwardVerdict.INCONCLUSIVE
        }
        val reasons = when (overall) {
            WalkForwardVerdict.RESEARCH_SUPPORTED -> listOf("At least one train/validation ratio met every out-of-sample acceptance rule across the configured folds. Research-only signal; human review is still required.")
            WalkForwardVerdict.REJECTED -> listOf("No ratio met the out-of-sample acceptance rules; at least one ratio failed validation or produced negative out-of-sample evidence.")
            WalkForwardVerdict.INCONCLUSIVE -> listOf(stoppedByLosses(ratioReports, request.config) ?: "Not enough folds/trades met the minimum sample rules to accept or reject the candidate. More data or a different window configuration is required.")
        } + note(series)
        val proof = "Each fold's train [trainStart..trainEnd], validation [validationStart..validationEnd] and test [testStart..testEnd] ranges are strictly ordered and disjoint; selection uses train only; test is evaluated at most once and only after frozen validation. Ratios tested: ${request.config.trainValidationRatios.joinToString()}. Rolling auto-step is non-overlapping (inSampleBars + testBars); anchored mode expands training with all past bars but never with future bars."
        return WalkForwardOptimizationReport(
            symbol = series.symbol,
            timeframeLabel = series.timeframe.label,
            feedLabel = series.feedLabel,
            dataIsSynthetic = series.isSynthetic,
            variantLabels = variants.map { it.label },
            config = request.config,
            ratioReports = ratioReports,
            recommendedRatio = recommended,
            overallVerdict = overall,
            verdictReasons = reasons,
            testIsolationProof = proof,
            syntheticResearchOnly = series.isSynthetic,
            pbo = ResearchProbe.quietly { pbo(request) },
            provenance = provenance,
        )
    }

    /** The run of a variant over the whole series, without windows. */
    private fun whole(request: WalkForwardOptimizationRequest, variant: WalkForwardVariant) = BacktestLabEngine.run(
        BacktestLabRequest(
            strategy = variant.definition,
            series = request.series,
            initialEquity = request.initialEquity,
            costs = request.costs,
            warmUpBars = request.config.warmUpBars,
            positionManagement = request.positionManagement,
            generatedAtEpochMs = request.generatedAtEpochMs,
            provenance = request.provenance,
            signalModel = request.signalModel,
            workspace = request.workspace,
        ),
    )

    /** The windows that [run] uses, before a purge. */
    fun plans(request: WalkForwardOptimizationRequest, ratio: Double): List<FoldPlan> {
        val bars = request.series.candles.size
        if (!request.fixedRule) return WalkForwardPlanner.plan(bars, request.config, ratio)
        val gap = PurgedSplits.forHolding(request.positionManagement.maxBarsInTrade, request.statPolicy)
        // Only how often the rule trades decides about the windows, never how well.
        val trades = if (request.config.tradesPerTest == null) 0 else ResearchProbe.quietly { whole(request, request.variants.single()).trades.size }
        return WalkForwardPlanner.fixedRule(bars, request.config, ratio, gap.purgeBars + gap.embargoBars, trades)
    }

    /** CSCV matrix: per-bar equity returns of every variant over the whole series (V5 R02). */
    private fun pbo(request: WalkForwardOptimizationRequest): PboResult {
        val curves = (request.variants + request.comparison).map { whole(request, it).equityCurve }
        val rows = (curves.minOfOrNull { it.size } ?: 0) - 1
        val matrix = Array(rows.coerceAtLeast(0)) { r ->
            DoubleArray(curves.size) { c -> val prev = curves[c][r]; if (prev > 0.0) curves[c][r + 1] / prev - 1.0 else Double.NaN }
        }
        return Cscv.pbo(matrix, request.statPolicy)
    }

    /** Says that the variants lost before the test windows, when that and not a lack of trades stopped most folds. */
    private fun stoppedByLosses(reports: List<WalkForwardRatioReport>, config: WalkForwardConfig): String? {
        fun enough(r: BacktestLabReport) = (r.metrics?.tradeCount ?: 0) >= config.minTrades
        val folds = reports.flatMap { it.folds }
        val training = folds.count { f -> f.selectedVariant == null && f.trainReports.values.any(::enough) }
        val validation = folds.count { f -> !f.validationPassed && f.validationReport?.let(::enough) == true }
        if ((training + validation) * 2 <= folds.size) return null
        return "Losses stopped the candidate before the test windows: in $training of ${folds.size} folds no variant stayed within the drawdown limit in training" +
            (config.maxDrawdownConstraintPct?.let { " ($it %)" } ?: "") + ", and in $validation the chosen one made no profit or went over the limit in validation."
    }

    private fun runRatio(request: WalkForwardOptimizationRequest, ratio: Double): WalkForwardRatioReport {
        val config = request.config
        val series = request.series
        val variants = request.variants
        val ratioLabel = if (request.fixedRule) "Fixed rule" else "${(ratio * 100).toInt()}% train / ${100 - (ratio * 100).toInt()}% validation"
        val plans = plans(request, ratio)

        fun slice(start: Int, end: Int, strategy: StrategyDefinition): BacktestLabReport {
            val base = BacktestLabRequest(
                strategy = strategy,
                series = series,
                initialEquity = request.initialEquity,
                costs = request.costs,
                warmUpBars = config.warmUpBars,
                startIndex = start,
                endIndex = end,
                positionManagement = request.positionManagement,
                generatedAtEpochMs = request.generatedAtEpochMs,
                provenance = request.provenance,
                signalModel = request.signalModel,
                workspace = request.workspace,
            )
            return BacktestLabEngine.run(base)
        }

        val policy = request.statPolicy
        val purgeRule = PurgedSplits.forHolding(request.positionManagement.maxBarsInTrade, policy)
        val purgedFolds = plans.map { if (request.fixedRule) PurgedSplits.fixedRule(it, policy) else PurgedSplits.apply(it, purgeRule, policy) }

        val folds = ArrayList<WalkForwardFoldResult>()
        val live = LiveWindows(series.candles, purgedFolds.size, ratioLabel.takeUnless { request.fixedRule })
        for (purgedFold in purgedFolds) {
            val plan = purgedFold.purged
            folds.lastOrNull()?.let(live::finished)
            if (!purgedFold.usable) {
                folds.add(
                    WalkForwardFoldResult(
                        plan = plan,
                        trainReports = emptyMap(),
                        trainScores = emptyMap(),
                        selectedVariant = null,
                        validationReport = null,
                        validationPassed = false,
                        validationReason = "INCONCLUSIVE after purge/embargo: ${purgedFold.reason}",
                        testReport = null,
                        testEvaluations = 0,
                    ),
                )
                continue
            }
            live.started(plan, variants.size)
            if (request.fixedRule) live.frozen(plan, variants.single().label, null)
            val trainReports = LinkedHashMap<String, BacktestLabReport>()
            val trainScores = LinkedHashMap<String, Double?>()
            for (variant in variants) {
                val report = ResearchProbe.quietly { slice(plan.trainStart, plan.trainEnd, variant.definition) }
                trainReports[variant.label] = report
                trainScores[variant.label] = RiskAdjustedObjective.score(report.metrics, config.minTrades, config.maxDrawdownConstraintPct)
            }
            if (request.fixedRule) {
                val rule = variants.single()
                folds.add(WalkForwardFoldResult(plan, trainReports, trainScores, rule.label, validationReport = null, validationPassed = true,
                    validationReason = "The numbers of the rule were fixed before the test, so this window counts.",
                    testReport = slice(plan.testStart, plan.testEnd, rule.definition), testEvaluations = 1))
                continue
            }
            var selected: WalkForwardVariant? = null
            var bestScore = Double.NEGATIVE_INFINITY
            for (variant in variants) {
                val score = trainScores[variant.label] ?: continue
                if (score > bestScore) {
                    bestScore = score
                    selected = variant
                }
            }
            if (selected == null) {
                folds.add(
                    WalkForwardFoldResult(
                        plan = plan,
                        trainReports = trainReports,
                        trainScores = trainScores,
                        selectedVariant = null,
                        validationReport = null,
                        validationPassed = false,
                        validationReason = "No variant met the training minimum sample ($>=${config.minTrades} trades) and drawdown constraints.",
                        testReport = null,
                        testEvaluations = 0,
                    ),
                )
                continue
            }
            live.frozen(plan, selected.label, bestScore)
            val validationReport = ResearchProbe.quietly { slice(plan.validationStart, plan.validationEnd, selected.definition) }
            val validationScore = RiskAdjustedObjective.score(validationReport.metrics, config.minTrades, config.maxDrawdownConstraintPct)
            val validationMetrics = validationReport.metrics
            val validationPassed = validationReport.status == "OK" && validationScore != null && (validationMetrics?.netProfit ?: 0.0) > 0.0
            val validationReason = when {
                validationReport.status != "OK" -> "Validation report status ${validationReport.status}: ${validationReport.errors.joinToString("; ")}"
                validationScore == null -> "Validation did not meet minimum sample/drawdown constraints (trades=${validationMetrics?.tradeCount ?: 0}, maxDD=${validationMetrics?.maxDrawdownPct ?: 0.0})."
                (validationMetrics?.netProfit ?: 0.0) <= 0.0 -> "Validation net profit was not positive; candidate was not sent to the independent test slice."
                else -> "Frozen candidate passed validation; independent test evaluated once."
            }
            if (!validationPassed) {
                folds.add(
                    WalkForwardFoldResult(
                        plan = plan,
                        trainReports = trainReports,
                        trainScores = trainScores,
                        selectedVariant = selected.label,
                        validationReport = validationReport,
                        validationPassed = false,
                        validationReason = validationReason,
                        testReport = null,
                        testEvaluations = 0,
                    ),
                )
                continue
            }
            val testReport = slice(plan.testStart, plan.testEnd, selected.definition)
            folds.add(
                WalkForwardFoldResult(
                    plan = plan,
                    trainReports = trainReports,
                    trainScores = trainScores,
                    selectedVariant = selected.label,
                    validationReport = validationReport,
                    validationPassed = true,
                    validationReason = validationReason,
                    testReport = testReport,
                    testEvaluations = 1,
                ),
            )
        }

        folds.lastOrNull()?.let(live::finished)

        val testReports = folds.mapNotNull { it.testReport }
        val testTrades = testReports.flatMap { it.trades }
        val testReturns = testReports.mapNotNull { it.metrics?.totalReturnPct }
        val compounded = if (testReturns.isEmpty()) null else {
            var growth = 1.0
            for (r in testReturns) growth *= (1.0 + r / 100.0)
            (growth - 1.0) * 100.0
        }
        val average = if (testReturns.isEmpty()) null else testReturns.average()
        val winRate = if (testTrades.isEmpty()) null else testTrades.count { it.netPnl > 0.0 }.toDouble() / testTrades.size * 100.0
        val worstDd = testReports.mapNotNull { it.metrics?.maxDrawdownPct }.maxOrNull()
        val aggregateTestMetrics = if (testReports.isEmpty()) null else {
            // Sequential trade-level equity curve for aggregate metrics (research diagnostic).
            var eq = request.initialEquity
            val curve = ArrayList<Double>()
            curve.add(eq)
            for (t in testTrades) {
                eq += t.netPnl
                curve.add(eq)
            }
            val totalBars = folds.filter { it.testReport != null }.sumOf { f -> (f.plan.testEnd - f.plan.testStart + 1) }
            val barsInMarket = testReports.sumOf { it.barsInMarket }
            MetricsCalculator.compute(
                initialEquity = request.initialEquity,
                trades = testTrades,
                equityCurve = curve,
                barsEvaluated = totalBars.coerceAtLeast(1),
                barsInMarket = barsInMarket.coerceAtMost(totalBars),
                timeframeMinutes = series.timeframe.minutes,
            )
        }
        val aggregateTestScore = RiskAdjustedObjective.score(aggregateTestMetrics, config.minTrades, config.maxDrawdownConstraintPct)

        val scenarioAnalysis = LinkedHashMap<String, ScenarioPerformance>()
        for (scenario in listOf("BULLISH", "BEARISH", "NEUTRAL")) {
            val list = testTrades.filter { RegimeClassifier.scenarioFor(it.entryRegime) == scenario }
            val wins = list.count { it.netPnl > 0.0 }
            scenarioAnalysis[scenario] = ScenarioPerformance(
                scenario = scenario,
                description = when (scenario) {
                    "BULLISH" -> "Out-of-sample trades entered in a trending-up regime."
                    "BEARISH" -> "Out-of-sample trades entered in a trending-down regime."
                    else -> "Out-of-sample trades entered in range, transition or unknown regimes."
                },
                tradeCount = list.size,
                netPnl = list.sumOf { it.netPnl },
                winRatePct = if (list.isEmpty()) null else wins.toDouble() / list.size * 100.0,
                avgR = if (list.isEmpty()) null else list.sumOf { it.rMultiple } / list.size,
            )
        }
        val regimePerf = testTrades.groupBy { it.entryRegime }.mapValues { (regime, list) ->
            RegimePerformance(
                regime = regime,
                tradeCount = list.size,
                netPnl = list.sumOf { it.netPnl },
                winRatePct = if (list.isEmpty()) null else list.count { it.netPnl > 0.0 }.toDouble() / list.size * 100.0,
                avgR = if (list.isEmpty()) null else list.sumOf { it.rMultiple } / list.size,
                totalR = list.sumOf { it.rMultiple },
            )
        }

        val diagnostics = buildDiagnostics(folds, variants, config, request.fixedRule)
        val monteCarlo = MonteCarloEngine.simulate(testTrades, config.monteCarloRuns, config.monteCarloSeed)
        val oosR = testTrades.map { it.rMultiple }.filter { it.isFinite() }.toDoubleArray()
        val stationaryMonteCarlo = BlockBootstrap.run(oosR, config.monteCarloRuns, config.monteCarloSeed, policy)
        val foldReturns = folds.mapNotNull { f ->
            val selectedLabel = f.selectedVariant ?: return@mapNotNull null
            val inSample = f.trainReports[selectedLabel]?.metrics?.netReturnPct ?: return@mapNotNull null
            val outOfSample = f.testReport?.metrics?.netReturnPct ?: return@mapNotNull null
            val trainBars = (f.plan.trainEnd - f.plan.trainStart + 1).coerceAtLeast(1)
            val testBars = (f.plan.testEnd - f.plan.testStart + 1).coerceAtLeast(1)
            // Per-bar return puts slices of different length on the same footing.
            FoldReturn(inSample / trainBars, outOfSample / testBars)
        }
        val consistency = WfoConsistency.evaluate(foldReturns, policy)
        val trials = request.familyTrialCount ?: (variants.size * config.trainValidationRatios.size).coerceAtLeast(1)
        val deflatedSharpe = DeflatedSharpe.evaluate(
            testTrades.map { it.netPnl / request.initialEquity }.toDoubleArray(),
            trials = trials,
            policy = policy,
            trialCountVerified = request.trialCountVerified,
        )

        val reasons = ArrayList<String>()
        val evaluated = folds.count { it.testReport != null }
        if (plans.isEmpty()) reasons.add("No valid folds fit inside ${series.candles.size} bars for inSampleBars=${config.inSampleBars}, testBars=${config.testBars}.")
        if (evaluated < config.minEvaluatedWindows) reasons.add("Only $evaluated test window(s) evaluated; minimum is ${config.minEvaluatedWindows}.")
        if (testTrades.size < config.minTrades) reasons.add("Only ${testTrades.size} out-of-sample trade(s); minimum is ${config.minTrades}.")
        if (aggregateTestMetrics != null) {
            if ((aggregateTestMetrics.netProfit) <= 0.0) reasons.add("Aggregated out-of-sample net profit was not positive.")
            if (aggregateTestMetrics.profitFactor != null && aggregateTestMetrics.profitFactor <= 1.0) reasons.add("Out-of-sample profit factor was <= 1.0.")
            if ((aggregateTestMetrics.expectancyR ?: 0.0) <= 0.0) reasons.add("Out-of-sample expectancy R was not positive.")
            if (config.maxDrawdownConstraintPct != null && aggregateTestMetrics.maxDrawdownPct > config.maxDrawdownConstraintPct) {
                reasons.add("Out-of-sample max drawdown ${"%.2f".format(Locale.ROOT, aggregateTestMetrics.maxDrawdownPct)}% exceeded constraint ${config.maxDrawdownConstraintPct}%.")
            }
        }
        if (diagnostics.overfitWarning) reasons.add("Overfitting warning: " + diagnostics.notes.joinToString(" "))
        val share = request.minValidationShare
        val passed = folds.count { it.validationPassed }
        if (request.fixedRule) {
            val left = folds.count { it.testReport == null }
            if (left > 0) reasons.add("$left of ${folds.size} windows could not be tested.")
        } else if (share != null) {
            if (folds.isNotEmpty() && passed < share * folds.size) reasons.add("Only $passed of ${folds.size} folds passed the frozen-candidate validation.")
        } else if (folds.any { it.validationReport != null && !it.validationPassed }) {
            reasons.add("${folds.count { it.validationReport != null && !it.validationPassed }} fold(s) failed frozen-candidate validation and were not tested.")
        }
        val verdict = when {
            plans.isEmpty() || evaluated == 0 -> WalkForwardVerdict.INCONCLUSIVE
            reasons.isEmpty() -> WalkForwardVerdict.RESEARCH_SUPPORTED
            evaluated < config.minEvaluatedWindows || testTrades.size < config.minTrades -> WalkForwardVerdict.INCONCLUSIVE
            else -> WalkForwardVerdict.REJECTED
        }
        if (verdict == WalkForwardVerdict.RESEARCH_SUPPORTED) {
            reasons.add("Out-of-sample test windows met all configured acceptance rules. Research-only candidate; explicit human review is still required.")
        }
        reasons.add(note(series))

        return WalkForwardRatioReport(
            ratioLabel = ratioLabel,
            ratio = ratio,
            plans = plans,
            folds = folds,
            windowCount = plans.size,
            validationPassedCount = folds.count { it.validationPassed },
            evaluatedTestWindows = evaluated,
            totalTestTrades = testTrades.size,
            outOfSampleWinRatePct = winRate,
            compoundedTestReturnPct = compounded,
            averageTestReturnPct = average,
            worstTestDrawdownPct = worstDd,
            evaluationRatePct = if (plans.isEmpty()) null else evaluated.toDouble() / plans.size * 100.0,
            aggregateTestMetrics = aggregateTestMetrics,
            aggregateTestScore = aggregateTestScore,
            oosScenarioAnalysis = scenarioAnalysis,
            oosRegimePerformance = regimePerf,
            diagnostics = diagnostics,
            monteCarlo = monteCarlo,
            verdict = verdict,
            verdictReasons = reasons,
            purgeEmbargo = purgeRule,
            purgeVerdict = PurgedSplits.verdict(purgedFolds, purgeRule, policy),
            consistency = consistency,
            stationaryMonteCarlo = stationaryMonteCarlo,
            deflatedSharpe = deflatedSharpe,
        )
    }

    private fun buildDiagnostics(
        folds: List<WalkForwardFoldResult>,
        variants: List<WalkForwardVariant>,
        config: WalkForwardConfig,
        fixedRule: Boolean,
    ): WalkForwardDiagnostics {
        val selections = folds.mapNotNull { it.selectedVariant }.groupingBy { it }.eachCount()
        val totalSelections = selections.values.sum()
        val stability = if (totalSelections > 0) selections.values.maxOrNull()!!.toDouble() / totalSelections else null

        val paramKeys = variants.flatMap { it.parameterValues.keys }.distinct().sorted()
        val parameterStability = paramKeys.map { key ->
            val values = folds.mapNotNull { fold -> fold.selectedVariant?.let { label -> variants.firstOrNull { it.label == label }?.parameterValues?.get(key) } }
            val mean = if (values.isEmpty()) null else values.average()
            val sd = if (values.size >= 2 && mean != null) sqrt(values.sumOf { (it - mean) * (it - mean) } / (values.size - 1)) else null
            ParameterStability(key, values, mean, sd, values.minOrNull(), values.maxOrNull())
        }
        val meanTrainScores = LinkedHashMap<String, Double>()
        for (variant in variants) {
            val scores = folds.mapNotNull { it.trainScores[variant.label] }
            if (scores.isNotEmpty()) meanTrainScores[variant.label] = scores.average()
        }
        val sensitivity = if (meanTrainScores.size >= 2) (meanTrainScores.values.max() - meanTrainScores.values.min()) else null
        val selectedTrainScores = folds.mapNotNull { f -> f.selectedVariant?.let { f.trainScores[it] } }
        val valScores = folds.mapNotNull { f -> f.validationReport?.let { RiskAdjustedObjective.score(it.metrics, config.minTrades, config.maxDrawdownConstraintPct) } }
        val testScores = folds.mapNotNull { f -> f.testReport?.let { RiskAdjustedObjective.score(it.metrics, 1, null) } }
        // A longer slice earns more with the same rule, so the return of a fixed rule is compared for the same number of bars.
        fun sameLength(f: FoldPlan) = if (fixedRule) (f.testEnd - f.testStart + 1.0) / (f.trainEnd - f.trainStart + 1) else 1.0
        val trainReturns = folds.mapNotNull { f -> f.selectedVariant?.let { f.trainReports[it]?.metrics?.totalReturnPct }?.let { it * sameLength(f.plan) } }
        val testReturns = folds.mapNotNull { it.testReport?.metrics?.totalReturnPct }
        val trainDd = folds.mapNotNull { f -> f.selectedVariant?.let { f.trainReports[it]?.metrics?.maxDrawdownPct } }
        val testDd = folds.mapNotNull { it.testReport?.metrics?.maxDrawdownPct }
        val returnDegradation = if (trainReturns.isNotEmpty() && testReturns.isNotEmpty()) trainReturns.average() - testReturns.average() else null
        val ddIncrease = if (trainDd.isNotEmpty() && testDd.isNotEmpty()) testDd.average() - trainDd.average() else null
        val notes = ArrayList<String>()
        if (stability != null && stability < 0.6 && totalSelections >= 2) notes.add("Variant selection was unstable across folds (top choice share ${"%.0f".format(Locale.ROOT, stability * 100)}%).")
        if (returnDegradation != null && returnDegradation > 5.0) notes.add("Average test return degraded ${"%.2f".format(Locale.ROOT, returnDegradation)} percentage points vs training.")
        if (ddIncrease != null && ddIncrease > 5.0) notes.add("Average test drawdown increased ${"%.2f".format(Locale.ROOT, ddIncrease)} percentage points vs training.")
        if (sensitivity != null && sensitivity > 25.0) notes.add("Training objective was highly sensitive to parameters (range ${"%.1f".format(Locale.ROOT, sensitivity)}); treat selection as fragile.")
        if (testScores.isNotEmpty() && testScores.all { it < 0.0 }) notes.add("Every evaluated test fold had a negative risk-adjusted score.")
        if (notes.isEmpty() && testScores.isNotEmpty()) notes.add("No overfitting threshold was crossed, but the samples are small.")
        val overfit = (stability != null && stability < 0.5 && totalSelections >= 2) || (returnDegradation != null && returnDegradation > 8.0) || (ddIncrease != null && ddIncrease > 8.0) || (testScores.isNotEmpty() && testScores.all { it < 0.0 })
        return WalkForwardDiagnostics(
            selectionCounts = selections,
            selectionStabilityRatio = stability,
            parameterStability = parameterStability,
            variantMeanTrainScores = meanTrainScores,
            trainSensitivityRange = sensitivity,
            meanTrainScore = if (selectedTrainScores.isEmpty()) null else selectedTrainScores.average(),
            meanValidationScore = if (valScores.isEmpty()) null else valScores.average(),
            meanTestScore = if (testScores.isEmpty()) null else testScores.average(),
            returnDegradationPct = returnDegradation,
            drawdownIncreasePct = ddIncrease,
            overfitWarning = overfit && testReturns.isNotEmpty(),
            notes = notes,
        )
    }
}

/**
 * Trial-count policy shared by every Monte Carlo caller (V5 R01).
 *
 * The default upper bound is [DEFAULT_MAX_RUNS]. [EXTENDED_MAX_RUNS] is a documented
 * opt-in setting (off by default) kept for the V3/V4 research report, which historically
 * accepted up to 20,000 trials.
 */
object MonteCarloPolicy {
    const val DEFAULT_MAX_RUNS = 2_000
    const val EXTENDED_MAX_RUNS = 20_000

    /** Display wording for [MonteCarloResult.probabilityOfLoss]; never "probability of loss". */
    const val NEGATIVE_SHARE_LABEL = "Share of resampled runs ending negative (historical resample, not a forecast)"

    fun cap(runs: Int, minRuns: Int = 1, allowExtended: Boolean = false): Int =
        runs.coerceIn(minRuns, if (allowExtended) EXTENDED_MAX_RUNS else DEFAULT_MAX_RUNS)
}

/** Sorted bootstrap outcome distribution produced by [MonteCarloEngine.bootstrap]. */
class BootstrapDistribution internal constructor(
    val runs: Int,
    val sampleSize: Int,
    private val sortedTotals: DoubleArray,
    private val sortedMaxDrawdowns: DoubleArray,
    val negativeRuns: Int,
) {
    val meanTotal: Double get() = sortedTotals.average()
    val worstMaxDrawdown: Double get() = sortedMaxDrawdowns.last()
    val negativeShare: Double get() = negativeRuns.toDouble() / runs
    fun totalAt(p: Double): Double = sortedTotals[index(p)]
    fun maxDrawdownAt(p: Double): Double = sortedMaxDrawdowns[index(p)]
    private fun index(p: Double): Int = ((runs - 1) * p).toInt().coerceIn(0, runs - 1)
}

/**
 * The single Monte Carlo engine (V5 R01). Every other Monte Carlo entry point delegates here.
 * Bootstrap resampling with replacement, one `Random(seed)` draw per resampled element.
 */
object MonteCarloEngine {
    /**
     * Resample [values] with replacement [runs] times; [runs] must already be capped by
     * [MonteCarloPolicy]. [values] must be non-empty. Values are used exactly as given.
     */
    fun bootstrap(values: DoubleArray, runs: Int, seed: Long): BootstrapDistribution {
        require(values.isNotEmpty()) { "bootstrap needs at least one value" }
        require(runs > 0) { "runs must be positive" }
        val rng = Random(seed)
        val totals = DoubleArray(runs)
        val maxDds = DoubleArray(runs)
        var lossRuns = 0
        for (run in 0 until runs) {
            var total = 0.0
            var peak = 0.0
            var maxDd = 0.0
            for (i in values.indices) {
                total += values[rng.nextInt(values.size)]
                if (total > peak) peak = total
                val dd = peak - total
                if (dd > maxDd) maxDd = dd
            }
            totals[run] = total
            maxDds[run] = maxDd
            if (total < 0.0) lossRuns++
        }
        totals.sort()
        maxDds.sort()
        return BootstrapDistribution(runs, values.size, totals, maxDds, lossRuns)
    }

    fun simulate(trades: List<SimulatedTrade>, runs: Int, seed: Long): MonteCarloResult {
        val sample = trades.map { it.rMultiple }.filter { it.isFinite() }
        if (sample.isEmpty() || runs <= 0) {
            return MonteCarloResult(
                runs = 0,
                tradeCount = sample.size,
                seed = seed,
                meanTotalR = null,
                p05TotalR = null,
                p50TotalR = null,
                p95TotalR = null,
                probabilityOfLoss = null,
                medianMaxDrawdownR = null,
                worstMaxDrawdownR = null,
                note = "No out-of-sample trades: Monte Carlo bootstrap was not performed.",
            )
        }
        val cappedRuns = MonteCarloPolicy.cap(runs)
        val dist = bootstrap(sample.toDoubleArray(), cappedRuns, seed)
        return MonteCarloResult(
            runs = cappedRuns,
            tradeCount = sample.size,
            seed = seed,
            meanTotalR = dist.meanTotal,
            p05TotalR = dist.totalAt(0.05),
            p50TotalR = dist.totalAt(0.50),
            p95TotalR = dist.totalAt(0.95),
            probabilityOfLoss = dist.negativeShare,
            medianMaxDrawdownR = dist.maxDrawdownAt(0.50),
            worstMaxDrawdownR = dist.worstMaxDrawdown,
            note = "Bootstrap resampling of out-of-sample trade R multiples with replacement ($cappedRuns runs, seed $seed). Assumes trades are independent; path ordering and regime clustering are not modelled.",
        )
    }

    /**
     * Percent-of-equity view: resamples trade net P&L and reports final return as a
     * percentage of [initialEquity]. R-multiple fields are null in this view.
     * Returns null when there are no trades or [initialEquity] is not positive.
     */
    fun simulateEquityReturns(
        trades: List<SimulatedTrade>,
        initialEquity: Double,
        runs: Int,
        seed: Long,
        minRuns: Int = 1,
        allowExtendedRuns: Boolean = false,
    ): MonteCarloResult? {
        if (trades.isEmpty() || initialEquity <= 0.0) return null
        val cappedRuns = MonteCarloPolicy.cap(runs, minRuns, allowExtendedRuns)
        val dist = bootstrap(DoubleArray(trades.size) { trades[it].netPnl }, cappedRuns, seed)
        fun pct(total: Double): Double = total / initialEquity * 100.0
        return MonteCarloResult(
            runs = cappedRuns,
            tradeCount = trades.size,
            seed = seed,
            meanTotalR = null,
            p05TotalR = null,
            p50TotalR = null,
            p95TotalR = null,
            probabilityOfLoss = dist.negativeShare,
            medianMaxDrawdownR = null,
            worstMaxDrawdownR = null,
            note = "Bootstrap resampling of ${trades.size} trade net P&L values with replacement ($cappedRuns runs, seed $seed), as % of initial equity.",
            initialEquity = initialEquity,
            medianFinalReturnPct = pct(dist.totalAt(0.5)),
            p05FinalReturnPct = pct(dist.totalAt(0.05)),
            p95FinalReturnPct = pct(dist.totalAt(0.95)),
        )
    }
}
