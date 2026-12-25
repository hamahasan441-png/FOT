package com.fot.core.autonomous.execution

import com.fot.core.autonomous.live.LiveMarket
import com.fot.core.autonomous.live.ResearchProbe
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.strategy.builder.StrategyValidator
import com.fot.core.strategy.model.StrategyDefinition
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.autonomous.regime.AdxEmaRegimeModel
import com.fot.core.autonomous.regime.RegimeLabel
import com.fot.core.autonomous.regime.RegimeTransitionMatrix
import com.fot.core.autonomous.regime.RegimeTransitions
import com.fot.core.autonomous.regime.TransitionConditionedEvaluation
import java.security.MessageDigest
import java.util.Locale

@Serializable
data class MarketSeries(
    val symbol: String,
    val timeframe: Timeframe,
    val candles: List<Candle>,
    val feedId: String = "synthetic-demo-fixture",
    val feedLabel: String = "Synthetic demo feed",
    val isSynthetic: Boolean = true,
    val volumeSemantics: String = "Synthetic fixture volume (not market volume)",
    val dataWarnings: List<String> = emptyList(),
    val regimeByIndex: List<String>? = null,
    /**
     * False when the source carried no volume (V5 H01). Candle volumes are then placeholders that
     * volume-based engines must not compute on. Defaults to true for backward compatibility.
     */
    val volumeAvailable: Boolean = true,
    /** Catalog dataset ID when the series came from an imported dataset (V5 H01). */
    val datasetId: String? = null,
    /**
     * V5 R05: `modelId@version` of the model that produced [regimeByIndex]. Null when no labels are
     * supplied (Backtest Lab then classifies with the default model) or when a caller's labels have
     * no recorded model.
     */
    val regimeModel: String? = null,
    /**
     * Longest time between the close of a bar and the moment its source made it available. Zero when
     * bars are known at their close. Backtests add it to the order latency, so no decision uses a
     * bar before it was published.
     */
    val publicationLagMs: Long = 0L,
) {
    val live: LiveMarket get() = LiveMarket(symbol, timeframe.label, datasetId.orEmpty(), isSynthetic)

    /** [publicationLagMs] in whole bars, rounded up. */
    val publicationLagBars: Int get() {
        val barMs = timeframe.minutes * 60_000L
        return if (publicationLagMs <= 0L) 0 else ((publicationLagMs + barMs - 1) / barMs).coerceAtMost(MAX_LAG_BARS).toInt()
    }

    /** [costs] with the publication lag of this series added to the order latency. */
    fun withPublicationLag(costs: ExecutionCosts): ExecutionCosts =
        if (publicationLagBars == 0) costs else costs.copy(latencyBars = costs.latencyBars + publicationLagBars)

    private companion object { const val MAX_LAG_BARS = 1_000_000L }
}

data class BacktestLabRequest(
    val strategy: StrategyDefinition,
    val series: MarketSeries,
    val initialEquity: Double = 100_000.0,
    val costs: ExecutionCosts = ExecutionCosts(),
    val warmUpBars: Int = 50,
    val startIndex: Int = 0,
    val endIndex: Int? = null,
    val riskPerTradePct: Double? = null,
    val positionManagement: PositionManagement = PositionManagement(),
    val generatedAtEpochMs: Long = 0L,
    /** V5 H02: where [series] came from (catalog or seeded synthetic). Null on the legacy path: derived from the series. */
    val provenance: DatasetProvenance? = null,
    /** V5 H02: custom signal model (default: the strategy DSL). Checked for look-ahead by [PointInTimeGuard]. */
    val signalModel: SignalModel? = null,
    /** Shared work for many runs on the same [series]. It never changes a result, so it is not part of the config hash. */
    val workspace: SeriesWorkspace? = null,
    /** The account that trades, and what it must know about hours and exchange rates. */
    val account: AccountTerms? = null,
    val conditions: MarketConditions? = null,
) {
    init { require(workspace == null || workspace.series === series) { "The workspace belongs to another series." } }

    /** What the simulator needs of this request. */
    internal fun kernel(regimes: List<String>? = null) = ExecutionConfig(
        initialEquity = initialEquity, costs = series.withPublicationLag(costs), startIndex = startIndex, endIndex = endIndex, warmUpBars = warmUpBars,
        riskPerTradePct = riskPerTradePct, positionManagement = positionManagement, strategyId = strategy.id, strategyVersion = strategy.version,
        entryRegimeByIndex = regimes, account = account,
    )

    companion object {
        /** A request on a dataset resolved through [DatasetSourceResolver]. */
        fun on(dataset: ResolvedDataset, strategy: StrategyDefinition, generatedAtEpochMs: Long = 0L): BacktestLabRequest =
            BacktestLabRequest(strategy = strategy, series = dataset.series, provenance = dataset.provenance, generatedAtEpochMs = generatedAtEpochMs)
    }
}

