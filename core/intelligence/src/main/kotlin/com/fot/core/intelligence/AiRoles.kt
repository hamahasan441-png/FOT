package com.fot.core.intelligence

/**
 * The 17 bounded, non-redundant analytical roles of the FOT market-intelligence layer.
 *
 * In Phase 2.1 no AI provider or model is configured (D13-06 / D13-07 remain UNDECIDED).
 * A role therefore never claims to have run a language model: deterministic local rule roles run
 * in-process and are labelled [RoleRunStatus.RAN_RULES]; roles whose mandate needs an external,
 * licensed or learned source are labelled [RoleRunStatus.NOT_CONFIGURED] or
 * [RoleRunStatus.SKIPPED_NO_DATA] and explain why.
 */
enum class AiRoleId {
    CHIEF_INTELLIGENCE_ORCHESTRATOR,
    MARKET_PERCEPTION,
    MARKET_REGIME_ANALYST,
    MARKET_STRUCTURE_ANALYST,
    ICT_SMC_ANALYST,
    PATTERN_INTELLIGENCE,
    TREND_MOMENTUM_ANALYST,
    VOLATILITY_ANALYST,
    VOLUME_FLOW_ANALYST,
    MACRO_CONTEXT_ANALYST,
    CROSS_ASSET_ANALYST,
    STRATEGY_RESEARCHER,
    QUANT_STATISTICIAN,
    RISK_INTELLIGENCE,
    ADVERSARIAL_CRITIC,
    LEARNING_INTELLIGENCE,
    FINAL_DECISION_ENGINE,
}

enum class RoleRunStatus(val label: String) {
    RAN_RULES("Ran deterministic local rules (no AI model)"),
    SKIPPED_NO_DATA("Skipped — required input data not available"),
    NOT_CONFIGURED("Not configured — external source/provider unavailable"),
    FAILED("Failed — output withheld"),
}

/**
 * Schema and contract of one analytical role. Every role names its inputs, output schema,
 * responsibility and failure behaviour so that missing data or missing providers degrade
 * explicitly instead of fabricating results.
 */
data class RoleSpec(
    val id: AiRoleId,
    val title: String,
    val inputs: List<String>,
    val outputSchema: List<String>,
    val responsibility: String,
    val failureBehavior: String,
)

/** Result of one role for one analysis. Model-based roles never report [RoleRunStatus.RAN_RULES] in Phase 2.1. */
data class RoleRunResult(
    val roleId: AiRoleId,
    val status: RoleRunStatus,
    val providerLabel: String,
    val outputSummary: String,
    val evidenceRefs: List<String> = emptyList(),
)

