package com.fot.core.p23.ai

import com.fot.core.p23.common.IntegrationStatus
import kotlinx.serialization.Serializable

@Serializable
enum class AiTaskKind(val label: String, val purpose: String) {
    MAIN_REASONING("Main reasoning", "Primary market/strategy reasoning with tools and structured output."),
    INDEPENDENT_CRITICISM("Independent criticism", "Challenge conclusions and look for overfitting, bias and missing evidence."),
    CHART_INTERPRETATION("Chart interpretation", "Describe visible chart structure; never authoritative for risk."),
    QUANT_RESEARCH_SUPPORT("Quant research support", "Draft research configurations and interpret reproducible metrics."),
    SECONDARY_VERIFICATION("Secondary verification", "Cross-check structured facts from primary reasoning."),
}

@Serializable
data class AiMessage(val role: String, val content: String) {
    init {
        require(role in setOf("system", "user", "assistant")) { "Unsupported message role '$role'" }
    }
}

@Serializable
data class PrivacyPolicy(
    val dataCollectionDeny: Boolean = true,
    val zeroDataRetention: Boolean = false,
    val allowFallbacks: Boolean = true,
    val requireParameters: Boolean = true,
) {
    /** zdr is only sent when the caller requires zero retention and the endpoint supports it. */
    fun openRouterProviderPreferences(): Map<String, String> = buildMap {
        if (dataCollectionDeny) put("data_collection", "deny")
        if (zeroDataRetention) put("zdr", "true")
        put("allow_fallbacks", allowFallbacks.toString())
        put("require_parameters", requireParameters.toString())
    }
}

@Serializable
enum class StructuredFieldType { STRING, NUMBER, INTEGER, BOOLEAN, OBJECT, ARRAY }

@Serializable
data class StructuredOutputSpec(
    val schemaName: String,
    val requiredFields: List<String>,
    val allowedFields: List<String> = emptyList(),
    val fieldTypes: Map<String, StructuredFieldType> = emptyMap(),
    val maxChars: Int = 32_000,
    val maxDepth: Int = 4,
) {
    init {
        require(schemaName.isNotBlank()) { "schemaName must not be blank" }
        require(maxChars in 1..200_000) { "maxChars out of bounds" }
        require(maxDepth in 1..16) { "maxDepth out of bounds" }
    }
}

@Serializable
data class AiExecutionRequest(
    val requestId: String,
    val taskKind: AiTaskKind,
    val messages: List<AiMessage>,
    val structuredOutput: StructuredOutputSpec? = null,
    val allowTools: Boolean = false,
    val toolNames: List<String> = emptyList(),
    val maxOutputTokens: Int = 1024,
    val temperature: Double = 0.2,
    val privacy: PrivacyPolicy = PrivacyPolicy(),
    val timeoutMs: Long = 30_000L,
    val modelOverride: String? = null,
    val metadata: Map<String, String> = emptyMap(),
) {
    init {
        require(requestId.isNotBlank()) { "requestId must not be blank" }
        require(messages.isNotEmpty()) { "messages must not be empty" }
        require(maxOutputTokens in 1..32_768) { "maxOutputTokens out of bounds" }
        require(temperature.isFinite() && temperature in 0.0..2.0) { "temperature out of bounds" }
        require(timeoutMs in 1_000L..300_000L) { "timeoutMs out of bounds" }
    }
}

@Serializable
data class AiUsage(
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val totalTokens: Int = 0,
    val costUsd: Double? = null,
) {
    init {
        require(promptTokens >= 0 && completionTokens >= 0 && totalTokens >= 0) { "token counts must be non-negative" }
        require(costUsd == null || (costUsd.isFinite() && costUsd >= 0.0)) { "cost must be finite and non-negative" }
    }
}

@Serializable
enum class AiExecutionStatus { OK, FALLBACK_USED, BUDGET_EXCEEDED, VALIDATION_FAILED, TIMEOUT, RATE_LIMITED, AUTH_FAILED, UNAVAILABLE, ERROR, NOT_CONFIGURED, CANCELLED }

@Serializable
data class PrivacyApplied(
    val dataCollectionDenyRequested: Boolean,
    val dataCollectionDenyApplied: Boolean,
    val zdrRequested: Boolean,
    val zdrApplied: Boolean,
    val verifiedEndpointSupport: Boolean,
    val note: String,
)

@Serializable
data class AiExecutionError(
    val code: String,
    val message: String,
    val errorType: String? = null,
    val httpStatus: Int? = null,
    val retryable: Boolean = false,
    val retryAfterMs: Long? = null,
)

@Serializable
data class AiExecutionResult(
    val requestId: String,
    val taskKind: AiTaskKind,
    val modelId: String?,
    val endpointProvider: String? = null,
    val status: AiExecutionStatus,
    val content: String? = null,
    val structuredJson: String? = null,
    val usage: AiUsage = AiUsage(),
    val fallbackChain: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val latencyMs: Long = 0L,
    val auditId: String,
    val privacyApplied: PrivacyApplied,
    val error: AiExecutionError? = null,
)

