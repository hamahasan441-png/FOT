package com.fot.core.p23.qx

import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import java.io.File

/** Only frozen inputs and identity; experiments and steps remain in the canonical protocol stores. */
@Serializable
data class QxFrozenPlan(val request: QxResearchRequest, val specHash: String, val datasetFingerprint: String)

sealed interface QxPlanResult {
    data class Saved(val plan: QxFrozenPlan) : QxPlanResult
    data class Ready(val prepared: QxResearchPreparation.Ready) : QxPlanResult
    data class Blocked(val reason: String) : QxPlanResult
}

/** One file per spec hash, no replacement of prior plans. Re-preparation is mandatory on resume. */
class QxFrozenPlanStore(private val directory: File, private val bridge: QxResearchBridge) {
    private val idPattern = Regex("^[a-f0-9]{64}$")
    private fun store(id: String) = P23JsonStore(File(directory, "$id.json"), QxFrozenPlan.serializer())
    @Synchronized fun ids(): List<String> = directory.listFiles().orEmpty()
        .filter { it.isFile && it.name.endsWith(".json") && idPattern.matches(it.nameWithoutExtension) }
        .map { it.nameWithoutExtension }.sorted()

    @Synchronized fun freeze(request: QxResearchRequest): QxPlanResult {
        val prepared = when (val p = bridge.prepare(request)) {
            is QxResearchPreparation.Blocked -> return QxPlanResult.Blocked(p.reason)
            is QxResearchPreparation.Ready -> p
        }
        val record = QxFrozenPlan(request, prepared.spec.hash(), prepared.datasetFingerprint)
        if (!idPattern.matches(record.specHash)) return QxPlanResult.Blocked("Invalid specification hash.")
        val storage = store(record.specHash)
        return when (val existing = storage.load()) {
            is StoreLoadResult.Loaded -> if (existing.value == record) QxPlanResult.Saved(record)
                else QxPlanResult.Blocked("Frozen plan identity mismatch.")
            is StoreLoadResult.Corrupt -> QxPlanResult.Blocked("Frozen plan is unreadable: " + existing.message)
            is StoreLoadResult.Empty -> if (existing.hadFiles) QxPlanResult.Blocked("Frozen plan recovery required.")
                else if (storage.save(record)) QxPlanResult.Saved(record)
                else QxPlanResult.Blocked(storage.lastSaveWarning ?: "Plan could not be saved.")
        }
    }

    @Synchronized fun restore(id: String): QxPlanResult {
        if (!idPattern.matches(id)) return QxPlanResult.Blocked("Invalid frozen plan ID.")
        val record = when (val read = store(id).load()) {
            is StoreLoadResult.Loaded -> read.value
            is StoreLoadResult.Corrupt -> return QxPlanResult.Blocked(read.message)
            is StoreLoadResult.Empty -> return QxPlanResult.Blocked("Frozen plan not found.")
        }
        if (record.specHash != id) return QxPlanResult.Blocked("Plan identity mismatch.")
        return when (val rebuilt = bridge.prepare(record.request)) {
            is QxResearchPreparation.Blocked -> QxPlanResult.Blocked(rebuilt.reason)
            is QxResearchPreparation.Ready -> if (rebuilt.spec.hash() != id ||
                rebuilt.datasetFingerprint != record.datasetFingerprint)
                QxPlanResult.Blocked("Frozen dataset or configuration changed; create a new plan.")
            else QxPlanResult.Ready(rebuilt)
        }
    }
}
