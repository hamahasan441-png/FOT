package com.fot.core.p23.qx

import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal

class QxDirectRequestContractTest {
    @Test fun strictResponseIdentity() {
        val body = """{"model":"vendor/model","choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"answer"}}]}"""
        assertEquals("answer", QxDirectRequestContract.decode("vendor/model", body))
        assertNull(QxDirectRequestContract.decode("vendor/other", body))
        assertNull(QxDirectRequestContract.decode("vendor/model", body.replace("stop", "length")))
    }
    @Test fun explicitPrivacyAndNoFallback() {
        val request = QxDirectPolicy.Request("vendor/model", "public question", true, true,
            100, 100, BigDecimal("0.001"), BigDecimal("0.001"), BigDecimal.ONE)
        val body = QxDirectRequestContract.encode(request)
        assertTrue(body.contains("\"allow_fallbacks\":false"))
        assertTrue(body.contains("\"zdr\":true"))
        assertTrue(body.contains("\"data_collection\":\"deny\""))
    }
}
