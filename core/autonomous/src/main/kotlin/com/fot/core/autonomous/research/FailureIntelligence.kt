package com.fot.core.autonomous.research

import com.fot.core.autonomous.execution.BacktestLabReport
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.common.format.PriceFormatter
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

@Serializable
enum class FailureType(val label: String) {
    BAD_ENTRY("Bad Entry"),
    LATE_ENTRY("Late Entry"),
    FALSE_BREAKOUT("False Breakout"),
    LIQUIDITY_TRAP("Liquidity Trap"),
    INCORRECT_MARKET_REGIME("Incorrect Market Regime"),
    POOR_STOP_PLACEMENT("Poor Stop Placement"),
    PREMATURE_EXIT("Premature Exit"),
    DELAYED_EXIT("Delayed Exit"),
    OVERTRADING("Overtrading"),
    EXCESSIVE_COSTS("Excessive Costs"),
    INDICATOR_LAG("Indicator Lag"),
    INCORRECT_MTF_ALIGNMENT("Incorrect Multi-Timeframe Alignment"),
    DATA_QUALITY_FAILURE("Data Quality Failure"),
    EXECUTION_MODEL_FAILURE("Execution Model Failure"),
    STRATEGY_OVERFITTING("Strategy Overfitting"),
    INSUFFICIENT_STATISTICAL_EVIDENCE("Insufficient Statistical Evidence"),
}

@Serializable
data class FailureFinding(
    val id: String,
    val tradeId: String?,
    val experimentId: String?,
    val hypothesisId: String?,
    val type: FailureType,
    val title: String,
    val observedEvent: String,
    val supportingEvidence: List<String>,
    val counterEvidence: List<String>,
    val possibleCauses: List<String>,
    val confidence: Double,
    val confidenceLabel: String,
    val alternativeExplanations: List<String>,
    val reproducibleTest: String,
    val proposedCorrection: String,
    val verificationStatus: String = "UNVERIFIED_PROPOSAL",
    val rootCauseConclusion: String,
    val causationNotice: String = "Association from rule-based inspection only; not proof of causation.",
    val entryReason: String = "",
    val marketConditionsAtEntry: List<String> = emptyList(),
    val postEntryChanges: List<String> = emptyList(),
    val exitReason: String = "",
)

@Serializable
data class FailureAnalysisReport(
    val analysisId: String,
    val scope: String,
    val tradeId: String?,
    val experimentId: String?,
    val symbol: String,
    val timeframeLabel: String,
    val strategyId: String?,
    val strategyVersion: String?,
    val findings: List<FailureFinding>,
    val findingsByType: Map<String, Int>,
    val rootCauseConclusion: String,
    val summary: String,
    val dataQualityWarnings: List<String>,
    val reproducibleTest: String,
    val generatedAtEpochMs: Long,
    val syntheticResearchOnly: Boolean = true,
    val methodNote: String = METHOD_NOTE,
) {
    companion object {
        const val METHOD_NOTE = "Deterministic rule-based failure inspection over simulated trades and visible candles. It never claims causation from correlation; 'Root cause unknown; additional evidence required' is a valid outcome."
    }
}

data class FailureTradeContext(
    val symbol: String,
    val timeframeLabel: String,
    val candles: List<Candle>,
    val htfTrendAtEntry: String? = null,
    val dataQualityFlags: List<String> = emptyList(),
    val experimentId: String? = null,
    val hypothesisId: String? = null,
    val expectedLatencyBars: Int? = null,
    val priorTradeCountInWindow: Int? = null,
    val priorWindowNetPnl: Double? = null,
    val sampleTradeCount: Int? = null,
    val generatedAtEpochMs: Long = 0L,
    val syntheticResearchOnly: Boolean = true,
)

/**
 * EMA 20, ATR 14 and RSI 14 of one price history, read at the signal bar of each trade. The indicators
 * use no later bar, so one pass over the history gives what a pass for every trade gave.
 */
class SignalBarReadings(private val candles: List<Candle>) {
    private fun series(id: String, period: Double) = lazy(LazyThreadSafetyMode.NONE) { IndicatorRegistry.compute(id, IndicatorInput(candles, mapOf("period" to period)))?.output(id) }
    private val ema by series("ema", 20.0)
    private val atr by series("atr", 14.0)
    private val rsi by series("rsi", 14.0)

    fun ema20(index: Int): Double? = if (index in 19 until candles.size) ema?.getOrNull(index) else null
    fun atr14(index: Int): Double? = if (index in 14 until candles.size) atr?.getOrNull(index) else null
    fun rsi14(index: Int): Double? = if (index in 14 until candles.size) rsi?.getOrNull(index) else null
}

/**
 * Failure Intelligence: inspects every simulated trade and completed experiment, links evidence
 * and counter-evidence, classifies 16 failure types, and may conclude that the root cause is
 * unknown and requires more evidence.
 */
object FailureIntelligence {
    const val ROOT_CAUSE_UNKNOWN = "Root cause unknown; additional evidence required."
    private const val INDICATOR_LOOKBACK = 60

