package com.fot.core.autonomous.ai

import com.fot.core.model.Direction

/**
 * Bounded deterministic execution of the 23 logical intelligence roles.
 *
 * Every role validates its input contract and required evidence. Missing evidence produces a
 * typed ERROR output, never a fabricated answer. External AI provider capability is NOT
 * CONFIGURED and is reported as such; no output claims to come from an external model.
 */
class AiIntelligenceEngine(private val logLimit: Int = 300) {
    private val logs = ArrayDeque<AiRoleLog>()
    val externalProviderStatus: String = "NOT CONFIGURED"
    val engineStatus: String = "BOUNDED_DETERMINISTIC_ROLES_READY"

    fun logsSnapshot(): List<AiRoleLog> = logs.toList()

    fun clearLogs() = logs.clear()

    fun execute(input: AiTaskInput): AiRoleOutput {
        val started = System.nanoTime()
        val output = when {
            input.symbol.isBlank() && input.role != AiRole.CHIEF_INTELLIGENCE_ORCHESTRATOR ->
                errorOutput(input, "INVALID_INPUT", "Symbol is required.")
            input.timeframeLabel.isBlank() && input.role != AiRole.CHIEF_INTELLIGENCE_ORCHESTRATOR ->
                errorOutput(input, "INVALID_INPUT", "Timeframe label is required.")
            else -> {
                val missing = input.role.evidenceRequirements.filter { req -> !hasEvidence(input, req) }
                when {
                    missing.isNotEmpty() -> errorOutput(input, "MISSING_REQUIRED_EVIDENCE", "Missing required evidence for ${input.role.title}: ${missing.joinToString()}.", missing)
                    input.role.externalDataRequired && question(input, "dataCapability") != "CONFIGURED" ->
                        notConfiguredOutput(input)
                    input.role == AiRole.ADVERSARIAL_CRITIC_AI -> executeCritic(input)
                    input.role == AiRole.FINAL_DECISION_ENGINE -> executeFinalDecision(input)
                    input.role == AiRole.RISK_INTELLIGENCE_AI -> executeRiskRole(input)
                    else -> executeGeneric(input, started)
                }
            }
        }
        val elapsedMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0L)
        val finalOutput = output.copy(completionTimeMs = elapsedMs)
        log(input, finalOutput)
        return finalOutput
    }

    private fun hasEvidence(input: AiTaskInput, requirement: String): Boolean {
        val p = input.payload[requirement]
        if (!p.isNullOrBlank()) return true
        return input.evidence.any { e ->
            e.equals(requirement, true) || e.startsWith("$requirement:") || e.startsWith("$requirement=", true)
        }
    }

    private fun question(input: AiTaskInput, key: String): String? = input.payload[key] ?: input.evidence.firstOrNull { it.startsWith("$key:") }?.substringAfter("$key:")

    private fun errorOutput(input: AiTaskInput, code: String, message: String, missing: List<String> = emptyList()): AiRoleOutput = AiRoleOutput(
        role = input.role,
        status = "ERROR",
        summary = "${input.role.title} could not complete: $message",
        evidenceUsed = input.evidence,
        confidence = null,
        uncertainty = listOf("Output unavailable; required evidence is missing or invalid.", "External AI provider NOT CONFIGURED."),
        warnings = input.role.evidenceRequirements.filter { it !in input.payload.keys && missing.isEmpty() },
        errorCode = code,
        errorMessage = message,
        requiresMoreEvidence = true,
    )

    private fun notConfiguredOutput(input: AiTaskInput): AiRoleOutput = AiRoleOutput(
        role = input.role,
        status = "NOT_CONFIGURED",
        summary = "${input.role.title}: required external data capability is NOT CONFIGURED. No inference or fabricated value is produced.",
        evidenceUsed = input.evidence,
        confidence = null,
        uncertainty = listOf(
            if (input.role == AiRole.ORDER_FLOW_AI) "No genuine order-flow, tick or centralized order-book provider is configured; OTC Forex has no centralized order book." else "No macro or external event data provider is configured; event risk is unknown.",
            "Deterministic role boundary only; no answer is implied without real data.",
        ),
        warnings = listOf("External data capability NOT CONFIGURED."),
        errorCode = "CAPABILITY_NOT_CONFIGURED",
        errorMessage = "Required external data provider is not configured.",
        requiresMoreEvidence = true,
    )

    private fun executeGeneric(input: AiTaskInput, started: Long): AiRoleOutput {
        val role = input.role
        val evidence = role.evidenceRequirements.mapNotNull { key -> input.payload[key]?.let { "$key=$it" } ?: input.evidence.firstOrNull { it.startsWith("$key:") || it.startsWith("$key=") } }
        val confidenceRaw = input.payload["confidence"]?.toDoubleOrNull() ?: 0.5
        val confidence = if (confidenceRaw.isFinite()) confidenceRaw.coerceIn(0.0, 1.0) else null
        val warnings = ArrayList<String>()
        if (input.payload["synthetic"]?.equals("true", true) == true) warnings.add("Synthetic data only; not live market evidence.")
        warnings.add("External AI provider NOT CONFIGURED; output is deterministic rule-based summarization, not an external AI model.")
        val summary = "${role.title}: ${role.responsibility} Request='${input.request.take(120)}'. Evidence: ${evidence.joinToString("; ").take(420)}."
        return AiRoleOutput(
            role = role,
            status = "COMPLETED",
            summary = summary,
            evidenceUsed = input.evidence + evidence,
            confidence = confidence,
            uncertainty = listOf(
                "Output is limited to supplied evidence; no independent data verification or external model reasoning occurred.",
                "Confidence is an uncalibrated heuristic unless explicitly supplied by a validated source.",
                "Evidence gaps or counter-evidence may change the conclusion.",
            ),
            warnings = warnings,
            requiresMoreEvidence = confidence == null || confidence < 0.5,
        )
    }

    private fun executeRiskRole(input: AiTaskInput): AiRoleOutput {
        val raw = input.payload["risk_input"]
        val state = input.payload["risk_state"]?.uppercase()
        val warnings = ArrayList<String>()
        if (state == "UNKNOWN") warnings.add("Risk state UNKNOWN: never treated as PASS; new simulated positions are blocked.")
        val summary = "Risk Intelligence AI: deterministic RiskEngine policy ${RiskEngine.POLICY_VERSION}; supplied evaluation: ${input.payload["risk_evaluation"] ?: "n/a"}; state=${state ?: "UNKNOWN"}. UNKNOWN never passes; blocked states reject the decision."
        return AiRoleOutput(
            role = input.role,
            status = "COMPLETED",
            summary = summary + if (raw != null) " riskInput=${raw.take(160)}" else "",
            evidenceUsed = input.evidence,
            confidence = if (state == "PASS" || state == "WARNING" || state == "BLOCKED") 0.9 else 0.3,
            uncertainty = listOf("Risk thresholds are policy assumptions; risk state UNKNOWN is never approved."),
            warnings = warnings + "Deterministic risk engine only; no external model.",
            requiresMoreEvidence = state == null || state == "UNKNOWN",
        )
    }

    private fun executeCritic(input: AiTaskInput): AiRoleOutput {
        val p = input.payload
        val proposal = CriticProposal(
            proposalId = p["proposal_id"] ?: "proposal_${input.symbol}",
            subject = p["subject"] ?: input.request,
            candidateDescription = p["candidate_description"] ?: "",
            hypothesisVerdict = p["hypothesis_verdict"] ?: "INCONCLUSIVE",
            fullPeriodExpectancyR = p["full_period_expectancy_r"]?.toDoubleOrNull(),
            oosTestWindows = p["oos_test_windows"]?.toIntOrNull() ?: 0,
            oosTestTrades = p["oos_test_trades"]?.toIntOrNull() ?: 0,
            oosExpectancyR = p["oos_expectancy_r"]?.toDoubleOrNull(),
            oosProfitFactor = p["oos_profit_factor"]?.toDoubleOrNull(),
            oosMaxDrawdownPct = p["oos_max_drawdown_pct"]?.toDoubleOrNull(),
            maxDrawdownConstraintPct = p["max_drawdown_constraint_pct"]?.toDoubleOrNull(),
            overfitWarning = p["overfit_warning"]?.toBooleanStrictOrNull() ?: true,
            lookAheadGuard = p["look_ahead_guard"]?.toBooleanStrictOrNull() ?: false,
            costsModelled = p["costs_modelled"]?.toBooleanStrictOrNull() ?: false,
            alternativeExplanations = p["alternative_explanations"]?.split("|")?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList(),
            evidenceRefs = p["evidence_refs"]?.split("|")?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList(),
            riskReviewState = p["risk_review_state"],
        )
        val review = AdversarialCriticEngine.review(proposal)
        return AiRoleOutput(
            role = input.role,
            status = if (review.verdict == "APPROVE") "COMPLETED" else "CHALLENGE_FAILED",
            summary = review.summary,
            evidenceUsed = input.evidence + review.challenges.map { "${it.id}:${it.passed}" },
            confidence = review.confidence,
            uncertainty = review.conditions,
            warnings = if (review.verdict != "APPROVE") listOf("Critic rejected proposal; blocking failures: ${review.blockingFailures.joinToString()}") else listOf("Critic approval is necessary but not sufficient; human approval is still required."),
            errorCode = if (review.verdict == "APPROVE") null else "CRITIC_REJECTED",
            errorMessage = if (review.verdict == "APPROVE") null else "Adversarial critic rejected the proposal: ${review.blockingFailures.joinToString()}",
            requiresMoreEvidence = review.verdict != "APPROVE",
        )
    }

    private fun executeFinalDecision(input: AiTaskInput): AiRoleOutput {
        val p = input.payload
        val requestedAction = p["action"] ?: "PAPER_DECISION"
        if (requestedAction.equals("PROMOTE_STRATEGY", true) || requestedAction.equals("AUTO_PROMOTE", true)) {
            return AiRoleOutput(
                role = input.role,
                status = "DEFERRED_TO_HUMAN_APPROVAL",
                summary = "Final Decision Engine cannot promote a strategy. Automatic promotion is forbidden; an explicit HUMAN_APPROVAL record and promotion confirmation are required.",
                evidenceUsed = input.evidence,
                confidence = 1.0,
                uncertainty = listOf("Promotion is a human governance action, not an AI decision."),
                warnings = listOf("Requested action '$requestedAction' is outside AI authority."),
                errorCode = "HUMAN_APPROVAL_REQUIRED",
                errorMessage = "Explicit human approval is required for promotion.",
                requiresMoreEvidence = true,
            )
        }
        val riskState = p["risk_state"]?.uppercase() ?: "UNKNOWN"
        val criticVerdict = p["critic_verdict"]?.uppercase() ?: "REJECT"
        val decision = when {
            riskState == "BLOCKED" -> "AVOID_BLOCKED"
            riskState == "UNKNOWN" -> "WAIT_UNKNOWN_RISK"
            criticVerdict == "REJECT" -> "WAIT_CRITIC_REJECTED"
            riskState == "PASS" -> "ENTER_SIMULATED_PAPER"
            riskState == "WARNING" -> "ENTER_SIMULATED_PAPER_WITH_WARNING"
            else -> "WAIT"
        }
        val summary = "Final Decision Engine (simulation only): $decision. risk_state=$riskState, critic_verdict=$criticVerdict. UNKNOWN risk is never PASS; no real-money or brokerage action is possible."
        return AiRoleOutput(
            role = input.role,
            status = "COMPLETED",
            summary = summary,
            evidenceUsed = input.evidence,
            confidence = if (riskState in setOf("PASS", "WARNING", "BLOCKED")) 0.85 else 0.25,
            uncertainty = listOf("Decision is a deterministic synthesis of supplied evidence; no external AI model is used.", "Paper simulation only; no live execution."),
            warnings = listOf("Simulated paper decision only. No brokerage order is submitted.") + if (riskState == "UNKNOWN") listOf("Risk UNKNOWN blocks entry.") else emptyList(),
            requiresMoreEvidence = decision.startsWith("WAIT"),
        )
    }

    private fun log(input: AiTaskInput, output: AiRoleOutput) {
        logs.addLast(
            AiRoleLog(
                role = input.role,
                requestSummary = input.request.take(160),
                status = output.status,
                outputSummary = output.summary.take(240),
                evidenceCount = output.evidenceUsed.size,
                confidence = output.confidence,
                errorCode = output.errorCode,
                atEpochMs = input.requestedAtMs,
                externalModelUsed = output.usedExternalModel,
            ),
        )
        while (logs.size > logLimit) logs.removeFirst()
    }

    /** Convenience: build a typed input with the exact evidence keys required by [AiRole]. */
    fun buildInput(
        role: AiRole,
        symbol: String,
        timeframeLabel: String,
        request: String,
        payload: Map<String, String>,
        evidence: List<String> = emptyList(),
        requestedAtMs: Long = 0L,
    ): AiTaskInput = AiTaskInput(
        role = role,
        symbol = symbol,
        timeframeLabel = timeframeLabel,
        request = request,
        evidence = evidence,
        payload = payload + if (role.externalDataRequired && "dataCapability" !in payload) mapOf("dataCapability" to "NOT_CONFIGURED") else emptyMap(),
        requestedAtMs = requestedAtMs,
    )

    fun capabilitySummary(): String = "Logical roles: ${AiRole.entries.size}. Execution: deterministic bounded rule engine. External AI provider: $externalProviderStatus. No API credentials are stored in the app or repository."

    companion object {
        const val ROLES_EXPECTED = 23
    }
}

/** Typed contract helper for the Final Decision Engine's paper-decision path. */
object FinalDecisionContract {
    data class PaperDecisionInput(
        val symbol: String,
        val timeframeLabel: String,
        val riskState: RiskState,
        val criticVerdict: String,
        val marketObservationSummary: String,
        val direction: Direction,
    )
}
