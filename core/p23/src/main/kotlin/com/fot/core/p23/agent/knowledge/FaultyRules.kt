package com.fot.core.p23.agent.knowledge

import com.fot.core.p23.agent.ResearchMemoryEntry
import com.fot.core.p23.agent.ResearchMemoryStore

/**
 * Earlier versions of built-in rules that could never trade: they asked for a close above a high that includes the same
 * bar (DEF-041). What was recorded about them says nothing about the idea, so it is taken back. The entries stay readable.
 */
object FaultyRules {
    val versions: Set<String> = setOf(
        "momentum.momentum_breakout@1.0.0", "breakout.donchian_breakout@1.0.0", "breakout.consolidation_range@1.0.0",
        "structure.bos_continuation@1.0.0", "research.candidate.structure_momentum@1.1.0-candidate",
    )

    /** The question whose candidate was one of them. Since the repair it is asked as v2. */
    const val QUESTION = "hypothesis:hyp-structure-momentum-oos-v1"
    const val REASON = "This version of the rule could never open a trade: it asked for a close above a high that includes the same bar. " +
        "The next version is repaired. This result says nothing about the idea."

    /** Returns how many entries were taken back. */
    fun withdraw(store: ResearchMemoryStore, nowMs: () -> Long): Int {
        val wrong = store.all().filter { !it.isInvalidated && concerns(it) }
        if (wrong.isEmpty()) return 0
        val ledger = KnowledgeLedger(store, nowMs)
        return wrong.count { ledger.invalidate(it.id, REASON, listOf("defect:DEF-041")) is LedgerResult.Accepted }
    }

    private fun concerns(e: ResearchMemoryEntry): Boolean = e.strategyVersion in versions || QUESTION in e.evidenceRefs
}
