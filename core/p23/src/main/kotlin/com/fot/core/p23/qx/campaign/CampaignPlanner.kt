package com.fot.core.p23.qx.campaign

import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.QxStrategyRecipe
import com.fot.core.p23.qx.mission.FailureCause
import com.fot.core.p23.qx.mission.QuestionRule
import com.fot.core.p23.qx.researcher.Cause
import com.fot.core.p23.qx.researcher.Idea
import com.fot.core.p23.qx.researcher.IdeaBank
import com.fot.core.p23.qx.researcher.ResearchSeries

/**
 * Chooses the next hypothesis of a campaign without a model. What passed is tried on the other markets first, then what
 * nearly passed gets one change that its failure asks for, then come the reasons of the idea, then the ones close to it.
 * Nothing is random, so the same results give the same plan. A result that the rules of the critique call final gets no
 * second try, because one would only fit noise.
 */
internal object CampaignPlanner {
    /** Reasons that say something close to a reason, the closest first. */
    private val near = mapOf(
        "breakout" to listOf("steady", "momentum", "buyers"), "steady" to listOf("momentum", "breakout", "accumulation"), "momentum" to listOf("steady", "breakout", "accumulation"),
        "fall" to listOf("cheap", "rejection", "dry"), "cheap" to listOf("fall", "rejection", "absorption"), "rejection" to listOf("absorption", "fall", "dry"),
        "buyers" to listOf("accumulation", "absorption", "breakout"), "accumulation" to listOf("buyers", "dry", "steady"), "absorption" to listOf("rejection", "buyers", "dry"), "dry" to listOf("accumulation", "rejection", "fall"),
    )

    /** [can]: is there a market with prices that hold what the rule reads? */
    fun next(c: Campaign, can: (ResearchSeries, QxStrategyRecipe) -> Boolean): CampaignHypothesis? = transfer(c, can) ?: change(c, can) ?: reasons(c, can)

    private fun number(c: Campaign) = (c.hypotheses.maxOfOrNull { it.number } ?: 0) + 1

    private fun asked(c: Campaign, s: ResearchSeries, r: QxStrategyRecipe): Boolean {
        val key = r.configurationKey()
        return c.hypotheses.any { h -> h.market == s && h.rules.any { it.recipe.configurationKey() == key } }
    }

    private fun transfer(c: Campaign, can: (ResearchSeries, QxStrategyRecipe) -> Boolean): CampaignHypothesis? {
        for (h in c.hypotheses.filter { it.state == HypothesisState.PASSED }) {
            val rule = h.passed ?: continue
            val s = c.permission.markets.firstOrNull { it.timeframe == h.market.timeframe && it != h.market && !asked(c, it, rule.recipe) && can(it, rule.recipe) } ?: continue
            return CampaignHypothesis(number(c), h.number, HypothesisOrigin.MARKET, "The rule of ${h.short} also works on ${s.label}, without any change.", "It fails there. Then it may only fit ${h.market.label}.",
                "The rule fits only the market where it was found.", "FOT keeps the rule for ${h.market.label} only.", s, listOf(QuestionRule("Passed on ${h.market.label}", rule.recipe, rule.fromPlan)), h.group)
        }
        return null
    }

    /** One change for a rule whose entries were better than chance, when its failure can be changed at all. */
    private fun change(c: Campaign, can: (ResearchSeries, QxStrategyRecipe) -> Boolean): CampaignHypothesis? {
        for (h in c.hypotheses.filter { (it.state == HypothesisState.FAILED || it.state == HypothesisState.UNCLEAR) && it.cause?.canChange == true && it.origin != HypothesisOrigin.NEXT }.sortedByDescending { it.decidedAtMs }) {
            if (c.hypotheses.any { it.parent == h.number }) continue
            val rule = h.rules.firstOrNull { it.name == h.passed?.name } ?: h.rules.first()
            if (h.cause == FailureCause.COSTS) {
                val wide = rule.recipe.copy(atrMultiple = WIDE_STOP, targetR = FAR_TARGET)
                if (wide.errors().isEmpty() && !asked(c, h.market, wide) && can(h.market, wide)) return CampaignHypothesis(number(c), h.number, HypothesisOrigin.NEXT,
                    "The entry of ${h.short} pays its costs on ${h.market.label} when a trade may run further.", "The longer trades earn no more than the short ones after costs.", h.simpler, NEXT_REASON, h.market, listOf(QuestionRule("${rule.name}, longer trades", wide)), h.group)
            }
            val own = h.group.split('+').mapNotNull(IdeaBank::cause)
            if (own.size != 1) continue
            for (id in near[own.single().id].orEmpty()) {
                val pair = listOf(own.single(), IdeaBank.cause(id)!!)
                val rules = rules(listOf(Idea(pair)))
                if (asked(c, h.market, rules.first().recipe) || !can(h.market, rules.first().recipe)) continue
                return CampaignHypothesis(number(c), h.number, HypothesisOrigin.NEXT, IdeaReader.claim(listOf(own.single()), null, h.market.label).removeSuffix(", by more than a trade costs.") + " together with ${pair[1].label}, by more than a trade costs.",
                    IdeaReader.WRONG, pair[1].otherwise, NEXT_REASON, h.market, rules, "${pair[0].id}+${pair[1].id}")
            }
        }
        return null
    }

