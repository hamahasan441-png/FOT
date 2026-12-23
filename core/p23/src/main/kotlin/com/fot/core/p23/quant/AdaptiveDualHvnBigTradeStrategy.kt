package com.fot.core.p23.quant

import com.fot.core.autonomous.ai.RiskState
import com.fot.core.model.Direction
import com.fot.core.p23.risk.RiskContext
import com.fot.core.p23.risk.RiskContextEvaluator
import com.fot.core.p23.risk.RiskPolicyConfig
import com.fot.core.p23.risk.RiskRequest
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

enum class StrategyAction(val label: String) {
    ENTER_PAPER("Enter paper"),
    WAIT("Wait"),
    CANCEL("Cancel pending paper order"),
    EXIT_PAPER("Exit paper"),
    ABSTAIN("Abstain"),
}

enum class ScenarioOutlook(val label: String) { BULLISH("Bullish"), BEARISH("Bearish"), NEUTRAL("Neutral") }

data class StrategyScenario(
    val outlook: ScenarioOutlook,
    val title: String,
    val conditions: List<String>,
    val invalidation: String,
    val active: Boolean,
    val confidence: Double,
)

data class OpenPaperPosition(
    val side: Direction,
    val entryPrice: BigDecimal,
    val stopPrice: BigDecimal,
    val targetPrice: BigDecimal,
    val openedAtMs: Long,
    val quantity: Double? = null,
)

data class PendingPaperOrder(
    val side: Direction,
    val entryPrice: BigDecimal,
    val stopPrice: BigDecimal,
    val targetPrice: BigDecimal,
    val createdAtMs: Long,
)

data class AdaptiveStrategyInput(
    val symbol: String,
    val marketType: QuantMarketType,
    val timeframe: QuantTimeframe,
    val asOfMs: Long,
    val bars: List<QuantBar>,
    val profileA: VolumeProfile?,
    val profileB: VolumeProfile?,
    val confluence: ProfileConfluence?,
    val footprint: FootprintResult? = null,
    val orderFlow: OrderFlowReport? = null,
    val bigTrade: BigTradeResult? = null,
    val structure: MarketStructureSnapshot? = null,
    val higherTimeframeStructure: MarketStructureSnapshot? = null,
    val regime: String = "UNKNOWN",
    val openPosition: OpenPaperPosition? = null,
    val pendingOrder: PendingPaperOrder? = null,
    val riskContext: RiskContext? = null,
    val riskPolicy: RiskPolicyConfig = RiskPolicyConfig(),
    val minConfidenceForEntry: Double = 0.60,
)

data class RiskProposal(
    val direction: Direction,
    val entry: BigDecimal,
    val stopLoss: BigDecimal,
    val takeProfit: BigDecimal,
    val requestedQuantity: Double? = null,
)

data class StrategyDecision(
    val decisionId: String,
    val strategyId: String,
    val strategyVersion: String,
    val symbol: String,
    val timeframe: QuantTimeframe,
    val asOfMs: Long,
    val action: StrategyAction,
    val dominantScenario: ScenarioOutlook,
    val scenarios: List<StrategyScenario>,
    val evidence: List<String>,
    val counterEvidence: List<String>,
    val dataQuality: QuantDataQuality,
    val dataQualityNotes: List<String>,
    val confidence: Double,
    val invalidation: String,
    val riskStatus: RiskState,
    val riskReasons: List<String>,
    val riskChecks: List<String>,
    val riskRewardRatio: Double?,
    val riskProposal: RiskProposal?,
    val strategyVersionLabel: String,
    val profileConfiguration: String,
    val profileASummary: String,
    val profileBSummary: String,
    val profileBSelectionReason: String?,
    val bigTradeMode: BigTradeMode,
    val bigTradeEvidence: List<String>,
    val structureContext: String,
    val higherTimeframeContext: String,
    val regime: String,
    val reproducibleHash: String,
    val simulatedOnly: Boolean = true,
    val note: String,
)

/**
 * Adaptive Dual-HVN + Big Trade strategy.
 *
 * Safety invariants:
 * - Big Buy alone never triggers a buy; Big Sell alone never triggers a sell.
 * - A paper entry requires Profile A/B confluence, aligned market structure, confirming order
 *   flow, sufficient confidence AND an exact Risk Engine PASS from explicit risk context.
 * - Every decision carries evidence, counter-evidence, data quality, invalidation, risk status,
 *   version, profile configuration, Big Trade evidence and market-structure context.
 */
