package com.fot.core.p23.qx.mission

import com.fot.core.p23.agent.knowledge.KnowledgePack
import com.fot.core.p23.common.Hashing
import java.util.Locale

/** The result as Markdown. The same mission gives the same text and hash. */
object MissionReport {
    const val VERSION = "mission-report-2"

    fun conclusion(m: ResearchMission): String {
        val used = m.holdout
        return when {
            used?.outcome == HoldoutOutcome.CONFIRMED -> "Rule ${used.candidate} passed every test and was confirmed on untouched bars. This is evidence from the past and no promise."
            used?.outcome == HoldoutOutcome.NOT_CONFIRMED -> "Rule ${used.candidate} passed every test on the development data and failed on untouched bars. Do not use it."
            used != null -> "Rule ${used.candidate} passed every test on the development data. The untouched bars do not decide."
            m.accepted.isNotEmpty() && m.question != null -> "Rule ${m.accepted.first().number} passed every test on the development data. Now it must prove itself on new prices."
            // The first look already said no.
            m.question != null && m.candidates.isEmpty() -> (if (m.question.rules.isEmpty()) "The study found nothing that holds" else "The price did not move the way the reason says") + ", so no rule was tested."
            m.accepted.isNotEmpty() -> "Rule ${m.accepted.first().number} passed every test on the development data. It is not confirmed on untouched bars."
            m.candidates.none { it.state == CandidateState.TESTED } -> "No rule was tested, so there is no conclusion."
            else -> "No rule passed every test. On this data none of them is worth trading."
        }
    }

    fun of(m: ResearchMission): Pair<String, String> {
        val d = m.data!!
        fun day(ms: Long) = KnowledgePack.day(ms)
        val text = buildString {
            appendLine("# Research report")
            appendLine()
            appendLine(conclusion(m))
            appendLine()
            if (m.question == null) appendLine("- Instruction: ${m.goal.text.replace('\n', ' ')}")
            else appendLine("- Question that FOT chose: ${m.question.text} ${m.question.why}")
            appendLine("- Data: ${d.instrument} ${d.timeframe.label}, dataset `${d.datasetId}`, fingerprint `${d.fingerprint}`")
            appendLine("- Development: ${day(d.fromMs)} to ${day(d.developmentToMs)}, ${d.developmentBars} bars")
            appendLine("- Reserved: ${day(d.holdoutFromMs)} to ${day(d.lastMs)}" + if (d.holdoutProblem.isEmpty()) ", ${d.holdoutBars} untouched bars" else ". ${d.holdoutProblem}")
            appendLine("- Costs: ${MissionRunner.costText(d.costs)} (assumed)")
            appendLine("- Budget: ${m.budget.maxCandidates} rules, ${m.budget.maxMinutes} minutes, ${m.budget.aiProposals} AI proposals" + if (m.budget.aiProposals > 0) " by ${m.model}" else "")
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
                if (c.state == CandidateState.TESTED) {
                    appendLine("- Test windows: ${c.trades} trades" + (c.expectancyR?.let { ", " + String.format(Locale.ROOT, "%.3f R", it) + " for each" } ?: if (c.trades == 0) ". A rule reaches them only after it passes training and validation." else ""))
                    c.why.forEach { appendLine("- $it") }
                    appendLine("- Plan `${c.planId}`, dossier `${c.dossierHash}`")
                    appendLine()
                    appendLine("| Check | Result | Reason |")
                    appendLine("|---|---|---|")
                    c.checks.forEach { appendLine("| ${it.name} | ${it.outcome} | ${it.reason.replace('|', '/').replace('\n', ' ')} |") }
                }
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
            appendLine("- Costs are assumed, and one instrument in one period is no proof for another.")
            appendLine("- FOT cannot know whether the owner has seen the reserved bars somewhere else.")
            appendLine("- Nothing was traded and no strategy was approved.")
        }
        return text to Hashing.sha256("$VERSION\n$text")
    }
}
