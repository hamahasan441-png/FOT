package com.fot.core.p23.omega.ai

import com.fot.core.p23.ai.RemoteModelRecord
import com.fot.core.p23.qx.QxDirectRequestContract
import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.serialization.Serializable

/** Who can answer for Master AI. The owner chooses one, and nothing falls back to another one. */
@Serializable
enum class AiProvider(val label: String, val host: String, internal val prefix: String) {
    /** Passes requests on to other providers. It publishes its prices and which endpoints keep no data. */
    OPENROUTER("OpenRouter", "openrouter.ai", ""),
    ANTHROPIC("Anthropic", "api.anthropic.com", "anthropic"),
    OPENAI("OpenAI", "api.openai.com", "openai"),
    GEMINI("Google Gemini", "generativelanguage.googleapis.com", "gemini"),
    /** A model file that the owner imported. It works on the phone itself: no host, no key and no price. */
    PHONE("This phone", "", "phone");

    /** True when FOT reads the price and the privacy of an endpoint from a public list before every task. */
    val checked: Boolean get() = this == OPENROUTER
    /** True when nothing leaves the phone and no request costs money. */
    val local: Boolean get() = this == PHONE

    /** What the owner must know before something leaves the phone. */
    val privacy: String get() = when (this) {
        OPENROUTER -> "FOT takes only endpoints that OpenRouter lists as keeping no data."
        OPENAI -> "FOT asks OpenAI not to store the answer. How long it keeps the text otherwise depends on your account; FOT cannot check that."
        GEMINI -> "FOT asks Google not to log the request. How long it keeps the text otherwise, and whether it learns from it, depends on your account; FOT cannot check that."
        ANTHROPIC -> "How long Anthropic keeps the text depends on your account; FOT cannot check that."
        PHONE -> "The model works on this phone. Nothing is sent, and no request costs money."
    }
}

/**
 * One exact model of one provider. [text] is the form in settings, tasks and missions: `vendor/model` for OpenRouter, as in
 * earlier versions, and `anthropic:model`, `openai:model`, `gemini:model` or `phone:file` for the others.
 */
data class AiModelRef(val provider: AiProvider, val id: String) {
    val text: String get() = if (provider == AiProvider.OPENROUTER) id else "${provider.prefix}:$id"
    /** Short, for a button. */
    val name: String get() = id.substringAfter('/')

    /** True for the name that a provider gives in its answer: this model, or its version with a date or a number of two digits and more. */
    fun answers(name: String): Boolean = name.startsWith(id) && VERSION.matches(name.substring(id.length))

    /** The price in the public list of OpenRouter, only as a help to fill the form: what the owner pays at the provider can differ. */
    fun listed(models: List<RemoteModelRecord>): AiModelPrice? {
        if (provider.local) return null
        fun plain(t: String) = t.lowercase().replace('.', '-')
        val vendor = if (provider == AiProvider.GEMINI) "google" else provider.prefix
        val m = models.firstOrNull { plain(it.id) == plain("$vendor/$id") } ?: return null
        fun million(perToken: Double?) = perToken?.takeIf { it > 0 }?.let { BigDecimal(it.toString()).movePointRight(6).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() }
        return AiModelPrice(text, million(m.promptPricePerToken) ?: return null, million(m.completionPricePerToken) ?: return null).takeIf { it.valid }
    }

    companion object {
        private val ID = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")
        private val VERSION = Regex("(-[0-9]{2,8})*")

        /** Null for a name that is not exact. A name that ends with latest means another model tomorrow. */
        fun of(provider: AiProvider, id: String): AiModelRef? {
            val name = id.trim().removePrefix("models/")
            val exact = if (provider == AiProvider.OPENROUTER) QxDirectRequestContract.exact(name) else ID.matches(name) && !name.endsWith("latest")
            return if (exact) AiModelRef(provider, name) else null
        }

        fun parse(text: String): AiModelRef? {
            val prefix = text.substringBefore(':', "")
            val provider = if (prefix.isEmpty()) AiProvider.OPENROUTER else AiProvider.entries.firstOrNull { it.prefix == prefix } ?: return null
            return of(provider, text.removePrefix("$prefix:"))
        }

        fun name(text: String): String = parse(text)?.name ?: text
        fun provider(text: String): AiProvider = AiProvider.entries.firstOrNull { it.prefix.isNotEmpty() && text.startsWith(it.prefix + ":") } ?: AiProvider.OPENROUTER
    }
}

/** What the owner pays for a model, in USD for a million tokens. These providers do not tell their prices to an app, so the owner enters them. */
@Serializable
data class AiModelPrice(val model: String, val inputUsd: String, val outputUsd: String) {
    val input: BigDecimal? get() = perToken(inputUsd)
    val output: BigDecimal? get() = perToken(outputUsd)
    val valid: Boolean get() = input != null && output != null

    companion object {
        private val AMOUNT = Regex("[0-9]{1,4}([.][0-9]{1,6})?")
        private fun perToken(text: String) = text.trim().takeIf(AMOUNT::matches)?.toBigDecimal()?.takeIf { it.signum() > 0 }?.movePointLeft(6)
        fun readable(text: String): Boolean = perToken(text) != null
    }
}

/** What a request used, as the provider counted it. [costUsd] is the bill where the provider names one, otherwise the tokens at the price that the owner entered. */
data class AiUsage(val input: Int, val output: Int, val costUsd: BigDecimal) {
    companion object {
        internal fun at(price: AiModelPrice, input: Int, output: Int) = AiUsage(input, output, price.input!!.multiply(BigDecimal(input)).add(price.output!!.multiply(BigDecimal(output))).setScale(6, RoundingMode.HALF_UP))
    }
}
