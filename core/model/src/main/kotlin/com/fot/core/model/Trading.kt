package com.fot.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class SignalDecision(val label: String) {
    ENTER("ENTER"),
    WAIT("WAIT"),
    REJECT("REJECT"),
    NO_DECISION("NO DECISION"),
}

@Serializable
enum class SignalStatus(val label: String) {
    CANDIDATE("Candidate"),
    VALIDATING("Validating"),
    ACTIVE("Active"),
    TRIGGERED("Triggered"),
    EXPIRED("Expired"),
    CANCELLED("Cancelled"),
    INVALIDATED("Invalidated"),
    COMPLETED("Completed"),
}

@Serializable
enum class Direction(val label: String, val glyph: String) {
    LONG("Long", "▲"),
    SHORT("Short", "▼"),
    NEUTRAL("Neutral", "◆"),
}

/** Risk verdicts are deterministic. UNKNOWN is never treated as PASS. */
@Serializable
enum class RiskVerdict(val label: String) {
    PASS("PASS"),
    WARNING("WARNING"),
    BLOCKED("BLOCKED"),
    UNKNOWN("UNKNOWN"),
}

/** Venue labels are mandatory on orders, positions, trades, tickets and exports. */
@Serializable
enum class Venue(val label: String, val isSimulated: Boolean, val isBroker: Boolean) {
    FOT_VIRTUAL("FOT Virtual — not broker execution", true, false),
    BROKER_DEMO("Broker Demo — not live", true, true),
    BROKER_READ_ONLY("Broker Read-only", false, true),
}

@Serializable
enum class EvidenceKind(val label: String) {
    SUPPORT("Supports"),
    CONTRADICT("Contradicts"),
    MISSING("Missing evidence"),
    INVALIDATION("Invalidation"),
}

@Serializable
data class EvidenceItem(
    val label: String,
    val detail: String,
    val kind: EvidenceKind,
)

@Serializable
data class SignalSummary(
    val id: String,
    val instrument: Instrument,
    val timeframe: Timeframe,
    val decision: SignalDecision,
    val status: SignalStatus,
    val direction: Direction,
    val confidenceLabel: String,
    val confidenceScore: Int?,
    val confidenceIsCalibrated: Boolean,
    val strategyName: String,
    val strategyVersion: String,
    val publishedLabel: String,
    val expiresLabel: String,
    val preliminary: Boolean = false,
    val amendmentVersion: Int = 1,
    val risk: RiskVerdict,
    val summary: String,
    val isSynthetic: Boolean = true,
)

@Serializable
data class RiskAssessmentRecord(
    val verdict: RiskVerdict,
    val policyVersion: String,
    val reasons: List<String>,
    val evaluatedLabel: String,
    val isFresh: Boolean,
    val usagePercent: Int? = null,
)

@Serializable
data class TradePlanDraft(
    val signalId: String,
    val instrument: Instrument,
    val side: Direction,
    val entry: Double,
    val stopLoss: Double,
    val takeProfit1: Double,
    val takeProfit2: Double,
    val riskReward: Double,
    val riskPercent: Double,
    val positionSizeLabel: String,
    val estimatedCostLabel: String,
    val isValidated: Boolean,
    val venue: Venue,
    val dataFresh: Boolean,
    val isSynthetic: Boolean = true,
) {
    /** Bracket sanity check only. This is not a risk approval. */
    val hasValidBracket: Boolean
        get() = entry > 0 && stopLoss > 0 && takeProfit1 > 0 && when (side) {
            Direction.LONG -> stopLoss < entry && takeProfit1 > entry
            Direction.SHORT -> stopLoss > entry && takeProfit1 < entry
            Direction.NEUTRAL -> false
        }
}

@Serializable
data class Hypothesis(
    val title: String,
    val scenario: String,
    val probabilityLabel: String,
    val isCalibrated: Boolean = false,
    val noTrade: Boolean = false,
)

@Serializable
data class AgentRun(
    val role: String,
    val tier: String,
    val status: String,
    val latencyLabel: String,
    val provenance: String,
)

@Serializable
data class VirtualAccountSummary(
    val id: String,
    val label: String,
    val venue: Venue,
    val currency: String,
    val balanceLabel: String,
    val equityLabel: String,
    val exposureLabel: String,
    val marginLabel: String,
    val isSynthetic: Boolean = true,
)

@Serializable
enum class VirtualOrderState(val label: String) {
    DRAFT("Draft"),
    CREATED("Created"),
    VALIDATING("Validating"),
    APPROVED("Approved"),
    PENDING("Pending"),
    PARTIALLY_FILLED("Partially filled"),
    FILLED("Filled"),
    REJECTED("Rejected"),
    CANCELLED("Cancelled"),
    EXPIRED("Expired"),
    FAILED("Failed"),
}

@Serializable
data class VirtualOrderSummary(
    val id: String,
    val instrument: Instrument,
    val side: Direction,
    val type: String,
    val quantityLabel: String,
    val priceLabel: String,
    val state: VirtualOrderState,
    val venue: Venue,
    val createdLabel: String,
    val note: String? = null,
    val isSynthetic: Boolean = true,
)

@Serializable
data class VirtualPositionSummary(
    val id: String,
    val instrument: Instrument,
    val side: Direction,
    val quantityLabel: String,
    val entryLabel: String,
    val currentLabel: String,
    val pnlLabel: String,
    val pnlIsPositive: Boolean?,
    val riskLabel: String,
    val venue: Venue,
    val isSynthetic: Boolean = true,
)

@Serializable
data class StrategySummary(
    val id: String,
    val name: String,
    val version: String,
    val stage: String,
    val family: String,
    val regimeFitLabel: String,
    val reliabilityLabel: String,
    val note: String,
    val conflicted: Boolean = false,
)

@Serializable
data class HypothesisRecord(
    val id: String,
    val instrumentSymbol: String,
    val title: String,
    val state: String,
    val summary: String,
)
