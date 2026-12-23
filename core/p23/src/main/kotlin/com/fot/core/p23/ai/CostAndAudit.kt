package com.fot.core.p23.ai

import com.fot.core.common.LogRedactor
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong

@Serializable
data class BudgetPolicy(
    val maxRequestsPerWindow: Int = 60,
    val maxCostUsdPerWindow: Double = 1.0,
    val windowMs: Long = 3_600_000L,
) {
    init {
        require(maxRequestsPerWindow > 0) { "maxRequestsPerWindow must be positive" }
        require(maxCostUsdPerWindow.isFinite() && maxCostUsdPerWindow > 0.0) { "maxCostUsdPerWindow must be finite and positive" }
        require(windowMs >= 1_000L) { "windowMs must be at least 1000 ms" }
    }
}

@Serializable
data class BudgetUsage(
    val requestsInWindow: Int,
    val costUsdInWindow: Double,
    val maxRequests: Int,
    val maxCostUsd: Double,
    val windowMs: Long,
    val remainingRequests: Int,
    val remainingCostUsd: Double,
    val exhausted: Boolean,
)

@Serializable
data class BudgetDecision(val allowed: Boolean, val reason: String, val estimatedCostUsd: Double? = null)

/** Per-client bounded request/cost budget. Old entries fall out of the sliding window. */
class RequestBudget(
    val policy: BudgetPolicy = BudgetPolicy(),
    private val clock: () -> Long = { 0L },
) {
    private data class Spend(val atMs: Long, val costUsd: Double)

    private val spends = ArrayDeque<Spend>()

    @Synchronized
    private fun prune(nowMs: Long) {
        val cutoff = nowMs - policy.windowMs
        while (spends.isNotEmpty() && spends.first().atMs < cutoff) spends.removeFirst()
    }

    @Synchronized
    fun usage(nowMs: Long = clock()): BudgetUsage {
        prune(nowMs)
        val requests = spends.size
        val cost = spends.sumOf { it.costUsd }
        return BudgetUsage(
            requestsInWindow = requests,
            costUsdInWindow = cost,
            maxRequests = policy.maxRequestsPerWindow,
            maxCostUsd = policy.maxCostUsdPerWindow,
            windowMs = policy.windowMs,
            remainingRequests = (policy.maxRequestsPerWindow - requests).coerceAtLeast(0),
            remainingCostUsd = (policy.maxCostUsdPerWindow - cost).coerceAtLeast(0.0),
            exhausted = requests >= policy.maxRequestsPerWindow || cost >= policy.maxCostUsdPerWindow,
        )
    }

    @Synchronized
    fun check(estimatedCostUsd: Double?, nowMs: Long = clock()): BudgetDecision {
        if (estimatedCostUsd != null && (!estimatedCostUsd.isFinite() || estimatedCostUsd < 0.0)) {
            return BudgetDecision(false, "Estimated cost is invalid.")
        }
        val u = usage(nowMs)
        if (u.requestsInWindow >= policy.maxRequestsPerWindow) return BudgetDecision(false, "Request budget exhausted (${u.requestsInWindow}/${policy.maxRequestsPerWindow}).", estimatedCostUsd)
        if (u.costUsdInWindow >= policy.maxCostUsdPerWindow) return BudgetDecision(false, "Cost budget exhausted (\$${"%.6f".format(Locale.ROOT, u.costUsdInWindow)}/\$${"%.6f".format(Locale.ROOT, policy.maxCostUsdPerWindow)}).", estimatedCostUsd)
        if (estimatedCostUsd != null && u.costUsdInWindow + estimatedCostUsd > policy.maxCostUsdPerWindow + 1e-12) {
            return BudgetDecision(false, "Estimated cost \$${"%.6f".format(Locale.ROOT, estimatedCostUsd)} would exceed remaining budget \$${"%.6f".format(Locale.ROOT, u.remainingCostUsd)}.", estimatedCostUsd)
        }
        return BudgetDecision(true, "Within request and cost budget.", estimatedCostUsd)
    }

    @Synchronized
    fun record(costUsd: Double, nowMs: Long = clock()) {
        val safeCost = if (costUsd.isFinite() && costUsd >= 0.0) costUsd else 0.0
        prune(nowMs)
        spends.addLast(Spend(nowMs, safeCost))
    }

    @Synchronized
    fun reset() = spends.clear()
}

