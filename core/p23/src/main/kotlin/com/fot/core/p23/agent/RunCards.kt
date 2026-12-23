package com.fot.core.p23.agent

import com.fot.core.p23.agent.knowledge.ClaimEvidenceContext
import com.fot.core.p23.agent.knowledge.Invalidation
import com.fot.core.p23.agent.knowledge.KnowledgeChain
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeMigration
import com.fot.core.p23.agent.knowledge.KnowledgeMigrationReport
import com.fot.core.p23.agent.knowledge.KnowledgeSubject
import com.fot.core.p23.agent.knowledge.KnowledgeTier
import com.fot.core.p23.agent.knowledge.LiveObservation
import com.fot.core.p23.agent.knowledge.TierTransition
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
    /** V5 H02 provenance: catalog dataset ID (or `synthetic:<seed>` / `uncataloged:<feed>`), fingerprint version and licence. */
    val datasetId: String? = null,
    val fingerprintVersion: Int? = null,
    val licence: String? = null,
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
    // V5 H02 provenance (null on cards written before H02; null fields are not hashed, so old cards verify).
    val datasetId: String? = null,
    val fingerprintVersion: Int? = null,
    val licence: String? = null,
)

object RunCardBuilder {
    // explicitNulls = false keeps the hash of cards written before optional fields existed (V5 H02).
    private val json = Json { encodeDefaults = true; explicitNulls = false }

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
            datasetId = input.datasetId,
            fingerprintVersion = input.fingerprintVersion,
            licence = input.licence,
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
    FAILED_EXPERIMENT("FAILED EXPERIMENT"),
    KNOWN_DATA_LIMITATION("KNOWN DATA LIMITATION"),
    REGIME_SPECIFIC_FINDING("REGIME-SPECIFIC FINDING"),
    STRATEGY_VERSION_HISTORY("STRATEGY VERSION HISTORY"),
}

/** Bounded retrieval query over research memory. Unknown future/similar strings return best matches only. */
data class MemoryQuery(
    val text: String? = null,
    val category: ResearchMemoryCategory? = null,
    val symbol: String? = null,
    val timeframe: String? = null,
    val regime: String? = null,
    val strategyVersion: String? = null,
    val verificationState: String? = null,
    val fromMs: Long? = null,
    val toMs: Long? = null,
    val limit: Int = 20,
)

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
    val runCardReferences: List<String> = emptyList(),
    val datasetFingerprint: String = "",
    val strategyVersion: String = "",
    val regime: String = "",
    val symbol: String = "",
    val timeframe: String = "",
    val confidenceSemantics: String = "Scores are uncalibrated diagnostics; not probability of profit.",
    val qualityState: String = "UNKNOWN",
    val invalidationConditions: List<String> = emptyList(),
    val verificationState: String = "",
    // V5 R03 knowledge-ledger fields. Defaults keep schema-1 payloads decodable.
    /** Knowledge tier; null = not a tier (data limitation or strategy-version link). */
    val tier: KnowledgeTier? = null,
    /** Catalog dataset IDs the claim rests on. */
    val datasetIds: List<String> = emptyList(),
    /** Highest tier this claim may reach (T4 for synthetic data or an UNKNOWN licence); null = uncapped. */
    val licenceCap: KnowledgeTier? = null,
    val transitions: List<TierTransition> = emptyList(),
    val invalidations: List<Invalidation> = emptyList(),
    val observations: List<LiveObservation> = emptyList(),
    val ledgerNote: String = "",
    /** V5 R06 (schema 3): the context range the claim's evidence covers; null = not recorded. */
    val evidenceContext: ClaimEvidenceContext? = null,
    /** What the claim is about (schema 4); null = derived from the category. */
    val subject: KnowledgeSubject? = null,
) {
    /** True when the latest ledger event is an invalidation (a later transition re-opens the claim). */
    val isInvalidated: Boolean
        get() = (invalidations.maxOfOrNull { it.sequence } ?: 0) > (transitions.maxOfOrNull { it.sequence } ?: 0)
    val lastEventHash: String? get() = (transitions.map { it.sequence to it.hash } + invalidations.map { it.sequence to it.hash } + observations.map { it.sequence to it.hash }).maxByOrNull { it.first }?.second
    val eventCount: Int get() = transitions.size + invalidations.size + observations.size
    val memoryId: String get() = id
    val summary: String get() = statement
    val createdAtMs: Long get() = recordedAtMs
}

