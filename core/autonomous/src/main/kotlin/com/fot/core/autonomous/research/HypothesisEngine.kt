package com.fot.core.autonomous.research

import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.autonomous.execution.DslSignalModel
import com.fot.core.autonomous.execution.LookAheadViolation
import com.fot.core.autonomous.execution.PointInTimeGuard
import com.fot.core.autonomous.execution.SignalModel
import com.fot.core.autonomous.execution.BacktestLabExporter
import com.fot.core.autonomous.execution.BacktestLabReport
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.MetricsCalculator
import com.fot.core.autonomous.execution.MetricsSnapshot
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.RegimeClassifier
import com.fot.core.autonomous.execution.SharedExecutionResult
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.execution.WalkForwardConfig
import com.fot.core.autonomous.execution.WalkForwardOptimizationReport
import com.fot.core.autonomous.execution.WalkForwardOptimizationRequest
import com.fot.core.autonomous.execution.WalkForwardOptimizer
import com.fot.core.autonomous.execution.WalkForwardVariant
import com.fot.core.autonomous.execution.WalkForwardVerdict
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.strategy.builder.BuildResult
import com.fot.core.strategy.builder.StrategyBuilder
import com.fot.core.strategy.catalog.StrategyCatalog
import com.fot.core.strategy.dsl.Operand
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.dsl.RuleOperator
import com.fot.core.strategy.model.IndicatorDependency
import com.fot.core.strategy.model.MarketDataNeed
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyCategory
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.StrategyLifecycle
import com.fot.core.strategy.model.TargetRule
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs

@Serializable
enum class HypothesisVerdict { ACCEPTED, REJECTED, INCONCLUSIVE }

/** Immutable research question definition. Only results are stored separately. */
@Serializable
data class Hypothesis(
    val id: String,
    val templateId: String,
    val researchQuestion: String,
    val proposedExplanation: String,
    val expectedMeasurableEffect: String,
    val requiredDatasets: List<String>,
    val strategyConfigurations: List<String>,
    val templateConfigurations: List<String>,
    val baselineComparison: String,
    val testingMethodology: String,
    val acceptanceCriteria: List<String>,
    val rejectionCriteria: List<String>,
    val limitations: List<String>,
    val reproducibleExperimentRef: String,
    val plannedExperimentId: String,
    val dataFeasibility: String,
    val missingDataRequirements: List<String>,
    val createdAtEpochMs: Long,
    val frozenBeforeValidation: Boolean = true,
    val syntheticResearchOnly: Boolean = true,
)

enum class EvaluationKind {
    FILTER_COMPARISON, STOP_MODEL_COMPARISON, POSITION_MANAGEMENT_COMPARISON,
    TEMPLATE_REGIME_COMPARISON, TIMEFRAME_COMPARISON, WFO_STRATEGY_COMPARISON, LOSS_REGIME_DIAGNOSTIC,
}

data class HypothesisTemplate(
    val templateId: String,
    val question: String,
    val explanation: String,
    val expectedEffect: String,
    val requiredDatasets: List<String>,
    val strategyConfigurations: List<String>,
    val templateConfigurations: List<String>,
    val baselineComparison: String,
    val methodology: String,
    val acceptanceCriteria: List<String>,
    val rejectionCriteria: List<String>,
    val limitations: List<String>,
    val kind: EvaluationKind,
    val filterKey: String = "",
    val targetRegime: String = "",
    val minPrimaryTrades: Int = 3,
)

object HypothesisTemplates {
    private val sharedLimitations = listOf(
        "Synthetic deterministic OHLC data only; no live market-data, broker, macro or order-flow provider is configured.",
        "Single synthetic dataset, small sample; no statistical significance test or multiple-testing correction is claimed.",
        "ICT/SMC concepts are represented by transparent indicator proxies because the strategy DSL cannot express discretionary pattern judgement.",
    )

