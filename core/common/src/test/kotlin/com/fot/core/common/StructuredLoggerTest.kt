package com.fot.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StructuredLoggerTest {
    @Test
    fun redactsCredentialsInMessagesAndFields() {
        val sink = InMemoryDiagnosticsSink()
        val logger = StructuredLogger(sink, FixedClock)
        logger.error(
            tag = "http",
            message = "Authorization: Bearer abc.def.ghi failed for user trader@example.com",
            fields = mapOf(
                "api_key" to "sk-live-1234567890abcdef",
                "header" to "Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.c2lnbmF0dXJlX2hlcmU",
                "note" to "token=super-secret-value",
            ),
            correlationId = "corr-42",
        )
        val event = sink.events().single()
        val all = (listOf(event.message, event.correlationId ?: "") + event.fields.values).joinToString(" ")
        assertFalse(all.contains("super-secret-value"))
        assertFalse(all.contains("sk-live-1234567890abcdef"))
        assertFalse(all.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertFalse(all.contains("trader@example.com"))
        assertTrue(event.message.contains("[REDACTED]"))
        assertEquals("corr-42", event.correlationId)
        assertEquals(FixedClock.nowEpochMs(), event.timestampEpochMs)
    }

    @Test
    fun respectsMinimumLevelAndRingBuffer() {
        val sink = InMemoryDiagnosticsSink(maxEvents = 3)
        val logger = StructuredLogger(sink, FixedClock, minLevel = FotLogLevel.INFO)
        logger.debug("t", "hidden")
        repeat(5) { logger.info("t", "event $it") }
        assertEquals(listOf("event 2", "event 3", "event 4"), sink.events().map { it.message })
    }

    @Test
    fun crashReporterRedactsAndNeverSendsOffDevice() {
        val sink = InMemoryDiagnosticsSink()
        val reporter = LocalOnlyCrashReporter(sink, FixedClock)
        reporter.recordNonFatal(IllegalStateException("token=abc123 failed"), mapOf("install" to "inst_public"))
        val event = sink.events().single()
        assertFalse(event.message.contains("abc123"))
        assertTrue(event.message.contains("IllegalStateException"))
        assertEquals("inst_public", event.fields["install"])
    }

    @Test
    fun serviceAndNetworkStatesHaveHonestLabels() {
        assertEquals("Not configured", ServiceState.NOT_CONFIGURED.label)
        assertEquals("Unknown", ServiceState.UNKNOWN.label)
        assertEquals("Offline", NetworkHealthState(online = false, validated = false).label)
        assertEquals("Connected · unvalidated", NetworkHealthState(online = true, validated = false).label)
        assertEquals("Online", NetworkHealthState(online = true, validated = true).label)
    }
}
