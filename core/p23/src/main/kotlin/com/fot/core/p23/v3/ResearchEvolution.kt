package com.fot.core.p23.v3

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MonteCarloEngine
import com.fot.core.autonomous.execution.MonteCarloPolicy
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.p23.quant.BacktestVariant
import com.fot.core.p23.quant.InstitutionalBacktestReport
import com.fot.core.p23.quant.InstitutionalBacktester
import com.fot.core.p23.quant.InstitutionalReplayDataset
import com.fot.core.p23.quant.InstitutionalSignalCache
import com.fot.core.p23.quant.InstitutionalWalkForwardReport
import com.fot.core.p23.quant.QuantProvenance
import com.fot.core.p23.quant.SessionCalendar
import java.util.Locale
import kotlin.math.sqrt

enum class ResearchVerdict { PASS, FAIL, INCONCLUSIVE, BLOCKED, INSUFFICIENT_DATA }

data class MonteCarloResult(
    val trials: Int,
    val seed: Long,
    val tradeCount: Int,
    val medianFinalReturnPct: Double?,
    val p05FinalReturnPct: Double?,
    val p95FinalReturnPct: Double?,
    /** Frequency of negative resampled outcomes in this historical sample; NOT a forecast probability. */
    val negativeReturnSampleFraction: Double?,
    val verdict: ResearchVerdict,
    val note: String,
)

data class SensitivityPoint(
    val valueAreaPct: Double,
    val tradeCount: Int,
    val netReturnPct: Double?,
    val maxDrawdownPct: Double?,
    val status: String,
)

data class SegmentPerformance(
    val label: String,
    val tradeCount: Int,
    val netPnl: Double,
    val winRatePct: Double?,
    val avgR: Double?,
)

data class ExperimentManifest(
    val schemaVersion: Int = 1,
    val experimentId: String,
    val engineVersion: String,
    val createdAtMs: Long,
    val symbol: String,
    val timeframe: String,
    val market: String,
    val sessionId: String,
    val isSynthetic: Boolean,
    val provenance: QuantProvenance?,
    val templateId: String?,
    val dataFingerprint: String,
    val configHash: String,
    val variant: String,
    val costs: Map<String, Double>,
    val initialEquity: Double,
    val MonteCarloTrials: Int,
    val MonteCarloSeed: Long,
    val sensitivityGrid: List<Double>,
    val pointInTime: Boolean = true,
    val lookAheadGuard: Boolean = true,
    val walkForwardIncluded: Boolean,
    val reproducibilityHash: String,
    val limitations: List<String>,
)

data class ResearchEvolutionReport(
    val manifest: ExperimentManifest,
    val variant: BacktestVariant,
    val baseBacktest: InstitutionalBacktestReport,
    val walkForward: InstitutionalWalkForwardReport?,
    val monteCarlo: MonteCarloResult,
    val sensitivity: List<SensitivityPoint>,
    val regimeSegments: List<SegmentPerformance>,
    val sessionSegments: List<SegmentPerformance>,
    val verdict: ResearchVerdict,
    val verdictReasons: List<String>,
    val autoPromotionApplied: Boolean = false,
    val note: String = "Research diagnostics only. No automatic strategy promotion. Synthetic profitability is not evidence of market edge.",
)

/**
 * V3 research evolution layered on the existing InstitutionalBacktester/SharedExecutionEngine.
 * No second backtest kernel is created: all trade simulation runs through InstitutionalBacktester.
 */
object ResearchEvolution {
    const val VERSION = "FOT-V3-research-evolution/1"