    /** [readings] belong to the candles of [context]; share them between the trades of one history. */
    fun analyzeTrade(trade: SimulatedTrade, context: FailureTradeContext, readings: SignalBarReadings = SignalBarReadings(context.candles)): FailureAnalysisReport {
        val findings = ArrayList<FailureFinding>()
        val candles = context.candles
        val signalIndex = trade.entrySignalIndex
        val entryIndex = trade.entryIndex
        val exitIndex = trade.exitIndex
        val isLoss = trade.netPnl < 0.0
        val dir = trade.direction
        val ema20 = readings.ema20(signalIndex)
        val atr14 = readings.atr14(signalIndex)
        val rsi14 = readings.rsi14(signalIndex)
        val r = trade.riskPerUnit
        val okR = r.isFinite() && r > 0.0
        val lossReason = trade.exitReason

        fun add(
            type: FailureType,
            title: String,
            observed: String,
            support: List<String>,
            counter: List<String> = emptyList(),
            causes: List<String>,
            confidence: Double,
            alternatives: List<String>,
            correction: String,
            rootConclusion: String = "", // blank = derive default (unknown unless high-confidence arithmetic/invariant factor)
        ) {
            val conf = confidence.coerceIn(0.0, 1.0)
            val reproTest = reproducibleTestFor(trade, context, type, observed)
            val defaultConclusion = if (conf >= 0.75 && type in setOf(FailureType.EXCESSIVE_COSTS, FailureType.EXECUTION_MODEL_FAILURE, FailureType.DATA_QUALITY_FAILURE)) {
                "Evidence-supported contributing factor: ${type.label}. The arithmetic/invariant check is deterministic for the recorded data, but it does not prove that other causes are absent."
            } else {
                ROOT_CAUSE_UNKNOWN
            }
            findings.add(
                FailureFinding(
                    id = "fail_${trade.id}_${type.name}_${findings.size + 1}",
                    tradeId = trade.id,
                    experimentId = context.experimentId,
                    hypothesisId = context.hypothesisId,
                    type = type,
                    title = title,
                    observedEvent = observed,
                    supportingEvidence = support.ifEmpty { listOf("Observed event recorded in the simulated trade/experiment.") },
                    counterEvidence = counter.ifEmpty { listOf("No counter-evidence recorded in the supplied data; absence is not confirmation.") },
                    possibleCauses = causes,
                    confidence = conf,
                    confidenceLabel = when {
                        conf >= 0.75 -> "HIGH"
                        conf >= 0.5 -> "MODERATE"
                        else -> "LOW"
                    },
                    alternativeExplanations = alternatives.ifEmpty { listOf("Random outcome noise or another unmeasured condition may explain the observation.") },
                    reproducibleTest = reproTest,
                    proposedCorrection = correction,
                    verificationStatus = "UNVERIFIED_PROPOSAL",
                    rootCauseConclusion = rootConclusion.ifBlank { defaultConclusion },
                    entryReason = trade.entryReason,
                    marketConditionsAtEntry = listOf("entryRegime=${trade.entryRegime}", "direction=${trade.direction.name}", "entryPrice=${price(trade.entryPrice, trade)}", "stop=${price(trade.initialStopPrice, trade)}", "target=${price(trade.targetPrice, trade)}", "entryBar=$entryIndex", "signalBar=$signalIndex"),
                    postEntryChanges = postEntryChanges(trade, candles, okR),
                    exitReason = lossReason,
                ),
            )
        }

        // 1. Execution model / invariant checks.
        val executionIssues = ArrayList<String>()
        if (entryIndex <= signalIndex) executionIssues.add("Entry bar $entryIndex is not after signal bar $signalIndex (look-ahead or same-bar fill).")
        if (exitIndex < entryIndex) executionIssues.add("Exit bar $exitIndex is before entry bar $entryIndex.")
        if (trade.fills.none { it.side == "ENTRY" }) executionIssues.add("No ENTRY fill recorded.")
        val exitFillQty = trade.fills.filter { it.side == "EXIT" }.sumOf { it.quantity }
        if (exitFillQty > trade.quantity + 1e-6) executionIssues.add("Exit fill quantity ${fmt(exitFillQty)} exceeds position quantity ${fmt(trade.quantity)}.")
        if (trade.quantity <= 0.0 || !trade.quantity.isFinite()) executionIssues.add("Non-positive/non-finite position quantity ${trade.quantity}.")
        val expectedLatency = context.expectedLatencyBars
        if (expectedLatency != null && entryIndex < signalIndex + 1 + expectedLatency) {
            executionIssues.add("Entry at bar $entryIndex is earlier than signal bar $signalIndex + 1 + latency $expectedLatency.")
        }
        if (executionIssues.isNotEmpty()) {
            add(
                FailureType.EXECUTION_MODEL_FAILURE,
                "Execution invariant violated",
                "The simulated trade record is inconsistent with the execution model at entry/exit indices or fills.",
                executionIssues,
                listOf("Model values are recorded deterministically; this check does not identify which external cause produced the inconsistency."),
                listOf("Simulator bookkeeping defect", "Incorrect signal/entry index mapping", "Latency assumption mismatch"),
                0.9,
                listOf("Data corruption after simulation", "Trade record merged from a different run"),
                "Re-run the experiment with the recorded config hash; inspect fills and signal indices; fix the simulator invariant before drawing strategy conclusions.",
            )
        }
        if (trade.ambiguousIntrabar) {
            add(
                FailureType.EXECUTION_MODEL_FAILURE,
                "Ambiguous intrabar stop/target ordering",
                "Stop and target levels were both inside the same OHLC bar; stop-first assumption was applied.",
                listOf("ambiguousIntrabar=true", "initialStop=${price(trade.initialStopPrice, trade)}", "target=${price(trade.targetPrice, trade)}", "exitReason=$lossReason", trade.intrabarAssumption),
                listOf("No tick history is available to determine actual intrabar order.", "If target traded first, the result could differ."),
                listOf("OHLC bar resolution cannot order intrabar events", "High volatility or wide bar range"),
                0.55,
                listOf("The stop may genuinely have been hit first; stop-first is conservative modelling, not an observed fact."),
                "Treat this trade's exit as uncertain; require genuine tick data to resolve. Stress-test results with both stop-first and target-first assumptions.",
                "Execution assumption confirmed by OHLC data; actual intrabar order is unknown and requires tick evidence.",
            )
        }

        // 2. Data quality failure.
        if (context.dataQualityFlags.isNotEmpty()) {
            add(
                FailureType.DATA_QUALITY_FAILURE,
                "Data quality flags present during analysis",
                "The data supplied for this trade carried quality flags: ${context.dataQualityFlags.joinToString()}.",
                context.dataQualityFlags,
                listOf("Synthetic fixtures may carry NON_LIVE flags that do not invalidate the simulation."),
                listOf("Gaps, duplicates, stale feed or incomplete bars around the trade", "Timestamp mismatch between series"),
                0.65,
                listOf("A flag may be unrelated to this specific trade outcome; impact is not measured."),
                "Reload the series, run data-quality validation, and re-run the same experiment to check whether the failure persists.",
                ROOT_CAUSE_UNKNOWN,
            )
        }

        // 3. Excessive costs (deterministic arithmetic).
        val gross = trade.grossPnl
        val costRatioToGross = if (abs(gross) > 1e-9) trade.totalCosts / abs(gross) else 0.0
        val costsTurnedWinnerIntoLoser = gross > 0.0 && trade.netPnl <= 0.0
        val costsLargeVsRisk = trade.totalCosts >= trade.initialRiskAmount * 0.25
        if (trade.totalCosts > 0.0 && isLoss && (costRatioToGross > 0.5 || costsTurnedWinnerIntoLoser || costsLargeVsRisk)) {
            add(
                FailureType.EXCESSIVE_COSTS,
                if (costsTurnedWinnerIntoLoser) "Costs turned a gross winner into a net loss" else "Costs absorbed a large share of gross result",
                "Costs total ${fmt(trade.totalCosts)} versus gross PnL ${fmt(gross)} and net PnL ${fmt(trade.netPnl)}.",
                listOf(
                    "commission=${fmt(trade.commission)}",
                    "spread=${fmt(trade.spreadCost)}",
                    "slippage=${fmt(trade.slippageCost)}",
                    "swap=${fmt(trade.swapCost)}",
                    "costs/gross=${fmt(costRatioToGross)}",
                    "costs/initialRisk=${fmt(if (trade.initialRiskAmount > 0.0) trade.totalCosts / trade.initialRiskAmount else 0.0)}",
                ),
                listOf("Costs are model assumptions (spread, slippage, commission, swap), not observed broker fills."),
                listOf("Spread/slippage assumptions too high for the strategy's holding period", "Trading frequency with small edge per trade", "Swap/funding held too long"),
                0.88,
                listOf("Entry/exit timing may also have been poor; costs may amplify rather than cause the loss."),
                "Re-run with realistic broker-specific costs and lower frequency or larger expected edge per trade; report gross and net metrics separately.",
            )
        }

        // 4. Entry timing / bad entry.
        val firstBars = if (entryIndex in candles.indices) candles.subList(entryIndex, minOf(candles.size - 1, entryIndex + 2) + 1) else emptyList()
        val first3Mfe = firstBars.maxOfOrNull { b -> if (dir == Direction.SHORT) (trade.entryPrice - b.low) / r else (b.high - trade.entryPrice) / r } ?: Double.NaN
        val first3Mae = firstBars.minOfOrNull { b -> if (dir == Direction.SHORT) (trade.entryPrice - b.high) / r else (b.low - trade.entryPrice) / r } ?: Double.NaN
        if (isLoss && firstBars.isNotEmpty() && first3Mfe.isFinite() && first3Mfe <= 0.15 && (trade.mfeR ?: 0.0) <= 0.5) {
            add(
                FailureType.BAD_ENTRY,
                "Immediate adverse movement after entry",
                "Trade moved at most ${fmt(first3Mfe)}R in favour during the first ${firstBars.size} bar(s) and closed at ${fmt(trade.netPnl)}.",
                listOf("first3BarsMFE=${fmt(first3Mfe)}R", "first3BarsMAE=${fmt(first3Mae)}R", "totalMFE=${fmt(trade.mfeR)}R", "totalMAE=${fmt(trade.maeR)}R", "netR=${fmt(trade.rMultiple)}"),
                listOf("OHLC bar extremes overstate adverse excursion relative to a real fill path."),
                listOf("Entry triggered at an unfavourable local extreme", "Signal rules fired before confirmation", "Noise around the entry level"),
                0.52,
                listOf("Outcome noise: a single trade does not prove the entry rule is bad."),
                "Sample more trades in the same entry condition, test a confirmation filter as a separate hypothesis, and compare expectancy out-of-sample.",
                ROOT_CAUSE_UNKNOWN,
            )
        }

        // 5. Late entry.
        val extensionAtr = if (ema20 != null && atr14 != null && atr14 > 0.0 && ema20.isFinite() && atr14.isFinite()) {
            if (dir == Direction.SHORT) (ema20 - trade.entryPrice) / atr14 else (trade.entryPrice - ema20) / atr14
        } else null
        if (isLoss && extensionAtr != null && extensionAtr > 2.0) {
            add(
                FailureType.LATE_ENTRY,
                "Entry extended far from EMA(20)",
                "At entry the price was ${fmt(extensionAtr)} ATR(14) from EMA(20) in the trade direction and the trade lost ${fmt(trade.netPnl)}.",
                listOf("extensionAtr=${fmt(extensionAtr)}", "ema20AtSignal=${price(ema20, trade)}", "atr14AtSignal=${price(atr14, trade)}", "attemptedMFE=${fmt(trade.mfeR)}R", "netR=${fmt(trade.rMultiple)}"),
                listOf("Extension is measured at the signal bar close with no future data; ATR and EMA are lagging."),
                listOf("Entry after most of the move had already occurred", "Stop distance too wide relative to remaining move"),
                0.5,
                listOf("A trending market can continue after an extended entry; one loss is not proof."),
                "Test an entry-location rule (for example maximum distance from EMA20) as a separate, pre-registered hypothesis.",
                ROOT_CAUSE_UNKNOWN,
            )
        }

        // 6. False breakout.
        if (isLoss && lossReason == "STOP_LOSS" && signalIndex >= 5 && exitIndex > entryIndex && exitIndex in candles.indices) {
            val lb = 20
            if (signalIndex - lb >= 0) {
                val priorHigh = (signalIndex - lb until signalIndex).maxOf { candles[it].high }
                val priorLow = (signalIndex - lb until signalIndex).minOf { candles[it].low }
                val brokeOut = if (dir == Direction.LONG) trade.entryPrice >= priorHigh else trade.entryPrice <= priorLow
                if (brokeOut) {
                    val level = if (dir == Direction.LONG) priorHigh else priorLow
                    val failBar = (entryIndex..exitIndex).firstOrNull { idx ->
                        candles[idx].close < level && dir == Direction.LONG || candles[idx].close > level && dir == Direction.SHORT
                    }
                    if (failBar != null) {
                        add(
                            FailureType.FALSE_BREAKOUT,
                            "Breakout level failed back inside the prior range",
                            "Entry was beyond the prior 20-bar ${if (dir == Direction.LONG) "high" else "low"} ${price(level, trade)}, then price closed back inside at bar $failBar and the trade hit its stop.",
                            listOf("prior20BarExtreme=${price(level, trade)}", "entryPrice=${price(trade.entryPrice, trade)}", "failedBackAtBar=$failBar", "closeAtFailBar=${price(candles[failBar].close, trade)}", "exitReason=STOP_LOSS"),
                            listOf("A breakout can fail for many reasons; this rule only checks one range reference."),
                            listOf("Breakout lacked follow-through", "Stop placed inside normal retest noise", "Range-bound conditions"),
                            0.55,
                            listOf("Random retest of the breakout level that later recovered cannot be ruled out because the trade was stopped."),
                            "Compare breakout entries with and without a retest/hold confirmation; evaluate on walk-forward out-of-sample data.",
                            ROOT_CAUSE_UNKNOWN,
                        )
                    }
                }
            }
        }

        // 7. Liquidity trap heuristic.
        if (isLoss && lossReason == "STOP_LOSS" && entryIndex in candles.indices) {
            val windowStart = max(0, signalIndex - 20)
            val bars = candles.subList(windowStart, signalIndex + 1)
            if (bars.size >= 10) {
                val isExtremeLow = dir == Direction.LONG && candles[entryIndex].low <= bars.minOf { it.low } + 1e-12
                val isExtremeHigh = dir == Direction.SHORT && candles[entryIndex].high >= bars.maxOf { it.high } - 1e-12
                if (isExtremeLow || isExtremeHigh) {
                    add(
                        FailureType.LIQUIDITY_TRAP,
                        "Entry near a 20-bar extreme swept by the stop",
                        "The trade entered at a 20-bar ${if (dir == Direction.LONG) "low" else "high"} vicinity and was stopped; this may be a liquidity-sweep trap, but intent cannot be observed.",
                        listOf("entryBarLow=${price(candles[entryIndex].low, trade)}", "entryBarHigh=${price(candles[entryBarOf(entryIndex, candles)].high, trade)}", "windowExtreme=${price(if (dir == Direction.LONG) bars.minOf { it.low } else bars.maxOf { it.high }, trade)}", "netR=${fmt(trade.rMultiple)}"),
                        listOf("No stop-order book, tick data or participant intent is available; a liquidity sweep cannot be proven.", "A 20-bar extreme is also a normal breakout entry location."),
                        listOf("Stop resting beyond an obvious extreme was swept before reversal", "Entry chased an extreme without confirmation", "Thin liquidity / wide spread at the extreme"),
                        0.4,
                        listOf("Ordinary trend reversal or random volatility may explain the stop-out."),
                        "Test a confirmation-at-close filter and a wider/volatility-scaled stop; verify with genuine tick/quote data where available.",
                        ROOT_CAUSE_UNKNOWN,
                    )
                }
            }
        }

        // 8. Incorrect market regime.
        val regimeLabel = trade.entryRegime.uppercase()
        val directionAgainstRegime = (dir == Direction.LONG && (regimeLabel.contains("BEAR") || regimeLabel.contains("DOWN"))) ||
            (dir == Direction.SHORT && (regimeLabel.contains("BULL") || regimeLabel.contains("UP")))
        if (isLoss && (directionAgainstRegime || regimeLabel == "UNKNOWN")) {
            add(
                FailureType.INCORRECT_MARKET_REGIME,
                if (directionAgainstRegime) "Trade direction opposed the classified regime" else "Trade was taken while regime was UNKNOWN",
                "Trade entered ${dir.name} while entryRegime was '${trade.entryRegime}' and lost ${fmt(trade.netPnl)}.",
                listOf("entryRegime=${trade.entryRegime}", "direction=${dir.name}", "netR=${fmt(trade.rMultiple)}", "classificationRule=ADX(14)/EMA20/EMA50 causal classifier"),
                listOf("Regime labels are rule outputs; classification may lag turning points."),
                listOf("Strategy traded against the dominant regime", "Regime filter missing or too permissive"),
                0.55,
                listOf("Regime label could be wrong; the strategy may have anticipated a turn correctly but been stopped."),
                "Add a pre-registered regime filter hypothesis; compare against baseline in walk-forward out-of-sample testing.",
                ROOT_CAUSE_UNKNOWN,
            )
        }

        // 9. Incorrect MTF alignment.
        val htf = context.htfTrendAtEntry?.uppercase()
        val htfOpposite = htf != null && ((dir == Direction.LONG && (htf.contains("BEAR") || htf.contains("DOWN"))) || (dir == Direction.SHORT && (htf.contains("BULL") || htf.contains("UP"))))
        if (isLoss && htfOpposite) {
            add(
                FailureType.INCORRECT_MTF_ALIGNMENT,
                "Higher-timeframe trend opposed the trade",
                "Trade entered ${dir.name} while higher-timeframe context at entry was $htf.",
                listOf("htfTrendAtEntry=$htf", "entryRegime=${trade.entryRegime}", "direction=${dir.name}", "netR=${fmt(trade.rMultiple)}"),
                listOf("Higher-timeframe trend is derived from closed candles and another EMA rule; it is a proxy, not a certainty."),
                listOf("Lower-timeframe entry fought the higher-timeframe trend", "MTF filter not applied to strategy"),
                0.52,
                listOf("Higher-timeframe trend may have been about to turn; the lower-timeframe entry could be early rather than wrong."),
                "Test an explicit MTF alignment filter in a separate hypothesis with out-of-sample validation.",
                ROOT_CAUSE_UNKNOWN,
            )
        }

        // 10. Poor stop placement.
        val stopAtr = if (atr14 != null && atr14 > 0.0 && r > 0.0) r / atr14 else null
        val stopMoved = stopMoved(trade)
        val gaveBackToOriginalStop = lossReason == "STOP_LOSS" && !stopMoved && (trade.mfeR ?: 0.0) >= 0.5
        val stopTooTight = stopAtr != null && stopAtr < 0.6
        val stopTooWide = stopAtr != null && stopAtr > 3.0
        if (isLoss && (gaveBackToOriginalStop || stopTooTight || stopTooWide)) {
            add(
                FailureType.POOR_STOP_PLACEMENT,
                when {
                    gaveBackToOriginalStop -> "Original stop hit after >= 0.5R favourable excursion"
                    stopTooTight -> "Stop distance was below 0.6 ATR(14)"
                    else -> "Stop distance was above 3.0 ATR(14)"
                },
                "Stop placement/exit is a possible contributor to the loss of ${fmt(trade.netPnl)}.",
                listOf(
                    "riskPerUnit=${price(r, trade)}",
                    "atr14AtSignal=${price(atr14, trade)}",
                    "stopDistanceAtr=${fmt(stopAtr)}",
                    "MFE=${fmt(trade.mfeR)}R",
                    "MAE=${fmt(trade.maeR)}R",
                    "initialStop=${price(trade.initialStopPrice, trade)}",
                    "finalStop=${price(trade.finalStopPrice, trade)}",
                ),
                listOf("OHLC extremes do not show whether a better stop would have survived subsequent bars.", if (stopMoved) "Stop was moved during the trade; final stop differs from initial." else "Stop was not moved."),
                listOf("Stop inside normal noise", "Stop too wide for the move size", "No trade management to protect open profit"),
                0.48,
                listOf("Entry timing or regime may be the larger cause; stop adjustment alone may not fix the edge."),
                "Run a controlled stop-model hypothesis (for example ATR 1.5 vs 2.5) with identical entries and out-of-sample validation.",
                ROOT_CAUSE_UNKNOWN,
            )
        }

        // 11. Premature exit.
        val mfe = trade.mfeR
        val givenUpR = if (mfe != null) mfe - max(trade.rMultiple, 0.0) else null
        if (mfe != null && mfe >= 1.5 && givenUpR != null && givenUpR >= 1.0) {
            add(
                FailureType.PREMATURE_EXIT,
                "Exit left at least 1R of favourable excursion unrealized",
                "MFE reached ${fmt(mfe)}R but the trade realized ${fmt(trade.rMultiple)}R; exit reason $lossReason.",
                listOf("mfeR=${fmt(mfe)}", "realizedR=${fmt(trade.rMultiple)}", "unrealizedFavourableGapR=${fmt(givenUpR)}", "exitReason=$lossReason", "exitBar=$exitIndex"),
                listOf("MFE is derived from OHLC highs/lows and may not be capturable at a real exit price.", "Exit rule may have been followed correctly; a rule can be profitable overall despite giving back MFE."),
                listOf("Exit rule too tight", "Stop moved to breakeven/trailing too early", "Target too close relative to volatility"),
                0.45,
                listOf("Price may have reversed before the MFE was reachable at a fill; tick ordering is unknown."),
                "Test a controlled exit-management hypothesis (wider target, partial exit at 1R, ATR trailing) and compare expectancy out-of-sample.",
                ROOT_CAUSE_UNKNOWN,
            )
        }

        // 12. Delayed exit.
        if (isLoss && mfe != null && mfe >= 1.0) {
            add(
                FailureType.DELAYED_EXIT,
                "Open profit of >= 1R was not protected before the loss",
                "Trade reached ${fmt(mfe)}R favourable excursion but closed at ${fmt(trade.rMultiple)}R ($lossReason).",
                listOf("mfeR=${fmt(mfe)}", "netR=${fmt(trade.rMultiple)}", "exitReason=$lossReason", "finalStop=${price(trade.finalStopPrice, trade)}", "stopMoved=$stopMoved"),
                listOf("No intrabar path exists to prove a protective stop/exit would have filled at a better price.", "Trailing/breakeven logic may deliberately allow give-back."),
                listOf("No breakeven/trailing protection", "Exit signal lagged the reversal", "Time exit held a reversing trade"),
                0.5,
                listOf("The favourable excursion may have occurred after the trade already reversed in a different path; OHLC ambiguity."),
                "Test breakeven/partial-exit/trailing rules in a controlled experiment and check out-of-sample and cost-adjusted expectancy.",
                ROOT_CAUSE_UNKNOWN,
            )
        }

        // 13. Overtrading.
        val priorTrades = context.priorTradeCountInWindow
        if (isLoss && priorTrades != null && priorTrades >= 3) {
            add(
                FailureType.OVERTRADING,
                "Loss occurred during a dense trade cluster",
                "There were $priorTrades prior trades in the recent window; recent window net PnL=${fmt(context.priorWindowNetPnl)}.",
                listOf("priorTradeCountInWindow=$priorTrades", "priorWindowNetPnl=${fmt(context.priorWindowNetPnl)}", "tradeNetPnl=${fmt(trade.netPnl)}"),
                listOf("Trade count alone does not prove overtrading; multiple independent setups can occur in a cluster."),
                listOf("Strategy re-entered too quickly after a stop", "Signal whipsaw in choppy market", "Overtrading under frustration/loss chasing (not observable in code)"),
                0.42,
                listOf("Clustered losses can be normal variance for a valid strategy."),
                "Add a cooldown/max-trades-per-window test as a separate hypothesis; compare expectancy and drawdown out-of-sample.",
                ROOT_CAUSE_UNKNOWN,
            )
        }

        // 14. Indicator lag.
        if (isLoss && rsi14 != null && ((dir == Direction.LONG && rsi14 >= 70.0) || (dir == Direction.SHORT && rsi14 <= 30.0))) {
            add(
                FailureType.INDICATOR_LAG,
                "Signal fired with momentum indicator already extended",
                "At signal bar $signalIndex RSI(14) was ${fmt(rsi14)} for a ${dir.name} entry that lost ${fmt(trade.netPnl)}.",
                listOf("rsi14AtSignal=${fmt(rsi14)}", "extensionAtr=${fmt(extensionAtr)}", "attemptedMFE=${fmt(trade.mfeR)}R", "netR=${fmt(trade.rMultiple)}"),
                listOf("RSI thresholds are conventions; overbought/oversold can persist in strong trends.", "RSI at signal is causal (computed only from bars 0..$signalIndex)."),
                listOf("Lagging momentum/trend indicator confirmed too late", "Entry chased an exhausted move"),
                0.45,
                listOf("Strong trends can continue from overbought/oversold levels."),
                "Test a pre-registered entry-location or momentum-exhaustion filter as a separate hypothesis; validate out-of-sample.",
                ROOT_CAUSE_UNKNOWN,
            )
        }

        // 15. Insufficient statistical evidence (context-supplied sample size).
        val sample = context.sampleTradeCount
        if (sample != null && sample < 5) {
            add(
                FailureType.INSUFFICIENT_STATISTICAL_EVIDENCE,
                "Very small sample size for inference",
                "Only $sample trade(s) are available in the sample used for this conclusion.",
                listOf("sampleTradeCount=$sample", "minimumSuggestiveSample=5", "tradeNetPnl=${fmt(trade.netPnl)}"),
                listOf("Small samples can still show large effects; this flag concerns confidence, not direction."),
                listOf("Sample too small for statistical inference", "Single trade or few trades dominating conclusions"),
                0.6,
                listOf("The effect may be real but unproven; more data is needed."),
                "Collect more trades, evaluate out-of-sample, and report confidence intervals or bootstrap distributions before changing the strategy.",
                ROOT_CAUSE_UNKNOWN,
            )
        }

        // 16. Strategy overfitting (trade-level only when explicit walk-forward context contradicts).
        val wfVerdict = trade.entryContext["walkForwardVerdict"]
        if (isLoss && wfVerdict != null && wfVerdict.equals("REJECTED", ignoreCase = true)) {
            add(
                FailureType.STRATEGY_OVERFITTING,
                "Loss occurred in a candidate whose walk-forward verdict was REJECTED",
                "Trade belongs to experiment context with walkForwardVerdict=REJECTED.",
                listOf("walkForwardVerdict=$wfVerdict", "tradeNetPnl=${fmt(trade.netPnl)}", "netR=${fmt(trade.rMultiple)}"),
                listOf("Walk-forward verdict on the whole candidate does not prove this individual trade was caused by overfitting."),
                listOf("Parameters fitted to in-sample noise", "Candidate not robust out-of-sample"),
                0.45,
                listOf("A rejected candidate can still contain profitable trades; overfitting is a strategy-level statement."),
                "Keep the candidate rejected/quarantined; do not edit the hypothesis after seeing results; run a new pre-registered hypothesis.",
                ROOT_CAUSE_UNKNOWN,
            )
        }

        val rootConclusion = rootCauseConclusion(findings)
        val byType = findings.groupingBy { it.type.name }.eachCount()
        val summary = buildString {
            append("Trade ${trade.id} (${trade.strategyId} v${trade.strategyVersion}, ${trade.symbol} ${trade.timeframeLabel}) ")
            append(if (isLoss) "lost ${fmt(trade.netPnl)} (${fmt(trade.rMultiple)}R). " else "won ${fmt(trade.netPnl)} (${fmt(trade.rMultiple)}R). ")
            append("${findings.size} rule-based finding(s): ${byType.entries.joinToString { "${it.key}=${it.value}" }.ifEmpty { "none" }}. ")
            append(rootConclusion)
        }
        val repro = reproducibleTestFor(trade, context, null, "Whole-trade review")
        return FailureAnalysisReport(
            analysisId = "fail-report-${trade.id}",
            scope = "TRADE",
            tradeId = trade.id,
            experimentId = context.experimentId,
            symbol = trade.symbol,
            timeframeLabel = trade.timeframeLabel,
            strategyId = trade.strategyId,
            strategyVersion = trade.strategyVersion,
            findings = findings,
            findingsByType = byType,
            rootCauseConclusion = rootConclusion,
            summary = summary,
            dataQualityWarnings = context.dataQualityFlags,
            reproducibleTest = repro,
            generatedAtEpochMs = context.generatedAtEpochMs,
            syntheticResearchOnly = context.syntheticResearchOnly,
        )
    }

