package com.fot.core.p23.agent.knowledge

import com.fot.core.autonomous.evolution.PromotionState
import com.fot.core.autonomous.evolution.StrategyVersionRecord
import com.fot.core.p23.agent.MemoryQuery
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryEntry
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.common.Hashing

/** Result of a ledger operation. A rejection leaves the claim unchanged. */
sealed interface LedgerResult {
    data class Accepted(val entry: ResearchMemoryEntry) : LedgerResult
    data class Rejected(val code: String, val message: String) : LedgerResult
}

/** A new claim. [synthetic] or an UNKNOWN licence caps it at T4. */
data class ClaimDraft(
    val runId: String,
    val statement: String,
    val category: ResearchMemoryCategory,
    val datasetIds: List<String> = emptyList(),
    val synthetic: Boolean,
    val licenceUnknown: Boolean,
    val symbol: String = "",
    val timeframe: String = "",
    val regime: String = "",
    val strategyVersion: String = "",
    val limitations: List<String> = emptyList(),
    /** Context range the evidence covers (V5 R06); null = not recorded, so applicability treats it as out of distribution. */
    val evidenceContext: ClaimEvidenceContext? = null,
    /** What the claim is about; null = derived from [category]. */
    val subject: KnowledgeSubject? = null,
)

data class LedgerQuery(
    val base: MemoryQuery = MemoryQuery(),
    val tiers: Set<KnowledgeTier> = emptySet(),
    val minTier: KnowledgeTier? = null,
    val includeInvalidated: Boolean = true,
)

/**
 * The seven-tier knowledge ledger over [ResearchMemoryStore] (`fot-v5/07 §3`). Rules enforced here:
 * 1. one tier at a time, each move citing evidence IDs;
 * 2. the ledger cannot write T6; T6 only mirrors a human-approved `StrategyVersionStore` promotion;
 * 3. T7 never upgrades a claim; live observations attach to T5/T6 claims only;
 * 4. invalidation is append-only;
 * 5. synthetic datasets or an UNKNOWN licence cap the claim at T4.
 * Every event is hash-chained; a broken chain blocks new transitions until a human reviews.
 * The ledger has no API to approve or promote anything.
 */
class KnowledgeLedger(private val store: ResearchMemoryStore, private val nowMs: () -> Long = { System.currentTimeMillis() }) {
    var integrityHold: String? = null
        private set

    init {
        val problems = store.all().flatMap { KnowledgeChain.verify(it.id, it.transitions, it.invalidations, it.observations) }
        if (problems.isNotEmpty()) integrityHold = "Integrity failed: ${problems.first()} (${problems.size} problem(s)); new transitions blocked until a human reviews."
    }

    fun record(claim: ClaimDraft, tier: KnowledgeTier, evidenceIds: List<String>, actor: String): LedgerResult =
        record(claim, tier, evidenceIds, actor, "")

    internal fun record(claim: ClaimDraft, tier: KnowledgeTier, evidenceIds: List<String>, actor: String,
                        datasetFingerprint: String): LedgerResult {
        integrityHold?.let { return LedgerResult.Rejected(INTEGRITY_FAILED, it) }
        if (claim.runId.isBlank() || claim.statement.isBlank()) return LedgerResult.Rejected("INVALID_CLAIM", "runId and statement are required.")
        if (evidenceIds.isEmpty() || evidenceIds.any { it.isBlank() }) return LedgerResult.Rejected(EVIDENCE_REQUIRED, "Every claim cites evidence IDs.")
        when (tier) {
            KnowledgeTier.T6_PRODUCTION_APPROVED -> return LedgerResult.Rejected(T6_HUMAN_ONLY, "The ledger cannot write T6; it only mirrors a human-approved promotion.")
            KnowledgeTier.T7_LIVE_OBSERVATION -> return LedgerResult.Rejected(T7_NEVER_UPGRADES, "T7 is an observation attached to a T5/T6 claim, not a claim tier.")
            KnowledgeTier.T5_OOS_VALIDATED -> return LedgerResult.Rejected(ONE_TIER_AT_A_TIME, "A claim enters at T4 or below; T5 is reached by a transition.")
            else -> Unit
        }
        val cap = capOf(claim)
        capRejection(cap, tier, claim)?.let { return it }
        val at = nowMs()
        val id = "kl-${store.nextEntryOrdinal()}-${Hashing.sha256("${claim.runId}|${claim.statement}|$tier|$at").take(10)}"
        val base = ResearchMemoryEntry(
            id = id, runId = claim.runId, category = claim.category, statement = claim.statement, evidenceRefs = evidenceIds,
            limitations = claim.limitations, uncertaintyNote = "", recordedAtMs = at, symbol = claim.symbol, timeframe = claim.timeframe,
            regime = claim.regime, strategyVersion = claim.strategyVersion, datasetIds = claim.datasetIds, licenceCap = cap,
            datasetFingerprint = datasetFingerprint,
            ledgerNote = capNote(claim), evidenceContext = claim.evidenceContext, subject = claim.subject,
        )
        val entry = appendTransition(base, null, tier, evidenceIds, actor, at, "Recorded at ${tier.displayName}.")
        return if (store.insertLedgerEntry(entry)) LedgerResult.Accepted(entry) else LedgerResult.Rejected("PERSIST_FAILED", "Claim could not be stored.")
    }

