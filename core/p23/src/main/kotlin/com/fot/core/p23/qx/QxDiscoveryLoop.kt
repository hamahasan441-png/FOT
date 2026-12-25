package com.fot.core.p23.qx

import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import com.fot.core.p23.v4.OptimizationCancellation
import com.fot.core.p23.v4.protocol.ProtocolRunStatus
import com.fot.core.p23.v4.protocol.ResearchDossier
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
enum class QxAttemptState { REQUESTING, PROPOSED, FROZEN, RUNNING, PAUSED, COMPLETE, ABORTED, REJECTED, DUPLICATE, INTERRUPTED }

@Serializable
data class QxBatchAttempt(
    val index: Int,
    val state: QxAttemptState,
    val draft: QxAiDraft? = null,
    val planId: String? = null,
    val dossierId: String? = null,
    val outcomeLabels: List<String> = emptyList(),
    val reason: String = "",
    val duplicateOfBatchId: String? = null,
    val duplicateOfAttempt: Int? = null,
)

@Serializable
data class QxDiscoveryBatch(
    val id: String,
    val request: QxResearchRequest,
    val model: String,
    val question: String,
    val datasetFingerprint: String,
    val maxAttempts: Int,
    val attempts: List<QxBatchAttempt> = emptyList(),
) {
    val finished: Boolean get() = attempts.size >= maxAttempts && attempts.lastOrNull()?.state in TERMINAL
    companion object {
        val TERMINAL = setOf(QxAttemptState.COMPLETE, QxAttemptState.ABORTED, QxAttemptState.REJECTED,
            QxAttemptState.DUPLICATE, QxAttemptState.INTERRUPTED)
    }
}

sealed interface QxBatchResult {
    data class Saved(val batch: QxDiscoveryBatch, val note: String) : QxBatchResult
    data class Blocked(val reason: String) : QxBatchResult
}

/** Persistent control journal only. Scientific evidence remains in the existing protocol/experiment stores.
 * One controller-owned instance per directory; no parallel writers or automatic background work.
 */