object AdaptiveDualHvnBigTradeStrategy {
    const val STRATEGY_ID = "AdaptiveDualHvnBigTradeStrategy"
    const val STRATEGY_VERSION = "2.3.1"
    private const val ATR_PERIOD = 14

    fun evaluate(input: AdaptiveStrategyInput): StrategyDecision {
        val bars = input.bars.filter { it.closeTimeMs <= input.asOfMs }.sortedBy { it.openTimeMs }
        val latest = bars.lastOrNull()
        val evidence = ArrayList<String>()
        val counter = ArrayList<String>()
        val qualityNotes = ArrayList<String>()
        val riskReasons = ArrayList<String>()
        val riskChecks = ArrayList<String>()
        val bigEvidence = ArrayList<String>()
        val bigMode = input.bigTrade?.mode ?: BigTradeMode.UNAVAILABLE_MODE
        val dataQuality = aggregateQuality(input, bars)
        qualityNotes.add("Aggregate data quality: ${dataQuality.label} (closed bars, footprint, order flow, Big Trade, profiles).")
        if (bars.any { it.provenance.isSynthetic } || input.footprint?.bars?.any { b -> b.provenance.any { it.isSynthetic } } == true) {
            qualityNotes.add("Synthetic or fixture data present: mechanics only, not live market data.")
        }
        if (input.footprint?.approximationUsed == true) qualityNotes.add("Footprint is OHLCV approximation; aggressor side/delta unavailable.")
        if (input.footprint != null && !input.footprint.approximationUsed) {
            qualityNotes.add("Footprint trade-event quality ${input.footprint.quality.label}; accepted=${input.footprint.acceptedEventCount}, duplicates=${input.footprint.duplicateCount}, invalid=${input.footprint.invalidCount}, gaps=${input.footprint.sequenceGapCount}.")
        }
        if (input.orderFlow?.classification == SideClassificationLabel.ESTIMATED) qualityNotes.add("Order-flow sides are ESTIMATED; confidence reduced and uncertainty preserved.")
        if (input.bigTrade != null) qualityNotes.add("Big Trade mode ${input.bigTrade.mode.label}; data quality ${input.bigTrade.dataQuality.label}; proxy=${input.bigTrade.proxyUsed}.")
        else qualityNotes.add("Big Trade result unavailable; no Big Trade evidence is claimed.")

        fun finish(
            action: StrategyAction, dominant: ScenarioOutlook, scenarios: List<StrategyScenario>, confidence: Double,
            invalidation: String, riskStatus: RiskState = RiskState.UNKNOWN, riskProposal: RiskProposal? = null,
            rr: Double? = null, note: String, extraEvidence: List<String> = emptyList(),
            extraCounter: List<String> = emptyList(),
        ): StrategyDecision {
            val allEvidence = (evidence + extraEvidence).distinct()
            val allCounter = (counter + extraCounter).distinct()
            val profileConfig = buildString {
                append("Profile A=").append(input.profileA?.sessionName ?: "unavailable")
                append(" (VA=").append(input.profileA?.valueAreaPct ?: 0.0).append("%, developing=").append(input.profileA?.developing == true).append("); ")
                append("Profile B=").append(input.profileB?.windowLabel ?: "unavailable")
                append(" [adaptive selector, hysteresis]")
            }
            val hash = QuantMath.stableId(
                "dec", STRATEGY_VERSION, input.symbol, input.asOfMs, action.name, dominant.name,
                input.profileA?.profileId, input.profileB?.profileId, riskStatus.name, confidence, evidence.joinToString(";"),
            )
            return StrategyDecision(
                decisionId = QuantMath.stableId("dec", STRATEGY_VERSION, input.symbol, input.asOfMs, action.name, dominant.name),
                strategyId = STRATEGY_ID, strategyVersion = STRATEGY_VERSION, symbol = input.symbol,
                timeframe = input.timeframe, asOfMs = input.asOfMs, action = action, dominantScenario = dominant,
                scenarios = scenarios, evidence = allEvidence, counterEvidence = allCounter, dataQuality = dataQuality,
                dataQualityNotes = qualityNotes.distinct(), confidence = confidence.coerceIn(0.0, 1.0), invalidation = invalidation,
                riskStatus = riskStatus, riskReasons = riskReasons.distinct(), riskChecks = riskChecks.distinct(),
                riskRewardRatio = rr, riskProposal = riskProposal, strategyVersionLabel = "Adaptive Dual-HVN + Big Trade v$STRATEGY_VERSION",
                profileConfiguration = profileConfig,
                profileASummary = summarizeProfile(input.profileA), profileBSummary = summarizeProfile(input.profileB),
                profileBSelectionReason = input.profileB?.selectionReason ?: "Profile B unavailable",
                bigTradeMode = bigMode, bigTradeEvidence = bigEvidence.distinct(),
                structureContext = summarizeStructure(input.structure),
                higherTimeframeContext = input.higherTimeframeStructure?.let { "HTF ${it.timeframeLabel}: ${it.bias.label}, alignment ${it.multiTimeframeAlignment}" } ?: "HTF context NOT_AVAILABLE",
                regime = input.regime, reproducibleHash = hash, note = note,
            )
        }

        if (input.footprint?.approximationUsed == true) counter.add("Footprint source is OHLCV approximation only; true Bid x Ask / delta is unavailable.")
        if (input.footprint?.approximationUsed == false) evidence.add("Genuine trade-event footprint available (${input.footprint.mode.label}, ${input.footprint.bars.size} bars, quality ${input.footprint.quality.label}).")
        if (input.bigTrade?.proxyUsed == true) counter.add("Big Trade source is FOREX_PROXY_MODE: broker bar/tick volume proxy, not verified trade aggressor flow.")
        if (input.bigTrade?.isTrueTradeData == false && bigMode == BigTradeMode.VERIFIED_TRADE_MODE) counter.add("Big Trade events are synthetic fixture trades, not live market data.")
        input.bigTrade?.let { bt ->
            bigEvidence.add("Mode: ${bt.mode.label}; quality ${bt.dataQuality.label}; confidence ${"%.2f".format(Locale.ROOT, bt.confidence)}")
            bigEvidence.add("Big buy count ${bt.metrics.bigBuyCount}, sell count ${bt.metrics.bigSellCount}, net delta ${bt.metrics.netDelta.toPlainString()}")
            bt.threshold?.let { t -> bigEvidence.add("Adaptive threshold ${t.threshold.toPlainString()} (${t.thresholdMethod}; sample ${t.sampleSize})") }
            bt.clusters.takeLast(3).forEach { c ->
                bigEvidence.add("Cluster ${c.side.name} ${c.tradeCount} trade(s)/proxy=${c.isProxy}, strength ${"%.2f".format(Locale.ROOT, c.strength)}, displacement ${c.priceDisplacement.toPlainString()}, ${c.interpretation.label}: ${c.interpretationNote}")
            }
            if (bt.metrics.unknownSideLargeCount > 0) bigEvidence.add("${bt.metrics.unknownSideLargeCount} large trade(s) with UNKNOWN side were excluded from buy/sell classification.")
        } ?: bigEvidence.add("Big Trade engine result unavailable.")

        val genericBull = StrategyScenario(
            ScenarioOutlook.BULLISH, "Bullish continuation / value acceptance higher",
            listOf("Profile A/B confluence with POC proximity and HVN overlap", "Structure bias BULLISH (BOS/CHoCH) with optional HTF confirmation", "Positive session/rolling CVD and buy aggression", "Big Buy cluster supportive, never sufficient alone"),
            "Close below Profile A VAL / POC or structure flips BEARISH", active = false, confidence = 0.0,
        )
        val genericBear = StrategyScenario(
            ScenarioOutlook.BEARISH, "Bearish continuation / value acceptance lower",
            listOf("Profile A/B confluence with POC proximity and HVN overlap", "Structure bias BEARISH (BOS/CHoCH) with optional HTF confirmation", "Negative session/rolling CVD and sell aggression", "Big Sell cluster supportive, never sufficient alone"),
            "Close above Profile A VAH / POC or structure flips BULLISH", active = false, confidence = 0.0,
        )
        val genericNeutral = StrategyScenario(
            ScenarioOutlook.NEUTRAL, "Balanced auction / no trade",
            listOf("Price inside value area or profiles diverge", "Mixed structure or unavailable genuine order flow", "Risk context UNKNOWN/BLOCKED or confidence below threshold"),
            "Range expansion with aligned structure, flow and risk PASS", active = true, confidence = 0.5,
        )

        if (latest == null || input.profileA == null || input.profileA.isEmpty || input.profileB == null || input.profileB.isEmpty) {
            counter.add("Missing closed bars or an empty Profile A/Profile B; no setup is possible.")
            return finish(StrategyAction.ABSTAIN, ScenarioOutlook.NEUTRAL, listOf(genericBull, genericBear, genericNeutral), 0.10,
                "Not applicable - insufficient data.", note = "ABSTAIN: insufficient point-in-time data for Dual-HVN evaluation. No trade is mandatory.")
        }
        if (input.confluence == null) {
            counter.add("Profile confluence was not computed; Dual-HVN condition cannot be evaluated.")
            return finish(StrategyAction.ABSTAIN, ScenarioOutlook.NEUTRAL, listOf(genericBull, genericBear, genericNeutral), 0.15,
                "Not applicable - confluence unavailable.", note = "ABSTAIN: profile confluence unavailable.")
        }

        val lastClose = latest.close
        val atr = atr(bars, ATR_PERIOD)
        val structureBias = input.structure?.bias ?: StructureBias.UNKNOWN
        val htf = input.higherTimeframeStructure
        val flow = input.orderFlow
        val flowAvailable = flow != null && flow.classification != SideClassificationLabel.UNAVAILABLE
        val flowBull = flowAvailable && (flow!!.cvd.sessionDelta > BigDecimal.ZERO || flow.cvd.cumulativeDelta > BigDecimal.ZERO) && flow.aggression.netDelta > BigDecimal.ZERO && flow.classification != SideClassificationLabel.UNAVAILABLE
        val flowBear = flowAvailable && (flow!!.cvd.sessionDelta < BigDecimal.ZERO || flow.cvd.cumulativeDelta < BigDecimal.ZERO) && flow.aggression.netDelta < BigDecimal.ZERO
        val flowEstimated = flow?.classification == SideClassificationLabel.ESTIMATED
        val bigBull = input.bigTrade?.let { it.metrics.netDelta > BigDecimal.ZERO && it.metrics.bigBuyVolume > it.metrics.bigSellVolume && it.metrics.bigBuyCount > 0 } == true
        val bigBear = input.bigTrade?.let { it.metrics.netDelta < BigDecimal.ZERO && it.metrics.bigSellVolume > it.metrics.bigBuyVolume && it.metrics.bigSellCount > 0 } == true
        val htfConflictBull = htf != null && htf.bias == StructureBias.BEARISH
        val htfConflictBear = htf != null && htf.bias == StructureBias.BULLISH
        val htfConfirmBull = htf != null && htf.bias == StructureBias.BULLISH
        val htfConfirmBear = htf != null && htf.bias == StructureBias.BEARISH

        val pocA = input.profileA.poc; val pocB = input.profileB.poc
        val aboveBothPoc = pocA != null && pocB != null && lastClose > pocA && lastClose > pocB
        val belowBothPoc = pocA != null && pocB != null && lastClose < pocA && lastClose < pocB
        val valuesBull = VolumeProfileEngine.valueBias(input.profileA, lastClose) == "BULLISH" && VolumeProfileEngine.valueBias(input.profileB, lastClose) == "BULLISH"
        val valuesBear = VolumeProfileEngine.valueBias(input.profileA, lastClose) == "BEARISH" && VolumeProfileEngine.valueBias(input.profileB, lastClose) == "BEARISH"

        evidence.add("Last closed price ${lastClose.toPlainString()} vs POC A ${pocA?.toPlainString()} / POC B ${pocB?.toPlainString()}; VAH/VAL A ${input.profileA.vah?.toPlainString()}/${input.profileA.valLevel?.toPlainString()}, B ${input.profileB.vah?.toPlainString()}/${input.profileB.valLevel?.toPlainString()}.")
        evidence.add("Profile confluence score ${"%.3f".format(Locale.ROOT, input.confluence.totalScore)} (POC distance ${input.confluence.pocProximityTicks?.let { "%.1f".format(Locale.ROOT, it) } ?: "n/a"} ticks, value overlap ${"%.1f".format(Locale.ROOT, input.confluence.valueAreaOverlapPct)}%, HVN overlap ${"%.1f".format(Locale.ROOT, input.confluence.hvnOverlapPct)}%).")
        evidence.add("Structure: ${summarizeStructure(input.structure)}. Regime: ${input.regime}.")
        if (input.confluence.hasConfluence) evidence.add("Dual-HVN confluence condition PASSED.") else counter.add("Dual-HVN confluence condition NOT met: ${input.confluence.notes.joinToString(" ")}")
        if (!flowAvailable) {
            counter.add("Order-flow confirmation UNAVAILABLE: ${flow?.classificationNote ?: "no order-flow analysis supplied"}. No entry without side-classified flow.")
        } else {
            evidence.add("Order flow (${flow!!.classification.name}): session delta ${flow.cvd.sessionDelta.toPlainString()}, cumulative delta ${flow.cvd.cumulativeDelta.toPlainString()}, dominant aggression ${flow.aggression.dominantSide.name}, CVD divergence ${flow.cvd.divergence.label}.")
            if (flowEstimated) counter.add("Order-flow side classification is ESTIMATED; confidence reduced and flow is not treated as verified aggressor data.")
        }
        if (structureBias == StructureBias.BULLISH && bigBear) counter.add("Big Sell flow opposes the bullish structure; potential absorption is NOT confirmed and Big Sell never triggers a short by itself.")
        if (structureBias == StructureBias.BEARISH && bigBull) counter.add("Big Buy flow opposes the bearish structure; potential absorption is NOT confirmed and Big Buy never triggers a long by itself.")
        if (bigBull && structureBias != StructureBias.BULLISH) counter.add("Big Buy exists without bullish structure confirmation; Big Buy alone cannot trigger a buy.")
        if (bigBear && structureBias != StructureBias.BEARISH) counter.add("Big Sell exists without bearish structure confirmation; Big Sell alone cannot trigger a sell.")
        if (htf == null) counter.add("Higher-timeframe structure NOT_AVAILABLE; confidence reduced by 0.10.")
        if (htfConflictBull) counter.add("Higher-timeframe structure is BEARISH and conflicts with a long setup.")
        if (htfConflictBear) counter.add("Higher-timeframe structure is BULLISH and conflicts with a short setup.")
        if (flow?.cvd?.divergence == DivergenceKind.BEARISH_CVD_DIVERGENCE) counter.add("Bearish CVD divergence detected (price higher high, CVD lower high): hypothesis of weakening buy pressure.")
        if (flow?.cvd?.divergence == DivergenceKind.BULLISH_CVD_DIVERGENCE) counter.add("Bullish CVD divergence detected (price lower low, CVD higher low): hypothesis of weakening sell pressure.")

        // ---------------------------------------------------------------- open paper position management
        val position = input.openPosition
        if (position != null) {
            val invalidated = when (position.side) {
                Direction.LONG -> lastClose <= position.stopPrice || lastClose >= position.targetPrice || structureBias == StructureBias.BEARISH || input.profileA.valLevel?.let { lastClose < it } == true
                Direction.SHORT -> lastClose >= position.stopPrice || lastClose <= position.targetPrice || structureBias == StructureBias.BULLISH || input.profileA.vah?.let { lastClose > it } == true
                else -> true
            }
            val exitReason = when (position.side) {
                Direction.LONG -> "Long paper position exit check: close $lastClose vs stop ${position.stopPrice}/target ${position.targetPrice}, structure $structureBias, Profile A VAL ${input.profileA.valLevel}."
                Direction.SHORT -> "Short paper position exit check: close $lastClose vs stop ${position.stopPrice}/target ${position.targetPrice}, structure $structureBias, Profile A VAH ${input.profileA.vah}."
                else -> "Position side unknown."
            }
            evidence.add(exitReason)
            return if (invalidated) {
                counter.add("Exit condition triggered (bracket level, structure flip or value-area loss); deterministic Risk Engine approves no new risk for an exit.")
                riskReasons.add("Exit is a risk-reducing action and does not require a new entry PASS; execution bracket may already close the position.")
                finish(StrategyAction.EXIT_PAPER, if (position.side == Direction.LONG) ScenarioOutlook.BEARISH else ScenarioOutlook.BULLISH,
                    listOf(genericBull.copy(active = position.side == Direction.SHORT), genericBear.copy(active = position.side == Direction.LONG), genericNeutral.copy(active = false)), 0.70,
                    "Exit when price crosses bracket or structure invalidates; current invalidation at $lastClose.", note = "EXIT_PAPER: paper position invalidation/exit condition. No live execution exists.")
            } else {
                finish(StrategyAction.WAIT, ScenarioOutlook.NEUTRAL, listOf(genericBull, genericBear, genericNeutral.copy(active = true)), 0.55,
                    "Hold paper position while close remains inside bracket and structure is not invalidated.", note = "WAIT: an open paper position is being monitored; no new entry is generated.")
            }
        }

        // ---------------------------------------------------------------- direction evaluation
        fun scenarioFor(bull: Boolean, conf: Double, active: Boolean): List<StrategyScenario> = if (bull) {
            listOf(genericBull.copy(active = active, confidence = conf), genericBear, genericNeutral.copy(active = !active))
        } else {
            listOf(genericBull, genericBear.copy(active = active, confidence = conf), genericNeutral.copy(active = !active))
        }

        val bullSetupHard = input.confluence.hasConfluence && structureBias == StructureBias.BULLISH && aboveBothPoc && flowBull && !htfConflictBull
        val bearSetupHard = input.confluence.hasConfluence && structureBias == StructureBias.BEARISH && belowBothPoc && flowBear && !htfConflictBear

        var confidenceBull = 0.42 + 0.16 * input.confluence.totalScore + (if (structureBias == StructureBias.BULLISH) 0.14 else 0.0) +
            (if (htfConfirmBull) 0.10 else if (htf == null) 0.0 else -0.10) + (if (flowBull) (if (flowEstimated) 0.06 else 0.10) else 0.0) +
            (if (bigBull) 0.05 else 0.0) + (if (bigBear) -0.04 else 0.0) + (if (valuesBull) 0.03 else 0.0)
        var confidenceBear = 0.42 + 0.16 * input.confluence.totalScore + (if (structureBias == StructureBias.BEARISH) 0.14 else 0.0) +
            (if (htfConfirmBear) 0.10 else if (htf == null) 0.0 else -0.10) + (if (flowBear) (if (flowEstimated) 0.06 else 0.10) else 0.0) +
            (if (bigBear) 0.05 else 0.0) + (if (bigBull) -0.04 else 0.0) + (if (valuesBear) 0.03 else 0.0)
        if (input.bigTrade?.mode == BigTradeMode.FOREX_PROXY_MODE) { confidenceBull -= 0.05; confidenceBear -= 0.05 }
        confidenceBull = confidenceBull.coerceIn(0.0, 1.0)
        confidenceBear = confidenceBear.coerceIn(0.0, 1.0)

        val setupDirection = when {
            bullSetupHard && confidenceBull >= input.minConfidenceForEntry -> Direction.LONG
            bearSetupHard && confidenceBear >= input.minConfidenceForEntry -> Direction.SHORT
            else -> null
        }
        val setupConfidence = if (setupDirection == Direction.SHORT) confidenceBear else confidenceBull

        // Pending order handling: keep only if same-direction setup still valid; otherwise cancel.
        input.pendingOrder?.let { pending ->
            if (setupDirection == null || pending.side != setupDirection) {
                counter.add("Pending paper order (${pending.side}) is no longer supported by current setup/confidence; cancelling.")
                return finish(StrategyAction.CANCEL, ScenarioOutlook.NEUTRAL, listOf(genericBull, genericBear, genericNeutral.copy(active = true)), 0.5,
                    "Pending order invalidated at close $lastClose.", note = "CANCEL: setup no longer valid for the pending paper order; no live order exists.")
            }
        }

        if (setupDirection == null) {
            val reason = when {
                !input.confluence.hasConfluence -> "Dual-HVN confluence not met."
                !flowAvailable -> "Genuine or classified order flow unavailable."
                structureBias != StructureBias.BULLISH && structureBias != StructureBias.BEARISH -> "Structure is not directional."
                (structureBias == StructureBias.BULLISH && !aboveBothPoc) || (structureBias == StructureBias.BEARISH && !belowBothPoc) -> "Price is not aligned above/below both Profile A and Profile B POC."
                (structureBias == StructureBias.BULLISH && !flowBull) || (structureBias == StructureBias.BEARISH && !flowBear) -> "Order flow (delta/CVD) does not confirm structure."
                (structureBias == StructureBias.BULLISH && htfConflictBull) || (structureBias == StructureBias.BEARISH && htfConflictBear) -> "Higher-timeframe structure conflicts."
                else -> "Confidence ${"%.2f".format(Locale.ROOT, maxOf(confidenceBull, confidenceBear))} is below entry threshold ${input.minConfidenceForEntry}."
            }
            counter.add(reason)
            return finish(StrategyAction.WAIT, ScenarioOutlook.NEUTRAL, listOf(genericBull, genericBear, genericNeutral.copy(active = true, confidence = 0.5)),
                maxOf(confidenceBull, confidenceBear).coerceAtMost(0.59), "No position; wait for aligned Dual-HVN, structure, flow and risk PASS.",
                note = "WAIT: no qualified setup. $reason Big Buy/Big Sell alone never triggers an entry.")
        }

        // ---------------------------------------------------------------- bracket + deterministic risk gate
        val isLong = setupDirection == Direction.LONG
        val tick = input.riskContext?.instrument?.tickSize?.takeIf { it > 0.0 && it.isFinite() }?.let { BigDecimal.valueOf(it) }
            ?: BigDecimal("0.00001")
        fun floorTick(v: BigDecimal): BigDecimal = v.divide(tick, 0, RoundingMode.FLOOR).multiply(tick)
        fun ceilTick(v: BigDecimal): BigDecimal = v.divide(tick, 0, RoundingMode.CEILING).multiply(tick)
        val entry = QuantMath.quantize(lastClose, tick)
        val riskDistance = if (atr != null && atr > BigDecimal.ZERO) atr.multiply(BigDecimal("1.0")) else {
            val range = input.profileA.vah?.subtract(input.profileA.valLevel ?: input.profileA.vah) ?: BigDecimal.ZERO
            if (range > BigDecimal.ZERO) range.multiply(BigDecimal("0.25")) else entry.multiply(BigDecimal("0.002"))
        }
        val rawStop = if (isLong) entry.subtract(riskDistance) else entry.add(riskDistance)
        val stop = if (isLong) {
            // Stop below the nearer of ATR stop and Profile A VAL, with ATR risk as the bound.
            val valStop = input.profileA.valLevel?.takeIf { it < entry } ?: rawStop
            val candidate = floorTick(maxOf(rawStop, valStop))
            if (candidate >= entry) entry.subtract(tick) else candidate
        } else {
            val vahStop = input.profileA.vah?.takeIf { it > entry } ?: rawStop
            val candidate = ceilTick(minOf(rawStop, vahStop))
            if (candidate <= entry) entry.add(tick) else candidate
        }
        val riskPerUnit = entry.subtract(stop).abs()
        val rrTarget = maxOf(input.riskPolicy.minRiskReward, 1.5)
        val exactTarget = if (isLong) entry.add(riskPerUnit.multiply(BigDecimal.valueOf(rrTarget))) else entry.subtract(riskPerUnit.multiply(BigDecimal.valueOf(rrTarget)))
        val target = if (isLong) ceilTick(exactTarget) else floorTick(exactTarget)
        val proposal = RiskProposal(setupDirection, entry, stop, target, null)
        val riskRequest = RiskRequest(
            symbol = input.symbol, direction = setupDirection, entry = entry.toDouble(), stopLoss = stop.toDouble(),
            takeProfit = target.toDouble(), requestedQuantity = null,
        )
        val riskEval = RiskContextEvaluator.evaluate(input.riskContext, riskRequest, input.riskPolicy)
        val riskState = riskEval.risk.state
        riskReasons.addAll(riskEval.risk.reasons)
        riskChecks.addAll(riskEval.risk.checks.map { "${it.name}=${it.status}: ${it.detail}" })
        if (riskEval.missingEvidence.isNotEmpty()) riskReasons.add("Missing risk evidence: ${riskEval.missingEvidence.joinToString(", ")}")
        if (riskEval.blockers.isNotEmpty()) riskReasons.addAll(riskEval.blockers)
        val rrRatio = riskEval.risk.riskRewardRatio
        val validBracket = rrRatio != null && rrRatio >= input.riskPolicy.minRiskReward - 1e-9
        evidence.add("Proposed paper bracket: ${setupDirection.name} entry ${entry.toPlainString()}, stop ${stop.toPlainString()}, target ${target.toPlainString()}, R:R ${rrRatio?.let { "%.2f".format(Locale.ROOT, it) } ?: "n/a"} (ATR($ATR_PERIOD)=${atr?.toPlainString() ?: "n/a"}).")
        evidence.add("Deterministic Risk Engine verdict: ${riskState.name}; context source ${riskEval.contextSource}; context complete=${riskEval.contextComplete}.")

        val scenarios = scenarioFor(isLong, setupConfidence, active = true)
        if (riskState != RiskState.PASS) {
            counter.add("Risk Engine veto: $riskState. UNKNOWN/BLOCKED/WARNING do not permit paper entry; RiskEngine has final authority.")
            return finish(StrategyAction.WAIT, if (isLong) ScenarioOutlook.BULLISH else ScenarioOutlook.BEARISH, scenarios, setupConfidence,
                if (isLong) "Invalid below stop ${stop.toPlainString()} or on Risk Engine veto." else "Invalid above stop ${stop.toPlainString()} or on Risk Engine veto.",
                riskStatus = riskState, riskProposal = proposal, rr = riskEval.risk.riskRewardRatio,
                note = "WAIT: setup qualified but Risk Engine returned $riskState; entry vetoed. ${riskEval.risk.reasons.joinToString(" ")}")
        }
        if (!validBracket) {
            counter.add("Risk/reward validation failed; bracket rejected.")
            return finish(StrategyAction.WAIT, if (isLong) ScenarioOutlook.BULLISH else ScenarioOutlook.BEARISH, scenarios, setupConfidence,
                "Invalid bracket.", riskStatus = riskState, riskProposal = proposal, rr = riskEval.risk.riskRewardRatio,
                note = "WAIT: Risk Engine bracket validation did not pass.")
        }
        if (input.pendingOrder != null) {
            evidence.add("Existing pending paper order (${input.pendingOrder.side}) remains valid; not duplicated.")
            return finish(StrategyAction.WAIT, if (isLong) ScenarioOutlook.BULLISH else ScenarioOutlook.BEARISH, scenarios, setupConfidence,
                if (isLong) "Invalid below ${stop.toPlainString()}." else "Invalid above ${stop.toPlainString()}.",
                riskStatus = riskState, riskProposal = proposal, rr = riskEval.risk.riskRewardRatio,
                note = "WAIT: pending paper order supported by current setup and Risk Engine PASS; no duplicate entry.")
        }
        evidence.add("Risk Engine final authority: PASS. Simulated paper entry only; no brokerage or real-money execution path exists.")
        return finish(StrategyAction.ENTER_PAPER, if (isLong) ScenarioOutlook.BULLISH else ScenarioOutlook.BEARISH, scenarios, setupConfidence,
            if (isLong) "Invalidation: close below ${stop.toPlainString()} (stop) or structure flips BEARISH." else "Invalidation: close above ${stop.toPlainString()} (stop) or structure flips BULLISH.",
            riskStatus = riskState, riskProposal = proposal, rr = riskEval.risk.riskRewardRatio,
            note = "ENTER_PAPER: Dual-HVN confluence + structure + order-flow confirmation + confidence ${"%.2f".format(Locale.ROOT, setupConfidence)} and Risk PASS. Simulated paper only.")
    }

