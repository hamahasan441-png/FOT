package com.fot.core.p23.qx

import com.fot.core.p23.agent.loop.AgentModel
import com.fot.core.p23.agent.loop.AgentPrompt
import com.fot.core.p23.agent.loop.AgentReply
import com.fot.core.p23.agent.loop.AgentWire
import com.fot.core.p23.agent.loop.sanitized
import com.fot.core.p23.agent.loop.ModelCall
import com.fot.core.p23.omega.ai.AiUsage
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** [tools]: the endpoint takes tool calls. [choice]: it can be told that a call is required. Without tools the model writes strict JSON. */
internal data class QxAgentRoute(val route: QxRoute, val tools: Boolean, val choice: Boolean)

/** The wire format of a request with tools: chat completions with `tools`, `tool_choice` and `tool_calls`, as in the SDK of OpenRouter. */
internal object QxAgentContract {
    /** Bytes of one request. A tokenizer makes at most one token of a byte, so this also bounds the tokens. */
    const val MAX_PAYLOAD = 32_000
    /** Tokens that a provider adds around the text and the tools. */
    const val OVERHEAD = 1_200
    const val INPUT = MAX_PAYLOAD + OVERHEAD
    const val OUTPUT = 2_048

    fun routes(zdr: String, model: String, canonical: String): List<QxAgentRoute> {
        fun with(vararg parameters: String) = QxDirectRequestContract.routes(zdr, model, canonical, QxDirectRequestContract.Need(INPUT, OUTPUT, setOf("max_tokens") + parameters))
        val tools = with("tools")
        val choice = with("tools", "tool_choice").toSet()
        return tools.map { QxAgentRoute(it, tools = true, choice = it in choice) } + (with("response_format") - tools.toSet()).map { QxAgentRoute(it, tools = false, choice = false) }
    }

    fun encode(model: String, r: QxAgentRoute, prompt: AgentPrompt): String = buildJsonObject {
        put("model", model)
        put("max_tokens", OUTPUT)
        put("stream", false)
        put("provider", QxDirectRequestContract.provider(r.route))
        putJsonArray("messages") {
            addJsonObject { put("role", "system"); put("content", if (r.tools) prompt.system else prompt.system + "\n\n" + AgentWire.JSON_FORM + AgentWire.text(prompt.tools)) }
            addJsonObject { put("role", "user"); put("content", prompt.user) }
        }
        if (r.tools) {
            putJsonArray("tools") {
                for (t in prompt.tools) addJsonObject {
                    put("type", "function")
                    putJsonObject("function") { put("name", t.name); put("description", t.description); put("parameters", AgentWire.schema(t.fields)) }
                }
            }
            if (r.choice) put("tool_choice", "required")
        } else putJsonObject("response_format") { put("type", "json_object") }
    }.toString()

    /** The highest price of [payload]. */
    fun price(r: QxAgentRoute, payload: String): BigDecimal = price(r, payload.toByteArray().size)

    fun price(r: QxAgentRoute, bytes: Int): BigDecimal =
        r.route.input.multiply(BigDecimal(bytes + OVERHEAD)).add(r.route.output.multiply(BigDecimal(OUTPUT)))

    class TooExpensive : IllegalStateException()

    /** What the request used, or null when the answer does not say it. */
    fun usage(body: String): AiUsage? = runCatching {
        val u = Json.parseToJsonElement(body).jsonObject.getValue("usage").jsonObject
        AiUsage(u["prompt_tokens"]?.jsonPrimitive?.int ?: 0, u.getValue("completion_tokens").jsonPrimitive.int, u.getValue("cost").jsonPrimitive.content.toBigDecimal())
    }.getOrNull()

