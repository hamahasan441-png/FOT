package com.fot.core.p23.qx.mission

import com.fot.core.model.Timeframe
import com.fot.core.p23.qx.QxStrategyRecipe
import kotlinx.serialization.Serializable

/** What FOT can ask by itself. */
@Serializable
enum class QuestionKind(val label: String) {
    /** A rule that passed on one market is tested on another one, exactly as it is. */
    ELSEWHERE("The same rule on another market"),
    /** One cause, alone and under different conditions. */
    CAUSE("One reason"),
    /** Two causes at the same time. */
    PAIR("Two reasons together"),
    LEVELS("Support and resistance"),
    KNOWN("Known rules"),
    /** A search over many formulas. It has no reason of its own. */
    FACTORS("Search over formulas"),
    SCHOOL("School study with directional controls"),
}

/** A rule that a question brings with it, and the plan on another market that it came from, or empty. */
@Serializable
data class QuestionRule(val name: String, val recipe: QxStrategyRecipe, val fromPlan: String = "")

/**
 * What FOT asks in a mission that it started by itself. It is saved with the mission before the first test, so nobody can
 * choose the question after the answer.
 */
@Serializable
data class MissionQuestion(
    val kind: QuestionKind,
    /** What the question is about, for example the ID of a cause. The results of one group are counted together. */
    val group: String,
    val symbol: String,
    val timeframe: Timeframe,
    /** The question in one sentence. */
    val text: String,
    /** Why it was chosen before all others. */
    val why: String,
    val rules: List<QuestionRule> = emptyList(),
) {
    val key: String get() = "${kind.name}|$group|$symbol|${timeframe.name}"
    val topics: List<MissionTopic> get() = when (kind) {
        QuestionKind.ELSEWHERE, QuestionKind.SCHOOL -> rules.map { MissionTopic.of(it.recipe.family) }.distinct()
        QuestionKind.CAUSE, QuestionKind.PAIR, QuestionKind.FACTORS -> listOf(MissionTopic.FACTORS)
        QuestionKind.LEVELS -> listOf(MissionTopic.LEVELS)
        QuestionKind.KNOWN -> listOf(MissionTopic.TREND, MissionTopic.REVERSION)
    }
}
