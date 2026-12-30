package com.fot.core.p23.qx.campaign

import com.fot.core.p23.qx.mission.FailureCause
import com.fot.core.p23.qx.mission.QuestionRule
import com.fot.core.p23.qx.researcher.ResearchSeries
import com.fot.core.p23.qx.researcher.ResearcherLimits
import kotlinx.serialization.Serializable
import java.math.BigDecimal

/** The six steps of one round. */
@Serializable
enum class CampaignStep(val label: String) { UNDERSTAND("Understand"), DATA("Data"), PLAN("Plan"), TEST("Test"), DECIDE("Decide"), LEARN("Learn") }

@Serializable
enum class CampaignState(val label: String) { RUNNING("Works by itself"), PAUSED("Paused by you"), NEEDS_YOU("Needs you"), ENDED("Ended") }

@Serializable
enum class HypothesisState(val label: String) { WAITS("Waits"), TESTING("Testing"), PASSED("Passed"), FAILED("Failed"), UNCLEAR("Unclear") }

@Serializable
enum class HypothesisOrigin(val label: String) {
    IDEA("Your idea"), OWNER("Added by you"), RELATED("A reason close to your idea"), NEXT("Follows from a result"), MARKET("The same rule on another market"), AI("Written by the AI")
}

/**
 * What the owner allows once, before the first test. It is saved with the campaign and FOT cannot change it. Nothing in it
 * lets FOT approve an engine or send an order.
 */
@Serializable
data class Permission(
    val markets: List<ResearchSeries>,
    /** Nights in which FOT may work, between 22:00 and 08:00. */
    val nights: Int = 14,
    val rules: Int = 40,
    /** What the AI may cost in this campaign. 0 means that no model is asked. */
    val aiCapUsd: String = "0",
    val model: String = "",
    val onlyCharging: Boolean = true,
    val grantedAtMs: Long = 0L,
) {
    val cap: BigDecimal get() = aiCapUsd.toBigDecimalOrNull() ?: BigDecimal.ZERO
    val endsAtMs: Long get() = grantedAtMs + DAYS * 86_400_000L

    fun problem(): String? = when {
        markets.isEmpty() -> "Choose at least one market."
        markets.size > MARKETS || markets.distinct().size != markets.size -> "Choose at most $MARKETS different markets."
        nights !in 1..NIGHTS -> "Choose 1 to $NIGHTS nights."
        rules !in RULES -> "Choose ${RULES.first} to ${RULES.last} rules."
        !Regex("[0-9]{1,3}([.][0-9]{1,2})?").matches(aiCapUsd) || cap > MAX_AI -> "Choose at most ${MAX_AI.toPlainString()} dollars for the AI."
        cap.signum() > 0 && model.isBlank() -> "Choose a model for the AI, or set its cost to 0."
        else -> null
    }

    companion object {
        const val MARKETS = 6
        const val NIGHTS = 60
        /** More rules in one month would make every test stricter than any rule can pass. */
        val RULES = 5..ResearcherLimits.RULES_PER_MONTH
        val MAX_AI: BigDecimal = BigDecimal(50)
        /** A permission does not last forever, also when the phone was rarely charged at night. */
        const val DAYS = 90
    }
}

/** How FOT understands an idea. The owner sees it before anything is allowed. */
@Serializable
data class CampaignReading(
    val claim: String,
    /** What would show that the claim is wrong. */
    val wrongIf: String,
    /** A reason without the claim that would look the same. */
    val simpler: String,
    /** IDs of the reasons in the [com.fot.core.p23.qx.researcher.IdeaBank]. */
    val causes: List<String>,
    /** ID of a condition that the idea names, or empty. */
    val condition: String = "",
)

@Serializable
data class CampaignHypothesis(
    val number: Int,
    val parent: Int? = null,
    val origin: HypothesisOrigin,
    val claim: String,
    val wrongIf: String,
    val simpler: String,
    val ifFails: String,
    val market: ResearchSeries,
    val rules: List<QuestionRule>,
    /** IDs of the reasons in it, joined by a plus. Empty for a rule that the AI wrote. */
    val group: String = "",
    val state: HypothesisState = HypothesisState.WAITS,
    val missionId: String = "",
    /** Rules that went through the long test. */
    val tested: Int = 0,
    val lesson: String = "",
    val cause: FailureCause? = null,
    /** True when the mission could not give an answer at all. */
    val problem: Boolean = false,
    /** The rule that passed, with its plan. */
    val passed: QuestionRule? = null,
    val engineId: String = "",
    val decidedAtMs: Long = 0L,
) {
    val short: String get() = "H$number"
    val over: Boolean get() = state != HypothesisState.WAITS && state != HypothesisState.TESTING
}

@Serializable
enum class CampaignNoteKind { STARTED, DATA, PLANNED, RESULT, LEARNED, ENGINE, AI, OWNER, PROBLEM, ENDED }

/** One line of the log. [night] is the evening it belongs to. */
@Serializable
data class CampaignNote(val atMs: Long, val night: String, val kind: CampaignNoteKind, val text: String, val hypothesis: Int = 0, val costUsd: String = "")

/** One idea of the owner that FOT works on by itself, from the permission to the last answer. */
@Serializable
data class Campaign(
    val id: String,
    val number: Int,
    val createdAtMs: Long,
    val name: String,
    val idea: String,
    val reading: CampaignReading,
    val permission: Permission,
    val state: CampaignState = CampaignState.RUNNING,
    val step: CampaignStep = CampaignStep.UNDERSTAND,
    /** What happens now, in one sentence. */
    val now: String = "",
    /** Why nothing happens at the moment, or empty. */
    val rests: String = "",
    /** What the owner has to do before it can go on. */
    val needs: String = "",
    val hypotheses: List<CampaignHypothesis> = emptyList(),
    /** The evenings of the nights in which it worked. */
    val nights: List<String> = emptyList(),
    val log: List<CampaignNote> = emptyList(),
    val aiSpentUsd: String = "0",
    /** What all AI requests of the phone cost before a request that was not booked here yet. */
    val aiOpenFromUsd: String = "",
    val endedAtMs: Long = 0L,
    val endedWhy: String = "",
    /** The last night whose report the owner has read. */
    val readNight: String = "",
) {
    val over: Boolean get() = state == CampaignState.ENDED
    val short: String get() = "C$number"
    val spent: BigDecimal get() = aiSpentUsd.toBigDecimalOrNull() ?: BigDecimal.ZERO
    val rulesTested: Int get() = hypotheses.sumOf { it.tested }
    val testing: CampaignHypothesis? get() = hypotheses.firstOrNull { it.state == HypothesisState.TESTING }
    val round: Int get() = hypotheses.count { it.state != HypothesisState.WAITS }.coerceAtLeast(1)
    val engines: List<String> get() = hypotheses.mapNotNull { it.engineId.ifEmpty { null } }.distinct()
    fun find(number: Int): CampaignHypothesis? = hypotheses.firstOrNull { it.number == number }
}

/** The last night in which prices were asked for, and what was missing, or empty. */
@Serializable
data class FetchTry(val night: String, val problem: String = "")

@Serializable
data class CampaignBook(
    val campaigns: List<Campaign> = emptyList(),
    /** The dataset that a found engine was compared with last. */
    val looked: Map<String, String> = emptyMap(),
    /** Markets outside of the archive that were asked for. */
    val tried: Map<String, FetchTry> = emptyMap(),
    /** False after the owner stopped everything: then no engine is compared with new prices either. */
    val watching: Boolean = true,
)
