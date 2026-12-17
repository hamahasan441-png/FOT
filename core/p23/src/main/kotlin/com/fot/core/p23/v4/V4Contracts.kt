package com.fot.core.p23.v4

import com.fot.core.autonomous.ai.RiskState
import com.fot.core.p23.agent.MasterTraderAction
import com.fot.core.p23.marketdata.DataQualityState

/** Explicit V4 cycle states. Transitions are monotonic except terminal persistence outcomes. */
enum class CycleState {
    CREATED, OBSERVING, VALIDATING, ANALYZING, RESEARCHING, CRITIC_REVIEW, RISK_REVIEW,
    DECIDED, PERSISTING, COMPLETED, ABSTAINED, FAILED, CANCELLED, TIMED_OUT,
}

/** Explicit V4 decision vocabulary. Only ENTER_PAPER is a simulated request and only on exact Risk PASS. */
enum class CycleDecision {
    ENTER_PAPER, WAIT, REJECT, ABSTAIN, HOLD, EXIT_PAPER, CANCEL_PAPER_REQUEST, RESEARCH_REQUIRED;

    companion object {
        fun fromLegacy(action: MasterTraderAction): CycleDecision = when (action) {
            MasterTraderAction.REQUEST_SIMULATED_PAPER_ENTRY -> ENTER_PAPER
            MasterTraderAction.WAIT -> WAIT
            MasterTraderAction.ABSTAIN -> ABSTAIN
            MasterTraderAction.HOLD_POSITION -> HOLD
            MasterTraderAction.REQUEST_SIMULATED_EXIT -> EXIT_PAPER
            MasterTraderAction.REQUEST_SIMULATED_CANCEL -> CANCEL_PAPER_REQUEST
        }
    }
}

data class CycleTransitionRecord(
    val from: CycleState,
    val to: CycleState,
    val reason: String,
    val atMs: Long,
)

/** Auditable cycle state machine. Invalid transitions are rejected; no stage can be skipped silently. */
class CycleStateMachine(
    val cycleId: String,
    private val clock: () -> Long,
    startMs: Long = clock(),
) {
    var state: CycleState = CycleState.CREATED
        private set
    private val history = ArrayList<CycleTransitionRecord>()

    init {
        history.add(CycleTransitionRecord(CycleState.CREATED, CycleState.CREATED, "Cycle created", startMs))
    }

    fun canTransition(next: CycleState): Boolean = next in allowed[state].orEmpty()

    fun transition(next: CycleState, reason: String): Boolean {
        if (!canTransition(next)) return false
        val at = clock()
        history.add(CycleTransitionRecord(state, next, reason, at))
        state = next
        return true
    }

    /** Terminal cycles never transition again. */
    fun isTerminal(): Boolean = state in setOf(
        CycleState.COMPLETED, CycleState.ABSTAINED, CycleState.FAILED, CycleState.CANCELLED, CycleState.TIMED_OUT,
    )

    fun history(): List<CycleTransitionRecord> = history.toList()

    companion object {
        private val allowed: Map<CycleState, Set<CycleState>> = mapOf(
            CycleState.CREATED to setOf(CycleState.OBSERVING, CycleState.FAILED, CycleState.CANCELLED, CycleState.TIMED_OUT),
            CycleState.OBSERVING to setOf(CycleState.VALIDATING, CycleState.ABSTAINED, CycleState.FAILED, CycleState.CANCELLED, CycleState.TIMED_OUT),
            CycleState.VALIDATING to setOf(CycleState.ANALYZING, CycleState.ABSTAINED, CycleState.FAILED, CycleState.CANCELLED, CycleState.TIMED_OUT),
            CycleState.ANALYZING to setOf(CycleState.RESEARCHING, CycleState.CRITIC_REVIEW, CycleState.ABSTAINED, CycleState.FAILED, CycleState.CANCELLED, CycleState.TIMED_OUT),
            CycleState.RESEARCHING to setOf(CycleState.CRITIC_REVIEW, CycleState.ABSTAINED, CycleState.FAILED, CycleState.CANCELLED, CycleState.TIMED_OUT),
            CycleState.CRITIC_REVIEW to setOf(CycleState.RISK_REVIEW, CycleState.ABSTAINED, CycleState.FAILED, CycleState.CANCELLED, CycleState.TIMED_OUT),
            CycleState.RISK_REVIEW to setOf(CycleState.DECIDED, CycleState.ABSTAINED, CycleState.FAILED, CycleState.CANCELLED, CycleState.TIMED_OUT),
            CycleState.DECIDED to setOf(CycleState.PERSISTING, CycleState.FAILED, CycleState.CANCELLED, CycleState.TIMED_OUT),
            CycleState.PERSISTING to setOf(CycleState.COMPLETED, CycleState.ABSTAINED, CycleState.FAILED, CycleState.CANCELLED),
            CycleState.COMPLETED to emptySet(),
            CycleState.ABSTAINED to emptySet(),
            CycleState.FAILED to emptySet(),
            CycleState.CANCELLED to emptySet(),
            CycleState.TIMED_OUT to emptySet(),
        )

        fun allowedFrom(state: CycleState): Set<CycleState> = allowed[state].orEmpty()
    }
}

