package com.fot.core.p23.v3

import com.fot.core.autonomous.ai.RiskEngine
import com.fot.core.marketdata.SeriesSnapshot
import com.fot.core.p23.common.IntegrationStatus
import com.fot.core.p23.marketdata.CanonicalDataset
import com.fot.core.p23.marketdata.DataFeedMode
import com.fot.core.p23.marketdata.DataProvenance
import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.p23.marketdata.LegacyMarketDataBridge
import com.fot.core.p23.marketdata.ProviderHealth
import com.fot.core.p23.quant.QuantMarketType
import java.security.MessageDigest

/**
 * Required V3 data-stream states. The resolver never promotes a synthetic, proxy or unknown
 * stream to LIVE. Every engine/report in V3 carries one of these states.
 */
enum class StreamState(val label: String) {
    LIVE("LIVE"),
    HISTORICAL("HISTORICAL"),
    SYNTHETIC("SYNTHETIC"),
    DEGRADED("DEGRADED"),
    STALE("STALE"),
    UNAVAILABLE("UNAVAILABLE"),
    NOT_CONFIGURED("NOT_CONFIGURED"),
    BLOCKED("BLOCKED"),
}

/** Maps canonical datasets/provider health onto the honest V3 stream states. */
object StreamStateResolver {
    fun fromDataset(dataset: CanonicalDataset): StreamState {
        if (dataset.quality == DataQualityState.NOT_CONFIGURED) return StreamState.NOT_CONFIGURED
        if (dataset.candles.isEmpty()) return StreamState.UNAVAILABLE
        if (dataset.quality == DataQualityState.STALE || dataset.qualityReport.stale) return StreamState.STALE
        if (dataset.isSynthetic || dataset.quality == DataQualityState.SYNTHETIC || dataset.mode == DataFeedMode.SYNTHETIC) {
            return StreamState.SYNTHETIC
        }
        if (dataset.qualityReport.invalidValueCount > 0 || dataset.quality == DataQualityState.INVALID) return StreamState.DEGRADED
        if (dataset.quality == DataQualityState.VALID) {
            return if (dataset.mode == DataFeedMode.STREAMING) StreamState.LIVE else StreamState.HISTORICAL
        }
        return StreamState.DEGRADED
    }

    fun fromSeriesSnapshot(snapshot: SeriesSnapshot, nowMs: Long): StreamState =
        fromDataset(LegacyMarketDataBridge.fromSeriesSnapshot(snapshot, nowMs))

    fun fromProviderHealth(health: ProviderHealth): StreamState = when (health.status) {
        IntegrationStatus.NOT_CONFIGURED -> StreamState.NOT_CONFIGURED
        IntegrationStatus.BLOCKED -> StreamState.BLOCKED
        IntegrationStatus.UNAVAILABLE -> StreamState.UNAVAILABLE
        else -> when (health.connection) {
            com.fot.core.p23.marketdata.ProviderConnectionState.CONNECTED ->
                if (health.liveEvidence) StreamState.LIVE else StreamState.DEGRADED
            com.fot.core.p23.marketdata.ProviderConnectionState.DISCONNECTED,
            com.fot.core.p23.marketdata.ProviderConnectionState.ERROR -> StreamState.UNAVAILABLE
            com.fot.core.p23.marketdata.ProviderConnectionState.NOT_CONFIGURED -> StreamState.NOT_CONFIGURED
            else -> StreamState.DEGRADED
        }
    }
}

/**
 * Confidence semantics shared by V3 outputs. Scores are deterministic heuristic/evidence scores.
 * They are never calibrated probabilities of profit.
 */
data class ConfidenceSemantics(
    val uncalibrated: Boolean = true,
    val probabilityOfProfit: Boolean = false,
    val note: String = "Uncalibrated deterministic heuristic/evidence confidence; not a probability of profit.",
)

/** Versioned, immutable contract header required on every V3 intelligence output. */
data class IntelligenceContractHeader(
    val contractVersion: String = CONTRACT_VERSION,
    val engineVersion: String,
    val timestampMs: Long,
    val market: QuantMarketType?,
    val instrument: String,
    val timeframe: String,
    val provenance: DataProvenance?,
    val dataQuality: DataQualityState,
    val streamState: StreamState,
    val confidenceSemantics: ConfidenceSemantics = ConfidenceSemantics(),
    val errorStates: List<String> = emptyList(),
) {
    companion object {
        const val CONTRACT_VERSION = "fot-v3-intelligence-contract/1"
    }
}

/** Engine/version identifiers recorded in traces and experiment manifests. */
object EngineVersions {
    const val MARKET_DATA = "FOT-P2.3-canonical-market-data/1"
    const val FOOTPRINT = "FOT-P2.3.1-footprint/1"
    const val BIG_TRADE = "FOT-P2.3.1-big-trade/1"
    const val DUAL_HVN = "FOT-P2.3.1-dual-hvn/1"
    const val ORDER_FLOW = "FOT-P2.3.1-order-flow/2"
    const val STRUCTURE = "FOT-SMC-detector/1+P2.3.1-adapter/1"
    const val STRATEGY = "AdaptiveDualHvnBigTradeStrategy/2.3.1"
    const val RISK = RiskEngine.POLICY_VERSION
    const val TEMPLATE_REGISTRY = "FOT-V3-unified-template-registry/1"
    const val TEMPLATE_RESOLVER = "FOT-V3-template-resolver/1"
    const val RESEARCH = "FOT-P2.3.1-institutional-backtest/2+FOT-V3-research-evolution/1"
    const val COORDINATOR = "FOT-V3-intelligence-coordinator/1"

    val all: Map<String, String> = linkedMapOf(
        "marketData" to MARKET_DATA,
        "footprint" to FOOTPRINT,
        "bigTrade" to BIG_TRADE,
        "dualHvn" to DUAL_HVN,
        "orderFlow" to ORDER_FLOW,
        "structure" to STRUCTURE,
        "strategy" to STRATEGY,
        "risk" to RISK,
        "templateRegistry" to TEMPLATE_REGISTRY,
        "templateResolver" to TEMPLATE_RESOLVER,
        "research" to RESEARCH,
        "coordinator" to COORDINATOR,
    )

    /** Engine tokens implemented and wired in this module (not live/provider connectivity). */
    val implementedEngines: Set<String> = linkedSetOf(
        "FotChartCanvas",
        "FotChartState",
        "SmcDetector",
        "MarketStructureAdapter",
        "VolumeProfileEngine",
        "DualHvnEngine",
        "FootprintEngine",
        "BigTradeEngine",
        "OrderFlowAnalytics",
        "DomAnalyticsEngine",
        "LiquidityHeatmapEngine",
        "Indicators",
        "IndicatorRegistry",
        "DeterministicIntelligenceEngine",
        "HigherTimeframeSeries",
        "SharedExecutionEngine",
        "InstitutionalBacktester",
        "RiskEngine",
        "TemplateOsService",
        "UnifiedTemplateRegistry",
    )
}

/** Deterministic SHA-256 helper used for reproducibility hashes/ids. */
object V3Hash {
    fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
