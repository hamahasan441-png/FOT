package com.fot.core.p23.agent

import com.fot.core.p23.common.Hashing
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class RunCardInput(
    val runId: String,
    val researchQuestion: String,
    val datasetFingerprint: String,
    val instrument: String,
    val timeframe: String,
    val dataSourceIdentity: String,
    val strategyVersion: String,
    val templateVersion: String,
    val engineVersion: String,
    val modelIdentity: String = "NOT_CONFIGURED (deterministic engine)",
    val configurationHash: String,
    val costsAndAssumptions: String,
    val startedAtMs: Long,
    val finishedAtMs: Long,
    val resultMetrics: Map<String, String> = emptyMap(),
    val errors: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val reproducibilityInfo: String,
    val status: String = "COMPLETED",
    val syntheticResearchOnly: Boolean = true,
)

@Serializable
data class ResearchRunCard(
    val runId: String,
    val researchQuestion: String,
    val datasetFingerprint: String,
    val instrument: String,
    val timeframe: String,
    val dataSourceIdentity: String,
    val strategyVersion: String,
    val templateVersion: String,
    val engineVersion: String,
    val modelIdentity: String,
    val configurationHash: String,
    val costsAndAssumptions: String,
    val startedAtMs: Long,
    val finishedAtMs: Long,
    val resultMetrics: Map<String, String>,
    val errors: List<String>,
    val warnings: List<String>,
    val reproducibilityInfo: String,
    val status: String,
    val syntheticResearchOnly: Boolean,
    val cardHash: String,
)

object RunCardBuilder {
    private val json = Json { encodeDefaults = true }

    fun build(input: RunCardInput): ResearchRunCard {
        require(input.runId.isNotBlank()) { "runId must not be blank" }
        require(input.researchQuestion.isNotBlank()) { "researchQuestion must not be blank" }
        require(input.datasetFingerprint.isNotBlank()) { "datasetFingerprint must not be blank" }
        require(input.configurationHash.isNotBlank()) { "configurationHash must not be blank" }
        val unsigned = ResearchRunCard(
            runId = input.runId,
            researchQuestion = input.researchQuestion,
            datasetFingerprint = input.datasetFingerprint,
            instrument = input.instrument,
            timeframe = input.timeframe,
            dataSourceIdentity = input.dataSourceIdentity,
            strategyVersion = input.strategyVersion,
            templateVersion = input.templateVersion,
            engineVersion = input.engineVersion,
            modelIdentity = input.modelIdentity,
            configurationHash = input.configurationHash,
            costsAndAssumptions = input.costsAndAssumptions,
            startedAtMs = input.startedAtMs,
            finishedAtMs = input.finishedAtMs,
            resultMetrics = input.resultMetrics.toSortedMap(),
            errors = input.errors,
            warnings = input.warnings,
            reproducibilityInfo = input.reproducibilityInfo,
            status = input.status,
            syntheticResearchOnly = input.syntheticResearchOnly,
            cardHash = "",
        )
        val hash = Hashing.sha256(json.encodeToString(unsigned.copy(cardHash = "")))
        return unsigned.copy(cardHash = hash)
    }

    fun verify(card: ResearchRunCard): Boolean {
        val expected = Hashing.sha256(json.encodeToString(card.copy(cardHash = "")))
        return expected == card.cardHash
    }
}

@Serializable
enum class ResearchMemoryCategory(val label: String) {
    VERIFIED_FINDING("VERIFIED FINDING"),
    REJECTED_HYPOTHESIS("REJECTED HYPOTHESIS"),
    INCONCLUSIVE_EXPERIMENT("INCONCLUSIVE EXPERIMENT"),
    UNTESTED_ASSUMPTION("UNTESTED ASSUMPTION"),
}

@Serializable
data class ResearchMemoryEntry(
    val id: String,
    val runId: String,
    val category: ResearchMemoryCategory,
    val statement: String,
    val evidenceRefs: List<String>,
    val limitations: List<String>,
    val uncertaintyNote: String,
    val recordedAtMs: Long,
)

sealed interface MemoryRecordResult {
    data class Recorded(val entry: ResearchMemoryEntry) : MemoryRecordResult
    data class Rejected(val code: String, val message: String) : MemoryRecordResult
}

@Serializable
data class ResearchMemoryFile(
    val entries: List<ResearchMemoryEntry> = emptyList(),
    val runCards: List<ResearchRunCard> = emptyList(),
)

/**
 * Durable research memory plus append-only run cards. VERIFIED_FINDING requires evidence
 * references and a verified run-card hash; without them the record is rejected (fail-closed).
 */
