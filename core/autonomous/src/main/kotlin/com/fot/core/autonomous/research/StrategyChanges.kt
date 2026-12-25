package com.fot.core.autonomous.research

import com.fot.core.strategy.builder.StrategyValidator
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.TargetRule

/** One change of a strategy that research may try. The list is fixed, so nobody can write a change after seeing a result. */
enum class StrategyChange(val label: String, private val filter: String? = null, /** False when the rule only makes sense for long trades. */ private val bothSides: Boolean = true) {
    WIDER_STOP("stop 25 % wider"),
    TIGHTER_STOP("stop 20 % tighter"),
    FARTHER_TARGET("target 25 % farther"),
    CLOSER_TARGET("target 20 % closer"),
    TREND_STRENGTH("entry only with ADX(14) above 28", "MISSED_OPPORTUNITY"),
    CALM_MARKET("entry only below the 80th percentile of volatility", "VOLATILITY_FILTER"),
    TREND_ALIGNMENT("entry only with EMA 20, 50 and 100 in order", "EMA_ALIGNMENT", bothSides = false),
    MOMENTUM("entry only with positive momentum", "FVG_CONFIRM", bothSides = false),
    RECLAIM("entry only after the middle of the range is taken back", "SWEEP_DISPLACEMENT", bothSides = false);

    /** [from] with this change as version [number], or null when it does not fit or changes nothing. */
    fun apply(from: StrategyDefinition, number: Int): StrategyDefinition? {
        val changed = when (this) {
            WIDER_STOP -> from.copy(stopRule = scaled(from.stopRule, 1.25))
            TIGHTER_STOP -> from.copy(stopRule = scaled(from.stopRule, 0.8))
            FARTHER_TARGET -> from.copy(targetRule = scaled(from.targetRule, 1.25))
            CLOSER_TARGET -> from.copy(targetRule = scaled(from.targetRule, 0.8))
            else -> filtered(from) ?: return null
        }
        if (changed == from) return null
        val base = from.version.substringBefore("+evolved")
        return changed.copy(version = "$base+evolved.$number", parentVersionId = "${from.id}@${from.version}").takeIf { StrategyValidator.validate(it).isEmpty() }
    }

    private fun filtered(from: StrategyDefinition): StrategyDefinition? {
        val (rule, reads) = ResearchStrategyFactory.filterRule(filter!!)
        if (from.shortEntryRules != null && !bothSides) return null
        val parts = if (rule is RuleExpr.And) rule.expressions else listOf(rule)
        val own = from.entryRules.let { if (it is RuleExpr.And) it.expressions else listOf(it) }
        val added = parts.filterNot { it in own }
        if (added.isEmpty()) return null
        val extra = RuleExpr.And(added)
        return from.copy(
            entryRules = ResearchStrategyFactory.flattenAnd(from.entryRules, extra),
            shortEntryRules = from.shortEntryRules?.let { ResearchStrategyFactory.flattenAnd(it, extra) },
            indicatorDependencies = from.indicatorDependencies + reads.filter { r -> from.indicatorDependencies.none { it.indicatorId == r.indicatorId && it.params == r.params } },
        )
    }

    private fun scaled(r: StopRule, by: Double): StopRule = when (r) {
        is StopRule.AtrMultiple -> r.copy(multiplier = (r.multiplier * by).coerceIn(0.5, 6.0))
        is StopRule.Percent -> r.copy(percent = (r.percent * by).coerceIn(0.05, 20.0))
        is StopRule.Structure -> r.copy(scale = (r.scale * by).coerceIn(0.25, 4.0))
    }

    private fun scaled(r: TargetRule, by: Double): TargetRule = when (r) {
        is TargetRule.RiskReward -> r.copy(multiple = (r.multiple * by).coerceIn(0.5, 8.0))
        is TargetRule.AtrMultiple -> r.copy(multiplier = (r.multiplier * by).coerceIn(0.5, 20.0))
        is TargetRule.Percent -> r.copy(percent = (r.percent * by).coerceIn(0.05, 50.0))
    }

    companion object {
        /** What is tried for a kind of failure. A failure of the data or of the simulator is no reason to change a strategy. */
        fun answers(type: FailureType): List<StrategyChange> = when (type) {
            FailureType.POOR_STOP_PLACEMENT -> listOf(WIDER_STOP)
            FailureType.PREMATURE_EXIT -> listOf(FARTHER_TARGET, WIDER_STOP)
            FailureType.DELAYED_EXIT -> listOf(CLOSER_TARGET, TIGHTER_STOP)
            FailureType.FALSE_BREAKOUT, FailureType.LIQUIDITY_TRAP -> listOf(RECLAIM, TREND_STRENGTH)
            FailureType.INCORRECT_MARKET_REGIME, FailureType.OVERTRADING -> listOf(TREND_STRENGTH, CALM_MARKET)
            FailureType.INCORRECT_MTF_ALIGNMENT -> listOf(TREND_ALIGNMENT, TREND_STRENGTH)
            FailureType.EXCESSIVE_COSTS -> listOf(FARTHER_TARGET, TREND_STRENGTH)
            FailureType.BAD_ENTRY, FailureType.INDICATOR_LAG -> listOf(MOMENTUM, CALM_MARKET)
            FailureType.LATE_ENTRY -> listOf(CLOSER_TARGET, CALM_MARKET)
            FailureType.DATA_QUALITY_FAILURE, FailureType.EXECUTION_MODEL_FAILURE, FailureType.STRATEGY_OVERFITTING, FailureType.INSUFFICIENT_STATISTICAL_EVIDENCE -> emptyList()
        }
    }
}
