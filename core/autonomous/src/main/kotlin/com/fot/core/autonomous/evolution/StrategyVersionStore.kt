package com.fot.core.autonomous.evolution

import com.fot.core.autonomous.ai.RiskEngine
import com.fot.core.autonomous.stats.ParameterSurfaceResult
import com.fot.core.autonomous.storage.JsonFileStore
import com.fot.core.strategy.builder.StrategyValidator
import com.fot.core.strategy.model.OwnerApproval
import com.fot.core.strategy.model.RiskValidationRecord
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.StrategyLifecycle
import com.fot.core.strategy.model.TestReportRef
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

@Serializable
enum class PromotionState(val order: Int) {
    DRAFT(0), CANDIDATE(1), BACKTESTED(2), WALK_FORWARD_VALIDATED(3), OUT_OF_SAMPLE_VALIDATED(4),
    PAPER_FORWARD_TESTED(5), HUMAN_APPROVAL(6), PROMOTED(7), REJECTED(-1), QUARANTINED(-2)
}

@Serializable
data class EvidenceRef(
    val kind: String,
    val refId: String,
    val summary: String,
    val passed: Boolean,
    val verdict: String? = null,
    val reproducibleRef: String = "",
    val createdAtEpochMs: Long = 0L,
    val syntheticResearchOnly: Boolean = true,
    /** Policy version captured when risk validation evidence was produced. */
    val policyVersion: String? = null,
)

@Serializable
data class StateTransition(
    val from: PromotionState,
    val to: PromotionState,
    val reason: String,
    val evidenceKind: String? = null,
    val evidenceRefId: String? = null,
    val atEpochMs: Long,
)

@Serializable
data class StrategyVersionRecord(
    val versionId: String,
    val strategyId: String,
    val strategyVersion: String,
    val name: String,
    val definition: StrategyDefinition,
    val definitionHash: String,
    val state: PromotionState,
    val reasonForModification: String,
    val changeSummary: List<String>,
    val parametersPrevious: Map<String, String> = emptyMap(),
    val parametersNew: Map<String, String> = emptyMap(),
    val parentVersionId: String? = null,
    val rollbackReference: String? = null,
    val rollbackOfVersionId: String? = null,
    val experimentIds: List<String> = emptyList(),
    val evidence: List<EvidenceRef> = emptyList(),
    val validationResults: Map<String, String> = emptyMap(),
    val approval: OwnerApproval? = null,
    val stateHistory: List<StateTransition> = emptyList(),
    val createdAtEpochMs: Long = 0L,
    val promotedAtEpochMs: Long? = null,
    val rejectionOrQuarantineReason: String? = null,
    val immutableDefinition: Boolean = true,
    // V4 additive metadata (defaults preserve schema v1 compatibility).
    val parameterHash: String = "",
    val logicHash: String = "",
    val changeDescription: String = "",
    val experimentReferences: List<String> = emptyList(),
    val validationStatus: String = "",
    val approvalStatus: String = "",
    val archived: Boolean = false,
    val archivedReason: String? = null,
    // V5 R07 (schema 2): research baseline used by the degradation monitor, the R02 stability surface
    // reviewed at promotion (gate SENSITIVITY), and every human confirmation that acted on this version.
    val oosBaseline: OosBaseline? = null,
    val stabilitySurface: ParameterSurfaceResult? = null,
    val confirmations: List<ConfirmationRecord> = emptyList(),
)

/**
 * V5 R07: the out-of-sample R-multiple distribution recorded with a version (R04 protocol output). The
 * degradation monitor compares paper-forward trades against it; [regimeTradeCounts] feeds the
 * unfamiliar-regime flag.
 */
@Serializable
data class OosBaseline(
    val rMultiples: List<Double>,
    val sourceRef: String,
    val regimeTradeCounts: Map<String, Int> = emptyMap(),
    val recordedAtEpochMs: Long = 0L,
) {
    val tradeCount: Int get() = rMultiples.size
    val mean: Double get() = if (rMultiples.isEmpty()) Double.NaN else rMultiples.average()
    val stdDev: Double get() {
        if (rMultiples.size < 2) return Double.NaN
        val m = mean
        return kotlin.math.sqrt(rMultiples.sumOf { (it - m) * (it - m) } / (rMultiples.size - 1))
    }
}

@Serializable
data class RollbackRecord(
    val strategyId: String,
    val fromVersionId: String?,
    val toVersionId: String,
    val reason: String,
    val atEpochMs: Long,
    /** V5 R07: the human confirmation that authorised this rollback (absent in schema-1 records). */
    val confirmation: ConfirmationRecord? = null,
    /** V5 R07: warnings shown and accepted in the dialog, for example a target invalidated in the ledger. */
    val warnings: List<String> = emptyList(),
)