    val all: List<HypothesisTemplate> = listOf(
        HypothesisTemplate(
            templateId = "sweep_displacement_quality",
            question = "Does a liquidity-sweep proxy followed by displacement confirmation improve setup quality?",
            explanation = "A reclaim after a range-edge sweep (proxied by a close crossing above the Donchian midline with price above EMA20 and RSI > 50) may filter weak pullbacks. Displacement is proxied by ADX > 18 and RSI > 50.",
            expectedEffect = "Higher expectancy in R and profit factor than the unfiltered EMA20 reclaim baseline, without a materially worse drawdown.",
            requiredDatasets = listOf("Synthetic OHLCV primary series with at least 240 bars", "Causal regime labels from the shared ADX/EMA classifier"),
            strategyConfigurations = listOf("Baseline: research.base.trend_pullback v1.0.0 (EMA20 reclaim with EMA20 > EMA50 and close > EMA50)", "Candidate: research.candidate.sweep_displacement v1.1.0-candidate (baseline + Donchian(10) midline reclaim, RSI(14) > 50, ADX(14) > 18)"),
            templateConfigurations = listOf("builtin.ict_pro (chart context for sweep/displacement display)", "builtin.quant_flow (baseline quantitative chart context)"),
            baselineComparison = "Same baseline strategy and dataset with the sweep/displacement proxy filter removed.",
            methodology = "1) Full-period Backtest Lab runs for baseline and candidate with identical costs. 2) Walk-forward (train 70% / validation 30% of in-sample block, frozen candidate validation gate, isolated test window) for both. 3) Compare full-period expectancy and out-of-sample test metrics.",
            acceptanceCriteria = listOf(
                "Candidate has at least 3 closed full-period trades.",
                "Candidate expectancy R is at least 0.05 higher than baseline.",
                "Candidate profit factor is at least 1.0 and not lower than baseline.",
                "Candidate max drawdown is not more than 5 percentage points worse than baseline.",
                "Walk-forward candidate OOS has at least 2 test trades and positive expectancy R.",
            ),
            rejectionCriteria = listOf(
                "Candidate has no closed trades on the full period.",
                "Candidate expectancy R is more than 0.05 below baseline.",
                "Walk-forward candidate OOS expectancy R is negative with at least 2 test trades.",
            ),
            limitations = sharedLimitations,
            kind = EvaluationKind.FILTER_COMPARISON,
            filterKey = "SWEEP_DISPLACEMENT",
        ),
        HypothesisTemplate(
            templateId = "fvg_confirmation_false_entries",
            question = "Does an FVG-style confirmation proxy reduce false entries?",
            explanation = "Requiring positive short-term displacement (ROC(5) > 0) and RSI(14) > 52 after the EMA20 cross may avoid entries where momentum has already failed. Exact fair-value-gap detection is not expressible in the bounded DSL, so a momentum-confirmation proxy is used.",
            expectedEffect = "Lower loss rate and equal or higher expectancy R than the unfiltered baseline.",
            requiredDatasets = listOf("Synthetic OHLCV primary series with at least 240 bars", "Causal regime labels"),
            strategyConfigurations = listOf("Baseline: research.base.trend_pullback v1.0.0", "Candidate: research.candidate.fvg_confirmation v1.1.0-candidate (baseline + ROC(5) > 0 and RSI(14) > 52)"),
            templateConfigurations = listOf("builtin.ict_pro (FVG / SMC evidence layers)", "builtin.clean_price_action (baseline chart context)"),
            baselineComparison = "Same baseline strategy and dataset without the momentum-confirmation filter.",
            methodology = "Full-period Backtest Lab comparison of loss rate and expectancy R, followed by walk-forward with an isolated test slice for candidate and baseline.",
            acceptanceCriteria = listOf(
                "Candidate has at least 3 closed full-period trades.",
                "Candidate loss rate is at least 2 percentage points lower than baseline.",
                "Candidate expectancy R is not lower than baseline.",
                "Candidate max drawdown is not more than 5 percentage points worse than baseline.",
                "Walk-forward candidate OOS has at least 2 test trades and positive expectancy R.",
            ),
            rejectionCriteria = listOf(
                "Candidate has no closed trades on the full period.",
                "Candidate loss rate is at least 5 percentage points higher than baseline while expectancy R is also lower.",
                "Walk-forward candidate OOS expectancy R is negative with at least 2 test trades.",
            ),
            limitations = sharedLimitations + "The FVG filter is a momentum/ROC proxy, not an actual three-candle gap test.",
            kind = EvaluationKind.FILTER_COMPARISON,
            filterKey = "FVG_CONFIRM",
        ),
        HypothesisTemplate(
            templateId = "ema_alignment_trending_regime",
            question = "Does multi-EMA alignment improve the strategy in trending regimes?",
            explanation = "Stacked EMA alignment (EMA20 > EMA50 > EMA100) with ADX(14) > 22 may keep the strategy on the dominant side of a trend and avoid low-quality crosses.",
            expectedEffect = "Higher expectancy R and profit factor than the baseline in trending conditions.",
            requiredDatasets = listOf("Synthetic OHLCV primary series with at least 240 bars", "Causal regime labels to inspect TRENDING_UP and TRENDING_DOWN segments"),
            strategyConfigurations = listOf("Baseline: research.base.trend_pullback v1.0.0", "Candidate: research.candidate.ema_alignment v1.1.0-candidate (baseline + EMA20 > EMA50 > EMA100 and ADX(14) > 22)"),
            templateConfigurations = listOf("builtin.quant_flow", "builtin.multi_timeframe"),
            baselineComparison = "Same baseline strategy without the stacked EMA alignment and ADX strength filter.",
            methodology = "Full-period Backtest Lab comparison, regime-segmented metrics, and walk-forward with frozen validation and isolated test window for both variants.",
            acceptanceCriteria = listOf(
                "Candidate has at least 3 closed full-period trades.",
                "Candidate expectancy R is at least 0.03 higher than baseline.",
                "Candidate profit factor is at least baseline profit factor.",
                "Candidate max drawdown is not more than 5 percentage points worse than baseline.",
                "Walk-forward candidate OOS has at least 2 test trades and positive expectancy R.",
            ),
            rejectionCriteria = listOf(
                "Candidate has no closed trades on the full period.",
                "Candidate expectancy R is more than 0.03 below baseline.",
                "Walk-forward candidate OOS expectancy R is negative with at least 2 test trades.",
            ),
            limitations = sharedLimitations,
            kind = EvaluationKind.FILTER_COMPARISON,
            filterKey = "EMA_ALIGNMENT",
        ),
        HypothesisTemplate(
            templateId = "timeframe_performance_differences",
            question = "Does the same strategy perform differently on 5m, 15m, 1H and 4H timeframes?",
            explanation = "EMA-reclaim behaviour depends on noise-to-trend ratio, so expectancy and trade frequency should differ across timeframes on the same synthetic instrument.",
            expectedEffect = "Material spread (>= 0.10 R) in expectancy across timeframes, with different best and worst timeframes.",
            requiredDatasets = listOf("Synthetic OHLCV series for 5m, 15m, 1H and 4H on the same symbol", "Causal regime labels per timeframe"),
            strategyConfigurations = listOf("One strategy: research.base.trend_pullback v1.0.0 across 5m, 15m, 1H, 4H"),
            templateConfigurations = listOf("builtin.multi_timeframe"),
            baselineComparison = "The 1H timeframe acts as the reference; each other timeframe is compared to it and to the cross-timeframe range.",
            methodology = "Backtest Lab run per timeframe with identical costs and initial equity, range analysis of expectancy R across timeframes, plus a walk-forward on the primary timeframe for out-of-sample context.",
            acceptanceCriteria = listOf(
                "All four requested timeframes have a series and at least 2 closed trades.",
                "Expectancy R range across the four timeframes is at least 0.10 R.",
                "The best and worst expectancy timeframes are different.",
                "Walk-forward on the primary timeframe has at least 2 OOS test trades and positive expectancy R.",
            ),
            rejectionCriteria = listOf(
                "Fewer than two timeframes have at least 2 closed trades.",
                "All four timeframes have at least 2 closed trades and the expectancy R range is below 0.05 R.",
            ),
            limitations = sharedLimitations + "Each timeframe is generated independently by the deterministic synthetic provider; cross-timeframe price coherence is limited.",
            kind = EvaluationKind.TIMEFRAME_COMPARISON,
        ),
        HypothesisTemplate(
            templateId = "volatility_filter_drawdown",
            question = "Does a volatility filter reduce drawdown?",
            explanation = "Blocking entries when the volatility percentile is above 80 may avoid unstable expansion phases and reduce maximum drawdown.",
            expectedEffect = "Lower maximum drawdown than baseline with at most a small loss of net profit.",
            requiredDatasets = listOf("Synthetic OHLCV primary series with at least 240 bars (volatility_percentile needs ~30 bars warm-up with period=10, lookback=20)"),
            strategyConfigurations = listOf("Baseline: research.base.trend_pullback v1.0.0", "Candidate: research.candidate.volatility_filter v1.1.0-candidate (baseline + volatility_percentile(10,20,252) < 80)"),
            templateConfigurations = listOf("builtin.quant_flow", "builtin.ai_intelligence"),
            baselineComparison = "Same baseline strategy without the volatility percentile filter.",
            methodology = "Full-period Backtest Lab drawdown comparison plus walk-forward isolated OOS evaluation for baseline and candidate.",
            acceptanceCriteria = listOf(
                "Candidate has at least 3 closed full-period trades.",
                "Candidate max drawdown is at least 0.5 percentage points lower than baseline.",
                "Candidate net profit is at least 90% of baseline net profit.",
                "Candidate expectancy R is not lower than baseline.",
                "Walk-forward candidate OOS has at least 2 test trades and positive expectancy R.",
            ),
            rejectionCriteria = listOf(
                "Candidate has no closed trades on the full period.",
                "Candidate max drawdown is not lower than baseline while both have at least 3 closed trades.",
                "Walk-forward candidate OOS expectancy R is negative with at least 2 test trades.",
            ),
            limitations = sharedLimitations + "Volatility percentile is computed from synthetic return history; it is not a volatility forecast.",
            kind = EvaluationKind.FILTER_COMPARISON,
            filterKey = "VOLATILITY_FILTER",
        ),
        HypothesisTemplate(
            templateId = "stop_loss_model_expectancy",
            question = "Does a wider ATR stop-loss model improve expectancy?",
            explanation = "A wider ATR(14) x 2.5 stop may survive normal noise better than ATR(14) x 1.5 while keeping the same 2.0R target rule.",
            expectedEffect = "Higher expectancy R and profit factor than the tighter stop baseline.",
            requiredDatasets = listOf("Synthetic OHLCV primary series with at least 240 bars"),
            strategyConfigurations = listOf("Baseline: research.base.trend_pullback v1.0.0 with StopRule.AtrMultiple(1.5, 14)", "Candidate: research.candidate.stop_atr25 v1.1.0-candidate with StopRule.AtrMultiple(2.5, 14) and identical entries/exits/target"),
            templateConfigurations = listOf("builtin.quant_flow"),
            baselineComparison = "Same entries, exits, target and costs; only the ATR stop multiple changes from 1.5 to 2.5.",
            methodology = "Controlled Backtest Lab stop-model comparison plus walk-forward isolated OOS evaluation. Position risk is held at the strategy risk percentage per trade, so quantity shrinks as the stop widens.",
            acceptanceCriteria = listOf(
                "Candidate has at least 3 closed full-period trades.",
                "Candidate expectancy R is at least 0.02 higher than baseline.",
                "Candidate profit factor is at least baseline profit factor.",
                "Candidate max drawdown is not more than 3 percentage points worse than baseline.",
                "Walk-forward candidate OOS has at least 2 test trades and positive expectancy R.",
            ),
            rejectionCriteria = listOf(
                "Candidate has no closed trades on the full period.",
                "Candidate expectancy R is more than 0.02 below baseline.",
                "Walk-forward candidate OOS expectancy R is negative with at least 2 test trades.",
            ),
            limitations = sharedLimitations + "Wider stops reduce position size under fixed fractional risk; R multiples remain comparable but currency PnL is not.",
            kind = EvaluationKind.STOP_MODEL_COMPARISON,
        ),
        HypothesisTemplate(
            templateId = "position_management_expectancy",
            question = "Does structured trade management (partial exit, breakeven, ATR trailing, time exit) improve expectancy?",
            explanation = "Taking half off at 1R, moving to breakeven, trailing with ATR(14) x 2.5 and exiting after 40 bars may lock gains and cut prolonged adverse trades.",
            expectedEffect = "Higher expectancy R and no worse drawdown than the unmanaged baseline.",
            requiredDatasets = listOf("Synthetic OHLCV primary series with at least 240 bars and ATR(14) history"),
            strategyConfigurations = listOf("Baseline: research.base.trend_pullback v1.0.0 with default exit management", "Candidate: same strategy with PositionManagement(breakevenAtR=1.0, partialExitAtR=1.0, partialExitFraction=0.5, trailingStopAtrMultiple=2.5, maxBarsInTrade=40)"),
            templateConfigurations = listOf("builtin.quant_flow", "builtin.ai_intelligence"),
            baselineComparison = "Same entry, exit, stop and target rules; only PositionManagement differs.",
            methodology = "Controlled Backtest Lab execution-kernel comparison (partial exits, breakeven and trailing stop are simulated on OHLC bars with stop-first ambiguity handling) plus walk-forward isolated OOS evaluation.",
            acceptanceCriteria = listOf(
                "Candidate has at least 3 closed full-period trades.",
                "Candidate expectancy R is at least 0.02 higher than baseline.",
                "Candidate max drawdown is not more than 3 percentage points worse than baseline.",
                "Candidate net profit is positive.",
                "Walk-forward candidate OOS has at least 2 test trades and positive expectancy R.",
            ),
            rejectionCriteria = listOf(
                "Candidate has no closed trades on the full period.",
                "Candidate expectancy R is more than 0.02 below baseline.",
                "Walk-forward candidate OOS expectancy R is negative with at least 2 test trades.",
            ),
            limitations = sharedLimitations + "Intrabar sequencing of partial exit, breakeven and trailing stop uses OHLC assumptions; tick ordering is unavailable.",
            kind = EvaluationKind.POSITION_MANAGEMENT_COMPARISON,
        ),
        HypothesisTemplate(
            templateId = "ict_vs_quant_template_regime",
            question = "Does an ICT-labelled template/strategy outperform a Quant-labelled template/strategy in a specific regime?",
            explanation = "In the TRENDING_UP regime, the ICT/SMC-style sweep-FVG proxy strategy paired with builtin.ict_pro may produce better risk-adjusted results than the statistical risk-adjusted momentum strategy paired with builtin.quant_flow.",
            expectedEffect = "At least 0.05R higher regime-filtered expectancy and higher regime-filtered net PnL for the ICT pair in TRENDING_UP.",
            requiredDatasets = listOf("Synthetic OHLCV primary series on a timeframe supported by both catalog strategies (H1 or H4/M15/M30/D1)", "Causal regime labels; TRENDING_UP slice"),
            strategyConfigurations = listOf("Candidate: catalog smc.liquidity_sweep_fvg v1.1.0 with builtin.ict_pro", "Baseline: catalog stat.risk_adjusted_momentum v1.0.0 with builtin.quant_flow"),
            templateConfigurations = listOf("builtin.ict_pro", "builtin.quant_flow"),
            baselineComparison = "Catalog Quant strategy (stat.risk_adjusted_momentum) with builtin.quant_flow as baseline; catalog ICT proxy with builtin.ict_pro as candidate; both filtered to trades entered in TRENDING_UP.",
            methodology = "Full-period Backtest Lab runs for both strategies with identical costs; trades filtered by entryRegime == TRENDING_UP; walk-forward OOS test trades filtered to the same regime.",
            acceptanceCriteria = listOf(
                "Candidate has at least 3 closed TRENDING_UP trades on the full period.",
                "Baseline has at least 3 closed TRENDING_UP trades on the full period.",
                "Candidate TRENDING_UP expectancy R is at least 0.05 higher than baseline TRENDING_UP expectancy R.",
                "Candidate TRENDING_UP net PnL is higher than baseline TRENDING_UP net PnL.",
                "Walk-forward candidate OOS has at least 2 TRENDING_UP test trades with positive expectancy R.",
            ),
            rejectionCriteria = listOf(
                "Candidate has at least 3 TRENDING_UP trades and its regime-filtered expectancy R is more than 0.05 below baseline (when baseline also has at least 3).",
                "Walk-forward candidate OOS has at least 2 TRENDING_UP test trades and negative expectancy R.",
            ),
            limitations = sharedLimitations + "Chart templates configure visuals and workspace layout; they do not change execution logic. The comparison measures the strategy families associated with each template, not a causal effect of the template visuals.",
            kind = EvaluationKind.TEMPLATE_REGIME_COMPARISON,
            targetRegime = RegimeClassifier.TRENDING_UP,
        ),
        HypothesisTemplate(
            templateId = "structure_momentum_oos",
            question = "Does a combination of market structure and momentum improve out-of-sample results?",
            explanation = "Entering on a close above the highest high of the 20 bars before while EMA20 > EMA50, ADX(14) > 20 and ROC(40) > 0 combines a structural breakout proxy with trend momentum and may generalize better than a simple EMA reclaim.",
            expectedEffect = "Higher full-period expectancy R than baseline and positive, no-worse walk-forward OOS expectancy R.",
            requiredDatasets = listOf("Synthetic OHLCV primary series with at least 240 bars"),
            strategyConfigurations = listOf("Baseline: research.base.trend_pullback v1.0.0", "Candidate: research.candidate.structure_momentum v1.2.0-candidate (close above the highest high of the 20 bars before + EMA20 > EMA50 + ADX(14) > 20 + ROC(40) > 0)"),
            templateConfigurations = listOf("builtin.quant_flow", "builtin.multi_timeframe"),
            baselineComparison = "Simple EMA20 reclaim baseline with the same stop, target, risk and costs.",
            methodology = "Full-period Backtest Lab comparison then walk-forward optimization with risk-adjusted selection, frozen validation gate and isolated OOS test windows for both strategies.",
            acceptanceCriteria = listOf(
                "Candidate has at least 3 closed full-period trades.",
                "Candidate expectancy R is not lower than baseline.",
                "Walk-forward candidate OOS is research-supported with at least 2 test trades.",
                "Walk-forward candidate OOS expectancy R is above 0 and at least baseline OOS expectancy R.",
                "Walk-forward candidate OOS max drawdown is at most the configured 30% constraint.",
            ),
            rejectionCriteria = listOf(
                "Candidate has no closed trades on the full period.",
                "Walk-forward candidate OOS has at least 2 test trades and expectancy R <= 0.",
                "Walk-forward candidate OOS max drawdown exceeds the 30% constraint with at least 2 test trades.",
            ),
            limitations = sharedLimitations + "Donchian bands are a price-range proxy for break of structure, not swing-labelled BOS/CHoCH evidence.",
            kind = EvaluationKind.WFO_STRATEGY_COMPARISON,
        ),
        HypothesisTemplate(
            templateId = "filter_missed_opportunities",
            question = "Does a strict ADX trend filter create unnecessary missed opportunities?",
            explanation = "Raising the ADX threshold to 28 may remove valid early trend entries and reduce total profit even if average trade quality stays similar.",
            expectedEffect = "The stricter filter reduces trade count; it is useful only if expectancy does not fall and net profit is largely preserved.",
            requiredDatasets = listOf("Synthetic OHLCV primary series with at least 240 bars"),
            strategyConfigurations = listOf("Baseline: research.base.trend_pullback v1.0.0", "Candidate: research.candidate.adx28_filter v1.1.0-candidate (baseline + ADX(14) > 28)"),
            templateConfigurations = listOf("builtin.quant_flow"),
            baselineComparison = "Baseline without the ADX > 28 filter; missed trade delta is reported as baseline trades minus candidate trades.",
            methodology = "Full-period Backtest Lab trade-count and expectancy comparison plus walk-forward OOS metrics for both variants.",
            acceptanceCriteria = listOf(
                "Candidate has at least 2 closed full-period trades.",
                "Candidate expectancy R is not more than 0.02 below baseline.",
                "Candidate net profit is at least 95% of baseline net profit.",
                "Candidate max drawdown is not more than 2 percentage points worse than baseline.",
                "Walk-forward candidate OOS has at least 2 test trades and positive expectancy R.",
            ),
            rejectionCriteria = listOf(
                "Candidate trades fewer setups than baseline while baseline net profit and expectancy R are both higher (filter creates costly missed opportunities).",
                "Walk-forward candidate OOS expectancy R is negative with at least 2 test trades.",
            ),
            limitations = sharedLimitations + "Trade counts are not trade-matched one-to-one because removing entries changes later trade timing and exit opportunities.",
            kind = EvaluationKind.FILTER_COMPARISON,
            filterKey = "MISSED_OPPORTUNITY",
            minPrimaryTrades = 2,
        ),
        HypothesisTemplate(
            templateId = "largest_loss_market_conditions",
            question = "Which market conditions explain the largest losses?",
            explanation = "Losses may cluster in one causal regime (for example TRANSITION or RANGE) rather than being uniformly distributed across market conditions.",
            expectedEffect = "One regime accounts for a disproportionate share (>= 60%) of gross loss and has negative net PnL.",
            requiredDatasets = listOf("Synthetic OHLCV primary series with at least 240 bars", "Causal regime labels at trade entry"),
            strategyConfigurations = listOf("Analysed strategy: research.base.trend_pullback v1.0.0 (full-period Backtest Lab run)"),
            templateConfigurations = listOf("builtin.quant_flow"),
            baselineComparison = "Loss distribution is compared with the uniform-loss expectation (share proportional to trade count) and with other regimes.",
            methodology = "Full-period Backtest Lab run; losing trades grouped by entryRegime; share of gross loss and net PnL computed per regime. No candidate is promoted by this diagnostic.",
            acceptanceCriteria = listOf(
                "At least 3 losing trades exist in the full-period backtest.",
                "One entry regime accounts for at least 60% of total gross loss.",
                "The worst-loss regime has negative total net PnL.",
            ),
            rejectionCriteria = listOf(
                "At least 3 losing trades exist and no entry regime accounts for more than 40% of total gross loss.",
            ),
            limitations = sharedLimitations + "Regime labels come from a causal ADX/EMA rule; association between regime and loss is not proof of causation.",
            kind = EvaluationKind.LOSS_REGIME_DIAGNOSTIC,
        ),
    )