    /** Experiment-level analysis plus per-trade findings for the supplied simulated trades. */
    fun analyzeExperiment(
        experiment: ExperimentRecord,
        trades: List<SimulatedTrade> = emptyList(),
        context: FailureTradeContext? = null,
    ): FailureAnalysisReport {
        val findings = ArrayList<FailureFinding>()
        val m = experiment.metrics
        fun metric(key: String): Double? = m[key]
        val candTrades = metric("candidate.trades") ?: 0.0
        val candExp = metric("candidate.expectancyR")
        val candOosTrades = metric("candidate.oos.trades") ?: 0.0
        val candOosExp = metric("candidate.oos.expectancyR")
        val candOosWindows = metric("candidate.oos.testWindows") ?: 0.0
        val bExp = metric("baseline.expectancyR")
        val reproBase = "Re-run ${experiment.experimentId} with ${experiment.reproducibleRef}; inspect acceptance/rejection checks and OOS folds."
        fun addExp(type: FailureType, title: String, observed: String, support: List<String>, counter: List<String>, causes: List<String>, conf: Double, alternatives: List<String>, correction: String, conclusion: String = ROOT_CAUSE_UNKNOWN) {
            findings.add(
                FailureFinding(
                    id = "fail_${experiment.experimentId}_${type.name}_${findings.size + 1}",
                    tradeId = null,
                    experimentId = experiment.experimentId,
                    hypothesisId = experiment.hypothesisId,
                    type = type,
                    title = title,
                    observedEvent = observed,
                    supportingEvidence = support.ifEmpty { listOf("Recorded experiment metrics.") },
                    counterEvidence = counter.ifEmpty { listOf("No counter-evidence recorded; absence is not confirmation.") },
                    possibleCauses = causes,
                    confidence = conf.coerceIn(0.0, 1.0),
                    confidenceLabel = if (conf >= 0.75) "HIGH" else if (conf >= 0.5) "MODERATE" else "LOW",
                    alternativeExplanations = alternatives.ifEmpty { listOf("Other unmeasured factors or noise may explain the result.") },
                    reproducibleTest = reproBase,
                    proposedCorrection = correction,
                    verificationStatus = "UNVERIFIED_PROPOSAL",
                    rootCauseConclusion = conclusion,
                ),
            )
        }
        if (experiment.verdict == "INCONCLUSIVE" || (candTrades < 3.0 && candTrades >= 0.0)) {
            addExp(
                FailureType.INSUFFICIENT_STATISTICAL_EVIDENCE,
                "Experiment did not produce enough evidence for a firm verdict",
                "Verdict=${experiment.verdict}; candidate trades=${candTrades.toInt()}, OOS test windows=${candOosWindows.toInt()}, OOS trades=${candOosTrades.toInt()}.",
                listOf("candidate.trades=${candTrades.toInt()}", "candidate.oos.testWindows=${candOosWindows.toInt()}", "candidate.oos.trades=${candOosTrades.toInt()}", "acceptancePassed=${experiment.acceptanceChecks.count { it.passed }}/${experiment.acceptanceChecks.size}", "rejectionTriggered=${experiment.rejectionChecks.count { it.passed }}"),
                listOf("An inconclusive result is not evidence that the strategy fails; it means the test lacks power."),
                listOf("Minimum sample rules not met", "Validation folds rejected before test", "Too few out-of-sample trades"),
                0.65,
                listOf("True effect may be small and require more data to detect."),
                "Extend the synthetic/historical sample, keep the hypothesis frozen, and rerun as a new experiment version with pre-registered criteria.",
            )
        }
        if (candExp != null && candExp > 0.0 && candOosExp != null && candOosExp < 0.0 && candOosTrades >= 2.0) {
            addExp(
                FailureType.STRATEGY_OVERFITTING,
                "Full-period edge did not persist out-of-sample",
                "Full-period candidate expectancyR=${fmt(candExp)} but walk-forward OOS expectancyR=${fmt(candOosExp)} across ${candOosTrades.toInt()} test trades.",
                listOf("candidate.expectancyR=${fmt(candExp)}", "candidate.oos.expectancyR=${fmt(candOosExp)}", "candidate.oos.trades=${candOosTrades.toInt()}", "baseline.expectancyR=${fmt(bExp)}"),
                listOf("OOS sample is small and synthetic; regime mix may differ between full period and test windows."),
                listOf("In-sample overfitting to synthetic noise", "Regime shift between full period and OOS windows", "Selection of a variant that happened to fit the full sample"),
                0.55,
                listOf("Genuine strategy degradation or small OOS sample noise."),
                "Do not promote; quarantine candidate, keep original strategy, and test a simpler pre-registered variant on larger independent data.",
                "Evidence supports an out-of-sample degradation (not causal proof of overfitting); additional evidence required.",
            )
        }
        if (candExp != null && candExp > 0.0 && candOosTrades < 2.0) {
            addExp(
                FailureType.STRATEGY_OVERFITTING,
                "Positive full-period result lacks usable out-of-sample confirmation",
                "Full-period candidate expectancyR=${fmt(candExp)} but only ${candOosTrades.toInt()} OOS test trade(s) were evaluated.",
                listOf("candidate.expectancyR=${fmt(candExp)}", "candidate.oos.trades=${candOosTrades.toInt()}", "candidate.oos.testWindows=${candOosWindows.toInt()}"),
                listOf("Validation may have failed before the test slice, protecting the test from repeated exploitation."),
                listOf("Candidate selected on in-sample noise", "Insufficient OOS data to confirm"),
                0.45,
                listOf("Candidate could be valid but untested because validation gates were strict."),
                "Keep candidate unvalidated; collect more independent data and rerun walk-forward with the hypothesis frozen.",
            )
        }
        val totalCosts = metric("candidate.costTotal") ?: metric("candidate.oos.costTotal")
        val grossProfit = metric("candidate.grossProfit")
        if (totalCosts != null && totalCosts > 0.0 && grossProfit != null && grossProfit > 0.0 && totalCosts >= grossProfit * 0.4) {
            addExp(
                FailureType.EXCESSIVE_COSTS,
                "Costs consumed a large share of gross profit",
                "Candidate costs=${fmt(totalCosts)} versus gross profit=${fmt(grossProfit)}.",
                listOf("candidate.costTotal=${fmt(totalCosts)}", "candidate.grossProfit=${fmt(grossProfit)}", "cost/grossProfit=${fmt(totalCosts / grossProfit)}"),
                listOf("Costs are model assumptions; actual broker costs may differ."),
                listOf("High trade frequency with small per-trade edge", "Conservative slippage/spread assumptions"),
                0.75,
                listOf("Low trade count may exaggerate the ratio."),
                "Re-run with documented broker costs and compare gross vs net; test a lower-frequency variant.",
                "Evidence-supported contributing factor: modelled costs consumed >= 40% of gross profit; additional evidence required for the edge.",
            )
        }
        if (candTrades >= 20.0 && (candExp ?: 0.0) <= 0.0 && (metric("candidate.costTotal") ?: 0.0) >= (metric("candidate.grossProfit") ?: 1.0) * 0.25) {
            addExp(
                FailureType.OVERTRADING,
                "Many trades with non-positive expectancy and high relative costs",
                "Candidate executed ${candTrades.toInt()} trades with expectancyR=${fmt(candExp)} and costs >= 25% of gross profit.",
                listOf("candidate.trades=${candTrades.toInt()}", "candidate.expectancyR=${fmt(candExp)}", "cost/grossProfit>=0.25"),
                listOf("Trade count has no universal threshold; strategy timeframe matters."),
                listOf("Excess trading frequency", "Weak per-trade edge relative to costs"),
                0.45,
                listOf("The market regime may simply have been unfavourable during the window."),
                "Test a cooldown or stricter entry filter as a separate hypothesis; compare expectancy, exposure and drawdown OOS.",
            )
        }
        if (context != null && trades.isNotEmpty()) {
            val readings = SignalBarReadings(context.candles)
            trades.forEach { trade -> findings.addAll(analyzeTrade(trade, context, readings).findings) }
        }
        val rootConclusion = rootCauseConclusion(findings)
        val byType = findings.groupingBy { it.type.name }.eachCount()
        return FailureAnalysisReport(
            analysisId = "fail-report-${experiment.experimentId}",
            scope = "EXPERIMENT",
            tradeId = null,
            experimentId = experiment.experimentId,
            symbol = trades.firstOrNull()?.symbol ?: "multiple/none",
            timeframeLabel = trades.firstOrNull()?.timeframeLabel ?: "n/a",
            strategyId = null,
            strategyVersion = null,
            findings = findings,
            findingsByType = byType,
            rootCauseConclusion = rootConclusion,
            summary = "Experiment ${experiment.experimentId} (${experiment.templateId}) verdict=${experiment.verdict}; ${trades.size} trade(s) inspected; ${findings.size} finding(s) across ${byType.size} failure type(s). $rootConclusion",
            dataQualityWarnings = context?.dataQualityFlags ?: emptyList(),
            reproducibleTest = reproBase,
            generatedAtEpochMs = context?.generatedAtEpochMs ?: experiment.createdAtEpochMs,
            syntheticResearchOnly = experiment.syntheticResearchOnly,
        )
    }

