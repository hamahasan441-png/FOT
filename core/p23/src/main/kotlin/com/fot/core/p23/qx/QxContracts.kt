package com.fot.core.p23.qx

import com.fot.core.autonomous.ai.RiskEvaluation
import com.fot.core.autonomous.ai.RiskInput
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.DataQualityState
import kotlinx.serialization.Serializable

/** Source declaration, not provider authentication or a licence attestation. */
@Serializable
enum class QxSourceKind {
    DECLARED_HISTORICAL, SYNTHETIC_DEMO, UNVERIFIED_LIVE,
    /** Finished candles that FOT itself requested from the public API of the exchange. */
    EXCHANGE_CLOSED_BARS,
}

@Serializable
enum class QxRoleStatus { AVAILABLE, DEGRADED, UNAVAILABLE, BLOCKED, NOT_WIRED }

@Serializable
enum class QxVerdict { RESEARCH_ONLY, WAIT, NO_DATA, BUY_CANDIDATE, SELL_CANDIDATE }

@Serializable
data class QxSource(
    val sourceId: String,
    val venue: String,
    val kind: QxSourceKind,
    val licenceLabel: String,
    val volumeAvailable: Boolean = false,
)

@Serializable
data class QxAnalysisRequest(
    val runId: String,
    val symbol: String,
    val timeframe: Timeframe,
    val asOfMs: Long,
    val source: QxSource,
    val candles: List<Candle>,
    /** If supplied, fingerprint must match the CLOSED visible prefix, not future bars. */
    val expectedVisibleFingerprint: String? = null,
    /** Explicit hypothetical trade for risk review. Never an executable order. */
    val hypotheticalPlan: RiskInput? = null,
    /** Opt-in extended descriptive market evidence; never a trade authorization. */
    val extendedMarketEvidence: Boolean = false,
)

@Serializable
data class QxRoleResult(
    val roleId: String,
    val status: QxRoleStatus,
    val methodVersion: String,
    val asOfMs: Long,
    val visibleFingerprint: String?,
    val evidence: List<String>,
    val direction: Direction = Direction.NEUTRAL,
    val limitations: List<String> = emptyList(),
)

@Serializable
data class QxAnalysisReport(
    val runId: String,
    val symbol: String,
    val timeframe: Timeframe,
    val asOfMs: Long,
    val source: QxSource,
    val visibleFingerprint: String?,
    val visibleBars: Int,
    val lastClosedAtMs: Long?,
    val quality: DataQualityState?,
    val results: List<QxRoleResult>,
    val verdict: QxVerdict,
    val reasons: List<String>,
    val risk: RiskEvaluation? = null,
    val schemaVersion: Int = QxBrainRegistry.SCHEMA_VERSION,
    val methodVersion: String = QxAnalysisEngine.VERSION,
) {
    /** This surface cannot grant paper-entry permission or create any kind of order. */
    val orderExecutionAuthorized: Boolean get() = false
    val isCalibratedProbability: Boolean get() = false
    val providerVerified: Boolean get() = false
}
