package com.fot.core.p23.qx

import java.math.BigDecimal

/** Preflight only: estimates are not a provider-enforced spending cap. */
object QxDirectPolicy {
    /** Role and template tokens a chat request adds around the public text. */
    const val MESSAGE_OVERHEAD_TOKENS = 32
    /** Instructions, question and background knowledge. The byte count must also fit the input limit that the price is based on. */
    const val MAX_TEXT = 5_400

    fun minimumInputTokens(publicText: String): Int =
        publicText.toByteArray(Charsets.UTF_8).size + MESSAGE_OVERHEAD_TOKENS

    data class Request(
        val model: String,
        val publicText: String,
        val explicitConsent: Boolean,
        val endpointPrivacyVerified: Boolean,
        val inputTokenUpperBound: Int,
        val maxOutputTokens: Int,
        val inputUsdPerToken: BigDecimal?,
        val outputUsdPerToken: BigDecimal?,
        val remainingUsd: BigDecimal,
    )
    sealed interface Decision {
        data class Allowed(val estimatedUpperUsd: BigDecimal) : Decision
        data class Blocked(val reason: String) : Decision
    }
    fun check(r: Request): Decision {
        if (!r.explicitConsent) return Decision.Blocked("Explicit consent required")
        return estimate(r)
    }

    internal fun estimate(r: Request): Decision {
        fun deny(reason: String) = Decision.Blocked(reason)
        if (!r.endpointPrivacyVerified) return deny("Endpoint privacy missing")
        if (!Regex("^[A-Za-z0-9._-]+/[A-Za-z0-9._:-]+$").matches(r.model) ||
            r.model.startsWith("openrouter/") || r.model.length > 200) return deny("Exact model required")
        if (r.publicText.isBlank() || r.publicText.length > MAX_TEXT ||
            r.inputTokenUpperBound !in 1..16384 || r.maxOutputTokens !in 1..2048)
            return deny("Request bounds exceeded")
        // Do not trust a caller-declared input bound below what the text itself can cost.
        // Byte-level tokenizers emit at most one token per UTF-8 byte; add chat-template overhead.
        if (r.inputTokenUpperBound < minimumInputTokens(r.publicText))
            return deny("Input token bound below conservative minimum")
        val input = r.inputUsdPerToken ?: return deny("Unknown input price")
        val output = r.outputUsdPerToken ?: return deny("Unknown output price")
        if (input.signum() < 0 || output.signum() < 0 || r.remainingUsd.signum() <= 0)
            return deny("Invalid budget")
        val estimate = input.multiply(BigDecimal.valueOf(r.inputTokenUpperBound.toLong()))
            .add(output.multiply(BigDecimal.valueOf(r.maxOutputTokens.toLong())))
        return if (estimate > r.remainingUsd) deny("Budget exceeded") else Decision.Allowed(estimate)
    }
}
