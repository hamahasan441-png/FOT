package com.fot.core.p23.omega.ai.phone

import com.fot.core.p23.agent.ToolInputField
import com.fot.core.p23.agent.ToolInputType
import com.fot.core.p23.agent.loop.AgentPrompt
import com.fot.core.p23.agent.loop.AgentPrompts
import com.fot.core.p23.agent.loop.AgentToolSpec
import com.fot.core.p23.agent.loop.AgentTurn
import com.fot.core.p23.agent.loop.AgentWire
import com.fot.core.p23.agent.loop.ModelCall
import com.fot.core.p23.agent.loop.PromptRoom
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** A request in the size that a model on the phone can read, and the way back from its text to calls. */
object PhonePrompt {
    /** Tokens that the model may write. A final answer with its evidence fits. */
    const val OUTPUT = 640
    /** A check of an answer is one short call. More would only be thinking that takes the owner's time. */
    private const val VERDICT = 300
    fun output(prompt: AgentPrompt): Int = if (prompt.tools.any { it.name == AgentPrompts.FINISH }) OUTPUT else VERDICT
    /** The marks of the chat template and its words around the tools. */
    private const val AROUND = 250
    private const val TOOLS = 5
    private const val RESULT = 600
    private const val SHORT = 60
    private const val LEAST = 1_300

    /** What a request may hold for a model that reads and writes [context] tokens together. [scale] makes it smaller after one was too long. */
    fun room(context: Int, scale: Double = 1.0): PromptRoom {
        val all = ((context - OUTPUT - AROUND) * scale).toInt()
        return PromptRoom(true, TOOLS, (RESULT * scale).toInt(), SHORT, (LEAST * scale).toInt(), PhoneTokens::count) { system, tools ->
            (all - PhoneTokens.count(system) - PhoneTokens.count(tools(tools))).coerceAtLeast(MIN_STATE)
        }
    }

    private const val MIN_STATE = 200

    /**
     * The tools in the JSON that chat templates know. FOT checks every value again, so the schema says only what helps to
     * choose it. Finish is left out: small models give their last answer as plain text, and [calls] reads it so.
     */
    fun tools(all: List<AgentToolSpec>): String = all.filter { it.name != AgentPrompts.FINISH }.let { tools -> if (tools.isEmpty()) "" else buildJsonArray {
        for (t in tools) addJsonObject {
            put("type", "function")
            putJsonObject("function") {
                put("name", t.name)
                put("description", t.description)
                put("parameters", JsonObject(AgentWire.schema(t.fields) - "additionalProperties"))
            }
        }
    }.toString() }

    /** The calls that ran, in order, for the program that writes them into the template of the model. */
    fun turns(turns: List<AgentTurn>): String = if (turns.isEmpty()) "" else buildJsonArray {
        for (t in turns) addJsonObject {
            put("tool", t.tool)
            putJsonObject("args") { t.args.forEach { (k, v) -> put(k, v) } }
            put("result", t.result)
        }
    }.toString()

    // ------------------------------------------------------------------ the way back

