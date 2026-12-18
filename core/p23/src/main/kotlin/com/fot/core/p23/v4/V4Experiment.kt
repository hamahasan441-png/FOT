package com.fot.core.p23.v4

import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MetricsSnapshot
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.p23.quant.InstitutionalReplayDataset
import com.fot.core.p23.research.VectorBtAdapter
import com.fot.core.p23.v3.ResearchEvolutionReport

/**
 * Explicit experiment cost model. Missing fields are not defaulted silently in V4 specs.
 * Spec wrapper over the canonical [ExecutionCosts] (V5 R01): [toExecutionCosts] is the only path to a fill.
 */
data class CostModelV4(
    val spreadTicks: Double?,
    val tickSize: Double?,
    val commissionPerUnit: Double?,
    val commissionPerTrade: Double?,
    val slippagePct: Double?,
    val swapPerBar: Double?,
    val latencyBars: Int?,
    val source: String,
) {
    fun toExecutionCosts(): ExecutionCosts? {
        if (!isComplete()) return null
        return ExecutionCosts(
            spreadTicks = spreadTicks!!,
            tickSize = tickSize!!,
            commissionPerUnit = commissionPerUnit!!,
            commissionPerTrade = commissionPerTrade!!,
            slippagePct = slippagePct!!,
            swapPerBar = swapPerBar!!,
            latencyBars = latencyBars!!,
        )
    }

    fun isComplete(): Boolean = spreadTicks != null && tickSize != null && commissionPerUnit != null &&
        commissionPerTrade != null && slippagePct != null && swapPerBar != null && latencyBars != null &&
        listOf(spreadTicks!!, tickSize!!, commissionPerUnit!!, commissionPerTrade!!, slippagePct!!, swapPerBar!!).all { it.isFinite() && it >= 0.0 } &&
        tickSize!! > 0.0 && latencyBars!! >= 0 && source.isNotBlank()

    fun hasNonZeroCost(): Boolean {
        if (!isComplete()) return false
        return (spreadTicks ?: 0.0) > 0.0 || (commissionPerUnit ?: 0.0) > 0.0 ||
            (commissionPerTrade ?: 0.0) > 0.0 || (slippagePct ?: 0.0) > 0.0 || (swapPerBar ?: 0.0) > 0.0
    }
}

data class ExperimentSpecV4(
    val experimentId: String,
    val datasetFingerprint: String,
    val dateRange: String,
    val symbols: List<String>,
    val timeframe: String,
    val strategyVersion: String,
    val parameterSet: Map<String, String>,
    val validationWindow: String,
    val executionModel: String,
    val costModel: CostModelV4,
    val riskLimits: Map<String, Double>,
    val benchmark: String,
    val warmUpBars: Int,
    val trainBars: Int,
    val validationBars: Int,
    val testBars: Int,
    val randomSeed: Long?,
    val monteCarloTrials: Int,
    val sensitivityGrid: List<Double>,
    val objectiveMetric: String,
    val acceptanceCriteria: List<String>,
    val rejectionCriteria: List<String>,
    val reproducibilityHash: String,
)

data class ExperimentSpecValidation(
    val valid: Boolean,
    val missing: List<String>,
    val errors: List<String>,
)

