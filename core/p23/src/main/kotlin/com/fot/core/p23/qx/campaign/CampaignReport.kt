package com.fot.core.p23.qx.campaign

import com.fot.core.p23.omega.found.FoundEngine
import com.fot.core.p23.omega.found.FoundStage
import com.fot.core.p23.qx.researcher.ResearcherLimits
import java.math.BigDecimal
import java.time.ZoneId

/** What one night of a campaign brought, for the morning after it. It only repeats what is stored and computes no new result. */
class CampaignReport private constructor(
    /** The evening the night belongs to, such as 2026-12-30. */
    val night: String,
    /** False while the night still goes on. */
    val complete: Boolean,
    /** The answer in one sentence. */
    val title: String,
    val learned: List<String>,
    /** What comes next, or why nothing does. */
    val tonight: String,
    /** What only the owner can do. */
    val needs: List<String>,
    val tests: Int,
    val rules: Int,
    val costUsd: BigDecimal,
) {
    companion object {
        private val WORK = setOf(CampaignNoteKind.DATA, CampaignNoteKind.PLANNED, CampaignNoteKind.RESULT, CampaignNoteKind.LEARNED, CampaignNoteKind.ENGINE, CampaignNoteKind.AI, CampaignNoteKind.PROBLEM)

        /** The report of the last night in which something was done, or null before the first one. [next] is what would be tested now. */
        fun of(c: Campaign, engines: List<FoundEngine>, next: CampaignHypothesis?, nowMs: Long, zone: ZoneId): CampaignReport? {
            val night = c.log.lastOrNull { it.kind in WORK }?.night ?: return null
            val notes = c.log.filter { it.night == night }
            val decided = c.hypotheses.filter { it.over && it.decidedAtMs > 0 && ResearcherLimits.night(it.decidedAtMs, zone).toString() == night }.sortedBy { it.decidedAtMs }
            val waiting = engines.filter { it.stage == FoundStage.YOUR_WORD }
            val passed = decided.count { it.state == HypothesisState.PASSED }
            val title = when {
                waiting.isNotEmpty() -> "New prices speak for ${waiting.joinToString { it.short }}. Only you can give ${if (waiting.size == 1) "it" else "them"} a voice."
                passed == 1 -> "One rule passed every test."
                passed > 1 -> "$passed rules passed every test."
                c.state == CampaignState.NEEDS_YOU -> "FOT cannot go on without you."
                decided.isEmpty() -> "No test was finished in this night."
                decided.all { it.state == HypothesisState.UNCLEAR } -> "The tests of this night gave no clear answer."
                else -> "No rule passed. FOT knows now what does not work."
            }
            return CampaignReport(
                night, !ResearcherLimits.isNight(nowMs, zone) || ResearcherLimits.night(nowMs, zone).toString() != night, title,
                decided.map { "${it.short}, ${it.market.label}, ${it.state.label.lowercase()}. ${it.lesson}" } + notes.filter { it.kind == CampaignNoteKind.ENGINE }.map { it.text },
                when {
                    c.over -> "Nothing. The campaign ended. ${c.endedWhy}"
                    c.state == CampaignState.PAUSED -> "Nothing, because you paused it."
                    c.state == CampaignState.NEEDS_YOU -> "Nothing before FOT has what it needs."
                    next != null -> "${next.short}: ${next.claim}"
                    else -> "FOT looks for a next hypothesis."
                },
                listOf(c.needs).filter { it.isNotEmpty() && c.state == CampaignState.NEEDS_YOU } + waiting.map { "${it.short}, ${it.name}, waits for your word." },
                decided.size, decided.sumOf { it.tested }, notes.mapNotNull { it.costUsd.toBigDecimalOrNull() }.fold(BigDecimal.ZERO, BigDecimal::add))
        }
    }
}