    /** The calls of the answer. Throws when the answer has another form, and [TooExpensive] when it cost more than [reserved]. */
    fun decode(model: String, r: QxAgentRoute, body: String, reserved: BigDecimal): List<ModelCall> {
        val root = Json.parseToJsonElement(body).jsonObject
        // The price comes first: a bad answer can still have cost too much.
        val usage = root["usage"] as? JsonObject
        val cost = usage?.get("cost")?.jsonPrimitive?.content?.toBigDecimalOrNull()
        if (cost != null && cost > reserved) throw TooExpensive()
        require("error" !in root && root.getValue("model").jsonPrimitive.content == model && root.getValue("provider").jsonPrimitive.content == r.route.provider) { "The answer is not from the chosen endpoint." }
        requireNotNull(cost) { "The answer names no cost." }
        require(usage.getValue("completion_tokens").jsonPrimitive.int in 0..OUTPUT) { "The answer is longer than agreed." }
        val choice = root.getValue("choices").jsonArray.single().jsonObject
        val end = choice.getValue("finish_reason").jsonPrimitive.content
        require("error" !in choice && end != "length") { "The answer was cut off." }
        require(end == "stop" || end == "tool_calls") { "The provider ended the answer with $end." }
        val message = choice.getValue("message").jsonObject
        require(message["refusal"] == null || message["refusal"] == JsonNull) { "The model refused." }
        if (!r.tools) return AgentWire.readJson(message.getValue("content").jsonPrimitive.content)
        val calls = (message["tool_calls"] as? JsonArray).orEmpty()
        require(calls.isNotEmpty()) { "The answer has no tool call. Every answer must call a tool; the last one calls Finish." }
        require(calls.size <= AgentWire.MAX_CALLS) { "The answer has more than ${AgentWire.MAX_CALLS} calls." }
        return calls.map { c ->
            val f = c.jsonObject.getValue("function").jsonObject
            val name = f.getValue("name").jsonPrimitive.content
            ModelCall(name, runCatching { AgentWire.readArguments(f.getValue("arguments").jsonPrimitive.content) }.getOrElse { throw IllegalArgumentException("The arguments of ${name.take(40)} are not a JSON object.") })
        }
    }
}

/** What a task can cost at most, and what of it leaves the phone. */
class QxAgentQuote internal constructor(internal val route: QxAgentRoute, val model: String, val requests: Int, val atMostUsd: BigDecimal, val priorUsd: BigDecimal, val capUsd: BigDecimal) {
    val provider: String get() = route.route.provider
    /** False when the model writes its calls as JSON text, which weaker models get wrong more often. */
    val nativeCalls: Boolean get() = route.tools
}

sealed interface QxAgentPreview {
    class Ready(val choices: List<QxAgentQuote>) : QxAgentPreview
    class Blocked(val reason: String) : QxAgentPreview
}

/**
 * The AI model behind an agent task. One consent covers a number of requests up to a sum; every request is reserved
 * in the same ledger as all other AI requests before it is sent, and nothing is paid back. The same rules as for a
 * single answer hold: an exact model, an endpoint that keeps no data, no fallback, and a price that cannot rise.
 */
