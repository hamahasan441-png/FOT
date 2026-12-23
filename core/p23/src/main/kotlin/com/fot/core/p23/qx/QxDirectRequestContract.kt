package com.fot.core.p23.qx

import com.fot.core.p23.ai.AiExecutionRequest
import kotlinx.serialization.json.*
import java.math.BigDecimal

/** ZDR support is checked against the public endpoint list, never inferred from model listings. */
internal data class QxRoute(
    val canonical: String, val tag: String, val provider: String,
    val input: BigDecimal, val output: BigDecimal,
)

internal object QxDirectRequestContract {
    const val INPUT = 8192
    const val OUTPUT = 800

    /** What an endpoint must accept: tokens and request parameters. */
    class Need(val input: Int, val output: Int, val parameters: Set<String>)
    private val ANSWER = Need(INPUT, OUTPUT, setOf("max_tokens", "response_format"))
    private val id = Regex("[A-Za-z0-9][A-Za-z0-9._-]*/[A-Za-z0-9][A-Za-z0-9._-]*")
    fun exact(model: String) = model.length <= 200 && id.matches(model) &&
        !model.startsWith("openrouter/", ignoreCase = true)

    private fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.also { require(it.isString) }.content
    private fun JsonObject.price(key: String): BigDecimal {
        val raw = string(key)
        require(raw.length in 1..36)
        return raw.toBigDecimal().also {
            require(it.scale() in 0..18 && it.signum() >= 0 && it <= BigDecimal.ONE)
        }
    }

    fun canonical(models: String, model: String): String {
        require(exact(model))
        val data = Json.parseToJsonElement(models).jsonObject.getValue("data").jsonArray
        val row = data.single { it.jsonObject.string("id") == model }.jsonObject
        require("text" in row.getValue("architecture").jsonObject.getValue("output_modalities")
            .jsonArray.map { it.jsonPrimitive.content })
        return row.string("canonical_slug").also { require(exact(it)) }
    }

    fun routes(zdr: String, model: String, canonical: String, need: Need = ANSWER): List<QxRoute> {
        require(exact(model) && exact(canonical))
        val data = Json.parseToJsonElement(zdr).jsonObject.getValue("data").jsonArray
        require(data.size <= 20_000)
        // The ZDR feed uses the public model ID. Bind the catalog revision separately
        // so an alias retargeted between preview and consent invalidates the quote.
        val groups = data.map { it.jsonObject }.filter { it.string("model_id") == model }
            .groupBy { it.string("tag") }
        return groups.mapNotNull { (tag, rows) ->
            val row = rows.singleOrNull() ?: return@mapNotNull null
            runCatching {
                require(tag.length <= 120 && Regex("[a-z0-9_-]+(/[a-z0-9._-]+)*").matches(tag))
                // A bare provider slug can also select its qualified sub-endpoints.
                require(groups.keys.none { it.startsWith("$tag/") })
                require(row["safety_retention"] == JsonPrimitive(false) && row["status"] == JsonPrimitive(0))
                require(row["service_tier"] == JsonNull)
                val params = row.getValue("supported_parameters").jsonArray.map { it.jsonPrimitive.content }
                require(params.containsAll(need.parameters))
                require(row.getValue("context_length").jsonPrimitive.int >= need.input + need.output)
                for ((key, min) in mapOf("max_prompt_tokens" to need.input, "max_completion_tokens" to need.output)) {
                    val limit = row.getValue(key)
                    require(limit == JsonNull || limit.jsonPrimitive.int >= min)
                }
                val pricing = row.getValue("pricing").jsonObject
                val input = pricing.price("prompt")
                val output = pricing.price("completion")
                require(input.signum() > 0 || output.signum() > 0)
                for (key in pricing.keys) when (key) {
                    "prompt", "completion", "audio", "image", "image_token", "image_output",
                    "audio_output", "input_audio_cache", "web_search" -> Unit // text only, tools disabled
                    "discount" -> require(pricing.getValue(key).jsonPrimitive.double in 0.0..1.0)
                    "input_cache_read", "input_cache_write", "input_cache_write_1h" -> require(pricing.price(key) <= input)
                    "request", "internal_reasoning" -> require(pricing.price(key).signum() == 0)
                    else -> error("Unsupported pricing")
                }
                val name = row.string("provider_name")
                require(name.length in 1..100 && name.none { it.isISOControl() })
                QxRoute(canonical, tag, name, input, output)
            }.getOrNull()
        }.sortedBy { it.tag }
    }

    /** Only this endpoint, no storage of data, and no higher price than the one that was reserved. */
    fun provider(route: QxRoute): JsonObject = buildJsonObject {
        putJsonArray("only") { add(route.tag) }
        putJsonArray("order") { add(route.tag) }
        put("allow_fallbacks", false)
        put("require_parameters", true)
        put("data_collection", "deny")
        put("zdr", true)
        putJsonObject("max_price") {
            put("prompt", route.input.movePointRight(6).toPlainString())
            put("completion", route.output.movePointRight(6).toPlainString())
            put("request", "0")
        }
    }

    fun encode(request: AiExecutionRequest, policy: QxDirectPolicy.Request, route: QxRoute): String {
        require(QxDirectPolicy.check(policy) is QxDirectPolicy.Decision.Allowed)
        require(request.modelOverride == policy.model && request.maxOutputTokens == policy.maxOutputTokens)
        require(request.messages.joinToString("\n") { it.content } == policy.publicText)
        require(!request.allowTools && request.toolNames.isEmpty())
        return buildJsonObject {
            put("model", policy.model)
            put("max_tokens", policy.maxOutputTokens)
            put("stream", false)
            putJsonObject("response_format") { put("type", "json_object") }
            put("provider", provider(route))
            putJsonArray("messages") {
                for (message in request.messages) addJsonObject {
                    put("role", message.role)
                    put("content", message.content)
                }
            }
        }.toString()
    }

    fun decode(model: String, provider: String, body: String, reserved: BigDecimal): String {
        require(body.length <= 262144)
        val root = Json.parseToJsonElement(body).jsonObject
        require("error" !in root && root.string("model") == model && root.string("provider") == provider)
        val choice = root.getValue("choices").jsonArray.single().jsonObject
        require("error" !in choice && choice.string("finish_reason") == "stop")
        val message = choice.getValue("message").jsonObject
        require(message.string("role") == "assistant")
        require(listOf("tool_calls", "function_call", "refusal").all { message[it] == null || message[it] == JsonNull })
        val usage = root.getValue("usage").jsonObject
        require(usage.getValue("prompt_tokens").jsonPrimitive.int in 1..INPUT)
        require(usage.getValue("completion_tokens").jsonPrimitive.int in 1..OUTPUT)
        val cost = usage.getValue("cost").jsonPrimitive.content
        require(cost.length <= 36 && cost.toBigDecimal() in BigDecimal.ZERO..reserved)
        return message.string("content").also { require(it.isNotBlank() && it.length <= 4000) }
    }
}
