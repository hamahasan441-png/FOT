package com.fot.core.p23.qx.mission

import com.fot.core.p23.agent.knowledge.KnowledgePack
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.qx.mission.levels.LevelReport
import java.util.Locale

/** The result as Markdown. The same mission gives the same text and hash. */
object MissionReport {
    const val VERSION = "mission-report-4"

    fun conclusion(m: ResearchMission): String {
        if (m.levelRequest != null) return LevelReport.conclusion(m)
        val used = m.holdout
        val selected = m.selectedRule
        return when {
            used?.outcome == HoldoutOutcome.CONFIRMED -> "Rule ${used.candidate} passed every test and was confirmed on untouched bars. This is evidence from the past and no promise."
            used?.outcome == HoldoutOutcome.NOT_CONFIRMED -> "Rule ${used.candidate} passed every test on the development data and failed on untouched bars. Do not use it."
            used != null -> "Rule ${used.candidate} passed every test on the development data. The untouched bars do not decide."
            selected != null && m.question != null -> "Rule ${selected.number} passed every test on the development data. Now it must prove itself on new prices."
            // The first look already said no.
            m.question != null && m.candidates.isEmpty() -> (if (m.question.rules.isEmpty()) "The study found nothing that holds" else "The price did not move the way the reason says") + ", so no rule was tested."
            selected != null -> "Rule ${selected.number} passed every test on the development data. It is not confirmed on untouched bars."
            m.candidates.none { it.state == CandidateState.TESTED } -> "No rule was tested, so there is no conclusion."
            m.candidates.any { it.couldNotTell } -> "No rule passed every test, so none of them is worth trading now. For ${m.candidates.count { it.couldNotTell }} of ${m.candidates.count { it.state == CandidateState.TESTED }} the test could not tell: an edge is still possible there and not shown."
            else -> "No rule passed every test. On this data none of them is worth trading."
        }
    }