/** The single authority that defines the 17 FOT analytical roles. */
object AiRoleCatalog {
    val roles: List<RoleSpec> = listOf(
        RoleSpec(
            id = AiRoleId.CHIEF_INTELLIGENCE_ORCHESTRATOR,
            title = "Chief Intelligence Orchestrator",
            inputs = listOf("RoleRunResult list", "AnalysisProvenance", "RiskVetoDecision"),
            outputSchema = listOf("analysis_id", "role_status_summary", "warnings", "final_routing_reason"),
            responsibility = "Coordinate role execution order, record honest run status for every role, and refuse to emit a directional decision when mandatory inputs or the risk gate are missing.",
            failureBehavior = "If any mandatory role is missing or the risk gate vetoes, final decision becomes NO_DECISION or WAIT and the reason is written into finalDecisionReason.",
        ),
        RoleSpec(
            id = AiRoleId.MARKET_PERCEPTION,
            title = "Market Perception",
            inputs = listOf("Candles (OHLCV)", "Instrument symbol", "Timeframe"),
            outputSchema = listOf("last_close", "price_range", "regime", "summary", "evidence_refs"),
            responsibility = "Summarize observable price facts (last close, recent range, trend vs range character) without prediction or advice.",
            failureBehavior = "With fewer than 30 bars or invalid OHLC the role is SKIPPED_NO_DATA and no perception claim is emitted.",
        ),
        RoleSpec(
            id = AiRoleId.MARKET_REGIME_ANALYST,
            title = "Market Regime Analyst",
            inputs = listOf("ADX (adx, plus_di, minus_di)", "EMA relationship", "ATR", "Candles"),
            outputSchema = listOf("regime", "regime_confidence_label", "evidence_refs"),
            responsibility = "Classify the current regime as trending, transitional, range/low directional strength, or insufficient data using deterministic rules; never labels the classification calibrated.",
            failureBehavior = "Without enough bars the role is SKIPPED_NO_DATA and regime is reported as 'Not evaluated'.",
        ),
        RoleSpec(
            id = AiRoleId.MARKET_STRUCTURE_ANALYST,
            title = "Market Structure Analyst",
            inputs = listOf("Candles", "Swing highs/lows (2-bar fractal, confirmed only)"),
            outputSchema = listOf("swing_highs", "swing_lows", "structure_bias", "evidence_refs"),
            responsibility = "Report confirmed swing points and HH/HL/LH/LL structure labels as deterministic observations.",
            failureBehavior = "With insufficient bars the role is SKIPPED_NO_DATA; unconfirmed swings are never reported as confirmed.",
        ),
        RoleSpec(
            id = AiRoleId.ICT_SMC_ANALYST,
            title = "ICT / SMC Analyst",
            inputs = listOf("Candles", "Swing points", "Liquidity levels"),
            outputSchema = listOf("heuristic_patterns", "liquidity_levels", "confirmation_status", "evidence_refs"),
            responsibility = "Report rule-based ICT/SMC style observations (fair-value-gap candidates, liquidity targets) as provisional heuristics with explicit rules and confirmation status; never as objective facts.",
            failureBehavior = "If bars are insufficient the role is SKIPPED_NO_DATA; with no detected setup it reports 'no qualified setup' without inventing one.",
        ),
        RoleSpec(
            id = AiRoleId.PATTERN_INTELLIGENCE,
            title = "Pattern Intelligence",
            inputs = listOf("Candles", "ATR", "EMA/SMA"),
            outputSchema = listOf("patterns", "pattern_confidence", "confirmed_flag", "evidence_refs"),
            responsibility = "Detect simple chart patterns (FVG candidate, pullback, consolidation) with rule definitions and confirmed/provisional status.",
            failureBehavior = "When no rule matches, emits no pattern overlays; patternConfidence is null rather than guessed.",
        ),
        RoleSpec(
            id = AiRoleId.TREND_MOMENTUM_ANALYST,
            title = "Trend and Momentum Analyst",
            inputs = listOf("EMA (ema)", "SMA (sma)", "MACD (macd, signal, histogram)", "RSI (rsi)", "Candles"),
            outputSchema = listOf("trend_direction", "rule_score_bullish", "rule_score_bearish", "evidence_refs"),
            responsibility = "Score trend and momentum agreement with explicit indicator references; scores are uncalibrated heuristic rule points, not win probabilities.",
            failureBehavior = "Missing indicator series fall back to documented local EMA/SMA/MACD/RSI formulas; with insufficient bars the role is SKIPPED_NO_DATA.",
        ),
        RoleSpec(
            id = AiRoleId.VOLATILITY_ANALYST,
            title = "Volatility Analyst",
            inputs = listOf("ATR (atr)", "Bollinger Bands (bollinger)", "Candles"),
            outputSchema = listOf("atr", "atr_percent_of_price", "volatility_label", "evidence_refs"),
            responsibility = "Report ATR-based volatility and Bollinger width as inputs for stop placement and risk warnings.",
            failureBehavior = "With insufficient bars the role is SKIPPED_NO_DATA; zero-range data is reported as degenerate volatility (WARNING).",
        ),
        RoleSpec(
            id = AiRoleId.VOLUME_FLOW_ANALYST,
            title = "Volume and Flow Analyst",
            inputs = listOf("Candle volume", "OBV (obv)", "Volume (volume)"),
            outputSchema = listOf("volume_semantics", "relative_volume", "obv_slope", "evidence_refs"),
            responsibility = "Describe volume and OBV behaviour while stating the volume semantics (synthetic fixture volume or broker tick volume is never described as centralized exchange volume).",
            failureBehavior = "If the feed has no volume data the role is SKIPPED_NO_DATA; true order-flow/delta/footprint analysis is NOT AVAILABLE from OHLCV.",
        ),
        RoleSpec(
            id = AiRoleId.MACRO_CONTEXT_ANALYST,
            title = "Macro Context Analyst",
            inputs = listOf("Economic calendar feed", "Macro data feed"),
            outputSchema = listOf("event_risk", "macro_context", "data_quality"),
            responsibility = "Assess macro and event risk only when a licensed calendar/macro feed is configured.",
            failureBehavior = "NOT_CONFIGURED in Phase 2.1 (no calendar/macro provider, D13 decisions open); emits missing-evidence markers and never invents events.",
        ),
        RoleSpec(
            id = AiRoleId.CROSS_ASSET_ANALYST,
            title = "Cross-Asset Analyst",
            inputs = listOf("Aligned series for correlated instruments", "Correlation/beta statistics"),
            outputSchema = listOf("correlations", "relative_strength", "cross_asset_regime"),
            responsibility = "Compare correlated assets only when aligned cross-asset feeds are provided.",
            failureBehavior = "NOT_CONFIGURED unless multi-symbol aligned data is supplied; this single-symbol engine reports it as missing context.",
        ),
        RoleSpec(
            id = AiRoleId.STRATEGY_RESEARCHER,
            title = "Strategy Researcher",
            inputs = listOf("StrategyDefinition version", "Attached strategy version identifier"),
            outputSchema = listOf("strategy_version", "rule_fit", "weaknesses", "evidence_refs"),
            responsibility = "Connect the analysis to a versioned strategy definition when one is attached to the request.",
            failureBehavior = "NOT_CONFIGURED when no strategy version is bound to the analysis; never invents strategy validation results.",
        ),
        RoleSpec(
            id = AiRoleId.QUANT_STATISTICIAN,
            title = "Quant Statistician",
            inputs = listOf("Candles", "Candle timestamps", "Volume availability"),
            outputSchema = listOf("bar_count", "data_quality_score", "integrity_checks", "calibration_status"),
            responsibility = "Validate OHLC integrity, bar count and data quality; state explicitly that win-probability calibration is withheld (no sample).",
            failureBehavior = "Always runs; invalid data yields dataQualityScore 0 and a BLOCKED risk input.",
        ),
        RoleSpec(
            id = AiRoleId.RISK_INTELLIGENCE,
            title = "Risk Intelligence",
            inputs = listOf("DataQualityScore", "ATR volatility", "Directional conflict", "Risk policy version"),
            outputSchema = listOf("risk_verdict", "reasons", "vetoed", "policy_version"),
            responsibility = "Produce a deterministic risk verdict (PASS/WARNING/BLOCKED/UNKNOWN) that holds veto authority over final decisions.",
            failureBehavior = "Unknown or insufficient inputs produce UNKNOWN/BLOCKED with vetoed=true; UNKNOWN never counts as PASS.",
        ),
        RoleSpec(
            id = AiRoleId.ADVERSARIAL_CRITIC,
            title = "Adversarial Critic",
            inputs = listOf("Scenario list", "Opposite-direction rule scores", "Evidence list"),
            outputSchema = listOf("counter_evidence", "contradiction_refs", "critique"),
            responsibility = "Argue against the leading scenario, surface contradicting or missing evidence, and block overconfident conclusions.",
            failureBehavior = "Always runs; when evidence is absent it records insufficient-evidence critique instead of silent approval.",
        ),
        RoleSpec(
            id = AiRoleId.LEARNING_INTELLIGENCE,
            title = "Learning Intelligence",
            inputs = listOf("Decision outcomes", "Calibration records", "Learning memory store"),
            outputSchema = listOf("calibration_samples", "learned_adjustments", "outcome_feedback"),
            responsibility = "Adjust confidence only from recorded outcomes and calibration evidence.",
            failureBehavior = "NOT_CONFIGURED in Phase 2.1 (no learned/calibrated memory store); therefore estimatedWinProbability is always withheld.",
        ),
        RoleSpec(
            id = AiRoleId.FINAL_DECISION_ENGINE,
            title = "Final Decision Engine",
            inputs = listOf("Scenarios", "RiskVetoDecision", "Selected scenario", "Data quality"),
            outputSchema = listOf("final_decision", "final_decision_reason", "actionable_for_live_trading"),
            responsibility = "Emit ENTER only when evidence is sufficient, a scenario is selected, risk does not veto, and the deployment mode permits action. Never overrides a risk veto.",
            failureBehavior = "In Phase 2.1 demo mode the engine never emits ENTER: valid directional bias yields WAIT, vetoed or no-trade conditions yield NO_DECISION/WAIT, and the reason is mandatory.",
        ),
    )

    private val byId: Map<AiRoleId, RoleSpec> = roles.associateBy { it.id }

    fun spec(id: AiRoleId): RoleSpec = byId.getValue(id)

    val roleIds: List<AiRoleId> get() = roles.map { it.id }
}