class QxAgentSession internal constructor(
    private val ledger: QxBudgetLedger,
    private val readKey: () -> ByteArray?,
    private val http: QxAgentHttp,
    private val clock: () -> Long,
) {
    constructor(ledger: QxBudgetLedger, readKey: () -> ByteArray?) : this(ledger, readKey, QxOpenRouterHttp(answerSeconds = 90), System::nanoTime)

    private val cancelled = AtomicBoolean()

    fun cancel() {
        cancelled.set(true)
        http.cancel()
    }

    /** The highest price of [requests]. Reads public lists only: no key, and nothing of the task. [capText] is the limit of all AI costs of the phone. */
    fun preview(model: String, requests: Int, capText: String): QxAgentPreview {
        require(requests in 1..com.fot.core.p23.agent.exam.AgentExam.REQUESTS)
        if (!QxDirectRequestContract.exact(model)) return QxAgentPreview.Blocked("Enter an exact OpenRouter model in Settings, such as vendor/model.")
        if (!Regex("[0-9]{1,6}([.][0-9]{1,8})?").matches(capText)) return QxAgentPreview.Blocked("Enter a positive limit of all AI costs in Settings.")
        val cap = capText.toBigDecimal()
        val prior = ledger.total() ?: return QxAgentPreview.Blocked("The record of costs cannot be read.")
        if (cap <= prior) return QxAgentPreview.Blocked("The limit of all AI costs is reached.")
        val routes = try { http.agentRoutes(model) } catch (_: Exception) { return QxAgentPreview.Blocked("Could not verify model, endpoint privacy or pricing.") }
        if (routes.isEmpty()) return QxAgentPreview.Blocked("No endpoint of this model keeps no data and takes tool calls or JSON.")
        val quotes = routes.map { r -> QxAgentQuote(r, model, requests, (QxAgentContract.price(r, QxAgentContract.MAX_PAYLOAD) * BigDecimal(requests)).setScale(6, RoundingMode.UP), prior, cap) }
            .filter { it.atMostUsd <= cap - prior }
        return if (quotes.isEmpty()) QxAgentPreview.Blocked("${requests} requests to this model can cost more than what is left of your limit. Choose fewer requests or a cheaper model.")
        // Real tool calls come before JSON text, then the price decides.
        else QxAgentPreview.Ready(quotes.sortedWith(compareBy({ !it.nativeCalls }, { it.atMostUsd })))
    }

    /** The model for one task, after the owner agreed to [quote]. [spent] is what the task reserved in earlier sessions. */
    fun open(quote: QxAgentQuote, spent: BigDecimal = BigDecimal.ZERO): AgentModel = Connected(quote, spent)

    private inner class Connected(private val quote: QxAgentQuote, private var spent: BigDecimal) : AgentModel {
        private var checked: Long? = null

        override fun cancel() = this@QxAgentSession.cancel()

        @Synchronized override fun ask(requestId: String, prompt: AgentPrompt): AgentReply {
            var reserved = BigDecimal.ZERO
            var key: ByteArray? = null
            fun failed(reason: String, again: Boolean = false, usage: AiUsage? = null) = AgentReply.Failed(reason, reserved, again, usage = usage)
            try {
                if (cancelled.get()) return failed("Cancelled.")
                val now = clock()
                if (checked?.let { now - it > RECHECK_NS } != false) {
                    if (quote.route !in http.agentRoutes(quote.model)) return failed("The endpoint or its price changed. Start the task again with a new price.")
                    checked = now
                }
                val payload = QxAgentContract.encode(quote.model, quote.route, prompt.sanitized())
                if (payload.toByteArray().size > QxAgentContract.MAX_PAYLOAD) return failed("The request is larger than agreed.")
                val price = QxAgentContract.price(quote.route, payload)
                if (spent + price > quote.atMostUsd) return failed("The agreed sum of this task is used up.")
                val secret = readKey() ?: return failed("OpenRouter key unavailable. Check Settings.")
                key = secret
                if (secret.isNotEmpty() && String(secret, Charsets.US_ASCII) in payload) return failed("The request contains protected credentials.")
                if (secret.size !in 16..512 || secret.any { it.toInt() !in 33..126 }) return failed("The saved key is not valid.")
                if (cancelled.get()) return failed("Cancelled.")
                val booking = ledger.reserve(requestId, price, quote.capUsd)
                if (booking is QxBudgetLedger.Result.Blocked) return failed(booking.reason)
                reserved = price
                spent += price
                val body = http.complete(secret, payload)
                if (cancelled.get()) return failed("Cancelled.")
                val usage = QxAgentContract.usage(body)
                return try { AgentReply.Calls(QxAgentContract.decode(quote.model, quote.route, body, price), reserved, usage) }
                catch (_: QxAgentContract.TooExpensive) { failed("The request cost more than its highest price. The task stops.", usage = usage) }
                catch (e: Exception) { AgentReply.Unreadable((e as? IllegalArgumentException)?.message?.take(200) ?: "The answer does not have the agreed form.", reserved, usage) }
            } catch (e: Exception) {
                return when {
                    cancelled.get() -> failed("Cancelled.")
                    e is QxHttpFailure && e.status in setOf(401, 403) -> failed("The provider denied access. Check the key.")
                    e is QxHttpFailure && e.status in setOf(429, 502, 503) -> failed("The provider is busy (${e.status}).", again = true)
                    e is QxHttpFailure -> failed("The provider refused the request (${e.status}).")
                    else -> failed("The provider did not answer.")
                }
            } finally { key?.fill(0) }
        }
    }

    private companion object { const val RECHECK_NS = 600_000_000_000L }
}
