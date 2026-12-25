package com.fot.core.strategy.builder

import com.fot.core.indicators.DataRequirement
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorSyntaxException
import com.fot.core.strategy.dsl.Operand
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.dsl.RuleIntrospection
import com.fot.core.strategy.model.MarketDataNeed
import com.fot.core.strategy.model.OwnerApproval
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.StrategyLifecycle
import com.fot.core.strategy.model.TargetRule

/** Validates a [StrategyDefinition] before it is saved, backtested or transitioned. */
object StrategyValidator {
    const val MAX_EXPRESSION_DEPTH = 4
    val PROMOTION_EVIDENCE_KINDS = setOf("BACKTEST", "WALK_FORWARD", "OUT_OF_SAMPLE")

    fun validate(strategy: StrategyDefinition): List<String> {
        val errors = ArrayList<String>()
        fun check(condition: Boolean, message: String) {
            if (!condition) errors.add(message)
        }

        check(strategy.id.isNotBlank(), "Strategy id must not be blank")
        check(strategy.name.isNotBlank(), "Strategy name must not be blank")
        check(strategy.description.isNotBlank(), "Strategy description must not be blank")
        check(strategy.version.isNotBlank(), "Strategy version must not be blank")
        check(strategy.supportedAssetClasses.isNotEmpty(), "At least one supported asset class is required")
        check(strategy.supportedTimeframes.isNotEmpty(), "At least one supported timeframe is required")
        check(MarketDataNeed.OHLC in strategy.requiredMarketData, "OHLC market data is required")
        check(strategy.regimeAssumptions.isNotEmpty(), "At least one regime assumption is required")
        check(strategy.knownWeaknesses.isNotEmpty(), "At least one known weakness must be documented")
        check(strategy.createdAtEpochMs > 0, "Creation timestamp is required")

        val ruleLabels = ArrayList<Pair<String, RuleExpr>>()
        ruleLabels.add("entryRules" to strategy.entryRules)
        ruleLabels.add("exitRules" to strategy.exitRules)
        strategy.invalidationRules?.let { ruleLabels.add("invalidationRules" to it) }
        strategy.shortEntryRules?.let { ruleLabels.add("shortEntryRules" to it) }
        strategy.shortExitRules?.let { ruleLabels.add("shortExitRules" to it) }
        strategy.shortInvalidationRules?.let { ruleLabels.add("shortInvalidationRules" to it) }
        strategy.regimeFilters.forEach { ruleLabels.add("regimeFilter[${it.id}]" to it.rule) }

        val referencedIndicators = LinkedHashSet<Operand.IndicatorValue>()
        ruleLabels.forEach { (label, rule) ->
            validateRule(rule, label, errors)
            referencedIndicators.addAll(RuleIntrospection.indicatorValues(rule))
            RuleIntrospection.formulas(rule).forEach { formula ->
                val expression = try {
                    FactorExpression.parse(formula.text)
                } catch (e: FactorSyntaxException) {
                    errors.add("$label: invalid formula: ${e.message}")
                    return@forEach
                }
                if (expression.crossSectional) errors.add("$label: a formula that compares instruments cannot be used on one chart")
                (MarketDataNeed.of(expression.fields) - strategy.requiredMarketData).forEach {
                    errors.add("$label: a formula reads ${it.name.lowercase()}; declare MarketDataNeed.$it")
                }
            }
        }
        strategy.regimeFilters.forEach { filter ->
            check(filter.id.isNotBlank(), "Regime filter id must not be blank")
            check(filter.description.isNotBlank(), "Regime filter '${filter.id}' needs a description")
        }

        // Declared dependencies must exist and expose the declared outputs.
        strategy.indicatorDependencies.forEach { dep ->
            val indicator = IndicatorRegistry.get(dep.indicatorId)
            if (indicator == null) {
                errors.add("Unknown indicator dependency '${dep.indicatorId}'")
            } else {
                if (dep.outputKeys.isEmpty()) errors.add("Indicator dependency '${dep.indicatorId}' declares no output keys")
                dep.outputKeys.forEach { key ->
                    if (indicator.metadata.outputs.none { it.key == key }) {
                        errors.add("Indicator '${dep.indicatorId}' has no output '$key'")
                    }
                }
                dep.params.forEach { (key, value) ->
                    if (!value.isFinite()) errors.add("Indicator '${dep.indicatorId}' parameter '$key' is not finite")
                }
            }
            val declared = strategy.indicatorDependencies.count {
                it.indicatorId == dep.indicatorId && it.params == dep.params
            }
            if (declared > 1) errors.add("Duplicate indicator dependency '${dep.indicatorId}'")
        }

        // Referenced indicators must be valid and their data needs must be declared.
        referencedIndicators.forEach { operand ->
            val indicator = IndicatorRegistry.get(operand.indicatorId)
            if (indicator == null) {
                // The rule-level validation already reports unknown indicators; only add volume needs when known.
                return@forEach
            }
            val metadata = indicator.metadata
            if (DataRequirement.VOLUME in metadata.dataRequirements && MarketDataNeed.VOLUME !in strategy.requiredMarketData) {
                errors.add("Indicator '${operand.indicatorId}' requires volume data; declare MarketDataNeed.VOLUME")
            }
            if (DataRequirement.BUY_VOLUME in metadata.dataRequirements && MarketDataNeed.BUY_VOLUME !in strategy.requiredMarketData) {
                errors.add("Indicator '${operand.indicatorId}' requires buy volume; declare MarketDataNeed.BUY_VOLUME")
            }
            if (DataRequirement.BENCHMARK in metadata.dataRequirements && MarketDataNeed.BENCHMARK_SERIES !in strategy.requiredMarketData) {
                errors.add("Indicator '${operand.indicatorId}' requires benchmark data; declare MarketDataNeed.BENCHMARK_SERIES")
            }
        }

        // Stop, target and risk constraints.
        when (val stop = strategy.stopRule) {
            is StopRule.AtrMultiple -> {
                check(stop.multiplier > 0.0 && stop.multiplier.isFinite(), "ATR stop multiplier must be > 0")
                check(stop.atrPeriod > 0, "ATR stop period must be > 0")
            }
            is StopRule.Percent -> check(stop.percent > 0.0 && stop.percent < 100.0, "Percent stop must be in (0, 100)")
            is StopRule.Structure -> {
                check(stop.bars in 1..500, "A stop behind the structure needs 1 to 500 bars")
                check(stop.padding.isFinite() && stop.padding in 0.0..5.0, "The padding of the stop must be 0 to 5 ATR")
                check(stop.scale.isFinite() && stop.scale in 0.1..5.0, "The distance of the stop must be scaled by 0.1 to 5")
                check(stop.nearest.isFinite() && stop.nearest > 0.0 && stop.nearest <= 5.0, "The nearest stop must be above 0 and at most 5 ATR")
                check(stop.atrPeriod > 0, "ATR stop period must be > 0")
            }
        }
        when (val target = strategy.targetRule) {
            is TargetRule.RiskReward -> {
                check(target.multiple > 0.0 && target.multiple.isFinite(), "Risk/reward target multiple must be > 0")
                if (target.multiple + 1e-9 < strategy.riskRequirements.minRiskReward) {
                    errors.add("Target rule R multiple ${target.multiple} is below minimum risk/reward ${strategy.riskRequirements.minRiskReward}")
                }
            }
            is TargetRule.AtrMultiple -> {
                check(target.multiplier > 0.0 && target.multiplier.isFinite(), "ATR target multiplier must be > 0")
                check(target.atrPeriod > 0, "ATR target period must be > 0")
            }
            is TargetRule.Percent -> check(target.percent > 0.0 && target.percent < 100.0, "Percent target must be in (0, 100)")
        }
        val risk = strategy.riskRequirements
        check(risk.maxRiskPerTradePercent > 0.0 && risk.maxRiskPerTradePercent <= 100.0, "Max risk per trade must be in (0, 100] percent")
        check(risk.maxOpenPositions >= 1, "Max open positions must be >= 1")
        check(risk.maxDailyLossPercent > 0.0 && risk.maxDailyLossPercent <= 100.0, "Max daily loss must be in (0, 100] percent")
        check(risk.minRiskReward > 0.0, "Minimum risk/reward must be > 0")

        // Parameters.
        val keys = HashSet<String>()
        strategy.parameters.forEach { p ->
            check(p.key.isNotBlank(), "Parameter key must not be blank")
            check(keys.add(p.key), "Duplicate parameter key '${p.key}'")
            check(p.label.isNotBlank(), "Parameter '${p.key}' needs a label")
            check(p.min.isFinite() && p.max.isFinite() && p.defaultValue.isFinite(), "Parameter '${p.key}' values must be finite")
            check(p.min <= p.defaultValue && p.defaultValue <= p.max, "Parameter '${p.key}' default must be within [min, max]")
            check(p.min <= p.max, "Parameter '${p.key}' min must be <= max")
            check(p.step > 0.0, "Parameter '${p.key}' step must be > 0")
        }

        // Lifecycle coherence.
        when (strategy.lifecycle) {
            StrategyLifecycle.PROMOTED -> {
                errors.addAll(canPromote(strategy, strategy.ownerApproval, strategy.rollbackVersionId))
            }
            StrategyLifecycle.DRAFT -> {
                if (strategy.ownerApproval != null) errors.add("A DRAFT strategy must not carry owner approval")
            }
            else -> Unit
        }
        return errors
    }