@Serializable
data class RemoteModelRecord(
    val id: String,
    val name: String = "",
    val contextLength: Int = 0,
    val promptPricePerToken: Double? = null,
    val completionPricePerToken: Double? = null,
    val supportedParameters: List<String> = emptyList(),
    val architectureModality: String? = null,
    val topProviderName: String? = null,
    val endpointSupportsDataCollectionDeny: Boolean? = null,
    val endpointSupportsZdr: Boolean? = null,
    val endpointCount: Int = 0,
)

@Serializable
data class ModelCapability(
    val modelId: String,
    val name: String,
    val contextLength: Int,
    val promptPricePerToken: Double?,
    val completionPricePerToken: Double?,
    val supportsTools: Boolean,
    val supportsStructuredOutputs: Boolean,
    val supportsStreaming: Boolean,
    val supportedParameters: List<String>,
    val endpointSupportsDataCollectionDeny: Boolean?,
    val endpointSupportsZdr: Boolean?,
    val endpointCount: Int,
    val modality: String? = null,
) {
    val toolAndStructuredOutputs: Boolean get() = supportsTools && supportsStructuredOutputs
}

@Serializable
data class ModelRegistrySnapshot(
    val discoveredAtEpochMs: Long,
    val sourceUrl: String,
    val sourceStatus: IntegrationStatus,
    val models: List<RemoteModelRecord>,
    val note: String = "",
)

class ProviderHealthMonitor(
    private val failureThreshold: Int = 2,
    private val cooldownMs: Long = 60_000L,
) {
    @Serializable
    data class Entry(
        val modelId: String,
        val consecutiveFailures: Int = 0,
        val totalSuccesses: Int = 0,
        val totalFailures: Int = 0,
        val lastSuccessMs: Long? = null,
        val lastFailureMs: Long? = null,
        val lastErrorType: String? = null,
        val unavailableUntilMs: Long = 0L,
        val averageLatencyMs: Double? = null,
    )

    private val entries = LinkedHashMap<String, Entry>()

    @Synchronized
    fun recordSuccess(modelId: String, nowMs: Long, latencyMs: Long) {
        val prev = entries[modelId] ?: Entry(modelId)
        val n = prev.totalSuccesses + 1
        val avg = prev.averageLatencyMs?.let { (it * prev.totalSuccesses + latencyMs) / n } ?: latencyMs.toDouble()
        entries[modelId] = prev.copy(
            consecutiveFailures = 0,
            totalSuccesses = n,
            lastSuccessMs = nowMs,
            unavailableUntilMs = 0L,
            averageLatencyMs = avg,
        )
    }

    @Synchronized
    fun recordFailure(modelId: String, nowMs: Long, errorType: String) {
        val prev = entries[modelId] ?: Entry(modelId)
        val failures = prev.consecutiveFailures + 1
        val unavailableUntil = if (failures >= failureThreshold) nowMs + cooldownMs else prev.unavailableUntilMs
        entries[modelId] = prev.copy(
            consecutiveFailures = failures,
            totalFailures = prev.totalFailures + 1,
            lastFailureMs = nowMs,
            lastErrorType = errorType,
            unavailableUntilMs = unavailableUntil,
        )
    }

    @Synchronized
    fun isAvailable(modelId: String, nowMs: Long): Boolean {
        val e = entries[modelId] ?: return true
        return nowMs >= e.unavailableUntilMs
    }

    @Synchronized
    fun snapshot(): List<Entry> = entries.values.toList()
}

class ModelCapabilityRegistry(initialSnapshot: ModelRegistrySnapshot? = null) {
    private var snapshot: ModelRegistrySnapshot? = null
    private val capabilities = LinkedHashMap<String, ModelCapability>()

    init {
        initialSnapshot?.let { update(it) }
    }

    @Synchronized
    fun update(newSnapshot: ModelRegistrySnapshot) {
        snapshot = newSnapshot
        capabilities.clear()
        newSnapshot.models.forEach { record ->
            capabilities[record.id] = ModelCapability(
                modelId = record.id,
                name = record.name.ifBlank { record.id },
                contextLength = record.contextLength,
                promptPricePerToken = record.promptPricePerToken,
                completionPricePerToken = record.completionPricePerToken,
                supportsTools = "tools" in record.supportedParameters,
                supportsStructuredOutputs = "structured_outputs" in record.supportedParameters || "response_format" in record.supportedParameters,
                supportsStreaming = "stream" in record.supportedParameters,
                supportedParameters = record.supportedParameters,
                endpointSupportsDataCollectionDeny = record.endpointSupportsDataCollectionDeny,
                endpointSupportsZdr = record.endpointSupportsZdr,
                endpointCount = record.endpointCount,
                modality = record.architectureModality,
            )
        }
    }

    @Synchronized
    fun snapshot(): ModelRegistrySnapshot? = snapshot

    @Synchronized
    fun all(): List<ModelCapability> = capabilities.values.toList()

    @Synchronized
    fun get(modelId: String): ModelCapability? = capabilities[modelId]

    @Synchronized
    fun count(): Int = capabilities.size

    @Synchronized
    fun isStale(nowMs: Long, ttlMs: Long): Boolean {
        val s = snapshot ?: return true
        return nowMs - s.discoveredAtEpochMs > ttlMs
    }
}
