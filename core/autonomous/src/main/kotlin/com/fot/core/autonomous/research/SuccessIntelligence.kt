package com.fot.core.autonomous.research

import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Candle
import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.max

@Serializable
data class SuccessPatternFinding(
    val id: String,
    val tradeId: String?,
    val experimentId: String?,
    val category: String,
    val title: String,
    val observedEvent: String,
    val supportingEvidence: List<String>,
    val counterEvidence: List<String>,
    val sampleSize: Int,
    val confidence: Double,
    val confidenceLabel: String,
    val repeatabilityNote: String,
    val statisticalMeaningfulness: String,
    val robustnessNote: String,
    val alternativeExplanations: List<String>,
    val reproducibleTest: String,
    val proposedFollowUp: String,
    val validationStatus: String,
    val causationNotice: String = "Association observed in past simulated outcomes only; not proof of causation.",
)

@Serializable
data class SuccessAnalysisReport(
    val analysisId: String,
    val scope: String,
    val tradeId: String?,
    val experimentId: String?,
    val symbol: String,
    val timeframeLabel: String,
    val tradesAnalyzed: Int,
    val winningTradesAnalyzed: Int,
    val findings: List<SuccessPatternFinding>,
    val summary: String,
    val caveats: List<String>,
    val generatedAtEpochMs: Long,
    val syntheticResearchOnly: Boolean = true,
    val methodNote: String = METHOD_NOTE,
) {
    companion object {
        const val METHOD_NOTE = "Success Intelligence applies the same evidence rules to winners as Failure Intelligence applies to losers. A winning trade never proves that a strategy is good; repeatability, statistical meaning and unseen-data robustness must be established separately."
    }
}

data class SuccessContext(
    val symbol: String,
    val timeframeLabel: String,
    val candles: List<Candle> = emptyList(),
    val experimentId: String? = null,
    val hypothesisId: String? = null,
    val templateId: String? = null,
    val comparisonTradesByLabel: Map<String, List<SimulatedTrade>> = emptyMap(),
    val baselineTrades: List<SimulatedTrade>? = null,
    val walkForwardVerdict: String? = null,
    val oosTestWindows: Int? = null,
    val generatedAtEpochMs: Long = 0L,
    val syntheticResearchOnly: Boolean = true,
)

/**
 * Success Intelligence analyses winning trades with the same rigor as losing trades and labels
 * every output as an unvalidated pattern unless independent out-of-sample confirmation exists.
 */
object SuccessIntelligence {
    const val WIN_DOES_NOT_PROVE_EDGE = "A winning trade or winning sample does not prove that a strategy has an edge."

