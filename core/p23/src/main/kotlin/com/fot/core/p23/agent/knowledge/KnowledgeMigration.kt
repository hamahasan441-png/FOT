package com.fot.core.p23.agent.knowledge

import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryEntry
import com.fot.core.p23.agent.ResearchMemoryFile
import com.fot.core.p23.agent.ResearchRunCard
import com.fot.core.p23.agent.RunCardBuilder

data class KnowledgeMigrationReport(
    val fromVersion: Int,
    val toVersion: Int,
    val countsBefore: Map<ResearchMemoryCategory, Int>,
    val countsAfter: Map<ResearchMemoryCategory, Int>,
    /** Tier name (or "NO_TIER") → entries. */
    val tierCounts: Map<String, Int>,
    val notes: List<String>,
    val ok: Boolean,
)

/**
 * Research memory schema 1 → 2 (knowledge ledger), per `fot-v5/07 §3.2` rule 6 (a v1 file goes
 * straight to [CURRENT_SCHEMA]; later schemas are additive and change no entry):
 * - UNTESTED_ASSUMPTION → T3; REJECTED_HYPOTHESIS → T3 (outcome REJECTED kept in verificationState);
 * - INCONCLUSIVE_EXPERIMENT, FAILED_EXPERIMENT → T4 (outcome kept);
 * - VERIFIED_FINDING, REGIME_SPECIFIC_FINDING → T5 only if their Run Card is stored, verifies,
 *   is COMPLETED and is not synthetic; otherwise T4 with a migration note;
 * - KNOWN_DATA_LIMITATION → no tier (an attached limitation);
 * - STRATEGY_VERSION_HISTORY → no tier (a link; the version store stays the source of truth).
 * Every entry is kept; counts per category must match before and after, or the migration fails.
 */
object KnowledgeMigration {
    /**
     * 3 (V5 R06) adds claim evidence context and observation outcome/context, 4 the subject of a claim
     * and the end of its data. All are optional.
     */
    const val CURRENT_SCHEMA = 4
    const val MIGRATION_ACTOR = "migration-v1-v2"
    const val RECORD_ACTOR = "research-memory-record"

    fun resolveCard(entry: ResearchMemoryEntry, cards: List<ResearchRunCard>): ResearchRunCard? =
        cards.firstOrNull { it.runId == entry.runId } ?: entry.runCardReferences.firstNotNullOfOrNull { ref ->
            val normalized = ref.removePrefix("runcard:")
            cards.firstOrNull { it.runId == ref || it.cardHash == normalized || it.runId == normalized }
        }

    private fun nonSyntheticVerified(card: ResearchRunCard?): Boolean =
        card != null && !card.syntheticResearchOnly && card.status == "COMPLETED" && RunCardBuilder.verify(card)

    /** Tier for a legacy category plus the note explaining it. */
    fun tierFor(category: ResearchMemoryCategory, card: ResearchRunCard?): Pair<KnowledgeTier?, String> = when (category) {
        ResearchMemoryCategory.UNTESTED_ASSUMPTION -> KnowledgeTier.T3_RESEARCH_HYPOTHESIS to "Untested assumption mapped to research hypothesis."
        ResearchMemoryCategory.REJECTED_HYPOTHESIS -> KnowledgeTier.T3_RESEARCH_HYPOTHESIS to "Rejected hypothesis kept at T3 with outcome REJECTED."
        ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT -> KnowledgeTier.T4_BACKTEST_RESULT to "Inconclusive experiment mapped to backtest result with outcome INCONCLUSIVE."
        ResearchMemoryCategory.FAILED_EXPERIMENT -> KnowledgeTier.T4_BACKTEST_RESULT to "Failed experiment mapped to backtest result with outcome FAILED."
        ResearchMemoryCategory.VERIFIED_FINDING, ResearchMemoryCategory.REGIME_SPECIFIC_FINDING ->
            if (nonSyntheticVerified(card)) KnowledgeTier.T5_OOS_VALIDATED to "Finding backed by a verified, completed, non-synthetic Run Card."
            else KnowledgeTier.T4_BACKTEST_RESULT to "Capped at T4: Run Card is missing, unverified, incomplete or synthetic."
        ResearchMemoryCategory.KNOWN_DATA_LIMITATION -> null to "Data limitation: attached limitation, not a knowledge tier."
        ResearchMemoryCategory.STRATEGY_VERSION_HISTORY -> null to "Strategy version history: link to the strategy version store, not a knowledge tier."
    }

