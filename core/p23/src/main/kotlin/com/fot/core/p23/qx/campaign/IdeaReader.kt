package com.fot.core.p23.qx.campaign

import com.fot.core.model.Timeframe
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.qx.researcher.Cause
import com.fot.core.p23.qx.researcher.Condition
import com.fot.core.p23.qx.researcher.IdeaBank
import com.fot.core.p23.qx.researcher.ResearchSeries

/** One way to understand an idea that says too little. */
class IdeaChoice(val label: String, val causes: List<String>)

/** [reading] is null when the idea names no reason that FOT can test. Then [choices] ask the owner what is meant. */
class IdeaUnderstood(val idea: String, val reading: CampaignReading?, val question: String, val choices: List<IdeaChoice>, /** Markets that the idea names. */ val markets: List<ResearchSeries>)

/**
 * Reads an idea in English or Sorani without a model. It finds the reasons that FOT can measure and guesses nothing: when
 * no word fits, it asks. The same words always give the same answer, and nothing leaves the phone.
 */
object IdeaReader {
    const val MAX_IDEA = 400
    /** What a campaign can research. Gold comes from the source of the broker, the others from the archive. */
    val markets: List<ResearchSeries> = listOf(Timeframe.H1, Timeframe.H4).flatMap { t -> listOf("BTCUSDT", "ETHUSDT", "XAUUSD").map { ResearchSeries(it, t) } }

    private val words: List<Pair<String, List<String>>> = listOf(
        "breakout" to listOf("breakout", "break out", "breaks out", "new high", "highest", "all-time high", "شکاندن", "بەرزترین", "برێکئاوت"),
        "steady" to listOf("steady", "straight", "slow rise", "trend", "لەسەرخۆ", "ڕەوت", "ترێند"),
        "momentum" to listOf("momentum", "strong day", "strong week", "keeps rising", "continu", "trend", "مۆمێنتەم", "بەردەوام", "ڕەوت", "ترێند"),
        "fall" to listOf("fast fall", "drop", "dip", "crash", "sell-off", "selloff", "falls fast", "after a fall", "bounce", "دابەزین", "کەوتن", "داکشان"),
        "cheap" to listOf("cheap", "oversold", "below its average", "below average", "mean reversion", "revert", "returns to", "هەرزان", "ناوەند", "تێکڕا"),
        "rejection" to listOf("wick", "shadow", "rejection", "rejected", "pin bar", "hammer", "support", "liquidity", "sweep", "stop hunt", "پشتگیری", "سێبەر", "کلک", "لیکویدیتی", "نەختینە"),
        "buyers" to listOf("buyers", "buying pressure", "aggressive", "taker", "order flow", "کڕیار", "فشاری کڕین"),
        "accumulation" to listOf("accumulation", "accumulat", "volume", "کۆکردنەوە", "قەبارە", "ڤۆلیوم"),
        "absorption" to listOf("absor", "holds against", "هەڵمژین"),
        "dry" to listOf("low volume", "without volume", "little volume", "dry", "قەبارەی کەم", "ڤۆلیومی کەم"),
    )
    private val when_: List<Pair<String, List<String>>> = listOf(
        "calm" to listOf("calm", "quiet", "squeeze", "low volatility", "narrow", "هێمن", "ئارام", "تەسک"),
        "wild" to listOf("volatile", "high volatility", "wild", "large moves", "توند", "جووڵەی گەورە"),
        "busy" to listOf("much volume", "high volume", "heavy volume", "قەبارەی زۆر", "ڤۆلیومی زۆر"),
        "trend" to listOf("in a trend", "in an uptrend", "uptrend", "in a rise", "لە ڕەوتی بەرز"),
    )

    val choices: List<IdeaChoice> = listOf(
        IdeaChoice("A rise that goes on", listOf("breakout", "steady", "momentum")),
        IdeaChoice("A fall that turns", listOf("fall", "cheap", "rejection")),
        IdeaChoice("What buyers and volume show", listOf("buyers", "accumulation", "absorption", "dry")),
        IdeaChoice("Try all of these", IdeaBank.causes.map { it.id }),
    )

    fun read(text: String): IdeaUnderstood {
        val idea = text.trim().replace(Regex("\\s+"), " ").take(MAX_IDEA)
        val lower = idea.lowercase().replace('ي', 'ی').replace('ك', 'ک')
        val condition = when_.firstOrNull { (_, w) -> w.any { it in lower } }?.first.orEmpty()
        // "Much volume" is a condition, and "volume" in it is no reason of its own.
        val rest = when_.flatMap { it.second }.sortedByDescending { it.length }.fold(lower) { s, w -> s.replace(w, " ") }
        val found = words.mapNotNull { (id, w) -> w.mapNotNull { x -> rest.indexOf(x).takeIf { it >= 0 } }.minOrNull()?.let { id to it } }.sortedBy { it.second }.map { it.first }
        // Little volume is one reason, and not the one about much volume.
        val causes = if ("dry" in found) found - "accumulation" else found
        return IdeaUnderstood(idea, if (causes.isEmpty()) null else reading(causes.take(MAX_CAUSES), condition),
            if (causes.isEmpty()) "FOT did not find a reason in it that it can measure. What do you mean?" else "", if (causes.isEmpty()) choices else emptyList(), named(idea))
    }

    /** The reading after the owner chose what is meant. */
    fun chosen(text: String, choice: IdeaChoice): CampaignReading = reading(choice.causes, when_.firstOrNull { (_, w) -> w.any { it in text.lowercase() } }?.first.orEmpty())

    private fun named(idea: String): List<ResearchSeries> {
        val goal = ResearchGoal.parse(idea, markets.map { it.symbol })
        val here = markets.filter { goal.symbols.isEmpty() || goal.matches(it.symbol) }
        return if (goal.symbols.isEmpty() && goal.timeframe == null) emptyList() else here.filter { goal.timeframe == null || it.timeframe == goal.timeframe }.ifEmpty { here.takeIf { goal.symbols.isNotEmpty() }.orEmpty() }
    }

    private fun reading(causes: List<String>, condition: String): CampaignReading {
        val all = causes.mapNotNull(IdeaBank::cause)
        val on = IdeaBank.conditions.find { it.id == condition }
        return CampaignReading(claim(all.take(NAMED), on), WRONG, all.first().otherwise, all.map { it.id }, condition)
    }

    /** The claim of a hypothesis about [market], or of the whole idea. */
    fun claim(causes: List<Cause>, condition: Condition?, market: String = "The price"): String =
        "$market rises after ${causes.joinToString(" or ") { it.label }}${condition?.let { " ${it.label}" }.orEmpty()}, by more than a trade costs."

    const val WRONG = "Entries at random times earn as much, or the costs take all of it."
    private const val MAX_CAUSES = 5
    private const val NAMED = 3
}