    /** Prerequisites for promotion (strict; no implicit approval). */
    fun canPromote(
        strategy: StrategyDefinition,
        ownerApproval: OwnerApproval?,
        rollbackVersionId: String?,
    ): List<String> {
        val errors = ArrayList<String>()
        if (strategy.version.isBlank()) errors.add("Promotion requires a non-blank version")
        val kinds = strategy.testReports.map { it.kind.uppercase() }.toSet()
        PROMOTION_EVIDENCE_KINDS.forEach { required ->
            if (required !in kinds) errors.add("Promotion requires a $required test report")
        }
        if (strategy.testReports.any { it.reportId.isBlank() || it.summary.isBlank() }) {
            errors.add("Every test report reference needs an id and summary")
        }
        val risk = strategy.riskValidation
        when {
            risk == null -> errors.add("Promotion requires a risk validation record")
            !risk.passed -> errors.add("Promotion requires a passing risk validation")
            risk.policyVersion.isBlank() || risk.checkedAtEpochMs <= 0 -> errors.add("Risk validation record is incomplete")
        }
        when {
            ownerApproval == null -> errors.add("Promotion requires explicit owner approval")
            ownerApproval.approverId.isBlank() -> errors.add("Owner approval requires an approver id")
            ownerApproval.reference.isBlank() -> errors.add("Owner approval requires a reference")
            ownerApproval.approvedAtEpochMs <= 0 -> errors.add("Owner approval requires a timestamp")
        }
        val rollback = rollbackVersionId ?: strategy.rollbackVersionId
        if (rollback.isNullOrBlank()) errors.add("Promotion requires rollback capability (rollbackVersionId)")
        return errors
    }

