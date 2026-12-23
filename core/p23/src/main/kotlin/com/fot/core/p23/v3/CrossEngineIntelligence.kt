package com.fot.core.p23.v3

import com.fot.core.autonomous.ai.RiskState
import com.fot.core.p23.quant.BigTradeMode
import com.fot.core.p23.quant.QuantDataQuality
import com.fot.core.p23.quant.ReplayStepReport
import com.fot.core.p23.quant.SideClassificationLabel
import com.fot.core.p23.quant.StrategyAction
import com.fot.core.p23.quant.StrategyDecision
import com.fot.core.p23.quant.StructureBias
import java.math.BigDecimal
import java.util.Locale

enum class CrossEngineOutcome { ENTER_PAPER, WAIT, REJECT, NO_DECISION, BLOCKED, UNKNOWN }

data class CrossEngineResult(
    val outcome: CrossEngineOutcome,
    val decisionId: String?,
    val timestampMs: Long,
    val supportingEvidence: List<String>,
    val contradictoryEvidence: List<String>,
    val missingEvidence: List<String>,
    val dataQuality: QuantDataQuality,
    val engineVersions: Map<String, String>,
    val invalidationConditions: List<String>,
    val riskDecision: String,
    val riskStatus: String?,
    val riskVetoApplied: Boolean,
    val explanation: String,
    val sourceAction: String?,
    val confidenceSemantics: String = "Deterministic evidence aggregation; no probability of profit is produced.",
)

/**
 * Coordinated cross-engine evidence model for Dual HVN + Big Trade + Footprint + Order Flow +
 * Market Structure + Risk. It never upgrades an action into ENTER_PAPER on its own, and a Risk
 * Engine BLOCKED verdict always produces BLOCKED regardless of other engine evidence.
 */