    /** Convenience wrapper: run Failure Intelligence over a Backtest Lab report's trades. */
    fun analyzeBacktestReport(
        report: BacktestLabReport,
        candles: List<Candle>,
        dataQualityFlags: List<String> = emptyList(),
        htfTrendAtEntry: String? = null,
        experimentId: String? = null,
        hypothesisId: String? = null,
        generatedAtEpochMs: Long = 0L,
    ): FailureAnalysisReport {
        val allFindings = ArrayList<FailureFinding>()
        val readings = SignalBarReadings(candles)
        val reports = report.trades.mapIndexed { idx, trade ->
            val ctx = FailureTradeContext(
                symbol = report.symbol,
                timeframeLabel = report.timeframeLabel,
                candles = candles,
                htfTrendAtEntry = htfTrendAtEntry,
                dataQualityFlags = dataQualityFlags,
                experimentId = experimentId,
                hypothesisId = hypothesisId,
                priorTradeCountInWindow = if (idx >= 3) minOf(idx, 4) else null,
                priorWindowNetPnl = if (idx >= 3) report.trades.subList(maxOf(0, idx - 4), idx).sumOf { it.netPnl } else null,
                sampleTradeCount = report.trades.size,
                generatedAtEpochMs = generatedAtEpochMs,
                syntheticResearchOnly = report.dataIsSynthetic,
            )
            analyzeTrade(trade, ctx, readings).also { allFindings.addAll(it.findings) }
        }
        val root = rootCauseConclusion(allFindings)
        val byType = allFindings.groupingBy { it.type.name }.eachCount()
        return FailureAnalysisReport(
            analysisId = "fail-series-${report.runId}",
            scope = "BACKTEST_SERIES",
            tradeId = null,
            experimentId = experimentId,
            symbol = report.symbol,
            timeframeLabel = report.timeframeLabel,
            strategyId = report.strategyId,
            strategyVersion = report.strategyVersion,
            findings = allFindings,
            findingsByType = byType,
            rootCauseConclusion = root,
            summary = "Analysed ${report.trades.size} simulated trade(s) from run ${report.runId} (${report.strategyId} v${report.strategyVersion}); ${allFindings.size} finding(s). $root",
            dataQualityWarnings = dataQualityFlags + report.warnings.filter { it.contains("gap", true) || it.contains("duplicate", true) || it.contains("stale", true) },
            reproducibleTest = "Re-run Backtest Lab run ${report.runId} with config hash ${report.reproducibility?.configHash ?: "n/a"} and inspect per-trade fill explanations in ReplayStrategySession.",
            generatedAtEpochMs = generatedAtEpochMs,
            syntheticResearchOnly = report.dataIsSynthetic,
        )
    }

