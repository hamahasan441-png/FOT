package com.fot.core.strategy.dsl

import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorSyntaxException
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.TargetRule

/**
 * What a strategy does, without its name and without the way in which it is written. Two strategies with one shape trade
 * on the same bars at the same prices. The order of conditions, "a above b" for "b below a", settings that are left at
 * their start value, earlier names of an indicator and formulas in another notation make no difference.
 */
object RuleShape {
    fun of(s: StrategyDefinition): String {
        // A filter must be true for an entry in both directions, so it is one more condition of the entry.
        val filters = s.regimeFilters.map { it.rule }
        fun side(entry: RuleExpr, exit: RuleExpr, giveUp: RuleExpr?) = listOf(of(RuleExpr.And(listOf(entry) + filters)), of(exit), giveUp?.let(::of) ?: NEVER)
        val short = s.shortEntryRules?.let { side(it, s.shortExitRules ?: s.exitRules, s.shortInvalidationRules ?: s.invalidationRules) }
        val stop = when (val r = s.stopRule) { is StopRule.AtrMultiple -> "atr ${r.multiplier} ${r.atrPeriod}"; is StopRule.Percent -> "percent ${r.percent}"
            is StopRule.Structure -> "structure ${r.bars} ${r.padding} ${r.scale} ${r.nearest} ${r.atrPeriod}" }
        val target = when (val r = s.targetRule) {
            is TargetRule.RiskReward -> "risk ${r.multiple}"
            is TargetRule.AtrMultiple -> "atr ${r.multiplier} ${r.atrPeriod}"
            is TargetRule.Percent -> "percent ${r.percent}"
        }
        return (side(s.entryRules, s.exitRules, s.invalidationRules) + (short ?: listOf(NEVER)) + stop + target).joinToString("\n")
    }

    fun of(rule: RuleExpr): String = when (rule) {
        is RuleExpr.And -> joined(rule.expressions, "and") { (it as? RuleExpr.And)?.expressions }
        is RuleExpr.Or -> joined(rule.expressions, "or") { (it as? RuleExpr.Or)?.expressions }
        // A condition with a missing value is false, so "not below" is not "at or above". Two times "not" is nothing.
        is RuleExpr.Not -> (rule.expression as? RuleExpr.Not)?.let { of(it.expression) } ?: "not(${of(rule.expression)})"
        is RuleExpr.Condition -> {
            val a = of(rule.left)
            val b = rule.right?.let(::of).orEmpty()
            when (rule.operator) {
                RuleOperator.LT -> "$a < $b"
                RuleOperator.GT -> "$b < $a"
                RuleOperator.LTE -> "$a <= $b"
                RuleOperator.GTE -> "$b <= $a"
                RuleOperator.CROSSES_ABOVE -> "$a over $b"
                RuleOperator.CROSSES_BELOW -> "$b over $a"
                RuleOperator.RISING -> "rises $a"
                RuleOperator.FALLING -> "falls $a"
                RuleOperator.IS_TRUE -> "${number(0.0)} < $a"
            }
        }
    }

    private fun joined(rules: List<RuleExpr>, word: String, inner: (RuleExpr) -> List<RuleExpr>?): String {
        fun flat(list: List<RuleExpr>): List<RuleExpr> = list.flatMap { r -> inner(r)?.takeIf { it.isNotEmpty() }?.let(::flat) ?: listOf(r) }
        val parts = flat(rules).map(::of).distinct().sorted()
        // Without a condition nothing is ever true.
        return if (parts.isEmpty()) NEVER else parts.singleOrNull() ?: parts.joinToString(", ", "$word(", ")")
    }

    private fun of(value: Operand): String = when (value) {
        Operand.Open -> "open"
        Operand.High -> "high"
        Operand.Low -> "low"
        Operand.Close -> "close"
        Operand.Volume -> "volume"
        is Operand.Constant -> number(value.value)
        is Operand.Formula -> try { FactorExpression.parse(value.text).fingerprint } catch (e: FactorSyntaxException) { "formula ${value.text}" }
        is Operand.IndicatorValue -> {
            val (id, line) = IndicatorRegistry.listed(value.indicatorId, value.outputKey)
            val settings = IndicatorRegistry.sanitizeParams(value.indicatorId, value.params)
            "$id.$line" + settings.entries.sortedBy { it.key }.joinToString(",", "[", "]") { "${it.key}=${number(it.value)}" } + if (value.offset == 0) "" else "@${value.offset}"
        }
    }

    private fun number(x: Double) = (if (x == 0.0) 0.0 else x).toString()

    private const val NEVER = "never"
}