@Serializable
data class ReproducibilityRecord(
    val runId: String,
    val configHash: String,
    val dataFingerprint: String,
    val engineVersion: String,
    val strategyId: String,
    val strategyVersion: String,
    val symbol: String,
    val timeframeLabel: String,
    val feedId: String,
    val feedLabel: String,
    val dataIsSynthetic: Boolean,
    val generatedAtEpochMs: Long,
    val lookAheadGuard: Boolean = true,
    val pointInTimeData: Boolean = true,
    val intrabarAssumption: String = SharedExecutionResult.INTRABAR_NOTE,
    // V5 H02 provenance (null in records written before H02).
    val datasetId: String? = null,
    val fingerprintVersion: Int? = null,
    val licence: String? = null,
)

@Serializable
data class BacktestLabReport(
    val runId: String,
    val strategyId: String,
    val strategyVersion: String,
    val symbol: String,
    val timeframeLabel: String,
    val feedLabel: String,
    val dataIsSynthetic: Boolean,
    val status: String,
    val errors: List<String>,
    val metrics: MetricsSnapshot?,
    val trades: List<SimulatedTrade>,
    val equityCurve: List<Double>,
    val annotations: List<BarAnnotation>,
    val scenarioAnalysis: Map<String, ScenarioPerformance>,
    val reproducibility: ReproducibilityRecord?,
    val warnings: List<String>,
    val syntheticResearchOnly: Boolean,
    val lookAheadGuard: Boolean,
    val note: String,
    val barsEvaluated: Int = 0,
    val barsInMarket: Int = 0,
    /** V5 H02: dataset provenance (name, ID, licence, fingerprint). Null in reports written before H02. */
    val provenance: DatasetProvenance? = null,
    /** V5 R05: `modelId@version` behind every regime label in this report; null before R05. */
    val regimeModel: String? = null,
    /** V5 R05: historical regime transition frequencies on this series (not a forecast). */
    val regimeTransitions: RegimeTransitionMatrix? = null,
    /** V5 R05: trades entered just after a regime change versus in a stable regime (minimum-sample rule applied). */
    val transitionConditioned: TransitionConditionedEvaluation? = null,
    /** What the account did to the orders of the rule, or null for a run without one. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val account: AccountUse? = null,
)

@Serializable
data class StrategyComparisonRow(
    val label: String,
    val strategyId: String,
    val strategyVersion: String,
    val status: String,
    val totalReturnPct: Double?,
    val netReturnPct: Double?,
    val maxDrawdownPct: Double?,
    val profitFactor: Double?,
    val expectancyR: Double?,
    val sharpeRatio: Double?,
    val tradeCount: Int,
    val robustnessScore: Double?,
    val runId: String,
)

/**
 * Advanced Backtesting Laboratory built on the shared execution kernel. It adds multi-symbol /
 * multi-timeframe runs, strategy comparison, regime segmentation, bullish/bearish/neutral scenario
 * analysis, chart annotations, reproducible run hashes and exportable reports.
 */
object BacktestLabEngine {
    const val ENGINE_VERSION = SharedExecutionResult.ENGINE_VERSION
    /** V5 R05: tag recorded when a caller supplies regime labels without naming their model. */
    const val UNRECORDED_REGIME_MODEL = "unrecorded"

    const val REPORT_NOTE =
        "Research diagnostic from the shared FOT execution kernel. Not a forecast and not evidence of live performance."

    fun run(request: BacktestLabRequest): BacktestLabReport {
        val strategy = request.strategy
        val series = request.series
        val validation = StrategyValidator.validate(strategy)
        val configHash = hashConfig(request)
        val work = request.workspace
        val dataFingerprint = work?.fingerprint ?: fingerprintSeries(series)
        val provenance = request.provenance ?: DatasetProvenance.fromSeries(series, dataFingerprint)
        val baseRecord = ReproducibilityRecord(
            runId = "lab_${configHash.take(12)}",
            configHash = configHash,
            dataFingerprint = dataFingerprint,
            engineVersion = ENGINE_VERSION,
            strategyId = strategy.id,
            strategyVersion = strategy.version,
            symbol = series.symbol,
            timeframeLabel = series.timeframe.label,
            feedId = series.feedId,
            feedLabel = series.feedLabel,
            dataIsSynthetic = series.isSynthetic,
            generatedAtEpochMs = request.generatedAtEpochMs,
            datasetId = provenance.datasetId,
            fingerprintVersion = provenance.fingerprintVersion,
            licence = provenance.licence,
        )
        if (validation.isNotEmpty()) {
            return failure(request, baseRecord, "INVALID_STRATEGY", validation)
        }
        if (series.timeframe !in strategy.supportedTimeframes) {
            return failure(request, baseRecord, "UNSUPPORTED_TIMEFRAME", listOf("Timeframe ${series.timeframe.label} is not supported by strategy '${strategy.id}'"))
        }
        if (series.candles.isEmpty()) {
            return failure(request, baseRecord, "INSUFFICIENT_DATA", listOf("No candles supplied"))
        }
        // V5 R05: labels come from the caller (with their recorded model) or the default model.
        val suppliedRegimes = series.regimeByIndex?.takeIf { it.size == series.candles.size }
        val regimes = suppliedRegimes ?: work?.regimes ?: AdxEmaRegimeModel.classifyNative(series.candles)
        val regimeModelTag = if (suppliedRegimes != null) series.regimeModel ?: UNRECORDED_REGIME_MODEL else AdxEmaRegimeModel.tag
        val regimeLabels = work?.regimeLabels ?: regimes.map(RegimeLabel::fromId)
        val config = request.kernel(regimes)
        val signals = work?.signals(request)
        signals?.second?.let { return failure(request, baseRecord, ExecutionStatus.LOOK_AHEAD_DETECTED.name, listOf(it.message)) }
        val engine = SharedExecutionEngine(
            strategy = strategy,
            candles = series.candles,
            symbol = series.symbol,
            timeframeLabel = series.timeframe.label,
            config = config,
            timeframe = series.timeframe,
            signals = signals?.first,
            signalModel = if (signals == null) request.signalModel else null,
            atrOf = work?.let { it::atr },
            conditions = request.conditions,
        )
        val result = ResearchProbe.market(series.live) { engine.run() }
        if (result.status != ExecutionStatus.OK) {
            return failure(request, baseRecord, result.status.name, result.errors)
        }
        val metrics = MetricsCalculator.compute(
            initialEquity = request.initialEquity,
            trades = result.trades,
            equityCurve = result.equityCurve,
            barsEvaluated = result.barsEvaluated,
            barsInMarket = result.barsInMarket,
            timeframeMinutes = series.timeframe.minutes,
        )
        val scenarioAnalysis = buildScenarioAnalysis(result.trades)
        val warnings = (series.dataWarnings + result.warnings + buildList {
            if (series.publicationLagBars > 0) add("Publication lag: ${series.publicationLagBars} bar(s) of latency were added because this source publishes bars after their close.")
            if (!series.isSynthetic) add("Non-synthetic historical data supplied by caller; no licensed live market-data provider is configured in this build.")
            if (metrics.sampleSize < 10) add("Small sample: ${metrics.sampleSize} trades. Treat all metrics as inconclusive.")
            if (result.trades.any { it.ambiguousIntrabar }) add("At least one trade had stop and target inside the same bar; stop-first assumption applied and flagged.")
            if (series.volumeSemantics.contains("Synthetic", ignoreCase = true)) add("Volume is synthetic fixture volume, not exchange or broker volume.")
        }).distinct()
        return BacktestLabReport(
            runId = baseRecord.runId,
            strategyId = strategy.id,
            strategyVersion = strategy.version,
            symbol = series.symbol,
            timeframeLabel = series.timeframe.label,
            feedLabel = series.feedLabel,
            dataIsSynthetic = series.isSynthetic,
            status = "OK",
            errors = emptyList(),
            metrics = metrics,
            trades = result.trades,
            equityCurve = result.equityCurve,
            annotations = result.annotations,
            scenarioAnalysis = scenarioAnalysis,
            reproducibility = baseRecord,
            warnings = warnings,
            syntheticResearchOnly = series.isSynthetic,
            lookAheadGuard = true,
            note = REPORT_NOTE,
            barsEvaluated = result.barsEvaluated,
            barsInMarket = result.barsInMarket,
            provenance = provenance,
            regimeModel = regimeModelTag,
            regimeTransitions = work?.regimeTransitions ?: RegimeTransitions.matrix(regimeLabels, regimeModelTag, series.datasetId),
            transitionConditioned = RegimeTransitions.evaluate(result.trades, regimeLabels, regimeModelTag),
            account = result.account,
        )
    }

    /** Compares strategies/variants on the same series and ranks by robustness score (not just win rate). */
    fun compare(variants: List<Pair<String, BacktestLabRequest>>): List<StrategyComparisonRow> =
        variants.map { (label, request) ->
            val report = run(request)
            val metrics = report.metrics
            StrategyComparisonRow(
                label = label,
                strategyId = report.strategyId,
                strategyVersion = report.strategyVersion,
                status = report.status,
                totalReturnPct = metrics?.totalReturnPct,
                netReturnPct = metrics?.netReturnPct,
                maxDrawdownPct = metrics?.maxDrawdownPct,
                profitFactor = metrics?.profitFactor,
                expectancyR = metrics?.expectancyR,
                sharpeRatio = metrics?.sharpeRatio,
                tradeCount = metrics?.tradeCount ?: 0,
                robustnessScore = metrics?.let { RiskAdjustedObjective.score(it) },
                runId = report.runId,
            )
        }

    private fun buildScenarioAnalysis(trades: List<SimulatedTrade>): Map<String, ScenarioPerformance> {
        val descriptions = mapOf(
            "BULLISH" to "Trades entered in a trending-up regime (ADX >= 20, EMA20 > EMA50, close > EMA20).",
            "BEARISH" to "Trades entered in a trending-down regime (ADX >= 20, EMA20 < EMA50, close < EMA20).",
            "NEUTRAL" to "Trades entered in range, transition or unknown regimes.",
        )
        return descriptions.mapValues { (scenario, description) ->
            val list = trades.filter { RegimeClassifier.scenarioFor(it.entryRegime) == scenario }
            val wins = list.count { it.netPnl > 0.0 }
            ScenarioPerformance(
                scenario = scenario,
                description = description,
                tradeCount = list.size,
                netPnl = list.sumOf { it.netPnl },
                winRatePct = if (list.isEmpty()) null else wins.toDouble() / list.size * 100.0,
                avgR = if (list.isEmpty()) null else list.sumOf { it.rMultiple } / list.size,
            )
        }
    }

    private fun failure(request: BacktestLabRequest, record: ReproducibilityRecord, status: String, errors: List<String>): BacktestLabReport =
        BacktestLabReport(
            runId = record.runId,
            strategyId = request.strategy.id,
            strategyVersion = request.strategy.version,
            symbol = request.series.symbol,
            timeframeLabel = request.series.timeframe.label,
            feedLabel = request.series.feedLabel,
            dataIsSynthetic = request.series.isSynthetic,
            status = status,
            errors = errors,
            metrics = null,
            trades = emptyList(),
            equityCurve = if (request.initialEquity > 0.0) listOf(request.initialEquity) else emptyList(),
            annotations = emptyList(),
            scenarioAnalysis = emptyMap(),
            reproducibility = record,
            warnings = listOf("Backtest did not produce usable results: ${errors.joinToString("; ")}"),
            syntheticResearchOnly = request.series.isSynthetic,
            lookAheadGuard = true,
            note = REPORT_NOTE,
            provenance = request.provenance ?: DatasetProvenance.fromSeries(request.series, record.dataFingerprint),
        )

    fun hashConfig(request: BacktestLabRequest): String {
        val json = Json { encodeDefaults = true }
        val strategyJson = json.encodeToString(StrategyDefinition.serializer(), request.strategy)
        val costs = request.costs
        val pm = request.positionManagement
        val canonical = listOf(
            strategyJson,
            request.series.symbol,
            request.series.timeframe.name,
            // Catalog datasets share one feed ID, so the dataset ID is part of the config (absent on the legacy path).
            listOfNotNull(request.series.feedId, request.series.datasetId).joinToString("#"),
            request.initialEquity.toString(),
            request.warmUpBars.toString(),
            request.startIndex.toString(),
            request.endIndex?.toString() ?: "END",
            request.riskPerTradePct?.toString() ?: "STRATEGY",
            listOf(costs.spreadTicks, costs.tickSize, costs.commissionPerUnit, costs.commissionPerTrade, costs.slippagePct, costs.swapPerBar, costs.latencyBars, costs.allowPartialFills, costs.partialFillVolumeThreshold, costs.maxFillFraction).joinToString(","),
            listOf(pm.breakevenAtR, pm.trailingStopAtrMultiple, pm.trailingStopAtrPeriod, pm.partialExitAtR, pm.partialExitFraction, pm.maxBarsInTrade).joinToString(","),
            // Present only when the series is published late, so hashes of every other run are unchanged.
            request.series.publicationLagBars.takeIf { it > 0 }?.let { "publicationLagBars=$it" },
            costs.commissionPct.takeIf { it > 0.0 }?.let { "commissionPct=$it" },
            request.account?.let { "account=" + json.encodeToString(AccountTerms.serializer(), it) },
            request.conditions?.let { "conditions=" + it.id },
        ).filterNotNull().joinToString("|")
        return sha256(canonical)
    }

    /**
     * Dataset fingerprint; delegates to the single v2 algorithm (V5 H01). Pass the timeframe and
     * volume availability when known so the fingerprint covers them. Pre-V5 values remain
     * verifiable through [DatasetFingerprint.matches].
     */
    fun fingerprintCandles(candles: List<Candle>, timeframeMinutes: Int? = null, volumeAvailable: Boolean = true): String =
        DatasetFingerprint.v2(candles, timeframeMinutes, volumeAvailable)

    fun fingerprintSeries(series: MarketSeries): String =
        DatasetFingerprint.v2(series.candles, series.timeframe.minutes, series.volumeAvailable)

    private fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}

/** Risk-adjusted, robustness-oriented ranking objective (does not optimize only win rate or profit). */
object RiskAdjustedObjective {
    const val POLICY_VERSION = "fot-wfo-objective-1.0"

    fun score(metrics: MetricsSnapshot?, minTrades: Int = 1, maxDrawdownConstraintPct: Double? = null): Double? {
        if (metrics == null) return null
        if (metrics.tradeCount < minTrades) return null
        if (maxDrawdownConstraintPct != null && metrics.maxDrawdownPct > maxDrawdownConstraintPct) return null
        val expectancy = metrics.expectancyR ?: return null
        val profitFactor = (metrics.profitFactor ?: 0.0).coerceAtMost(5.0)
        val sharpe = (metrics.sharpeRatio ?: 0.0).coerceIn(-5.0, 5.0)
        val dd = metrics.maxDrawdownPct
        val ddPenalty = 1.0 / (1.0 + dd / 10.0)
        val recovery = (metrics.recoveryFactor ?: 0.0).coerceIn(-5.0, 10.0)
        val sampleConfidence = (metrics.tradeCount / (metrics.tradeCount + 10.0))
        val raw = (expectancy * 35.0) + (profitFactor * 8.0) + (sharpe * 4.0) + (recovery * 3.0) - (dd * 0.05)
        return raw * ddPenalty * (0.5 + 0.5 * sampleConfidence)
    }
}

object BacktestLabExporter {
    private val json = Json { encodeDefaults = true; prettyPrint = true }

    fun toJson(report: BacktestLabReport): String = json.encodeToString(BacktestLabReport.serializer(), report)

    fun toMarkdown(report: BacktestLabReport): String = buildString {
        appendLine("# FOT Backtest Lab Report — ${report.runId}")
        appendLine()
        appendLine("- Strategy: `${report.strategyId}` v${report.strategyVersion}")
        appendLine("- Symbol / timeframe: ${report.symbol} · ${report.timeframeLabel}")
        appendLine("- Feed: ${report.feedLabel} (${if (report.dataIsSynthetic) "SYNTHETIC DEMO" else "CALLER-SUPPLIED DATA"})")
        appendLine("- Status: ${report.status}")
        report.reproducibility?.let {
            appendLine("- Config hash: `${it.configHash}`")
            appendLine("- Data fingerprint: `${it.dataFingerprint}`")
        }
        appendLine("- Look-ahead guard: ${report.lookAheadGuard}; point-in-time data only")
        appendLine()
        appendLine(report.note)
        appendLine()
        if (report.metrics == null) {
            appendLine("Errors: ${report.errors.joinToString("; ")}")
            return@buildString
        }
        val m = report.metrics
        appendLine("## Metrics")
        appendLine()
        appendLine("| Metric | Value |")
        appendLine("|---|---:|")
        fun f(v: Double?, digits: Int = 3): String = v?.let { String.format(Locale.US, "%.${digits}f", it) } ?: "n/a"
        appendLine("| Total return % | ${f(m.totalReturnPct)} |")
        appendLine("| Net return after costs % | ${f(m.netReturnPct)} |")
        appendLine("| Win rate % | ${f(m.winRatePct)} |")
        appendLine("| Loss rate % | ${f(m.lossRatePct)} |")
        appendLine("| Profit factor | ${f(m.profitFactor)} |")
        appendLine("| Expectancy (R) | ${f(m.expectancyR)} |")
        appendLine("| Avg win / avg loss | ${f(m.avgWin)} / ${f(m.avgLoss)} |")
        appendLine("| Max drawdown % | ${f(m.maxDrawdownPct)} |")
        appendLine("| Recovery factor | ${f(m.recoveryFactor)} |")
        appendLine("| Sharpe / Sortino / Calmar | ${f(m.sharpeRatio)} / ${f(m.sortinoRatio)} / ${f(m.calmarRatio)} |")
        appendLine("| Avg MAE R / MFE R | ${f(m.avgMaeR)} / ${f(m.avgMfeR)} |")
        appendLine("| Avg duration bars | ${f(m.avgTradeDurationBars, 1)} |")
        appendLine("| Max consecutive wins / losses | ${m.maxConsecutiveWins} / ${m.maxConsecutiveLosses} |")
        appendLine("| Exposure % / turnover | ${f(m.exposurePct)} / ${f(m.turnover)} |")
        appendLine("| Trades | ${m.tradeCount} |")
        appendLine("| Costs (commission/spread/slippage/swap) | ${f(m.costAttribution.total)} |")
        appendLine()
        appendLine("## Limitations")
        m.limitations.forEach { appendLine("- $it") }
        if (report.warnings.isNotEmpty()) {
            appendLine()
            appendLine("## Warnings")
            report.warnings.forEach { appendLine("- $it") }
        }
    }
}