sealed interface MemoryRecordResult {
    data class Recorded(val entry: ResearchMemoryEntry) : MemoryRecordResult
    data class Rejected(val code: String, val message: String) : MemoryRecordResult
}

@Serializable
data class ResearchMemoryFile(
    val entries: List<ResearchMemoryEntry> = emptyList(),
    val runCards: List<ResearchRunCard> = emptyList(),
    /**
     * Payload schema: 1 = pre-ledger file (field absent), 2 = knowledge ledger (V5 R03),
     * 3 = claim evidence context and observation outcome/context (V5 R06, additive),
     * 4 = subject of a claim and the end of its data (additive).
     */
    val schemaVersion: Int = 1,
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
    /** Payload schema this store writes: stays 1 only when a v1 → v2 migration failed. */
    private var payloadVersion: Int = KnowledgeMigration.CURRENT_SCHEMA
    /** Changes with every stored change, so that a search index knows when it is old. */
    @Volatile var revision: Int = 0
        private set
    /** Result of the v1 → v2 ledger migration run at load, if one was needed. */
    var lastMigration: KnowledgeMigrationReport? = null
        private set

    init {
        load()
    }

    /**
     * v1 → v3 knowledge-ledger migration (v2 → v3 is additive and leaves entries unchanged). The
     * old file is copied aside first and is the only thing left on disk if the migration or its
     * verification fails; a partial new file is never written.
     */
    private fun migrate(v1: ResearchMemoryFile) {
        val (migrated, report) = KnowledgeMigration.migrate(v1)
        lastMigration = report
        if (!report.ok) {
            lastLoadWarning = "Knowledge-ledger migration failed (${report.notes.lastOrNull() ?: "count mismatch"}); research memory kept at schema ${v1.schemaVersion}."
            payloadVersion = v1.schemaVersion
            return
        }
        val source = file
        if (source != null && source.exists()) {
            val suffix = if (v1.schemaVersion <= 1) ".v1-before-ledger" else ".v${v1.schemaVersion}-before-v${KnowledgeMigration.CURRENT_SCHEMA}"
            val copy = File(source.parentFile, source.name + suffix)
            if (!copy.exists() && runCatching { source.copyTo(copy) }.isFailure) {
                lastLoadWarning = "Could not keep a copy of the schema-${v1.schemaVersion} research memory; migration postponed."
                payloadVersion = v1.schemaVersion
                return
            }
        }
        val previous = entries
        entries = migrated.entries.toMutableList()
        payloadVersion = KnowledgeMigration.CURRENT_SCHEMA
        if (!persist()) {
            entries = previous
            payloadVersion = v1.schemaVersion
            lastLoadWarning = "Knowledge-ledger migration could not be saved; schema-${v1.schemaVersion} file left untouched."
        }
    }

    private fun load() {
        val s = store ?: return
        when (val loaded = s.load()) {
            is StoreLoadResult.Loaded -> {
                entries = loaded.value.entries.toMutableList()
                runCards = loaded.value.runCards.toMutableList()
                payloadVersion = loaded.value.schemaVersion
                if (loaded.recoveredFromBackup) lastLoadWarning = "Research memory recovered from backup after corrupt primary file."
                if (loaded.value.schemaVersion < KnowledgeMigration.CURRENT_SCHEMA) migrate(loaded.value)
            }
            is StoreLoadResult.Empty -> Unit
            is StoreLoadResult.Corrupt -> {
                lastLoadWarning = "Research memory file is corrupt/unreadable: ${loaded.message}. Quarantined at ${loaded.quarantineFile ?: "n/a"}; started empty without overwriting source data."
            }
        }
    }

    @Synchronized
    private fun persist(): Boolean {
        revision++
        val s = store ?: return true
        val ok = s.save(ResearchMemoryFile(entries.toList(), runCards.toList(), payloadVersion))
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
        runCardReferences: List<String> = emptyList(),
        datasetFingerprint: String = "",
        strategyVersion: String = "",
        regime: String = "",
        symbol: String = "",
        timeframe: String = "",
        confidenceSemantics: String = "Scores are uncalibrated diagnostics; not probability of profit.",
        qualityState: String = "UNKNOWN",
        invalidationConditions: List<String> = emptyList(),
        verificationState: String = "",
    ): MemoryRecordResult {
        if (runId.isBlank() || statement.isBlank()) return MemoryRecordResult.Rejected("INVALID_MEMORY", "runId and statement are required.")
        val storedCard = runCards.firstOrNull { it.runId == runId }
        if (category == ResearchMemoryCategory.VERIFIED_FINDING) {
            val card = storedCard
                ?: return MemoryRecordResult.Rejected("VERIFIED_WITHOUT_RUN_CARD", "VERIFIED_FINDING requires a stored, hash-verified run card.")
            if (!RunCardBuilder.verify(card)) return MemoryRecordResult.Rejected("RUN_CARD_HASH_MISMATCH", "Run card hash mismatch; cannot record verified finding.")
            if (evidenceRefs.isEmpty() || evidenceRefs.any { it.isBlank() }) return MemoryRecordResult.Rejected("VERIFIED_WITHOUT_EVIDENCE", "VERIFIED_FINDING requires non-empty evidence references.")
            if (card.status != "COMPLETED") return MemoryRecordResult.Rejected("VERIFIED_NON_COMPLETED_RUN", "VERIFIED_FINDING requires a completed run; card status is ${card.status}.")
        }
        if (verificationState.equals("VERIFIED_BY_RUN_CARD", ignoreCase = true) && category == ResearchMemoryCategory.FAILED_EXPERIMENT) {
            return MemoryRecordResult.Rejected("VERIFICATION_STATE_CONFLICT", "A failed experiment cannot be recorded as a verified finding.")
        }
        val effectiveRunCardRefs = runCardReferences.ifEmpty {
            storedCard?.let { listOf("runcard:${it.cardHash}") } ?: emptyList()
        }
        val effectiveVerificationState = verificationState.ifBlank {
            when (category) {
                ResearchMemoryCategory.VERIFIED_FINDING -> "VERIFIED_BY_RUN_CARD"
                ResearchMemoryCategory.REJECTED_HYPOTHESIS -> "REJECTED"
                ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT -> "INCONCLUSIVE"
                ResearchMemoryCategory.UNTESTED_ASSUMPTION -> "UNTESTED"
                ResearchMemoryCategory.FAILED_EXPERIMENT -> "OBSERVED_FAILURE"
                ResearchMemoryCategory.KNOWN_DATA_LIMITATION -> "KNOWN_LIMITATION"
                ResearchMemoryCategory.REGIME_SPECIFIC_FINDING -> "REGIME_SCOPED"
                ResearchMemoryCategory.STRATEGY_VERSION_HISTORY -> "HISTORY_REFERENCE"
            }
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
            runCardReferences = effectiveRunCardRefs.distinct(),
            datasetFingerprint = datasetFingerprint,
            strategyVersion = strategyVersion,
            regime = regime,
            symbol = symbol,
            timeframe = timeframe,
            confidenceSemantics = confidenceSemantics,
            qualityState = qualityState,
            invalidationConditions = invalidationConditions,
            verificationState = effectiveVerificationState,
        ).let { KnowledgeMigration.assignInitialTier(it, storedCard, recordedAtMs, capAtBacktest = true) }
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
    @Synchronized
    fun findById(memoryId: String): ResearchMemoryEntry? = entries.firstOrNull { it.id == memoryId }
    @Synchronized
    fun updateEntry(memoryId: String, transform: (ResearchMemoryEntry) -> ResearchMemoryEntry): ResearchMemoryEntry? {
        val idx = entries.indexOfFirst { it.id == memoryId }
        if (idx < 0) return null
        val previous = entries[idx]
        val updated = transform(previous)
        entries[idx] = updated
        if (!persist()) { entries[idx] = previous; return null }
        return updated
    }

    /** Ledger write path (V5 R03): inserts a fully formed claim; rejected when the id exists. */
    @Synchronized
    internal fun insertLedgerEntry(entry: ResearchMemoryEntry): Boolean {
        if (entries.any { it.id == entry.id }) return false
        entries.add(entry)
        if (!persist()) { entries.remove(entry); return false }
        return true
    }

    @Synchronized
    fun nextEntryOrdinal(): Int = entries.size + 1

    /** Bounded retrieval with structured filters plus lexical similarity when text is supplied. */
    @Synchronized
    fun query(query: MemoryQuery): List<ResearchMemoryEntry> {
        val limit = query.limit.coerceIn(1, 100)
        val tokens = query.text?.lowercase()?.split(Regex("[^a-z0-9]+"))?.filter { it.length >= 3 }?.toSet().orEmpty()
        val filtered = entries.filter { e ->
            (query.category == null || e.category == query.category) &&
                (query.symbol.isNullOrBlank() || e.symbol.equals(query.symbol, ignoreCase = true)) &&
                (query.timeframe.isNullOrBlank() || e.timeframe.equals(query.timeframe, ignoreCase = true)) &&
                (query.regime.isNullOrBlank() || e.regime.contains(query.regime, ignoreCase = true)) &&
                (query.strategyVersion.isNullOrBlank() || e.strategyVersion.contains(query.strategyVersion, ignoreCase = true)) &&
                (query.verificationState.isNullOrBlank() || e.verificationState.equals(query.verificationState, ignoreCase = true)) &&
                (query.fromMs == null || e.recordedAtMs >= query.fromMs) &&
                (query.toMs == null || e.recordedAtMs <= query.toMs)
        }
        val scored = if (tokens.isEmpty()) {
            filtered.sortedWith(compareByDescending<ResearchMemoryEntry> { it.recordedAtMs }.thenByDescending { it.id })
        } else {
            val hay = { e: ResearchMemoryEntry -> listOf(e.statement, e.regime, e.symbol, e.timeframe, e.strategyVersion, e.limitations.joinToString(" "), e.invalidationConditions.joinToString(" ")).joinToString(" ").lowercase() }
            filtered.map { e ->
                val h = hay(e)
                e to tokens.count { h.contains(it) }
            }.filter { it.second > 0 }
                .sortedWith(compareByDescending<Pair<ResearchMemoryEntry, Int>> { it.second }.thenByDescending { it.first.recordedAtMs })
                .map { it.first }
        }
        return scored.take(limit)
    }

    /** Verifies run-card hash, completed status and reference integrity for all entries. */
    @Synchronized
    fun verifyIntegrity(): List<String> {
        val problems = ArrayList<String>()
        val seenIds = HashSet<String>()
        entries.forEach { e ->
            if (!seenIds.add(e.id)) problems.add("Duplicate memory id ${e.id}.")
            if (e.statement.isBlank()) problems.add("Memory ${e.id} has blank statement.")
            if (e.category == ResearchMemoryCategory.VERIFIED_FINDING) {
                val card = runCards.firstOrNull { it.runId == e.runId }
                if (card == null) problems.add("Memory ${e.id} is VERIFIED_FINDING but run card '${e.runId}' is missing.")
                else {
                    if (!RunCardBuilder.verify(card)) problems.add("Memory ${e.id}: run card hash verification failed.")
                    if (card.status != "COMPLETED") problems.add("Memory ${e.id}: verified finding requires COMPLETED run card, found ${card.status}.")
                }
                if (e.evidenceRefs.isEmpty()) problems.add("Memory ${e.id}: verified finding has no evidence references.")
            }
            e.runCardReferences.forEach { ref ->
                val normalized = ref.removePrefix("runcard:")
                val card = runCards.firstOrNull { it.runId == ref || it.cardHash == normalized || it.runId == normalized }
                if (card == null) problems.add("Memory ${e.id}: runCardReference '$ref' does not resolve to a stored run card.")
                else if (!RunCardBuilder.verify(card)) problems.add("Memory ${e.id}: referenced run card hash verification failed.")
            }
            if (e.verificationState == "VERIFIED_BY_RUN_CARD" && e.category == ResearchMemoryCategory.FAILED_EXPERIMENT) {
                problems.add("Memory ${e.id}: FAILED_EXPERIMENT cannot be VERIFIED_BY_RUN_CARD.")
            }
            problems.addAll(KnowledgeChain.verify(e.id, e.transitions, e.invalidations, e.observations))
            if (e.tier == KnowledgeTier.T6_PRODUCTION_APPROVED && e.transitions.lastOrNull { it.toTier == KnowledgeTier.T6_PRODUCTION_APPROVED }?.actor != KnowledgeLedger.PROMOTION_MIRROR_ACTOR) {
                problems.add("Memory ${e.id}: T6 written outside the promotion mirror.")
            }
        }
        return problems
    }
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
