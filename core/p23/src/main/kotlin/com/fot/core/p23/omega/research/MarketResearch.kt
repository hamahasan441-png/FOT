package com.fot.core.p23.omega.research

import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.p23.omega.dna.DnaSearch
import com.fot.core.p23.omega.dna.SavedSearch
import com.fot.core.p23.omega.engine.FormulaView
import com.fot.core.p23.omega.engine.IdeaStatus
import com.fot.core.p23.omega.engine.IdeaView
import com.fot.core.p23.omega.engine.LessonView
import com.fot.core.p23.omega.engine.ResearchState
import com.fot.core.p23.omega.engine.VariantView
import com.fot.core.p23.qx.QxRecipeCompiler
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.HypothesisGraph
import com.fot.core.p23.qx.mission.HypothesisStatus
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.qx.mission.ResearchMission
import java.time.Instant
import java.time.ZoneOffset

/** What the missions of this phone found out about one market. It only reads what they saved. */
object MarketResearch {
    /** [searches] gives the saved tries of a mission. Null when no mission looked at this market with these bars. */
    fun of(missions: List<ResearchMission>, searches: (String) -> List<SavedSearch>, trials: TrialRegistry?, symbol: String, timeframe: String): ResearchState? {
        val own = missions.filter { m -> m.data?.let { plain(it.instrument) == plain(symbol) && it.timeframe.label == timeframe } == true && m.log.isNotEmpty() }.sortedByDescending { it.createdAtMs }.take(NEWEST)
        if (own.isEmpty()) return null
        val lists = own.associate { it.id to searches(it.id) }
        val tried = trials?.tried { plain(it) == plain(symbol) }
        return ResearchState(own.maxOf { m -> m.log.maxOf { it.atMs } }, symbol, timeframe,
            trials = tried?.values?.sum() ?: own.sumOf { m -> m.searches.sumOf { it.trials } + m.candidates.count { it.state == CandidateState.TESTED && it.draft.recipe.dna == null } },
            ideas(own, lists), formulas(own), own.flatMap { m -> lists.getValue(m.id).flatMap(::variants) }, lessons(own),
            formulasTried = tried?.get(QxRecipeCompiler.strategyId(QxRecipeFamily.FACTOR_SCORE)) ?: 0)
    }

    private fun plain(name: String) = ResearchGoal.plain(name.substringAfterLast(':'))

    private fun ideas(missions: List<ResearchMission>, lists: Map<String, List<SavedSearch>>): List<IdeaView> {
        val claims = missions.flatMap { m -> HypothesisGraph.of(m, lists.getValue(m.id)).filter { it.id != HypothesisGraph.ROOT }.map { m to it } }.distinctBy { (_, h) -> h.claim }
        val tested = missions.flatMap { it.candidates }.filter { it.state == CandidateState.TESTED }
        // The share in this market, pulled to one half as if two tests had ended each way.
        val usual = (tested.count { it.verdict == "ACCEPTED" } + 2.0) / (tested.size + 4.0)
        val decided = claims.filter { (_, h) -> h.status != HypothesisStatus.OPEN }.flatMap { (_, h) -> h.features.distinct() }.groupingBy { it }.eachCount()
        return claims.map { (m, h) ->
            val status = when (h.status) {
                HypothesisStatus.OPEN -> if (m.state == MissionState.RUNNING) IdeaStatus.RUNNING else IdeaStatus.OPEN
                HypothesisStatus.SUPPORTED, HypothesisStatus.CONFIRMED -> IdeaStatus.SUPPORTED
                HypothesisStatus.REFUTED -> IdeaStatus.REFUTED
                HypothesisStatus.UNDECIDED -> IdeaStatus.INCONCLUSIVE
            }
            val chance = h.id.removePrefix("rule-").toIntOrNull()?.let { n -> m.candidates.firstOrNull { it.number == n }?.chance } ?: usual
            IdeaView("${m.id.take(8)}/${h.id}", h.claim, status, ResearchDirector.value(chance, h.features.maxOfOrNull { decided[it] ?: 0 } ?: 0))
        }
    }

    private fun formulas(missions: List<ResearchMission>): List<FormulaView> = missions.flatMap { it.evidence }.mapNotNull { e ->
        val first = e.first ?: return@mapNotNull null
        val later = e.later ?: return@mapNotNull null
        FormulaView(e.formula, e.formula.count { it == '(' } + 1, first, later, true)
    }.distinctBy { it.text }

    /** The tries that a search ended with, and the ones that no other one beat. The hundreds before them stay in the list of the mission. */
    private fun variants(s: SavedSearch): List<VariantView> {
        val front = DnaSearch.front(s.trials.filter { it.kept && it.score != null }).mapTo(HashSet()) { it.number }
        val name = "${s.missionId.take(8)}/${s.round}-"
        return s.trials.filter { it.later != null || it.number in front }.map { t ->
            VariantView("$name${t.number}", t.parents.map { "$name$it" }, t.dna.summary(), t.place, t.number in front, if (t.later != null && t.later.meanR <= 0) "It lost in the later part of the bars." else null)
        }
    }

    private fun lessons(missions: List<ResearchMission>): List<LessonView> = missions.flatMap { m -> m.candidates.filter { it.state == CandidateState.TESTED }.mapNotNull { c ->
        val k = c.critique ?: return@mapNotNull null
        LessonView(c.draft.recipe.summary(), "${m.data!!.instrument} ${m.data.timeframe.label}, ${day(m.data.fromMs)} to ${day(m.data.developmentToMs)}", "${k.cause.label}. ${k.cause.lesson}", k.cause.retestWhen)
    } }.distinctBy { it.claim }

    private fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString()

    /** Older missions say little about the market of now, and every one of them has to be read. */
    private const val NEWEST = 20
}