    private fun aggregateQuality(input: AdaptiveStrategyInput, bars: List<QuantBar>): QuantDataQuality {
        val qualities = listOfNotNull(
            input.provenanceQuality(), input.footprint?.quality, input.bigTrade?.dataQuality,
            input.profileA?.provenance?.firstOrNull()?.quality, input.profileB?.provenance?.firstOrNull()?.quality,
        )
        if (bars.isEmpty() || input.profileA == null || input.profileB == null) return QuantDataQuality.UNKNOWN
        return when {
            qualities.isEmpty() -> QuantDataQuality.UNKNOWN
            input.footprint?.approximationUsed == true -> QuantDataQuality.DEGRADED
            QuantDataQuality.UNAVAILABLE in qualities || QuantDataQuality.UNKNOWN in qualities -> QuantDataQuality.DEGRADED
            QuantDataQuality.DEGRADED in qualities -> QuantDataQuality.DEGRADED
            else -> QuantDataQuality.GOOD
        }
    }

    private fun AdaptiveStrategyInput.provenanceQuality(): QuantDataQuality? =
        bars.firstOrNull()?.provenance?.quality

    private fun atr(bars: List<QuantBar>, period: Int): BigDecimal? {
        if (bars.size < period + 1) return null
        val recent = bars.takeLast(period + 1)
        var sum = BigDecimal.ZERO
        for (i in 1 until recent.size) {
            val cur = recent[i]; val prev = recent[i - 1]
            val tr = maxOf(
                cur.high.subtract(cur.low),
                cur.high.subtract(prev.close).abs(),
                cur.low.subtract(prev.close).abs(),
            )
            sum = sum.add(tr)
        }
        return sum.divide(BigDecimal(period), QuantMath.MC)
    }

