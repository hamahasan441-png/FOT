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
    @Test fun rejectsMissingConsentPrivacyAndAlias() {
        listOf(request.copy(explicitConsent = false), request.copy(endpointPrivacyVerified = false),
            request.copy(model = "openrouter/auto")).forEach {
            assertTrue(QxDirectPolicy.check(it) is QxDirectPolicy.Decision.Blocked)
        }
    }
}
