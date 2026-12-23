package com.fot.core.p23.ai

import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
data class TaskRoutePolicy(
    val taskKind: AiTaskKind,
    val requiresTools: Boolean,
    val requiresStructuredOutputs: Boolean,
    val requiresDataCollectionDeny: Boolean,
    val requiresZeroDataRetention: Boolean = false,
    val allowFallback: Boolean = true,
    val minContextLength: Int = 0,
    val maxPromptPricePerToken: Double? = null,
    val maxCompletionPricePerToken: Double? = null,
    val maxCandidates: Int = 3,
    val preferLowerCost: Boolean = true,
)

@Serializable
data class ModelExecutionPolicy(
    val policies: List<TaskRoutePolicy> = defaultPolicies(),
    val maxRetriesPerModel: Int = 1,
    val requirePrivacyVerification: Boolean = true,
) {
    fun policyFor(taskKind: AiTaskKind): TaskRoutePolicy =
        policies.firstOrNull { it.taskKind == taskKind }
            ?: TaskRoutePolicy(
                taskKind = taskKind,
                requiresTools = taskKind == AiTaskKind.MAIN_REASONING,
                requiresStructuredOutputs = taskKind != AiTaskKind.CHART_INTERPRETATION,
                requiresDataCollectionDeny = true,
            )

    companion object {
        fun defaultPolicies(): List<TaskRoutePolicy> = listOf(
            TaskRoutePolicy(
                taskKind = AiTaskKind.MAIN_REASONING,
                requiresTools = true,
                requiresStructuredOutputs = true,
                requiresDataCollectionDeny = true,
                minContextLength = 16_000,
                maxCandidates = 2,
            ),
            TaskRoutePolicy(
                taskKind = AiTaskKind.INDEPENDENT_CRITICISM,
                requiresTools = false,
                requiresStructuredOutputs = true,
                requiresDataCollectionDeny = true,
                maxCandidates = 2,
            ),
            TaskRoutePolicy(
                taskKind = AiTaskKind.CHART_INTERPRETATION,
                requiresTools = false,
                requiresStructuredOutputs = false,
                requiresDataCollectionDeny = true,
                maxCandidates = 2,
            ),
            TaskRoutePolicy(
                taskKind = AiTaskKind.QUANT_RESEARCH_SUPPORT,
                requiresTools = true,
                requiresStructuredOutputs = true,
                requiresDataCollectionDeny = true,
                maxCandidates = 2,
            ),
            TaskRoutePolicy(
                taskKind = AiTaskKind.SECONDARY_VERIFICATION,
                requiresTools = false,
                requiresStructuredOutputs = true,
                requiresDataCollectionDeny = true,
                preferLowerCost = true,
                maxCandidates = 1,
            ),
        )
    }
}

@Serializable
data class RouteCandidate(val modelId: String, val reason: String, val estimatedPromptCostUsd: Double?)

@Serializable
data class RouteDecision(
    val taskKind: AiTaskKind,
    val primary: RouteCandidate? = null,
    val fallbacks: List<RouteCandidate> = emptyList(),
    val excluded: Map<String, String> = emptyMap(),
    val reasons: List<String>,
) {
    val candidateIds: List<String> get() = listOfNotNull(primary?.modelId) + fallbacks.map { it.modelId }
    val routed: Boolean get() = primary != null
}

/**
 * Deterministic capability/task router. It never calls every model for every task and never
 * hardcodes model IDs; candidates come from the dynamically discovered capability registry.
 */