    fun byId(templateId: String): HypothesisTemplate? = all.firstOrNull { it.templateId == templateId }

    /** A question whose rule had to be repaired is asked anew. Answers to the earlier one do not count for it. */
    private val revisions = mapOf("structure_momentum_oos" to 2)
    private fun revision(templateId: String): String = "v${revisions[templateId] ?: 1}"

    fun toHypothesis(template: HypothesisTemplate, nowMs: Long): Hypothesis {
        val experimentId = plannedExperimentIdFor(template.templateId)
        return Hypothesis(
            id = "hyp-${template.templateId.replace('_', '-')}-${revision(template.templateId)}",
            templateId = template.templateId,
            researchQuestion = template.question,
            proposedExplanation = template.explanation,
            expectedMeasurableEffect = template.expectedEffect,
            requiredDatasets = template.requiredDatasets,
            strategyConfigurations = template.strategyConfigurations,
            templateConfigurations = template.templateConfigurations,
            baselineComparison = template.baselineComparison,
            testingMethodology = template.methodology,
            acceptanceCriteria = template.acceptanceCriteria,
            rejectionCriteria = template.rejectionCriteria,
            limitations = template.limitations,
            reproducibleExperimentRef = "exp://planned/${template.templateId}/${revision(template.templateId)}",
            plannedExperimentId = experimentId,
            dataFeasibility = "FEASIBLE_WITH_SYNTHETIC_OHLC_DATA",
            missingDataRequirements = listOf("Live market data NOT CONFIGURED (D13-03/D13-04 UNDECIDED)", "External AI provider NOT CONFIGURED", "Genuine order flow / macro provider NOT CONFIGURED"),
            createdAtEpochMs = nowMs,
        )
    }

    fun plannedExperimentIdFor(templateId: String): String = "exp-${templateId.replace('_', '-')}-${revision(templateId)}"
}

object ResearchStrategyFactory {
    const val BASE_TIME_MS: Long = 1_797_292_800_000L
    private val researchTimeframes = setOf(Timeframe.M5, Timeframe.M15, Timeframe.M30, Timeframe.H1, Timeframe.H4, Timeframe.D1)
    private val allAssets = setOf(AssetClass.FX, AssetClass.METAL, AssetClass.INDEX, AssetClass.CRYPTO)

    private fun ema(period: Int): Operand.IndicatorValue = Operand.IndicatorValue("ema", "ema", mapOf("period" to period.toDouble()))
    private fun adx(period: Int = 14): Operand.IndicatorValue = Operand.IndicatorValue("adx", "adx", mapOf("period" to period.toDouble()))
    private fun rsi(period: Int = 14): Operand.IndicatorValue = Operand.IndicatorValue("rsi", "rsi", mapOf("period" to period.toDouble()))
    private fun roc(period: Int): Operand.IndicatorValue = Operand.IndicatorValue("roc", "roc", mapOf("period" to period.toDouble()))
    private fun const(v: Double): Operand = Operand.Constant(v)
    private fun above(l: Operand, r: Operand): RuleExpr = RuleExpr.Condition(l, RuleOperator.GT, r)
    private fun below(l: Operand, r: Operand): RuleExpr = RuleExpr.Condition(l, RuleOperator.LT, r)
    private fun crossAbove(l: Operand, r: Operand): RuleExpr = RuleExpr.Condition(l, RuleOperator.CROSSES_ABOVE, r)
    private fun crossBelow(l: Operand, r: Operand): RuleExpr = RuleExpr.Condition(l, RuleOperator.CROSSES_BELOW, r)
    private fun and(vararg e: RuleExpr): RuleExpr = RuleExpr.And(e.toList())
    private fun dep(id: String, vararg keys: String, params: Map<String, Double> = emptyMap()): IndicatorDependency =
        IndicatorDependency(id, keys.toList(), params)

    private fun buildOrThrow(builder: StrategyBuilder, nowMs: Long = BASE_TIME_MS): StrategyDefinition = when (val r = builder.build(nowMs)) {
        is BuildResult.Success -> r.strategy
        is BuildResult.Invalid -> throw IllegalStateException("Research strategy failed validation: ${r.errors.joinToString("; ")}")
    }

    fun baseTrend(): StrategyDefinition = buildOrThrow(
        StrategyBuilder.create("research.base.trend_pullback", "Research baseline: EMA20 reclaim in uptrend", StrategyCategory.TREND_FOLLOWING)
            .description("Baseline research strategy: buy when close crosses above EMA(20) while EMA(20) is above EMA(50) and close is above EMA(50); exit or invalidate on a close below EMA(50).")
            .version("1.0.0")
            .createdAt(BASE_TIME_MS)
            .assetClasses(allAssets)
            .timeframeFilter(researchTimeframes)
            .entry(and(crossAbove(Operand.Close, ema(20)), above(ema(20), ema(50)), above(Operand.Close, ema(50))))
            .exit(crossBelow(Operand.Close, ema(50)))
            .invalidation(below(Operand.Close, ema(50)))
            .indicator(dep("ema", "ema", params = mapOf("period" to 20.0)))
            .indicator(dep("ema", "ema", params = mapOf("period" to 50.0)))
            .stop(StopRule.AtrMultiple(1.8, 14))
            .target(TargetRule.RiskReward(2.0))
            .regimeAssumption("Long-only baseline intended for persistent upward trends; not designed for short-side or range regimes.")
            .weakness("Simple EMA cross entries can whipsaw in ranges; no discretionary SMC filter.")
            .weakness("Synthetic research only; requires walk-forward and out-of-sample validation.")
            .lifecycle(StrategyLifecycle.DRAFT),
    )

    private data class FilterSpec(val expression: RuleExpr, val deps: List<IndicatorDependency>, val label: String, val weakness: String)

    private fun filterSpec(key: String): FilterSpec = when (key) {
        "SWEEP_DISPLACEMENT" -> FilterSpec(
            and(
                crossAbove(Operand.Close, Operand.IndicatorValue("donchian", "middle", mapOf("period" to 10.0))),
                above(rsi(14), const(50.0)),
                above(adx(14), const(18.0)),
                above(Operand.Close, ema(20)),
            ),
            listOf(dep("donchian", "middle", "upper", params = mapOf("period" to 10.0)), dep("rsi", "rsi"), dep("adx", "adx"), dep("ema", "ema", params = mapOf("period" to 20.0))),
            "Liquidity-sweep + displacement proxy filter",
            "Donchian midline reclaim, RSI and ADX are proxies; they do not prove that an actual liquidity sweep or displacement occurred.",
        )
        "FVG_CONFIRM" -> FilterSpec(
            and(
                above(roc(5), const(0.0)),
                above(rsi(14), const(52.0)),
                above(ema(20), ema(50)),
            ),
            listOf(dep("roc", "roc", params = mapOf("period" to 5.0)), dep("rsi", "rsi"), dep("ema", "ema", params = mapOf("period" to 20.0)), dep("ema", "ema", params = mapOf("period" to 50.0))),
            "FVG-style momentum confirmation proxy filter",
            "ROC and RSI are momentum proxies; the DSL does not test an actual three-candle fair value gap.",
        )
        "EMA_ALIGNMENT" -> FilterSpec(
            and(
                above(ema(20), ema(50)),
                above(ema(50), ema(100)),
                above(adx(14), const(22.0)),
            ),
            listOf(dep("ema", "ema", params = mapOf("period" to 20.0)), dep("ema", "ema", params = mapOf("period" to 50.0)), dep("ema", "ema", params = mapOf("period" to 100.0)), dep("adx", "adx")),
            "Stacked EMA alignment + ADX filter",
            "Moving-average alignment is lagging and may reduce trades after the trend has already started.",
        )
        "VOLATILITY_FILTER" -> FilterSpec(
            below(
                Operand.IndicatorValue("volatility_percentile", "percentile", mapOf("period" to 10.0, "lookback" to 20.0, "annualization" to 252.0)),
                const(80.0),
            ),
            listOf(dep("volatility_percentile", "percentile", params = mapOf("period" to 10.0, "lookback" to 20.0, "annualization" to 252.0))),
            "Volatility percentile filter (< 80)",
            "Volatility percentile is a lagging rolling statistic, not a forecast; high volatility can also accompany profitable breakouts.",
        )
        "MISSED_OPPORTUNITY" -> FilterSpec(
            above(adx(14), const(28.0)),
            listOf(dep("adx", "adx")),
            "Strict ADX(14) > 28 trend-strength filter",
            "A high ADX threshold can remove early trend entries and reduce sample size.",
        )
        else -> throw IllegalArgumentException("Unknown filter key '$key'")
    }

    private fun variant(
        base: StrategyDefinition,
        newId: String,
        newName: String,
        entry: RuleExpr,
        stop: StopRule = base.stopRule,
        extraDeps: List<IndicatorDependency> = emptyList(),
        suffix: String,
        extraWeakness: List<String> = emptyList(),
    ): StrategyDefinition {
        val b = StrategyBuilder.create(newId, newName, base.category)
        b.description(base.description + " Variant: $suffix")
        b.version("1.1.0-candidate")
        b.createdAt(BASE_TIME_MS)
        b.assetClasses(base.supportedAssetClasses)
        b.timeframeFilter(base.supportedTimeframes)
        base.requiredMarketData.forEach { need -> if (need != MarketDataNeed.OHLC) b.marketData(need) }
        base.indicatorDependencies.forEach { b.indicator(it) }
        extraDeps.forEach { b.indicator(it) }
        b.entry(entry)
        b.exit(base.exitRules)
        base.invalidationRules?.let { b.invalidation(it) }
        b.stop(stop)
        b.target(base.targetRule)
        b.risk(base.riskRequirements)
        base.regimeAssumptions.forEach { b.regimeAssumption(it) }
        base.knownWeaknesses.forEach { b.weakness(it) }
        extraWeakness.forEach { b.weakness(it) }
        b.parentVersion("${base.id}@${base.version}")
        b.lifecycle(StrategyLifecycle.CANDIDATE)
        return buildOrThrow(b)
    }

    /** What [withFilter] can add. */
    val filters: List<String> = listOf("SWEEP_DISPLACEMENT", "FVG_CONFIRM", "EMA_ALIGNMENT", "VOLATILITY_FILTER", "MISSED_OPPORTUNITY")

    /** The rule of one filter and the indicators that it reads. */
    internal fun filterRule(filterKey: String): Pair<RuleExpr, List<IndicatorDependency>> = filterSpec(filterKey).let { it.expression to it.deps }

    fun withFilter(base: StrategyDefinition, filterKey: String): StrategyDefinition {
        val spec = filterSpec(filterKey)
        val flattened = flattenAnd(base.entryRules, spec.expression)
        return variant(
            base = base,
            newId = "research.candidate.${filterKey.lowercase()}",
            newName = "Research candidate: ${spec.label}",
            entry = flattened,
            extraDeps = spec.deps,
            suffix = "${spec.label} applied to the baseline entry rules.",
            extraWeakness = listOf(spec.weakness),
        )
    }

    internal fun flattenAnd(base: RuleExpr, extra: RuleExpr): RuleExpr {
        val parts = ArrayList<RuleExpr>()
        if (base is RuleExpr.And) parts.addAll(base.expressions) else parts.add(base)
        if (extra is RuleExpr.And) parts.addAll(extra.expressions) else parts.add(extra)
        return RuleExpr.And(parts)
    }

    fun stopModelCandidate(base: StrategyDefinition): StrategyDefinition = variant(
        base = base,
        newId = "research.candidate.stop_atr25",
        newName = "Research candidate: wider ATR(14) x 2.5 stop",
        entry = base.entryRules,
        stop = StopRule.AtrMultiple(2.5, 14),
        suffix = "Stop-loss model changed from ATR(14) x 1.5 to ATR(14) x 2.5; entry, exit, target and risk percentage unchanged.",
        extraWeakness = listOf("A wider stop reduces position size under fixed fractional risk and may hold losing trades longer."),
    )

    fun structureMomentumCandidate(): StrategyDefinition = buildOrThrow(
        StrategyBuilder.create("research.candidate.structure_momentum", "Research candidate: structure breakout + momentum", StrategyCategory.MOMENTUM)
            .description("Candidate combining a close above the highest high of the 20 bars before with EMA20 > EMA50, ADX(14) > 20 and positive ROC(40).")
            .version("1.2.0-candidate")
            .createdAt(BASE_TIME_MS)
            .assetClasses(allAssets)
            .timeframeFilter(researchTimeframes)
            .entry(
                and(
                    // The channel of the bar before: a close cannot be above a high that includes its own bar.
                    crossAbove(Operand.Close, Operand.IndicatorValue("donchian", "upper", mapOf("period" to 20.0), offset = 1)),
                    above(ema(20), ema(50)),
                    above(adx(14), const(20.0)),
                    // A ROC over fewer bars than the channel is always positive at its break.
                    above(roc(40), const(0.0)),
                ),
            )
            .exit(crossBelow(Operand.Close, ema(20)))
            .invalidation(below(Operand.Close, ema(50)))
            .indicator(dep("donchian", "upper", "middle", params = mapOf("period" to 20.0)))
            .indicator(dep("ema", "ema", params = mapOf("period" to 20.0)))
            .indicator(dep("ema", "ema", params = mapOf("period" to 50.0)))
            .indicator(dep("adx", "adx"))
            .indicator(dep("roc", "roc", params = mapOf("period" to 40.0)))
            .stop(StopRule.AtrMultiple(1.8, 14))
            .target(TargetRule.RiskReward(2.0))
            .regimeAssumption("Designed for trending markets emerging from consolidation.")
            .weakness("Donchian breakout is a price-range proxy for break of structure, not swing-labelled BOS/CHoCH.")
            .weakness("Momentum filters can enter late in an extended move; synthetic research only.")
            .parentVersion("research.base.trend_pullback@1.0.0")
            .lifecycle(StrategyLifecycle.CANDIDATE),
    )

