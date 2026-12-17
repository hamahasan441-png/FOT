package com.fot.services.gateway

import com.fot.core.p23.ai.AiExecutionRequest
import com.fot.core.p23.ai.AiUsage
import com.fot.core.p23.ai.PrivacyPolicy
import com.fot.core.p23.ai.RemoteCallResult
import com.fot.core.p23.ai.RemoteModelRecord
import com.fot.core.p23.ai.StructuredFieldType
import com.fot.core.p23.ai.StructuredOutputSpec
import com.fot.core.p23.common.IntegrationStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

data class RawCompletion(
    val actualModelId: String,
    val endpointProvider: String?,
    val content: String,
    val usage: AiUsage,
    val latencyMs: Long,
    val fallbackUsed: Boolean,
)

/**
 * Server-side OpenRouter HTTP client. The API key stays in this process and is never logged or
 * returned in responses. Model discovery is dynamic; no model IDs are hardcoded. Privacy support
 * flags are set to true only when endpoint metadata explicitly declares support; otherwise they
 * stay null so the fail-closed router excludes the model.
 */
class OpenRouterClient(
    private val baseUrl: String = "https://openrouter.ai/api/v1",
    private val apiKey: String?,
    private val httpClient: OkHttpClient,
    private val maxRetries: Int = 2,
    private val maxEndpointLookups: Int = 25,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    val configured: Boolean get() = !apiKey.isNullOrBlank()

    private fun base(): String = baseUrl.trim().trimEnd('/')

    private fun requestBuilder(path: String): Request.Builder {
        val b = Request.Builder().url(base() + path).header("Accept", "application/json").header("X-Title", "FOT AI Gateway")
        apiKey?.takeIf { it.isNotBlank() }?.let { b.header("Authorization", "Bearer $it") }
        return b
    }

    private fun getText(path: String): RemoteCallResult<String> {
        return try {
            httpClient.newCall(requestBuilder(path).get().build()).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    RemoteCallResult.Success(text)
                } else {
                    val parsed = parseErrorBody(text, response.code)
                    RemoteCallResult.Failure(parsed.first, parsed.second, response.code, retryable = response.code == 429 || response.code >= 500, errorType = parsed.third)
                }
            }
        } catch (timeout: SocketTimeoutException) {
            RemoteCallResult.Failure("TIMEOUT", "OpenRouter request timed out.", retryable = true)
        } catch (io: IOException) {
            RemoteCallResult.Failure("NETWORK_ERROR", "OpenRouter request failed: ${io.javaClass.simpleName}", retryable = true)
        }
    }

    private fun parseErrorBody(text: String, httpStatus: Int): Triple<String, String, String?> {
        val obj = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
        val err = obj?.get("error") as? JsonObject
        val rawMsg = (err?.get("message") as? JsonPrimitive)?.content ?: "OpenRouter HTTP $httpStatus"
        val message = SecretRedactor.redact(rawMsg, listOf(apiKey)).take(300)
        val metadata = err?.get("metadata") as? JsonObject
        val errorType = (metadata?.get("error_type") as? JsonPrimitive)?.content
        val code = when (httpStatus) {
            401, 403 -> "AUTH_FAILED"
            402 -> "INSUFFICIENT_CREDITS"
            429 -> "RATE_LIMITED"
            408 -> "TIMEOUT"
            else -> "HTTP_$httpStatus"
        }
        return Triple(code, message, errorType)
    }

    fun discoverModels(): RemoteCallResult<com.fot.core.p23.ai.ModelRegistrySnapshot> {
        if (!configured) return RemoteCallResult.Failure("PROVIDER_NOT_CONFIGURED", "OPENROUTER_API_KEY is not set on the gateway.")
        val now = clock()
        val modelsText = when (val r = getText("/models")) {
            is RemoteCallResult.Failure -> return r
            is RemoteCallResult.Success -> r.value
        }
        val root = runCatching { json.parseToJsonElement(modelsText) as? JsonObject }.getOrNull()
            ?: return RemoteCallResult.Failure("MALFORMED_RESPONSE", "OpenRouter /models response is not a JSON object.")
        val data = root["data"] as? JsonArray
            ?: return RemoteCallResult.Failure("MALFORMED_RESPONSE", "OpenRouter /models response has no data array.")
        val baseRecords = ArrayList<RemoteModelRecord>()
        for (el in data) {
            val o = el as? JsonObject ?: continue
            val id = stringOf(o["id"]) ?: continue
            if (!id.contains('/')) continue
            val pricing = o["pricing"] as? JsonObject
            val architecture = o["architecture"] as? JsonObject
            val topProvider = o["top_provider"] as? JsonObject
            val params = (o["supported_parameters"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty()
            val prompt = stringOf(pricing?.get("prompt"))?.toDoubleOrNull()
            val completion = stringOf(pricing?.get("completion"))?.toDoubleOrNull()
            baseRecords.add(
                RemoteModelRecord(
                    id = id,
                    name = stringOf(o["name"]) ?: id,
                    contextLength = stringOf(o["context_length"])?.toIntOrNull() ?: 0,
                    promptPricePerToken = prompt?.takeIf { it.isFinite() && it >= 0.0 },
                    completionPricePerToken = completion?.takeIf { it.isFinite() && it >= 0.0 },
                    supportedParameters = params.distinct(),
                    architectureModality = stringOf(architecture?.get("modality")),
                    topProviderName = stringOf(topProvider?.get("name")),
                ),
            )
        }
        if (baseRecords.isEmpty()) return RemoteCallResult.Failure("MALFORMED_RESPONSE", "OpenRouter /models returned no usable model records.")

        // ZDR model ids from /endpoints/zdr. Failure is non-fatal: zdr stays unverified (null).
        val zdrModelIds = HashSet<String>()
        var zdrNote = "zdr list unavailable"
        when (val zdrCall = getText("/endpoints/zdr")) {
            is RemoteCallResult.Success -> {
                zdrModelIds.addAll(extractZdrModelIds(runCatching { json.parseToJsonElement(zdrCall.value) }.getOrNull()))
                zdrNote = "zdr endpoint ids=${zdrModelIds.size}"
            }
            is RemoteCallResult.Failure -> zdrNote = "zdr list failed: ${zdrCall.code}"
        }

        var denyVerified = 0
        var zdrVerified = 0
        var lookups = 0
        val enriched = baseRecords.map { rec ->
            if (lookups >= maxEndpointLookups) return@map rec
            lookups++
            val parts = rec.id.split('/')
            if (parts.size != 2) return@map rec
            val path = "/models/${encodeSegment(parts[0])}/${encodeSegment(parts[1])}/endpoints"
            val text = when (val call = getText(path)) {
                is RemoteCallResult.Failure -> return@map rec
                is RemoteCallResult.Success -> call.value
            }
            val info = parseEndpoints(text, rec.id, zdrModelIds)
            if (info.denySupported) denyVerified++
            if (info.zdrSupported) zdrVerified++
            rec.copy(
                endpointCount = info.endpointCount,
                endpointSupportsDataCollectionDeny = if (info.denySupported) true else null,
                endpointSupportsZdr = if (info.zdrSupported) true else null,
            )
        }
        val snapshot = com.fot.core.p23.ai.ModelRegistrySnapshot(
            discoveredAtEpochMs = now,
            sourceUrl = base() + "/models",
            sourceStatus = IntegrationStatus.CONFIGURED,
            models = enriched,
            note = "Dynamic discovery: ${enriched.size} model(s); endpoint lookups=$lookups (max $maxEndpointLookups); deny-verified=$denyVerified; zdr-verified=$zdrVerified; $zdrNote. Unverified privacy flags stay null and are excluded by the fail-closed router.",
        )
        return RemoteCallResult.Success(snapshot)
    }

    private fun encodeSegment(s: String): String = URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20")

    private fun extractZdrModelIds(el: JsonElement?): Set<String> {
        val out = LinkedHashSet<String>()
        fun visit(e: JsonElement?) {
            when (e) {
                is JsonObject -> {
                    for (key in listOf("model_id", "modelId", "model", "id")) {
                        val v = (e[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
                        if (v != null && v.contains('/')) out.add(v)
                    }
                    e["data"]?.let { visit(it) }
                    e["endpoints"]?.let { visit(it) }
                }
                is JsonArray -> e.forEach { item ->
                    if (item is JsonPrimitive && item.isString && item.content.contains('/')) out.add(item.content)
                    else visit(item)
                }
                else -> Unit
            }
        }
        visit(el)
        return out
    }

    private data class EndpointPrivacy(val endpointCount: Int, val denySupported: Boolean, val zdrSupported: Boolean)

    private fun parseEndpoints(text: String, modelId: String, zdrModelIds: Set<String>): EndpointPrivacy {
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return EndpointPrivacy(0, false, zdrModelIds.contains(modelId))
        val dataObj = root["data"] as? JsonObject
        val endpoints: List<JsonElement> = when {
            dataObj?.get("endpoints") is JsonArray -> (dataObj["endpoints"] as JsonArray).toList()
            root["endpoints"] is JsonArray -> (root["endpoints"] as JsonArray).toList()
            else -> emptyList()
        }
        if (endpoints.isEmpty()) return EndpointPrivacy(0, false, zdrModelIds.contains(modelId))
        var deny = false
        var zdr = zdrModelIds.contains(modelId)
        for (ep in endpoints) {
            val o = ep as? JsonObject ?: continue
            val policy = o["data_policy"] as? JsonObject
            val denyMarker = boolTrue(o["supports_data_collection_deny"]) || boolTrue(o["deny_data_collection"]) ||
                stringOf(o["data_collection"])?.equals("deny", ignoreCase = true) == true ||
                (policy != null && (stringOf(policy["data_collection"])?.equals("deny", ignoreCase = true) == true || boolTrue(policy["deny"])))
            val zdrMarker = boolTrue(o["supports_zdr"]) || boolTrue(o["zero_data_retention"]) || boolTrue(o["zdr"]) ||
                (policy != null && (boolTrue(policy["zdr"]) || boolTrue(policy["zero_data_retention"])))
            if (denyMarker) deny = true
            if (zdrMarker) zdr = true
        }
        return EndpointPrivacy(endpoints.size, deny, zdr)
    }

    private fun boolTrue(e: JsonElement?): Boolean = (e as? JsonPrimitive)?.let { !it.isString && it.content == "true" } == true

    private fun stringOf(e: JsonElement?): String? = when (e) {
        is JsonPrimitive -> if (e.isString) e.content else e.content.takeIf { it.isNotBlank() }
        else -> null
    }

    private fun propertySchema(type: StructuredFieldType): JsonObject = when (type) {
        StructuredFieldType.STRING -> buildJsonObject { put("type", "string") }
        StructuredFieldType.NUMBER -> buildJsonObject { put("type", "number") }
        StructuredFieldType.INTEGER -> buildJsonObject { put("type", "integer") }
        StructuredFieldType.BOOLEAN -> buildJsonObject { put("type", "boolean") }
        StructuredFieldType.OBJECT -> buildJsonObject { put("type", "object") }
        StructuredFieldType.ARRAY -> buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) }
    }

    private fun responseFormat(spec: StructuredOutputSpec): JsonObject {
        val fields = (spec.allowedFields.ifEmpty { spec.requiredFields } + spec.requiredFields).distinct()
        return buildJsonObject {
            put("type", "json_schema")
            put("json_schema", buildJsonObject {
                put("name", spec.schemaName)
                put("strict", true)
                put("schema", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        fields.forEach { field ->
                            put(field, propertySchema(spec.fieldTypes[field] ?: StructuredFieldType.STRING))
                        }
                    })
                    put("required", buildJsonArray { spec.requiredFields.forEach { add(JsonPrimitive(it)) } })
                    put("additionalProperties", false)
                })
            })
        }
    }

    private fun providerPreferencesJson(privacy: PrivacyPolicy, fallbacksAllowed: Boolean): JsonObject = buildJsonObject {
        if (privacy.dataCollectionDeny) put("data_collection", "deny")
        if (privacy.zeroDataRetention) put("zdr", true)
        put("allow_fallbacks", privacy.allowFallbacks && fallbacksAllowed)
        put("require_parameters", privacy.requireParameters)
    }

    /**
     * Bounded chat completion call. Returns a typed failure for HTTP/network errors; retries only
     * 408/429/5xx and transient timeouts up to maxRetries. A structured-output schema is sent when
     * the caller supplied one. Privacy settings passed in [privacy] must already be verified.
     */
    fun chatCompletion(
        request: AiExecutionRequest,
        primaryModelId: String,
        fallbackModelIds: List<String>,
        fallbacksAllowedByPolicy: Boolean,
    ): RemoteCallResult<RawCompletion> {
        if (!configured) return RemoteCallResult.Failure("PROVIDER_NOT_CONFIGURED", "OPENROUTER_API_KEY is not set on the gateway.")
        val body = buildJsonObject {
            put("model", primaryModelId)
            if (fallbackModelIds.isNotEmpty() && fallbacksAllowedByPolicy && request.privacy.allowFallbacks) {
                put("models", buildJsonArray {
                    add(JsonPrimitive(primaryModelId))
                    fallbackModelIds.forEach { add(JsonPrimitive(it)) }
                })
            }
            put("messages", buildJsonArray {
                request.messages.forEach { m ->
                    add(buildJsonObject { put("role", m.role); put("content", m.content) })
                }
            })
            put("max_tokens", request.maxOutputTokens)
            put("temperature", request.temperature)
            put("stream", false)
            put("usage", buildJsonObject { put("include", true) })
            request.structuredOutput?.let { put("response_format", responseFormat(it)) }
            put("provider", providerPreferencesJson(request.privacy, fallbacksAllowedByPolicy))
        }.toString()
        val httpRequest = requestBuilder("/chat/completions")
            .header("Content-Type", "application/json")
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        var attempt = 0
        var lastFailure: RemoteCallResult.Failure? = null
        while (attempt <= maxRetries) {
            val started = clock()
            try {
                httpClient.newCall(httpRequest).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (response.isSuccessful) {
                        val parsed = parseCompletion(text, primaryModelId, attempt, clock() - started)
                        if (parsed != null) return parsed
                        return RemoteCallResult.Failure("MALFORMED_RESPONSE", "OpenRouter returned a malformed completion payload.", response.code, retryable = false)
                    }
                    val triple = parseErrorBody(text, response.code)
                    val retryAfterMs = response.header("Retry-After")?.toLongOrNull()?.let { (it * 1000L).coerceIn(0L, 2_000L) }
                    lastFailure = RemoteCallResult.Failure(triple.first, triple.second, response.code, retryable = response.code == 429 || response.code == 408 || response.code >= 500, errorType = triple.third, retryAfterMs = retryAfterMs)
                    if (!lastFailure.retryable) return lastFailure
                }
            } catch (timeout: SocketTimeoutException) {
                lastFailure = RemoteCallResult.Failure("TIMEOUT", "OpenRouter request timed out.", retryable = true)
            } catch (io: IOException) {
                val timedOut = io is java.io.InterruptedIOException && io.message?.contains("timeout", ignoreCase = true) == true
                lastFailure = if (timedOut) RemoteCallResult.Failure("TIMEOUT", "OpenRouter request timed out.", retryable = true)
                else RemoteCallResult.Failure("NETWORK_ERROR", "OpenRouter request failed: ${io.javaClass.simpleName}", retryable = true)
            }
            attempt++
            if (attempt <= maxRetries && lastFailure?.retryable == true) {
                val delay = (lastFailure.retryAfterMs ?: (150L * attempt)).coerceIn(1L, 2_000L)
                runCatching { sleep(delay) }
            }
        }
        return lastFailure ?: RemoteCallResult.Failure("ERROR", "OpenRouter request failed.")
    }

    private fun parseCompletion(text: String, primaryModelId: String, attempt: Int, latencyMs: Long): RemoteCallResult<RawCompletion>? {
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val choices = root["choices"] as? JsonArray ?: return null
        val first = choices.firstOrNull() as? JsonObject ?: return null
        val message = first["message"] as? JsonObject ?: return null
        val content: String? = when (val c = message["content"]) {
            is JsonPrimitive -> c.content
            is JsonArray -> c.mapNotNull { part ->
                when (part) {
                    is JsonPrimitive -> part.content
                    is JsonObject -> (part["text"] as? JsonPrimitive)?.content
                    else -> null
                }
            }.joinToString("")
            else -> null
        }
        val actualModel = stringOf(root["model"])?.takeIf { it.isNotBlank() } ?: primaryModelId
        val provider = stringOf(root["provider"])
        val usageObj = root["usage"] as? JsonObject
        val promptTokens = stringOf(usageObj?.get("prompt_tokens"))?.toIntOrNull() ?: 0
        val completionTokens = stringOf(usageObj?.get("completion_tokens"))?.toIntOrNull() ?: 0
        val totalTokens = stringOf(usageObj?.get("total_tokens"))?.toIntOrNull() ?: (promptTokens + completionTokens)
        val cost = stringOf(usageObj?.get("cost"))?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
        val usage = AiUsage(
            promptTokens = promptTokens.coerceAtLeast(0),
            completionTokens = completionTokens.coerceAtLeast(0),
            totalTokens = totalTokens.coerceAtLeast(0),
            costUsd = cost,
        )
        return RemoteCallResult.Success(
            RawCompletion(
                actualModelId = actualModel,
                endpointProvider = provider,
                content = content.orEmpty(),
                usage = usage,
                latencyMs = latencyMs,
                fallbackUsed = actualModel != primaryModelId,
            ),
        )
    }

    companion object {
        fun buildHttpClient(timeoutMs: Long = 35_000L): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(timeoutMs.coerceIn(100L, 300_000L), TimeUnit.MILLISECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .callTimeout(timeoutMs.coerceIn(100L, 300_000L), TimeUnit.MILLISECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
}
