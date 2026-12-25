package com.fot.core.p23.omega.engine

import com.fot.core.model.Direction

/** What one family says: its clearest evidence for each side. Others of the family are kept, but they add nothing. */
class FamilyVoice(val family: Family, val long: Evidence?, val short: Evidence?, val heard: Int) {
    /** From -1 to 1. A family that speaks for both sides mostly cancels itself out. */
    val lean: Double get() = (long?.clarity ?: 0.0) - (short?.clarity ?: 0.0)
    val torn: Boolean get() = long != null && short != null && minOf(long.clarity, short.clarity) >= 0.5 * maxOf(long.clarity, short.clarity)
    val side: Direction get() = if (torn || lean == 0.0) Direction.NEUTRAL else if (lean > 0) Direction.LONG else Direction.SHORT
}

/**
 * Evidence of all engines with its origin. Many marks on a chart are the same fact in other words: a sweep, the trap
 * behind it and the return into value come from one move. So evidence is grouped by family, and what was made from other
 * evidence joins the family of its origin.
 */
class EvidenceGraph(all: List<Evidence>, val asOfMs: Long) {
    /** Without doubles, and nothing that was not known yet. */
    val nodes: Map<String, Evidence> = all.filter { it.knownMs <= asOfMs }.groupBy { it.id }.mapValues { (_, same) -> same.maxWith(compareBy({ it.certainty }, { it.clarity })) }

    /** The families from which [e] was made, or its own when it has no known origin. */
    fun roots(e: Evidence): Set<Family> {
        val seen = HashSet<String>()
        val out = LinkedHashSet<Family>()
        fun visit(n: Evidence) {
            if (!seen.add(n.id)) return
            val parents = n.parents.mapNotNull { nodes[it] }
            if (parents.isEmpty()) out += n.family else parents.forEach(::visit)
        }
        visit(e)
        return out
    }

    /** One voice for each family. Evidence that joins several families speaks only in the first one, so it never counts twice. */
    val voices: List<FamilyVoice> by lazy {
        nodes.values.groupBy { roots(it).firstOrNull() ?: it.family }.map { (family, list) ->
            fun best(side: Direction) = list.filter { it.side == side }.maxWithOrNull(compareBy<Evidence>({ it.clarity }, { it.knownMs }).thenByDescending { it.id })
            FamilyVoice(family, best(Direction.LONG), best(Direction.SHORT), list.size)
        }.sortedBy { it.family }
    }

    fun of(engine: EngineId): List<Evidence> = nodes.values.filter { it.engine == engine }

    /** Pairs of families that say the opposite. */
    val conflicts: List<Pair<FamilyVoice, FamilyVoice>> get() {
        val long = voices.filter { it.side == Direction.LONG }
        val short = voices.filter { it.side == Direction.SHORT }
        return long.flatMap { l -> short.map { l to it } }
    }
}