class QxDiscoveryLoop(
    private val directory: File,
    private val bridge: QxResearchBridge,
    private val plans: QxFrozenPlanStore,
    private val propose: (QxResearchRequest, String, String) -> QxDiscoveryResult,
    private val runPlan: (String, OptimizationCancellation) -> ResearchDossier,
) {
    private val validId = Regex("^[a-f0-9-]{36}$")
    private fun store(id: String) = P23JsonStore(File(directory, "$id.json"), QxDiscoveryBatch.serializer())
    /** Include recovery artefacts so a damaged batch remains visible for review. */
    @Synchronized fun ids(): List<String> {
        val files = directory.listFiles().orEmpty().toList() +
            File(directory, "quarantine").listFiles().orEmpty().toList()
        return files.filter { it.isFile }.mapNotNull { file ->
            val id = file.name.substringBefore(".json", "")
            id.takeIf { validId.matches(it) && file.name.startsWith("$id.json") }
        }.distinct().sorted()
    }

    private fun eligible(attempt: QxBatchAttempt): Boolean =
        attempt.draft?.recipe?.errors()?.isEmpty() == true && attempt.state in setOf(
            QxAttemptState.PROPOSED, QxAttemptState.FROZEN, QxAttemptState.RUNNING,
            QxAttemptState.PAUSED, QxAttemptState.COMPLETE, QxAttemptState.ABORTED)

    @Synchronized fun create(request: QxResearchRequest, model: String, question: String,
                             maxAttempts: Int): QxBatchResult {
        if (request.aiDraft != null || model.isBlank() || model != model.trim() || model.length > 200 ||
            question.length !in 8..600 || maxAttempts !in 1..3)
            return QxBatchResult.Blocked("Invalid discovery inputs; select 1–3 attempts and an exact model.")
        if (!plans.permits(request)) return QxBatchResult.Blocked("Check the existing reserved boundary and plan history.")
        val prepared = bridge.prepare(request)
        if (prepared !is QxResearchPreparation.Ready)
            return QxBatchResult.Blocked((prepared as QxResearchPreparation.Blocked).reason)
        val id = java.util.UUID.randomUUID().toString()
        val batch = QxDiscoveryBatch(id, request, model, question, prepared.datasetFingerprint, maxAttempts)
        return if (store(id).save(batch)) QxBatchResult.Saved(batch, "Batch frozen; no AI request made.")
        else QxBatchResult.Blocked("Could not persist discovery batch.")
    }

    /** Refuse uncertain recovered history: a backup might predate a charged external request. */
    @Synchronized fun load(id: String): QxBatchResult {
        if (!validId.matches(id)) return QxBatchResult.Blocked("Invalid batch ID.")
        // A missing primary can make the generic JSON store return its backup as a normal load.
        // For billable work even an intact backup can predate an already dispatched request.
        if (!store(id).file.isFile) return QxBatchResult.Blocked("Primary journal missing. Review recovery before resuming.")
        val quarantine = File(directory, "quarantine")
        if (quarantine.listFiles().orEmpty().any { it.name.startsWith("$id.json.") })
            return QxBatchResult.Blocked("Batch recovery requires review; no automatic replay.")
        return when (val loaded = store(id).load()) {
            is StoreLoadResult.Loaded -> if (loaded.recoveredFromBackup || loaded.value.id != id || !validJournal(loaded.value))
                QxBatchResult.Blocked("Batch backup/identity requires review; no automatic replay.")
            else QxBatchResult.Saved(loaded.value, "Loaded batch.")
            is StoreLoadResult.Empty -> QxBatchResult.Blocked("Batch not found.")
            is StoreLoadResult.Corrupt -> QxBatchResult.Blocked("Batch is corrupt; no automatic replay.")
        }
    }

    private fun validJournal(batch: QxDiscoveryBatch): Boolean {
        if (batch.maxAttempts !in 1..3 || batch.attempts.size > batch.maxAttempts ||
            batch.request.aiDraft != null || batch.question.length !in 8..600 || batch.model.isBlank() ||
            batch.model != batch.model.trim() || batch.model.length > 200) return false
        return batch.attempts.withIndex().all { (i, attempt) ->
            val draft = attempt.draft
            val validDraft = draft != null && draft.modelId == batch.model &&
                draft.datasetId == batch.request.selection.datasetId && draft.auditId.isNotBlank() &&
                draft.recipe.errors().isEmpty()
            val validPlan = attempt.planId?.matches(Regex("[a-f0-9]{64}")) == true
            attempt.index == i + 1 &&
                (i == batch.attempts.lastIndex || attempt.state in QxDiscoveryBatch.TERMINAL) &&
                attempt.outcomeLabels.size <= 13 && attempt.outcomeLabels.all {
                    it.substringBefore('=') in allowedChecks && it.substringAfter('=') in setOf("PASS", "FAIL", "INCONCLUSIVE")
                } && when (attempt.state) {
                    QxAttemptState.REQUESTING, QxAttemptState.INTERRUPTED -> draft == null && attempt.planId == null
                    QxAttemptState.PROPOSED, QxAttemptState.DUPLICATE -> validDraft && attempt.planId == null
                    QxAttemptState.REJECTED -> attempt.planId == null
                    QxAttemptState.FROZEN, QxAttemptState.RUNNING, QxAttemptState.PAUSED,
                    QxAttemptState.COMPLETE, QxAttemptState.ABORTED -> validDraft && validPlan
                }
        }
    }

    private val allowedChecks = setOf("LOOK_AHEAD", "PBO", "DEFLATED_SHARPE", "PURGE_EMBARGO",
        "WALK_FORWARD", "WFO_CONSISTENCY", "BLOCK_BOOTSTRAP", "PARAMETER_STABILITY", "COST_STRESS",
        "CANDIDATE_BASELINE_COMPARISON", "RANDOM_ENTRY", "LATENCY_STRESS", "MISSING_DATA")

    private data class Prior(val batchId: String, val attempt: QxBatchAttempt)

    // Exact scope: same data, range, execution costs, seed and research settings.
    // A changed model, question or freeze time does not make the same recipe a new experiment.
    private fun sameScope(a: QxDiscoveryBatch, b: QxDiscoveryBatch): Boolean =
        a.datasetFingerprint == b.datasetFingerprint &&
            a.request.copy(frozenAtMs = 0L) == b.request.copy(frozenAtMs = 0L)

    private fun history(batch: QxDiscoveryBatch): List<Prior>? {
        if (File(directory, "quarantine").listFiles().orEmpty().any { it.name.contains(".json.") }) return null
        val files = directory.listFiles() ?: return null
        val known = files.filter { it.isFile && it.name.matches(Regex("^[a-f0-9-]{36}\\.json(?:\\.bak[12])?$")) }
            .map { it.name.substringBefore(".json") }.distinct().sorted()
        // Explicit mobile storage budget; never quietly omit older records.
        if (known.size > 256) return null
        val prior = ArrayList<Prior>()
        for (id in known) {
            if (id == batch.id) continue
            val loaded = load(id)
            if (loaded !is QxBatchResult.Saved) return null
            if (sameScope(batch, loaded.batch)) {
                loaded.batch.attempts.filter { a -> eligible(a) && a.draft?.let { d -> d.recipe.errors().isEmpty() &&
                    d.datasetId == batch.request.selection.datasetId } == true }
                    .forEach { prior += Prior(id, it) }
            }
        }
        return prior
    }

    /** Runs sequentially, at most three external requests in a batch including rejected/duplicate requests.
     * Pause is cooperative; a previously requested but unrecorded external response is never retried.
     */
    @Synchronized fun run(id: String, cancellation: OptimizationCancellation): QxBatchResult {
        val loaded = load(id)
        if (loaded !is QxBatchResult.Saved) return loaded
        var batch = loaded.batch
        val storage = store(id)
        fun save(next: QxDiscoveryBatch) {
            check(storage.save(next)) { "Discovery journal persistence failed; stopped." }
            batch = next
        }
        fun update(attempt: QxBatchAttempt) = save(batch.copy(attempts =
            if (batch.attempts.lastOrNull()?.index == attempt.index) batch.attempts.dropLast(1) + attempt
            else batch.attempts + attempt))
        fun result(note: String) = QxBatchResult.Saved(batch, note)
        if (!plans.permits(batch.request)) return QxBatchResult.Blocked("Check the existing reserved boundary and plan history.")
        val prepared = bridge.prepare(batch.request)
        if (prepared !is QxResearchPreparation.Ready || prepared.datasetFingerprint != batch.datasetFingerprint)
            return QxBatchResult.Blocked("Frozen development data changed or is unavailable.")
        try {
            if (batch.attempts.lastOrNull()?.state == QxAttemptState.REQUESTING) {
                val last = batch.attempts.last()
                update(last.copy(state = QxAttemptState.INTERRUPTED, reason = "External response uncertain; request counted and not retried."))
                return result("Interrupted external request recorded. Explicitly resume remaining attempts.")
            }
            val pastBatches = if (batch.finished || cancellation.isCancelled) emptyList() else history(batch)
                ?: return QxBatchResult.Blocked("Cross-batch memory unavailable or exceeds 256 journals; no new model call made.")
            while (!batch.finished && !cancellation.isCancelled) {
                var a = batch.attempts.lastOrNull()
                if (a == null || a.state in QxDiscoveryBatch.TERMINAL) {
                    val feedback = (batch.attempts + pastBatches.map { it.attempt })
                        .filter(::eligible)
                        .distinctBy { it.draft?.recipe?.configurationKey() }
                        .sortedByDescending { a -> a.outcomeLabels.any { it.endsWith("=FAIL") } }
                        .mapNotNull { past ->
                        val r = past.draft?.recipe ?: return@mapNotNull null
                        "Prior ${r.family.name} ${r.summary().take(120)}: ${past.state.name}; ${past.outcomeLabels.take(3).joinToString(",")}"
                    }.joinToString("\n").take(380)
                    val goal = (batch.question + "\nTry a distinct configuration. Prior development outcomes only:\n" + feedback).take(1000)
                    val pending = QxBatchAttempt(batch.attempts.size + 1, QxAttemptState.REQUESTING)
                    update(pending)
                    val response = try { propose(batch.request, batch.model, goal) }
                    catch (_: Exception) {
                        update(pending.copy(state = QxAttemptState.INTERRUPTED, reason = "External call did not return a usable response."))
                        return result("External call interrupted; no silent retry.")
                    }
                    when (response) {
                        is QxDiscoveryResult.Blocked -> {
                            update(pending.copy(state = QxAttemptState.REJECTED, reason = response.reason.take(400)))
                            return result("AI proposal blocked; stopped before another call.")
                        }
                        is QxDiscoveryResult.Proposed -> {
                            val draft = response.draft
                            if (draft.modelId != batch.model || draft.datasetId != batch.request.selection.datasetId ||
                                draft.recipe.errors().isNotEmpty()) {
                                update(pending.copy(state = QxAttemptState.REJECTED, draft = draft, reason = "Proposal identity or recipe invalid."))
                                return result("Invalid proposal recorded.")
                            }
                            val key = draft.recipe.configurationKey()
                            val duplicate = (batch.attempts.dropLast(1).map { Prior(batch.id, it) } + pastBatches)
                                .firstOrNull { eligible(it.attempt) && it.attempt.draft?.recipe?.configurationKey() == key }
                            if (duplicate != null) {
                                update(pending.copy(state = QxAttemptState.DUPLICATE, draft = draft,
                                    reason = "Exact recipe already proposed for the same research scope.",
                                    duplicateOfBatchId = duplicate.batchId, duplicateOfAttempt = duplicate.attempt.index))
                                continue
                            }
                            a = pending.copy(state = QxAttemptState.PROPOSED, draft = draft)
                            update(a)
                        }
                    }
                }
                if (cancellation.isCancelled) return result("Paused before next protocol action.")
                var attempt = checkNotNull(a)
                if (attempt.state == QxAttemptState.PROPOSED) {
                    val request = batch.request.copy(aiDraft = checkNotNull(attempt.draft))
                    when (val frozen = plans.freeze(request)) {
                        is QxPlanResult.Saved -> {
                            if (frozen.plan.datasetFingerprint != batch.datasetFingerprint) {
                                update(attempt.copy(state = QxAttemptState.REJECTED, reason = "Dataset fingerprint changed."))
                                return result("Data changed; batch stopped.")
                            }
                            attempt = attempt.copy(state = QxAttemptState.FROZEN, planId = frozen.plan.specHash)
                            update(attempt)
                        }
                        is QxPlanResult.Blocked -> {
                            update(attempt.copy(state = QxAttemptState.REJECTED, reason = frozen.reason.take(400)))
                            return result("Plan blocked; batch stopped.")
                        }
                        is QxPlanResult.Ready -> return QxBatchResult.Blocked("Unexpected freeze state.")
                    }
                }
                if (cancellation.isCancelled) return result("Paused with frozen plan.")
                val planId = checkNotNull(attempt.planId)
                val restored = plans.restore(planId)
                if (restored !is QxPlanResult.Ready || restored.prepared.datasetFingerprint != batch.datasetFingerprint)
                    return QxBatchResult.Blocked("Frozen plan is no longer reproducible.")
                val expected = bridge.prepare(batch.request.copy(aiDraft = checkNotNull(attempt.draft)))
                if (expected !is QxResearchPreparation.Ready || expected.spec.hash() != planId ||
                    expected.datasetFingerprint != batch.datasetFingerprint)
                    return QxBatchResult.Blocked("Frozen plan does not match the recorded batch attempt.")
                update(attempt.copy(state = QxAttemptState.RUNNING))
                val dossier = runPlan(planId, cancellation)
                if (dossier.specHash != planId || !dossier.simulatedOnly || !dossier.noPromotion)
                    return QxBatchResult.Blocked("Unexpected dossier identity or execution policy.")
                val state = when (dossier.status) {
                    ProtocolRunStatus.COMPLETE -> QxAttemptState.COMPLETE
                    ProtocolRunStatus.ABORTED -> QxAttemptState.ABORTED
                    ProtocolRunStatus.INCOMPLETE -> QxAttemptState.PAUSED
                }
                // Only outcome labels, not arbitrary source text or raw candle data, enter the next prompt.
                val labels = dossier.verdicts.filter { it.name in allowedChecks && it.outcome in setOf("PASS", "FAIL", "INCONCLUSIVE") }
                    .sortedBy { when (it.outcome) { "FAIL" -> 0; "INCONCLUSIVE" -> 1; else -> 2 } }
                    .map { it.name + "=" + it.outcome }.distinct().take(13)
                update(attempt.copy(state = state, dossierId = dossier.runId, outcomeLabels = labels,
                    reason = dossier.status.name))
                if (state == QxAttemptState.PAUSED) return result("Protocol incomplete; frozen plan can be verified and resumed.")
            }
            return result(if (batch.finished) "Attempt budget exhausted; no candidate automatically promoted." else "Paused.")
        } catch (_: Exception) {
            return QxBatchResult.Blocked("Discovery stopped; reopen the persisted journal before resuming.")
        }
    }
}
