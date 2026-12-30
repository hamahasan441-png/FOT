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
class QxFrozenPlanStore(
    private val directory: File,
    private val bridge: QxResearchBridge,
    /** First time that something else reserves in a dataset, or null when that cannot be checked. */
    private val otherLimit: (String) -> Long? = { Long.MAX_VALUE },
    /** All datasets that hold bars of this one, with itself. What one reserves, all reserve. */
    private val sameBars: (String) -> Set<String> = ::setOf,
    private val coverageEnd: (String) -> Long? = { null },
) {
    private val idPattern = Regex("^[a-f0-9]{64}$")
    private fun store(id: String) = P23JsonStore(File(directory, "$id.json"), QxFrozenPlan.serializer())
    @Synchronized fun ids(): List<String> = directory.listFiles().orEmpty()
        .filter { it.isFile && it.name.endsWith(".json") && idPattern.matches(it.nameWithoutExtension) }
        .map { it.nameWithoutExtension }.sorted()

    /** Earliest cutoff in this installation's immutable QX plans, scoped to the catalog ID.
     * Missing or recovered history must not silently expand the development window.
     */
    fun developmentLimit(datasetId: String): Long? = developmentLimitFrom(datasetId, Long.MIN_VALUE)

    /** For readers that enforce a lower bound before decoding prices, including warm-up.
     * An old archive cannot reserve dates after its last close. A chart or an unbounded
     * request still uses the earliest cutoff across the entire history. */
    fun developmentLimitFrom(datasetId: String, fromMs: Long): Long? {
        val same = (sameBars(datasetId) + datasetId).filterTo(mutableSetOf()) { id ->
            id == datasetId || fromMs == Long.MIN_VALUE || (coverageEnd(id) ?: Long.MAX_VALUE) > fromMs
        }
        val other = same.minOf { otherLimit(it) ?: return null }
        return ownLimit(same)?.let { minOf(it, other) }
    }

    @Synchronized private fun ownLimit(datasetIds: Set<String>): Long? {
        val records = all() ?: return null
        return records.filter { it.request.selection.datasetId in datasetIds }.minOfOrNull { it.request.reservedFromMs } ?: Long.MAX_VALUE
    }

    /** Every plan, or null when one is missing, damaged or only an older copy. */
    @Synchronized fun all(): List<QxFrozenPlan>? {
        if (!directory.exists()) return emptyList()
        val files = directory.listFiles() ?: return null
        val quarantine = File(directory, "quarantine")
        if (quarantine.exists() && quarantine.listFiles()?.isEmpty() != true) return null
        val records = ArrayList<QxFrozenPlan>()
        for (file in files) {
            if (!file.name.contains(".json")) continue
            val id = file.name.substringBefore(".json")
            if (!idPattern.matches(id) || !file.isFile || file.name != "$id.json") return null
            val loaded = store(id).load()
            if (loaded !is StoreLoadResult.Loaded) return null
            val record = loaded.value
            if (loaded.recoveredFromBackup || record.specHash != id || record.request.reservedFromMs <= 0L) return null
            records += record
        }
        return records.sortedBy { it.specHash }
    }

    internal fun permits(request: QxResearchRequest): Boolean {
        val limit = developmentLimitFrom(request.selection.datasetId, request.selection.fromMs ?: Long.MIN_VALUE) ?: return false
        return request.reservedFromMs <= limit
    }

    @Synchronized fun freeze(request: QxResearchRequest): QxPlanResult {
        if (!permits(request)) return QxPlanResult.Blocked("Earlier reserved boundary or unreadable frozen history.")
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
        val limit = developmentLimitFrom(record.request.selection.datasetId, record.request.selection.fromMs ?: Long.MIN_VALUE)
            ?: return QxPlanResult.Blocked("Cannot verify reserved history.")
        if (record.request.reservedFromMs > limit)
            return QxPlanResult.Blocked("An earlier reserved boundary now protects this dataset.")
        return when (val rebuilt = bridge.prepare(record.request)) {
            is QxResearchPreparation.Blocked -> QxPlanResult.Blocked(rebuilt.reason)
            is QxResearchPreparation.Ready -> if (rebuilt.spec.hash() != id ||
                rebuilt.datasetFingerprint != record.datasetFingerprint)
                QxPlanResult.Blocked("Frozen dataset or configuration changed; create a new plan.")
            else QxPlanResult.Ready(rebuilt)
        }
    }
}
