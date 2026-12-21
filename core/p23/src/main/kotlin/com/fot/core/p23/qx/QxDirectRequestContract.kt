package com.fot.core.p23.qx

import kotlinx.serialization.json.*

/** Pure wire contract; no network, credentials or automatic provider selection. */
object QxDirectRequestContract {
    fun encode(request: QxDirectPolicy.Request): String {
        require(QxDirectPolicy.check(request) is QxDirectPolicy.Decision.Allowed)
        return buildJsonObject {
            put("model", request.model)
            put("max_tokens", request.maxOutputTokens)
            put("stream", false)
            putJsonObject("provider") {
                put("allow_fallbacks", false)
                put("data_collection", "deny")
                put("zdr", true)
            }
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    put("content", request.publicText)
                }
            }
        }.toString()
    }

    fun decode(expectedModel: String, body: String): String? = try {
        require(body.length <= 262144)
        val root = Json.parseToJsonElement(body).jsonObject
        require(root["error"] == null)
        require(root["model"]?.jsonPrimitive?.content == expectedModel)
        val choices = root.getValue("choices").jsonArray
        require(choices.size == 1)
        val choice = choices.single().jsonObject
        require(choice["finish_reason"]?.jsonPrimitive?.content == "stop")
        val message = choice.getValue("message").jsonObject
        require(message["role"]?.jsonPrimitive?.content == "assistant")
        message.getValue("content").jsonPrimitive.takeIf { it.isString }
            ?.content?.takeIf { it.isNotBlank() }
    } catch (_: Exception) { null }
}