    fun run(
        dataset: InstitutionalReplayDataset,
        variant: BacktestVariant = BacktestVariant.G_ADAPTIVE_FULL,
        costs: ExecutionCosts = ExecutionCosts(),
        initialEquity: Double = 100_000.0,
        templateId: String? = null,
        includeWalkForward: Boolean = false,
        wfTrainBars: Int = 60,
        wfTestBars: Int = 20,
        wfGrid: List<Double> = listOf(70.0),
        monteCarloTrials: Int = 200,
        monteCarloSeed: Long = 42L,
        allowExtendedMonteCarloRuns: Boolean = false,
        sensitivityGrid: List<Double> = listOf(66.0, 70.0, 74.0),
        createdAtMs: Long = System.currentTimeMillis(),
    ): ResearchEvolutionReport {
        val cache = InstitutionalSignalCache(dataset)
        val base = InstitutionalBacktester.runVariant(dataset, variant, costs = costs, initialEquity = initialEquity, cache = cache)
        val wf = if (includeWalkForward) {
            InstitutionalBacktester.runWalkForward(
                dataset, variant, costs = costs, initialEquity = initialEquity,
                trainBars = wfTrainBars.coerceAtLeast(10), testBars = wfTestBars.coerceAtLeast(5),
                valueAreaGrid = wfGrid.filter { it > 0.0 && it < 100.0 }.ifEmpty { listOf(70.0) }, cache = cache,
            )
        } else null

        val mc = monteCarlo(base.trades, initialEquity, monteCarloTrials, monteCarloSeed, dataset.isSynthetic, allowExtendedMonteCarloRuns)

        val grid = sensitivityGrid.filter { it > 0.0 && it < 100.0 }.take(6)
        val sensitivity = grid.map { ta ->
            val p = dataset.profileConfig.copy(valueAreaPct = ta)
            val rep = InstitutionalBacktester.runVariant(dataset, variant, costs = costs, initialEquity = initialEquity, profileConfigOverride = p, cache = cache)
            SensitivityPoint(ta, rep.metrics?.sampleSize ?: 0, rep.metrics?.netReturnPct, rep.metrics?.maxDrawdownPct, rep.status)
        }

        val regimes = segment(base.trades) { it.entryRegime.ifBlank { "UNKNOWN" } }
        val sessions = segment(base.trades) { t ->
            SessionCalendar.windowAt(dataset.sessionDefinition, t.entryTimeMs)?.sessionName ?: "OUTSIDE_SESSION"
        }

        val (verdict, reasons) = verdictFor(base, wf, mc, dataset)
        val costsMap = linkedMapOf(
            "spreadTicks" to costs.spreadTicks,
            "tickSize" to costs.tickSize,
            "commissionPerUnit" to costs.commissionPerUnit,
            "commissionPerTrade" to costs.commissionPerTrade,
            "slippagePct" to costs.slippagePct,
            "swapPerBar" to costs.swapPerBar,
            "latencyBars" to costs.latencyBars.toDouble(),
        )
        if (costs.commissionPct > 0.0) costsMap["commissionPct"] = costs.commissionPct
        val signature = listOf(
            VERSION, variant.name, dataset.symbol, dataset.marketType.name, dataset.timeframe.label,
            dataset.sessionDefinition.id, dataset.isSynthetic.toString(), base.configHash, base.dataFingerprint,
            templateId.orEmpty(), costsMap.toString(), initialEquity.toString(), monteCarloTrials.toString(),
            monteCarloSeed.toString(), grid.toString(), (wf != null).toString(),
        ).joinToString("|")
        val hash = V3Hash.sha256(signature)
        val manifest = ExperimentManifest(
            experimentId = "v3-exp-${hash.take(12)}",
            engineVersion = "$VERSION + ${InstitutionalBacktester.ENGINE_VERSION}",
            createdAtMs = createdAtMs,
            symbol = dataset.symbol,
            timeframe = dataset.timeframe.label,
            market = dataset.marketType.name,
            sessionId = dataset.sessionDefinition.id,
            isSynthetic = dataset.isSynthetic,
            provenance = dataset.quantBars.firstOrNull()?.provenance,
            templateId = templateId,
            dataFingerprint = base.dataFingerprint,
            configHash = base.configHash,
            variant = variant.name,
            costs = costsMap,
            initialEquity = initialEquity,
            MonteCarloTrials = monteCarloTrials,
            MonteCarloSeed = monteCarloSeed,
            sensitivityGrid = grid,
            walkForwardIncluded = wf != null,
            reproducibilityHash = hash,
            limitations = (base.limitations + base.warnings).distinct(),
        )
        return ResearchEvolutionReport(
            manifest = manifest,
            variant = variant,
            baseBacktest = base,
            walkForward = wf,
            monteCarlo = mc,
            sensitivity = sensitivity,
            regimeSegments = regimes,
            sessionSegments = sessions,
            verdict = verdict,
            verdictReasons = reasons,
        )
    }

    /**
     * Percent-of-equity Monte Carlo for the V3/V4 research report. Delegates to the single
     * canonical [MonteCarloEngine] (V5 R01); this function only maps the canonical result and
     * applies the V3 verdict rules. Trials are capped by [MonteCarloPolicy]: minimum 10, maximum
     * [MonteCarloPolicy.DEFAULT_MAX_RUNS] unless [allowExtendedRuns] opts in to
     * [MonteCarloPolicy.EXTENDED_MAX_RUNS].
     */
    fun monteCarlo(
        trades: List<SimulatedTrade>,
        initialEquity: Double,
        trials: Int,
        seed: Long,
        isSynthetic: Boolean,
        allowExtendedRuns: Boolean = false,
    ): MonteCarloResult {
        val safeTrials = MonteCarloPolicy.cap(trials, minRuns = 10, allowExtended = allowExtendedRuns)
        val canonical = MonteCarloEngine.simulateEquityReturns(trades, initialEquity, safeTrials, seed, minRuns = 10, allowExtendedRuns = allowExtendedRuns)
            ?: return MonteCarloResult(
                safeTrials, seed, trades.size, null, null, null, null, ResearchVerdict.INSUFFICIENT_DATA,
"No closed simulated trades: Monte Carlo cannot be computed (INSUFFICIENT_DATA). No outcome distribution is fabricated; any resampled fraction is a historical sample statistic, not a forecast probability.",
            )
        val p05 = canonical.p05FinalReturnPct ?: Double.NaN
        val insufficient = trades.size < 10
        val verdict = when {
            insufficient -> ResearchVerdict.INSUFFICIENT_DATA
            isSynthetic -> ResearchVerdict.INCONCLUSIVE
            p05 > 0.0 -> ResearchVerdict.PASS
            else -> ResearchVerdict.FAIL
        }
        val note = buildString {
            append("Bootstrap resampling of ${trades.size} closed simulated trades with replacement ($safeTrials trials, seed=$seed). ")
            append("Negative-outcome fraction is a historical sample statistic, not a forecast probability. ")
            append(if (isSynthetic) "Synthetic fixture trades: INCONCLUSIVE; cannot establish edge." else "Non-synthetic supplied data only; still not live-performance proof.")
        }
        return MonteCarloResult(
            trials = safeTrials,
            seed = seed,
            tradeCount = trades.size,
            medianFinalReturnPct = if (insufficient) null else canonical.medianFinalReturnPct,
            p05FinalReturnPct = if (insufficient) null else canonical.p05FinalReturnPct,
            p95FinalReturnPct = if (insufficient) null else canonical.p95FinalReturnPct,
            negativeReturnSampleFraction = if (insufficient) null else canonical.probabilityOfLoss,
            verdict = verdict,
            note = note,
        )
    }

