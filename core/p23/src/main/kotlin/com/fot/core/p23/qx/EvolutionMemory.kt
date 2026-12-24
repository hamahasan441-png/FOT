package com.fot.core.p23.qx

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.research.EvolutionReport
import com.fot.core.autonomous.research.EvolutionVerdict
import com.fot.core.autonomous.research.EvolutionWindow
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.knowledge.ClaimEvidenceContext
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeSubject
import com.fot.core.p23.common.Hashing

/** Writes a walk-forward with a changing strategy in words, and keeps the answer in the research memory. */
internal object EvolutionMemory {
    /** The versions after the first one, with the change and what it answered. */
    fun versions(r: EvolutionReport): List<String> = r.windows.mapNotNull { w -> w.tried.firstOrNull { it.taken }?.let { t ->
        "V${w.version} before test ${w.number}: ${t.change.label}${t.because?.let { " (losing trades: ${it.label.lowercase()})" }.orEmpty()}"
    } }

    /** Each refused change once, with how often and why. */
    fun refused(r: EvolutionReport): List<String> = r.windows.flatMap { it.tried }.filterNot { it.taken }.groupBy { it.change }.map { (change, all) ->
        "${change.label}: refused ${all.size} times. ${all.groupingBy { it.reason }.eachCount().maxBy { it.value }.key}"
    }

    /** Stores the answer once for the same bars, strategy and rules, also when it is negative. Gives the number of new claims. */
    fun remember(r: EvolutionReport, series: MarketSeries, ledger: KnowledgeLedger, memory: ResearchMemoryStore): Int {
        val datasetId = series.datasetId ?: return 0
        val first = r.versions.firstOrNull() ?: return 0
        if (series.isSynthetic || r.stopped) return 0
        val end = series.candles.last().openTimeEpochMs + series.timeframe.minutes * 60_000L
        val runId = "evolving-walk-forward:" + Hashing.sha256(listOf(datasetId, series.candles.first().openTimeEpochMs, end, first.id, first.version, r.rules, r.costs).joinToString("|")).take(24)
        if (memory.all().any { it.runId == runId }) return 0
        val negative = r.verdict == EvolutionVerdict.HARMED || r.verdict == EvolutionVerdict.UNCHANGED
        val statement = buildString {
            append("${first.name}, changed between ${r.windows.size} tests by what failed in them. ${r.verdict.label}.")
            r.gainRange?.let { append(" ${r.reasons.first { x -> x.startsWith("Mean difference per window to the unchanged") }}") }
            r.reasons.filter { "no edge" in it || "not shown" in it.lowercase() && "failures" in it }.forEach { append(" $it") }
            refused(r).takeIf { it.isNotEmpty() }?.let { append(" Refused: ${it.joinToString(" ")}") }
        }
        val claims = StudyClaims(ledger, runId, "evolving-walk-forward", listOf(datasetId), series.symbol,
            ClaimEvidenceContext(series.symbol, timeframe = series.timeframe.label, sampleUnit = "test windows", dataToMs = end), r.tested.size,
            listOf("One instrument and one way to change the strategy.", "The kinds of failure are observations, not proven causes."))
        return claims.add(statement.take(MAX_STATEMENT), if (negative) ResearchMemoryCategory.REJECTED_HYPOTHESIS else ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT,
            if (negative) KnowledgeSubject.NEGATIVE else KnowledgeSubject.EVOLUTION, "${first.id}@${first.version}")
    }

    private val EvolutionWindow.number get() = plan.index + 1
    private const val MAX_STATEMENT = 1_200
}