    fun of(m: ResearchMission): Pair<String, String> {
        if (m.levelRequest != null) return LevelReport.of(m)
        val d = m.data!!
        fun day(ms: Long) = KnowledgePack.day(ms)
        val text = buildString {
            appendLine("# Research report")
            appendLine()
            appendLine(conclusion(m))
            appendLine()
            if (m.question == null) appendLine("- Instruction: ${m.goal.text.replace('\n', ' ')}")
            else appendLine("- Question that FOT chose: ${m.question.text} ${m.question.why}")
            if (m.proposedBy.isNotEmpty()) appendLine("- Written down by ${m.proposedBy}, started by the owner")
            appendLine("- Data: ${d.instrument} ${d.timeframe.label}, dataset `${d.datasetId}`, fingerprint `${d.fingerprint}`")
            appendLine("- Development: ${day(d.fromMs)} to ${day(d.developmentToMs)}, ${d.developmentBars} bars")
            m.budget.timing?.let { appendLine("- Walk-forward before safety gaps · ${it.description} · ${it.windows(d.developmentBars)} planned windows") }
            if (m.budget.holdoutPercent != 20) appendLine("- Requested final holdout: ${m.budget.holdoutPercent}% of the time span")
            appendLine("- Reserved: ${day(d.holdoutFromMs)} to ${day(d.lastMs)}" + if (d.holdoutProblem.isEmpty()) ", ${d.holdoutBars} untouched bars" else ". ${d.holdoutProblem}")
            m.suggestion?.let { appendLine("- Additional hypothesis: ${it.title.replace('\n', ' ')}") }
            appendLine("- Costs: ${MissionRunner.costText(d.costs)} (assumed)")
            appendLine("- Budget: ${m.budget.maxCandidates} rules, ${m.budget.maxMinutes} minutes, ${m.budget.aiProposals} AI proposals" + if (m.budget.aiProposals > 0) " by ${m.model}" else "")
            // The report is the last step, so the mission still runs when it is written. It names the end that this step leads to.
            appendLine("- End: ${m.copy(state = MissionState.COMPLETE).ending!!.label.lowercase()}")
            m.baseline?.let { b ->
                appendLine()
                appendLine("## Baseline")
                appendLine()
                appendLine("Frozen before the first study, hash `${b.hash}`. ${b.objective}")
                appendLine()
                appendLine("| On the development bars | Result after costs | Largest fall | Trades |")
                appendLine("|---|---|---|---|")
                for (x in b.benchmarks) appendLine("| ${x.name} | ${MissionRunner.signed(x.netReturnPct)} | ${x.maxDrawdownPct?.let { String.format(Locale.ROOT, "%.1f %%", it) } ?: "no result"} | ${x.trades} |")
                appendLine()
                appendLine("- Seed `${b.seed}`, code ${b.code.joinToString { "`$it`" }}")
            }
            if (m.searches.isNotEmpty()) {
                appendLine()
                appendLine("## Searches")
                appendLine()
                if (m.tournament) appendLine("Fixed school tournament. Only overall nominations can enter full tests. Session and regime results describe existing trades and may overlap.")
                else for (x in m.searches) appendLine("- Search ${x.round}: ${x.trials} strategies of ${x.kinds} kinds, ${x.checked} checked on the later part, ${x.held} did well there too. ${x.end.label} Every one of them counts in the test for luck.")
            }
            appendLine()
            appendLine("## Steps")
            for (e in m.log) {
                appendLine()
                appendLine("**${e.step.label}.** ${e.summary}")
                e.facts.forEach { appendLine("- ${it.replace('\n', ' ')}") }
            }
            appendLine()
            appendLine("## Rules")
            for (c in m.candidates) {
                appendLine()
                appendLine("### ${c.number}. ${c.draft.recipe.summary()}")
                appendLine()
                appendLine("- Result: ${c.verdict.ifEmpty { c.state.name.replace('_', ' ') }.lowercase()}")
                appendLine("- Origin: ${c.origin}")
                appendLine("- Idea: ${c.draft.recipe.hypothesis}")
                appendLine("- Other explanation: ${c.draft.recipe.alternative}")
                if (c.note.isNotEmpty()) appendLine("- Note: ${c.note}")
                c.critique?.let { appendLine("- Why it failed: ${it.text()}") }
                if (c.state == CandidateState.TESTED) {
                    appendLine("- Test windows: ${c.trades} trades" + (c.expectancyR?.let { ", " + String.format(Locale.ROOT, "%.3f R", it) + " for each" } ?: if (c.trades == 0) ". The rule made no trade in them." else ""))
                    c.why.forEach { appendLine("- $it") }
                    c.notes.forEach { appendLine("- $it") }
                    appendLine("- Plan `${c.planId}`, dossier `${c.dossierHash}`")
                    appendLine()
                    appendLine("| Check | Result | Reason |")
                    appendLine("|---|---|---|")
                    c.checks.forEach { appendLine("| ${it.name} | ${it.outcome} | ${it.reason.replace('|', '/').replace('\n', ' ')} |") }
                }
            }
            appendLine()
            appendLine("## Claims")
            for (h in HypothesisGraph.of(m)) {
                appendLine()
                appendLine("- `${h.id}`" + (if (h.parents.isEmpty()) "" else " from ${h.parents.joinToString { "`$it`" }}") + ": ${h.claim.replace('\n', ' ')}")
                appendLine("  - ${h.status.label}. False when: ${h.falsification}")
            }
            if (m.evidence.isNotEmpty()) {
                appendLine()
                appendLine("## Evidence for the chart")
                appendLine()
                for (e in m.evidence) appendLine("- ${e.title}: ${e.text.replace('\n', ' ')}" + (if (e.drawings.isEmpty()) "" else " ${e.drawings.size} drawings, ${day(e.fromMs!!)} to ${day(e.untilMs!!)}.") +
                    (if (e.formula.isEmpty()) "" else " Formula `${e.formula}`" + (if (e.indicator.isEmpty()) "." else ", kept as `${e.indicator}`.")))
            }
            appendLine()
            appendLine("## Limits")
            appendLine()
            if (m.candidates.any { it.state == CandidateState.TESTED }) appendLine("- Sharpe ratio, turnover, worst trades and the other numbers of each rule are computed when its trades are shown, and stand in the exported file.")
            appendLine("- Costs are assumed, and one instrument in one period is no proof for another.")
            appendLine("- FOT cannot know whether the owner has seen the reserved bars somewhere else.")
            appendLine("- Nothing was traded and no strategy was approved.")
        }
        return text to Hashing.sha256("$VERSION\n$text")
    }
}