    private fun rootCauseConclusion(findings: List<FailureFinding>): String {
        if (findings.isEmpty()) {
            return "Root cause unknown; additional evidence required. No rule-based failure mode was triggered; this does not mean the trade was well executed."
        }
        val strongDeterministic = findings.filter {
            it.type in setOf(FailureType.EXCESSIVE_COSTS, FailureType.EXECUTION_MODEL_FAILURE, FailureType.DATA_QUALITY_FAILURE) && it.confidence >= 0.75
        }
        val types = findings.map { it.type.label }.distinct().joinToString(", ")
        return when {
            strongDeterministic.isNotEmpty() -> "Evidence-supported contributing factor(s): ${strongDeterministic.map { it.type.label }.distinct().joinToString()}. Deterministic checks describe the recorded data only; other causes cannot be excluded. Additional evidence required before changing a strategy."
            findings.size == 1 && findings[0].confidence >= 0.7 -> "Supported by evidence as a probable contributing factor (not causal proof): $types. Additional evidence required."
            else -> "Root cause unknown; additional evidence required. ${findings.size} possible contributing factor(s) identified by rule-based association: $types. Correlation is not causation."
        }
    }

    private fun reproducibleTestFor(trade: SimulatedTrade, context: FailureTradeContext, type: FailureType?, note: String): String =
        "Load ${trade.symbol} ${trade.timeframeLabel} series (${context.candles.size} bars), seek ReplayStrategySession to bar ${trade.entrySignalIndex}..${trade.exitIndex}, inspect signals/fills for trade ${trade.id} (type=${type?.name ?: "GENERAL"}, $note), and re-run experiment ${context.experimentId ?: "n/a"} with hypothesis ${context.hypothesisId ?: "n/a"} frozen."

