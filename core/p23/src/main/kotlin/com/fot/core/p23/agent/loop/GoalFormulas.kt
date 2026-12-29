package com.fot.core.p23.agent.loop

import com.fot.core.indicators.factor.FactorExpression

/** The measurement that a goal asks for by itself. A small model often answers before it measured, or takes the wrong tool. */
internal object GoalFormulas {
    const val TOOL = "StudyFormula"
    private const val MOST = 3
    private const val WORDS = 14
    private val SPACE = Regex("\\s+")
    private val CALL = Regex("[a-z_]+\\(")
    private val ASKS = Regex("\\b(?:next (?:move|bars?|hours?|price)|predict\\w*|forecast\\w*|works?|working|holds?|edge|useful|useless|worthless|stud(?:y|ied)|measured?)\\b", RegexOption.IGNORE_CASE)
    private val OTHER = Regex("\\b(?:draw|plot|rules?|buy|sell|strategy|backtest\\w*|scan|alert|save|store)\\b", RegexOption.IGNORE_CASE)
    private const val AROUND = "?!.,;:\"'`“”«»؟،"

    /**
     * The formulas in [goal] that FOT studies before the model is asked, or none. A study counts as a trial, so the goal has to ask
     * whether the formula says something about later prices. For every other goal the model chooses the tool.
     */
    fun toStudy(goal: String, offered: List<AgentToolSpec>): List<String> {
        val found = if (offered.any { it.name == TOOL }) find(goal) else emptyList()
        val rest = found.fold(goal.split(SPACE).joinToString(" ")) { text, formula -> text.replace(formula, " ") }
        return if (ASKS.containsMatchIn(rest) && !OTHER.containsMatchIn(rest)) found else emptyList()
    }

    /** The parts of [text] that FOT can read as a formula with at least one function, the longest first. A field alone, such as "close", is only a word. */
    fun find(text: String): List<String> {
        val words = text.split(SPACE).filter { it.isNotEmpty() }
        val taken = BooleanArray(words.size)
        val found = ArrayList<String>()
        for (length in minOf(WORDS, words.size) downTo 1) for (from in 0..words.size - length) {
            if (found.size == MOST) return found
            if ((from until from + length).any { taken[it] }) continue
            val part = words.subList(from, from + length).joinToString(" ").trim { it in AROUND }
            if (!CALL.containsMatchIn(part) || runCatching { FactorExpression.parse(part) }.isFailure) continue
            for (i in from until from + length) taken[i] = true
            if (part !in found) found += part
        }
        return found
    }
}
