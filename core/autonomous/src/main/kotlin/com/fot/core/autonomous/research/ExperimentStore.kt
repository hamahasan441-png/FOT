package com.fot.core.autonomous.research

import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.autonomous.storage.JsonFileStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

@Serializable
data class ExperimentDatasetRef(
    val symbol: String,
    val timeframeLabel: String,
    val feedId: String,
    val feedLabel: String,
    val isSynthetic: Boolean,
    val candleCount: Int,
    val dataFingerprint: String,
    /** V5 H02: dataset provenance. Null in records written before H02; see [effectiveProvenance]. */
    val provenance: DatasetProvenance? = null,
) {
    /** Recorded provenance, or for a pre-H02 record the provenance derived from the fields it stored. */
    val effectiveProvenance: DatasetProvenance
        get() = provenance ?: DatasetProvenance.legacy(feedId, feedLabel, isSynthetic, dataFingerprint)
}

@Serializable
data class CriterionCheck(
    val criterion: String,
    val passed: Boolean,
    val evidence: String,
    val category: String = "ACCEPTANCE",
)

@Serializable
data class ExperimentRecord(
    val experimentId: String,
    val hypothesisId: String,
    val templateId: String,
    val experimentType: String,
    val reproducibleRef: String,
    val createdAtEpochMs: Long,
    val datasets: List<ExperimentDatasetRef>,
    val strategyConfigurations: List<String>,
    val templateConfigurations: List<String>,
    val baselineComparison: String,
    val testingMethodology: String,
    val acceptanceCriteria: List<String>,
    val rejectionCriteria: List<String>,
    val acceptanceChecks: List<CriterionCheck>,
    val rejectionChecks: List<CriterionCheck>,
    val verdict: String,
    val summary: String,
    val metrics: Map<String, Double>,
    val baselineDetail: String,
    val candidateDetail: String,
    val oosDetail: String,
    val alternativeExplanations: List<String>,
    val limitations: List<String>,
    val syntheticResearchOnly: Boolean = true,
    val lookAheadGuard: Boolean = true,
    val recordHash: String = "",
)

@Serializable
data class HypothesisResult(
    val hypothesisId: String,
    val experimentId: String,
    val verdict: String,
    val summary: String,
    val metrics: Map<String, Double>,
    val acceptanceChecks: List<CriterionCheck>,
    val rejectionChecks: List<CriterionCheck>,
    val evidenceExperimentIds: List<String>,
    val alternativeExplanations: List<String>,
    val limitations: List<String>,
    val remainingUncertainty: List<String>,
    val reproducibleExperimentRef: String,
    val completedAtEpochMs: Long,
    val syntheticResearchOnly: Boolean = true,
)

/**
 * Schema 1: records before V5 H02. Schema 2: dataset refs may carry [ExperimentDatasetRef.provenance].
 * Records are immutable, so a schema-1 file is migrated by reading it as is (its records keep their
 * hashes) and writing the header as 2 on the next append.
 */
@Serializable
data class ExperimentStoreFile(
    val schemaVersion: Int = ImmutableExperimentStore.SCHEMA_VERSION,
    val appendOnly: Boolean = true,
    val records: List<ExperimentRecord> = emptyList(),
)

sealed interface ExperimentAppendResult {
    data class Ok(val record: ExperimentRecord) : ExperimentAppendResult
    data class AlreadyExists(val existing: ExperimentRecord) : ExperimentAppendResult
    data class Rejected(val message: String) : ExperimentAppendResult
}

/**
 * Append-only immutable experiment record store. Existing records can never be edited or deleted.
 * Every record carries a SHA-256 hash of its canonical JSON content; persistence is atomic.
 */
class ImmutableExperimentStore(
    file: File? = null,
    private val clock: () -> Long = { 0L },
) {
    private val store: JsonFileStore<ExperimentStoreFile>? = file?.let {
        JsonFileStore(
            file = it,
            serializer = ExperimentStoreFile.serializer(),
            schemaSupported = { f -> f.schemaVersion in 1..SCHEMA_VERSION && f.appendOnly },
            schemaWarning = { f -> "Unsupported experiment store schema ${f.schemaVersion}" },
        )
    }
    private val records = LinkedHashMap<String, ExperimentRecord>()
    // explicitNulls = false: optional fields added later (null by default) are left out of the hashed
    // JSON, so records written before they existed keep verifying (V5 H02).
    private val json = Json { ignoreUnknownKeys = false; encodeDefaults = true; prettyPrint = false; explicitNulls = false }
    /** Schema of the file as loaded (1 for a pre-H02 file until the next append rewrites it). */
    var loadedSchemaVersion: Int = SCHEMA_VERSION
        private set
    var lastLoadWarning: String? = null
        private set
    var lastPersistWarning: String? = null
        private set
    private var loadedHashIssues: Int = 0

    val hashIntegrityIssues: Int get() = loadedHashIssues

    init {
        val decoded = store?.load { ExperimentStoreFile() } ?: ExperimentStoreFile()
        lastLoadWarning = store?.lastLoadWarning
        loadedSchemaVersion = decoded.schemaVersion
        decoded.records.forEach { rec ->
            if (!verifyRecordHash(rec)) loadedHashIssues++
            records[rec.experimentId] = rec
        }
    }

    @Synchronized fun all(): List<ExperimentRecord> = records.values.toList()
    @Synchronized fun find(id: String): ExperimentRecord? = records[id]
    @Synchronized fun count(): Int = records.size

    /** Appends a new record. Duplicate ids are refused and the existing immutable record is returned. */
    @Synchronized fun append(record: ExperimentRecord): ExperimentAppendResult {
        if (record.experimentId.isBlank() || record.hypothesisId.isBlank()) {
            return ExperimentAppendResult.Rejected("Experiment id and hypothesis id are required")
        }
        val stamped = record.copy(createdAtEpochMs = if (record.createdAtEpochMs > 0L) record.createdAtEpochMs else clock())
        val hashed = stamped.copy(recordHash = hashRecord(stamped.copy(recordHash = "")))
        records[record.experimentId]?.let { existing ->
            return if (existing.recordHash == hashed.recordHash) {
                ExperimentAppendResult.AlreadyExists(existing)
            } else {
                ExperimentAppendResult.Rejected("Experiment '${record.experimentId}' already exists with different content; immutable records cannot be modified")
            }
        }
        val prior = records.values.toList()
        records[hashed.experimentId] = hashed
        val saved = persist()
        if (!saved) {
            records.remove(hashed.experimentId)
            return ExperimentAppendResult.Rejected("Experiment record could not be persisted; append rolled back")
        }
        // Persist is all-or-nothing via atomic temp file; prior records are untouched.
        check(records.size == prior.size + 1)
        return ExperimentAppendResult.Ok(hashed)
    }

    fun verify(record: ExperimentRecord): Boolean = verifyRecordHash(record)

    @Synchronized fun verifyAll(): Boolean = records.values.all { verifyRecordHash(it) }

    private fun persist(): Boolean {
        val s = store ?: return true
        val ok = s.save(ExperimentStoreFile(records = records.values.toList()))
        lastPersistWarning = s.persistWarning
        return ok
    }

    private fun verifyRecordHash(record: ExperimentRecord): Boolean {
        if (record.recordHash.isBlank()) return false
        return hashRecord(record.copy(recordHash = "")) == record.recordHash
    }

    private fun hashRecord(record: ExperimentRecord): String {
        val text = json.encodeToString(ExperimentRecord.serializer(), record)
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val IN_MEMORY = "in-memory"
        const val SCHEMA_VERSION = 2
    }
}
