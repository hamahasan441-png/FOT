package com.fot.core.strategy.model

import com.fot.core.indicators.factor.FactorField
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.strategy.dsl.RuleExpr
import kotlinx.serialization.Serializable

/** Strategy families requested by the FOT P2.1 specification. */
@Serializable
enum class StrategyCategory(val label: String) {
    TREND_FOLLOWING("Trend following"),
    MEAN_REVERSION("Mean reversion"),
    MOMENTUM("Momentum"),
    BREAKOUT_RANGE("Breakout and range"),
    MARKET_STRUCTURE("Market structure"),
    ICT_SMC("ICT / SMC"),
    STATISTICAL("Statistical and quantitative"),
}

/**
 * Strict strategy lifecycle. Forward progression is linear; rejection and archiving are
 * terminal-ish states. Promotion requires evidence, version, test reports, risk validation,
 * explicit owner approval and a rollback reference (enforced by StrategyLifecycleController).
 */
@Serializable
enum class StrategyLifecycle {
    DRAFT,
    CANDIDATE,
    BACKTEST,
    WALK_FORWARD,
    OUT_OF_SAMPLE,
    PAPER_FORWARD_TEST,
    HUMAN_APPROVAL,
    PROMOTED,
    REJECTED,
    ARCHIVED,
}

/** Market data a strategy declares as required. Anything beyond OHLC needs a real feed. */
@Serializable
enum class MarketDataNeed {
    OHLC,
    VOLUME,
    BID_ASK,
    TICK,
    ORDER_BOOK,
    BENCHMARK_SERIES,
    TRADED_VALUE,
    BUY_VOLUME,
    FUNDING,
    OPEN_INTEREST,
    LONG_SHORT,
    TOP_LONG_SHORT,
    /** The bars of another market over the same time. */
    OTHER_MARKET;

    private val fields: Set<FactorField> get() = when (this) {
        VOLUME -> setOf(FactorField.VOLUME)
        TRADED_VALUE -> setOf(FactorField.VWAP)
        BUY_VOLUME -> setOf(FactorField.BOUGHT)
        FUNDING -> setOf(FactorField.FUNDING)
        OPEN_INTEREST -> setOf(FactorField.OPEN_INTEREST)
        LONG_SHORT -> setOf(FactorField.LONG_SHORT)
        TOP_LONG_SHORT -> setOf(FactorField.TOP_LONG_SHORT)
        OTHER_MARKET -> FactorField.entries.filterTo(LinkedHashSet()) { it.ofOther }
        else -> emptySet()
    }

    companion object {
        /** What a strategy must declare when its formulas read [fields]. */
        fun of(fields: Set<FactorField>): Set<MarketDataNeed> = entries.filterTo(LinkedHashSet()) { need -> need.fields.any { it in fields } }

        /** What a formula must be able to read when a strategy declares [needs]. */
        fun fields(needs: Set<MarketDataNeed>): Set<FactorField> = needs.flatMapTo(LinkedHashSet()) { it.fields }
    }
}

@Serializable
sealed interface StopRule {
@Serializable
    data class AtrMultiple(val multiplier: Double, val atrPeriod: Int = 14) : StopRule
@Serializable
    data class Percent(val percent: Double) : StopRule

    /**
     * Behind the lowest low (for a short trade the highest high) of the last [bars] closed bars, and [padding] times the
     * ATR further. [scale] stretches the distance from the close of the signal bar. The stop is never nearer than [nearest] times the ATR,
     * because a stop inside the usual noise would make the position too large.
     */
@Serializable
    data class Structure(val bars: Int, val padding: Double = 0.25, val scale: Double = 1.0, val nearest: Double = 0.5, val atrPeriod: Int = 14) : StopRule
}

@Serializable
sealed interface TargetRule {
@Serializable
    data class RiskReward(val multiple: Double) : TargetRule
@Serializable
    data class AtrMultiple(val multiplier: Double, val atrPeriod: Int = 14) : TargetRule
@Serializable
    data class Percent(val percent: Double) : TargetRule
}

@Serializable
data class RiskRequirements(
    val maxRiskPerTradePercent: Double = 0.5,
    val maxOpenPositions: Int = 1,
    val maxDailyLossPercent: Double = 2.0,
    val minRiskReward: Double = 1.5,
)

@Serializable
data class ParameterSpec(
    val key: String,
    val label: String,
    val defaultValue: Double,
    val min: Double,
    val max: Double,
    val step: Double = 1.0,
    val integerOnly: Boolean = true,
)

@Serializable
data class IndicatorDependency(
    val indicatorId: String,
    val outputKeys: List<String>,
    val params: Map<String, Double> = emptyMap(),
)

/** A regime filter is an additional rule expression AND-ed with entry signals during evaluation. */
@Serializable
data class RegimeFilter(
    val id: String,
    val description: String,
    val rule: RuleExpr,
)

/** Reference to a stored test report. All reports produced in this phase are synthetic research only. */
@Serializable
data class TestReportRef(
    val reportId: String,
    val kind: String,
    val generatedAtEpochMs: Long,
    val summary: String,
    val syntheticOnly: Boolean = true,
)

@Serializable
data class RiskValidationRecord(
    val passed: Boolean,
    val policyVersion: String,
    val checkedAtEpochMs: Long,
    val notes: String,
)

/** Explicit human owner approval; approval cannot be inferred from tests. */
@Serializable
data class OwnerApproval(
    val approverId: String,
    val approvedAtEpochMs: Long,
    val reference: String,
)

/**
 * Complete, immutable strategy definition. Editing a PROMOTED strategy is forbidden:
 * [StrategyLifecycleController.forkVersion] creates a new DRAFT version instead.
 *
 * `shortEntryRules` is optional; when null the strategy is long-only. When present, the
 * backtester can open short positions and uses `shortExitRules` / `shortInvalidationRules`
 * when provided, otherwise the long exit/invalidation rules.
 */
@Serializable
data class StrategyDefinition(
    val id: String,
    val name: String,
    val description: String,
    val version: String,
    val category: StrategyCategory,
    val lifecycle: StrategyLifecycle = StrategyLifecycle.DRAFT,
    val supportedAssetClasses: Set<AssetClass>,
    val supportedTimeframes: Set<Timeframe>,
    val requiredMarketData: Set<MarketDataNeed>,
    val indicatorDependencies: List<IndicatorDependency>,
    val entryRules: RuleExpr,
    val exitRules: RuleExpr,
    val invalidationRules: RuleExpr? = null,
    val shortEntryRules: RuleExpr? = null,
    val shortExitRules: RuleExpr? = null,
    val shortInvalidationRules: RuleExpr? = null,
    val stopRule: StopRule,
    val targetRule: TargetRule,
    val riskRequirements: RiskRequirements,
    val parameters: List<ParameterSpec> = emptyList(),
    val regimeAssumptions: List<String>,
    val regimeFilters: List<RegimeFilter> = emptyList(),
    val knownWeaknesses: List<String>,
    val createdAtEpochMs: Long,
    val parentVersionId: String? = null,
    val rollbackVersionId: String? = null,
    val testReports: List<TestReportRef> = emptyList(),
    val riskValidation: RiskValidationRecord? = null,
    val ownerApproval: OwnerApproval? = null,
    val notes: String = "",
    val syntheticResearchOnly: Boolean = true,
) {
    /** A promoted definition is a frozen snapshot; this flag documents that invariant. */
    val isPromoted: Boolean get() = lifecycle == StrategyLifecycle.PROMOTED
}
