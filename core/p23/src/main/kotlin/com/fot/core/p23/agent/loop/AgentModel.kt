package com.fot.core.p23.agent.loop

import com.fot.core.p23.agent.ToolInputField
import com.fot.core.p23.agent.ToolInputType
import com.fot.core.p23.omega.ai.AiUsage
import java.math.BigDecimal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** A call that ran and what FOT answered. [id] is that of its evidence, and [ok] is false when it failed. */
class AgentTurn(val id: String, val ok: Boolean, val tool: String, val args: Map<String, String>, val result: String)

/**
 * A request to the model: the rules, the state of the task, and the tools it may call now. A small request holds the calls
 * that ran as [turns] between [user] and [then], because small models learned to work in that form. The others have them in [user].
 */
class AgentPrompt(val system: String, val user: String, val tools: List<AgentToolSpec>, val turns: List<AgentTurn> = emptyList(), val then: String = "")

/** A call that the model asks for. It has no effect until FOT checked and ran it. */
class ModelCall(val tool: String, val args: JsonObject)

sealed interface AgentReply {
    /** What was set aside for the request before it was sent. It is never paid back. */
    val reservedUsd: BigDecimal
    /** What the request really used, or null when the provider did not say it. */
    val usage: AiUsage?

    class Calls(val calls: List<ModelCall>, override val reservedUsd: BigDecimal, override val usage: AiUsage? = null) : AgentReply
    /** The model answered, but not with calls that can be read. */
    class Unreadable(val reason: String, override val reservedUsd: BigDecimal, override val usage: AiUsage? = null) : AgentReply
    /** No answer. [again] is true when the provider refused the work for the moment, so another request makes sense after [waitMs], if it named a time. */
    class Failed(val reason: String, override val reservedUsd: BigDecimal, val again: Boolean = false, val waitMs: Long = 0, override val usage: AiUsage? = null) : AgentReply
}

/** The AI model of the owner behind one consent. Every request reserves its highest price first. */
interface AgentModel {
    /** What one request to this model may hold. It is read before every request, because it can shrink. */
    val room: PromptRoom get() = PromptRoom.FULL
    fun ask(requestId: String, prompt: AgentPrompt): AgentReply
    fun cancel()
}

/** Tools as JSON schema for models with tool calls, or as text for the others, and the way back to checked values. */
object AgentWire {
    const val MAX_CALLS = 4
    private const val MAX_ARGUMENTS = 8_000
    private val json = Json { isLenient = false }