enum class ReasoningStage {
    OBSERVATION, INTERPRETATION, HYPOTHESIS, COUNTER_HYPOTHESIS, EXPERIMENT, VALIDATION, DECISION, MEMORY,
}

data class ReasoningStageRecord(
    val stage: ReasoningStage,
    val question: String,
    val answer: String,
    val evidenceRefs: List<String>,
    val uncertainty: String,
    val atMs: Long,
)

data class ReasoningRecord(
    val stages: List<ReasoningStageRecord>,
    val contradictionsConsidered: List<String>,
    val alternativeExplanation: String,
    val note: String = "Reasoning stages are deterministic structured records, not hidden chain-of-thought.",
)

enum class EvidenceType(val label: String) {
    SUPPORTING("Supporting"),
    CONTRADICTING("Contradicting"),
    CONTEXTUAL("Contextual"),
    MISSING("Missing"),
    STALE("Stale"),
    UNAVAILABLE("Unavailable"),
    INCONCLUSIVE("Inconclusive"),
}

/** Typed evidence record. Every claim carries origin, timing, window, quality, provenance and invalidation. */
data class EvidenceItem(
    val evidenceId: String,
    val sourceEngine: String,
    val sourceVersion: String,
    val eventTimestampMs: Long,
    val confirmationTimestampMs: Long,
    val dataWindow: String,
    val timeframe: String,
    val symbol: String,
    val qualityState: DataQualityState,
    val provenance: String,
    val confidenceSemantics: String = "Uncalibrated diagnostic confidence/data quality; not probability of profit.",
    val supportingValue: String,
    val invalidationCondition: String,
    val evidenceType: EvidenceType,
    val limitations: List<String> = emptyList(),
) {
    val reference: String get() = "evidence:$evidenceId"
}

enum class SpecialistStatus { NOT_RUN, RUNNING, COMPLETED, FAILED, SKIPPED, TIMEOUT }

data class SpecialistOutput(
    val summary: String,
    val verdict: String? = null,
    val metrics: Map<String, String> = emptyMap(),
    val warnings: List<String> = emptyList(),
)

data class SpecialistReport(
    val specialistId: String,
    val title: String,
    val mission: String,
    val status: SpecialistStatus,
    val currentTask: String? = null,
    val output: SpecialistOutput? = null,
    val toolPermissions: Set<String> = emptySet(),
    val toolNames: List<String> = emptyList(),
    val evidenceRefs: List<String> = emptyList(),
    val inputReferences: List<String> = emptyList(),
    val outputReferences: List<String> = emptyList(),
    val errorState: String? = null,
    val startedAtMs: Long,
    val completedAtMs: Long? = null,
    val durationMs: Long? = null,
    val timeoutMs: Long = 5_000L,
    val resourceLimits: String = "bounded inputs and one bounded task per cycle",
    val toolAuditIds: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
) {
    /** Idle/queued specialists are never displayed as actively thinking. */
    val isIdle: Boolean get() = status == SpecialistStatus.NOT_RUN || status == SpecialistStatus.SKIPPED
}

/** Specialist opinion used only for explicit conflict analysis. It is never averaged into one score. */
data class SpecialistOpinion(
    val specialistId: String,
    val topic: String,
    val stance: Int,
    val claim: String,
    val evidenceIds: List<String>,
    val timeframe: String,
    val window: String,
    val sourceReliability: Double,
    val timestampMs: Long,
    val confidenceNote: String = "Opinion is deterministic and uncalibrated; not probability of profit.",
)

enum class CriticVerdictV4 {
    ACCEPT_FOR_FURTHER_TESTING,
    REJECT,
    INCONCLUSIVE,
    REQUEST_MORE_EVIDENCE,
}

data class CriticReportV4(
    val criticId: String,
    val proposalId: String,
    val verdict: CriticVerdictV4,
    val supportingEvidence: List<String>,
    val counterEvidence: List<String>,
    val detectedBiases: List<String>,
    val missingEvidence: List<String>,
    val failureScenarios: List<String>,
    val robustnessConcerns: List<String>,
    val recommendation: String,
    val unresolvedQuestions: List<String>,
    val evidenceRefs: List<String>,
    val independentDeterministic: Boolean = true,
    val usedExternalModel: Boolean = false,
    val productionApprovalGranted: Boolean = false,
    val timestampMs: Long,
)

/**
 * Separate confidence dimensions. There is no combined score, and estimatedProbability stays null
 * unless a verified calibration record exists. Risk state is reported separately.
 */
data class ConfidenceDimensionsV4(
    val dataQuality: Double?,
    val patternDetection: Double?,
    val regime: Double?,
    val setupQuality: Double?,
    val modelConfidence: Double? = null,
    val modelConfidenceNote: String = "External AI model NOT CONFIGURED or not used; no model confidence produced.",
    val researchEvidenceStrength: String,
    val estimatedProbability: Double? = null,
    val estimatedProbabilityNote: String = "Uncalibrated; no probability of profit is computed.",
    val riskStatus: RiskState,
    val dataQualityState: DataQualityState,
    val combinedScore: Double? = null,
    val dimensionsSeparate: Boolean = true,
    val uncertaintyNotes: List<String> = emptyList(),
)

data class TimelineEventV4(
    val atMs: Long,
    val kind: String,
    val title: String,
    val detail: String,
    val state: String? = null,
)
