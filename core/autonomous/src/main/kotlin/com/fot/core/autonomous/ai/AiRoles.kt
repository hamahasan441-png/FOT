package com.fot.core.autonomous.ai

import kotlinx.serialization.Serializable

/**
 * 23 bounded logical intelligence roles. They are deterministic responsibilities in this build;
 * no external AI model or provider credential is configured.
 */
@Serializable
enum class AiRole(
    val title: String,
    val responsibility: String,
    val evidenceRequirements: List<String>,
    val externalDataRequired: Boolean = false,
) {
    CHIEF_INTELLIGENCE_ORCHESTRATOR(
        "Chief Intelligence Orchestrator",
        "Coordinate bounded role outputs, keep evidence links and never promote a strategy without explicit human approval.",
        listOf("market_observation", "risk_evaluation", "learning_context"),
    ),
    MARKET_PERCEPTION_AI(
        "Market Perception AI",
        "Summarize observed market state from point-in-time observer evidence without adding unsupported facts.",
        listOf("market_observation"),
    ),
    MARKET_STRUCTURE_AI(
        "Market Structure AI",
        "Interpret confirmed swing structure, BOS, CHoCH and MSS evidence as a rule-based hypothesis, not a fact.",
        listOf("market_observation", "structure_evidence"),
    ),
    ICT_SMC_AI(
        "ICT/SMC AI",
        "Review FVG, order block, liquidity and displacement observations while marking them as subjective interpretations.",
        listOf("market_observation", "smc_evidence"),
    ),
    INDICATOR_INTELLIGENCE_AI(
        "Indicator Intelligence AI",
        "Interpret supplied indicator values, warm-up state and lag limitations.",
        listOf("indicator_values", "market_observation"),
    ),
    QUANTITATIVE_RESEARCH_AI(
        "Quantitative Research AI",
        "Frame measurable research questions and compare baseline versus candidate evidence without changing hypotheses after results.",
        listOf("experiment_record", "hypothesis"),
    ),
    MARKET_REGIME_AI(
        "Market Regime AI",
        "Report the causal regime label and its rule assumptions; do not present regime labels as objective facts.",
        listOf("market_observation", "regime_label"),
    ),
    PATTERN_RECOGNITION_AI(
        "Pattern Recognition AI",
        "Summarize deterministic pattern evidence with confirmation state and invalidation.",
        listOf("market_observation", "pattern_evidence"),
    ),
    ORDER_FLOW_AI(
        "Order Flow AI",
        "Interpret genuine order-flow or centralized order-book data when a provider exists; otherwise report NOT CONFIGURED.",
        listOf("market_observation", "order_flow_data"),
        externalDataRequired = true,
    ),
    MACRO_INTELLIGENCE_AI(
        "Macro Intelligence AI",
        "Interpret macro and external event data when configured; otherwise report NOT CONFIGURED and unknown event risk.",
        listOf("market_observation", "macro_data"),
        externalDataRequired = true,
    ),
    CROSS_ASSET_AI(
        "Cross-Asset AI",
        "Interpret aligned cross-asset correlation evidence when valid data exists; never invent correlations.",
        listOf("market_observation", "cross_asset_data"),
    ),
    STRATEGY_RESEARCH_AI(
        "Strategy Research AI",
        "Propose bounded, typed strategy variants with explicit parent version, rationale and known weaknesses.",
        listOf("strategy_definition", "hypothesis"),
    ),
    BACKTESTING_INTELLIGENCE_AI(
        "Backtesting Intelligence AI",
        "Interpret Backtest Lab metrics with cost attribution, sample-size and execution-assumption caveats.",
        listOf("backtest_report"),
    ),
    WALK_FORWARD_INTELLIGENCE_AI(
        "Walk-Forward Intelligence AI",
        "Interpret walk-forward stability, degradation, isolated test results and overfitting warnings.",
        listOf("walk_forward_report"),
    ),
    FAILURE_ANALYSIS_AI(
        "Failure Analysis AI",
        "Summarize evidence-linked failure findings and state when root cause is unknown and more evidence is required.",
        listOf("failure_report"),
    ),
    SUCCESS_PATTERN_AI(
        "Success Pattern AI",
        "Summarize winning-trade patterns as unvalidated hypotheses; a winning trade never proves a strategy is good.",
        listOf("success_report"),
    ),
    HYPOTHESIS_DISCOVERY_AI(
        "Hypothesis Discovery AI",
        "Generate or prioritize measurable hypotheses with acceptance/rejection criteria using observer and failure evidence.",
        listOf("market_observation", "failure_report"),
    ),
    LEARNING_INTELLIGENCE_AI(
        "Learning Intelligence AI",
        "Summarize persisted learning records and evidence; never fabricate counts or success statistics.",
        listOf("learning_records", "experiment_record"),
    ),
    TEMPLATE_INTELLIGENCE_AI(
        "Template Intelligence AI",
        "Evaluate chart templates on backtest, walk-forward, readability and resource evidence; AI drafts stay isolated.",
        listOf("template_evaluation"),
    ),
    RISK_INTELLIGENCE_AI(
        "Risk Intelligence AI",
        "Apply deterministic risk rules; UNKNOWN never passes and unsafe decisions are blocked.",
        listOf("risk_input", "risk_evaluation"),
    ),
    SCENARIO_ANALYSIS_AI(
        "Scenario Analysis AI",
        "Compare bullish, bearish and neutral scenario evidence without claiming calibrated probabilities.",
        listOf("market_observation", "scenario_input"),
    ),
    ADVERSARIAL_CRITIC_AI(
        "Adversarial Critic AI",
        "Independently challenge proposed strategies and market conclusions for sample size, OOS survival, overfitting, look-ahead and costs.",
        listOf("critic_proposal"),
    ),
    FINAL_DECISION_ENGINE(
        "Final Decision Engine",
        "Produce a bounded simulation decision from critic and risk evidence; defer strategy promotion to explicit human approval.",
        listOf("risk_evaluation", "critic_review", "market_observation"),
    ),
}

data class AiTaskInput(
    val role: AiRole,
    val symbol: String,
    val timeframeLabel: String,
    val request: String,
    val evidence: List<String> = emptyList(),
    val payload: Map<String, String> = emptyMap(),
    val requestedAtMs: Long = 0L,
)

@Serializable
data class AiRoleOutput(
    val role: AiRole,
    val status: String,
    val summary: String,
    val evidenceUsed: List<String>,
    val confidence: Double?,
    val uncertainty: List<String>,
    val warnings: List<String>,
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val requiresMoreEvidence: Boolean = false,
    val usedExternalModel: Boolean = false,
    val deterministicEngine: Boolean = true,
    val completionTimeMs: Long = 0L,
)

@Serializable
data class AiRoleLog(
    val role: AiRole,
    val requestSummary: String,
    val status: String,
    val outputSummary: String,
    val evidenceCount: Int,
    val confidence: Double?,
    val errorCode: String?,
    val atEpochMs: Long,
    val externalModelUsed: Boolean = false,
)