class ResearchMemoryStore(
    private val file: File? = null,
    private val nowMs: () -> Long = { 0L },
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val store: P23JsonStore<ResearchMemoryFile>? = file?.let {
        P23JsonStore(it, ResearchMemoryFile.serializer(), schemaVersion = 1, nowMs = nowMs)
    }
    private var entries: MutableList<ResearchMemoryEntry> = ArrayList()
    private var runCards: MutableList<ResearchRunCard> = ArrayList()
    var lastLoadWarning: String? = null
        private set
    private var lastPersistWarning: String? = null

    init {
        load()
    }

    private fun load() {
        val s = store ?: return
        when (val loaded = s.load()) {
            is StoreLoadResult.Loaded -> {
                entries = loaded.value.entries.toMutableList()
                runCards = loaded.value.runCards.toMutableList()
                if (loaded.recoveredFromBackup) lastLoadWarning = "Research memory recovered from backup after corrupt primary file."
            }
            is StoreLoadResult.Empty -> Unit
            is StoreLoadResult.Corrupt -> {
                lastLoadWarning = "Research memory file is corrupt/unreadable: ${loaded.message}. Quarantined at ${loaded.quarantineFile ?: "n/a"}; started empty without overwriting source data."
            }
        }
    }

    @Synchronized
    private fun persist(): Boolean {
        val s = store ?: return true
        val ok = s.save(ResearchMemoryFile(entries.toList(), runCards.toList()))
        lastPersistWarning = s.lastSaveWarning
        return ok
    }

    @Synchronized
    fun recordRunCard(card: ResearchRunCard): Boolean {
        if (!RunCardBuilder.verify(card)) {
            lastPersistWarning = "Run card ${card.runId} failed hash verification; not stored."
            return false
        }
        val exists = runCards.any { it.cardHash == card.cardHash }
        if (exists) return true
        runCards.add(card)
        if (runCards.size > 2_000) runCards.removeAt(0)
        if (!persist()) {
            runCards.remove(card)
            return false
        }
        return true
    }

    @Synchronized
    fun record(
        runId: String,
        category: ResearchMemoryCategory,
        statement: String,
        evidenceRefs: List<String>,
        limitations: List<String> = emptyList(),
        uncertaintyNote: String = "",
        recordedAtMs: Long = nowMs(),
    ): MemoryRecordResult {
        if (runId.isBlank() || statement.isBlank()) return MemoryRecordResult.Rejected("INVALID_MEMORY", "runId and statement are required.")
        if (category == ResearchMemoryCategory.VERIFIED_FINDING) {
            val card = runCards.firstOrNull { it.runId == runId }
                ?: return MemoryRecordResult.Rejected("VERIFIED_WITHOUT_RUN_CARD", "VERIFIED_FINDING requires a stored, hash-verified run card.")
            if (!RunCardBuilder.verify(card)) return MemoryRecordResult.Rejected("RUN_CARD_HASH_MISMATCH", "Run card hash mismatch; cannot record verified finding.")
            if (evidenceRefs.isEmpty() || evidenceRefs.any { it.isBlank() }) return MemoryRecordResult.Rejected("VERIFIED_WITHOUT_EVIDENCE", "VERIFIED_FINDING requires non-empty evidence references.")
            if (card.status != "COMPLETED") return MemoryRecordResult.Rejected("VERIFIED_NON_COMPLETED_RUN", "VERIFIED_FINDING requires a completed run; card status is ${card.status}.")
        }
        val entry = ResearchMemoryEntry(
            id = "mem-${entries.size + 1}-${Hashing.sha256("$runId|$category|$statement|$recordedAtMs").take(8)}",
            runId = runId,
            category = category,
            statement = statement,
            evidenceRefs = evidenceRefs,
            limitations = limitations,
            uncertaintyNote = uncertaintyNote,
            recordedAtMs = recordedAtMs,
        )
        entries.add(entry)
        if (!persist()) {
            entries.remove(entry)
            lastPersistWarning = "Could not persist research memory; entry was not recorded."
            return MemoryRecordResult.Rejected("PERSIST_FAILED", "Could not persist research memory; entry was not recorded.")
        }
        return MemoryRecordResult.Recorded(entry)
    }

    @Synchronized
    fun all(): List<ResearchMemoryEntry> = entries.toList()
    @Synchronized
    fun cards(): List<ResearchRunCard> = runCards.toList()
    @Synchronized
    fun byCategory(category: ResearchMemoryCategory): List<ResearchMemoryEntry> = entries.filter { it.category == category }
    @Synchronized
    fun counts(): Map<ResearchMemoryCategory, Int> = ResearchMemoryCategory.entries.associateWith { c -> entries.count { it.category == c } }
    val persistWarning: String? get() = lastPersistWarning
}

@Serializable
data class RunCardLogFile(val cards: List<ResearchRunCard> = emptyList())

class RunCardStore(private val file: File? = null, private val nowMs: () -> Long = { 0L }) {
    private val store = file?.let { P23JsonStore(it, RunCardLogFile.serializer(), schemaVersion = 1, nowMs = nowMs) }
    private val cards = ArrayList<ResearchRunCard>()
    var lastLoadWarning: String? = null
        private set

    init {
        when (val loaded = store?.load()) {
            is StoreLoadResult.Loaded -> cards.addAll(loaded.value.cards.filter { RunCardBuilder.verify(it) })
            is StoreLoadResult.Corrupt -> lastLoadWarning = "Run-card log corrupt: ${loaded.message}; quarantined at ${loaded.quarantineFile ?: "n/a"}."
            else -> Unit
        }
    }

    @Synchronized
    fun append(card: ResearchRunCard): Boolean {
        if (!RunCardBuilder.verify(card)) return false
        cards.add(card)
        val ok = store?.save(RunCardLogFile(cards.toList())) ?: true
        if (!ok) cards.removeAt(cards.lastIndex)
        return ok
    }

    @Synchronized
    fun all(): List<ResearchRunCard> = cards.toList()
}
