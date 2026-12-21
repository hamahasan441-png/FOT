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
    /** Include recovery artefacts: a quarantined or backup-only batch must not disappear from history. */
    @Synchronized fun ids(): List<String> {
        val files = directory.listFiles().orEmpty().toList() +
            File(directory, "quarantine").listFiles().orEmpty().toList()
        return files.filter { it.isFile }.mapNotNull { file ->
            val id = file.name.substringBefore(".json", "")
            id.takeIf { validId.matches(it) && file.name.startsWith("$id.json") }
        }.distinct().sorted()
    }

    private fun hasEligibleRecipe(attempt: QxBatchAttempt): Boolean =
        attempt.draft != null && attempt.state in setOf(QxAttemptState.PROPOSED,
            QxAttemptState.FROZEN, QxAttemptState.RUNNING, QxAttemptState.PAUSED,
            QxAttemptState.COMPLETE, QxAttemptState.ABORTED)

    private fun sameResearchScope(a: QxDiscoveryBatch, b: QxDiscoveryBatch): Boolean =
        a.datasetFingerprint == b.datasetFingerprint &&
            a.request.copy(frozenAtMs = b.request.frozenAtMs) == b.request

    /** Exact matching only, scoped to frozen data, assumptions, seed and baseline.
     * Corrupt history is not treated as an empty knowledge base. */
    private fun priorAttempts(batch: QxDiscoveryBatch): List<QxBatchAttempt>? {
        val history = mutableListOf<QxBatchAttempt>()
        for (id in ids()) {
            if (id == batch.id) continue
            val previous = load(id)
            if (previous !is QxBatchResult.Saved) return null
            if (sameResearchScope(previous.batch, batch)) history.addAll(previous.batch.attempts)
        }
        return history
    }

    @Synchronized fun create(request: QxResearchRequest, model: String, question: String,
                             maxAttempts: Int): QxBatchResult {
        if (request.aiDraft != null || model.isBlank() || model != model.trim() || model.length > 200 ||
            question.length !in 8..600 || maxAttempts !in 1..3)
            return QxBatchResult.Blocked("Invalid discovery inputs; select 1–3 attempts and an exact model.")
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
        val quarantine = File(directory, "quarantine")
        if (quarantine.listFiles().orEmpty().any { it.name.startsWith("$id.json.") })
            return QxBatchResult.Blocked("Batch recovery requires review; no automatic replay.")
        return when (val loaded = store(id).load()) {
            is StoreLoadResult.Loaded -> if (loaded.recoveredFromBackup || loaded.value.id != id)
                QxBatchResult.Blocked("Batch backup/identity requires review; no automatic replay.")
            else QxBatchResult.Saved(loaded.value, "Loaded batch.")
            is StoreLoadResult.Empty -> QxBatchResult.Blocked("Batch not found.")
            is StoreLoadResult.Corrupt -> QxBatchResult.Blocked("Batch is corrupt; no automatic replay.")
        }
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
        val prepared = bridge.prepare(batch.request)
        if (prepared !is QxResearchPreparation.Ready || prepared.datasetFingerprint != batch.datasetFingerprint)
            return QxBatchResult.Blocked("Frozen development data changed or is unavailable.")
        try {
            if (batch.finished) return result("Attempt budget exhausted; no candidate automatically promoted.")
            val history = priorAttempts(batch)
                ?: return QxBatchResult.Blocked("Previous discovery journal requires review; no new model request.")
            if (batch.attempts.lastOrNull()?.state == QxAttemptState.REQUESTING) {
                val last = batch.attempts.last()
                update(last.copy(state = QxAttemptState.INTERRUPTED, reason = "External response uncertain; request counted and not retried."))
                return result("Interrupted external request recorded. Explicitly resume remaining attempts.")
            }
            while (!batch.finished && !cancellation.isCancelled) {
                var a = batch.attempts.lastOrNull()
                if (a == null || a.state in QxDiscoveryBatch.TERMINAL) {
                    val feedback = (history + batch.attempts).asReversed()
                        .filter(::hasEligibleRecipe)
                        .distinctBy { it.draft?.recipe?.configurationKey() }
                        .take(4).mapNotNull { past ->
                        val r = past.draft?.recipe ?: return@mapNotNull null
                        "Prior ${r.family.name} EMA=${r.fastPeriod}/${r.slowPeriod} RSI=${r.rsiPeriod}/${r.rsiThreshold} ATR=${r.atrMultiple} R=${r.targetR}: ${past.state.name}; ${past.outcomeLabels.take(3).joinToString(",")}"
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
                            if ((history + batch.attempts.dropLast(1)).any { hasEligibleRecipe(it) && it.draft?.recipe?.configurationKey() == draft.recipe.configurationKey() }) {
                                update(pending.copy(state = QxAttemptState.DUPLICATE, draft = draft, reason = "Exact recipe already proposed under matching research assumptions."))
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
                val allowedChecks = setOf("LOOK_AHEAD", "PBO", "DEFLATED_SHARPE", "PURGE_EMBARGO",
                    "WALK_FORWARD", "WFO_CONSISTENCY", "BLOCK_BOOTSTRAP", "PARAMETER_STABILITY", "COST_STRESS")
                val labels = dossier.verdicts.filter { it.name in allowedChecks && it.outcome in setOf("PASS", "FAIL", "INCONCLUSIVE") }
                    .sortedBy { when (it.outcome) { "FAIL" -> 0; "INCONCLUSIVE" -> 1; else -> 2 } }
                    .map { it.name + "=" + it.outcome }.distinct().take(12)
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