object CrossEngineAggregator {
    fun evaluate(
        step: ReplayStepReport,
        decision: StrategyDecision?,
        dataQualityOverride: QuantDataQuality? = null,
        engineVersions: Map<String, String> = EngineVersions.all,
    ): CrossEngineResult {
        val supporting = ArrayList<String>()
        val contradictory = ArrayList<String>()
        val missing = ArrayList<String>()

        val a = step.profileA
        val b = step.profileB
        if (a != null && a.poc != null) {
            supporting.add("Profile A (${a.windowId}, v${a.version}) POC=${a.poc.toPlainString()}, VAH=${a.vah?.toPlainString()}, VAL=${a.valLevel?.toPlainString()}, approximation=${a.approximation}.")
        } else missing.add("Profile A unavailable.")
        if (b != null && b.poc != null) {
            supporting.add("Profile B (${b.windowId}, v${b.version}) POC=${b.poc.toPlainString()}, VAH=${b.vah?.toPlainString()}, VAL=${b.valLevel?.toPlainString()}, adaptiveTransition=${step.adaptiveProfile?.auditEntry?.transition?.name}.")
        } else missing.add("Profile B unavailable.")
        val conf = step.confluence
        if (conf != null) {
            if (conf.hasConfluence) supporting.add("Dual-HVN confluence met: score=${"%.3f".format(Locale.ROOT, conf.totalScore)}, value overlap=${"%.1f".format(Locale.ROOT, conf.valueAreaOverlapPct)}%.")
            else contradictory.add("Dual-HVN confluence not met / profile divergence: score=${"%.3f".format(Locale.ROOT, conf.totalScore)}.")
        } else missing.add("Profile confluence not computed.")

        step.footprint?.let { fp ->
            if (fp.approximationUsed) {
                missing.add("Genuine Bid x Ask footprint missing: OHLCV volume approximation only; " +
                    if (fp.barSidesStated) "buy and sell volume are known for whole bars, not by price." else "verified delta/aggressor flow is unavailable.")
            } else {
                supporting.add("Footprint genuine trade-event bars=${fp.bars.size}, quality=${fp.quality.label}, accepted=${fp.acceptedEventCount}, duplicates=${fp.duplicateCount}, invalid=${fp.invalidCount}, gaps=${fp.sequenceGapCount}.")
            }
        } ?: missing.add("Footprint result unavailable.")

        step.orderFlow?.let { of ->
            when (of.classification) {
                SideClassificationLabel.UNAVAILABLE -> missing.add("Order flow UNAVAILABLE: ${of.classificationNote}.")
                else -> {
                    val line = "Order flow (${of.classification.name}): sessionDelta=${of.cvd.sessionDelta.toPlainString()}, cumulativeDelta=${of.cvd.cumulativeDelta.toPlainString()}, netDelta=${of.aggression.netDelta.toPlainString()}, dominant=${of.aggression.dominantSide.name}, divergence=${of.cvd.divergence.name}."
                    supporting.add(line)
                    if (of.classification == SideClassificationLabel.ESTIMATED) missing.add("Order-flow aggressor classification is ESTIMATED, not provider verified.")
                    if (of.isProxy) missing.add("Order-flow input is proxy/OHLCV-derived; not genuine trade flow.")
                }
            }
        } ?: missing.add("Order flow unavailable.")

        step.bigTrade?.let { bt ->
            when (bt.mode) {
                BigTradeMode.VERIFIED_TRADE_MODE -> {
                    supporting.add("Big Trade VERIFIED_TRADE_MODE: bigBuy=${bt.metrics.bigBuyCount}, bigSell=${bt.metrics.bigSellCount}, netDelta=${bt.metrics.netDelta.toPlainString()}, isTrueTradeData=${bt.isTrueTradeData}.")
                    if (!bt.isTrueTradeData) missing.add("Big Trade events carry synthetic/non-live provenance; not live market trade data.")
                }
                BigTradeMode.FOREX_PROXY_MODE -> missing.add("Verified trade-level Big Trade missing: FOREX_PROXY_MODE is broker tick/bar volume proxy only, not centralized Forex volume or institutional identity.")
                BigTradeMode.UNAVAILABLE_MODE -> missing.add("Big Trade UNAVAILABLE: ${bt.warnings.firstOrNull() ?: "no verified trade stream"}.")
            }
        } ?: missing.add("Big Trade result unavailable.")

        val structure = step.structure
        supporting.add("Structure ${structure.timeframeLabel}: bias=${structure.bias.name}, BOS=${structure.bos.size}, CHoCH=${structure.choch.size}, MSS=${structure.mss.size}, sweeps=${structure.liquiditySweeps.size}, MTF=${structure.multiTimeframeAlignment}, HTF=${structure.higherTimeframeConfirmation}.")
        if (structure.bias == StructureBias.UNKNOWN) missing.add("Market structure bias is UNKNOWN.")
        val bigNet = step.bigTrade?.metrics?.netDelta
        if (structure.bias == StructureBias.BULLISH && bigNet != null && bigNet < BigDecimal.ZERO) {
            contradictory.add("Big Trade net delta is negative while structure is BULLISH (possible absorption hypothesis, unconfirmed).")
        }
        if (structure.bias == StructureBias.BEARISH && bigNet != null && bigNet > BigDecimal.ZERO) {
            contradictory.add("Big Trade net delta is positive while structure is BEARISH (possible absorption hypothesis, unconfirmed).")
        }
        val flowNet = step.orderFlow?.aggression?.netDelta
        if (flowNet != null) {
            if (structure.bias == StructureBias.BULLISH && flowNet < BigDecimal.ZERO) contradictory.add("Order-flow net delta is negative against BULLISH structure.")
            if (structure.bias == StructureBias.BEARISH && flowNet > BigDecimal.ZERO) contradictory.add("Order-flow net delta is positive against BEARISH structure.")
        }
        if (conf != null && !conf.hasConfluence) contradictory.add("Profile A/B divergence is contradictory to a confluence-based entry.")
        if (step.dom?.available != true) missing.add("DOM unavailable: no captured synchronized order-book snapshot; never reconstructed from candles.")
        if (step.heatmap?.historyAvailable != true) missing.add("Liquidity heatmap historical depth unavailable: no captured book events.")

        val quality = dataQualityOverride ?: decision?.dataQuality ?: step.footprint?.quality ?: step.bigTrade?.dataQuality ?: QuantDataQuality.UNKNOWN
        val risk = decision?.riskStatus
        val riskVeto = risk == RiskState.BLOCKED
        val outcome = when {
            riskVeto -> CrossEngineOutcome.BLOCKED
            decision == null -> if (quality == QuantDataQuality.UNAVAILABLE || quality == QuantDataQuality.UNKNOWN) CrossEngineOutcome.UNKNOWN else CrossEngineOutcome.NO_DECISION
            else -> when (decision.action) {
                StrategyAction.ENTER_PAPER -> when (risk) {
                    RiskState.PASS -> if (quality == QuantDataQuality.UNAVAILABLE || quality == QuantDataQuality.UNKNOWN) CrossEngineOutcome.UNKNOWN else CrossEngineOutcome.ENTER_PAPER
                    RiskState.BLOCKED -> CrossEngineOutcome.BLOCKED
                    RiskState.UNKNOWN -> CrossEngineOutcome.UNKNOWN
                    else -> CrossEngineOutcome.WAIT
                }
                StrategyAction.WAIT -> CrossEngineOutcome.WAIT
                StrategyAction.ABSTAIN -> CrossEngineOutcome.NO_DECISION
                StrategyAction.CANCEL -> CrossEngineOutcome.REJECT
                StrategyAction.EXIT_PAPER -> CrossEngineOutcome.WAIT
            }
        }
        val riskDecision = if (decision == null) {
            "No strategy decision supplied; Risk Engine evaluation not available."
        } else {
            "RiskEngine ${risk?.name}: ${decision.riskReasons.joinToString(" ").take(320).ifBlank { "no blocking reasons recorded" }} (policy=${EngineVersions.RISK}, deterministic final authority)."
        }
        val invalidation = buildList {
            addAll(decision?.invalidation?.split('.', ';')?.map { it.trim() }?.filter { it.isNotBlank() } ?: emptyList())
            if (structure.bias != StructureBias.UNKNOWN) add("Structure bias ${structure.bias.name} flips on a confirmed close beyond the opposite swing.")
            if (a?.valLevel != null) add("Close below Profile A VAL ${a.valLevel.toPlainString()} / above VAH ${a.vah?.toPlainString()} invalidates the current value-area context.")
            add("Any change to Risk Engine state (PASS -> UNKNOWN/BLOCKED) or data-quality degradation invalidates this decision.")
        }.distinct()
        val explanation = buildString {
            append("Outcome=${outcome.name}")
            decision?.let { append(" from strategy action ${it.action.name} (${it.strategyId} v${it.strategyVersion}, risk=${risk?.name}).") } ?: append(": no strategy decision available.")
            if (riskVeto) append(" Risk Engine BLOCKED has final veto; no engine may override it.")
            if (outcome == CrossEngineOutcome.ENTER_PAPER) append(" ENTER_PAPER is simulated paper only; no live order path exists.")
            append(" Supporting=${supporting.size}, contradictory=${contradictory.size}, missing=${missing.size}; dataQuality=${quality.label}.")
        }
        return CrossEngineResult(
            outcome = outcome,
            decisionId = decision?.decisionId,
            timestampMs = step.asOfMs,
            supportingEvidence = supporting.distinct(),
            contradictoryEvidence = contradictory.distinct(),
            missingEvidence = missing.distinct(),
            dataQuality = quality,
            engineVersions = engineVersions,
            invalidationConditions = invalidation,
            riskDecision = riskDecision,
            riskStatus = risk?.name,
            riskVetoApplied = riskVeto,
            explanation = explanation,
            sourceAction = decision?.action?.name,
        )
    }
}
