package com.fot.core.strategy.builder

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.model.IndicatorDependency
import com.fot.core.strategy.model.MarketDataNeed
import com.fot.core.strategy.model.ParameterSpec
import com.fot.core.strategy.model.RegimeFilter
import com.fot.core.strategy.model.RiskRequirements
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyCategory
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.StrategyLifecycle
import com.fot.core.strategy.model.TargetRule

sealed interface BuildResult {
    data class Success(val strategy: StrategyDefinition) : BuildResult
    data class Invalid(val errors: List<String>) : BuildResult
}

/**
 * Safe, typed strategy builder. It composes a validated internal representation (rule trees,
 * stop/target rules, risk constraints, metadata); it never accepts or executes code strings.
 */
class StrategyBuilder private constructor(
    private val id: String,
    private val name: String,
    private val category: StrategyCategory,
) {
    private var description: String = ""
    private var version: String = "1.0.0"
    private val supportedAssetClasses = LinkedHashSet<AssetClass>()
    private val supportedTimeframes = LinkedHashSet<Timeframe>()
    private val requiredMarketData = linkedSetOf(MarketDataNeed.OHLC)
    private val indicatorDependencies = ArrayList<IndicatorDependency>()
    private val parameters = ArrayList<ParameterSpec>()
    private val regimeAssumptions = ArrayList<String>()
    private val regimeFilters = ArrayList<RegimeFilter>()
    private val knownWeaknesses = ArrayList<String>()

    private var entryRules: RuleExpr? = null
    private var exitRules: RuleExpr? = null
    private var invalidationRules: RuleExpr? = null
    private var shortEntryRules: RuleExpr? = null
    private var shortExitRules: RuleExpr? = null
    private var shortInvalidationRules: RuleExpr? = null
    private var stopRule: StopRule? = null
    private var targetRule: TargetRule? = null
    private var riskRequirements: RiskRequirements = RiskRequirements()
    private var parentVersionId: String? = null
    private var rollbackVersionId: String? = null
    private var notes: String = ""
    private var createdAtEpochMs: Long? = null
    private var lifecycle: StrategyLifecycle = StrategyLifecycle.DRAFT

    fun description(text: String) = apply { description = text }
    fun version(value: String) = apply { version = value }
    fun assetClasses(vararg classes: AssetClass) = apply { supportedAssetClasses.addAll(classes) }
    fun assetClasses(classes: Set<AssetClass>) = apply { supportedAssetClasses.addAll(classes) }
    fun timeframes(vararg values: Timeframe) = apply { supportedTimeframes.addAll(values) }
    fun timeframeFilter(values: Set<Timeframe>) = apply { supportedTimeframes.addAll(values) }
    fun marketData(vararg needs: MarketDataNeed) = apply { requiredMarketData.addAll(needs) }

    fun indicator(dependency: IndicatorDependency) = apply {
        val duplicate = indicatorDependencies.any {
            it.indicatorId == dependency.indicatorId && it.params == dependency.params
        }
        if (!duplicate) indicatorDependencies.add(dependency)
    }

    fun indicator(indicatorId: String, outputKeys: List<String>, params: Map<String, Double> = emptyMap()) =
        indicator(IndicatorDependency(indicatorId, outputKeys, params))

    fun parameter(spec: ParameterSpec) = apply { parameters.add(spec) }

    fun entry(expr: RuleExpr) = apply { entryRules = expr }
    fun exit(expr: RuleExpr) = apply { exitRules = expr }
    fun invalidation(expr: RuleExpr) = apply { invalidationRules = expr }
    fun shortEntry(expr: RuleExpr) = apply { shortEntryRules = expr }
    fun shortExit(expr: RuleExpr) = apply { shortExitRules = expr }
    fun shortInvalidation(expr: RuleExpr) = apply { shortInvalidationRules = expr }

    fun stop(rule: StopRule) = apply { stopRule = rule }
    fun target(rule: TargetRule) = apply { targetRule = rule }
    fun risk(requirements: RiskRequirements) = apply { riskRequirements = requirements }
    fun regimeFilter(id: String, description: String, rule: RuleExpr) = apply {
        regimeFilters.add(RegimeFilter(id, description, rule))
    }
    fun regimeAssumption(text: String) = apply { regimeAssumptions.add(text) }
    fun weakness(text: String) = apply { knownWeaknesses.add(text) }
    fun note(text: String) = apply { notes = text }
    fun parentVersion(value: String?) = apply { parentVersionId = value }
    fun rollbackVersion(value: String?) = apply { rollbackVersionId = value }
    fun createdAt(epochMs: Long) = apply { createdAtEpochMs = epochMs }
    fun lifecycle(state: StrategyLifecycle) = apply { lifecycle = state }

    /**
     * Builds and validates the definition. When required fields are missing, returns
     * [BuildResult.Invalid] with all problems found instead of throwing.
     */
    fun build(nowEpochMs: Long = System.currentTimeMillis()): BuildResult {
        val missing = ArrayList<String>()
        if (id.isBlank()) missing.add("Strategy id is required")
        if (name.isBlank()) missing.add("Strategy name is required")
        if (description.isBlank()) missing.add("Strategy description is required")
        val entry = entryRules
        if (entry == null) missing.add("entry rules are required")
        val exit = exitRules
        if (exit == null) missing.add("exit rules are required")
        val stop = stopRule
        if (stop == null) missing.add("stop-loss rule is required")
        val target = targetRule
        if (target == null) missing.add("target rule is required")
        if (missing.isNotEmpty()) return BuildResult.Invalid(missing)
        if (entry == null || exit == null || stop == null || target == null) {
            return BuildResult.Invalid(missing)
        }
        val definition = StrategyDefinition(
            id = id,
            name = name,
            description = description,
            version = version,
            category = category,
            lifecycle = lifecycle,
            supportedAssetClasses = supportedAssetClasses.toSet(),
            supportedTimeframes = supportedTimeframes.toSet(),
            requiredMarketData = requiredMarketData.toSet(),
            indicatorDependencies = indicatorDependencies.toList(),
            entryRules = entry,
            exitRules = exit,
            invalidationRules = invalidationRules,
            shortEntryRules = shortEntryRules,
            shortExitRules = shortExitRules,
            shortInvalidationRules = shortInvalidationRules,
            stopRule = stop,
            targetRule = target,
            riskRequirements = riskRequirements,
            parameters = parameters.toList(),
            regimeAssumptions = regimeAssumptions.toList(),
            regimeFilters = regimeFilters.toList(),
            knownWeaknesses = knownWeaknesses.toList(),
            createdAtEpochMs = createdAtEpochMs ?: nowEpochMs,
            parentVersionId = parentVersionId,
            rollbackVersionId = rollbackVersionId,
            notes = notes,
        )
        val errors = StrategyValidator.validate(definition)
        return if (errors.isEmpty()) BuildResult.Success(definition) else BuildResult.Invalid(errors)
    }

    companion object {
        fun create(id: String, name: String, category: StrategyCategory): StrategyBuilder =
            StrategyBuilder(id, name, category)

        /** Copies an existing definition into a new builder (new edits are validated again). */
        fun from(source: StrategyDefinition): StrategyBuilder {
            val builder = StrategyBuilder(source.id, source.name, source.category)
            builder.description = source.description
            builder.version = source.version
            builder.supportedAssetClasses.addAll(source.supportedAssetClasses)
            builder.supportedTimeframes.addAll(source.supportedTimeframes)
            builder.requiredMarketData.clear()
            builder.requiredMarketData.addAll(source.requiredMarketData)
            builder.indicatorDependencies.addAll(source.indicatorDependencies)
            builder.parameters.addAll(source.parameters)
            builder.regimeAssumptions.addAll(source.regimeAssumptions)
            builder.regimeFilters.addAll(source.regimeFilters)
            builder.knownWeaknesses.addAll(source.knownWeaknesses)
            builder.entryRules = source.entryRules
            builder.exitRules = source.exitRules
            builder.invalidationRules = source.invalidationRules
            builder.shortEntryRules = source.shortEntryRules
            builder.shortExitRules = source.shortExitRules
            builder.shortInvalidationRules = source.shortInvalidationRules
            builder.stopRule = source.stopRule
            builder.targetRule = source.targetRule
            builder.riskRequirements = source.riskRequirements
            builder.parentVersionId = source.parentVersionId
            builder.rollbackVersionId = source.rollbackVersionId
            builder.notes = source.notes
            builder.createdAtEpochMs = source.createdAtEpochMs
            builder.lifecycle = source.lifecycle
            return builder
        }
    }
}