    fun propose(claimId: String, toTier: KnowledgeTier, evidenceIds: List<String>, actor: String): LedgerResult {
        integrityHold?.let { return LedgerResult.Rejected(INTEGRITY_FAILED, it) }
        val entry = store.findById(claimId) ?: return LedgerResult.Rejected("UNKNOWN_CLAIM", "No claim $claimId.")
        chainProblem(entry)?.let { return it }
        val current = entry.tier ?: return LedgerResult.Rejected("NOT_A_TIERED_CLAIM", "Claim $claimId has no tier (data limitation or version link).")
        if (toTier == KnowledgeTier.T6_PRODUCTION_APPROVED) return LedgerResult.Rejected(T6_HUMAN_ONLY, "Only a human-approved promotion in the strategy version store can make a claim T6.")
        if (toTier == KnowledgeTier.T7_LIVE_OBSERVATION) return LedgerResult.Rejected(T7_NEVER_UPGRADES, "Live observations attach as evidence; they never upgrade a claim.")
        if (toTier.level != current.level + 1) return LedgerResult.Rejected(ONE_TIER_AT_A_TIME, "Claims move one tier at a time: ${current.name} → ${KnowledgeTier.ofLevel(current.level + 1)?.name}, not ${toTier.name}.")
        if (evidenceIds.isEmpty() || evidenceIds.any { it.isBlank() }) return LedgerResult.Rejected(EVIDENCE_REQUIRED, "A transition cites the evidence IDs that justify it.")
        entry.licenceCap?.let { cap ->
            if (toTier.level > cap.level) {
                val code = if (entry.ledgerNote.contains(UNKNOWN_LICENCE_NOTE)) TIER_CAP_LICENCE else TIER_CAP_SYNTHETIC
                return LedgerResult.Rejected(code, "Claim is capped at ${cap.name}: ${entry.ledgerNote.ifBlank { "synthetic or unverified dataset" }}.")
            }
        }
        if (toTier == KnowledgeTier.T4_BACKTEST_RESULT && (evidenceIds.none { it.startsWith(EXPERIMENT_PREFIX) } || evidenceIds.none { it.startsWith(RUN_CARD_PREFIX) })) {
            return LedgerResult.Rejected(MISSING_TIER_EVIDENCE, "T4 cites a completed experiment ($EXPERIMENT_PREFIX…) and its Run Card ($RUN_CARD_PREFIX…).")
        }
        if (toTier == KnowledgeTier.T5_OOS_VALIDATED && (evidenceIds.none { it.startsWith(WFO_PREFIX) } || evidenceIds.none { it.startsWith(STATS_PREFIX) })) {
            return LedgerResult.Rejected(MISSING_TIER_EVIDENCE, "T5 cites a walk-forward OOS pass ($WFO_PREFIX…) and statistics-suite verdicts ($STATS_PREFIX…).")
        }
        val updated = appendTransition(entry, current, toTier, evidenceIds, actor, nowMs(), "")
        return save(claimId, updated)
    }

    fun invalidate(claimId: String, reason: String, evidenceIds: List<String>): LedgerResult {
        integrityHold?.let { return LedgerResult.Rejected(INTEGRITY_FAILED, it) }
        val entry = store.findById(claimId) ?: return LedgerResult.Rejected("UNKNOWN_CLAIM", "No claim $claimId.")
        chainProblem(entry)?.let { return it }
        if (reason.isBlank() || evidenceIds.isEmpty()) return LedgerResult.Rejected(EVIDENCE_REQUIRED, "An invalidation states a reason and cites evidence.")
        val draft = Invalidation(entry.eventCount + 1, reason, evidenceIds, nowMs(), entry.lastEventHash ?: KnowledgeChain.genesis(claimId), "")
        val inv = draft.copy(hash = KnowledgeChain.invalidationHash(claimId, draft))
        return save(claimId, entry.copy(invalidations = entry.invalidations + inv))
    }

