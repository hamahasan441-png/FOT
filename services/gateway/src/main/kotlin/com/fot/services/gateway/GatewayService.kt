package com.fot.services.gateway

import com.fot.core.p23.ai.AiAuditBuilder
import com.fot.core.p23.ai.AiExecutionError
import com.fot.core.p23.ai.AiExecutionRequest
import com.fot.core.p23.ai.AiExecutionResult
import com.fot.core.p23.ai.AiExecutionStatus
import com.fot.core.p23.ai.AiUsage
import com.fot.core.p23.ai.BudgetPolicy
import com.fot.core.p23.ai.GatewayErrorPayload
import com.fot.core.p23.ai.GatewayExecutePayload
import com.fot.core.p23.ai.GatewayHealthPayload
import com.fot.core.p23.ai.GatewayModelsPayload
import com.fot.core.p23.ai.InMemoryAiAuditSink
import com.fot.core.p23.ai.ModelCapability
import com.fot.core.p23.ai.ModelCapabilityRegistry
import com.fot.core.p23.ai.ModelExecutionPolicy
import com.fot.core.p23.ai.ModelRegistrySnapshot
import com.fot.core.p23.ai.ModelRouter
import com.fot.core.p23.ai.PrivacyApplied
import com.fot.core.p23.ai.ProviderHealthMonitor
import com.fot.core.p23.ai.RemoteCallResult
import com.fot.core.p23.ai.RequestBudget
import com.fot.core.p23.ai.TokenCostMonitor
import com.fot.core.p23.common.Hashing
import okhttp3.OkHttpClient

/**
 * Gateway core: server-side API key, bounded budgets, dynamic model registry, fail-closed privacy
 * verification, retries, audit entries and honest connection states live here. No request payload,
 * prompt text or API key is ever returned in health or audit output.
 */
