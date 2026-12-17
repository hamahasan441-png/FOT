package com.fot.core.p23.marketdata

/**
 * Isolated, read-only Dukascopy JForex adapter gate. There is no JForex SDK jar in this project
 * and no broker dependency: the gate reports explicit status from opt-in environment flags and
 * only allows data access when the official SDK is on the classpath and prerequisites are met.
 * No order/execution API exists here. Credentials never leave the environment and are redacted.
 */
enum class JForexIntegrationStatus(val label: String) {
    NOT_CONFIGURED("NOT CONFIGURED"),
    BLOCKED("BLOCKED"),
    CONFIGURED("CONFIGURED (SDK present; runtime connection NOT TESTED)"),
}

enum class JForexAccessMode(val label: String) {
    HISTORICAL("Historical data (separate path)"),
    LIVE_READ_ONLY_STREAMING("Live read-only market data stream (separate path; no trading)"),
}

sealed interface JForexAccessDecision {
    val status: JForexIntegrationStatus
    val mode: JForexAccessMode
    val reasons: List<String>
    val warnings: List<String>

    data class Allowed(
        override val mode: JForexAccessMode,
        override val warnings: List<String>,
    ) : JForexAccessDecision {
        override val status: JForexIntegrationStatus = JForexIntegrationStatus.CONFIGURED
        override val reasons: List<String> = emptyList()
    }

    data class Denied(
        override val status: JForexIntegrationStatus,
        override val mode: JForexAccessMode,
        override val reasons: List<String>,
        override val warnings: List<String> = emptyList(),
    ) : JForexAccessDecision
}

data class JForexRedactedSummary(
    val historical: JForexAccessDecision,
    val streaming: JForexAccessDecision,
    val sdkPresent: Boolean,
    val featureFlagEnabled: Boolean,
    val licenseConfirmed: Boolean,
    val accountEligibilityConfirmed: Boolean,
    val credentialsPresent: Boolean,
    val notes: List<String>,
)

class JForexAdapter(
    private val env: Map<String, String> = System.getenv(),
    private val sdkProbe: () -> Boolean = { officialSdkOnClasspath() },
) {
    companion object {
        const val ENV_ENABLED = "FOT_JFOREX_ENABLED"
        const val ENV_LICENSE = "FOT_DUKASCOPY_LICENSE_CONFIRMED"
        const val ENV_ELIGIBILITY = "FOT_JFOREX_ACCOUNT_ELIGIBILITY"
        const val ENV_ACCOUNT_ID = "FOT_JFOREX_ACCOUNT_ID"
        const val ENV_PASSWORD = "FOT_JFOREX_PASSWORD"
        const val ENV_PIN = "FOT_JFOREX_PIN"
        const val OFFICIAL_SDK_CLASS = "com.dukascopy.api.IEngine"
        private const val COMMON_WARNING =
            "Forex tick volume is provider/broker tick activity, not centralized global Forex volume or verified aggressor order flow. Never label it as institutional executed volume."
        private const val READ_ONLY_NOTE = "Read-only market data only. This adapter exposes no order, execution or account-mutation capability."

        fun officialSdkOnClasspath(): Boolean = runCatching {
            Class.forName(OFFICIAL_SDK_CLASS, false, JForexAdapter::class.java.classLoader)
            true
        }.getOrDefault(false)
    }

    val featureFlagEnabled: Boolean get() = env[ENV_ENABLED]?.trim()?.equals("YES", ignoreCase = true) == true
    val licenseConfirmed: Boolean get() = env[ENV_LICENSE]?.trim()?.equals("YES", ignoreCase = true) == true
    val accountEligibilityConfirmed: Boolean get() = env[ENV_ELIGIBILITY]?.trim()?.equals("YES", ignoreCase = true) == true
    val sdkPresent: Boolean by lazy { runCatching { sdkProbe() }.getOrDefault(false) }

    private fun credential(name: String): Boolean = !env[name].isNullOrBlank()

    val credentialsPresent: Boolean
        get() = credential(ENV_ACCOUNT_ID) && credential(ENV_PASSWORD) && credential(ENV_PIN)

    /** No SDK call and no network connection is attempted here; this is a configuration gate only. */
    fun historicalAccess(): JForexAccessDecision = evaluate(JForexAccessMode.HISTORICAL)

    /** Separate live read-only gate; runtime connection remains untested and no order API exists. */
    fun streamingAccess(): JForexAccessDecision = evaluate(JForexAccessMode.LIVE_READ_ONLY_STREAMING)

    private fun evaluate(mode: JForexAccessMode): JForexAccessDecision {
        var warnings = listOf(COMMON_WARNING, READ_ONLY_NOTE)
        val reasons = ArrayList<String>()
        val missingCreds = buildList {
            if (!credential(ENV_ACCOUNT_ID)) add(ENV_ACCOUNT_ID)
            if (!credential(ENV_PASSWORD)) add(ENV_PASSWORD)
            if (!credential(ENV_PIN)) add(ENV_PIN)
        }
        if (!featureFlagEnabled) reasons.add("$ENV_ENABLED is not YES; isolated JForex adapter is disabled by feature flag.")
        if (!licenseConfirmed) reasons.add("$ENV_LICENSE is not YES; Dukascopy license/EULA confirmation is required before any authorized access.")
        if (!accountEligibilityConfirmed) reasons.add("$ENV_ELIGIBILITY is not YES; JForex account/entitlement eligibility has not been reviewed and confirmed.")
        if (!sdkPresent) reasons.add("Official JForex SDK (com.dukascopy.api.*) is not on the classpath; SDK jar and license terms are NOT CONFIGURED.")
        if (missingCreds.isNotEmpty()) reasons.add("Missing credential environment variable(s): " + missingCreds.joinToString(", ") + " (values never logged or stored).")
        if (mode == JForexAccessMode.LIVE_READ_ONLY_STREAMING) {
            warnings = warnings + "Live streaming integration is untested; research/paper only. No live-money trading is implemented."
        }
        if (reasons.isEmpty()) {
            return JForexAccessDecision.Allowed(mode = mode, warnings = warnings + "SDK detected; runtime authentication/connection NOT TESTED.")
        }
        val status = if (featureFlagEnabled && (!licenseConfirmed || !accountEligibilityConfirmed)) {
            JForexIntegrationStatus.BLOCKED
        } else {
            JForexIntegrationStatus.NOT_CONFIGURED
        }
        return JForexAccessDecision.Denied(status = status, mode = mode, reasons = reasons, warnings = warnings)
    }

    fun summary(): JForexRedactedSummary = JForexRedactedSummary(
        historical = historicalAccess(),
        streaming = streamingAccess(),
        sdkPresent = sdkPresent,
        featureFlagEnabled = featureFlagEnabled,
        licenseConfirmed = licenseConfirmed,
        accountEligibilityConfirmed = accountEligibilityConfirmed,
        credentialsPresent = credentialsPresent,
        notes = listOf(
            "Historical and live streaming integration are separate gates.",
            "No credentials, account identifiers, PINs or passwords are included in this summary.",
            "Dukascopy network/historical ingestion remains gated by the same license confirmation; no bypass endpoints are used.",
            "No live brokerage/real-money execution exists in FOT.",
        ),
    )
}
