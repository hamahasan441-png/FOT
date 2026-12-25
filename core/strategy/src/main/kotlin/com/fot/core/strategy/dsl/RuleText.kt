package com.fot.core.strategy.dsl

import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.TargetRule

/** A rule in words, for lists and reports. */
object RuleText {
    /** The parts of a strategy, each with its name. */
    fun parts(strategy: StrategyDefinition): List<Pair<String, String>> = buildList {
        if (strategy.entryRules != Rules.NEVER) add("Buy" to of(strategy.entryRules))
        strategy.shortEntryRules?.let { add("Sell short" to of(it)) }
        strategy.regimeFilters.forEach { add("Only when" to it.description) }
        val short = strategy.shortExitRules
        if (strategy.exitRules == Rules.NEVER && (short == null || short == Rules.NEVER)) add("Exit" to "stop, target or time only")
        else {
            if (strategy.exitRules != Rules.NEVER) add("Exit" to of(strategy.exitRules))
            if (short != null && short != Rules.NEVER) add("Exit a short trade" to of(short))
        }
        strategy.invalidationRules?.let { add("Give up" to of(it)) }
        add("Stop" to when (val s = strategy.stopRule) {
            is StopRule.AtrMultiple -> "${number(s.multiplier)} x ATR(${s.atrPeriod})"
            is StopRule.Percent -> "${number(s.percent)} %"
            is StopRule.Structure -> "behind the extreme of the last ${s.bars} bars, plus ${number(s.padding)} x ATR(${s.atrPeriod})" + if (s.scale == 1.0) "" else ", distance x ${number(s.scale)}"
        })
        add("Target" to when (val t = strategy.targetRule) {
            is TargetRule.RiskReward -> "${number(t.multiple)} x the risk"
            is TargetRule.AtrMultiple -> "${number(t.multiplier)} x ATR(${t.atrPeriod})"
            is TargetRule.Percent -> "${number(t.percent)} %"
        })
    }

    fun of(rule: RuleExpr): String = when (rule) {
        is RuleExpr.Condition -> listOfNotNull(of(rule.left), words(rule.operator), rule.right?.let(::of)).joinToString(" ")
        is RuleExpr.And -> joined(rule.expressions, " and ")
        is RuleExpr.Or -> joined(rule.expressions, " or ")
        is RuleExpr.Not -> "not (${of(rule.expression)})"
    }

    fun of(value: Operand): String = when (value) {
        Operand.Open -> "open"
        Operand.High -> "high"
        Operand.Low -> "low"
        Operand.Close -> "close"
        Operand.Volume -> "volume"
        is Operand.Constant -> number(value.value)
        is Operand.Formula -> value.text
        is Operand.IndicatorValue -> buildString {
            val known = IndicatorRegistry.get(value.indicatorId)?.metadata
            append(known?.name ?: value.indicatorId)
            // The one output of a simple indicator has no name of its own.
            if ((known?.outputs?.size ?: 0) > 1) append(' ').append(value.outputKey.replace('_', ' '))
            if (value.params.isNotEmpty()) append(value.params.values.joinToString(", ", "(", ")", transform = ::number))
            if (value.offset > 0) append(if (value.offset == 1) " one bar earlier" else " ${value.offset} bars earlier")
        }
    }

    private fun joined(rules: List<RuleExpr>, word: String) =
        rules.joinToString(word) { if (it is RuleExpr.And || it is RuleExpr.Or) "(${of(it)})" else of(it) }

    private fun words(operator: RuleOperator) = when (operator) {
        RuleOperator.GT -> "above"
        RuleOperator.GTE -> "at or above"
        RuleOperator.LT -> "below"
        RuleOperator.LTE -> "at or below"
        RuleOperator.CROSSES_ABOVE -> "crosses above"
        RuleOperator.CROSSES_BELOW -> "crosses below"
        RuleOperator.RISING -> "rises"
        RuleOperator.FALLING -> "falls"
        RuleOperator.IS_TRUE -> "is true"
    }

    private fun number(x: Double) = if (x == Math.rint(x) && kotlin.math.abs(x) < 1e15) x.toLong().toString() else x.toString()
}