class ModelRouter(
    private val registry: ModelCapabilityRegistry,
    private val health: ProviderHealthMonitor,
    private val executionPolicy: ModelExecutionPolicy = ModelExecutionPolicy(),
    private val clock: () -> Long = { 0L },
) {
    fun route(request: AiExecutionRequest, estimatedPromptTokens: Int = 512, nowMs: Long = clock()): RouteDecision {
        val policy = executionPolicy.policyFor(request.taskKind)
        val requiredDeny = policy.requiresDataCollectionDeny || request.privacy.dataCollectionDeny
        val requiredZdr = policy.requiresZeroDataRetention || request.privacy.zeroDataRetention
        val requiresTools = policy.requiresTools || request.allowTools
        val requiresStructured = policy.requiresStructuredOutputs || request.structuredOutput != null
        val excluded = LinkedHashMap<String, String>()
        val candidates = ArrayList<Pair<ModelCapability, String>>()

        val models = if (request.modelOverride != null) {
            val override = registry.get(request.modelOverride)
            if (override == null) excluded[request.modelOverride] = "Model override is not in the discovered registry."
            listOfNotNull(override)
        } else registry.all()

        for (model in models) {
            val whyNot = when {
                !health.isAvailable(model.modelId, nowMs) -> "Temporarily unavailable after repeated failures."
                model.contextLength < policy.minContextLength -> "Context length ${model.contextLength} below required ${policy.minContextLength}."
                requiresTools && !model.supportsTools -> "Model does not advertise tool calling."
                requiresStructured && !model.supportsStructuredOutputs -> "Model does not advertise structured outputs."
                policy.maxPromptPricePerToken != null && model.promptPricePerToken != null && model.promptPricePerToken > policy.maxPromptPricePerToken -> "Prompt price exceeds policy ceiling."
                policy.maxCompletionPricePerToken != null && model.completionPricePerToken != null && model.completionPricePerToken > policy.maxCompletionPricePerToken -> "Completion price exceeds policy ceiling."
                requiredDeny && executionPolicy.requirePrivacyVerification && model.endpointSupportsDataCollectionDeny != true -> "No verified endpoint supporting data_collection=deny."
                requiredZdr && executionPolicy.requirePrivacyVerification && model.endpointSupportsZdr != true -> "No verified endpoint supporting zdr=true."
                else -> null
            }
            if (whyNot != null) {
                excluded[model.modelId] = whyNot
                continue
            }
            val estimatedCost = estimateCost(model, estimatedPromptTokens, request.maxOutputTokens)
            val reason = buildString {
                append("capability match")
                if (model.promptPricePerToken != null) append("; est prompt cost \$${"%.6f".format(Locale.ROOT, estimatedPromptTokens * model.promptPricePerToken)}")
                if (model.endpointSupportsDataCollectionDeny == true) append("; deny verified")
                if (model.endpointSupportsZdr == true) append("; zdr verified")
            }
            candidates.add(model to reason)
        }

        val sorted = candidates.sortedWith(
            compareBy<Pair<ModelCapability, String>> { it.first.promptPricePerToken ?: Double.MAX_VALUE }
                .thenBy { it.first.completionPricePerToken ?: Double.MAX_VALUE }
                .thenBy { it.first.modelId },
        )
        val ranked = if (policy.preferLowerCost) sorted else sorted.reversed()
        val maxCandidates = policy.maxCandidates.coerceAtLeast(1)
        val selected = ranked.take(maxCandidates).map { RouteCandidate(it.first.modelId, it.second, estimateCost(it.first, estimatedPromptTokens, request.maxOutputTokens)) }
        if (selected.isEmpty()) {
            return RouteDecision(
                taskKind = request.taskKind,
                primary = null,
                fallbacks = emptyList(),
                excluded = excluded,
                reasons = listOf("No discovered model satisfies capability, privacy, budget and availability policy for ${request.taskKind.name}."),
            )
        }
        return RouteDecision(
            taskKind = request.taskKind,
            primary = selected.first(),
            fallbacks = if (policy.allowFallback && request.privacy.allowFallbacks) selected.drop(1) else emptyList(),
            excluded = excluded,
            reasons = listOf("Deterministic routing selected ${selected.size} candidate(s) from ${models.size} discovered model(s); excluded ${excluded.size}."),
        )
    }

    fun estimateCost(model: ModelCapability, promptTokens: Int, maxCompletionTokens: Int): Double? {
        val p = model.promptPricePerToken ?: return null
        val c = model.completionPricePerToken ?: return null
        return promptTokens * p + maxCompletionTokens * c
    }
}
