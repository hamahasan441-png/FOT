package com.fot.core.autonomous.execution

import com.fot.core.autonomous.stats.BlockBootstrap
import com.fot.core.autonomous.stats.StatPolicy
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.dsl.RuleText
import com.fot.core.strategy.dsl.Rules
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.TargetRule
import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.abs

/**
 * What one part of a rule adds: the net return of a test window in percent of the complete rule minus that
 * of the same rule without the part. [low] and [high] hold 90 % of the resampled means, or are null when
 * there are too few windows.
 */
@Serializable
data class RulePartEffect(val part: String, val trades: Int, val tradesWithout: Int, val mean: Double, val low: Double?, val high: Double?) {
    /** True when the part helped, false when it did harm, null when the windows do not show it. */
    val helped: Boolean? get() = when {
        low == null || high == null -> null
        low > 0 -> true
        high < 0 -> false
        else -> null
    }

    fun text(): String {
        fun f(x: Double) = String.format(Locale.ROOT, "%+.2f", if (abs(x) < 0.005) 0.0 else x)
        val word = when (helped) { true -> "helps"; false -> "does harm"; null -> "has no clear effect" }
        return "$part: $word, ${f(mean)} % in a window" + (if (low == null || high == null) "" else ", in 90 % of resampled means ${f(low)} to ${f(high)}") + ". $trades trades with it, $tradesWithout without."
    }
}

/**
 * Takes one part of a fixed rule away at a time and tests again on the same windows. It describes a rule
 * that is already tested. Nothing is selected with it: a shorter rule would be a new rule that needs its own test.
 */
object RuleParts {
    private const val RUNS = 2_000
    /** So far away that no price reaches it. The target of a short trade must stay above zero. */
    private fun noTarget(rule: StrategyDefinition) = if (rule.shortEntryRules == null) TargetRule.RiskReward(1_000_000.0) else TargetRule.Percent(99.9999)

    /** The rule of [request] without each of its parts. The stop stays, because it sets the size of a trade. */
    fun without(request: BacktestLabRequest): List<Pair<String, BacktestLabRequest>> = buildList {
        val rule = request.strategy
        fun add(part: String, changed: StrategyDefinition) { add(part to request.copy(strategy = changed)) }
        // A rule from a signal model has no conditions that could be taken away.
        if (request.signalModel == null) {
            fun conditions(name: String, expression: RuleExpr?, change: (RuleExpr) -> StrategyDefinition) {
                val all = (expression as? RuleExpr.And)?.expressions?.takeIf { it.size > 1 } ?: return
                all.forEachIndexed { i, one ->
                    val rest = all.filterIndexed { n, _ -> n != i }
                    add("$name: ${RuleText.of(one)}", change(rest.singleOrNull() ?: RuleExpr.And(rest)))
                }
            }
            conditions("Entry", rule.entryRules) { rule.copy(entryRules = it) }
            conditions("Short entry", rule.shortEntryRules) { rule.copy(shortEntryRules = it) }
            rule.regimeFilters.forEach { f -> add("Filter: ${f.description}", rule.copy(regimeFilters = rule.regimeFilters - f)) }
            // A strategy without a rule of its own for the exit has nothing to take away here.
            listOfNotNull(rule.exitRules, rule.shortExitRules).firstOrNull { it != Rules.NEVER }?.let { add("Exit: ${RuleText.of(it)}", rule.copy(exitRules = Rules.NEVER, shortExitRules = rule.shortExitRules?.let { Rules.NEVER })) }
            if (rule.invalidationRules != null) add("Invalidation", rule.copy(invalidationRules = null, shortInvalidationRules = null))
        }
        add("Target", rule.copy(targetRule = noTarget(rule)))
        val pm = request.positionManagement
        pm.maxBarsInTrade?.let { add("Exit after $it bars" to request.copy(positionManagement = pm.copy(maxBarsInTrade = null))) }
    }

    /** The windows cover the bars [from] to [to] in equal parts. Null when a run fails or [interrupted] became true. */
    fun measure(request: BacktestLabRequest, from: Int, to: Int, windows: Int, seed: Long, policy: StatPolicy = StatPolicy.DEFAULT,
        interrupted: () -> Boolean = { false }): List<RulePartEffect>? {
        val complete = MatchedReturns.returns(request, from, to, windows) ?: return null
        return without(request).map { (part, changed) ->
            if (interrupted()) return null
            val rest = MatchedReturns.returns(changed, from, to, windows) ?: return null
            val difference = DoubleArray(windows) { complete.returns[it] - rest.returns[it] }
            val range = BlockBootstrap.run(difference, RUNS, seed, policy)
            RulePartEffect(part, complete.trades.size, rest.trades.size, difference.average(), range.p05Total?.div(windows), range.p95Total?.div(windows))
        }
    }
}
