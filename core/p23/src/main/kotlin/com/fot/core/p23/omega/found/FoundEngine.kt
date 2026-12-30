package com.fot.core.p23.omega.found

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.omega.engine.EngineId
import com.fot.core.p23.quant.QuantMath
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.QxRecipeCompiler
import com.fot.core.p23.qx.QxStrategyRecipe
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.strategy.model.StrategyDefinition
import kotlinx.serialization.Serializable

/** The life of a found engine. [step] is its place in the bar of five parts. */
@Serializable
enum class FoundStage(val label: String, val step: Int, val about: String) {
    DRAFT("Draft", 1, "A rule passed every test. What it said in the past is not counted yet."),
    REFUSED("Not made", 2, "Its past does not show enough. It is kept, so it is not made again."),
    SILENT("Silent watch", 3, "It speaks to nobody. FOT compares it with prices that did not exist when it was made."),
    YOUR_WORD("Your turn", 4, "New prices speak for it. Only you can give it a voice."),
    VOICE("Voice", 5, "It speaks on the chart, in one voice with all other found engines."),
    MUTED("Muted", 5, "New prices speak against it. It says nothing any more."),
}

/** One change of the stage, and who made it. */
@Serializable
data class FoundStep(val atMs: Long, val stage: FoundStage, val why: String, val byOwner: Boolean = false)

/**
 * What the engine said on the bars that its rule was made with. They chose the rule, so this is no proof. It only shows
 * whether the engine speaks often enough and says something of its own.
 */
@Serializable
data class FoundPast(
    val fromMs: Long, val laterMs: Long, val toMs: Long,
    /** Cases in the earlier and in the later part, and the mean move to its side in percent, without the drift of the market. */
    val first: Int, val later: Int, val firstPct: Double, val laterPct: Double,
    /** What going in and out costs, in percent. */
    val costPct: Double,
    /** How often it speaks. */
    val perMonth: Double,
    /** The engine of FOT that said the same most often, and in which share of its cases. */
    val alike: EngineId? = null, val alikeShare: Double = 0.0,
)

/** An engine that FOT made from a rule that passed every test. The rule never changes; another rule is another engine. */
@Serializable
data class FoundEngine(
    val id: String,
    /** Counts the engines of this phone. */
    val number: Int,
    val name: String,
    /** Counts the engines with the same name on the same market. */
    val version: Int,
    val symbol: String,
    val timeframe: Timeframe,
    val assetClass: AssetClass,
    val recipe: QxStrategyRecipe,
    val planId: String,
    val missionId: String = "",
    val campaignId: String = "",
    /** Prices before this time chose the rule, so only later ones can prove it. */
    val madeAtMs: Long,
    val stage: FoundStage = FoundStage.DRAFT,
    val past: FoundPast? = null,
    /** New prices spoke for it once, and none spoke against it since. */
    val proven: Boolean = false,
    /** How many saved looks its stage already follows. */
    val counted: Int = 0,
    val steps: List<FoundStep> = emptyList(),
) {
    val short: String get() = "E$number"
    val market: String get() = "$symbol ${timeframe.label}"
    /** What the budget of all tests on new bars knows it by. */
    val subject: String get() = "engine:$id"
    val mayHaveVoice: Boolean get() = proven && (stage == FoundStage.YOUR_WORD || stage == FoundStage.SILENT)

    fun fits(symbol: String, timeframe: String): Boolean = this.timeframe.label == timeframe && ResearchGoal.plain(symbol.substringAfterLast(':')) == ResearchGoal.plain(this.symbol)

    /** The rule in the language that all engines of FOT evaluate. */
    fun rule(): StrategyDefinition = QxRecipeCompiler.compile(QxAiDraft("found-engine", symbol, timeframe, "found-engine", id, recipe), assetClass, madeAtMs)

    companion object {
        /** The same rule on the same market is the same engine. */
        fun idOf(recipe: QxStrategyRecipe, symbol: String, timeframe: Timeframe): String = QuantMath.stableId("found", recipe.configurationKey(), ResearchGoal.plain(symbol), timeframe.name)
    }
}