    private fun validateRule(expr: RuleExpr, label: String, errors: MutableList<String>) {
        if (RuleIntrospection.maxDepth(expr) > MAX_EXPRESSION_DEPTH) {
            errors.add("$label exceeds the maximum expression depth of $MAX_EXPRESSION_DEPTH")
        }
        if (RuleIntrospection.conditionCount(expr) == 0) {
            errors.add("$label must contain at least one condition")
        }
        fun visit(current: RuleExpr) {
            when (current) {
                is RuleExpr.Condition -> {
                    if (current.operator.isBinary && current.right == null) {
                        errors.add("$label: binary operator ${current.operator} requires a right operand")
                    }
                    if (current.operator.isUnary && current.right != null) {
                        errors.add("$label: unary operator ${current.operator} must not have a right operand")
                    }
                    listOfNotNull(current.left, current.right).forEach { op ->
                        when (op) {
                            is Operand.IndicatorValue -> {
                                if (op.offset < 0) errors.add("$label: negative offset ${op.offset} is not allowed (no lookahead)")
                                if (op.indicatorId.isBlank()) errors.add("$label: indicator id must not be blank")
                                if (op.outputKey.isBlank()) errors.add("$label: output key must not be blank")
                                val indicator = IndicatorRegistry.get(op.indicatorId)
                                if (indicator == null) {
                                    errors.add("$label: unknown indicator '${op.indicatorId}'")
                                } else if (indicator.metadata.outputs.none { it.key == op.outputKey }) {
                                    errors.add("$label: indicator '${op.indicatorId}' has no output '${op.outputKey}'")
                                }
                                op.params.forEach { (key, value) ->
                                    if (key.isBlank()) errors.add("$label: indicator parameter key must not be blank")
                                    if (!value.isFinite()) errors.add("$label: indicator parameter '$key' is not finite")
                                }
                            }
                            is Operand.Constant -> if (!op.value.isFinite()) errors.add("$label: constant operand must be finite")
                            else -> Unit
                        }
                    }
                }
                is RuleExpr.And -> {
                    if (current.expressions.isEmpty()) errors.add("$label: AND group must not be empty")
                    current.expressions.forEach(::visit)
                }
                is RuleExpr.Or -> {
                    if (current.expressions.isEmpty()) errors.add("$label: OR group must not be empty")
                    current.expressions.forEach(::visit)
                }
                is RuleExpr.Not -> visit(current.expression)
            }
        }
        visit(expr)
    }
}