    private fun segment(trades: List<SimulatedTrade>, key: (SimulatedTrade) -> String): List<SegmentPerformance> {
        if (trades.isEmpty()) return emptyList()
        return trades.groupBy(key).map { (label, list) ->
            val wins = list.count { it.netPnl > 0.0 }
            SegmentPerformance(
                label = label,
                tradeCount = list.size,
                netPnl = list.sumOf { it.netPnl },
                winRatePct = if (list.isEmpty()) null else wins.toDouble() / list.size * 100.0,
                avgR = if (list.isEmpty()) null else list.sumOf { it.rMultiple } / list.size,
            )
        }.sortedByDescending { it.tradeCount }
    }

    private fun verdictFor(
        base: InstitutionalBacktestReport,
        wf: InstitutionalWalkForwardReport?,
        mc: MonteCarloResult,
        dataset: InstitutionalReplayDataset,
    ): Pair<ResearchVerdict, List<String>> {
        val reasons = ArrayList<String>()
        if (base.status != "OK" || base.metrics == null) {
            reasons.add("Base backtest status=${base.status}; errors=${base.errors.joinToString("; ").ifBlank { "none" }}.")
            if (base.errors.any { it.contains("unsupported", true) || it.contains("blocked", true) }) {
                return ResearchVerdict.BLOCKED to reasons
            }
            return ResearchVerdict.INSUFFICIENT_DATA to reasons
        }
        val sample = base.metrics.sampleSize
        reasons.add("Base ${base.variant.name}: trades=$sample, netReturn=${"%.3f".format(Locale.ROOT, base.metrics.netReturnPct ?: 0.0)}%, maxDrawdown=${"%.3f".format(Locale.ROOT, base.metrics.maxDrawdownPct ?: 0.0)}%, costs=${"%.2f".format(Locale.ROOT, base.metrics.costAttribution.total)}.")
        if (dataset.isSynthetic) {
            reasons.add("Dataset is synthetic fixture data: research mechanics only. A profitable synthetic path is not proof of market edge (INCONCLUSIVE).")
            return ResearchVerdict.INCONCLUSIVE to reasons
        }
        if (sample < 10) {
            reasons.add("Sample size $sample < 10 trades: INSUFFICIENT_DATA.")
            return ResearchVerdict.INSUFFICIENT_DATA to reasons
        }
        if (wf == null) {
            reasons.add("No out-of-sample walk-forward evidence supplied: INCONCLUSIVE; in-sample profit alone cannot support PASS.")
            return ResearchVerdict.INCONCLUSIVE to reasons
        }
        reasons.add("Walk-forward verdict=${wf.verdict}, OOS trades=${wf.totalTestTrades}, OOS compounded=${wf.compoundedTestReturnPct?.let { "%.3f".format(Locale.ROOT, it) + "%" } ?: "N/A"}, pointInTimeOos=${wf.pointInTimeOos}.")
        if (wf.totalTestTrades < 10 || wf.verdict == "INCONCLUSIVE") {
            reasons.add("OOS evidence insufficient (<10 trades or INCONCLUSIVE): INCONCLUSIVE.")
            return ResearchVerdict.INCONCLUSIVE to reasons
        }
        if (wf.verdict == "REJECTED_OOS") {
            reasons.add("Out-of-sample walk-forward rejected the candidate on supplied data: FAIL.")
            return ResearchVerdict.FAIL to reasons
        }
        if (wf.verdict == "RESEARCH_SUPPORTED_OOS" && (base.metrics.netReturnPct ?: 0.0) > 0.0) {
            reasons.add("Non-synthetic supplied data passed base + OOS checks with explicit costs. PASS is research-only on this dataset; no automatic promotion and no live-performance claim.")
            return ResearchVerdict.PASS to reasons
        }
        reasons.add("OOS verdict=${wf.verdict} with base netReturn=${base.metrics.netReturnPct}: not sufficient for PASS (INCONCLUSIVE).")
        return ResearchVerdict.INCONCLUSIVE to reasons
    }
}