@Serializable
data class TokenCostEntry(
    val requestId: String,
    val modelId: String?,
    val promptTokens: Int,
    val completionTokens: Int,
    val computedCostUsd: Double?,
    val reportedCostUsd: Double?,
    val atMs: Long,
)

class TokenCostMonitor(private val clock: () -> Long = { 0L }, private val maxEntries: Int = 500) {
    private val entriesLog = ArrayDeque<TokenCostEntry>()

    @Synchronized
    fun computeCost(model: ModelCapability?, usage: AiUsage): Double? {
        val reported = usage.costUsd
        val computed = if (model != null && model.promptPricePerToken != null && model.completionPricePerToken != null) {
            usage.promptTokens * model.promptPricePerToken + usage.completionTokens * model.completionPricePerToken
        } else null
        return reported ?: computed
    }

    @Synchronized
    fun record(requestId: String, modelId: String?, model: ModelCapability?, usage: AiUsage, nowMs: Long = clock()): TokenCostEntry {
        val entry = TokenCostEntry(
            requestId = requestId,
            modelId = modelId,
            promptTokens = usage.promptTokens,
            completionTokens = usage.completionTokens,
            computedCostUsd = if (model != null && model.promptPricePerToken != null && model.completionPricePerToken != null) usage.promptTokens * model.promptPricePerToken + usage.completionTokens * model.completionPricePerToken else null,
            reportedCostUsd = usage.costUsd,
            atMs = nowMs,
        )
        entriesLog.addLast(entry)
        while (entriesLog.size > maxEntries) entriesLog.removeFirst()
        return entry
    }

    @Synchronized
    fun totalCostUsd(): Double = entriesLog.sumOf { it.reportedCostUsd ?: it.computedCostUsd ?: 0.0 }

    @Synchronized
    fun entries(): List<TokenCostEntry> = entriesLog.toList()
}

sealed interface StructuredValidation {
    data class Valid(val json: String, val parsed: JsonObject) : StructuredValidation
    data class Invalid(val reasons: List<String>) : StructuredValidation
}

object StructuredOutputValidator {
    private val json = Json { isLenient = false }

    fun validate(raw: String?, spec: StructuredOutputSpec): StructuredValidation {
        if (raw.isNullOrBlank()) return StructuredValidation.Invalid(listOf("Structured output is empty."))
        if (raw.length > spec.maxChars) return StructuredValidation.Invalid(listOf("Structured output exceeds maxChars=${spec.maxChars}."))
        val element: JsonElement = runCatching { json.parseToJsonElement(raw) }.getOrElse { return StructuredValidation.Invalid(listOf("Malformed JSON: ${it.message ?: "parse error"}")) }
        if (element !is JsonObject) return StructuredValidation.Invalid(listOf("Root must be a JSON object."))
        val reasons = ArrayList<String>()
        checkDepth(element, 0, spec.maxDepth, reasons)
        for (field in spec.requiredFields) {
            if (!element.containsKey(field) || element[field] is JsonNull) reasons.add("Missing required field '$field'.")
        }
        if (spec.allowedFields.isNotEmpty()) {
            element.keys.filter { it !in spec.allowedFields }.forEach { reasons.add("Unexpected field '$it'.") }
        }
        for ((field, type) in spec.fieldTypes) {
            val v = element[field] ?: continue
            if (v is JsonNull) continue
            if (!typeMatches(v, type)) reasons.add("Field '$field' must be ${type.name}.")
        }
        return if (reasons.isEmpty()) StructuredValidation.Valid(raw, element) else StructuredValidation.Invalid(reasons)
    }

    private fun checkDepth(e: JsonElement, depth: Int, maxDepth: Int, reasons: MutableList<String>) {
        if (depth > maxDepth) {
            reasons.add("JSON exceeds maxDepth=$maxDepth.")
            return
        }
        when (e) {
            is JsonObject -> e.values.forEach { checkDepth(it, depth + 1, maxDepth, reasons) }
            is JsonArray -> e.forEach { checkDepth(it, depth + 1, maxDepth, reasons) }
            else -> Unit
        }
    }