    private fun postEntryChanges(trade: SimulatedTrade, candles: List<Candle>, okR: Boolean): List<String> {
        val out = ArrayList<String>()
        out.add("MFE=${fmt(trade.mfeR)}R, MAE=${fmt(trade.maeR)}R, duration=${trade.durationBars} bars, exitReason=${trade.exitReason}, exitBar=${trade.exitIndex}")
        if (trade.entryIndex in candles.indices && trade.exitIndex in candles.indices) {
            val e = candles[trade.entryIndex]
            val x = candles[trade.exitIndex]
            out.add("entryBarOHLC=${price(e.open, trade)}/${price(e.high, trade)}/${price(e.low, trade)}/${price(e.close, trade)}")
            out.add("exitBarOHLC=${price(x.open, trade)}/${price(x.high, trade)}/${price(x.low, trade)}/${price(x.close, trade)}")
        }
        if (trade.partialExited) out.add("Planned partial exit executed.")
        if (stopMoved(trade)) out.add("Stop moved from ${price(trade.initialStopPrice, trade)} to ${price(trade.finalStopPrice, trade)}.")
        out.add("Entry context: ${trade.entryContext.entries.joinToString { "${it.key}=${it.value}" }.ifEmpty { "none" }}")
        return out
    }

    private fun entryBarOf(entryIndex: Int, candles: List<Candle>): Int = entryIndex.coerceIn(0, candles.lastIndex)
    private fun stopMoved(trade: SimulatedTrade): Boolean = abs(trade.finalStopPrice - trade.initialStopPrice) > 1e-9 * abs(trade.initialStopPrice)

    /** A price, or a distance between prices, of the market of [trade]. Five decimals say nothing about a coin at 0.00000712. */
    private fun price(v: Double?, trade: SimulatedTrade): String = if (abs(trade.entryPrice) < 0.1) PriceFormatter.text(v) else fmt(v)

    private fun fmt(v: Double?): String = v?.let { if (it.isNaN() || it.isInfinite()) "n/a" else "%.5f".format(Locale.ROOT, it) } ?: "n/a"
}