    fun analyzeTrades(trades: List<SimulatedTrade>, context: SuccessContext): SuccessAnalysisReport {
        val wins = trades.filter { it.netPnl > 0.0 }
        val findings = ArrayList<SuccessPatternFinding>()
        val sampleSize = trades.size
        val validationStatus = if (context.walkForwardVerdict.equals("RESEARCH_SUPPORTED", ignoreCase = true)) {
            "OOS_RESEARCH_SUPPORTED_REQUIRES_TARGETED_CONFIRMATION"
        } else {
            "UNVALIDATED_HYPOTHESIS"
        }
        val robustness = "Winning trades alone do not establish robustness across unseen data; walk-forward/OOS status: ${context.walkForwardVerdict ?: "not supplied"} (OOS test windows: ${context.oosTestWindows ?: "n/a"})."
        val statistical = if (sampleSize >= 30) "Sample n=$sampleSize is moderate but no significance test or confidence interval was computed." else "Small sample (n=$sampleSize); not statistically meaningful. Treat as a hypothesis only."
        val reproBase = "Re-run experiment ${context.experimentId ?: "n/a"} (${context.hypothesisId ?: "no hypothesis id"}) and inspect the winning trades in ReplayStrategySession with the same config hash; test the named condition as a new pre-registered hypothesis."
        fun add(
            category: String,
            title: String,
            observed: String,
            support: List<String>,
            counter: List<String>,
            n: Int,
            confidence: Double,
            alternatives: List<String>,
            followUp: String,
        ) {
            findings.add(
                SuccessPatternFinding(
                    id = "succ_${context.experimentId ?: "sample"}_${category}_${findings.size + 1}",
                    tradeId = null,
                    experimentId = context.experimentId,
                    category = category,
                    title = title,
                    observedEvent = observed,
                    supportingEvidence = support.ifEmpty { listOf("Observed in winning simulated trades.") },
                    counterEvidence = counter.ifEmpty { listOf("No counter-evidence supplied; absence is not confirmation.") },
                    sampleSize = n,
                    confidence = confidence.coerceIn(0.0, 1.0),
                    confidenceLabel = if (confidence >= 0.75) "HIGH" else if (confidence >= 0.5) "MODERATE" else "LOW",
                    repeatabilityNote = "Repeated in $n winning trade(s) out of ${wins.size} winners / $sampleSize supplied trades in this sample; repeatability in other samples is NOT established.",
                    statisticalMeaningfulness = statistical,
                    robustnessNote = robustness,
                    alternativeExplanations = alternatives.ifEmpty { listOf("Outcome noise or an unmeasured market condition may explain the winners.") },
                    reproducibleTest = reproBase,
                    proposedFollowUp = followUp,
                    validationStatus = validationStatus,
                ),
            )
        }

        if (wins.isNotEmpty()) {
            // 1. Favorable market regime.
            val byRegime = trades.groupBy { it.entryRegime }
            val bestRegime = byRegime.entries
                .filter { (_, list) -> list.count { it.netPnl > 0.0 } >= 2 && list.size >= 2 }
                .filter { (_, list) -> list.count { it.netPnl > 0.0 }.toDouble() / list.size >= 0.6 && list.sumOf { it.rMultiple } > 0.0 }
                .maxByOrNull { (_, list) -> list.sumOf { it.rMultiple } / list.size }
            if (bestRegime != null) {
                val (regime, list) = bestRegime
                val regimeWins = list.count { it.netPnl > 0.0 }
                val avgR = list.sumOf { it.rMultiple } / list.size
                add(
                    "FAVORABLE_REGIME",
                    "Winning trades concentrated in regime: $regime",
                    "$regimeWins of ${list.size} trades in regime '$regime' were winners (avg ${fmt(avgR)}R, total ${fmt(list.sumOf { it.rMultiple })}R).",
                    listOf("regime=$regime", "trades=${list.size}", "wins=$regimeWins", "winRate=${fmt(regimeWins.toDouble() / list.size * 100.0)}%", "avgR=${fmt(avgR)}", "totalR=${fmt(list.sumOf { it.rMultiple })}"),
                    listOf("Regime may simply contain the most trades; other regimes have small samples.", "Causal ADX/EMA regime labels can lag turning points."),
                    regimeWins,
                    0.48,
                    listOf("The winning trades may have been selected after seeing outcomes; regime classification is a rule-based proxy."),
                    "Pre-register a regime-filter hypothesis and evaluate it on walk-forward OOS data with enough trades per regime.",
                )
            }

            // 2. High-quality entry pattern (low adverse excursion with strong follow-through).
            val cleanWins = wins.filter { (it.mfeR ?: 0.0) >= 1.5 && it.rMultiple >= 1.0 && (it.maeR ?: -99.0) >= -0.4 }
            if (cleanWins.size >= 2) {
                add(
                    "ENTRY_PATTERN",
                    "Clean entry pattern: limited adverse excursion with >= 1.5R follow-through",
                    "${cleanWins.size} winning trades reached >= 1.5R favourable excursion with MAE no worse than -0.4R and realized >= 1.0R.",
                    listOf("count=${cleanWins.size}", "avgMfeR=${fmt(cleanWins.mapNotNull { it.mfeR }.average())}", "avgMaeR=${fmt(cleanWins.mapNotNull { it.maeR }.average())}", "avgRealizedR=${fmt(cleanWins.map { it.rMultiple }.average())}"),
                    listOf("MFE/MAE come from OHLC extremes, not tick paths; closeness to entry may be an artifact of bar resolution.", "Condition was examined after knowing the winners (post-hoc)."),
                    cleanWins.size,
                    0.45,
                    listOf("The entry rule may not distinguish these trades ex ante; low MAE could be luck."),
                    "Define an ex-ante entry-quality filter (for example distance from EMA20 or RSI condition) and test it as a new frozen hypothesis on OOS folds.",
                )
            }

            // 3. Follow-through confirmation after entry.
            val followThrough = wins.filter { (it.mfeR ?: 0.0) >= 1.0 && it.exitReason != "STOP_LOSS" && it.rMultiple >= 1.0 }
            if (followThrough.size >= 2) {
                add(
                    "CONFIRMATION",
                    "Winning trades showed post-entry follow-through",
                    "${followThrough.size} winning trades reached at least 1.0R favourable excursion without a stop-out and closed at >= 1.0R.",
                    listOf("count=${followThrough.size}", "avgMfeR=${fmt(followThrough.mapNotNull { it.mfeR }.average())}", "exitReasons=${followThrough.groupingBy { it.exitReason }.eachCount()}", "partialExited=${followThrough.count { it.partialExited }}"),
                    listOf("This is post-entry follow-through, not proof of a pre-entry confirmation signal.", "Exit reason labels come from the execution simulation."),
                    followThrough.size,
                    0.42,
                    listOf("Follow-through can occur after any entry in a trending window."),
                    "Test a pre-entry confirmation rule (volume/volatility/structure proxy) as a separate hypothesis; do not add rules after seeing results.",
                )
            }

            // 4. Useful filters (only when a baseline sample is supplied).
            val baseline = context.baselineTrades
            if (baseline != null && baseline.size >= 2 && sampleSize >= 2) {
                val currentAvgR = trades.sumOf { it.rMultiple } / trades.size
                val baseAvgR = baseline.sumOf { it.rMultiple } / baseline.size
                if (currentAvgR > baseAvgR + 0.05) {
                    add(
                        "FILTER",
                        "Candidate/filter sample had higher average R than baseline sample",
                        "Current sample avgR=${fmt(currentAvgR)} across ${trades.size} trades vs baseline avgR=${fmt(baseAvgR)} across ${baseline.size} trades.",
                        listOf("currentTrades=${trades.size}", "currentAvgR=${fmt(currentAvgR)}", "baselineTrades=${baseline.size}", "baselineAvgR=${fmt(baseAvgR)}", "differenceR=${fmt(currentAvgR - baseAvgR)}"),
                        listOf("Samples may cover different trades/windows; not a matched comparison.", "Baseline may include losing trades in regimes where the filter blocks everything."),
                        0,
                        0.45,
                        listOf("Filter could have blocked both losses and winners; OOS test is required."),
                        "Run a matched walk-forward comparison with baseline and candidate on identical folds; keep the hypothesis frozen.",
                    )
                }
            }

            // 5. Effective exit logic (captured most of favourable excursion).
            val captured = wins.filter { (it.mfeR ?: 0.0) >= 1.0 && it.rMultiple >= 0.7 * (it.mfeR ?: 0.0) }
            if (captured.size >= 2) {
                add(
                    "EXIT_LOGIC",
                    "Exit logic captured most of the favourable excursion in winning trades",
                    "${captured.size} winners realized >= 70% of their OHLC MFE (>= 1.0R).",
                    listOf("count=${captured.size}", "avgMfeR=${fmt(captured.mapNotNull { it.mfeR }.average())}", "avgRealizedR=${fmt(captured.map { it.rMultiple }.average())}", "partialExited=${captured.count { it.partialExited }}", "exitReasons=${captured.groupingBy { it.exitReason }.eachCount()}"),
                    listOf("MFE is an OHLC approximation and may be unreachable at a real exit price.", "Winners only: the same exit logic may cut losers poorly or give back open profit."),
                    captured.size,
                    0.4,
                    listOf("High capture ratio in winners can result from target placement rather than superior management."),
                    "Test exit-management alternatives (target multiple, partial exit, trailing) in a controlled experiment and compare net expectancy OOS.",
                )
            }

            // 6. Favorable volatility regime at the close of the signal bar. The range of the fill bar holds a part of the result.
            if (context.candles.size >= 40) {
                val atr = IndicatorRegistry.compute("atr", IndicatorInput(context.candles, mapOf("period" to 14.0)))?.output("atr") ?: emptyList()
                fun stateFor(signalIndex: Int): String? {
                    val a = atr.getOrNull(signalIndex)?.takeIf { it.isFinite() && it > 0.0 } ?: return null
                    val prior = (signalIndex - 20 until signalIndex).mapNotNull { atr.getOrNull(it)?.takeIf { v -> v.isFinite() && v > 0.0 } }
                    if (prior.size < 10) return null
                    val ratio = a / prior.average()
                    return when {
                        ratio > 1.25 -> "EXPANSION"
                        ratio < 0.8 -> "CONTRACTION"
                        else -> "NORMAL"
                    }
                }
                val withState = trades.mapNotNull { t -> stateFor(t.entrySignalIndex)?.let { it to t } }
                val bestVol = withState.groupBy { it.first }.entries
                    .filter { (_, list) -> list.count { it.second.netPnl > 0.0 } >= 2 && list.sumOf { it.second.netPnl } > 0.0 }
                    .maxByOrNull { (_, list) -> list.sumOf { it.second.rMultiple } / list.size }
                if (bestVol != null) {
                    val (state, pairs) = bestVol
                    val list = pairs.map { it.second }
                    val volWins = list.count { it.netPnl > 0.0 }
                    add(
                        "VOLATILITY_REGIME",
                        "Winning sample favored volatility state: $state",
                        "$volWins of ${list.size} trades entered in $state volatility were winners (avgR ${fmt(list.sumOf { it.rMultiple } / list.size)}).",
                        listOf("volatilityState=$state", "rule=ATR(14) at the signal vs prior 20-bar average (>1.25 expansion, <0.8 contraction)", "trades=${list.size}", "wins=$volWins", "avgR=${fmt(list.sumOf { it.rMultiple } / list.size)}"),
                        listOf("ATR is lagging and computed from OHLC; state may misclassify the signal bar.", "Only trades with enough ATR history were classified (${withState.size}/${trades.size})."),
                        volWins,
                        0.42,
                        listOf("The apparent volatility preference may be a regime effect rather than volatility itself."),
                        "Pre-register a volatility-state filter hypothesis and test it with walk-forward OOS data and the same costs.",
                    )
                }
            }

            // 7. Timeframe dependency.
            val byTf = trades.groupBy { it.timeframeLabel }
            if (byTf.size >= 2) {
                val eligible = byTf.filterValues { it.size >= 2 }
                val exps = eligible.mapValues { (_, list) -> list.sumOf { it.rMultiple } / list.size }
                val best = exps.maxByOrNull { it.value }
                val worst = exps.minByOrNull { it.value }
                if (best != null && worst != null && best.key != worst.key && best.value - worst.value >= 0.2) {
                    add(
                        "TIMEFRAME_DEPENDENCY",
                        "Winning outcomes differed by timeframe: ${best.key} best, ${worst.key} worst",
                        "Average R on ${best.key}=${fmt(best.value)} vs ${worst.key}=${fmt(worst.value)}; all supplied timeframes=${eligible.keys.joinToString()}.",
                        listOf("bestTimeframe=${best.key}", "bestAvgR=${fmt(best.value)}", "worstTimeframe=${worst.key}", "worstAvgR=${fmt(worst.value)}", "differenceR=${fmt(best.value - worst.value)}"),
                        listOf("Timeframes may have different trade counts, regimes and synthetic seeds.", "Not a matched comparison across identical market events."),
                        eligible[best.key]?.size ?: 0,
                        0.4,
                        listOf("Difference may come from random synthetic series per timeframe rather than timeframe causality."),
                        "Run a dedicated multi-timeframe hypothesis with equal costs, sufficient trades per timeframe and OOS validation.",
                    )
                }
            }

            // 8. Strategy/template compatibility (only when comparison samples are supplied).
            if (context.templateId != null && context.comparisonTradesByLabel.isNotEmpty()) {
                val currentAvgR = trades.sumOf { it.rMultiple } / trades.size
                val others = context.comparisonTradesByLabel.filterKeys { it != context.templateId && it.isNotBlank() }.filterValues { it.size >= 2 }
                val bestOther = others.maxByOrNull { it.value.sumOf { t -> t.rMultiple } / it.value.size }
                if (bestOther != null) {
                    val otherAvg = bestOther.value.sumOf { t -> t.rMultiple } / bestOther.value.size
                    if (currentAvgR > otherAvg + 0.05 || otherAvg > currentAvgR + 0.05) {
                        val currentBetter = currentAvgR > otherAvg + 0.05
                        add(
                            "STRATEGY_TEMPLATE_COMPATIBILITY",
                            if (currentBetter) "Current strategy/template label had higher average R than comparison labels" else "Comparison strategy/template label '${bestOther.key}' had higher average R",
                            "Current label '${context.templateId}' avgR=${fmt(currentAvgR)} (n=${trades.size}) vs '${bestOther.key}' avgR=${fmt(otherAvg)} (n=${bestOther.value.size}).",
                            listOf("currentLabel=${context.templateId}", "currentAvgR=${fmt(currentAvgR)}", "currentTrades=${trades.size}", "otherLabel=${bestOther.key}", "otherAvgR=${fmt(otherAvg)}", "otherTrades=${bestOther.value.size}"),
                            listOf("Chart templates do not affect execution; compatibility here is between strategy families and labels.", "Different samples and trade counts."),
                            trades.size,
                            0.42,
                            listOf("Differences could come from different strategies, symbols, timeframes or sample sizes, not template compatibility."),
                            "Compare template-associated strategies on identical folds and regimes using Template Intelligence and walk-forward OOS metrics.",
                        )
                    }
                }
            }

            // 9. Condition that improved expectancy: low adverse excursion.
            val lowAdverse = wins.filter { (it.maeR ?: -99.0) >= -0.5 }
            if (lowAdverse.size >= 2 && lowAdverse.size < wins.size) {
                val lowAvg = lowAdverse.sumOf { it.rMultiple } / lowAdverse.size
                val allAvg = wins.sumOf { it.rMultiple } / wins.size
                if (lowAvg > allAvg + 0.15) {
                    add(
                        "EXPECTANCY_CONDITION",
                        "Winners with low adverse excursion (>= -0.5R) had higher realized R",
                        "Low-adverse winners avgR=${fmt(lowAvg)} (n=${lowAdverse.size}) vs all winners avgR=${fmt(allAvg)} (n=${wins.size}).",
                        listOf("lowAdverseCount=${lowAdverse.size}", "lowAdverseAvgR=${fmt(lowAvg)}", "allWinnersAvgR=${fmt(allAvg)}", "differenceR=${fmt(lowAvg - allAvg)}"),
                        listOf("Post-hoc condition based on path outcome (MAE) that was not known at entry.", "OHLC bar resolution overstates intrabar excursions."),
                        lowAdverse.size,
                        0.4,
                        listOf("Low MAE may simply reflect trades that were never tested; it is not an ex-ante entry filter."),
                        "Test an ex-ante volatility/entry-location filter that aims to reduce MAE; evaluate the pre-registered hypothesis OOS.",
                    )
                }
            }
        }

        val caveats = ArrayList<String>()
        caveats.add(WIN_DOES_NOT_PROVE_EDGE)
        if (wins.isEmpty()) caveats.add("No winning trades were supplied; no success pattern can be identified.")
        if (wins.isNotEmpty() && wins.size < 5) caveats.add("Fewer than 5 winning trades: all findings are anecdotal.")
        if (sampleSize < 10) caveats.add("Total sample is small ($sampleSize trades); confidence is limited and no significance test was run.")
        if (!context.walkForwardVerdict.equals("RESEARCH_SUPPORTED", ignoreCase = true)) caveats.add("No research-supported walk-forward OOS verdict was supplied for this sample; robustness across unseen data is unconfirmed.")
        if (context.baselineTrades == null) caveats.add("No baseline sample was supplied; filter usefulness is not established.")
        if (context.candles.isEmpty()) caveats.add("No candle series was supplied; volatility-regime analysis was skipped.")
        if (context.comparisonTradesByLabel.isEmpty()) caveats.add("No template/strategy comparison samples were supplied; strategy-template compatibility was not tested.")
        caveats.add("Window, timeframe, instrument and seed dependence are not measured across independent datasets (synthetic only).")

        val summary = if (wins.isEmpty()) {
            "No winning trades in the supplied sample ($sampleSize trades). ${WIN_DOES_NOT_PROVE_EDGE}"
        } else {
            "Analysed $sampleSize simulated trade(s), ${wins.size} winner(s); ${findings.size} pattern finding(s): ${findings.joinToString { it.category }.ifEmpty { "none" }}. " +
                "Average winner R=${fmt(wins.sumOf { it.rMultiple } / wins.size)}; average win PnL=${fmt(wins.sumOf { it.netPnl } / wins.size)}. $WIN_DOES_NOT_PROVE_EDGE Every finding is a hypothesis that needs repeatability, statistical rigor and unseen-data confirmation."
        }
        return SuccessAnalysisReport(
            analysisId = "succ-report-${context.experimentId ?: context.tradeIdOrSample(trades)}",
            scope = "EXPERIMENT_SAMPLE",
            tradeId = if (trades.size == 1) trades.first().id else null,
            experimentId = context.experimentId,
            symbol = context.symbol.ifBlank { trades.firstOrNull()?.symbol ?: "unknown" },
            timeframeLabel = context.timeframeLabel.ifBlank { trades.firstOrNull()?.timeframeLabel ?: "n/a" },
            tradesAnalyzed = sampleSize,
            winningTradesAnalyzed = wins.size,
            findings = findings,
            summary = summary,
            caveats = caveats,
            generatedAtEpochMs = context.generatedAtEpochMs,
            syntheticResearchOnly = context.syntheticResearchOnly,
        )
    }

