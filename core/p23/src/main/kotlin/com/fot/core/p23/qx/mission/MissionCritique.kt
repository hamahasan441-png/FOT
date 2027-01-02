package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.execution.MarketStress
import com.fot.core.autonomous.execution.MatchedReturns
import com.fot.core.autonomous.execution.RandomEntryTest
import com.fot.core.autonomous.stats.StatPolicy
import kotlinx.serialization.Serializable

/** Why a rule failed, from the most basic reason to the last one, and what that allows. */
@Serializable
enum class FailureCause(val label: String, val lesson: String, /** What must be different before the same idea is worth another test. */ val retestWhen: String, /** A small change can help. */ val canChange: Boolean) {
    NOT_TESTED("It could not be tested", "This says nothing about the idea.", "the reason why it could not be tested is gone", false),
    UNSAFE("It may use bars that were not known yet", "The result cannot be trusted, whatever it is.", "the rule reads closed bars only", false),
    FEW_TRADES("Too few trades to say anything", "The idea is neither right nor wrong here.", "there are more bars, or a shorter timeframe of the same market", false),
    NO_EDGE("Its entries are not better than chance", "Another stop or target would only fit noise.", "the market behaves clearly differently, or on another market", false),
    /** Its entries did not beat chance clearly, but an edge worth having still fits the trades. */
    TOO_SMALL_TO_SEE("The test could not tell", "This is not a no. An edge that is worth having is still possible, but so few trades cannot show it.", "there are more bars, or more markets of the same kind", false),
    COSTS("The effect is smaller than the costs", "The entry knows something, but each trade earns too little.", "costs are lower, or each trade can earn more", true),
    LATE("It works only with an order at once", "Whoever is one bar late does not earn it.", "the move that it waits for lasts longer", true),
    UNSTABLE("Only these exact numbers work", "A small change breaks it, so the numbers were fitted.", "a simpler form of the idea does well over a range of numbers", true),
    ONE_PERIOD("It worked in one period only", "It belongs to a state of the market that did not last.", "new bars show the same state again", false),
    LUCK("It can be the best of many tries", "With this many tries a result this good comes by luck.", "bars exist that no search has read", false),
    NOT_BETTER("It is not better than the simple rule", "The simple trend rule or doing nothing gives as much.", "it beats the simple rule on new bars", true),
}

/** The first reason counts, because the later ones mean little when an earlier one holds. */
@Serializable
data class MissionCritique(val cause: FailureCause, val detail: String, val also: List<FailureCause> = emptyList()) {
    /** Secondary failures also veto a retry on the same development sample. */
    val permitsRefinement: Boolean
        get() = cause.canChange && also.all { it.canChange }

    fun text() = "${cause.label}. ${cause.lesson}" + (if (detail.isEmpty()) "" else " $detail") + (if (also.isEmpty()) "" else " Also: ${also.joinToString { it.label.replaceFirstChar(Char::lowercase) }}.") + " Test it again only when ${cause.retestWhen}."

    companion object {
        /** Null for a rule that passed or still waits. */
        fun of(c: MissionCandidate): MissionCritique? {
            if (c.state == CandidateState.WAITING || c.verdict == "ACCEPTED") return null
            if (c.state != CandidateState.TESTED) return MissionCritique(FailureCause.NOT_TESTED, c.note)
            val failed = c.checks.filter { it.outcome != "PASS" && it.outcome != "RESEARCH_SUPPORTED" }.associateBy { it.name }
            val found = ArrayList<Pair<FailureCause, String>>()
            fun look(cause: FailureCause, vararg checks: String) { checks.firstNotNullOfOrNull { failed[it] }?.let { found += cause to it.reason } }
            look(FailureCause.UNSAFE, "LOOK_AHEAD", "PURGE_EMBARGO")
            if (c.trades < StatPolicy.DEFAULT.minTrades && c.verdict == "INCONCLUSIVE") found += FailureCause.FEW_TRADES to "The test windows hold ${c.trades} trades and ${StatPolicy.DEFAULT.minTrades} are needed."
            look(if (c.couldNotTell) FailureCause.TOO_SMALL_TO_SEE else FailureCause.NO_EDGE, RandomEntryTest.METHOD)
            look(FailureCause.COSTS, "COST_STRESS")
            look(FailureCause.LATE, MarketStress.LATENCY)
            look(FailureCause.UNSTABLE, "PARAMETER_STABILITY", MarketStress.MISSING)
            look(FailureCause.ONE_PERIOD, "WFO_CONSISTENCY", "WALK_FORWARD")
            look(FailureCause.LUCK, "DEFLATED_SHARPE", "PBO", "BLOCK_BOOTSTRAP")
            look(FailureCause.NOT_BETTER, MatchedReturns.METHOD)
            val first = found.firstOrNull() ?: return MissionCritique(FailureCause.NOT_BETTER, c.why.firstOrNull().orEmpty())
            return MissionCritique(first.first, "${first.second.take(300)} ${c.sight}".trim(), found.drop(1).map { it.first }.distinct() - first.first)
        }
    }
}