    /** Synthetic data, or no Run Card to prove otherwise, caps the claim at T4 (`07 §3.2` rule 5). */
    fun capFor(card: ResearchRunCard?): KnowledgeTier? = if (nonSyntheticVerified(card)) null else KnowledgeTier.T4_BACKTEST_RESULT

    /** Gives a newly recorded or migrated entry its tier and genesis transition. */
    fun assignInitialTier(entry: ResearchMemoryEntry, card: ResearchRunCard?, atMs: Long, capAtBacktest: Boolean, actor: String = RECORD_ACTOR): ResearchMemoryEntry {
        if (entry.tier != null || entry.transitions.isNotEmpty()) return entry
        var (tier, note) = tierFor(entry.category, card)
        // The legacy record() path is not the ledger: it never creates a T5 claim directly.
        if (capAtBacktest && tier != null && tier.level > KnowledgeTier.T4_BACKTEST_RESULT.level) {
            tier = KnowledgeTier.T4_BACKTEST_RESULT
            note = "Recorded through research memory; T5 requires a ledger transition with OOS and statistics evidence."
        }
        if (entry.evidenceRefs.isEmpty()) note += " No evidence references: tier kept from category."
        val cap = capFor(card)
        if (tier == null) return entry.copy(licenceCap = cap, ledgerNote = note)
        val prev = KnowledgeChain.genesis(entry.id)
        val draft = TierTransition(
            sequence = 1, fromTier = null, toTier = tier,
            evidenceIds = (entry.evidenceRefs + entry.runCardReferences).distinct(),
            actor = actor, atMs = atMs, policyVersion = KnowledgeChain.POLICY_VERSION, note = note, prevHash = prev, hash = "",
        )
        val transition = draft.copy(hash = KnowledgeChain.transitionHash(entry.id, draft))
        return entry.copy(tier = tier, licenceCap = cap, transitions = listOf(transition), ledgerNote = note)
    }

    fun migrate(v1: ResearchMemoryFile): Pair<ResearchMemoryFile, KnowledgeMigrationReport> {
        val notes = ArrayList<String>()
        val before = ResearchMemoryCategory.entries.associateWith { c -> v1.entries.count { it.category == c } }
        if (v1.schemaVersion >= 2) {
            // Additive (new optional fields); every entry and every hash stays as it is.
            notes.add("Schema ${v1.schemaVersion} → $CURRENT_SCHEMA: additive fields only; entries unchanged.")
            val tiers = v1.entries.groupingBy { it.tier?.name ?: "NO_TIER" }.eachCount()
            val report = KnowledgeMigrationReport(v1.schemaVersion, CURRENT_SCHEMA, before, before, tiers, notes, ok = true)
            return v1.copy(schemaVersion = CURRENT_SCHEMA) to report
        }
        val duplicateIds = v1.entries.groupingBy { it.id }.eachCount().filterValues { it > 1 }.keys
        if (duplicateIds.isNotEmpty()) notes.add("Duplicate ids kept as-is: ${duplicateIds.joinToString()}.")
        val migrated = v1.entries.map { e ->
            val card = resolveCard(e, v1.runCards)
            if (card == null && (e.runCardReferences.isNotEmpty() || e.category == ResearchMemoryCategory.VERIFIED_FINDING)) {
                notes.add("${e.id}: cited Run Card not found.")
            }
            assignInitialTier(e, card, e.recordedAtMs, capAtBacktest = false, actor = MIGRATION_ACTOR)
        }
        val after = ResearchMemoryCategory.entries.associateWith { c -> migrated.count { it.category == c } }
        val tiers = migrated.groupingBy { it.tier?.name ?: "NO_TIER" }.eachCount()
        val ok = before == after && migrated.size == v1.entries.size && migrated.map { it.id } == v1.entries.map { it.id }
        if (!ok) notes.add("Count parity failed: before=$before after=$after.")
        val report = KnowledgeMigrationReport(v1.schemaVersion, CURRENT_SCHEMA, before, after, tiers, notes, ok)
        return ResearchMemoryFile(migrated, v1.runCards, CURRENT_SCHEMA) to report
    }
}