/** Schema 2 (V5 R07) adds version research metadata and confirmation records; schema 1 loads unchanged. */
@Serializable
data class StrategyVersionStoreFile(
    val schemaVersion: Int = StrategyVersionStore.SCHEMA_VERSION,
    val versions: List<StrategyVersionRecord> = emptyList(),
    val activeByStrategy: Map<String, String> = emptyMap(),
    val rollbacks: List<RollbackRecord> = emptyList(),
)

sealed interface VersionStoreResult {
    data class Ok(val record: StrategyVersionRecord) : VersionStoreResult
    data class Error(val code: String, val message: String) : VersionStoreResult
}

/**
 * Immutable, versioned strategy evolution store.
 *
 * Invariants:
 * - A version definition is never modified after creation; every change creates a new version id.
 * - Promotion only follows DRAFT -> CANDIDATE -> BACKTESTED -> WALK_FORWARD_VALIDATED ->
 *   OUT_OF_SAMPLE_VALIDATED -> PAPER_FORWARD_TESTED -> HUMAN_APPROVAL -> PROMOTED.
 * - HUMAN_APPROVAL needs explicit [OwnerApproval] fields plus passed evidence for backtest,
 *   walk-forward, out-of-sample, paper-forward, risk review and critic review.
 * - [promoteApprovedVersion] and [rollbackTo] require a recorded human approval (promotion) and a
 *   [HumanConfirmation] issued only by the confirmation dialog (V5 R07); no automatic or AI path can
 *   obtain one, so none can promote or roll back.
 * - A rejected/quarantined candidate never changes the active strategy pointer.
 */