    private val THOUGHT = Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL)
    private val CALL = Regex("<tool_call>(.*?)</tool_call>", RegexOption.DOT_MATCHES_ALL)
    private val FUNCTION = Regex("<function=([^>\\n]+)>(.*?)</function>", RegexOption.DOT_MATCHES_ALL)
    private val PARAMETER = Regex("<parameter=([^>\\n]+)>\\n?(.*?)\\n?</parameter>", RegexOption.DOT_MATCHES_ALL)
    private val json = Json { isLenient = false }

    /** The answer without what the model wrote to itself. */
    fun plain(text: String): String {
        // The template can open the thought itself, so what stands before a lone end mark is a thought too.
        val rest = THOUGHT.replace(text, "").substringAfterLast("</think>")
        // A thought that never ended has no answer behind it.
        return rest.substringBefore("<think>").trim()
    }

    /**
     * The calls in [text]: in the form of LFM (`<function=…>`), as JSON between the marks of a call, or as the JSON that FOT
     * asks other models for. Throws with words for the model when there is none or one cannot be read.
     */
    fun calls(text: String, prompt: AgentPrompt): List<ModelCall> {
        val clean = plain(text)
        val answers = clean.isNotEmpty() && prompt.tools.any { it.name == AgentPrompts.FINISH } && listOf("<tool_call>", "<function=", "\"calls\"").none { it in clean }
        if (!answers) return calls(text, prompt.tools)
        // What stops in the middle of a sentence was thinking until the room was used up, and its end is missing.
        require(clean.length < LONG || clean.last() in ENDS) { "The answer was too long and has no end. Write it in at most three sentences." }
        // An answer that names no result was written from those that stood in the request, and it is checked against them.
        val named = ID.findAll(clean).map { it.value }.distinct().toList().ifEmpty { prompt.turns.filter { it.ok }.map { it.id } }
        return listOf(ModelCall(AgentPrompts.FINISH, buildJsonObject {
            put("answer", clean)
            put("cites", JsonArray(named.map(::JsonPrimitive)))
        }))
    }

    private val ID = Regex("\\bE[1-9][0-9]?\\b")
    /** Half of what [OUTPUT] can hold in letters, so a short answer without a full stop stays an answer. */
    private const val LONG = 2 * OUTPUT
    private const val ENDS = ".!?)*\"'`”»…؟。:"

    fun calls(text: String, tools: List<AgentToolSpec>): List<ModelCall> {
        val clean = plain(text)
        val byName = tools.associateBy { it.name }
        val found = CALL.findAll(clean).map { read(it.groupValues[1].trim(), byName) }.toList()
        val rest = CALL.replace(clean, "")
        // What came before an end that is missing still counts.
        if (found.isNotEmpty()) return found.take(AgentWire.MAX_CALLS)
        require("<tool_call>" !in rest) { "The answer ended inside a tool call. Write a shorter one." }
        FUNCTION.find(rest)?.let { return listOf(function(it, byName)) }
        val start = rest.indexOf('{')
        if (start >= 0 && "\"calls\"" in rest) return runCatching { AgentWire.readJson(rest.substring(start, rest.lastIndexOf('}') + 1)) }.getOrElse { throw IllegalArgumentException("The calls are not in the agreed form.") }
        throw IllegalArgumentException(if (rest.isBlank()) "The model wrote nothing." else "The answer has no tool call. Call a tool, or call Finish with the answer.")
    }

    private fun read(body: String, tools: Map<String, AgentToolSpec>): ModelCall {
        FUNCTION.find(body)?.let { return function(it, tools) }
        val o = runCatching { json.parseToJsonElement(body) as JsonObject }.getOrNull()
        val name = (o?.get("name") as? JsonPrimitive)?.content
        require(name != null) { "A tool call is not in the agreed form." }
        val args = o["arguments"] ?: o["parameters"]
        return ModelCall(name, when (args) { null, JsonNull -> JsonObject(emptyMap()); is JsonObject -> args; else -> throw IllegalArgumentException("The arguments of ${name.take(40)} are not a JSON object.") })
    }

    private fun function(m: MatchResult, tools: Map<String, AgentToolSpec>): ModelCall {
        val name = m.groupValues[1].trim()
        val fields = tools[name]?.fields.orEmpty().associateBy { it.name }
        return ModelCall(name, buildJsonObject {
            for (p in PARAMETER.findAll(m.groupValues[2])) {
                val key = p.groupValues[1].trim()
                val raw = p.groupValues[2].trim()
                // An empty value of a field that may be left out is no value.
                if (raw.isEmpty() && fields[key]?.required != true) continue
                put(key, value(fields[key], raw))
            }
        })
    }

    /** The form writes every value as text. The kind of the field says what it means. */
    private fun value(field: ToolInputField?, raw: String): JsonElement = when (field?.type) {
        ToolInputType.STRING_LIST -> list(raw)
        ToolInputType.BOOLEAN -> JsonPrimitive(raw.lowercase())
        ToolInputType.INTEGER, ToolInputType.NUMBER -> JsonPrimitive(raw)
        ToolInputType.STRING, null -> (if (raw.length > 1 && raw.startsWith('"') && raw.endsWith('"')) runCatching { (json.parseToJsonElement(raw) as JsonPrimitive).content }.getOrDefault(raw) else raw)
            .let { text -> JsonPrimitive(field?.allowedValues?.firstOrNull { it.equals(text, ignoreCase = true) } ?: text) }
    }

    private fun list(raw: String): JsonArray =
        runCatching { json.parseToJsonElement(raw) as JsonArray }.getOrNull()?.let { a -> JsonArray(a.map { JsonPrimitive((it as? JsonPrimitive)?.content.orEmpty()) }) }
            ?: JsonArray(raw.trim('[', ']').split(',', '\n').map { it.trim().trim('"', '\'', '-', ' ') }.filter { it.isNotEmpty() }.map(::JsonPrimitive))
}
