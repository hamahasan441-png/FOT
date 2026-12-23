package com.fot.core.p23.v4

import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.p23.quant.BacktestVariant
import com.fot.core.p23.quant.BigTradeMode
import com.fot.core.p23.quant.InstitutionalReplayDataset
import com.fot.core.p23.quant.ProfileConfluence
import com.fot.core.p23.quant.QuantDataQuality
import com.fot.core.p23.quant.ReplayStepReport
import com.fot.core.p23.quant.SideClassificationLabel
import com.fot.core.p23.quant.StructureBias
import com.fot.core.p23.v3.ProfileABSnapshot

/** Data provenance for order-flow-like evidence. Real trade/book data is never fabricated. */
enum class OrderFlowProvenance(val label: String) {
    REAL_TRADE_DATA("Real trade data"),
    REAL_ORDER_BOOK("Real order book"),
    OHLCV_PROXY("OHLCV proxy"),
    SYNTHETIC_DATA("Synthetic fixture data"),
    UNAVAILABLE("Unavailable"),
}

enum class ProfileComparisonStatusV4(val label: String) {
    CONFLUENT("Confluent"),
    DIVERGENT("Divergent"),
    NEUTRAL("Neutral / partial overlap"),
    INSUFFICIENT_DATA("Insufficient data"),
}

data class OrderFlowSnapshotV4(
    val footprintProvenance: OrderFlowProvenance,
    val bigTradeProvenance: OrderFlowProvenance,
    val orderBookProvenance: OrderFlowProvenance,
    val orderFlowProvenance: OrderFlowProvenance,
    val orderFlowClassification: String,
    val footprintSummary: String,
    val bigTradeSummary: String,
    val orderFlowSummary: String,
    val profileComparisonStatus: ProfileComparisonStatusV4,
    val profileConfluenceScore: Double?,
    val profileDivergencePct: Double?,
    val profileValueAreaOverlapPct: Double?,
    val warnings: List<String>,
    val notes: List<String>,
)

data class MarketIntelligenceContextV4(
    val symbol: String,
    val timeframe: String,
    val marketType: String,
    val asOfMs: Long,
    val stepIndex: Int,
    val dataQuality: DataQualityState,
    val quantDataQuality: QuantDataQuality,
    val regime: RegimeAssessmentV4,
    val structureBias: String,
    val structureEventCount: Int,
    val structureSummary: String,
    val profileComparisonStatus: ProfileComparisonStatusV4,
    val profileASummary: String,
    val profileBSummary: String,
    val profileWarnings: List<String>,
    val orderFlow: OrderFlowSnapshotV4,
    val dataModeNotes: List<String>,
    val notes: List<String>,
)

/**
 * Composes existing V3/domain outputs (ProfileABIntelligence, InstitutionalReplayEngine, V3
 * structure), adding typed provenance, profile comparison status and market-regime context.
 * No new market, profile, footprint, order-flow or big-trade engine is created here.
 */
object V4MarketIntelligence {
    const val ENGINE_VERSION = "FOT-V4-market-intelligence/1"