class GatewayService(
    apiKey: String?,
    baseUrl: String = "https://openrouter.ai/api/v1",
    private val budgetPolicy: BudgetPolicy = BudgetPolicy(),
    private val modelTtlMs: Long = 600_000L,
    private val maxRetries: Int = 2,
    private val maxEndpointLookups: Int = 25,
    private val timeoutMs: Long = 35_000L,
    private val clock: () -> Long = { System.currentTimeMillis() },
    sleep: (Long) -> Unit = { Thread.sleep(it) },
    httpClient: OkHttpClient = OpenRouterClient.buildHttpClient(timeoutMs),
    private val executionPolicy: ModelExecutionPolicy = ModelExecutionPolicy(),
) {
    private val key: String? = apiKey?.trim()?.takeIf { it.isNotBlank() }
    init {
        GatewaySsrfGuard.validateOrThrow(baseUrl, allowLoopbackHttp = true)
    }
    val configured: Boolean get() = key != null
    private val client = OpenRouterClient(baseUrl, key, httpClient, maxRetries, maxEndpointLookups, sleep, clock)
    val registry = ModelCapabilityRegistry()
    val healthMonitor = ProviderHealthMonitor()
    val budget = RequestBudget(budgetPolicy, clock)
    val costMonitor = TokenCostMonitor(clock)
    val auditSink = InMemoryAiAuditSink()
    private var snapshot: ModelRegistrySnapshot? = null
    private var snapshotLoadedAtMs: Long = 0L
    @Volatile
    private var connectedEvidenceRef: String? = null

    @Synchronized
    fun discoverModels(forceRefresh: Boolean = false): RemoteCallResult<GatewayModelsPayload> {
        if (!configured) {
            return RemoteCallResult.Failure("PROVIDER_NOT_CONFIGURED", "OPENROUTER_API_KEY is not set on this gateway. OpenRouter state is NOT_CONFIGURED.")
        }
        val now = clock()
        val cached = snapshot
        if (!forceRefresh && cached != null && now - snapshotLoadedAtMs <= modelTtlMs) {
            return RemoteCallResult.Success(GatewayModelsPayload("OK", cached, null))
        }
        return when (val call = client.discoverModels()) {
            is RemoteCallResult.Success -> {
                snapshot = call.value
                snapshotLoadedAtMs = now
                registry.update(call.value)
                RemoteCallResult.Success(GatewayModelsPayload("OK", call.value, null))
            }
            is RemoteCallResult.Failure -> {
                val payload = GatewayModelsPayload(
                    status = mapFailureToStatus(call.code),
                    snapshot = snapshot,
                    error = GatewayErrorPayload(call.code, call.message, call.errorType, call.httpStatus, call.retryable, call.retryAfterMs),
                )
                if (call.code == "PROVIDER_NOT_CONFIGURED") RemoteCallResult.Failure(call.code, call.message)
                else RemoteCallResult.Success(payload)
            }
        }
    }

    fun openRouterStatus(): String = when {
        !configured -> "NOT_CONFIGURED"
        connectedEvidenceRef != null -> "CONNECTED"
        else -> "CONFIGURED"
    }

    fun health(): GatewayHealthPayload = GatewayHealthPayload(
        gateway = "IMPLEMENTED",
        openRouterStatus = openRouterStatus(),
        modelsCached = registry.count(),
        detail = buildString {
            if (!configured) append("OPENROUTER_API_KEY is not set. No OpenRouter call is possible; state NOT_CONFIGURED. ")
            else append("OpenRouter API key is configured server-side only. ")
            if (connectedEvidenceRef != null) append("At least one model call succeeded (evidence=${connectedEvidenceRef}). ") else append("No successful model-call evidence yet. ")
            append("No credential is included in this response.")
        },
        serverTimeMs = clock(),
    )

    fun handleExecute(request: AiExecutionRequest): GatewayExecutePayload {
        val now = clock()
        val auditId = "gw-" + Hashing.sha256(request.requestId + "|" + now).take(12)
        val noPrivacy = PrivacyApplied(request.privacy.dataCollectionDeny, false, request.privacy.zeroDataRetention, false, false, "No request sent.")
        fun fail(status: AiExecutionStatus, code: String, message: String, modelId: String? = null, httpStatus: Int? = null, retryable: Boolean = false, errorType: String? = null): GatewayExecutePayload {
            val safeMessage = SecretRedactor.redact(message, listOf(key))
            val result = AiExecutionResult(
                requestId = request.requestId, taskKind = request.taskKind, modelId = modelId, status = status,
                auditId = auditId, privacyApplied = noPrivacy,
                error = AiExecutionError(code, safeMessage, errorType, httpStatus, retryable),
            )
            auditSink.record(AiAuditBuilder.build(request, modelId, null, status, AiUsage(), auditId, noPrivacy, errorCode = code, httpStatus = httpStatus, nowMs = now))
            return GatewayExecutePayload(
                status = status.name,
                result = result,
                error = GatewayErrorPayload(code, safeMessage, errorType, httpStatus, retryable),
            )
        }

        if (!configured) {
            return fail(AiExecutionStatus.NOT_CONFIGURED, "PROVIDER_NOT_CONFIGURED", "OPENROUTER_API_KEY is not set on this gateway. No call was made.")
        }

        // Ensure fresh dynamic capability registry (bounded).
        if (snapshot == null || registry.isStale(now, modelTtlMs)) {
            when (val discovered = discoverModels()) {
                is RemoteCallResult.Failure -> return fail(AiExecutionStatus.NOT_CONFIGURED, discovered.code, discovered.message)
                is RemoteCallResult.Success -> {
                    discovered.value.error?.let { err ->
                        if (snapshot == null) {
                            return fail(AiExecutionStatus.UNAVAILABLE, err.code, "Model discovery failed: ${err.message}", httpStatus = err.httpStatus, retryable = err.retryable, errorType = err.errorType)
                        }
                    }
                }
            }
        }

        val router = ModelRouter(registry, healthMonitor, executionPolicy, clock)
        val promptTokensEstimate = (request.messages.sumOf { it.content.length } / 4).coerceAtLeast(16)
        val route = router.route(request, estimatedPromptTokens = promptTokensEstimate, nowMs = now)
        if (!route.routed || route.primary == null) {
            val detail = (route.reasons + route.excluded.entries.take(3).map { "${it.key}: ${it.value}" }).joinToString(" ")
            return fail(AiExecutionStatus.NOT_CONFIGURED, "MODEL_NOT_AVAILABLE", detail)
        }
        val primary = route.primary ?: return fail(AiExecutionStatus.NOT_CONFIGURED, "MODEL_NOT_AVAILABLE", "No discovered model satisfies policy.")
        val primaryCap = registry.get(primary.modelId)
        // Budget check uses a conservative prompt+max-output cost estimate when pricing is known.
        val estimatedCost = primaryCap?.let { router.estimateCost(it, promptTokensEstimate, request.maxOutputTokens) } ?: primary.estimatedPromptCostUsd
        val budgetDecision = budget.check(estimatedCost, now)
        if (!budgetDecision.allowed) {
            return fail(AiExecutionStatus.BUDGET_EXCEEDED, "BUDGET_EXCEEDED", budgetDecision.reason, modelId = primary.modelId)
        }

        // Defense in depth: verify endpoint privacy support for every model that may be used.
        val candidateIds = route.candidateIds.filter { policyAllowsPrivacy(request, registry.get(it)) }
        if (primary.modelId !in candidateIds) {
            return fail(
                AiExecutionStatus.ERROR, "PRIVACY_UNVERIFIED",
                "Requested privacy settings are not verified as supported by the selected endpoint metadata. No request was sent.",
                modelId = primary.modelId,
            )
        }
        val fallbacks = candidateIds.drop(1)
        val policy = executionPolicy.policyFor(request.taskKind)
        val call = client.chatCompletion(request, primary.modelId, fallbacks, fallbacksAllowedByPolicy = policy.allowFallback)
        return when (call) {
            is RemoteCallResult.Failure -> {
                val status = mapFailureToExecutionStatus(call.code)
                healthMonitor.recordFailure(primary.modelId, now, call.code)
                fail(status, call.code, call.message, modelId = primary.modelId, httpStatus = call.httpStatus, retryable = call.retryable, errorType = call.errorType)
            }
            is RemoteCallResult.Success -> {
                val raw = call.value
                val actualModel = if (registry.get(raw.actualModelId) != null) raw.actualModelId else primary.modelId
                val actualCap = registry.get(actualModel)
                val privacyApplied = privacyAppliedFor(request, actualCap)
                val modelCap = actualCap ?: primaryCap
                costMonitor.record(request.requestId, actualModel, modelCap, raw.usage, now)
                val effectiveCost = costMonitor.computeCost(modelCap, raw.usage) ?: 0.0
                budget.record(effectiveCost, now)
                healthMonitor.recordSuccess(actualModel, now, raw.latencyMs)
                val status = if (raw.fallbackUsed) AiExecutionStatus.FALLBACK_USED else AiExecutionStatus.OK
                val warnings = buildList {
                    if (raw.fallbackUsed) add("Provider/model fallback was used: ${primary.modelId} -> ${raw.actualModelId}. Fallback is recorded, not hidden.")
                    if (raw.actualModelId != actualModel) add("OpenRouter reported model ${raw.actualModelId}; normalized to routed model $actualModel.")
                    if (request.structuredOutput != null) add("Structured output schema was requested; final validation is performed again by the client.")
                    if (raw.usage.costUsd == null) add("Provider did not report cost; computed from discovered per-token pricing where available.")
                }
                val result = AiExecutionResult(
                    requestId = request.requestId,
                    taskKind = request.taskKind,
                    modelId = actualModel,
                    endpointProvider = raw.endpointProvider,
                    status = status,
                    content = raw.content,
                    structuredJson = raw.content.takeIf { request.structuredOutput != null },
                    usage = raw.usage,
                    fallbackChain = if (raw.fallbackUsed) listOf(primary.modelId, actualModel) else emptyList(),
                    warnings = warnings,
                    latencyMs = raw.latencyMs,
                    auditId = auditId,
                    privacyApplied = privacyApplied,
                )
                connectedEvidenceRef = "audit:$auditId"
                auditSink.record(
                    AiAuditBuilder.build(
                        request, actualModel, raw.endpointProvider, status, raw.usage, auditId, privacyApplied,
                        fallbackFrom = if (raw.fallbackUsed) primary.modelId else null, latencyMs = raw.latencyMs, nowMs = now,
                    ),
                )
                GatewayExecutePayload(status = status.name, result = result, error = null)
            }
        }
    }

    private fun policyAllowsPrivacy(request: AiExecutionRequest, cap: ModelCapability?): Boolean {
        if (cap == null) return false
        if (request.privacy.dataCollectionDeny && cap.endpointSupportsDataCollectionDeny != true) return false
        if (request.privacy.zeroDataRetention && cap.endpointSupportsZdr != true) return false
        return true
    }

    private fun privacyAppliedFor(request: AiExecutionRequest, cap: ModelCapability?): PrivacyApplied {
        val denyRequested = request.privacy.dataCollectionDeny
        val zdrRequested = request.privacy.zeroDataRetention
        val denyVerified = !denyRequested || cap?.endpointSupportsDataCollectionDeny == true
        val zdrVerified = !zdrRequested || cap?.endpointSupportsZdr == true
        return PrivacyApplied(
            dataCollectionDenyRequested = denyRequested,
            dataCollectionDenyApplied = denyRequested && cap?.endpointSupportsDataCollectionDeny == true,
            zdrRequested = zdrRequested,
            zdrApplied = zdrRequested && cap?.endpointSupportsZdr == true,
            verifiedEndpointSupport = denyVerified && zdrVerified,
            note = "Privacy preferences sent only for endpoint-verified support flags from dynamic discovery; data_collection=${if (denyRequested) "deny" else "not requested"}, zdr=${if (zdrRequested) "true" else "not requested"}. No residency claim is made.",
        )
    }

    private fun mapFailureToExecutionStatus(code: String): AiExecutionStatus = when (code) {
        "TIMEOUT" -> AiExecutionStatus.TIMEOUT
        "RATE_LIMITED" -> AiExecutionStatus.RATE_LIMITED
        "AUTH_FAILED" -> AiExecutionStatus.AUTH_FAILED
        "INSUFFICIENT_CREDITS" -> AiExecutionStatus.BUDGET_EXCEEDED
        "MALFORMED_RESPONSE", "BAD_REQUEST" -> AiExecutionStatus.ERROR
        "NETWORK_ERROR" -> AiExecutionStatus.UNAVAILABLE
        else -> if (code.startsWith("HTTP_5")) AiExecutionStatus.UNAVAILABLE else AiExecutionStatus.ERROR
    }

    private fun mapFailureToStatus(code: String): String = when (code) {
        "PROVIDER_NOT_CONFIGURED" -> "NOT_CONFIGURED"
        "TIMEOUT" -> "TIMEOUT"
        "RATE_LIMITED" -> "RATE_LIMITED"
        "AUTH_FAILED" -> "AUTH_FAILED"
        else -> "UNAVAILABLE"
    }
}
