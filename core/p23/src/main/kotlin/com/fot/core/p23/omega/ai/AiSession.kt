package com.fot.core.p23.omega.ai

import com.fot.core.p23.agent.exam.AgentExam
import com.fot.core.p23.agent.loop.AgentModel
import com.fot.core.p23.agent.loop.AgentPrompt
import com.fot.core.p23.agent.loop.ProviderText
import com.fot.core.p23.agent.loop.sanitized
import com.fot.core.p23.agent.loop.AgentReply
import com.fot.core.p23.agent.loop.AgentWire
import com.fot.core.p23.ai.AiMessage
import com.fot.core.p23.qx.QxAiDiscovery
import com.fot.core.p23.qx.QxBudgetLedger
import com.fot.core.p23.qx.QxDirectIdea
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.core.p23.qx.chat.ChatPrompt
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** The highest price of some requests, for the consent of the owner. Nothing is sent before it. */
sealed interface AiOffer {
    class Ready internal constructor(val ref: AiModelRef, val requests: Int, val atMostUsd: BigDecimal, internal val capUsd: BigDecimal) : AiOffer
    class Blocked(val reason: String) : AiOffer
}

/** The models of a key, or why they cannot be read. */
sealed interface AiKeyCheck {
    class Works(val models: List<String>) : AiKeyCheck
    class Failed(val reason: String) : AiKeyCheck
}

/**
 * Requests to Anthropic, OpenAI or Google with the key of the owner. The rules are those of every AI request of FOT: an exact
 * model, a price that the owner saw, and a reservation of the highest price in the shared record before anything is sent, which
 * is never paid back. The price is the one that the owner entered, because these providers do not tell it to an app.
 */
