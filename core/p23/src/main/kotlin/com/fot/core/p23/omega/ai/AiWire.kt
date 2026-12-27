package com.fot.core.p23.omega.ai

import com.fot.core.p23.agent.loop.AgentToolSpec
import com.fot.core.p23.agent.loop.AgentWire
import com.fot.core.p23.agent.loop.ModelCall
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** One request. Everything the model may know is in it; no provider keeps a conversation for FOT. */
internal class AiPrompt(val system: String, val user: String, val tools: List<AgentToolSpec> = emptyList())

/** What the model does at this moment. The text itself is not shown before FOT checked it. */
data class AiProgress(val tool: String, val characters: Int) {
    val words: String get() = when {
        characters == 0 && tool.isEmpty() -> "The model thinks"
        tool.isEmpty() -> "The model writes, $characters characters"
        else -> "The model writes a call of $tool, $characters characters"
    }
}

/** A finished answer. [model] is the name that the provider gave. */
internal class WireAnswer(val model: String, val text: String, val calls: List<ModelCall>)

/** The answer cannot be used. [busy] tells that the provider only had no room, so another request makes sense. */
internal class WireProblem(message: String, val busy: Boolean = false) : Exception(message)

/** Puts the events of one streamed answer together. */
internal abstract class WireReader {
    /** Tokens as the provider counted them. The thoughts of a model are part of [output]. */
    var input = 0
        protected set
    var output = 0
        protected set
    protected var open = ""
    protected var written = 0
    val progress get() = AiProgress(open, written)

    abstract fun event(o: JsonObject)
    /** Throws [WireProblem] when the stream ended early or the answer has another form. */
    abstract fun answer(): WireAnswer
}

/** The web format of one provider. The comment of each object names where the format was read. */
internal interface AiWire {
    fun url(model: String): String
    /** The address that lists the models of the key. */
    val models: String
    fun headers(key: String): List<Pair<String, String>>
    fun encode(model: String, prompt: AiPrompt): JsonObject
    fun reader(): WireReader
    /** The names in the answer of [models]. */
    fun names(o: JsonObject): List<String> = o.rows("data").mapNotNull { it.text("id") }

    companion object {
        /** Tokens of one answer, with the thoughts of the model, which count too. */
        const val OUTPUT = 8_192
        const val NO_CALL = "The answer has no tool call. Every answer must call a tool; the last one calls Finish."
        const val CUT = "The answer was cut off."

        fun of(provider: AiProvider): AiWire = when (provider) {
            AiProvider.ANTHROPIC -> AnthropicWire
            AiProvider.OPENAI -> OpenAiWire
            AiProvider.GEMINI -> GeminiWire
            AiProvider.OPENROUTER -> error("OpenRouter has its own connection.")
            AiProvider.PHONE -> error("The model of this phone has no address.")
        }

        fun call(name: String, arguments: String): ModelCall =
            ModelCall(name, runCatching { AgentWire.readArguments(arguments) }.getOrElse { throw WireProblem("The arguments of ${name.take(40)} are not a JSON object.") })

        /** One JSON object of a text answer. Some models put it between the marks of a code block. */
        fun plainJson(text: String): String {
            val t = text.trim()
            return if (t.length > 6 && t.startsWith("```") && t.endsWith("```")) t.removeSurrounding("```").removePrefix("json").trim() else t
        }

        fun parse(text: String): JsonObject = Json.parseToJsonElement(text) as JsonObject
    }
}