/** V4 experiment metric view. Null values are retained and explained; never fabricated. */
data class V4ExperimentMetrics(
    val netReturnPct: Double?,
    val grossReturnPct: Double?,
    val expectancy: Double?,
    val expectancyR: Double?,
    val profitFactor: Double?,
    val winRatePct: Double?,
    val avgWin: Double?,
    val avgLoss: Double?,
    val maxDrawdownPct: Double?,
    val recoveryFactor: Double?,
    val sharpe: Double?,
    val sortino: Double?,
    val tradeCount: Int?,
    val exposurePct: Double?,
    val avgHoldingPeriodBars: Double?,
    val costContribution: Double?,
    val maxConsecutiveLosses: Int?,
    val returnDistributionTradeR: List<Double>,
    val missingExplanations: Map<String, String>,
) {
    companion object {
        fun fromSnapshot(metrics: MetricsSnapshot?, trades: List<SimulatedTrade>, initialEquity: Double): V4ExperimentMetrics {
            if (metrics == null) {
                val required = listOf(
                    "netReturnPct", "grossReturnPct", "expectancy", "expectancyR", "profitFactor", "winRatePct",
                    "avgWin", "avgLoss", "maxDrawdownPct", "recoveryFactor", "sharpe", "sortino", "tradeCount",
                    "exposurePct", "avgHoldingPeriodBars", "costContribution", "maxConsecutiveLosses", "returnDistribution",
                )
                return V4ExperimentMetrics(
                    null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, emptyList(),
                    required.associateWith { "Backtest returned no metrics (status not OK or insufficient data). Value unavailable, not fabricated." },
                )
            }
            val missing = LinkedHashMap<String, String>()
            fun nullable(value: Double?, name: String, reason: String): Double? {
                if (value == null) missing[name] = reason
                return value
            }
            val grossPct = if (initialEquity > 0.0) metrics.grossProfit / initialEquity * 100.0 else null
            if (grossPct == null) missing["grossReturnPct"] = "initialEquity must be positive."
            val rDist = trades.map { it.rMultiple }
            if (rDist.isEmpty()) missing["returnDistribution"] = "No closed trades; trade return distribution is empty."
            val avgHold = metrics.avgTradeDurationBars
            if (avgHold == null) missing["avgHoldingPeriodBars"] = "No closed trades; holding period undefined."
            return V4ExperimentMetrics(
                netReturnPct = metrics.netReturnPct,
                grossReturnPct = grossPct,
                expectancy = nullable(metrics.expectancy, "expectancy", "No closed trades."),
                expectancyR = nullable(metrics.expectancyR, "expectancyR", "No closed trades."),
                profitFactor = nullable(metrics.profitFactor, "profitFactor", "Undefined when there are no losing trades or zero gross loss."),
                winRatePct = nullable(metrics.winRatePct, "winRatePct", "No closed trades."),
                avgWin = nullable(metrics.avgWin, "avgWin", "No winning trades."),
                avgLoss = nullable(metrics.avgLoss, "avgLoss", "No losing trades."),
                maxDrawdownPct = metrics.maxDrawdownPct,
                recoveryFactor = nullable(metrics.recoveryFactor, "recoveryFactor", "Undefined when max drawdown is zero."),
                sharpe = nullable(metrics.sharpeRatio, "sharpe", "Insufficient equity returns or zero volatility."),
                sortino = nullable(metrics.sortinoRatio, "sortino", "Insufficient downside observations."),
                tradeCount = metrics.tradeCount,
                exposurePct = metrics.exposurePct,
                avgHoldingPeriodBars = avgHold,
                costContribution = metrics.costAttribution.total,
                maxConsecutiveLosses = metrics.maxConsecutiveLosses,
                returnDistributionTradeR = rDist,
                missingExplanations = missing,
            )
        }
    }
}

data class ExperimentIntelligenceResult(
    val experimentId: String,
    val validation: ExperimentSpecValidation,
    val metrics: V4ExperimentMetrics?,
    val existingReport: ResearchEvolutionReport?,
    val reproductionInstructions: String,
    val limitations: List<String>,
    val autoPromotionApplied: Boolean = false,
)

/**
 * Experiment intelligence wrapper over the existing ResearchEvolution/InstitutionalBacktester
 * kernel. It validates pre-registered specs before results are wrapped; it does not run a second
 * backtest kernel and never fabricates missing metrics.
 */
object V4ExperimentIntelligence {
    const val ENGINE_VERSION = "FOT-V4-experiment-intelligence/1"

