package com.fot.services.gateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GatewaySecurityHardeningTest {
    @Test
    fun ssrfGuardRejectsUnsafeSchemesCredentialsPrivateAndMetadataTargets() {
        assertNotNull(GatewaySsrfGuard.validateBaseUrl(""))
        assertNotNull(GatewaySsrfGuard.validateBaseUrl("file:///etc/passwd"))
        assertNotNull(GatewaySsrfGuard.validateBaseUrl("ftp://openrouter.ai/api"))
        assertNotNull(GatewaySsrfGuard.validateBaseUrl("http://openrouter.ai/api/v1"))
        assertNotNull(GatewaySsrfGuard.validateBaseUrl("https://user:pass@openrouter.ai/api/v1"))
        assertNotNull(GatewaySsrfGuard.validateBaseUrl("https://169.254.169.254/latest/meta-data"))
        assertNotNull(GatewaySsrfGuard.validateBaseUrl("https://10.0.0.5/v1"))
        assertNotNull(GatewaySsrfGuard.validateBaseUrl("https://192.168.1.10/v1"))
        assertNotNull(GatewaySsrfGuard.validateBaseUrl("https://172.16.0.1/v1"))
        assertNotNull(GatewaySsrfGuard.validateBaseUrl("https://100.64.1.1/v1"))
        assertNotNull(GatewaySsrfGuard.validateBaseUrl("https://[::1]/v1", allowLoopbackHttp = false))
        assertNotNull(GatewaySsrfGuard.validateBaseUrl("https://metadata.google.internal/v1"))
        // Empty allow-list / host pinning: allow-listed hosts reject other public hosts when provided.
        assertNotNull(GatewaySsrfGuard.validateBaseUrl("https://openrouter.ai/api/v1", allowLoopbackHttp = true, allowedHosts = setOf("api.example.com")))
        assertNull(GatewaySsrfGuard.validateBaseUrl("https://openrouter.ai/api/v1", allowLoopbackHttp = true, allowedHosts = setOf("openrouter.ai")))
        // Plain-loopback HTTP is allowed only for explicit test mode, never for a production config.
        assertNull(GatewaySsrfGuard.validateBaseUrl("http://127.0.0.1:8080/v1", allowLoopbackHttp = true))
        assertNotNull(GatewaySsrfGuard.validateBaseUrl("http://127.0.0.1:8080/v1", allowLoopbackHttp = false))
    }

    @Test
    fun startupGuardFailClosedForRemoteAndUnauthenticatedLoopback() {
        val strict = GatewaySecurityConfig()
        val remoteDenied = runCatching { GatewayStartupGuard.validate("0.0.0.0", null, strict) }.exceptionOrNull()
        assertTrue(remoteDenied is GatewaySecurityException)
        assertTrue(remoteDenied!!.message!!.contains("FOT_GATEWAY_TOKEN"))
        val remoteNoToken = runCatching { GatewayStartupGuard.validate("192.168.1.5", "   ", strict) }.exceptionOrNull()
        assertTrue(remoteNoToken is GatewaySecurityException)
        val loopbackNoToken = runCatching { GatewayStartupGuard.validate("127.0.0.1", null, strict) }.exceptionOrNull()
        assertTrue(loopbackNoToken is GatewaySecurityException)
        val optIn = GatewaySecurityConfig(allowUnauthenticatedLoopback = true)
        assertTrue(GatewayStartupGuard.validate("127.0.0.1", null, optIn))
        // Return value reports loopback bind (true); a remote bind with a token is allowed but returns false.
        assertTrue(GatewayStartupGuard.validate("127.0.0.1", "token-with-enough-entropy-123456", strict))
        assertFalse(GatewayStartupGuard.validate("0.0.0.0", "token-with-enough-entropy-123456", strict))
    }

    @Test
    fun rateLimiterIsTokenBoundedPerClientAndRefills() {
        var now = 1_000_000L
        val limiter = GatewayRateLimiter(requestsPerMinute = 60, burst = 2, clock = { now })
        assertTrue(limiter.tryAcquire("client-a"))
        assertTrue(limiter.tryAcquire("client-a"))
        assertFalse(limiter.tryAcquire("client-a"))
        assertTrue("other clients have separate buckets", limiter.tryAcquire("client-b"))
        now += 1_000L // one token refills at 60/min
        assertTrue(limiter.tryAcquire("client-a"))
        assertFalse(limiter.tryAcquire("client-a"))
        val opaque = SecretRedactor.opaqueClientKey("Bearer top-secret-token-value", "127.0.0.1")
        assertEquals(16, opaque.length)
        assertFalse(opaque.contains("top-secret"))
    }

    @Test
    fun secretRedactorRemovesExplicitSecretsBearerKeysAndQuerySecrets() {
        val message = "Authorization: Bearer abcDEF1234567890 token=supersecretvalue sk-1234567890abcdef api_key=mykey123 password=hunter2"
        val redacted = SecretRedactor.redact(message, listOf("supersecretvalue", "hunter2"))
        assertFalse(redacted.contains("abcDEF1234567890"))
        assertFalse(redacted.contains("supersecretvalue"))
        assertFalse(redacted.contains("sk-1234567890abcdef"))
        assertFalse(redacted.contains("mykey123"))
        assertFalse(redacted.contains("hunter2"))
        assertTrue(redacted.contains("[REDACTED]"))
    }
}