    private fun reasons(c: Campaign, can: (ResearchSeries, QxStrategyRecipe) -> Boolean): CampaignHypothesis? {
        val own = c.reading.causes
        val close = own.flatMap { near[it].orEmpty() }.distinct() - own.toSet()
        val condition = IdeaBank.conditions.find { it.id == c.reading.condition }
        for ((ids, origin) in listOf(own to HypothesisOrigin.IDEA, close to HypothesisOrigin.RELATED)) for (id in ids) for (s in c.permission.markets) {
            val h = about(c, IdeaBank.cause(id) ?: continue, condition, s, origin)
            if (!asked(c, s, h.rules.first().recipe) && can(s, h.rules.first().recipe)) return h
        }
        return null
    }

    private fun about(c: Campaign, cause: Cause, condition: com.fot.core.p23.qx.researcher.Condition?, s: ResearchSeries, origin: HypothesisOrigin): CampaignHypothesis {
        val ideas = if (condition == null) IdeaBank.around(cause) else listOf(Idea(listOf(cause)), Idea(listOf(cause), condition))
        return CampaignHypothesis(number(c), null, origin, IdeaReader.claim(listOf(cause), condition, s.label), IdeaReader.WRONG, cause.otherwise, NEXT_REASON, s, rules(ideas), cause.id)
    }

    /** What the owner wrote down as a further hypothesis, or null when it holds no reason that can be measured. */
    fun written(c: Campaign, text: String): CampaignHypothesis? {
        val u = IdeaReader.read(text)
        val r = u.reading ?: return null
        val s = c.permission.markets.firstOrNull { it in u.markets } ?: c.permission.markets.first()
        val cause = IdeaBank.cause(r.causes.first())!!
        val condition = IdeaBank.conditions.find { it.id == r.condition }
        val second = r.causes.getOrNull(1)?.let(IdeaBank::cause)
        val h = about(c, cause, condition, s, HypothesisOrigin.OWNER)
        if (second == null) return h
        return h.copy(claim = "${s.label} rises after ${cause.label} together with ${second.label}, by more than a trade costs.", rules = rules(listOf(Idea(listOf(cause, second)), Idea(listOf(cause)))), group = "${cause.id}+${second.id}")
    }

    /** A rule that the AI wrote. It gets the same tests as every other one. */
    fun fromAi(c: Campaign, s: ResearchSeries, d: QxAiDraft): CampaignHypothesis? = if (asked(c, s, d.recipe) || d.recipe.errors().isNotEmpty()) null
    else CampaignHypothesis(number(c), c.hypotheses.lastOrNull { it.over && it.market == s }?.number, HypothesisOrigin.AI, d.recipe.hypothesis, IdeaReader.WRONG, d.recipe.alternative, NEXT_REASON, s, listOf(QuestionRule("AI rule: ${d.recipe.summary()}".take(80), d.recipe)))

    /** What a model is told. It holds results of the development bars only, and nothing about the owner. */
    fun brief(c: Campaign, s: ResearchSeries): String = buildString {
        appendLine("Idea: ${c.idea}".take(260))
        appendLine("Market: ${s.label}. Write one new rule that follows from the idea and from these results. It needs a reason of its own.")
        c.hypotheses.filter { it.over }.takeLast(8).forEach { appendLine("- ${it.market.label}: ${it.claim.take(70)} ${it.state.label}${it.cause?.let { x -> ", ${x.label.lowercase()}" }.orEmpty()}.") }
    }.trim().take(1_000)

    private fun rules(ideas: List<Idea>) = ideas.map { QuestionRule(it.label, it.recipe()) }

    private const val NEXT_REASON = "FOT writes down why, and goes on with the next reason."
    private const val WIDE_STOP = 2.5
    private const val FAR_TARGET = 3.0
}