    fun ictTemplateCandidate(): StrategyDefinition = StrategyCatalog.byId("smc.liquidity_sweep_fvg")
        ?: throw IllegalStateException("Catalog strategy smc.liquidity_sweep_fvg missing")

    fun quantTemplateBaseline(): StrategyDefinition = StrategyCatalog.byId("stat.risk_adjusted_momentum")
        ?: throw IllegalStateException("Catalog strategy stat.risk_adjusted_momentum missing")

    fun positionManagementCandidate() = PositionManagement(
        breakevenAtR = 1.0,
        trailingStopAtrMultiple = 2.5,
        trailingStopAtrPeriod = 14,
        partialExitAtR = 1.0,
        partialExitFraction = 0.5,
        maxBarsInTrade = 40,
    )
}

data class HypothesisResearchContext(
    val primarySeries: MarketSeries,
    val seriesByTimeframe: Map<Timeframe, MarketSeries> = emptyMap(),
    val initialEquity: Double = 100_000.0,
    val costs: ExecutionCosts = ExecutionCosts(spreadTicks = 1.0, tickSize = 0.0001, slippagePct = 0.01),
    val wfoConfig: WalkForwardConfig = WalkForwardConfig(
        mode = com.fot.core.autonomous.execution.WindowMode.ROLLING,
        inSampleBars = 120,
        testBars = 40,
        trainValidationRatios = listOf(0.7),
        warmUpBars = 50,
        minTrades = 1,
        minEvaluatedWindows = 1,
        maxDrawdownConstraintPct = 30.0,
        monteCarloRuns = 50,
        monteCarloSeed = 20261216L,
    ),
    val generatedAtEpochMs: Long = 0L,
    /** V5 H02: provenance of [primarySeries]. Null on the legacy path: derived from the series. */
    val primaryProvenance: DatasetProvenance? = null,
    /** V5 H02: custom signal model for every strategy in the experiment (default: each strategy's DSL). */
    val signalModel: SignalModel? = null,
)

data class ExperimentRunOutcome(
    val record: ExperimentRecord,
    val result: HypothesisResult,
    val appendedNewRecord: Boolean,
    val wasAlreadyRecorded: Boolean,
)

