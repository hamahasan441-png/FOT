package com.fot.core.p23

import com.fot.core.p23.marketdata.JForexAccessDecision
import com.fot.core.p23.marketdata.JForexAccessMode
import com.fot.core.p23.marketdata.JForexAdapter
import com.fot.core.p23.marketdata.JForexIntegrationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JForexAdapterTest {
    @Test
    fun disabledByDefaultAndFailsClosedWithoutSdk() {
        val adapter = JForexAdapter(env = emptyMap(), sdkProbe = { false })
        val hist = adapter.historicalAccess()
        val stream = adapter.streamingAccess()
        assertTrue(hist is JForexAccessDecision.Denied)
        assertTrue(stream is JForexAccessDecision.Denied)
        assertEquals(JForexIntegrationStatus.NOT_CONFIGURED, hist.status)
        assertFalse(adapter.featureFlagEnabled)
        assertFalse(adapter.licenseConfirmed)
        assertFalse(adapter.sdkPresent)
        assertTrue(hist.reasons.any { it.contains("FOT_JFOREX_ENABLED") })
        assertTrue(hist.warnings.any { it.contains("not centralized global Forex volume") })
        assertTrue(stream.warnings.any { it.contains("No live-money trading") })
    }

    @Test
    fun featureFlagAndMissingLicenseIsBlocked() {
        val adapter = JForexAdapter(env = mapOf(JForexAdapter.ENV_ENABLED to "YES"), sdkProbe = { false })
        val hist = adapter.historicalAccess()
        assertTrue(hist is JForexAccessDecision.Denied)
        assertEquals(JForexIntegrationStatus.BLOCKED, hist.status)
        assertTrue(hist.reasons.any { it.contains("FOT_DUKASCOPY_LICENSE_CONFIRMED") })
    }

    @Test
    fun allGatesAndSdkAllowOnlyWhenExplicitAndRedactSecrets() {
        val env = mapOf(
            JForexAdapter.ENV_ENABLED to "YES",
            JForexAdapter.ENV_LICENSE to "YES",
            JForexAdapter.ENV_ELIGIBILITY to "YES",
            JForexAdapter.ENV_ACCOUNT_ID to "SUPER-SECRET-ACCOUNT-123",
            JForexAdapter.ENV_PASSWORD to "SUPER-SECRET-PASSWORD-456",
            JForexAdapter.ENV_PIN to "SUPER-SECRET-PIN-789",
        )
        val adapter = JForexAdapter(env = env, sdkProbe = { true })
        val hist = adapter.historicalAccess()
        val stream = adapter.streamingAccess()
        assertTrue(hist is JForexAccessDecision.Allowed)
        assertTrue(stream is JForexAccessDecision.Allowed)
        assertEquals(JForexAccessMode.HISTORICAL, hist.mode)
        assertEquals(JForexAccessMode.LIVE_READ_ONLY_STREAMING, stream.mode)
        assertEquals(JForexIntegrationStatus.CONFIGURED, hist.status)
        assertTrue(hist.warnings.any { it.contains("NOT TESTED") })
        val summary = adapter.summary().toString()
        assertFalse(summary.contains("SUPER-SECRET-ACCOUNT-123"))
        assertFalse(summary.contains("SUPER-SECRET-PASSWORD-456"))
        assertFalse(summary.contains("SUPER-SECRET-PIN-789"))
    }

    @Test
    fun missingSdkStaysNotConfiguredEvenWithLicenseAndCredentials() {
        val env = mapOf(
            JForexAdapter.ENV_ENABLED to "YES",
            JForexAdapter.ENV_LICENSE to "YES",
            JForexAdapter.ENV_ELIGIBILITY to "YES",
            JForexAdapter.ENV_ACCOUNT_ID to "id",
            JForexAdapter.ENV_PASSWORD to "pw",
            JForexAdapter.ENV_PIN to "pin",
        )
        val adapter = JForexAdapter(env = env, sdkProbe = { false })
        val hist = adapter.historicalAccess()
        assertTrue(hist is JForexAccessDecision.Denied)
        assertEquals(JForexIntegrationStatus.NOT_CONFIGURED, hist.status)
        assertTrue(hist.reasons.any { it.contains("Official JForex SDK") })
    }
}