internal fun JsonObject.text(name: String): String? = (get(name) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
internal fun JsonObject.number(name: String): Int = (get(name) as? JsonPrimitive)?.intOrNull ?: 0
internal fun JsonObject.child(name: String): JsonObject? = get(name) as? JsonObject
internal fun JsonObject.rows(name: String): List<JsonObject> = (get(name) as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

/**
 * Messages API, version 2026-10-21, from the documentation of Anthropic. Current models refuse a forced tool call, so the
 * instructions ask for one and FOT checks that it came. No fallback model is named: the owner chose one.
 */
internal object AnthropicWire : AiWire {
    private const val VERSION = "2026-10-21"
    private val BUSY = setOf("overloaded_error", "rate_limit_error", "api_error", "timeout_error")
    override val models = "https://api.anthropic.com/v1/models?limit=100"
    override fun url(model: String) = "https://api.anthropic.com/v1/messages"
    override fun headers(key: String) = listOf("x-api-key" to key, "anthropic-version" to VERSION)

    override fun encode(model: String, prompt: AiPrompt) = buildJsonObject {
        put("model", model)
        put("max_tokens", AiWire.OUTPUT)
        put("stream", true)
        put("system", prompt.system)
        putJsonArray("messages") { addJsonObject { put("role", "user"); put("content", prompt.user) } }
        if (prompt.tools.isNotEmpty()) {
            putJsonArray("tools") {
                for (t in prompt.tools) addJsonObject { put("name", t.name); put("description", t.description); put("input_schema", AgentWire.schema(t.fields)); put("eager_input_streaming", true) }
            }
            putJsonObject("tool_choice") { put("type", "auto") }
        }
    }

    override fun reader() = object : WireReader() {
        private var model = ""
        private var stop: String? = null
        private var ended = false
        private val names = sortedMapOf<Int, String>()
        private val parts = sortedMapOf<Int, StringBuilder>()

        override fun event(o: JsonObject) {
            when (o.text("type")) {
                "message_start" -> o.child("message")?.let { m -> model = m.text("model").orEmpty(); m.child("usage")?.let(::count) }
                "content_block_start" -> o.child("content_block")?.let { b ->
                    val i = o.number("index")
                    when (b.text("type")) {
                        "text" -> { parts[i] = StringBuilder(b.text("text").orEmpty()); open = "" }
                        "tool_use" -> { names[i] = b.text("name").orEmpty(); parts[i] = StringBuilder(); open = names.getValue(i) }
                    }
                }
                "content_block_delta" -> o.child("delta")?.let { d ->
                    val piece = when (d.text("type")) { "text_delta" -> d.text("text"); "input_json_delta" -> d.text("partial_json"); else -> null } ?: return
                    parts[o.number("index")]?.append(piece)
                    written += piece.length
                }
                "message_delta" -> { o.child("delta")?.text("stop_reason")?.let { stop = it }; o.child("usage")?.let(::count) }
                "message_stop" -> ended = true
                "error" -> (o.child("error")?.text("type") ?: "an error").let { t -> throw WireProblem(if (t in BUSY) "Anthropic is busy." else "Anthropic stopped with ${t.take(60)}.", t in BUSY) }
            }
        }

        // Later counts replace earlier ones. Parts that came from a cache count as input too.
        private fun count(u: JsonObject) {
            if ("input_tokens" in u) input = u.number("input_tokens") + u.number("cache_creation_input_tokens") + u.number("cache_read_input_tokens")
            if ("output_tokens" in u) output = u.number("output_tokens")
        }

        override fun answer(): WireAnswer {
            when (val s = stop) {
                "end_turn", "tool_use", "stop_sequence" -> if (!ended) throw WireProblem(AiWire.CUT)
                null, "max_tokens", "model_context_window_exceeded" -> throw WireProblem(AiWire.CUT)
                "refusal" -> throw WireProblem("The model refused.")
                else -> throw WireProblem("The provider ended the answer with ${s.take(40)}.")
            }
            // A call counts only when the model stopped for it.
            val calls = if (stop == "tool_use") names.map { (i, name) -> AiWire.call(name, parts.getValue(i).toString()) } else emptyList()
            return WireAnswer(model, parts.filterKeys { it !in names }.values.joinToString(""), calls)
        }
    }
}

/** Responses API, from the types of the official Python library 3.76.1. The last event holds the whole answer, so the ones before it only show progress. */
internal object OpenAiWire : AiWire {
    private val BUSY = setOf("rate_limit_exceeded", "server_error", "server_is_overloaded")
    override val models = "https://api.openai.com/v1/models"
    override fun url(model: String) = "https://api.openai.com/v1/responses"
    override fun headers(key: String) = listOf("Authorization" to "Bearer $key")

    override fun encode(model: String, prompt: AiPrompt) = buildJsonObject {
        put("model", model)
        put("max_output_tokens", AiWire.OUTPUT)
        put("stream", true)
        put("store", false)
        put("instructions", prompt.system)
        put("input", prompt.user)
        if (prompt.tools.isNotEmpty()) {
            putJsonArray("tools") {
                // FOT checks every value itself, and the strict form allows no optional fields.
                for (t in prompt.tools) addJsonObject { put("type", "function"); put("name", t.name); put("description", t.description); put("parameters", AgentWire.schema(t.fields)); put("strict", false) }
            }
            put("tool_choice", "required")
        }
    }

    override fun reader() = object : WireReader() {
        private var last: JsonObject? = null

        override fun event(o: JsonObject) {
            when (o.text("type")) {
                "response.output_item.added" -> o.child("item")?.let { i -> open = if (i.text("type") == "function_call") i.text("name").orEmpty() else "" }
                "response.output_text.delta", "response.function_call_arguments.delta" -> written += o.text("delta").orEmpty().length
                "response.completed", "response.incomplete", "response.failed" -> o.child("response")?.let { r ->
                    last = r
                    r.child("usage")?.let { input = it.number("input_tokens"); output = it.number("output_tokens") }
                }
                "error" -> throw problem(o)
            }
        }

        private fun problem(e: JsonObject?): WireProblem {
            val code = e?.text("code") ?: "an error"
            return WireProblem(if (code in BUSY) "OpenAI is busy." else "OpenAI stopped with ${code.take(60)}.", code in BUSY)
        }

        override fun answer(): WireAnswer {
            val r = last ?: throw WireProblem(AiWire.CUT)
            when (val s = r.text("status")) {
                "completed" -> Unit
                "incomplete" -> throw WireProblem(if (r.child("incomplete_details")?.text("reason") == "content_filter") "The provider blocked the answer." else AiWire.CUT)
                "failed" -> throw problem(r.child("error"))
                else -> throw WireProblem("The provider ended the answer with ${s?.take(40)}.")
            }
            val parts = r.rows("output").filter { it.text("type") == "message" }.flatMap { it.rows("content") }
            if (parts.any { it.text("type") == "refusal" }) throw WireProblem("The model refused.")
            val calls = r.rows("output").filter { it.text("type") == "function_call" }.map { AiWire.call(it.text("name").orEmpty(), it.text("arguments").orEmpty()) }
            return WireAnswer(r.text("model").orEmpty(), parts.filter { it.text("type") == "output_text" }.joinToString("") { it.text("text").orEmpty() }, calls)
        }
    }
}

/** streamGenerateContent of v1beta, from the public description of the service, revision 20261223. */
internal object GeminiWire : AiWire {
    private const val ROOT = "https://generativelanguage.googleapis.com/v1beta/models"
    private val BUSY = setOf("UNAVAILABLE", "RESOURCE_EXHAUSTED", "INTERNAL", "DEADLINE_EXCEEDED")
    override val models = "$ROOT?pageSize=200"
    override fun url(model: String) = "$ROOT/$model:streamGenerateContent?alt=sse"
    override fun headers(key: String) = listOf("x-goog-api-key" to key)
    override fun names(o: JsonObject) = o.rows("models").filter { m -> (m["supportedGenerationMethods"] as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.content == "generateContent" } }.mapNotNull { it.text("name") }

    override fun encode(model: String, prompt: AiPrompt) = buildJsonObject {
        putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", prompt.system) } } }
        putJsonArray("contents") { addJsonObject { put("role", "user"); putJsonArray("parts") { addJsonObject { put("text", prompt.user) } } } }
        put("store", false)
        putJsonObject("generationConfig") {
            put("maxOutputTokens", AiWire.OUTPUT)
            if (prompt.tools.isEmpty()) put("responseMimeType", "application/json")
        }
        if (prompt.tools.isNotEmpty()) {
            putJsonArray("tools") { addJsonObject { putJsonArray("functionDeclarations") {
                for (t in prompt.tools) addJsonObject { put("name", t.name); put("description", t.description); put("parametersJsonSchema", AgentWire.schema(t.fields)) }
            } } }
            putJsonObject("toolConfig") { putJsonObject("functionCallingConfig") { put("mode", "ANY") } }
        }
    }

    override fun reader() = object : WireReader() {
        private var model = ""
        private var stop: String? = null
        private var blocked: String? = null
        private val text = StringBuilder()
        private val calls = ArrayList<ModelCall>()

        override fun event(o: JsonObject) {
            o.child("error")?.let { e -> (e.text("status") ?: "an error").let { s -> throw WireProblem(if (s in BUSY) "Google is busy." else "Google stopped with ${s.take(60)}.", s in BUSY) } }
            o.text("modelVersion")?.let { model = it.removePrefix("models/") }
            o.child("promptFeedback")?.text("blockReason")?.let { blocked = it }
            o.child("usageMetadata")?.let { u ->
                input = u.number("promptTokenCount") + u.number("toolUsePromptTokenCount")
                output = u.number("candidatesTokenCount") + u.number("thoughtsTokenCount")
            }
            val c = o.rows("candidates").firstOrNull() ?: return
            c.text("finishReason")?.let { stop = it }
            for (p in c.child("content")?.rows("parts").orEmpty()) {
                if (p.text("thought") == "true") continue
                p.text("text")?.let { text.append(it); written += it.length; open = "" }
                p.child("functionCall")?.let { f ->
                    val args = (f["args"] ?: JsonObject(emptyMap())).toString()
                    open = f.text("name").orEmpty()
                    written += args.length
                    calls += AiWire.call(open, args)
                }
            }
        }

        override fun answer(): WireAnswer {
            blocked?.let { throw WireProblem("The provider blocked the question: ${it.take(40)}.") }
            when (val s = stop) {
                "STOP" -> Unit
                null, "MAX_TOKENS" -> throw WireProblem(AiWire.CUT)
                "MALFORMED_FUNCTION_CALL", "UNEXPECTED_TOOL_CALL" -> throw WireProblem("The model wrote a tool call that cannot be read.")
                else -> throw WireProblem("The provider ended the answer with ${s.take(40)}.")
            }
            return WireAnswer(model, text.toString(), calls)
        }
    }
}