    fun attachObservation(claimId: String, text: String, supports: Boolean, evidenceIds: List<String>): LedgerResult =
        appendObservation(claimId, text, supports, null, null, evidenceIds, nowMs())

    /**
     * V5 R06: an observation with an explicit outcome and the market context it was made in. A
     * NEUTRAL observation is stored with `supports = false` and is not counted as a contradiction.
     */
    fun attachObservation(
        claimId: String,
        text: String,
        outcome: ObservationOutcome,
        context: MarketContextFingerprint,
        evidenceIds: List<String>,
        atMs: Long = nowMs(),
    ): LedgerResult = appendObservation(claimId, text, outcome == ObservationOutcome.SUPPORTS, outcome, context, evidenceIds, atMs)

    private fun appendObservation(
        claimId: String,
        text: String,
        supports: Boolean,
        outcome: ObservationOutcome?,
        context: MarketContextFingerprint?,
        evidenceIds: List<String>,
        atMs: Long,
    ): LedgerResult {
        integrityHold?.let { return LedgerResult.Rejected(INTEGRITY_FAILED, it) }
        val entry = store.findById(claimId) ?: return LedgerResult.Rejected("UNKNOWN_CLAIM", "No claim $claimId.")
        chainProblem(entry)?.let { return it }
        val tier = entry.tier
        if (tier == null || tier.level < KnowledgeTier.T5_OOS_VALIDATED.level) {
            return LedgerResult.Rejected(OBSERVATION_REQUIRES_T5, "Live observations attach to T5 or T6 claims only.")
        }
        if (text.isBlank() || evidenceIds.isEmpty()) return LedgerResult.Rejected(EVIDENCE_REQUIRED, "An observation states what was seen and cites evidence.")
        val draft = LiveObservation(
            entry.eventCount + 1, text, supports, evidenceIds, atMs, entry.lastEventHash ?: KnowledgeChain.genesis(claimId), "",
            outcome = outcome, context = context, contextHash = context?.canonicalHash().orEmpty(),
        )
        val obs = draft.copy(hash = KnowledgeChain.observationHash(claimId, draft))
        // Tier is deliberately unchanged: T7 never upgrades (or downgrades) a claim.
        return save(claimId, entry.copy(observations = entry.observations + obs))
    }

    /**
     * The only T6 write path: mirrors a `StrategyVersionStore` promotion that carries a recorded
     * human approval and the HUMAN_APPROVAL → PROMOTED transition. It approves nothing itself.
     */
    fun mirrorPromotion(claimId: String, promoted: StrategyVersionRecord): LedgerResult {
        integrityHold?.let { return LedgerResult.Rejected(INTEGRITY_FAILED, it) }
        val entry = store.findById(claimId) ?: return LedgerResult.Rejected("UNKNOWN_CLAIM", "No claim $claimId.")
        chainProblem(entry)?.let { return it }
        val approvedTransition = promoted.stateHistory.lastOrNull { it.from == PromotionState.HUMAN_APPROVAL && it.to == PromotionState.PROMOTED }
        val approval = promoted.approval
        if (promoted.state != PromotionState.PROMOTED || approval == null || approvedTransition == null) {
            return LedgerResult.Rejected(T6_HUMAN_ONLY, "Version ${promoted.versionId} is not a human-approved promotion.")
        }
        if (entry.tier != KnowledgeTier.T5_OOS_VALIDATED) return LedgerResult.Rejected(ONE_TIER_AT_A_TIME, "Only a T5 claim can mirror a promotion.")
        if (entry.isInvalidated) return LedgerResult.Rejected("CLAIM_INVALIDATED", "An invalidated claim cannot mirror a promotion.")
        val evidence = listOf("strategy-version:${promoted.versionId}", "approval:${approval.reference}")
        val updated = appendTransition(entry, entry.tier, KnowledgeTier.T6_PRODUCTION_APPROVED, evidence, PROMOTION_MIRROR_ACTOR, approvedTransition.atEpochMs, "Mirrors human-approved promotion.")
        return save(claimId, updated)
    }