class HypothesisEngine(
    val experimentStore: ImmutableExperimentStore = ImmutableExperimentStore(),
    private val clock: () -> Long = { 0L },
) {
    private val json = Json { encodeDefaults = true }
    private val wfoCache = LinkedHashMap<String, WalkForwardOptimizationReport>()

    fun generateQueue(nowMs: Long = clock()): List<Hypothesis> =
        HypothesisTemplates.all.map { HypothesisTemplates.toHypothesis(it, nowMs) }

    private data class BacktestSummary(
        val report: BacktestLabReport,
        val tradeCount: Int,
        val netPnl: Double,
        val expR: Double?,
        val profitFactor: Double?,
        val maxDrawdownPct: Double?,
        val winRatePct: Double?,
        val lossRatePct: Double?,
        val netReturnPct: Double?,
        val trades: List<SimulatedTrade>,
    ) {
        fun describe(label: String): String = "$label: status=${report.status}, trades=$tradeCount, netPnl=${fmt(netPnl)}, expectancyR=${fmt(expR)}, profitFactor=${fmt(profitFactor)}, maxDD%=${fmt(maxDrawdownPct)}, winRate%=${fmt(winRatePct)}"
    }

    private data class OosSummary(
        val evaluatedWindows: Int,
        val validationFailures: Int,
        val testTrades: List<SimulatedTrade>,
        val tradeCount: Int,
        val netProfit: Double,
        val expectancyR: Double?,
        val profitFactor: Double?,
        val maxDrawdownPct: Double?,
        val compoundedReturnPct: Double?,
        val verdict: WalkForwardVerdict,
    ) {
        fun describe(label: String): String = "$label OOS: testWindows=$evaluatedWindows, validationFailures=$validationFailures, trades=$tradeCount, netProfit=${fmt(netProfit)}, expectancyR=${fmt(expectancyR)}, profitFactor=${fmt(profitFactor)}, maxDD%=${fmt(maxDrawdownPct)}, verdict=${verdict.name}"
    }

    private data class EvalOutcome(
        val verdict: HypothesisVerdict,
        val summary: String,
        val acceptanceChecks: List<CriterionCheck>,
        val rejectionChecks: List<CriterionCheck>,
        val metrics: Map<String, Double>,
        val baselineDetail: String,
        val candidateDetail: String,
        val oosDetail: String,
        val alternativeExplanations: List<String>,
        val remainingUncertainty: List<String>,
        val extraLimitations: List<String> = emptyList(),
    )

    fun runExperiment(hypothesis: Hypothesis, context: HypothesisResearchContext): ExperimentRunOutcome {
        val template = HypothesisTemplates.byId(hypothesis.templateId)
            ?: return recordFailure(hypothesis, templateId = hypothesis.templateId, context = context, message = "Unknown hypothesis template '${hypothesis.templateId}'")
        val primaryFp = BacktestLabEngine.fingerprintSeries(context.primarySeries)
        val datasets = buildDatasets(template, context)
        val strategyMaterial = candidateStrategyMaterial(template)
        val datasetMaterial = datasets.joinToString("|") { "${it.timeframeLabel}:${it.dataFingerprint}" }
        val configFingerprint = sha256(
            SharedExecutionResult.ENGINE_VERSION + "|" + template + "|" + strategyMaterial + "|" + primaryFp + "|" + datasetMaterial + "|" +
                context.initialEquity + "|" + context.costs + "|" + context.wfoConfig,
        )
        val experimentId = "${hypothesis.plannedExperimentId}-${primaryFp.take(8)}-${configFingerprint.take(8)}"
        val reproducibleRef = "exp://$experimentId?engine=${SharedExecutionResult.ENGINE_VERSION}&config=${configFingerprint.take(16)}&data=${primaryFp.take(16)}"
        val deterministicCreatedAt = if (hypothesis.createdAtEpochMs > 0L) hypothesis.createdAtEpochMs else if (context.generatedAtEpochMs > 0L) context.generatedAtEpochMs else clock()

        // V5 H02: check every strategy's signal model for look-ahead before anything runs; abort and record it.
        for (strategy in candidateStrategies(template)) {
            val model = context.signalModel ?: DslSignalModel(strategy)
            val violation = PointInTimeGuard.verify(model, context.primarySeries.candles, 50, context.primarySeries.candles.lastIndex) ?: continue
            return recordLookAheadAbort(hypothesis, template, context, experimentId, reproducibleRef, deterministicCreatedAt, datasets, strategy, violation)
        }

        val eval = runCatching { evaluate(template, context) }.getOrElse { error ->
            EvalOutcome(
                verdict = HypothesisVerdict.INCONCLUSIVE,
                summary = "Experiment could not complete: ${error.javaClass.simpleName}: ${error.message ?: "unknown error"}",
                acceptanceChecks = template.acceptanceCriteria.map { CriterionCheck(it, false, "Not evaluated because the experiment failed.", "ACCEPTANCE") },
                rejectionChecks = template.rejectionCriteria.map { CriterionCheck(it, false, "Not evaluated because the experiment failed.", "REJECTION") },
                metrics = emptyMap(),
                baselineDetail = "Not evaluated.",
                candidateDetail = "Not evaluated.",
                oosDetail = "Not evaluated.",
                alternativeExplanations = listOf("Experiment execution failure can mask any real effect; rerun after fixing the data or configuration issue."),
                remainingUncertainty = listOf("No evidence was produced."),
                extraLimitations = listOf("Experiment failure: ${error.message ?: error.javaClass.simpleName}"),
            )
        }
        val strategyConfigs = strategyConfigurationLines(template)
        val record = ExperimentRecord(
            experimentId = experimentId,
            hypothesisId = hypothesis.id,
            templateId = template.templateId,
            experimentType = "BACKTEST_AND_WALK_FORWARD_${template.kind.name}",
            reproducibleRef = reproducibleRef,
            createdAtEpochMs = deterministicCreatedAt,
            datasets = datasets,
            strategyConfigurations = strategyConfigs,
            templateConfigurations = template.templateConfigurations,
            baselineComparison = template.baselineComparison,
            testingMethodology = template.methodology,
            acceptanceCriteria = template.acceptanceCriteria,
            rejectionCriteria = template.rejectionCriteria,
            acceptanceChecks = eval.acceptanceChecks,
            rejectionChecks = eval.rejectionChecks,
            verdict = eval.verdict.name,
            summary = eval.summary,
            metrics = eval.metrics,
            baselineDetail = eval.baselineDetail,
            candidateDetail = eval.candidateDetail,
            oosDetail = eval.oosDetail,
            alternativeExplanations = eval.alternativeExplanations,
            limitations = (template.limitations + eval.extraLimitations).distinct(),
            syntheticResearchOnly = context.primarySeries.isSynthetic,
        )
        val append = experimentStore.append(record)
        val stored: ExperimentRecord
        var isNew = false
        var existed = false
        when (append) {
            is ExperimentAppendResult.Ok -> { stored = append.record; isNew = true }
            is ExperimentAppendResult.AlreadyExists -> { stored = append.existing; existed = true }
            is ExperimentAppendResult.Rejected -> {
                // Immutable store refused persistence; return unpersisted record flagged in result limitation.
                stored = record
            }
        }
        val result = HypothesisResult(
            hypothesisId = hypothesis.id,
            experimentId = stored.experimentId,
            verdict = eval.verdict.name,
            summary = eval.summary,
            metrics = eval.metrics,
            acceptanceChecks = eval.acceptanceChecks,
            rejectionChecks = eval.rejectionChecks,
            evidenceExperimentIds = listOf(stored.experimentId),
            alternativeExplanations = eval.alternativeExplanations,
            limitations = stored.limitations + if (append is ExperimentAppendResult.Rejected) listOf("Experiment store rejected append: ${append.message}") else emptyList(),
            remainingUncertainty = eval.remainingUncertainty,
            reproducibleExperimentRef = reproducibleRef,
            completedAtEpochMs = stored.createdAtEpochMs,
            syntheticResearchOnly = context.primarySeries.isSynthetic,
        )
        return ExperimentRunOutcome(stored, result, appendedNewRecord = isNew, wasAlreadyRecorded = existed)
    }

    private fun recordLookAheadAbort(
        hypothesis: Hypothesis,
        template: HypothesisTemplate,
        context: HypothesisResearchContext,
        experimentId: String,
        reproducibleRef: String,
        createdAt: Long,
        datasets: List<ExperimentDatasetRef>,
        strategy: StrategyDefinition,
        violation: LookAheadViolation,
    ): ExperimentRunOutcome {
        val message = "Experiment aborted before any run for strategy ${strategy.id} v${strategy.version}: ${violation.message}"
        val record = ExperimentRecord(
            experimentId = "$experimentId-lookahead",
            hypothesisId = hypothesis.id,
            templateId = template.templateId,
            experimentType = "ABORTED_${PointInTimeGuard.LOOK_AHEAD_DETECTED}",
            reproducibleRef = reproducibleRef,
            createdAtEpochMs = createdAt,
            datasets = datasets,
            strategyConfigurations = strategyConfigurationLines(template),
            templateConfigurations = template.templateConfigurations,
            baselineComparison = template.baselineComparison,
            testingMethodology = template.methodology,
            acceptanceCriteria = template.acceptanceCriteria,
            rejectionCriteria = template.rejectionCriteria,
            acceptanceChecks = template.acceptanceCriteria.map { CriterionCheck(it, false, "Not evaluated: look-ahead detected.", "ACCEPTANCE") },
            rejectionChecks = template.rejectionCriteria.map { CriterionCheck(it, false, "Not evaluated: look-ahead detected.", "REJECTION") },
            verdict = HypothesisVerdict.INCONCLUSIVE.name,
            summary = message,
            metrics = emptyMap(),
            baselineDetail = "Not evaluated.",
            candidateDetail = "Not evaluated.",
            oosDetail = "Not evaluated.",
            alternativeExplanations = emptyList(),
            limitations = listOf(message),
            syntheticResearchOnly = context.primarySeries.isSynthetic,
        )
        val append = experimentStore.append(record)
        val stored = when (append) {
            is ExperimentAppendResult.Ok -> append.record
            is ExperimentAppendResult.AlreadyExists -> append.existing
            is ExperimentAppendResult.Rejected -> record
        }
        val result = HypothesisResult(
            hypothesisId = hypothesis.id,
            experimentId = stored.experimentId,
            verdict = HypothesisVerdict.INCONCLUSIVE.name,
            summary = message,
            metrics = emptyMap(),
            acceptanceChecks = stored.acceptanceChecks,
            rejectionChecks = stored.rejectionChecks,
            evidenceExperimentIds = listOf(stored.experimentId),
            alternativeExplanations = emptyList(),
            limitations = stored.limitations + if (append is ExperimentAppendResult.Rejected) listOf("Experiment store rejected append: ${append.message}") else emptyList(),
            remainingUncertainty = listOf("No evidence was produced: the signal model read future bars."),
            reproducibleExperimentRef = reproducibleRef,
            completedAtEpochMs = stored.createdAtEpochMs,
            syntheticResearchOnly = context.primarySeries.isSynthetic,
        )
        return ExperimentRunOutcome(stored, result, appendedNewRecord = append is ExperimentAppendResult.Ok, wasAlreadyRecorded = append is ExperimentAppendResult.AlreadyExists)
    }

    /** The strategies whose results a run of [hypothesis] shows. */
    fun strategiesOf(hypothesis: Hypothesis): List<StrategyDefinition> = HypothesisTemplates.byId(hypothesis.templateId)?.let(::candidateStrategies).orEmpty()

    private fun candidateStrategies(template: HypothesisTemplate): List<StrategyDefinition> {
        val base = ResearchStrategyFactory.baseTrend()
        return when (template.kind) {
            EvaluationKind.FILTER_COMPARISON -> listOf(base, ResearchStrategyFactory.withFilter(base, template.filterKey))
            EvaluationKind.STOP_MODEL_COMPARISON -> listOf(base, ResearchStrategyFactory.stopModelCandidate(base))
            EvaluationKind.POSITION_MANAGEMENT_COMPARISON -> listOf(base)
            EvaluationKind.TEMPLATE_REGIME_COMPARISON -> listOf(ResearchStrategyFactory.quantTemplateBaseline(), ResearchStrategyFactory.ictTemplateCandidate())
            EvaluationKind.TIMEFRAME_COMPARISON -> listOf(base)
            EvaluationKind.WFO_STRATEGY_COMPARISON -> listOf(base, ResearchStrategyFactory.structureMomentumCandidate())
            EvaluationKind.LOSS_REGIME_DIAGNOSTIC -> listOf(base)
        }
    }

    private fun candidateStrategyMaterial(template: HypothesisTemplate): String {
        val pm = if (template.kind == EvaluationKind.POSITION_MANAGEMENT_COMPARISON) ResearchStrategyFactory.positionManagementCandidate().toString() else ""
        return candidateStrategies(template).joinToString("|") { json.encodeToString(StrategyDefinition.serializer(), it) } + "|pm=$pm"
    }

    private fun strategyConfigurationLines(template: HypothesisTemplate): List<String> = when (template.kind) {
        EvaluationKind.FILTER_COMPARISON -> {
            val c = ResearchStrategyFactory.withFilter(ResearchStrategyFactory.baseTrend(), template.filterKey)
            listOf("Baseline: ${ResearchStrategyFactory.baseTrend().id} v${ResearchStrategyFactory.baseTrend().version}", "Candidate: ${c.id} v${c.version}")
        }
        EvaluationKind.STOP_MODEL_COMPARISON -> listOf("Baseline: ${ResearchStrategyFactory.baseTrend().id} v${ResearchStrategyFactory.baseTrend().version} stop ATR x1.5", "Candidate: ${ResearchStrategyFactory.stopModelCandidate(ResearchStrategyFactory.baseTrend()).id} v1.1.0-candidate stop ATR x2.5")
        EvaluationKind.POSITION_MANAGEMENT_COMPARISON -> listOf("Baseline: ${ResearchStrategyFactory.baseTrend().id} v1.0.0 default management", "Candidate: ${ResearchStrategyFactory.baseTrend().id} v1.0.0 with PositionManagement(breakeven 1R, partial 1R/50%, ATR x2.5 trailing, max 40 bars)")
        EvaluationKind.TEMPLATE_REGIME_COMPARISON -> listOf("Candidate: ${ResearchStrategyFactory.ictTemplateCandidate().id} v${ResearchStrategyFactory.ictTemplateCandidate().version} with builtin.ict_pro", "Baseline: ${ResearchStrategyFactory.quantTemplateBaseline().id} v${ResearchStrategyFactory.quantTemplateBaseline().version} with builtin.quant_flow")
        EvaluationKind.TIMEFRAME_COMPARISON -> listOf("Strategy: ${ResearchStrategyFactory.baseTrend().id} v${ResearchStrategyFactory.baseTrend().version} on M5, M15, H1, H4")
        EvaluationKind.WFO_STRATEGY_COMPARISON -> listOf("Baseline: ${ResearchStrategyFactory.baseTrend().id} v1.0.0", "Candidate: ${ResearchStrategyFactory.structureMomentumCandidate().id} v1.1.0-candidate")
        EvaluationKind.LOSS_REGIME_DIAGNOSTIC -> listOf("Analysed: ${ResearchStrategyFactory.baseTrend().id} v${ResearchStrategyFactory.baseTrend().version}")
    }

    private fun buildDatasets(template: HypothesisTemplate, context: HypothesisResearchContext): List<ExperimentDatasetRef> {
        val out = ArrayList<ExperimentDatasetRef>()
        fun add(series: MarketSeries) {
            val ref = ExperimentDatasetRef(
                symbol = series.symbol,
                timeframeLabel = series.timeframe.label,
                feedId = series.feedId,
                feedLabel = series.feedLabel,
                isSynthetic = series.isSynthetic,
                candleCount = series.candles.size,
                dataFingerprint = BacktestLabEngine.fingerprintSeries(series),
                provenance = if (series === context.primarySeries) context.primaryProvenance else null,
            )
            if (out.none { it.symbol == ref.symbol && it.timeframeLabel == ref.timeframeLabel && it.dataFingerprint == ref.dataFingerprint }) out.add(ref)
        }
        if (template.kind == EvaluationKind.TIMEFRAME_COMPARISON) {
            for (tf in listOf(Timeframe.M5, Timeframe.M15, Timeframe.H1, Timeframe.H4)) {
                context.seriesByTimeframe[tf]?.let { add(it) }
            }
            if (context.primarySeries.timeframe in listOf(Timeframe.M5, Timeframe.M15, Timeframe.H1, Timeframe.H4)) {
                if (out.none { it.timeframeLabel == context.primarySeries.timeframe.label }) add(context.primarySeries)
            }
        } else {
            add(context.primarySeries)
        }
        return out
    }

    private fun recordFailure(hypothesis: Hypothesis, templateId: String, context: HypothesisResearchContext, message: String): ExperimentRunOutcome {
        val experimentId = "${hypothesis.plannedExperimentId}-error"
        val record = ExperimentRecord(
            experimentId = experimentId,
            hypothesisId = hypothesis.id,
            templateId = templateId,
            experimentType = "FAILED_EXPERIMENT",
            reproducibleRef = "exp://$experimentId",
            createdAtEpochMs = if (hypothesis.createdAtEpochMs > 0L) hypothesis.createdAtEpochMs else if (context.generatedAtEpochMs > 0L) context.generatedAtEpochMs else clock(),
            datasets = emptyList(),
            strategyConfigurations = emptyList(),
            templateConfigurations = emptyList(),
            baselineComparison = "Not evaluated.",
            testingMethodology = "Not evaluated.",
            acceptanceCriteria = emptyList(),
            rejectionCriteria = emptyList(),
            acceptanceChecks = emptyList(),
            rejectionChecks = emptyList(),
            verdict = HypothesisVerdict.INCONCLUSIVE.name,
            summary = message,
            metrics = emptyMap(),
            baselineDetail = "Not evaluated.",
            candidateDetail = "Not evaluated.",
            oosDetail = "Not evaluated.",
            alternativeExplanations = emptyList(),
            limitations = listOf(message),
        )
        val result = HypothesisResult(
            hypothesisId = hypothesis.id,
            experimentId = experimentId,
            verdict = HypothesisVerdict.INCONCLUSIVE.name,
            summary = message,
            metrics = emptyMap(),
            acceptanceChecks = emptyList(),
            rejectionChecks = emptyList(),
            evidenceExperimentIds = emptyList(),
            alternativeExplanations = emptyList(),
            limitations = listOf(message),
            remainingUncertainty = listOf("Experiment was not executed."),
            reproducibleExperimentRef = "exp://$experimentId",
            completedAtEpochMs = record.createdAtEpochMs,
        )
        return ExperimentRunOutcome(record, result, appendedNewRecord = false, wasAlreadyRecorded = false)
    }

    private fun summarize(report: BacktestLabReport): BacktestSummary {
        val m = report.metrics
        return BacktestSummary(
            report = report,
            tradeCount = m?.tradeCount ?: 0,
            netPnl = m?.netProfit ?: 0.0,
            expR = m?.expectancyR,
            profitFactor = m?.profitFactor,
            maxDrawdownPct = m?.maxDrawdownPct,
            winRatePct = m?.winRatePct,
            lossRatePct = m?.lossRatePct,
            netReturnPct = m?.netReturnPct,
            trades = report.trades,
        )
    }

    private fun summarizeOos(wfo: WalkForwardOptimizationReport, regimeFilter: String? = null): OosSummary {
        val ratio = wfo.ratioReports.firstOrNull()
        val allTestTrades = ratio?.folds?.flatMap { fold -> fold.testReport?.trades ?: emptyList() } ?: emptyList()
        val trades = if (regimeFilter == null) allTestTrades else allTestTrades.filter { it.entryRegime == regimeFilter }
        val filtered = regimeFilter != null
        val m: MetricsSnapshot? = if (!filtered) ratio?.aggregateTestMetrics else if (trades.isNotEmpty()) subsetMetrics(trades, 100_000.0) else null
        val netProfit = if (filtered) trades.sumOf { it.netPnl } else (ratio?.aggregateTestMetrics?.netProfit ?: 0.0)
        val expR = if (filtered) m?.expectancyR else ratio?.aggregateTestMetrics?.expectancyR
        val pf = if (filtered) m?.profitFactor else ratio?.aggregateTestMetrics?.profitFactor
        val dd = if (filtered) m?.maxDrawdownPct else ratio?.aggregateTestMetrics?.maxDrawdownPct
        return OosSummary(
            evaluatedWindows = ratio?.evaluatedTestWindows ?: 0,
            validationFailures = ratio?.folds?.count { it.validationReport != null && !it.validationPassed } ?: 0,
            testTrades = trades,
            tradeCount = trades.size,
            netProfit = netProfit,
            expectancyR = expR,
            profitFactor = pf,
            maxDrawdownPct = dd,
            compoundedReturnPct = if (filtered) null else ratio?.compoundedTestReturnPct,
            verdict = ratio?.verdict ?: WalkForwardVerdict.INCONCLUSIVE,
        )
    }

    private fun subsetMetrics(trades: List<SimulatedTrade>, initialEquity: Double): MetricsSnapshot {
        var eq = initialEquity
        val curve = ArrayList<Double>()
        curve.add(eq)
        for (t in trades) {
            eq += t.netPnl
            curve.add(eq)
        }
        return MetricsCalculator.compute(
            initialEquity = initialEquity,
            trades = trades,
            equityCurve = curve,
            barsEvaluated = trades.sumOf { it.durationBars }.coerceAtLeast(1),
            barsInMarket = trades.sumOf { it.durationBars },
            timeframeMinutes = null,
        )
    }

    private fun runBacktest(
        strategy: StrategyDefinition,
        series: MarketSeries,
        pm: PositionManagement,
        context: HypothesisResearchContext,
    ): BacktestLabReport = BacktestLabEngine.run(
        BacktestLabRequest(
            strategy = strategy,
            series = series,
            initialEquity = context.initialEquity,
            costs = context.costs,
            warmUpBars = 50,
            positionManagement = pm,
            generatedAtEpochMs = context.generatedAtEpochMs,
            provenance = context.primaryProvenance?.takeIf { series === context.primarySeries },
            signalModel = context.signalModel,
        ),
    )

    private fun runWfo(
        label: String,
        strategy: StrategyDefinition,
        series: MarketSeries,
        pm: PositionManagement,
        context: HypothesisResearchContext,
    ): WalkForwardOptimizationReport {
        val key = sha256(
            label + "|" + json.encodeToString(StrategyDefinition.serializer(), strategy) + "|" +
                BacktestLabEngine.fingerprintSeries(series) + "|" + pm + "|" + context.costs + "|" + context.wfoConfig + "|" + context.initialEquity +
                (context.signalModel?.let { "|model=" + System.identityHashCode(it) } ?: ""),
        )
        wfoCache[key]?.let { return it }
        val report = WalkForwardOptimizer.run(
            WalkForwardOptimizationRequest(
                variants = listOf(WalkForwardVariant(label, strategy)),
                series = series,
                config = context.wfoConfig,
                initialEquity = context.initialEquity,
                costs = context.costs,
                positionManagement = pm,
                generatedAtEpochMs = context.generatedAtEpochMs,
                provenance = context.primaryProvenance?.takeIf { series === context.primarySeries },
                signalModel = context.signalModel,
            ),
        )
        wfoCache[key] = report
        while (wfoCache.size > 64) wfoCache.remove(wfoCache.keys.first())
        return report
    }

    private fun evaluate(template: HypothesisTemplate, context: HypothesisResearchContext): EvalOutcome = when (template.kind) {
        EvaluationKind.FILTER_COMPARISON -> evaluateFilterComparison(template, context)
        EvaluationKind.STOP_MODEL_COMPARISON -> evaluateStopModel(template, context)
        EvaluationKind.POSITION_MANAGEMENT_COMPARISON -> evaluatePositionManagement(template, context)
        EvaluationKind.TEMPLATE_REGIME_COMPARISON -> evaluateTemplateRegime(template, context)
        EvaluationKind.TIMEFRAME_COMPARISON -> evaluateTimeframes(template, context)
        EvaluationKind.WFO_STRATEGY_COMPARISON -> evaluateWfoStrategy(template, context)
        EvaluationKind.LOSS_REGIME_DIAGNOSTIC -> evaluateLossRegime(template, context)
    }

    private fun evaluateFilterComparison(template: HypothesisTemplate, context: HypothesisResearchContext): EvalOutcome {
        val baselineStrategy = ResearchStrategyFactory.baseTrend()
        val candidateStrategy = ResearchStrategyFactory.withFilter(baselineStrategy, template.filterKey)
        val baseReport = runBacktest(baselineStrategy, context.primarySeries, PositionManagement(), context)
        val candReport = runBacktest(candidateStrategy, context.primarySeries, PositionManagement(), context)
        val base = summarize(baseReport)
        val cand = summarize(candReport)
        val baseWfo = runWfo("baseline", baselineStrategy, context.primarySeries, PositionManagement(), context)
        val candWfo = runWfo("candidate", candidateStrategy, context.primarySeries, PositionManagement(), context)
        val baseOos = summarizeOos(baseWfo)
        val candOos = summarizeOos(candWfo)
        val a = ArrayList<CriterionCheck>()
        val r = ArrayList<CriterionCheck>()
        val bExp = base.expR ?: Double.NaN
        val cExp = cand.expR ?: Double.NaN
        val bPf = base.profitFactor ?: 0.0
        val cPf = cand.profitFactor ?: 0.0
        val bDd = base.maxDrawdownPct ?: 0.0
        val cDd = cand.maxDrawdownPct ?: 0.0
        val oosOk = candOos.tradeCount >= 2 && (candOos.expectancyR ?: 0.0) > 0.0
        val oosNeg = candOos.tradeCount >= 2 && (candOos.expectancyR ?: 0.0) < 0.0
        val criteria = template.acceptanceCriteria
        val rejections = template.rejectionCriteria
        var ok = true
        fun addAcc(index: Int, passed: Boolean, evidence: String) {
            a.add(CriterionCheck(criteria.getOrElse(index) { "Acceptance rule ${index + 1}" }, passed, evidence, "ACCEPTANCE"))
        }
        fun addRej(index: Int, passed: Boolean, evidence: String) {
            r.add(CriterionCheck(rejections.getOrElse(index) { "Rejection rule ${index + 1}" }, passed, evidence, "REJECTION"))
        }
        when (template.filterKey) {
            "FVG_CONFIRM" -> {
                addAcc(0, cand.tradeCount >= template.minPrimaryTrades, "candidate trades=${cand.tradeCount}, required=${template.minPrimaryTrades}")
                val bLoss = base.lossRatePct ?: 100.0
                val cLoss = cand.lossRatePct ?: 100.0
                addAcc(1, cand.lossRatePct != null && base.lossRatePct != null && cLoss <= bLoss - 2.0, "candidate loss rate=${fmt(cLoss)}%, baseline=${fmt(bLoss)}%; required at least 2pp lower")
                addAcc(2, !cExp.isNaN() && !bExp.isNaN() && cExp >= bExp, "candidate expectancyR=${fmt(cExp)}, baseline=${fmt(bExp)}")
                addAcc(3, cand.tradeCount > 0 && cDd <= bDd + 5.0, "candidate maxDD%=${fmt(cDd)}, baseline=${fmt(bDd)}")
                addAcc(4, oosOk, candOos.describe("candidate"))
                addRej(0, cand.tradeCount == 0, "candidate trades=${cand.tradeCount}")
                addRej(1, cand.tradeCount >= 1 && cLoss >= bLoss + 5.0 && cExp < bExp, "candidate loss rate=${fmt(cLoss)}% vs baseline=${fmt(bLoss)}%, expectancyR ${fmt(cExp)} vs ${fmt(bExp)}")
                addRej(2, oosNeg, candOos.describe("candidate"))
                ok = ok && candOos.tradeCount >= 2
            }
            "VOLATILITY_FILTER" -> {
                addAcc(0, cand.tradeCount >= template.minPrimaryTrades, "candidate trades=${cand.tradeCount}, required=${template.minPrimaryTrades}")
                addAcc(1, cand.tradeCount > 0 && cDd <= bDd - 0.5, "candidate maxDD%=${fmt(cDd)}, baseline=${fmt(bDd)}; required at least 0.5pp lower")
                addAcc(2, cand.netPnl >= base.netPnl * 0.9, "candidate netPnl=${fmt(cand.netPnl)}, baseline=${fmt(base.netPnl)}; required >= 90% of baseline")
                addAcc(3, !cExp.isNaN() && !bExp.isNaN() && cExp >= bExp, "candidate expectancyR=${fmt(cExp)}, baseline=${fmt(bExp)}")
                addAcc(4, oosOk, candOos.describe("candidate"))
                addRej(0, cand.tradeCount == 0, "candidate trades=${cand.tradeCount}")
                addRej(1, cand.tradeCount >= template.minPrimaryTrades && base.tradeCount >= template.minPrimaryTrades && cDd >= bDd, "candidate maxDD%=${fmt(cDd)}, baseline=${fmt(bDd)}")
                addRej(2, oosNeg, candOos.describe("candidate"))
                ok = ok && candOos.tradeCount >= 2
            }
            "MISSED_OPPORTUNITY" -> {
                addAcc(0, cand.tradeCount >= 2, "candidate trades=${cand.tradeCount}, baseline trades=${base.tradeCount}")
                addAcc(1, !cExp.isNaN() && !bExp.isNaN() && cExp >= bExp - 0.02, "candidate expectancyR=${fmt(cExp)}, baseline=${fmt(bExp)}; tolerance -0.02R")
                addAcc(2, cand.netPnl >= base.netPnl * 0.95, "candidate netPnl=${fmt(cand.netPnl)}, baseline=${fmt(base.netPnl)}; required >= 95% of baseline")
                addAcc(3, cand.tradeCount > 0 && cDd <= bDd + 2.0, "candidate maxDD%=${fmt(cDd)}, baseline=${fmt(bDd)}")
                addAcc(4, oosOk, candOos.describe("candidate"))
                addRej(0, cand.tradeCount < base.tradeCount && base.netPnl > cand.netPnl && bExp > cExp + 0.05, "missedTrades=${base.tradeCount - cand.tradeCount}, baseline netPnl=${fmt(base.netPnl)} vs candidate=${fmt(cand.netPnl)}, baseline expectancyR=${fmt(bExp)} vs candidate=${fmt(cExp)}")
                addRej(1, oosNeg, candOos.describe("candidate"))
                ok = ok && candOos.tradeCount >= 2
            }
            "EMA_ALIGNMENT" -> {
                addAcc(0, cand.tradeCount >= template.minPrimaryTrades, "candidate trades=${cand.tradeCount}, required=${template.minPrimaryTrades}")
                addAcc(1, !cExp.isNaN() && !bExp.isNaN() && cExp >= bExp + 0.03, "candidate expectancyR=${fmt(cExp)}, baseline=${fmt(bExp)}; required +0.03R")
                addAcc(2, cand.tradeCount > 0 && cPf >= bPf, "candidate profitFactor=${fmt(cPf)}, baseline=${fmt(bPf)}")
                addAcc(3, cand.tradeCount > 0 && cDd <= bDd + 5.0, "candidate maxDD%=${fmt(cDd)}, baseline=${fmt(bDd)}")
                addAcc(4, oosOk, candOos.describe("candidate"))
                addRej(0, cand.tradeCount == 0, "candidate trades=${cand.tradeCount}")
                addRej(1, cand.tradeCount >= 1 && !cExp.isNaN() && !bExp.isNaN() && cExp < bExp - 0.03, "candidate expectancyR=${fmt(cExp)}, baseline=${fmt(bExp)}")
                addRej(2, oosNeg, candOos.describe("candidate"))
                ok = ok && candOos.tradeCount >= 2
            }
            else -> { // SWEEP_DISPLACEMENT
                addAcc(0, cand.tradeCount >= template.minPrimaryTrades, "candidate trades=${cand.tradeCount}, required=${template.minPrimaryTrades}")
                addAcc(1, !cExp.isNaN() && !bExp.isNaN() && cExp >= bExp + 0.05, "candidate expectancyR=${fmt(cExp)}, baseline=${fmt(bExp)}; required +0.05R")
                addAcc(2, cand.tradeCount > 0 && cPf >= 1.0 && cPf >= bPf, "candidate profitFactor=${fmt(cPf)}, baseline=${fmt(bPf)}")
                addAcc(3, cand.tradeCount > 0 && cDd <= bDd + 5.0, "candidate maxDD%=${fmt(cDd)}, baseline=${fmt(bDd)}")
                addAcc(4, oosOk, candOos.describe("candidate"))
                addRej(0, cand.tradeCount == 0, "candidate trades=${cand.tradeCount}")
                addRej(1, cand.tradeCount >= 1 && !cExp.isNaN() && !bExp.isNaN() && cExp < bExp - 0.05, "candidate expectancyR=${fmt(cExp)}, baseline=${fmt(bExp)}")
                addRej(2, oosNeg, candOos.describe("candidate"))
                ok = ok && candOos.tradeCount >= 2
            }
        }
        val verdict = decide(a, r)
        val summary = buildSummary(
            template,
            verdict,
            "Baseline ${base.describe("full-period")}; candidate ${cand.describe("full-period")}. ${candOos.describe("candidate")}. Missed trade delta (baseline - candidate) = ${base.tradeCount - cand.tradeCount}.",
            a,
            r,
        )
        val metrics = LinkedHashMap<String, Double>()
        putMetrics(metrics, "baseline", base)
        putMetrics(metrics, "candidate", cand)
        putMetrics(metrics, "baseline.oos", baseOos)
        putMetrics(metrics, "candidate.oos", candOos)
        base.report.metrics?.let { m -> metrics["baseline.costTotal"] = m.costAttribution.total; metrics["baseline.grossProfit"] = m.grossProfit }
        cand.report.metrics?.let { m -> metrics["candidate.costTotal"] = m.costAttribution.total; metrics["candidate.grossProfit"] = m.grossProfit }
        metrics["missedTradeDelta"] = (base.tradeCount - cand.tradeCount).toDouble()
        return EvalOutcome(
            verdict = verdict,
            summary = summary,
            acceptanceChecks = a,
            rejectionChecks = r,
            metrics = metrics,
            baselineDetail = base.describe("Baseline") + "\n" + baseOos.describe("Baseline"),
            candidateDetail = cand.describe("Candidate") + "\n" + candOos.describe("Candidate"),
            oosDetail = "Candidate ${candOos.describe("candidate")}; baseline ${baseOos.describe("baseline")}. " + candWfo.testIsolationProof,
            alternativeExplanations = listOf(
                "Observed differences may come from one or two outlier trades rather than a repeatable edge.",
                "Indicator proxies may not represent the intended sweep/displacement/FVG concept.",
                "Synthetic generator structure and small sample size can dominate the result.",
            ),
            remainingUncertainty = listOf(
                "No statistical significance test was applied.",
                "No independent real historical or live out-of-sample dataset is configured.",
                "Single instrument and single synthetic seed; results may not generalize.",
            ),
        )
    }

    private fun evaluateStopModel(template: HypothesisTemplate, context: HypothesisResearchContext): EvalOutcome {
        val baseStrategy = ResearchStrategyFactory.baseTrend()
        val candStrategy = ResearchStrategyFactory.stopModelCandidate(baseStrategy)
        val base = summarize(runBacktest(baseStrategy, context.primarySeries, PositionManagement(), context))
        val cand = summarize(runBacktest(candStrategy, context.primarySeries, PositionManagement(), context))
        val baseOos = summarizeOos(runWfo("baseline", baseStrategy, context.primarySeries, PositionManagement(), context))
        val candOos = summarizeOos(runWfo("candidate", candStrategy, context.primarySeries, PositionManagement(), context))
        val bExp = base.expR ?: Double.NaN
        val cExp = cand.expR ?: Double.NaN
        val bPf = base.profitFactor ?: 0.0
        val cPf = cand.profitFactor ?: 0.0
        val bDd = base.maxDrawdownPct ?: 0.0
        val cDd = cand.maxDrawdownPct ?: 0.0
        val acc = ArrayList<CriterionCheck>()
        val rej = ArrayList<CriterionCheck>()
        fun accAt(i: Int, passed: Boolean, evidence: String) = acc.add(CriterionCheck(template.acceptanceCriteria[i], passed, evidence, "ACCEPTANCE"))
        fun rejAt(i: Int, passed: Boolean, evidence: String) = rej.add(CriterionCheck(template.rejectionCriteria[i], passed, evidence, "REJECTION"))
        accAt(0, cand.tradeCount >= template.minPrimaryTrades, "candidate trades=${cand.tradeCount}, required=${template.minPrimaryTrades}")
        accAt(1, !cExp.isNaN() && !bExp.isNaN() && cExp >= bExp + 0.02, "candidate expectancyR=${fmt(cExp)}, baseline=${fmt(bExp)}; required +0.02R")
        accAt(2, cand.tradeCount > 0 && cPf >= bPf, "candidate profitFactor=${fmt(cPf)}, baseline=${fmt(bPf)}")
        accAt(3, cand.tradeCount > 0 && cDd <= bDd + 3.0, "candidate maxDD%=${fmt(cDd)}, baseline=${fmt(bDd)}")
        val oosOk = candOos.tradeCount >= 2 && (candOos.expectancyR ?: 0.0) > 0.0
        accAt(4, oosOk, candOos.describe("candidate"))
        rejAt(0, cand.tradeCount == 0, "candidate trades=${cand.tradeCount}")
        rejAt(1, cand.tradeCount >= 1 && !cExp.isNaN() && !bExp.isNaN() && cExp < bExp - 0.02, "candidate expectancyR=${fmt(cExp)}, baseline=${fmt(bExp)}")
        rejAt(2, candOos.tradeCount >= 2 && (candOos.expectancyR ?: 0.0) < 0.0, candOos.describe("candidate"))
        val verdict = decide(acc, rej)
        return commonOutcome(
            template, verdict, base, cand, baseOos, candOos,
            "Baseline ${base.describe("full-period")}; candidate ${cand.describe("full-period")}. ${candOos.describe("candidate")}.",
            acc, rej,
            listOf(
                "Wider stops change position size under fixed fractional risk; differences may reflect sizing as well as noise tolerance.",
                "ATR is lagging and one outlier trade can move expectancy.",
            ),
        )
    }

    private fun evaluatePositionManagement(template: HypothesisTemplate, context: HypothesisResearchContext): EvalOutcome {
        val strategy = ResearchStrategyFactory.baseTrend()
        val pm = ResearchStrategyFactory.positionManagementCandidate()
        val base = summarize(runBacktest(strategy, context.primarySeries, PositionManagement(), context))
        val cand = summarize(runBacktest(strategy, context.primarySeries, pm, context))
        val baseOos = summarizeOos(runWfo("baseline", strategy, context.primarySeries, PositionManagement(), context))
        val candOos = summarizeOos(runWfo("candidate", strategy, context.primarySeries, pm, context))
        val bExp = base.expR ?: Double.NaN
        val cExp = cand.expR ?: Double.NaN
        val bDd = base.maxDrawdownPct ?: 0.0
        val cDd = cand.maxDrawdownPct ?: 0.0
        val acc = ArrayList<CriterionCheck>()
        val rej = ArrayList<CriterionCheck>()
        fun accAt(i: Int, passed: Boolean, evidence: String) = acc.add(CriterionCheck(template.acceptanceCriteria[i], passed, evidence, "ACCEPTANCE"))
        fun rejAt(i: Int, passed: Boolean, evidence: String) = rej.add(CriterionCheck(template.rejectionCriteria[i], passed, evidence, "REJECTION"))
        accAt(0, cand.tradeCount >= template.minPrimaryTrades, "candidate trades=${cand.tradeCount}, required=${template.minPrimaryTrades}")
        accAt(1, !cExp.isNaN() && !bExp.isNaN() && cExp >= bExp + 0.02, "candidate expectancyR=${fmt(cExp)}, baseline=${fmt(bExp)}; required +0.02R")
        accAt(2, cand.tradeCount > 0 && cDd <= bDd + 3.0, "candidate maxDD%=${fmt(cDd)}, baseline=${fmt(bDd)}")
        accAt(3, cand.netPnl > 0.0, "candidate netPnl=${fmt(cand.netPnl)}")
        accAt(4, candOos.tradeCount >= 2 && (candOos.expectancyR ?: 0.0) > 0.0, candOos.describe("candidate"))
        rejAt(0, cand.tradeCount == 0, "candidate trades=${cand.tradeCount}")
        rejAt(1, cand.tradeCount >= 1 && !cExp.isNaN() && !bExp.isNaN() && cExp < bExp - 0.02, "candidate expectancyR=${fmt(cExp)}, baseline=${fmt(bExp)}")
        rejAt(2, candOos.tradeCount >= 2 && (candOos.expectancyR ?: 0.0) < 0.0, candOos.describe("candidate"))
        val verdict = decide(acc, rej)
        return commonOutcome(
            template, verdict, base, cand, baseOos, candOos,
            "Baseline ${base.describe("full-period")}; candidate ${cand.describe("full-period")} with partial exit/breakeven/trailing/time exit. ${candOos.describe("candidate")}.",
            acc, rej,
            listOf(
                "Partially closed positions change the R denominator because planned risk is measured on the initial position.",
                "OHLC bars cannot order partial exit, trailing-stop move and stop hit inside one bar reliably.",
            ),
        )
    }

    private fun evaluateWfoStrategy(template: HypothesisTemplate, context: HypothesisResearchContext): EvalOutcome {
        val baseStrategy = ResearchStrategyFactory.baseTrend()
        val candStrategy = ResearchStrategyFactory.structureMomentumCandidate()
        val base = summarize(runBacktest(baseStrategy, context.primarySeries, PositionManagement(), context))
        val cand = summarize(runBacktest(candStrategy, context.primarySeries, PositionManagement(), context))
        val baseWfo = runWfo("baseline", baseStrategy, context.primarySeries, PositionManagement(), context)
        val candWfo = runWfo("candidate", candStrategy, context.primarySeries, PositionManagement(), context)
        val baseOos = summarizeOos(baseWfo)
        val candOos = summarizeOos(candWfo)
        val bExp = base.expR ?: Double.NaN
        val cExp = cand.expR ?: Double.NaN
        val acc = ArrayList<CriterionCheck>()
        val rej = ArrayList<CriterionCheck>()
        fun accAt(i: Int, passed: Boolean, evidence: String) = acc.add(CriterionCheck(template.acceptanceCriteria[i], passed, evidence, "ACCEPTANCE"))
        fun rejAt(i: Int, passed: Boolean, evidence: String) = rej.add(CriterionCheck(template.rejectionCriteria[i], passed, evidence, "REJECTION"))
        accAt(0, cand.tradeCount >= template.minPrimaryTrades, "candidate trades=${cand.tradeCount}, required=${template.minPrimaryTrades}")
        accAt(1, !cExp.isNaN() && !bExp.isNaN() && cExp >= bExp, "candidate expectancyR=${fmt(cExp)}, baseline=${fmt(bExp)}")
        accAt(2, candOos.verdict == WalkForwardVerdict.RESEARCH_SUPPORTED && candOos.tradeCount >= 2, candOos.describe("candidate"))
        accAt(3, candOos.tradeCount >= 2 && (candOos.expectancyR ?: Double.NaN) > 0.0 && (baseOos.expectancyR == null || (candOos.expectancyR ?: Double.NaN) >= baseOos.expectancyR!!), "candidate OOS expectancyR=${fmt(candOos.expectancyR)}, baseline OOS expectancyR=${fmt(baseOos.expectancyR)}")
        accAt(4, candOos.tradeCount >= 2 && (candOos.maxDrawdownPct ?: 100.0) <= 30.0, "candidate OOS maxDD%=${fmt(candOos.maxDrawdownPct)}; constraint 30%")
        rejAt(0, cand.tradeCount == 0, "candidate trades=${cand.tradeCount}")
        rejAt(1, candOos.tradeCount >= 2 && (candOos.expectancyR ?: 0.0) <= 0.0, candOos.describe("candidate"))
        rejAt(2, candOos.tradeCount >= 2 && (candOos.maxDrawdownPct ?: 0.0) > 30.0, candOos.describe("candidate"))
        val verdict = decide(acc, rej)
        return commonOutcome(
            template, verdict, base, cand, baseOos, candOos,
            "Baseline ${base.describe("full-period")}; candidate ${cand.describe("full-period")}. ${candOos.describe("candidate")}; ${baseOos.describe("baseline")}.",
            acc, rej,
            listOf(
                "Walk-forward thresholds and folds were fixed before the run; a different window configuration could yield a different verdict.",
                "Only one synthetic instrument and one data seed were used.",
            ),
        )
    }

    private fun evaluateTemplateRegime(template: HypothesisTemplate, context: HypothesisResearchContext): EvalOutcome {
        val regime = template.targetRegime.ifBlank { RegimeClassifier.TRENDING_UP }
        val baselineStrategy = ResearchStrategyFactory.quantTemplateBaseline()
        val candidateStrategy = ResearchStrategyFactory.ictTemplateCandidate()
        val baseFull = runBacktest(baselineStrategy, context.primarySeries, PositionManagement(), context)
        val candFull = runBacktest(candidateStrategy, context.primarySeries, PositionManagement(), context)
        val baseTrades = baseFull.trades.filter { it.entryRegime == regime }
        val candTrades = candFull.trades.filter { it.entryRegime == regime }
        val base = summarizeSubset(baseFull, baseTrades, context.initialEquity)
        val cand = summarizeSubset(candFull, candTrades, context.initialEquity)
        val baseOos = summarizeOos(runWfo("baseline", baselineStrategy, context.primarySeries, PositionManagement(), context), regime)
        val candOos = summarizeOos(runWfo("candidate", candidateStrategy, context.primarySeries, PositionManagement(), context), regime)
        val acc = ArrayList<CriterionCheck>()
        val rej = ArrayList<CriterionCheck>()
        fun accAt(i: Int, passed: Boolean, evidence: String) = acc.add(CriterionCheck(template.acceptanceCriteria[i], passed, evidence, "ACCEPTANCE"))
        fun rejAt(i: Int, passed: Boolean, evidence: String) = rej.add(CriterionCheck(template.rejectionCriteria[i], passed, evidence, "REJECTION"))
        val bExp = base.expR ?: Double.NaN
        val cExp = cand.expR ?: Double.NaN
        accAt(0, cand.tradeCount >= template.minPrimaryTrades, "candidate $regime trades=${cand.tradeCount}, required=${template.minPrimaryTrades}")
        accAt(1, base.tradeCount >= template.minPrimaryTrades, "baseline $regime trades=${base.tradeCount}, required=${template.minPrimaryTrades}")
        accAt(2, !cExp.isNaN() && !bExp.isNaN() && cExp >= bExp + 0.05, "candidate $regime expectancyR=${fmt(cExp)}, baseline=${fmt(bExp)}; required +0.05R")
        accAt(3, cand.netPnl > base.netPnl, "candidate $regime netPnl=${fmt(cand.netPnl)}, baseline=${fmt(base.netPnl)}")
        accAt(4, candOos.tradeCount >= 2 && (candOos.expectancyR ?: 0.0) > 0.0, candOos.describe("candidate $regime"))
        rejAt(0, cand.tradeCount >= template.minPrimaryTrades && base.tradeCount >= template.minPrimaryTrades && !cExp.isNaN() && !bExp.isNaN() && cExp < bExp - 0.05, "candidate $regime expectancyR=${fmt(cExp)}, baseline=${fmt(bExp)}")
        rejAt(1, candOos.tradeCount >= 2 && (candOos.expectancyR ?: 0.0) < 0.0, candOos.describe("candidate $regime"))
        val verdict = decide(acc, rej)
        val outcome = commonOutcome(
            template, verdict, base, cand, baseOos, candOos,
            "Regime $regime. Baseline ${baselineStrategy.id} ${base.describe("regime-filtered full-period")}; candidate ${candidateStrategy.id} ${cand.describe("regime-filtered full-period")}. ${candOos.describe("candidate $regime")}; ${baseOos.describe("baseline $regime")}. Templates: baseline builtin.quant_flow, candidate builtin.ict_pro (chart configuration labels; execution unaffected).",
            acc, rej,
            listOf(
                "Chart templates only change visual/workspace configuration; no causal template effect can be isolated.",
                "TRENDING_UP is a causal ADX/EMA label and may be misclassified around turning points.",
                "Regime-filtered trade counts are small.",
            ),
        )
        return outcome.copy(
            metrics = outcome.metrics + mapOf(
                "baseline.regimeTradeCount" to base.tradeCount.toDouble(),
                "candidate.regimeTradeCount" to cand.tradeCount.toDouble(),
            ),
        )
    }

    private fun summarizeSubset(report: BacktestLabReport, trades: List<SimulatedTrade>, initialEquity: Double): BacktestSummary {
        val m = subsetMetrics(trades, initialEquity)
        return BacktestSummary(
            report = report,
            tradeCount = trades.size,
            netPnl = trades.sumOf { it.netPnl },
            expR = m.expectancyR,
            profitFactor = m.profitFactor,
            maxDrawdownPct = m.maxDrawdownPct,
            winRatePct = m.winRatePct,
            lossRatePct = m.lossRatePct,
            netReturnPct = m.netReturnPct,
            trades = trades,
        )
    }

    private fun evaluateTimeframes(template: HypothesisTemplate, context: HypothesisResearchContext): EvalOutcome {
        val required = listOf(Timeframe.M5, Timeframe.M15, Timeframe.H1, Timeframe.H4)
        val strategy = ResearchStrategyFactory.baseTrend()
        val missing = ArrayList<String>()
        val perTf = LinkedHashMap<String, BacktestSummary>()
        for (tf in required) {
            val series = context.seriesByTimeframe[tf] ?: if (context.primarySeries.timeframe == tf) context.primarySeries else null
            if (series == null) {
                missing.add("No ${tf.label} synthetic series supplied for timeframe comparison.")
                perTf[tf.label] = summarize(runBacktest(strategy, context.primarySeries.copy(timeframe = tf, candles = emptyList()), PositionManagement(), context))
            } else {
                perTf[tf.label] = summarize(runBacktest(strategy, series, PositionManagement(), context))
            }
        }
        val primaryWfo = runWfo("strategy", strategy, context.primarySeries, PositionManagement(), context)
        val oos = summarizeOos(primaryWfo)
        val withEnough = perTf.filterValues { it.tradeCount >= 2 }
        val exps = withEnough.values.mapNotNull { it.expR }
        val range = if (exps.size >= 2) exps.max() - exps.min() else null
        val best = withEnough.entries.maxByOrNull { it.value.expR ?: Double.NEGATIVE_INFINITY }?.key
        val worst = withEnough.entries.minByOrNull { it.value.expR ?: Double.POSITIVE_INFINITY }?.key
        val acc = ArrayList<CriterionCheck>()
        val rej = ArrayList<CriterionCheck>()
        fun accAt(i: Int, passed: Boolean, evidence: String) = acc.add(CriterionCheck(template.acceptanceCriteria[i], passed, evidence, "ACCEPTANCE"))
        fun rejAt(i: Int, passed: Boolean, evidence: String) = rej.add(CriterionCheck(template.rejectionCriteria[i], passed, evidence, "REJECTION"))
        val tfList = perTf.entries.joinToString("; ") { (tf, s) -> "$tf: trades=${s.tradeCount}, expectancyR=${fmt(s.expR)}, netPnl=${fmt(s.netPnl)}" }
        accAt(0, missing.isEmpty() && withEnough.size == 4, "timeframes with >=2 trades: ${withEnough.keys.joinToString()}; missing: ${missing.joinToString { it }}; all: $tfList")
        accAt(1, range != null && range >= 0.10, "expectancyR range across eligible timeframes=${fmt(range)}; required >= 0.10R")
        accAt(2, best != null && worst != null && best != worst, "best=$best worst=$worst")
        accAt(3, oos.tradeCount >= 2 && (oos.expectancyR ?: 0.0) > 0.0, oos.describe("primary ${context.primarySeries.timeframe.label}"))
        rejAt(0, withEnough.size < 2, "timeframes with >=2 trades: ${withEnough.keys.joinToString()}")
        rejAt(1, missing.isEmpty() && withEnough.size == 4 && range != null && range < 0.05, "expectancyR range=${fmt(range)} < 0.05R across all four timeframes")
        val verdict = decide(acc, rej)
        val detail = perTf.entries.joinToString("\n") { (tf, s) -> "${s.describe("TF $tf")}" }
        val evidenceText = buildString {
            append("Timeframes: $tfList. ")
            append("Best=$best, worst=$worst, rangeR=${fmt(range)}. ")
            append("Primary OOS: ${oos.describe("primary")}. ")
            if (missing.isNotEmpty()) append("Missing data: ${missing.joinToString(" ")}")
        }
        val summary = buildSummary(template, verdict, evidenceText, acc, rej)
        val metrics = LinkedHashMap<String, Double>()
        perTf.forEach { (tf, s) -> putMetrics(metrics, "tf.$tf", s) }
        range?.let { metrics["expectancyRRange"] = it }
        putMetrics(metrics, "primary.oos", oos)
        return EvalOutcome(
            verdict = verdict,
            summary = summary,
            acceptanceChecks = acc,
            rejectionChecks = rej,
            metrics = metrics,
            baselineDetail = "Reference timeframe H1. " + (perTf["1H"]?.describe("TF 1H") ?: "1H not supplied."),
            candidateDetail = detail,
            oosDetail = oos.describe("primary timeframe") + " " + primaryWfo.testIsolationProof,
            alternativeExplanations = listOf(
                "Differences may come from different random synthetic series per timeframe rather than a true timeframe effect.",
                "Trade counts per timeframe are small and sensitive to the warm-up period.",
            ),
            remainingUncertainty = listOf(
                "Synthetic series across timeframes are generated independently, not resampled from one price path.",
                "No live or licensed multi-timeframe history is configured.",
            ),
            extraLimitations = missing,
        )
    }

    private fun evaluateLossRegime(template: HypothesisTemplate, context: HypothesisResearchContext): EvalOutcome {
        val strategy = ResearchStrategyFactory.baseTrend()
        val report = runBacktest(strategy, context.primarySeries, PositionManagement(), context)
        val base = summarize(report)
        val losses = report.trades.filter { it.netPnl < 0.0 }
        val grossLoss = abs(losses.sumOf { it.netPnl })
        val lossByRegime = losses.groupBy { it.entryRegime }
        val regimeLoss = lossByRegime.mapValues { (_, list) -> abs(list.sumOf { it.netPnl }) }
        val worstEntry = regimeLoss.maxByOrNull { it.value }
        val worstRegime = worstEntry?.key
        val share = if (grossLoss > 0.0 && worstEntry != null) worstEntry.value / grossLoss else null
        val allByRegime = report.trades.groupBy { it.entryRegime }
        val worstNet = worstRegime?.let { r -> allByRegime[r]?.sumOf { it.netPnl } ?: 0.0 } ?: 0.0
        val acc = ArrayList<CriterionCheck>()
        val rej = ArrayList<CriterionCheck>()
        fun accAt(i: Int, passed: Boolean, evidence: String) = acc.add(CriterionCheck(template.acceptanceCriteria[i], passed, evidence, "ACCEPTANCE"))
        fun rejAt(i: Int, passed: Boolean, evidence: String) = rej.add(CriterionCheck(template.rejectionCriteria[i], passed, evidence, "REJECTION"))
        val breakdown = allByRegime.entries.joinToString("; ") { (regime, list) ->
            val net = list.sumOf { it.netPnl }
            val loss = abs(list.filter { it.netPnl < 0.0 }.sumOf { it.netPnl })
            "$regime: trades=${list.size}, netPnl=${fmt(net)}, grossLoss=${fmt(loss)}, lossShare=${fmt(if (grossLoss > 0.0) loss / grossLoss * 100.0 else 0.0)}%"
        }
        accAt(0, losses.size >= 3, "losing trades=${losses.size}, required >= 3")
        accAt(1, share != null && share >= 0.60, "worst regime=$worstRegime, gross-loss share=${share?.let { fmt(it * 100.0) }}%; required >= 60%")
        accAt(2, worstRegime != null && worstNet < 0.0, "worst regime netPnl=${fmt(worstNet)}")
        rejAt(0, losses.size >= 3 && share != null && share <= 0.40, "worst regime gross-loss share=${share?.let { fmt(it * 100.0) }}% (<= 40%)")
        val verdict = decide(acc, rej)
        val evidence = if (losses.isEmpty()) "No losing trades; no loss concentration can be measured." else
            "Losing trades=${losses.size}, grossLoss=${fmt(grossLoss)}, worst regime=${worstRegime ?: "none"} with share=${share?.let { fmt(it * 100.0) } ?: "n/a"}% and netPnl=${fmt(worstNet)}. Breakdown: $breakdown."
        val summary = buildSummary(template, verdict, evidence, acc, rej)
        val metrics = LinkedHashMap<String, Double>()
        putMetrics(metrics, "baseline", base)
        share?.let { metrics["worstLossRegimeShare"] = it }
        metrics["worstRegimeNetPnl"] = worstNet
        metrics["losingTradeCount"] = losses.size.toDouble()
        allByRegime.forEach { (r, list) -> metrics["regime.${r}.netPnl"] = list.sumOf { it.netPnl }; metrics["regime.${r}.trades"] = list.size.toDouble() }
        return EvalOutcome(
            verdict = verdict,
            summary = summary,
            acceptanceChecks = acc,
            rejectionChecks = rej,
            metrics = metrics,
            baselineDetail = base.describe("Analysed full-period") + " Breakdown: $breakdown",
            candidateDetail = "Diagnostic only; no candidate strategy was run.",
            oosDetail = "No out-of-sample test is required for a descriptive loss diagnostic. Regime association is not causation.",
            alternativeExplanations = listOf(
                "One large losing trade can dominate a regime's loss share.",
                "Regime labels from ADX/EMA may lag turning points, so the 'worst regime' can reflect label timing rather than a causal condition.",
                "Costs, gaps and position sizing can explain losses without the regime causing them.",
            ),
            remainingUncertainty = listOf(
                "Root cause is unknown for individual losses until Failure Intelligence inspects the trades.",
                "Sample is synthetic and small; no significance test is applied.",
            ),
        )
    }

    private fun commonOutcome(
        template: HypothesisTemplate,
        verdict: HypothesisVerdict,
        base: BacktestSummary,
        cand: BacktestSummary,
        baseOos: OosSummary,
        candOos: OosSummary,
        evidenceText: String,
        acc: List<CriterionCheck>,
        rej: List<CriterionCheck>,
        alternatives: List<String>,
    ): EvalOutcome {
        val summary = buildSummary(template, verdict, evidenceText, acc, rej)
        val metrics = LinkedHashMap<String, Double>()
        putMetrics(metrics, "baseline", base)
        putMetrics(metrics, "candidate", cand)
        putMetrics(metrics, "baseline.oos", baseOos)
        putMetrics(metrics, "candidate.oos", candOos)
        return EvalOutcome(
            verdict = verdict,
            summary = summary,
            acceptanceChecks = acc,
            rejectionChecks = rej,
            metrics = metrics,
            baselineDetail = base.describe("Baseline") + "\n" + baseOos.describe("Baseline"),
            candidateDetail = cand.describe("Candidate") + "\n" + candOos.describe("Candidate"),
            oosDetail = "${candOos.describe("Candidate")}; ${baseOos.describe("Baseline")}. Frozen-validation and isolated-test walk-forward rules apply; see walk-forward diagnostics in experiment evidence.",
            alternativeExplanations = alternatives,
            remainingUncertainty = listOf(
                "No statistical significance test or multiple-testing correction was applied.",
                "No independent real historical or live out-of-sample dataset is configured; synthetic only.",
                "Single instrument, single seed, small samples: results may not generalize and never auto-promote a strategy.",
            ),
        )
    }

    private fun decide(acceptance: List<CriterionCheck>, rejection: List<CriterionCheck>): HypothesisVerdict = when {
        rejection.any { it.passed } -> HypothesisVerdict.REJECTED
        acceptance.isNotEmpty() && acceptance.all { it.passed } -> HypothesisVerdict.ACCEPTED
        else -> HypothesisVerdict.INCONCLUSIVE
    }

    private fun buildSummary(
        template: HypothesisTemplate,
        verdict: HypothesisVerdict,
        evidence: String,
        acceptance: List<CriterionCheck>,
        rejection: List<CriterionCheck>,
    ): String {
        val failedAcc = acceptance.count { !it.passed }
        val trigRej = rejection.count { it.passed }
        return "[$verdict] ${template.question} Evidence: $evidence Checks: ${acceptance.size - failedAcc}/${acceptance.size} acceptance passed, $trigRej rejection rule(s) triggered. " +
            "Research result only; no strategy version is promoted automatically."
    }

    private fun putMetrics(target: MutableMap<String, Double>, prefix: String, s: BacktestSummary) {
        target["$prefix.trades"] = s.tradeCount.toDouble()
        target["$prefix.netPnl"] = s.netPnl
        s.expR?.let { target["$prefix.expectancyR"] = it }
        s.profitFactor?.let { target["$prefix.profitFactor"] = it }
        s.maxDrawdownPct?.let { target["$prefix.maxDrawdownPct"] = it }
        s.winRatePct?.let { target["$prefix.winRatePct"] = it }
        s.netReturnPct?.let { target["$prefix.netReturnPct"] = it }
        s.report.metrics?.let { m ->
            target["$prefix.costTotal"] = m.costAttribution.total
            target["$prefix.grossProfit"] = m.grossProfit
        }
    }

    private fun putMetrics(target: MutableMap<String, Double>, prefix: String, o: OosSummary) {
        target["$prefix.testWindows"] = o.evaluatedWindows.toDouble()
        target["$prefix.trades"] = o.tradeCount.toDouble()
        target["$prefix.netPnl"] = o.netProfit
        o.expectancyR?.let { target["$prefix.expectancyR"] = it }
        o.profitFactor?.let { target["$prefix.profitFactor"] = it }
        o.maxDrawdownPct?.let { target["$prefix.maxDrawdownPct"] = it }
        o.compoundedReturnPct?.let { target["$prefix.compoundedReturnPct"] = it }
    }

    private fun sha256(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    companion object {
        private fun fmt(v: Double?): String = v?.let { if (it.isNaN() || it.isInfinite()) "n/a" else "%.4f".format(Locale.ROOT, it) } ?: "n/a"
    }
}