    fun analyzeExperiment(experiment: ExperimentRecord, trades: List<SimulatedTrade>, context: SuccessContext): SuccessAnalysisReport {
        val base = analyzeTrades(
            trades = trades,
            context = context.copy(
                experimentId = experiment.experimentId,
                hypothesisId = experiment.hypothesisId,
                walkForwardVerdict = context.walkForwardVerdict ?: when {
                    experiment.verdict == "ACCEPTED" && (experiment.metrics["candidate.oos.testWindows"] ?: 0.0) > 0.0 -> "RESEARCH_SUPPORTED"
                    else -> null
                },
            ),
        )
        val extraCaveats = ArrayList<String>()
        extraCaveats.add("Experiment ${experiment.experimentId} verdict is ${experiment.verdict}; success patterns from this experiment are not a validated strategy.")
        if (experiment.verdict != "ACCEPTED") extraCaveats.add("The hypothesis verdict was ${experiment.verdict}, so any winning pattern must be treated as unconfirmed and cannot promote a strategy.")
        if (experiment.rejectionChecks.any { it.passed }) extraCaveats.add("At least one rejection criterion was triggered in the experiment.")
        return base.copy(
            analysisId = "succ-report-${experiment.experimentId}",
            scope = "EXPERIMENT",
            experimentId = experiment.experimentId,
            caveats = (base.caveats + extraCaveats).distinct(),
            summary = base.summary + " Experiment verdict=${experiment.verdict}; template=${experiment.templateId}.",
        )
    }

    private fun SuccessContext.tradeIdOrSample(trades: List<SimulatedTrade>): String = trades.firstOrNull()?.id ?: "sample"
    private fun fmt(v: Double): String = if (v.isNaN() || v.isInfinite()) "n/a" else "%.4f".format(Locale.ROOT, v)
}