    private fun summarizeProfile(p: VolumeProfile?): String {
        if (p == null) return "Unavailable"
        return "${p.windowLabel}: POC ${p.poc?.toPlainString() ?: "n/a"}, VAH ${p.vah?.toPlainString() ?: "n/a"}, VAL ${p.valLevel?.toPlainString() ?: "n/a"}, HVN ${p.hvn.size}, LVN ${p.lvn.size}, total volume ${p.totalVolume.toPlainString()}, stability ${"%.2f".format(Locale.ROOT, p.stabilityScore)}, confidence ${"%.2f".format(Locale.ROOT, p.confidence)}, approximation=${p.approximation}"
    }

    private fun summarizeStructure(s: MarketStructureSnapshot?): String {
        if (s == null) return "NOT_AVAILABLE"
        return "${s.timeframeLabel} bars=${s.barCount} asOfIndex=${s.asOfIndex}: bias ${s.bias.label}, BOS ${s.bos.size}, CHoCH ${s.choch.size}, MSS ${s.mss.size}, sweeps ${s.liquiditySweeps.size}, breakouts ${s.breakouts.size}, failed ${s.failedBreakouts.size}, reclaims ${s.reclaims.size}, MTF ${s.multiTimeframeAlignment}, HTF ${s.higherTimeframeConfirmation}"
    }
}
