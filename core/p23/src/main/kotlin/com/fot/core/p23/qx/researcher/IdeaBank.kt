package com.fot.core.p23.qx.researcher

import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.QxStrategyRecipe
import com.fot.core.p23.quant.factor.TimingStudy

/**
 * One reason why a price can rise, with the formula that measures it. High values are bought. The formula is never
 * turned around after a look at the prices, because the reason would then speak against its own rule.
 */
class Cause(val id: String, val label: String, val formula: String, val because: String, val otherwise: String)

/** What can make a cause stronger. Alone it says nothing about the direction. */
class Condition(val id: String, val label: String, val formula: String, val because: String)

/** A rule together with its reason. Whoever changes a part of the rule changes the same part of the reason. */
class Idea(val causes: List<Cause>, val condition: Condition? = null) {
    init { require(causes.size in 1..2 && causes.distinctBy { it.id }.size == causes.size) }

    val id: String get() = causes.joinToString("+") { it.id } + (condition?.let { "/${it.id}" } ?: "")
    val label: String get() = (causes.joinToString(" together with ") { it.label } + (condition?.let { ", ${it.label}" } ?: "")).replaceFirstChar(Char::uppercase)

    /** Parts are added as places among their last [PLACES] values, so each has the same weight and the sum is high only when all are. */
    val formula: String get() {
        val parts = causes.map { it.formula } + listOfNotNull(condition?.formula)
        return if (parts.size == 1) parts.single() else parts.joinToString(" + ") { "ts_rank($it, $PLACES)" }
    }

    fun recipe() = QxStrategyRecipe(QxRecipeFamily.FACTOR_SCORE, 20, 50, 14, 50, atrMultiple = 1.5, targetR = 2.0,
        hypothesis = (causes.map { it.because } + listOfNotNull(condition?.because)).joinToString(" "),
        alternative = causes.joinToString(" ") { it.otherwise } + (condition?.let { " Or the condition adds nothing to it." } ?: ""),
        formula = formula, scoreBars = TimingStudy.SCORE_BARS, entryScore = 1.0)

    companion object { const val PLACES = 60 }
}

/**
 * The reasons that FOT knows without a model. A new idea is a cause under another condition, or two causes together, so it
 * always comes with a reason that a person can read and that the test can refute.
 */
object IdeaBank {
    val causes: List<Cause> = listOf(
        Cause("breakout", "a price at its highest", "close / ts_max(high, 40)",
            "At the highest price of many bars nobody is left who waits to sell without a loss, so little stands in the way of a further rise.",
            "Buyers at a high are late, and the price falls back."),
        Cause("steady", "a steady rise", "rsqr(close, 30) * slope(close, 30) / close",
            "A rise along a straight line comes from large orders that are bought in small parts, and such orders take longer than the rise so far.",
            "The large order is done when the line can be seen."),
        Cause("momentum", "strong last days", "close / delay(close, 60)",
            "Many people notice a rise late and buy after it, so a strong price stays strong for a while.",
            "Everybody has noticed it already."),
        Cause("fall", "a fast fall", "-1 * delta(close, 5) / std(delta(close, 1), 40)",
            "After a fast fall those who had to sell are done, and the price returns a part of the way.",
            "The fall has a cause that goes on."),
        Cause("cheap", "a price far below its average", "mean(close, 40) / close",
            "A price far below its average of many bars looks cheap to those who know the old price, and they buy.",
            "The old price is no longer right."),
        Cause("rejection", "sellers who were turned away", "mean((min(open, close) - low) / (high - low + close / 100000), 3)",
            "Long shadows below the bars show that somebody bought everything that was sold at the lows.",
            "A long shadow is only noise inside of a bar."),
        Cause("buyers", "buyers in a hurry", "sum(bought, 8) / sum(volume, 8)",
            "Buyers who pay the asked price at once are in a hurry, and a large buyer needs many bars.",
            "The hurry is over when the volume shows it, and the price has moved already."),
        Cause("accumulation", "volume on rising bars", "sum(if(close > open, volume, 0), 20) / sum(volume, 20)",
            "When most of the volume is traded in rising bars, more is bought than the price shows.",
            "The volume only follows the price."),
        Cause("absorption", "a price that holds against sellers", "ts_rank(close / delay(close, 8), 50) - ts_rank(sum(bought, 8) / sum(volume, 8), 50)",
            "A price that holds although sellers press has a patient buyer below it, and it rises when the sellers are done.",
            "The buyer below stops before the sellers do."),
        Cause("dry", "falls without volume", "-1 * corr(volume, abs(min(delta(close, 1), 0)), 30)",
            "When falling bars have less volume than others, few people want to sell, and little buying lifts the price.",
            "Little volume on the way down only means that nobody wants to buy either."),
    )

    val conditions: List<Condition> = listOf(
        Condition("trend", "in a longer rise", "mean(close, 15) / mean(close, 60)", "In a longer rise the buyers are the stronger side, so it works more often."),
        Condition("busy", "with much volume", "volume / mean(volume, 40)", "Much volume shows that many took part and that it was no accident."),
        Condition("calm", "after calm bars", "-1 * std(delta(close, 1), 10) / std(delta(close, 1), 60)", "After calm bars few people are prepared, so the move that follows is longer."),
        Condition("wild", "in large moves", "std(delta(close, 1), 10) / std(delta(close, 1), 60)", "In large moves the costs are a small part of a trade."),
    )

    fun cause(id: String): Cause? = causes.find { it.id == id }

    /** One cause alone and under every condition. */
    fun around(cause: Cause): List<Idea> = listOf(Idea(listOf(cause))) + conditions.map { Idea(listOf(cause), it) }

    /** Two causes at the same time, alone and under every condition. */
    fun around(a: Cause, b: Cause): List<Idea> = listOf(Idea(listOf(a, b))) + conditions.map { Idea(listOf(a, b), it) }

    /** Every pair of causes once. */
    val pairs: List<Pair<Cause, Cause>> = causes.flatMapIndexed { i, a -> causes.drop(i + 1).map { a to it } }
}