    private fun typeMatches(e: JsonElement, type: StructuredFieldType): Boolean = when (type) {
        StructuredFieldType.STRING -> e is JsonPrimitive && e.isString
        StructuredFieldType.BOOLEAN -> e is JsonPrimitive && !e.isString && (e.content == "true" || e.content == "false")
        StructuredFieldType.NUMBER -> e is JsonPrimitive && !e.isString && e.content.toDoubleOrNull() != null
        StructuredFieldType.INTEGER -> e is JsonPrimitive && !e.isString && e.content.toLongOrNull() != null
        StructuredFieldType.OBJECT -> e is JsonObject
        StructuredFieldType.ARRAY -> e is JsonArray
    }
}

@Serializable
data class AiRequestAuditEntry(
    val auditId: String,
    val requestId: String,
    val taskKind: AiTaskKind,
    val modelId: String?,
    val endpointProvider: String?,
    val messageCount: Int,
    val promptChars: Int,
    val promptHashSha256: String,
    val sentFieldSummary: List<String>,
    val structuredOutputRequired: Boolean,
    val toolNames: List<String>,
    val status: AiExecutionStatus,
    val errorCode: String? = null,
    val httpStatus: Int? = null,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val costUsd: Double? = null,
    val fallbackFrom: String? = null,
    val latencyMs: Long = 0L,
    val dataCollectionDenyRequested: Boolean = false,
    val dataCollectionDenyApplied: Boolean = false,
    val zdrRequested: Boolean = false,
    val zdrApplied: Boolean = false,
    val timestampMs: Long = 0L,
)

interface AiAuditSink {
    fun record(entry: AiRequestAuditEntry)
    fun entries(): List<AiRequestAuditEntry>
}

class InMemoryAiAuditSink(private val limit: Int = 500) : AiAuditSink {
    private val log = ArrayDeque<AiRequestAuditEntry>()
    private val sequence = AtomicLong(0)

    @Synchronized
    override fun record(entry: AiRequestAuditEntry) {
        // Audit entries never contain prompt content or credentials; sanitize again defensively.
        val safe = entry.copy(
            auditId = entry.auditId.ifBlank { "audit-${sequence.incrementAndGet()}" },
            errorCode = entry.errorCode?.let { LogRedactor.redact(it) },
        )
        log.addLast(safe)
        while (log.size > limit) log.removeFirst()
    }

    @Synchronized
    override fun entries(): List<AiRequestAuditEntry> = log.toList()
}

object AiAuditBuilder {
    fun build(
        request: AiExecutionRequest,
        modelId: String?,
        endpointProvider: String?,
        status: AiExecutionStatus,
        usage: AiUsage,
        auditId: String,
        privacyApplied: PrivacyApplied?,
        errorCode: String? = null,
        httpStatus: Int? = null,
        fallbackFrom: String? = null,
        latencyMs: Long = 0L,
        nowMs: Long = 0L,
        toolNames: List<String> = emptyList(),
    ): AiRequestAuditEntry {
        val promptText = request.messages.joinToString("\n") { "${it.role}:${it.content}" }
        val sent = buildList {
            add("task_kind")
            add("messages")
            if (request.structuredOutput != null) add("response_format")
            if (request.allowTools) add("tool_definitions")
            if (request.privacy.dataCollectionDeny) add("provider.data_collection=deny")
            if (request.privacy.zeroDataRetention) add("provider.zdr=true")
        }
        return AiRequestAuditEntry(
            auditId = auditId,
            requestId = request.requestId,
            taskKind = request.taskKind,
            modelId = modelId,
            endpointProvider = endpointProvider,
            messageCount = request.messages.size,
            promptChars = promptText.length,
            promptHashSha256 = com.fot.core.p23.common.Hashing.sha256(promptText),
            sentFieldSummary = sent,
            structuredOutputRequired = request.structuredOutput != null,
            toolNames = toolNames.ifEmpty { request.toolNames },
            status = status,
            errorCode = errorCode,
            httpStatus = httpStatus,
            promptTokens = usage.promptTokens,
            completionTokens = usage.completionTokens,
            costUsd = usage.costUsd,
            fallbackFrom = fallbackFrom,
            latencyMs = latencyMs,
            dataCollectionDenyRequested = request.privacy.dataCollectionDeny,
            dataCollectionDenyApplied = privacyApplied?.dataCollectionDenyApplied ?: false,
            zdrRequested = request.privacy.zeroDataRetention,
            zdrApplied = privacyApplied?.zdrApplied ?: false,
            timestampMs = nowMs,
        )
    }
}