    fun query(q: LedgerQuery): List<ResearchMemoryEntry> {
        val base = store.query(q.base.copy(limit = 100)).takeIf { q.base.text != null } ?: store.all().filter { e ->
            (q.base.category == null || e.category == q.base.category) &&
                (q.base.symbol.isNullOrBlank() || e.symbol.equals(q.base.symbol, ignoreCase = true)) &&
                (q.base.timeframe.isNullOrBlank() || e.timeframe.equals(q.base.timeframe, ignoreCase = true))
        }
        return base.filter { e ->
            (q.tiers.isEmpty() || e.tier in q.tiers) &&
                (q.minTier == null || (e.tier?.level ?: 0) >= q.minTier.level) &&
                (q.includeInvalidated || !e.isInvalidated)
        }.sortedByDescending { it.recordedAtMs }.take(q.base.limit.coerceIn(1, 1_000))
    }

    /** A human clears the integrity hold after review; claims whose chain is broken stay blocked. */
    fun clearIntegrityHold(reviewerId: String): Boolean {
        if (reviewerId.isBlank()) return false
        integrityHold = null
        return true
    }

    private fun capOf(claim: ClaimDraft): KnowledgeTier? = if (claim.synthetic || claim.licenceUnknown) KnowledgeTier.T4_BACKTEST_RESULT else null

    private fun capNote(claim: ClaimDraft): String = listOfNotNull(
        if (claim.synthetic) SYNTHETIC_NOTE else null,
        if (claim.licenceUnknown) UNKNOWN_LICENCE_NOTE else null,
    ).joinToString(" ")

    private fun capRejection(cap: KnowledgeTier?, tier: KnowledgeTier, claim: ClaimDraft): LedgerResult.Rejected? {
        if (cap == null || tier.level <= cap.level) return null
        return if (claim.synthetic) LedgerResult.Rejected(TIER_CAP_SYNTHETIC, SYNTHETIC_NOTE) else LedgerResult.Rejected(TIER_CAP_LICENCE, UNKNOWN_LICENCE_NOTE)
    }

    private fun chainProblem(entry: ResearchMemoryEntry): LedgerResult.Rejected? {
        val problems = KnowledgeChain.verify(entry.id, entry.transitions, entry.invalidations, entry.observations)
        if (problems.isEmpty()) return null
        integrityHold = "Integrity failed: ${problems.first()}; new transitions blocked until a human reviews."
        return LedgerResult.Rejected(INTEGRITY_FAILED, integrityHold!!)
    }

    private fun appendTransition(entry: ResearchMemoryEntry, from: KnowledgeTier?, to: KnowledgeTier, evidence: List<String>, actor: String, at: Long, note: String): ResearchMemoryEntry {
        val draft = TierTransition(entry.eventCount + 1, from, to, evidence, actor, at, KnowledgeChain.POLICY_VERSION, note, entry.lastEventHash ?: KnowledgeChain.genesis(entry.id), "")
        val t = draft.copy(hash = KnowledgeChain.transitionHash(entry.id, draft))
        return entry.copy(tier = to, transitions = entry.transitions + t)
    }

    private fun save(claimId: String, updated: ResearchMemoryEntry): LedgerResult =
        store.updateEntry(claimId) { updated }?.let { LedgerResult.Accepted(it) } ?: LedgerResult.Rejected("PERSIST_FAILED", "Claim could not be stored; unchanged.")

    companion object {
        const val PROMOTION_MIRROR_ACTOR = "strategy-version-store-promotion-mirror"
        const val INTEGRITY_FAILED = "INTEGRITY_FAILED"
        const val EVIDENCE_REQUIRED = "EVIDENCE_REQUIRED"
        const val ONE_TIER_AT_A_TIME = "ONE_TIER_AT_A_TIME"
        const val T6_HUMAN_ONLY = "T6_HUMAN_ONLY"
        const val T7_NEVER_UPGRADES = "T7_NEVER_UPGRADES"
        const val TIER_CAP_SYNTHETIC = "TIER_CAP_SYNTHETIC"
        const val TIER_CAP_LICENCE = "TIER_CAP_LICENCE"
        const val MISSING_TIER_EVIDENCE = "MISSING_TIER_EVIDENCE"
        const val OBSERVATION_REQUIRES_T5 = "OBSERVATION_REQUIRES_T5"
        const val EXPERIMENT_PREFIX = "experiment:"
        const val RUN_CARD_PREFIX = "runcard:"
        const val WFO_PREFIX = "wfo:"
        const val STATS_PREFIX = "r02:"
        const val SYNTHETIC_NOTE = "Synthetic dataset: capped at T4."
        const val UNKNOWN_LICENCE_NOTE = "Licence unknown: capped at T4."
    }
}
