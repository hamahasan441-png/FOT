package com.fot.core.p23.agent.loop

import com.fot.core.p23.qx.chat.ChatPrompt

/** A fault of an answer. A [hard] fault is never shown to the owner as an answer; the others become warnings. */
class AnswerFault(val hard: Boolean, val text: String)

/** Checks an answer against what really ran. It needs no model. */
object AgentVerifier {
    fun check(task: AgentTask, answer: String, cites: List<String>, missing: String, world: List<WorldFact>, tools: Collection<String>): List<AnswerFault> = buildList {
        val byId = task.evidence.associateBy { it.id }
        val unknown = cites.filter { it !in byId }
        if (unknown.isNotEmpty()) add(AnswerFault(true, "There is no evidence ${unknown.take(5).joinToString()}."))
        if (answer.isBlank()) add(AnswerFault(true, "The answer is empty."))
        if (ChatPrompt.promises(answer)) add(AnswerFault(true, "The answer promises a result."))
        // A tool that the answer names must have run. "GetOrderBook was not run" is fine when missing says so.
        val ran = task.evidence.filter { it.state == EvidenceState.OK }.map { it.tool }.toSet()
        val claimed = tools.filter { it in answer && it !in ran && it !in missing }
        if (claimed.isNotEmpty()) add(AnswerFault(true, "${claimed.joinToString()} did not run with a result. Do not write as if it did; name it under missing."))
        val cited = cites.mapNotNull(byId::get)
        if (cited.isEmpty() && ran.isNotEmpty()) add(AnswerFault(true, "The answer cites no evidence, although tools ran."))
        if (cited.isNotEmpty() && cited.none { it.state == EvidenceState.OK }) add(AnswerFault(false, "The answer rests only on calls that failed."))
        contradiction(answer)?.let { (first, later) -> add(AnswerFault(false, "The answer begins with $first and later says ${if (later == OPEN) "that it cannot be determined" else later}. Begin with the one that its reason supports.")) }
        // A goal that asks for more than half may be answered with 50 %.
        val always = task.goal + (if (HALF in task.goal) "\n50" else "") + "\n" + world.joinToString("\n") { it.line() } + "\n" + task.notes.filter { it.kind == NoteKind.OWNER }.joinToString("\n") { it.text } + "\n" + cites.joinToString(" ")
        fun text(e: AgentEvidence) = e.id + "\n" + e.chart + "\n" + e.args.values.joinToString("\n") + "\n" + e.output
        val invented = ChatPrompt.unknownNumbers(answer, always + "\n" + cited.joinToString("\n", transform = ::text), percent = true)
        if (invented.isNotEmpty()) {
            val elsewhere = task.evidence.filter { it !in cited }.firstOrNull { ChatPrompt.unknownNumbers(answer, always + "\n" + (cited + it).joinToString("\n", transform = ::text), percent = true).size < invented.size }
            add(AnswerFault(false, "These numbers are not in the cited evidence: ${invented.take(6).joinToString { it.toPlainString() }}." + (elsewhere?.let { " Look at ${it.id}." } ?: "")))
        }
    }

    /** The word that opens [answer] and another one that it names later as its answer, or null. */
    private fun contradiction(answer: String): Pair<String, String>? {
        val first = WORD.find(answer)?.value?.uppercase()?.takeIf { it in VERDICTS } ?: return null
        val later = LATER.findAll(answer).map { it.value.substringAfterLast(' ').uppercase() }.lastOrNull() ?: first
        return if (later != first) first to later else if (first != "UNKNOWN" && CANNOT.containsMatchIn(answer)) first to OPEN else null
    }

    private val WORD = Regex("[A-Za-z]+")
    private val VERDICTS = setOf("YES", "NO", "UNKNOWN")
    /** In capitals anywhere, or in any letters after "answer is". */
    private val LATER = Regex("\\b(?:YES|NO|UNKNOWN)\\b|(?i:\\banswer is (?:yes|no|unknown)\\b)")
    /** Yes or no, although the data do not decide it. */
    private val CANNOT = Regex("\\b(?:cannot|can't|can not) (?:be )?(?:determine|answer|confirm|tell)", RegexOption.IGNORE_CASE)
    private const val OPEN = "OPEN"
    private val HALF = Regex("\\bhalf\\b", RegexOption.IGNORE_CASE)
}
