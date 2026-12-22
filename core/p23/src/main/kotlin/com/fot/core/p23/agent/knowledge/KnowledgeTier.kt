package com.fot.core.p23.agent.knowledge

import com.fot.core.p23.common.Hashing
import kotlinx.serialization.Serializable

/**
 * The directive's seven kinds of knowledge (`fot-v5/07 §3.1`). [entryRule] is the evidence a claim
 * needs to enter the tier; [mover] says who may move a claim there.
 */
@Serializable
enum class KnowledgeTier(val level: Int, val displayName: String, val entryRule: String, val mover: String) {
    T1_HISTORICAL_OBSERVATION(1, "Historical observation", "A dataset-bound measurement (dataset ID, window, method version).", "Any engine"),
    T2_STATISTICAL_DISCOVERY(2, "Statistical discovery", "T1 plus a significance test with multiple-testing adjustment recorded in the trial registry.", "Research orchestrator"),
    T3_RESEARCH_HYPOTHESIS(3, "Research hypothesis", "Pre-registered hypothesis with frozen criteria.", "Orchestrator or user"),
    T4_BACKTEST_RESULT(4, "Backtest result", "Completed experiment and Run Card on a catalog dataset.", "Orchestrator"),
    T5_OOS_VALIDATED(5, "Out-of-sample validated finding", "T4 plus a walk-forward OOS pass, statistics-suite verdicts (PBO, DSR) and a licence that is not UNKNOWN.", "Orchestrator, after gates"),
    T6_PRODUCTION_APPROVED(6, "Production-approved model", "T5 plus all promotion gates and explicit human approval; mirrored from the strategy version store only.", "Human only"),
    T7_LIVE_OBSERVATION(7, "Live-market observation", "An observation recorded by live intelligence against a T5 or T6 claim; never upgrades a claim.", "Live intelligence (dormant while live data is NOT CONFIGURED)"),
    ;

    /** Order of search results. A ranking policy, not a probability. */
    val searchWeight: Double get() = when (this) {
        T1_HISTORICAL_OBSERVATION, T7_LIVE_OBSERVATION -> 0.3
        T2_STATISTICAL_DISCOVERY -> 0.4
        T3_RESEARCH_HYPOTHESIS -> 0.2
        T4_BACKTEST_RESULT -> 0.5
        T5_OOS_VALIDATED -> 0.9
        T6_PRODUCTION_APPROVED -> 1.0
    }

    companion object {
        fun ofLevel(level: Int): KnowledgeTier? = entries.firstOrNull { it.level == level }
    }
}

/** One tier move. Hash-chained with every other event of the claim (see [KnowledgeChain]). */
@Serializable
data class TierTransition(
    val sequence: Int,
    val fromTier: KnowledgeTier?,
    val toTier: KnowledgeTier,
    val evidenceIds: List<String>,
    val actor: String,
    val atMs: Long,
    val policyVersion: String,
    val note: String = "",
    val prevHash: String,
    val hash: String,
)

/** Append-only invalidation: the claim keeps its tier and history but is marked invalidated. */
@Serializable
data class Invalidation(
    val sequence: Int,
    val reason: String,
    val evidenceIds: List<String>,
    val atMs: Long,
    val prevHash: String,
    val hash: String,
)

/**
 * T7 live observation attached to a T5/T6 claim as supporting, contradicting or neutral evidence.
 * Schema 3 (V5 R06) adds [outcome], [context] and [contextHash]; schema-2 observations have
 * `outcome = null` and read their outcome from [supports].
 */
@Serializable
data class LiveObservation(
    val sequence: Int,
    val text: String,
    val supports: Boolean,
    val evidenceIds: List<String>,
    val atMs: Long,
    val prevHash: String,
    val hash: String,
    val outcome: ObservationOutcome? = null,
    val context: MarketContextFingerprint? = null,
    val contextHash: String = "",
) {
    val effectiveOutcome: ObservationOutcome
        get() = outcome ?: if (supports) ObservationOutcome.SUPPORTS else ObservationOutcome.CONTRADICTS
}

/**
 * Tamper evidence for ledger events, following the `ExperimentStore` SHA-256 chain pattern: each
 * event hashes its own fields plus the previous event's hash; the first event chains to
 * `GENESIS:<claimId>`. Transitions, invalidations and observations share one chain ordered by
 * sequence.
 */
object KnowledgeChain {
    const val POLICY_VERSION = "fot-knowledge-ledger-1"
    fun genesis(claimId: String) = "GENESIS:$claimId"

    fun transitionHash(claimId: String, t: TierTransition): String = Hashing.sha256(
        listOf("T", claimId, t.sequence, t.fromTier?.name ?: "-", t.toTier.name, t.evidenceIds.joinToString(","), t.actor, t.atMs, t.policyVersion, t.note, t.prevHash).joinToString("|"),
    )

    fun invalidationHash(claimId: String, i: Invalidation): String = Hashing.sha256(
        listOf("I", claimId, i.sequence, i.reason, i.evidenceIds.joinToString(","), i.atMs, i.prevHash).joinToString("|"),
    )

    /** Schema-2 observations hash exactly as before; schema-3 fields are appended only when present. */
    fun observationHash(claimId: String, o: LiveObservation): String = Hashing.sha256(
        (
            listOf("O", claimId, o.sequence, o.text, o.supports, o.evidenceIds.joinToString(","), o.atMs, o.prevHash) +
                (if (o.outcome != null) listOf(o.outcome.name, o.contextHash) else emptyList())
            ).joinToString("|"),
    )

    private data class Event(val sequence: Int, val prevHash: String, val hash: String, val expected: String)

    /** Problems with the claim's event chain; empty when intact. */
    fun verify(claimId: String, transitions: List<TierTransition>, invalidations: List<Invalidation>, observations: List<LiveObservation>): List<String> {
        val events = transitions.map { Event(it.sequence, it.prevHash, it.hash, transitionHash(claimId, it)) } +
            invalidations.map { Event(it.sequence, it.prevHash, it.hash, invalidationHash(claimId, it)) } +
            observations.map { Event(it.sequence, it.prevHash, it.hash, observationHash(claimId, it)) }
        val problems = ArrayList<String>()
        var prev = genesis(claimId)
        events.sortedBy { it.sequence }.forEachIndexed { index, e ->
            if (e.sequence != index + 1) problems.add("Claim $claimId: event sequence ${e.sequence} out of order (expected ${index + 1}).")
            if (e.prevHash != prev) problems.add("Claim $claimId: event ${e.sequence} does not chain to the previous event.")
            if (e.hash != e.expected) problems.add("Claim $claimId: event ${e.sequence} hash mismatch (tampered).")
            prev = e.hash
        }
        return problems
    }
}