class StrategyVersionStore(
    file: File? = null,
    private val clock: () -> Long = { 0L },
) {
    private val store: JsonFileStore<StrategyVersionStoreFile>? = file?.let {
        JsonFileStore(
            file = it,
            serializer = StrategyVersionStoreFile.serializer(),
            schemaSupported = { f -> f.schemaVersion in 1..SCHEMA_VERSION },
            schemaWarning = { f -> "Unsupported strategy version store schema ${f.schemaVersion}" },
        )
    }
    private val json = Json { encodeDefaults = true; prettyPrint = false }
    private val versions = LinkedHashMap<String, StrategyVersionRecord>()
    private val activeByStrategy = LinkedHashMap<String, String>()
    private val rollbacks = ArrayList<RollbackRecord>()
    private val consumedTokens = HashSet<String>()
    private val legacyFile: File? = file
    private var loadedSchema: Int = SCHEMA_VERSION
    var lastLoadWarning: String? = null
        private set
    var lastPersistWarning: String? = null
        private set

    init {
        val decoded = store?.load { StrategyVersionStoreFile() } ?: StrategyVersionStoreFile()
        lastLoadWarning = store?.lastLoadWarning
        decoded.versions.forEach { rec ->
            if (verifyDefinitionHash(rec)) versions[rec.versionId] = rec else lastLoadWarning = (lastLoadWarning ?: "") + " Version ${rec.versionId} failed integrity check and was skipped."
        }
        decoded.activeByStrategy.forEach { (sid, vid) ->
            val v = versions[vid]
            if (v != null && v.strategyId == sid && v.state == PromotionState.PROMOTED) activeByStrategy[sid] = vid else lastLoadWarning = "Active pointer for $sid referenced invalid version $vid; ignored."
        }
        rollbacks.addAll(decoded.rollbacks)
        loadedSchema = decoded.schemaVersion
        versions.values.forEach { v -> v.confirmations.forEach { consumedTokens += it.tokenId } }
        rollbacks.forEach { r -> r.confirmation?.let { consumedTokens += it.tokenId } }
    }

    // V5 R07: promote and rollback run on a background dispatcher while the UI reads; every public read and
    // write takes the store lock so a reader never sees a new active pointer without its rollback record.
    @Synchronized
    fun all(): List<StrategyVersionRecord> = versions.values.toList()
    @Synchronized
    fun find(versionId: String): StrategyVersionRecord? = versions[versionId]
    @Synchronized
    fun versionsForStrategy(strategyId: String): List<StrategyVersionRecord> = versions.values.filter { it.strategyId == strategyId }
    @Synchronized
    fun activeVersion(strategyId: String): StrategyVersionRecord? = activeByStrategy[strategyId]?.let { versions[it] }
    @Synchronized
    fun activeVersionId(strategyId: String): String? = activeByStrategy[strategyId]
    @Synchronized
    fun rollbackHistory(): List<RollbackRecord> = rollbacks.toList()
    @Synchronized
    fun promotedVersions(): List<StrategyVersionRecord> = versions.values.filter { it.state == PromotionState.PROMOTED }

    /** Creates a new immutable DRAFT version. Existing version ids can never be overwritten. */
    @Synchronized
    fun createDraftVersion(
        definition: StrategyDefinition,
        reasonForModification: String,
        changeSummary: List<String>,
        parametersPrevious: Map<String, String> = emptyMap(),
        parametersNew: Map<String, String> = emptyMap(),
        parentVersionId: String? = null,
        experimentIds: List<String> = emptyList(),
        nowMs: Long = clock(),
        rollbackOfVersionId: String? = null,
    ): VersionStoreResult {
        val validation = StrategyValidator.validate(definition)
        if (validation.isNotEmpty()) return VersionStoreResult.Error("INVALID_STRATEGY", validation.joinToString("; "))
        if (reasonForModification.isBlank()) return VersionStoreResult.Error("REASON_REQUIRED", "A reason for modification is required for every version")
        if (changeSummary.isEmpty() || changeSummary.any { it.isBlank() }) return VersionStoreResult.Error("CHANGE_SUMMARY_REQUIRED", "At least one non-blank change summary line is required")
        val versionId = "${definition.id}@${definition.version}"
        if (versions.containsKey(versionId)) return VersionStoreResult.Error("VERSION_EXISTS_IMMUTABLE", "Version $versionId already exists; increment the version instead of overwriting it")
        val sanitized = definition.copy(lifecycle = StrategyLifecycle.DRAFT, ownerApproval = null, testReports = emptyList(), riskValidation = null)
        val hash = hashDefinition(sanitized)
        val active = activeByStrategy[definition.id]
        val record = StrategyVersionRecord(
            versionId = versionId,
            strategyId = definition.id,
            strategyVersion = definition.version,
            name = definition.name,
            definition = sanitized,
            definitionHash = hash,
            state = PromotionState.DRAFT,
            reasonForModification = reasonForModification,
            changeSummary = changeSummary,
            parametersPrevious = parametersPrevious,
            parametersNew = parametersNew,
            parentVersionId = parentVersionId,
            rollbackReference = active,
            rollbackOfVersionId = rollbackOfVersionId,
            experimentIds = experimentIds,
            createdAtEpochMs = nowMs,
            stateHistory = listOf(StateTransition(PromotionState.DRAFT, PromotionState.DRAFT, "Created immutable draft version", atEpochMs = nowMs)),
            parameterHash = sha256(parametersNew.toSortedMap().entries.joinToString("|") { "${it.key}=${it.value}" }),
            logicHash = hashDefinition(sanitized.copy(parameters = emptyList(), name = "", version = "", description = "")),
            changeDescription = changeSummary.joinToString("; "),
            experimentReferences = experimentIds,
            validationStatus = "UNVALIDATED",
            approvalStatus = "NOT_APPROVED",
        )
        versions[versionId] = record
        if (!persist()) {
            versions.remove(versionId)
            return VersionStoreResult.Error("PERSIST_FAILED", "Version could not be persisted")
        }
        return VersionStoreResult.Ok(record)
    }

    /** DRAFT -> CANDIDATE. */
    @Synchronized
    fun submitCandidate(versionId: String, nowMs: Long = clock()): VersionStoreResult {
        val v = versions[versionId] ?: return notFound(versionId)
        if (v.state != PromotionState.DRAFT) return VersionStoreResult.Error("INVALID_STATE", "submitCandidate requires DRAFT, current is ${v.state}")
        return transition(v, PromotionState.CANDIDATE, "Submitted as research candidate", nowMs = nowMs, extra = { it })
    }

    /** CANDIDATE -> BACKTESTED with a passed BACKTEST evidence reference. */
    @Synchronized
    fun recordBacktest(versionId: String, evidence: EvidenceRef, nowMs: Long = clock()): VersionStoreResult =
        recordStageEvidence(versionId, PromotionState.CANDIDATE, PromotionState.BACKTESTED, evidence, "BACKTEST", acceptableVerdicts = null, nowMs)

    /** BACKTESTED -> WALK_FORWARD_VALIDATED with a research-supported walk-forward evidence reference. */
    @Synchronized
    fun recordWalkForward(versionId: String, evidence: EvidenceRef, nowMs: Long = clock()): VersionStoreResult =
        recordStageEvidence(versionId, PromotionState.BACKTESTED, PromotionState.WALK_FORWARD_VALIDATED, evidence, "WALK_FORWARD", acceptableVerdicts = setOf("RESEARCH_SUPPORTED"), nowMs)

    /** WALK_FORWARD_VALIDATED -> OUT_OF_SAMPLE_VALIDATED with passed OOS evidence. */
    @Synchronized
    fun recordOutOfSample(versionId: String, evidence: EvidenceRef, nowMs: Long = clock()): VersionStoreResult =
        recordStageEvidence(versionId, PromotionState.WALK_FORWARD_VALIDATED, PromotionState.OUT_OF_SAMPLE_VALIDATED, evidence, "OUT_OF_SAMPLE", acceptableVerdicts = setOf("PASSED", "RESEARCH_SUPPORTED"), nowMs)

    /** OUT_OF_SAMPLE_VALIDATED -> PAPER_FORWARD_TESTED with passed simulated paper-forward evidence. */
    @Synchronized
    fun recordPaperForward(versionId: String, evidence: EvidenceRef, nowMs: Long = clock()): VersionStoreResult =
        recordStageEvidence(versionId, PromotionState.OUT_OF_SAMPLE_VALIDATED, PromotionState.PAPER_FORWARD_TESTED, evidence, "PAPER_FORWARD", acceptableVerdicts = setOf("PASSED"), nowMs)

    /** Adds passed deterministic risk-review evidence; state stays PAPER_FORWARD_TESTED. */
    @Synchronized
    fun recordRiskReview(versionId: String, evidence: EvidenceRef, nowMs: Long = clock()): VersionStoreResult {
        val v = versions[versionId] ?: return notFound(versionId)
        if (v.state != PromotionState.PAPER_FORWARD_TESTED) return VersionStoreResult.Error("INVALID_STATE", "Risk review requires PAPER_FORWARD_TESTED, current is ${v.state}")
        if (evidence.kind != "RISK_VALIDATION" || !evidence.passed || evidence.verdict !in setOf("PASSED", "PASS")) {
            return VersionStoreResult.Error("EVIDENCE_NOT_PASSED", "Risk review evidence must be kind RISK_VALIDATION with passed=true and verdict PASSED")
        }
        if (evidence.refId.isBlank() || evidence.summary.isBlank()) return VersionStoreResult.Error("EVIDENCE_INVALID", "Risk evidence needs refId and summary")
        val stamped = evidence.copy(createdAtEpochMs = if (evidence.createdAtEpochMs > 0L) evidence.createdAtEpochMs else nowMs)
        val updated = v.copy(
            evidence = v.evidence + stamped,
            validationResults = v.validationResults + ("RISK_VALIDATION" to stamped.verdict.orEmpty()),
            stateHistory = v.stateHistory + StateTransition(v.state, v.state, "Risk review evidence recorded", stamped.kind, stamped.refId, nowMs),
        )
        versions[versionId] = updated
        if (!persist()) { versions[versionId] = v; return VersionStoreResult.Error("PERSIST_FAILED", "Risk evidence could not be persisted") }
        return VersionStoreResult.Ok(updated)
    }

    /** Adds passed adversarial critic evidence; state stays PAPER_FORWARD_TESTED. A rejected critic blocks approval. */
    @Synchronized
    fun recordCriticReview(versionId: String, evidence: EvidenceRef, nowMs: Long = clock()): VersionStoreResult {
        val v = versions[versionId] ?: return notFound(versionId)
        if (v.state != PromotionState.PAPER_FORWARD_TESTED) return VersionStoreResult.Error("INVALID_STATE", "Critic review requires PAPER_FORWARD_TESTED, current is ${v.state}")
        if (evidence.kind != "CRITIC_REVIEW") return VersionStoreResult.Error("EVIDENCE_INVALID", "Critic evidence must be kind CRITIC_REVIEW")
        if (!evidence.passed || evidence.verdict in setOf("REJECT", "REJECTED", "CHALLENGE_FAILED")) {
            return VersionStoreResult.Error("CRITIC_REJECTED", evidence.summary.ifBlank { "Adversarial critic rejected the candidate; approval is blocked" })
        }
        if (evidence.refId.isBlank() || evidence.summary.isBlank()) return VersionStoreResult.Error("EVIDENCE_INVALID", "Critic evidence needs refId and summary")
        val stamped = evidence.copy(createdAtEpochMs = if (evidence.createdAtEpochMs > 0L) evidence.createdAtEpochMs else nowMs)
        val updated = v.copy(
            evidence = v.evidence + stamped,
            validationResults = v.validationResults + ("CRITIC_REVIEW" to stamped.verdict.orEmpty()),
            stateHistory = v.stateHistory + StateTransition(v.state, v.state, "Adversarial critic evidence recorded", stamped.kind, stamped.refId, nowMs),
        )
        versions[versionId] = updated
        if (!persist()) { versions[versionId] = v; return VersionStoreResult.Error("PERSIST_FAILED", "Critic evidence could not be persisted") }
        return VersionStoreResult.Ok(updated)
    }

    /**
     * PAPER_FORWARD_TESTED -> HUMAN_APPROVAL. Requires explicit human approval fields and passed
     * BACKTEST, WALK_FORWARD, OUT_OF_SAMPLE, PAPER_FORWARD, RISK_VALIDATION and CRITIC_REVIEW evidence.
     * This records approval only; it does not promote.
     */
    @Synchronized
    fun submitForHumanApproval(versionId: String, approval: OwnerApproval, nowMs: Long = clock()): VersionStoreResult {
        val v = versions[versionId] ?: return notFound(versionId)
        if (v.state != PromotionState.PAPER_FORWARD_TESTED) return VersionStoreResult.Error("INVALID_STATE", "Human approval requires PAPER_FORWARD_TESTED, current is ${v.state}")
        if (approval.approverId.isBlank() || approval.reference.isBlank() || approval.approvedAtEpochMs <= 0L) {
            return VersionStoreResult.Error("APPROVAL_INVALID", "Explicit owner approval requires approverId, reference and positive approvedAtEpochMs")
        }
        val requiredKinds = listOf("BACKTEST", "WALK_FORWARD", "OUT_OF_SAMPLE", "PAPER_FORWARD", "RISK_VALIDATION", "CRITIC_REVIEW")
        val missing = requiredKinds.filter { kind -> v.evidence.none { it.kind == kind && it.passed } }
        if (missing.isNotEmpty()) return VersionStoreResult.Error("EVIDENCE_MISSING", "Missing passed evidence before human approval: ${missing.joinToString()}")
        val latestCriticRejected = v.evidence.lastOrNull { it.kind == "CRITIC_REVIEW" }?.let { !it.passed || it.verdict in setOf("REJECT", "REJECTED", "CHALLENGE_FAILED") } ?: false
        if (latestCriticRejected) return VersionStoreResult.Error("CRITIC_REJECTED", "Latest critic review rejected the candidate")
        val updated = v.copy(
            state = PromotionState.HUMAN_APPROVAL,
            approval = approval,
            stateHistory = v.stateHistory + StateTransition(PromotionState.PAPER_FORWARD_TESTED, PromotionState.HUMAN_APPROVAL, "Explicit owner approval recorded: ${approval.reference}", "HUMAN_APPROVAL", approval.reference, nowMs),
            validationResults = v.validationResults + ("HUMAN_APPROVAL" to approval.approverId),
        )
        versions[versionId] = updated
        if (!persist()) { versions[versionId] = v; return VersionStoreResult.Error("PERSIST_FAILED", "Approval could not be persisted") }
        return VersionStoreResult.Ok(updated)
    }

    /**
     * HUMAN_APPROVAL -> PROMOTED. Requires a recorded human approval and a [HumanConfirmation] issued by the
     * confirmation dialog for this version (purpose PROMOTE, single use). Never called by autonomous pipelines.
     */
    @Synchronized
    fun promoteApprovedVersion(versionId: String, confirmation: HumanConfirmation, nowMs: Long = clock()): VersionStoreResult {
        checkToken(confirmation, ConfirmationPurpose.PROMOTE, versionId)?.let { return it }
        val result = promoteInternal(versionId, confirmation.record(), nowMs)
        if (result is VersionStoreResult.Ok) consumedTokens += confirmation.tokenId
        return result
    }

    /**
     * Deprecated code-supplied phrase path (pre-R07). Kept only so older tests compile; production code
     * cannot call it without opting in to [LegacyPhraseConfirmation], which a source scan forbids.
     */
    @Deprecated("Pass a HumanConfirmation issued by the confirmation dialog (V5 R07).")
    @LegacyPhraseConfirmation
    @Synchronized
    fun promoteApprovedVersion(versionId: String, explicitConfirmation: String, nowMs: Long = clock()): VersionStoreResult {
        if (versions[versionId] != null && versions[versionId]?.state == PromotionState.HUMAN_APPROVAL && versions[versionId]?.approval != null &&
            explicitConfirmation != PROMOTE_CONFIRMATION
        ) return VersionStoreResult.Error("CONFIRMATION_REQUIRED", "Promotion requires the exact confirmation phrase '$PROMOTE_CONFIRMATION'")
        return promoteInternal(versionId, null, nowMs)
    }

    private fun checkToken(token: HumanConfirmation, purpose: ConfirmationPurpose, versionId: String): VersionStoreResult.Error? = when {
        token.purpose != purpose -> VersionStoreResult.Error("CONFIRMATION_PURPOSE_MISMATCH", "This confirmation was given for ${token.purpose}, not $purpose")
        token.targetVersionId != versionId -> VersionStoreResult.Error("CONFIRMATION_TARGET_MISMATCH", "This confirmation names ${token.targetVersionId}, not $versionId")
        token.tokenId in consumedTokens -> VersionStoreResult.Error("CONFIRMATION_REUSED", "Each confirmation acts once; confirm again in the dialog")
        else -> null
    }

    private fun promoteInternal(versionId: String, confirmation: ConfirmationRecord?, nowMs: Long): VersionStoreResult {
        val v = versions[versionId] ?: return notFound(versionId)
        if (v.state != PromotionState.HUMAN_APPROVAL) return VersionStoreResult.Error("INVALID_STATE", "Promotion requires HUMAN_APPROVAL, current is ${v.state}")
        val approval = v.approval ?: return VersionStoreResult.Error("APPROVAL_REQUIRED", "Promotion requires explicit owner approval")
        if (v.archived) return VersionStoreResult.Error("ARCHIVED", "Archived version $versionId cannot be promoted")
        if (approval.approverId.isBlank() || approval.reference.isBlank() || approval.approvedAtEpochMs <= 0L) return VersionStoreResult.Error("APPROVAL_INVALID", "Recorded approval is incomplete")
        val previousActive = activeByStrategy[v.strategyId]
        val rollbackRef = v.rollbackReference ?: previousActive ?: v.parentVersionId ?: versionId
        if (previousActive != null && previousActive != versionId) {
            val prev = versions[previousActive]
            if (prev == null || prev.state != PromotionState.PROMOTED) {
                return VersionStoreResult.Error("ACTIVE_STATE_INVALID", "Current active version $previousActive is not in PROMOTED state")
            }
        }
        val by = confirmation?.let { " confirmed by ${it.actorLabel}" }.orEmpty()
        val updated = v.copy(
            state = PromotionState.PROMOTED,
            promotedAtEpochMs = nowMs,
            rollbackReference = rollbackRef,
            stateHistory = v.stateHistory + StateTransition(PromotionState.HUMAN_APPROVAL, PromotionState.PROMOTED, "Promoted after explicit human approval ${approval.reference}$by", "HUMAN_APPROVAL", approval.reference, nowMs),
            confirmations = v.confirmations + listOfNotNull(confirmation),
        )
        val oldActive = activeByStrategy[v.strategyId]
        versions[versionId] = updated
        activeByStrategy[v.strategyId] = versionId
        if (!persist()) {
            versions[versionId] = v
            if (oldActive == null) activeByStrategy.remove(v.strategyId) else activeByStrategy[v.strategyId] = oldActive
            return VersionStoreResult.Error("PERSIST_FAILED", "Promotion could not be persisted")
        }
        return VersionStoreResult.Ok(updated)
    }

    /**
     * V5 R07: records the research baseline and stability surface with a version, once. The definition is
     * untouched; a later call for the same field is refused so the evidence cannot be swapped afterwards.
     */
    @Synchronized
    fun attachResearchMetadata(versionId: String, oosBaseline: OosBaseline?, stabilitySurface: ParameterSurfaceResult?, nowMs: Long = clock()): VersionStoreResult {
        val v = versions[versionId] ?: return notFound(versionId)
        if (oosBaseline != null && v.oosBaseline != null) return VersionStoreResult.Error("BASELINE_ALREADY_SET", "The OOS baseline of $versionId is already recorded")
        if (stabilitySurface != null && v.stabilitySurface != null) return VersionStoreResult.Error("SURFACE_ALREADY_SET", "The stability surface of $versionId is already recorded")
        if (oosBaseline != null && (oosBaseline.rMultiples.isEmpty() || oosBaseline.rMultiples.any { !it.isFinite() })) return VersionStoreResult.Error("BASELINE_INVALID", "OOS baseline needs finite R-multiples")
        val updated = v.copy(
            oosBaseline = oosBaseline ?: v.oosBaseline,
            stabilitySurface = stabilitySurface ?: v.stabilitySurface,
            stateHistory = v.stateHistory + StateTransition(v.state, v.state, "Research metadata recorded" + (oosBaseline?.let { " (OOS baseline ${it.tradeCount} trades from ${it.sourceRef})" } ?: "") + (stabilitySurface?.let { " (stability ${if (it.fragile == true) "FRAGILE" else it.verdict.outcome.name})" } ?: ""), atEpochMs = nowMs),
        )
        versions[versionId] = updated
        if (!persist()) { versions[versionId] = v; return VersionStoreResult.Error("PERSIST_FAILED", "Research metadata could not be persisted") }
        return VersionStoreResult.Ok(updated)
    }

    /** Archives a non-active version without deleting it or changing active strategy pointers. */
    @Synchronized
    fun archiveVersion(versionId: String, reason: String, nowMs: Long = clock()): VersionStoreResult {
        val v = versions[versionId] ?: return notFound(versionId)
        if (reason.isBlank()) return VersionStoreResult.Error("REASON_REQUIRED", "Archiving requires a reason")
        if (activeByStrategy[v.strategyId] == versionId) return VersionStoreResult.Error("ACTIVE_VERSION_PROTECTED", "Active promoted version cannot be archived; rollback to another version first")
        if (v.archived) return VersionStoreResult.Error("ALREADY_ARCHIVED", "Version $versionId is already archived")
        val updated = v.copy(
            archived = true,
            archivedReason = reason,
            stateHistory = v.stateHistory + StateTransition(v.state, v.state, "Archived: $reason", atEpochMs = nowMs),
        )
        versions[versionId] = updated
        if (!persist()) { versions[versionId] = v; return VersionStoreResult.Error("PERSIST_FAILED", "Archive state could not be persisted") }
        return VersionStoreResult.Ok(updated)
    }

    /** Rejects a candidate. The active strategy pointer is never changed. */
    @Synchronized
    fun rejectVersion(versionId: String, reason: String, nowMs: Long = clock()): VersionStoreResult =
        terminateBeforePromotion(versionId, PromotionState.REJECTED, reason, nowMs)

    /** Quarantines a candidate that failed validation. The active strategy pointer is never changed. */
    @Synchronized
    fun quarantineVersion(versionId: String, reason: String, nowMs: Long = clock()): VersionStoreResult =
        terminateBeforePromotion(versionId, PromotionState.QUARANTINED, reason, nowMs)

    /**
     * Rollback to a previously promoted version; only the active pointer changes and is audited. Requires a
     * reason and a [HumanConfirmation] (purpose ROLLBACK, two-step confirm) for this target. [warnings] that
     * the dialog showed and the person accepted (for example a target invalidated in the ledger) are recorded.
     */
    @Synchronized
    fun rollbackTo(
        strategyId: String,
        targetVersionId: String,
        reason: String,
        confirmation: HumanConfirmation,
        nowMs: Long = clock(),
        warnings: List<String> = emptyList(),
    ): VersionStoreResult {
        if (reason.isBlank()) return VersionStoreResult.Error("REASON_REQUIRED", "Rollback requires a reason")
        checkToken(confirmation, ConfirmationPurpose.ROLLBACK, targetVersionId)?.let { return it }
        val target = versions[targetVersionId] ?: return notFound(targetVersionId)
        if (target.strategyId != strategyId) return VersionStoreResult.Error("STRATEGY_MISMATCH", "Target version belongs to ${target.strategyId}, not $strategyId")
        if (target.state != PromotionState.PROMOTED) return VersionStoreResult.Error("TARGET_NOT_PROMOTED", "Rollback target must be an approved PROMOTED version")
        if (target.archived) return VersionStoreResult.Error("TARGET_ARCHIVED", "Archived version $targetVersionId cannot become active")
        val current = activeByStrategy[strategyId]
        if (current == targetVersionId) return VersionStoreResult.Error("ALREADY_ACTIVE", "Version $targetVersionId is already active")
        val priorActive = current
        activeByStrategy[strategyId] = targetVersionId
        val rb = RollbackRecord(strategyId, priorActive, targetVersionId, reason, nowMs, confirmation.record(), warnings)
        rollbacks.add(rb)
        if (!persist()) {
            rollbacks.remove(rb)
            if (priorActive == null) activeByStrategy.remove(strategyId) else activeByStrategy[strategyId] = priorActive
            return VersionStoreResult.Error("PERSIST_FAILED", "Rollback could not be persisted")
        }
        consumedTokens += confirmation.tokenId
        return VersionStoreResult.Ok(target)
    }

    /**
     * Builds a PROMOTED strategy definition snapshot from the recorded evidence and approval.
     * It passes [StrategyValidator.canPromote] checks; the original definition is never mutated.
     */
    @Synchronized
    fun promotedDefinitionSnapshot(versionId: String): StrategyDefinition? {
        val v = versions[versionId] ?: return null
        if (v.state != PromotionState.PROMOTED) return null
        val approval = v.approval ?: return null
        val reports = v.evidence.filter { it.kind in setOf("BACKTEST", "WALK_FORWARD", "OUT_OF_SAMPLE") && it.passed }.map {
            TestReportRef(reportId = it.refId, kind = it.kind, generatedAtEpochMs = it.createdAtEpochMs, summary = it.summary, syntheticOnly = it.syntheticResearchOnly)
        }
        val risk = v.evidence.lastOrNull { it.kind == "RISK_VALIDATION" && it.passed }
        val rollback = v.rollbackReference ?: activeByStrategy[v.strategyId] ?: v.parentVersionId ?: v.versionId
        return v.definition.copy(
            lifecycle = StrategyLifecycle.PROMOTED,
            ownerApproval = approval,
            rollbackVersionId = rollback,
            testReports = reports,
            riskValidation = risk?.let {
                val evidencePolicy = it.policyVersion?.takeIf { v -> v.isNotBlank() }
                    ?: it.reproducibleRef.removePrefix("risk://").substringBefore('/').takeIf { v -> v.startsWith("fot-risk-engine-") }
                    ?: RiskEngine.POLICY_VERSION
                RiskValidationRecord(passed = true, policyVersion = evidencePolicy, checkedAtEpochMs = it.createdAtEpochMs, notes = it.summary)
            },
        )
    }

    @Synchronized
    fun verifyIntegrity(): List<String> {
        val errors = ArrayList<String>()
        versions.values.forEach { v ->
            if (!verifyDefinitionHash(v)) errors.add("Definition hash mismatch for ${v.versionId}")
            if (v.archived && activeByStrategy[v.strategyId] == v.versionId) errors.add("Archived version ${v.versionId} cannot be active")
            if (v.state == PromotionState.PROMOTED) {
                if (v.approval == null) errors.add("Promoted version ${v.versionId} has no owner approval")
                if (v.promotedAtEpochMs == null) errors.add("Promoted version ${v.versionId} has no promotion timestamp")
                val snap = promotedDefinitionSnapshot(v.versionId)
                if (snap == null) errors.add("Promoted snapshot missing for ${v.versionId}")
                else errors.addAll(StrategyValidator.validate(snap).map { "${v.versionId}: $it" })
            }
        }
        activeByStrategy.forEach { (sid, vid) ->
            val v = versions[vid]
            if (v == null || v.strategyId != sid || v.state != PromotionState.PROMOTED) errors.add("Active pointer $sid -> $vid is invalid")
        }
        return errors
    }

    private fun recordStageEvidence(
        versionId: String,
        requiredState: PromotionState,
        nextState: PromotionState,
        evidence: EvidenceRef,
        requiredKind: String,
        acceptableVerdicts: Set<String>?,
        nowMs: Long,
    ): VersionStoreResult {
        val v = versions[versionId] ?: return notFound(versionId)
        if (v.state != requiredState) return VersionStoreResult.Error("INVALID_STATE", "$requiredKind evidence requires $requiredState, current is ${v.state}")
        if (evidence.kind != requiredKind) return VersionStoreResult.Error("EVIDENCE_KIND_MISMATCH", "Expected evidence kind $requiredKind, got ${evidence.kind}")
        if (!evidence.passed) return VersionStoreResult.Error("EVIDENCE_NOT_PASSED", "$requiredKind evidence did not pass")
        if (acceptableVerdicts != null && evidence.verdict !in acceptableVerdicts) {
            return VersionStoreResult.Error("VERDICT_NOT_ACCEPTED", "$requiredKind evidence verdict '${evidence.verdict}' is not in $acceptableVerdicts")
        }
        if (evidence.refId.isBlank() || evidence.summary.isBlank()) return VersionStoreResult.Error("EVIDENCE_INVALID", "$requiredKind evidence requires refId and summary")
        val stamped = evidence.copy(createdAtEpochMs = if (evidence.createdAtEpochMs > 0L) evidence.createdAtEpochMs else nowMs)
        return transition(v, nextState, "Evidence $requiredKind (${stamped.refId}) accepted", nowMs = nowMs, extra = { it.copy(evidence = it.evidence + stamped, validationResults = it.validationResults + (requiredKind to (stamped.verdict ?: "PASSED"))) }, evidence = stamped)
    }

    private fun transition(
        v: StrategyVersionRecord,
        next: PromotionState,
        reason: String,
        nowMs: Long,
        extra: (StrategyVersionRecord) -> StrategyVersionRecord,
        evidence: EvidenceRef? = null,
    ): VersionStoreResult {
        val updated = extra(v).copy(
            state = next,
            stateHistory = v.stateHistory + StateTransition(v.state, next, reason, evidence?.kind, evidence?.refId, nowMs),
        )
        versions[v.versionId] = updated
        if (!persist()) {
            versions[v.versionId] = v
            return VersionStoreResult.Error("PERSIST_FAILED", "State transition could not be persisted")
        }
        return VersionStoreResult.Ok(updated)
    }

    private fun terminateBeforePromotion(versionId: String, target: PromotionState, reason: String, nowMs: Long): VersionStoreResult {
        val v = versions[versionId] ?: return notFound(versionId)
        if (reason.isBlank()) return VersionStoreResult.Error("REASON_REQUIRED", "Rejection/quarantine requires a reason")
        if (v.state == PromotionState.PROMOTED) return VersionStoreResult.Error("PROMOTED_IMMUTABLE", "Promoted versions cannot be rejected or quarantined; use rollbackTo and create a new version")
        if (v.state == target) return VersionStoreResult.Error("INVALID_STATE", "Version is already ${target.name}")
        val updated = v.copy(
            state = target,
            rejectionOrQuarantineReason = reason,
            stateHistory = v.stateHistory + StateTransition(v.state, target, reason, atEpochMs = nowMs),
        )
        versions[versionId] = updated
        if (!persist()) { versions[versionId] = v; return VersionStoreResult.Error("PERSIST_FAILED", "State change could not be persisted") }
        return VersionStoreResult.Ok(updated)
    }

    private fun notFound(versionId: String) = VersionStoreResult.Error("NOT_FOUND", "Strategy version '$versionId' does not exist")

    private fun hashDefinition(definition: StrategyDefinition): String =
        MessageDigest.getInstance("SHA-256").digest(json.encodeToString(StrategyDefinition.serializer(), definition).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun verifyDefinitionHash(record: StrategyVersionRecord): Boolean = hashDefinition(record.definition) == record.definitionHash

    private fun persist(): Boolean {
        val s = store ?: return true
        // V5 R07 migration: keep the schema-1 file as `.v1-bak` before the first schema-2 write.
        if (loadedSchema < SCHEMA_VERSION) {
            val f = legacyFile
            if (f != null && f.exists()) {
                val backup = File(f.parentFile, f.name + LEGACY_BACKUP_SUFFIX)
                if (!backup.exists()) runCatching { f.copyTo(backup) }
            }
            loadedSchema = SCHEMA_VERSION
        }
        val ok = s.save(StrategyVersionStoreFile(versions = versions.values.toList(), activeByStrategy = activeByStrategy.toMap(), rollbacks = rollbacks.toList()))
        lastPersistWarning = s.persistWarning
        return ok
    }

    companion object {
        /** Deprecated (V5 R07): only the [LegacyPhraseConfirmation] path still accepts it. */
        const val PROMOTE_CONFIRMATION = "PROMOTE_APPROVED_VERSION"
        const val SCHEMA_VERSION = 2
        const val LEGACY_BACKUP_SUFFIX = ".v1-bak"
    }
}