    fun schema(fields: List<ToolInputField>): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            for (f in fields) putJsonObject(f.name) {
                put("type", when (f.type) {
                    ToolInputType.STRING -> "string"
                    ToolInputType.INTEGER -> "integer"
                    ToolInputType.NUMBER -> "number"
                    ToolInputType.BOOLEAN -> "boolean"
                    ToolInputType.STRING_LIST -> "array"
                })
                if (f.type == ToolInputType.STRING_LIST) putJsonObject("items") { put("type", "string") }
                if (f.allowedValues.isNotEmpty()) putJsonArray("enum") { f.allowedValues.forEach { add(it) } }
                f.minNumber?.let { put("minimum", number(it)) }
                f.maxNumber?.let { put("maximum", number(it)) }
            }
        }
        putJsonArray("required") { fields.filter { it.required }.forEach { add(it.name) } }
        put("additionalProperties", false)
    }

    private fun number(x: Double): Number = if (x == Math.rint(x) && Math.abs(x) < 1e15) x.toLong() else x

    /** The tools in words, for a model that can only write JSON. */
    fun text(tools: List<AgentToolSpec>): String = tools.joinToString("\n") { t ->
        "- ${t.name}(" + t.fields.joinToString(", ") { f ->
            f.name + (if (f.required) "" else "?") + ": " + when {
                f.allowedValues.isNotEmpty() -> f.allowedValues.joinToString("|")
                f.minNumber != null || f.maxNumber != null -> "${f.type.name.lowercase()} ${f.minNumber?.let(::number) ?: ""}..${f.maxNumber?.let(::number) ?: ""}"
                f.type == ToolInputType.STRING_LIST -> "array of strings"
                else -> f.type.name.lowercase()
            }
        } + "): ${t.description}"
    }

    const val JSON_FORM = "Reply with one JSON object and nothing else: {\"calls\":[{\"tool\":\"NAME\",\"args\":{}}]} with 1 to $MAX_CALLS calls. These are the tools; a question mark means optional:\n"

    /** Calls from a JSON answer; throws when the form is not the agreed one. */
    fun readJson(raw: String): List<ModelCall> {
        val root = json.parseToJsonElement(raw) as JsonObject
        require(root.keys == setOf("calls")) { "Expected exactly the key calls." }
        val calls = (root.getValue("calls") as JsonArray).map { c ->
            val o = c as JsonObject
            require(o.keys == setOf("tool", "args") || o.keys == setOf("tool")) { "Expected the keys tool and args." }
            ModelCall((o.getValue("tool") as JsonPrimitive).content, o["args"]?.let { it as JsonObject } ?: JsonObject(emptyMap()))
        }
        require(calls.size in 1..MAX_CALLS) { "Expected 1 to $MAX_CALLS calls." }
        return calls
    }

    /** The arguments of one tool call as the provider sends them. */
    fun readArguments(raw: String): JsonObject {
        require(raw.length <= MAX_ARGUMENTS) { "The arguments are too long." }
        return if (raw.isBlank()) JsonObject(emptyMap()) else json.parseToJsonElement(raw) as JsonObject
    }

    /** The values as the typed registry takes them, or an error that the model can act on. The registry checks them again. */
    fun arguments(spec: AgentToolSpec, args: JsonObject): Map<String, String> {
        val byName = spec.fields.associateBy { it.name }
        args.keys.firstOrNull { it !in byName }?.let { throw IllegalArgumentException("${spec.name} has no field '$it'. Fields: ${byName.keys.joinToString().ifEmpty { "none" }}.") }
        spec.fields.firstOrNull { it.required && (args[it.name] == null || args[it.name] == JsonNull) }?.let { throw IllegalArgumentException("${spec.name} needs '${it.name}'.") }
        return args.filterValues { it != JsonNull }.mapValues { (name, v) ->
            val f = byName.getValue(name)
            fun wrong(): Nothing = throw IllegalArgumentException("'$name' must be ${if (f.type == ToolInputType.STRING_LIST) "an array of strings" else "of type " + f.type.name.lowercase()}.")
            val text = when (f.type) {
                ToolInputType.STRING_LIST -> (v as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim() ?: wrong() }?.joinToString(",") ?: wrong()
                ToolInputType.STRING -> (v as? JsonPrimitive)?.takeIf { it.isString }?.content ?: wrong()
                ToolInputType.BOOLEAN -> (v as? JsonPrimitive)?.booleanOrNull?.toString() ?: wrong()
                ToolInputType.INTEGER -> (v as? JsonPrimitive)?.content?.takeIf { it.length <= 64 }?.toBigDecimalOrNull()
                    ?.takeIf { it.scale() in -18..64 && it.precision() - it.scale() <= 19 }
                    ?.let { runCatching { it.longValueExact().toString() }.getOrNull() } ?: wrong()
                ToolInputType.NUMBER -> (v as? JsonPrimitive)?.content?.toBigDecimalOrNull()?.takeIf { it.scale() in -15..15 && it.precision() - it.scale() < 16 }?.toPlainString() ?: wrong()
            }
            if (f.allowedValues.isNotEmpty() && text !in f.allowedValues) throw IllegalArgumentException("'$name' must be one of ${f.allowedValues.joinToString()}.")
            if (text.length > f.maxLength) throw IllegalArgumentException("'$name' has more than ${f.maxLength} characters.")
            text
        }
    }
}