class AiSession internal constructor(
    private val ledger: QxBudgetLedger,
    private val prices: (AiModelRef) -> AiModelPrice?,
    private val readKey: (AiProvider) -> ByteArray?,
    private val http: AiHttp,
) {
    constructor(ledger: QxBudgetLedger, prices: (AiModelRef) -> AiModelPrice?, readKey: (AiProvider) -> ByteArray?) : this(ledger, prices, readKey, AiHttpClient())

    private val cancelled = AtomicBoolean()

    fun cancel() {
        cancelled.set(true)
        http.cancel()
    }

    /** The price of a task with tools. Nothing leaves the phone. [capText] is the limit of all AI costs of the phone. */
    fun priceTask(model: String, requests: Int, capText: String): AiOffer {
        require(requests in 1..AgentExam.REQUESTS)
        return offer(model, requests, MAX_PAYLOAD, capText)
    }

    /** The price of the answer to [question]. */
    fun priceAnswer(question: ChatPrompt, capText: String): AiOffer = priceMessages(question.model, question.messages(), capText)

    private fun priceMessages(model: String, messages: List<AiMessage>, capText: String): AiOffer {
        val ref = direct(model) ?: return AiOffer.Blocked(NO_MODEL)
        return offer(model, 1, AiWire.of(ref.provider).encode(ref.id, prompt(messages)).toString().toByteArray().size, capText)
    }

    private fun direct(model: String): AiModelRef? = AiModelRef.parse(model)?.takeIf { it.provider != AiProvider.OPENROUTER && !it.provider.local }

    private fun offer(model: String, requests: Int, bytes: Int, capText: String): AiOffer {
        val ref = direct(model) ?: return AiOffer.Blocked(NO_MODEL)
        val price = prices(ref)?.takeIf { it.valid } ?: return AiOffer.Blocked("Enter the price of ${ref.id} in Settings. ${ref.provider.label} does not tell it to an app.")
        if (bytes > MAX_PAYLOAD) return AiOffer.Blocked("The question is too long.")
        if (!Regex("[0-9]{1,6}([.][0-9]{1,8})?").matches(capText)) return AiOffer.Blocked("Enter a positive limit of all AI costs in Settings.")
        val cap = capText.toBigDecimal()
        val prior = ledger.total() ?: return AiOffer.Blocked("The record of costs cannot be read.")
        if (cap <= prior) return AiOffer.Blocked("The limit of all AI costs is reached.")
        val most = (highest(price, bytes) * BigDecimal(requests)).setScale(6, RoundingMode.UP)
        return if (most > cap - prior) AiOffer.Blocked("$requests ${if (requests == 1) "request" else "requests"} to this model can cost USD ${most.toPlainString()}, more than what is left of your limit.")
        else AiOffer.Ready(ref, requests, most, cap)
    }

    /** A tokenizer makes at most one token of a byte, so the bytes also bound the tokens. */
    private fun highest(p: AiModelPrice, bytes: Int): BigDecimal = p.input!!.multiply(BigDecimal(bytes + OVERHEAD)).add(p.output!!.multiply(BigDecimal(AiWire.OUTPUT)))

    private sealed interface Sent {
        val reserved: BigDecimal
        val usage: AiUsage?

        class Answer(val answer: WireAnswer, override val reserved: BigDecimal, override val usage: AiUsage) : Sent
        /** [read]: an answer came, but it cannot be used. [again]: the provider had no room, and asks to wait [waitMs]. */
        class Problem(val reason: String, override val reserved: BigDecimal, override val usage: AiUsage?, val read: Boolean, val again: Boolean, val waitMs: Long) : Sent
    }

    /** Sends one request. Everything that can stop it is checked before the money is set aside. */
    private fun transmit(id: String, offer: AiOffer.Ready, spent: BigDecimal, prompt: AiPrompt, progress: (AiProgress) -> Unit): Sent {
        val ref = offer.ref
        val label = ref.provider.label
        val wire = AiWire.of(ref.provider)
        val reader = wire.reader()
        var reserved = BigDecimal.ZERO
        var price: AiModelPrice? = null
        var secret: ByteArray? = null
        fun used() = price?.takeIf { reader.input > 0 }?.let { AiUsage.at(it, reader.input, reader.output) }
        fun problem(reason: String, read: Boolean = false, again: Boolean = false, waitMs: Long = 0) = Sent.Problem(reason, reserved, used(), read, again, waitMs)
        try {
            if (cancelled.get()) return problem(CANCELLED)
            val now = prices(ref)?.takeIf { it.valid } ?: return problem("The price of ${ref.id} is missing in Settings.")
            price = now
            val payload = wire.encode(ref.id, prompt).toString()
            val bytes = payload.toByteArray().size
            if (bytes > MAX_PAYLOAD) return problem("The request is larger than agreed.")
            val most = highest(now, bytes)
            if (spent + most > offer.atMostUsd) return problem("The agreed sum is used up, or the price in Settings changed.")
            val key = readKey(ref.provider) ?: return problem("There is no key of $label. Save it in Settings.")
            secret = key
            if (key.size !in 16..512 || key.any { it.toInt() !in 33..126 }) return problem("The saved key is not valid.")
            if (cancelled.get()) return problem(CANCELLED)
            if (String(key, Charsets.US_ASCII) in payload) return problem("The request contains protected credentials.")
            val booking = ledger.reserve(id, most, offer.capUsd)
            if (booking is QxBudgetLedger.Result.Blocked) return problem(booking.reason)
            reserved = most
            var shown: AiProgress? = null
            http.stream(wire.url(ref.id), wire.headers(String(key, Charsets.US_ASCII)), payload) { o ->
                reader.event(o)
                val p = reader.progress
                if (shown.let { it == null || it.tool != p.tool || p.characters - it.characters >= STEP }) { shown = p; progress(p) }
            }
            if (cancelled.get()) return problem(CANCELLED)
            val answer = reader.answer()
            val usage = AiUsage.at(now, reader.input, reader.output)
            return when {
                reader.input <= 0 -> problem("$label did not say what the request used.")
                usage.costUsd > reserved -> problem("The request cost more than its highest price. The work stops.")
                !ref.answers(answer.model) -> problem("$label answered with ${answer.model.take(60).ifEmpty { "an unnamed model" }} and not with ${ref.id}. Enter the exact name of a model.")
                else -> Sent.Answer(answer, reserved, usage)
            }
        } catch (e: Exception) {
            return when {
                cancelled.get() -> problem(CANCELLED)
                e is WireProblem -> problem(e.message.orEmpty(), read = !e.busy, again = e.busy)
                e is AiHttpFailure -> problem(words(ref, e, secret), again = e.status in BUSY, waitMs = e.waitMs)
                else -> problem("$label did not answer.")
            }
        } finally { secret?.fill(0) }
    }

    private fun words(ref: AiModelRef, e: AiHttpFailure, key: ByteArray?): String = when (e.status) {
        401, 403 -> "${ref.provider.label} denied access. Check the key and what it may use."
        404 -> "${ref.provider.label} does not know the model ${ref.id}, or this key may not use it."
        in BUSY -> "${ref.provider.label} is busy, or the limit of this key is reached (${e.status})." + if (e.waitMs > 0) " It asks to wait ${(e.waitMs + 999) / 1000} seconds." else ""
        else -> "${ref.provider.label} refused the request (${e.status})." + if (e.detail.isEmpty() || key != null && String(key, Charsets.US_ASCII) in e.detail) "" else " It says: ${ProviderText.clean(e.detail).take(300)}"
    }

    /** The model for one task after the owner agreed to [offer]. [spent] is what the task reserved earlier. */
    fun open(offer: AiOffer.Ready, spent: BigDecimal = BigDecimal.ZERO, progress: (AiProgress) -> Unit = {}): AgentModel = object : AgentModel {
        private var used = spent
        override fun cancel() = this@AiSession.cancel()

        @Synchronized override fun ask(requestId: String, prompt: AgentPrompt): AgentReply {
            val safe = prompt.sanitized()
            val r = transmit(requestId, offer, used, AiPrompt(safe.system, safe.user, safe.tools), progress)
            used += r.reserved
            return when (r) {
                is Sent.Answer -> when {
                    r.answer.calls.isEmpty() -> AgentReply.Unreadable(AiWire.NO_CALL, r.reserved, r.usage)
                    r.answer.calls.size > AgentWire.MAX_CALLS -> AgentReply.Unreadable("The answer has more than ${AgentWire.MAX_CALLS} calls.", r.reserved, r.usage)
                    else -> AgentReply.Calls(r.answer.calls, r.reserved, r.usage)
                }
                is Sent.Problem -> if (r.read) AgentReply.Unreadable(r.reason, r.reserved, r.usage) else AgentReply.Failed(r.reason, r.reserved, r.again, r.waitMs, r.usage)
            }
        }
    }

    private fun prompt(messages: List<AiMessage>) = messages.partition { it.role == "system" }.let { (rules, rest) -> AiPrompt(rules.joinToString("\n") { ProviderText.clean(it.content) }, rest.joinToString("\n") { ProviderText.clean(it.content) }) }

    /** One answer in JSON, or null after [problem] got the reason. */
    private fun once(offer: AiOffer.Ready, messages: List<AiMessage>, progress: (AiProgress) -> Unit, problem: (String) -> Unit): String? =
        when (val r = transmit("ai-" + UUID.randomUUID(), offer, BigDecimal.ZERO, prompt(messages), progress)) {
            is Sent.Answer -> AiWire.plainJson(r.answer.text)
            is Sent.Problem -> { problem(r.reason + if (r.reserved.signum() > 0) " Reservation retained." else ""); null }
        }

    /** The answer to [question], checked against its evidence. */
    fun send(offer: AiOffer.Ready, question: ChatPrompt, progress: (AiProgress) -> Unit = {}): ChatPrompt.Result {
        var why = ""
        val raw = once(offer, question.messages(), progress) { why = it } ?: return ChatPrompt.Result.Blocked(why)
        return question.read(raw)
    }

    /** One proposal for the research. The owner agreed to it and to its limit when the mission began. */
    fun propose(idea: QxDirectIdea, capText: String): QxDiscoveryResult {
        if (!QxAiDiscovery.bounded(idea)) return QxDiscoveryResult.Blocked("Choose an exact model and a bounded research question.")
        val messages = QxAiDiscovery.messages(idea)
        val offer = when (val o = priceMessages(idea.model, messages, capText)) { is AiOffer.Blocked -> return QxDiscoveryResult.Blocked(o.reason); is AiOffer.Ready -> o }
        var why = ""
        val raw = once(offer, messages, {}) { why = it } ?: return QxDiscoveryResult.Blocked(why)
        return QxAiDiscovery.read(idea, "ai-direct-" + UUID.randomUUID(), raw)
    }

    /** Asks for the models of the saved key. The provider gets the key and nothing else, and it costs nothing. */
    fun check(provider: AiProvider): AiKeyCheck {
        val key = readKey(provider) ?: return AiKeyCheck.Failed("No key of ${provider.label} is saved.")
        return try {
            val wire = AiWire.of(provider)
            AiKeyCheck.Works(wire.names(http.get(wire.models, wire.headers(String(key, Charsets.US_ASCII)))).mapNotNull { AiModelRef.of(provider, it)?.id }.distinct().sorted())
        } catch (e: AiHttpFailure) {
            AiKeyCheck.Failed(when (e.status) { 400, 401, 403 -> "${provider.label} did not accept the key."; 429 -> "${provider.label} limited the check. Try again later."; else -> "${provider.label} answered with ${e.status}." })
        } catch (_: Exception) { AiKeyCheck.Failed("${provider.label} cannot be reached.") } finally { key.fill(0) }
    }

    companion object {
        const val MAX_PAYLOAD = 32_000
        /** Tokens that a provider adds around the text and the tools. */
        private const val OVERHEAD = 1_200
        private const val STEP = 200
        private const val CANCELLED = "Cancelled."
        private const val NO_MODEL = "Choose a provider and the exact name of a model in Settings."
        private val BUSY = setOf(429, 500, 502, 503, 504, 529)
    }
}