    fun evaluate(
        dataset: InstitutionalReplayDataset,
        step: ReplayStepReport,
        profile: ProfileABSnapshot,
        regime: RegimeAssessmentV4,
        dataQuality: DataQualityState,
    ): MarketIntelligenceContextV4 {
        val warnings = ArrayList<String>()
        val notes = ArrayList<String>()

        val footprintProvenance = when {
            step.footprint == null -> OrderFlowProvenance.UNAVAILABLE
            step.footprint.approximationUsed -> if (dataset.isSynthetic) OrderFlowProvenance.SYNTHETIC_DATA else OrderFlowProvenance.OHLCV_PROXY
            dataset.trades.isNotEmpty() -> OrderFlowProvenance.REAL_TRADE_DATA
            else -> if (dataset.isSynthetic) OrderFlowProvenance.SYNTHETIC_DATA else OrderFlowProvenance.UNAVAILABLE
        }
        val bigTrade = step.bigTrade
        val bigTradeProvenance = when {
            bigTrade == null || bigTrade.mode == BigTradeMode.UNAVAILABLE_MODE -> OrderFlowProvenance.UNAVAILABLE
            bigTrade.isTrueTradeData -> OrderFlowProvenance.REAL_TRADE_DATA
            bigTrade.mode == BigTradeMode.FOREX_PROXY_MODE -> if (dataset.isSynthetic) OrderFlowProvenance.SYNTHETIC_DATA else OrderFlowProvenance.OHLCV_PROXY
            else -> if (dataset.isSynthetic) OrderFlowProvenance.SYNTHETIC_DATA else OrderFlowProvenance.UNAVAILABLE
        }
        val usableBooks = dataset.bookSnapshots.filter { it.timestampMs <= step.asOfMs && it.isUsable }
        val orderBookProvenance = when {
            usableBooks.isNotEmpty() -> if (usableBooks.any { it.provenance.isSynthetic }) OrderFlowProvenance.SYNTHETIC_DATA else OrderFlowProvenance.REAL_ORDER_BOOK
            step.dom?.available == true -> if (dataset.isSynthetic) OrderFlowProvenance.SYNTHETIC_DATA else OrderFlowProvenance.REAL_ORDER_BOOK
            else -> OrderFlowProvenance.UNAVAILABLE
        }
        val of = step.orderFlow
        val orderFlowProvenance = when {
            of == null || of.classification == SideClassificationLabel.UNAVAILABLE -> OrderFlowProvenance.UNAVAILABLE
            (dataset.trades.isNotEmpty() || step.footprint?.barSidesStated == true) && !of.isProxy && of.classification == SideClassificationLabel.PROVIDER_VERIFIED ->
                if (dataset.isSynthetic) OrderFlowProvenance.SYNTHETIC_DATA else OrderFlowProvenance.REAL_TRADE_DATA
            dataset.isSynthetic -> OrderFlowProvenance.SYNTHETIC_DATA
            else -> OrderFlowProvenance.OHLCV_PROXY
        }
        val footprintSummary = when {
            step.footprint == null -> "Footprint UNAVAILABLE."
            step.footprint.approximationUsed -> "Footprint OHLCV approximation (not Bid x Ask); ${if (step.footprint.barSidesStated) "delta/CVD stated by the exchange for whole bars" else "delta/CVD/aggressor unavailable"}; quality=${step.footprint.quality.label}; provenance=$footprintProvenance."
            else -> "Genuine trade-event footprint bars=${step.footprint.bars.size}, accepted=${step.footprint.acceptedEventCount}, quality=${step.footprint.quality.label}, provenance=$footprintProvenance."
        }
        val bigTradeSummary = when {
            bigTrade == null -> "Big Trade UNAVAILABLE."
            else -> "Big Trade mode=${bigTrade.mode.name}, isTrueTradeData=${bigTrade.isTrueTradeData}, proxyUsed=${bigTrade.proxyUsed}, quality=${bigTrade.dataQuality.label}; provenance=$bigTradeProvenance."
        }
        val orderFlowSummary = when {
            of == null -> "Order flow UNAVAILABLE."
            else -> "Order flow classification=${of.classification.name}, proxy=${of.isProxy}, sessionDelta=${of.cvd.sessionDelta.toPlainString()}, netDelta=${of.aggression.netDelta.toPlainString()}, absorptionHypotheses=${of.absorptionEvents.size}; provenance=$orderFlowProvenance. Hypotheses remain unconfirmed."
        }
        val confluence = profile.comparison.confluence ?: step.confluence
        val status = profileComparisonStatus(profile, confluence)
        val pA = profile.profileA
        val pB = profile.profileB
        val profileASummary = if (pA == null) "Profile A UNAVAILABLE." else
            "Profile A (${pA.windowLabel}/${pA.windowId}): POC=${pA.poc?.toPlainString()}, VAH=${pA.vah?.toPlainString()}, VAL=${pA.valLevel?.toPlainString()}, HVN=${pA.hvn.size}, LVN=${pA.lvn.size}, approximation=${pA.approximation}, version=${pA.version}, computedAtMs=${pA.computedAtMs}."
        val profileBSummary = if (pB == null) "Profile B UNAVAILABLE." else
            "Profile B (${pB.windowLabel}/${pB.windowId}): POC=${pB.poc?.toPlainString()}, VAH=${pB.vah?.toPlainString()}, VAL=${pB.valLevel?.toPlainString()}, HVN=${pB.hvn.size}, LVN=${pB.lvn.size}, approximation=${pB.approximation}, version=${pB.version}, computedAtMs=${pB.computedAtMs}."
        if (pA?.approximation == true || pB?.approximation == true) {
            notes.add("Volume profiles use OHLCV uniform-range approximation when no trade events are supplied; not trade-by-trade volume.")
        }
        warnings.addAll(profile.warnings)
        warnings.addAll(step.dataModeNotes.filter { it.contains("UNAVAILABLE", true) || it.contains("approximation", true) || it.contains("proxy", true) })
        warnings.addAll(bigTrade?.warnings.orEmpty())
        warnings.addAll(of?.warnings.orEmpty().take(4))
        if (orderBookProvenance == OrderFlowProvenance.UNAVAILABLE) {
            notes.add("Order book / DOM / historical heatmap UNAVAILABLE: no captured synchronized book snapshots; never reconstructed from candles.")
        }
        if (footprintProvenance != OrderFlowProvenance.REAL_TRADE_DATA) {
            notes.add("Footprint provenance=$footprintProvenance: not genuine Bid x Ask trade data.")
        }
        if (bigTradeProvenance != OrderFlowProvenance.REAL_TRADE_DATA) {
            notes.add("Big Trade provenance=$bigTradeProvenance: not provider-verified real Big Trade data.")
        }
        if (status == ProfileComparisonStatusV4.INSUFFICIENT_DATA) {
            warnings.add("Profile A/B comparison INSUFFICIENT_DATA; confluence is not claimed.")
        }
        val structure = step.structure
        val structureSummary = buildString {
            append("structure bias=${structure.bias.name}; swings=${structure.swings.size}; BOS=${structure.bos.size}; CHoCH=${structure.choch.size}; ")
            append("confirmation=closed-bar point-in-time (asOfIndex=${structure.asOfIndex}/${structure.barCount}); ")
            append("alignment=${structure.multiTimeframeAlignment}; htfConfirmation=${structure.higherTimeframeConfirmation}; ")
            append("note=${structure.note.take(160)}")
        }
        val quantQuality = when {
            dataQuality == DataQualityState.VALID && !dataset.isSynthetic -> QuantDataQuality.GOOD
            dataQuality == DataQualityState.VALID && dataset.isSynthetic -> QuantDataQuality.DEGRADED
            dataQuality == DataQualityState.SYNTHETIC -> QuantDataQuality.DEGRADED
            dataQuality == DataQualityState.STALE -> QuantDataQuality.DEGRADED
            dataQuality == DataQualityState.INVALID -> QuantDataQuality.UNAVAILABLE
            else -> QuantDataQuality.UNKNOWN
        }
        return MarketIntelligenceContextV4(
            symbol = dataset.symbol,
            timeframe = dataset.timeframe.label,
            marketType = dataset.marketType.name,
            asOfMs = step.asOfMs,
            stepIndex = step.index,
            dataQuality = dataQuality,
            quantDataQuality = quantQuality,
            regime = regime,
            structureBias = structure.bias.name,
            structureEventCount = structure.events.size,
            structureSummary = structureSummary,
            profileComparisonStatus = status,
            profileASummary = profileASummary,
            profileBSummary = profileBSummary,
            profileWarnings = profile.warnings,
            orderFlow = OrderFlowSnapshotV4(
                footprintProvenance = footprintProvenance,
                bigTradeProvenance = bigTradeProvenance,
                orderBookProvenance = orderBookProvenance,
                orderFlowProvenance = orderFlowProvenance,
                orderFlowClassification = of?.classification?.name ?: "UNAVAILABLE",
                footprintSummary = footprintSummary,
                bigTradeSummary = bigTradeSummary,
                orderFlowSummary = orderFlowSummary,
                profileComparisonStatus = status,
                profileConfluenceScore = confluence?.totalScore ?: profile.comparison.confluenceScore,
                profileDivergencePct = confluence?.divergencePct,
                profileValueAreaOverlapPct = confluence?.valueAreaOverlapPct,
                warnings = warnings.distinct(),
                notes = notes.distinct(),
            ),
            dataModeNotes = step.dataModeNotes,
            notes = notes.distinct(),
        )
    }

    fun profileComparisonStatus(profile: ProfileABSnapshot, confluence: ProfileConfluence? = profile.comparison.confluence): ProfileComparisonStatusV4 = when {
        profile.profileA == null || profile.profileB == null || confluence == null -> ProfileComparisonStatusV4.INSUFFICIENT_DATA
        profile.comparison.status == "CONFLUENT" || confluence.hasConfluence -> ProfileComparisonStatusV4.CONFLUENT
        confluence.valueAreaOverlapPct >= 50.0 -> ProfileComparisonStatusV4.NEUTRAL
        else -> ProfileComparisonStatusV4.DIVERGENT
    }

    fun structureStance(bias: String): Int = when (StructureBias.entries.firstOrNull { it.name == bias } ?: StructureBias.NEUTRAL) {
        StructureBias.BULLISH -> 1
        StructureBias.BEARISH -> -1
        else -> 0
    }
}
