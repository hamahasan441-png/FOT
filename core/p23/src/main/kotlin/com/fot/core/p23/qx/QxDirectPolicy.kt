package com.fot.core.p23.qx

import java.math.BigDecimal

/** Preflight only: estimates are not a provider-enforced spending cap. */
object QxDirectPolicy {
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
        fun deny(reason: String) = Decision.Blocked(reason)
        if (!r.explicitConsent || !r.endpointPrivacyVerified) return deny("Consent or endpoint privacy missing")
        if (!Regex("^[A-Za-z0-9._-]+/[A-Za-z0-9._:-]+$").matches(r.model) ||
            r.model.startsWith("openrouter/") || r.model.length > 200) return deny("Exact model required")
        if (r.publicText.isBlank() || r.publicText.length > 4096 ||
            r.inputTokenUpperBound !in 1..16384 || r.maxOutputTokens !in 1..2048)
            return deny("Request bounds exceeded")
        val input = r.inputUsdPerToken ?: return deny("Unknown input price")
        val output = r.outputUsdPerToken ?: return deny("Unknown output price")
        if (input.signum() < 0 || output.signum() < 0 || r.remainingUsd.signum() <= 0)
            return deny("Invalid budget")
        val estimate = input.multiply(BigDecimal.valueOf(r.inputTokenUpperBound.toLong()))
            .add(output.multiply(BigDecimal.valueOf(r.maxOutputTokens.toLong())))
        return if (estimate > r.remainingUsd) deny("Budget exceeded") else Decision.Allowed(estimate)
    }
}
