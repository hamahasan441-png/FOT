package com.fot.core.p23.qx
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal

class QxDirectPolicyTest {
    private val request = QxDirectPolicy.Request("vendor/model", "Public research question", true, true,
        1000, 100, BigDecimal("0.00001"), BigDecimal("0.00002"), BigDecimal("0.02"))
    @Test fun boundedEstimate() {
        val result = QxDirectPolicy.check(request) as QxDirectPolicy.Decision.Allowed
        assertEquals(0, result.estimatedUpperUsd.compareTo(BigDecimal("0.012")))
    }
    @Test fun rejectsUnknownPriceAndOverspend() {
        assertTrue(QxDirectPolicy.check(request.copy(inputUsdPerToken = null)) is QxDirectPolicy.Decision.Blocked)
        assertTrue(QxDirectPolicy.check(request.copy(remainingUsd = BigDecimal("0.001"))) is QxDirectPolicy.Decision.Blocked)
    }
    @Test fun rejectsUnderstatedInputTokenBound() {
        val text = "ذهب XAUUSD " + "a".repeat(500)
        val minimum = QxDirectPolicy.minimumInputTokens(text)
        assertEquals(text.toByteArray(Charsets.UTF_8).size + QxDirectPolicy.MESSAGE_OVERHEAD_TOKENS, minimum)
        assertTrue(QxDirectPolicy.check(request.copy(publicText = text, inputTokenUpperBound = 1))
            is QxDirectPolicy.Decision.Blocked)
        assertTrue(QxDirectPolicy.check(request.copy(publicText = text, inputTokenUpperBound = minimum - 1))
            is QxDirectPolicy.Decision.Blocked)
        val allowed = QxDirectPolicy.check(request.copy(publicText = text, inputTokenUpperBound = minimum))
            as QxDirectPolicy.Decision.Allowed
        val expected = BigDecimal("0.00001").multiply(BigDecimal(minimum)).add(BigDecimal("0.002"))
        assertEquals(0, allowed.estimatedUpperUsd.compareTo(expected))
    }
    @Test fun rejectsMissingConsentPrivacyAndAlias() {
        listOf(request.copy(explicitConsent = false), request.copy(endpointPrivacyVerified = false),
            request.copy(model = "openrouter/auto")).forEach {
            assertTrue(QxDirectPolicy.check(it) is QxDirectPolicy.Decision.Blocked)
        }
    }
}
