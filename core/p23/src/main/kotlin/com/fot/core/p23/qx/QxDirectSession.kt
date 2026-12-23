package com.fot.core.p23.qx

import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.knowledge.KnowledgeBrief
import com.fot.core.p23.ai.AiExecutionRequest
import com.fot.core.p23.qx.chat.ChatPrompt
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Immutable input captured at preview. Only the generated messages leave the device. */
class QxDirectIdea(val datasetId: String, val symbol: String, val timeframe: Timeframe,
                   val model: String, val goal: String,
                   val knowledge: KnowledgeBrief = KnowledgeBrief("", emptyList()))

class QxDirectQuote internal constructor(
    internal val route: QxRoute,
    internal val policy: QxDirectPolicy.Request,
    val reservedUsd: BigDecimal, val priorUsd: BigDecimal, val capUsd: BigDecimal,
) {
    val endpoint: String get() = route.tag
    val provider: String get() = route.provider
    val model: String get() = policy.model
    val prompt: String get() = policy.publicText
}

sealed interface QxPreview {
    class Ready(val choices: List<QxDirectQuote>) : QxPreview
    class Blocked(val reason: String) : QxPreview
}

/** Single-use consent boundary. A preview never opens the vault or sends research text. */
class QxDirectSession internal constructor(
    private val ledger: QxBudgetLedger,
    private val readKey: () -> ByteArray?,
    private val http: QxDirectHttp,
    private val admit: () -> Boolean,
    private val clock: () -> Long,
) {
    constructor(ledger: QxBudgetLedger, readKey: () -> ByteArray?) :
        this(ledger, readKey, QxOpenRouterHttp(), { acquire() }, System::nanoTime)

    private companion object {
        private var last: Long? = null
        @Synchronized fun acquire(): Boolean {
            val now = System.nanoTime()
            if (last?.let { now - it < 5_000_000_000L } == true) return false
            last = now
            return true
        }
    }

    private val id = "qx-direct-" + UUID.randomUUID()
    private val cancelled = AtomicBoolean()
    private var started = false
    private var consumed = false
    private var createdAt = 0L
    private lateinit var input: QxDirectIdea
    private lateinit var model: String
    private lateinit var build: () -> AiExecutionRequest
    private var quotes = emptyList<QxDirectQuote>()

    fun cancel() {
        cancelled.set(true)
        http.cancel()
    }

    @Synchronized fun preview(idea: QxDirectIdea, capText: String): QxPreview {
        if (started || cancelled.get()) return QxPreview.Blocked("Start a fresh preview.")
        started = true
        if (!QxDirectRequestContract.exact(idea.model) || idea.datasetId.isBlank() || idea.symbol.length !in 1..80 ||
            idea.symbol.isBlank() || idea.goal.trim().length !in 8..1000 || idea.goal.length > 1000 ||
            idea.knowledge.text.length > QxAiDiscovery.MAX_KNOWLEDGE)
            return QxPreview.Blocked("Choose an exact text model and a bounded research question.")
        input = idea
        return offer(idea.model, capText) { QxAiDiscovery.buildRequest(idea.symbol, idea.timeframe, idea.model, idea.goal, id, idea.knowledge.text) }
    }

    /** The price of one answer to a question of the conversation. Nothing of the question is sent yet. */
    @Synchronized fun preview(question: ChatPrompt, capText: String): QxPreview {
        if (started || cancelled.get()) return QxPreview.Blocked("Start a fresh preview.")
        started = true
        if (!QxDirectRequestContract.exact(question.model)) return QxPreview.Blocked("Enter an exact OpenRouter model in Settings, such as vendor/model.")
        return offer(question.model, capText) { question.request(id) }
    }

    private fun offer(model: String, capText: String, build: () -> AiExecutionRequest): QxPreview {
        val contract = QxDirectRequestContract
        if (!Regex("[0-9]{1,6}([.][0-9]{1,8})?").matches(capText))
            return QxPreview.Blocked("Enter a positive lifetime USD cap using a decimal point.")
        val cap = capText.toBigDecimal()
        val prior = ledger.total() ?: return QxPreview.Blocked("Budget ledger unavailable or corrupt.")
        if (cap <= prior) return QxPreview.Blocked("Lifetime reservation cap exhausted.")
        this.model = model
        this.build = build
        val text = build().messages.joinToString("\n") { it.content }
        if (QxDirectPolicy.minimumInputTokens(text) > contract.INPUT)
            return QxPreview.Blocked("Question exceeds the input limit.")
        return try {
            val routes = http.routes(model)
            if (cancelled.get()) return QxPreview.Blocked("Cancelled.")
            if (routes.isEmpty()) return QxPreview.Blocked("No eligible priced ZDR endpoint for this exact model.")
            quotes = routes.mapNotNull { route ->
                val policy = QxDirectPolicy.Request(model, text, false, true,
                    contract.INPUT, contract.OUTPUT, route.input, route.output, cap.subtract(prior))
                val decision = QxDirectPolicy.estimate(policy) as? QxDirectPolicy.Decision.Allowed
                    ?: return@mapNotNull null
                QxDirectQuote(route, policy, decision.estimatedUpperUsd, prior, cap)
            }
            createdAt = clock()
            if (quotes.isEmpty()) QxPreview.Blocked("No eligible endpoint within the remaining budget.")
            else QxPreview.Ready(quotes.toList())
        } catch (_: Exception) { QxPreview.Blocked("Could not verify model, endpoint privacy or pricing.") }
    }

    private fun fresh() = !cancelled.get() && clock() - createdAt in 0L..120_000_000_000L

    /** The content of the one answer, or why there is none. */
    private sealed interface Reply {
        class Content(val raw: String) : Reply
        class Blocked(val reason: String) : Reply
    }

    @Synchronized fun send(quote: QxDirectQuote, consent: Boolean): QxDiscoveryResult = if (!::input.isInitialized) QxDiscoveryResult.Blocked("Review a fresh quote and confirm one request.")
        else when (val reply = transmit(quote, consent)) {
        is Reply.Blocked -> QxDiscoveryResult.Blocked(reply.reason)
        is Reply.Content -> when (val parsed = QxAiDiscovery.parseDraft(input.datasetId, input.symbol, input.timeframe, input.model, id, reply.raw)) {
            is QxDiscoveryResult.Blocked -> QxDiscoveryResult.Blocked(parsed.reason + " Reservation retained.")
            is QxDiscoveryResult.Proposed -> parsed.copy(draft = parsed.draft.copy(knowledgeRefs = input.knowledge.refs))
        }
    }

    /** Sends [question], which must be the one of the preview, and checks the answer against its evidence. */
    @Synchronized fun send(question: ChatPrompt, quote: QxDirectQuote, consent: Boolean): ChatPrompt.Result = when {
        question.request(id).messages.joinToString("\n") { it.content } != quote.prompt -> ChatPrompt.Result.Blocked("The question changed. Ask for a new price.")
        else -> when (val reply = transmit(quote, consent)) {
            is Reply.Blocked -> ChatPrompt.Result.Blocked(reply.reason)
            is Reply.Content -> question.read(reply.raw)
        }
    }

    private fun transmit(quote: QxDirectQuote, consent: Boolean): Reply {
        fun block(reason: String) = Reply.Blocked(reason)
        if (consumed || !consent || quotes.none { it === quote } || !fresh())
            return block("Review a fresh quote and confirm one request.")
        consumed = true
        var reserved = false
        var key: ByteArray? = null
        return try {
            val route = quote.route
            val policy = quote.policy.copy(explicitConsent = consent)
            val check = QxDirectPolicy.check(policy) as? QxDirectPolicy.Decision.Allowed
                ?: return block("Consent, privacy or budget check failed.")
            if (check.estimatedUpperUsd != quote.reservedUsd || !admit())
                return block("Request limited. Review a new quote after five seconds.")
            if (route !in http.routes(model) || !fresh())
                return block("Endpoint or price changed, cancelled or expired. Refresh the quote.")
            val payload = QxDirectRequestContract.encode(build(), policy, route)
            val secret = readKey() ?: return block("OpenRouter key unavailable. Check Settings.")
            key = secret
            if (secret.size !in 16..512 || secret.any { it.toInt() !in 33..126 } || !fresh())
                return block("Invalid credential, cancelled or expired.")
            val booking = ledger.reserve(id, check.estimatedUpperUsd, quote.capUsd)
            if (booking is QxBudgetLedger.Result.Blocked) return block(booking.reason)
            reserved = true
            if (!fresh()) return block("Stopped. Reservation retained.")
            val body = http.complete(secret, payload)
            if (cancelled.get()) return block("Cancelled. Reservation retained.")
            Reply.Content(QxDirectRequestContract.decode(model, route.provider, body, quote.reservedUsd))
        } catch (e: Exception) {
            val message = when {
                cancelled.get() -> "Cancelled."
                e is QxHttpFailure && e.status == 429 -> "Rate limited. No retry."
                e is QxHttpFailure && e.status in setOf(401, 403) -> "Provider denied access."
                else -> "Could not verify the request or provider response."
            }
            block(message + if (reserved) " Reservation retained." else "")
        } finally { key?.fill(0) }
    }
}