    fun validate(dataset: InstitutionalReplayDataset, spec: ExperimentSpecV4, requireMatchingFingerprint: Boolean = true): ExperimentSpecValidation {
        val missing = ArrayList<String>()
        val errors = ArrayList<String>()
        val clock = dataset.series.candles.lastOrNull()?.openTimeEpochMs
        if (spec.experimentId.isBlank()) missing.add("experimentId")
        if (spec.datasetFingerprint.isBlank()) missing.add("datasetFingerprint")
        if (spec.dateRange.isBlank()) missing.add("dateRange")
        if (spec.symbols.isEmpty() || spec.symbols.any { it.isBlank() }) missing.add("symbols")
        if (spec.timeframe.isBlank()) missing.add("timeframe")
        if (spec.strategyVersion.isBlank()) missing.add("strategyVersion")
        if (spec.parameterSet.isEmpty()) missing.add("parameterSet")
        if (spec.validationWindow.isBlank()) missing.add("validationWindow")
        if (spec.executionModel.isBlank()) missing.add("executionModel")
        if (spec.costModel.source.isBlank()) missing.add("costModel.source")
        if (!spec.costModel.isComplete()) missing.add("costModel components (spread/commission/slippage/swap/tickSize/latency)")
        if (spec.riskLimits.isEmpty()) missing.add("riskLimits")
        if (spec.benchmark.isBlank()) missing.add("benchmark")
        if (spec.objectiveMetric.isBlank()) missing.add("objectiveMetric")
        if (spec.acceptanceCriteria.isEmpty() || spec.acceptanceCriteria.any { it.isBlank() }) missing.add("acceptanceCriteria")
        if (spec.rejectionCriteria.isEmpty() || spec.rejectionCriteria.any { it.isBlank() }) missing.add("rejectionCriteria")
        if (spec.reproducibilityHash.isBlank()) missing.add("reproducibilityHash")
        if (spec.warmUpBars < 0) errors.add("warmUpBars must be >= 0.")
        if (spec.trainBars <= 0 || spec.validationBars <= 0 || spec.testBars <= 0) errors.add("train/validation/test windows must be positive and non-overlapping.")
        if (spec.monteCarloTrials > 0 && spec.randomSeed == null) missing.add("randomSeed (required for Monte Carlo trials)")
        if (spec.monteCarloTrials !in 0..20_000) errors.add("monteCarloTrials must be within 0..20000.")
        if (spec.sensitivityGrid.any { !it.isFinite() || it <= 0.0 || it >= 100.0 }) errors.add("sensitivityGrid values must lie in (0,100) percent.")
        if (dataset.series.candles.isEmpty()) errors.add("Dataset has no candles.")
        if (clock == null) missing.add("dataset date range")
        if (spec.symbols.isNotEmpty() && spec.symbols.none { it.equals(dataset.symbol, ignoreCase = true) }) errors.add("Experiment symbols ${spec.symbols} do not include dataset symbol ${dataset.symbol}.")
        if (spec.timeframe.isNotBlank() && !spec.timeframe.equals(dataset.timeframe.label, ignoreCase = true)) errors.add("Experiment timeframe '${spec.timeframe}' does not match dataset '${dataset.timeframe.label}'.")
        val actualFingerprint = VectorBtAdapter.datasetFingerprint(dataset.series.candles, dataset.timeframe.minutes)
        if (requireMatchingFingerprint && spec.datasetFingerprint.isNotBlank() &&
            !DatasetFingerprint.matches(spec.datasetFingerprint, dataset.series.candles, dataset.timeframe.minutes)
        ) {
            errors.add("Dataset fingerprint mismatch: spec=${spec.datasetFingerprint.take(16)} actual=${actualFingerprint.take(16)}. Reproducibility requires the exact dataset.")
        }
        if (spec.costModel.isComplete() && !spec.costModel.hasNonZeroCost()) {
            errors.add("Cost model is explicit but all costs are zero; realistic-cost validation cannot pass.")
        }
        val riskDd = spec.riskLimits["maxDrawdownPct"]
        if (riskDd != null && (!riskDd.isFinite() || riskDd <= 0.0)) errors.add("riskLimits.maxDrawdownPct must be finite and positive.")
        val riskTrade = spec.riskLimits["maxRiskPerTradePct"]
        if (riskTrade != null && (!riskTrade.isFinite() || riskTrade <= 0.0 || riskTrade > 100.0)) errors.add("riskLimits.maxRiskPerTradePct must lie in (0,100].")
        return ExperimentSpecValidation(valid = missing.isEmpty() && errors.isEmpty(), missing = missing.distinct(), errors = errors.distinct())
    }

    /**
     * Wraps an already executed existing ResearchEvolutionReport. The caller runs
     * [ResearchEvolution.run] (existing kernel) and supplies the report here for validation,
     * metric normalisation, missing-metric explanations and reproducibility metadata.
     */
    fun wrapExisting(
        dataset: InstitutionalReplayDataset,
        spec: ExperimentSpecV4,
        report: ResearchEvolutionReport,
        initialEquity: Double = 100_000.0,
    ): ExperimentIntelligenceResult {
        val validation = validate(dataset, spec)
        val base = report.baseBacktest
        val metrics = V4ExperimentMetrics.fromSnapshot(base.metrics, base.trades, initialEquity)
        val limitations = buildList {
            addAll(base.limitations)
            addAll(base.warnings)
            add("All results come from " + (if (dataset.isSynthetic) "SYNTHETIC fixture data (mechanics only)" else "supplied non-synthetic historical data (still research-only)") + ".")
            add("V4 experiment intelligence wraps the existing ResearchEvolution/InstitutionalBacktester/SharedExecutionEngine kernel; no second kernel.")
            add("Costs are explicit model assumptions, not broker fills. Missing metrics are null with explanations.")
        }.distinct()
        return ExperimentIntelligenceResult(
            experimentId = spec.experimentId.ifBlank { report.manifest.experimentId },
            validation = validation,
            metrics = metrics,
            existingReport = report,
            reproductionInstructions = "Rerun existing ResearchEvolution.run on dataset fingerprint ${spec.datasetFingerprint} with variant=${report.variant.name}, costs=${spec.costModel}, seed=${spec.randomSeed}, trials=${spec.monteCarloTrials}, grid=${spec.sensitivityGrid}. Reproduction manifest=${report.manifest.reproducibilityHash}.",
            limitations = limitations,
            autoPromotionApplied = false,
        )
    }

    fun executionCostsOrNull(spec: ExperimentSpecV4): ExecutionCosts? = spec.costModel.toExecutionCosts()
}
