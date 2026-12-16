package com.fot.core.intelligence

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StructuredResponseSchemaValidatorTest {
    private fun validFields(): MutableMap<String, Any?> = mutableMapOf(
        "analysis_id" to "AIA-TEST-001",
        "provider" to "LOCAL_DETERMINISTIC_RULES",
        "model_version" to "0.1.0",
        "timestamp" to 1_797_292_800_000L,
        "feed_identity" to mapOf("feed_id" to "synthetic-demo-feed", "kind" to "SYNTHETIC_DEMO"),
        "symbol" to "EURUSD",
        "timeframe" to "1H",
        "candle_range" to mapOf("start" to 0, "end" to 179),
        "scenarios" to mapOf(
            "bullish" to mapOf("thesis" to "bull case"),
            "bearish" to mapOf("thesis" to "bear case"),
            "sideways" to mapOf("thesis" to "no-trade case"),
        ),
        "overlays" to emptyList<Any>(),
        "evidence" to listOf(mapOf("id" to "EV-1")),
        "invalidation" to mapOf("description" to "close below level", "price" to 1.08),
        "expiry" to 1_797_314_400_000L,
        "risk_veto" to mapOf("verdict" to "WARNING", "reasons" to listOf("demo mode")),
    )

    @Test
    fun validStructuredResponsePassesSchemaValidation() {
        val result = StructuredResponseSchemaValidator.validateFields(validFields())
        assertTrue(result.errors.toString(), result.valid)
        assertTrue(StructuredResponseSchemaValidator.requiredTopLevelFields.containsAll(
            listOf("analysis_id", "provider", "model_version", "timestamp", "feed_identity", "symbol", "timeframe", "candle_range", "scenarios", "overlays", "evidence", "invalidation", "expiry", "risk_veto"),
        ))
    }

    @Test
    fun missingTopLevelFieldsAreReported() {
        val fields = validFields()
        fields.remove("risk_veto")
        fields.remove("feed_identity")
        val result = StructuredResponseSchemaValidator.validateFields(fields)
        assertFalse(result.valid)
        assertTrue(result.errors.any { it.contains("missing required field: risk_veto") })
        assertTrue(result.errors.any { it.contains("missing required field: feed_identity") })
    }

    @Test
    fun wrongTypesAreRejected() {
        val fields = validFields()
        fields["timestamp"] = "today"
        fields["overlays"] = "not-a-list"
        fields["candle_range"] = mapOf("start" to 10, "end" to 5)
        val result = StructuredResponseSchemaValidator.validateFields(fields)
        assertFalse(result.valid)
        assertTrue(result.errors.any { it.contains("timestamp") })
        assertTrue(result.errors.any { it.contains("overlays") })
        assertTrue(result.errors.any { it.contains("candle_range.end") })
    }

    @Test
    fun incompleteScenariosAndInvalidRiskVetoAreRejected() {
        val fields = validFields()
        fields["scenarios"] = mapOf(
            "bullish" to mapOf("thesis" to "bull"),
            "bearish" to mapOf("thesis" to "bear"),
        )
        fields["risk_veto"] = mapOf("verdict" to "BUY", "reasons" to "not-a-list")
        fields["expiry"] = 1_700_000_000_000L
        val result = StructuredResponseSchemaValidator.validateFields(fields)
        assertFalse(result.valid)
        assertTrue(result.errors.any { it.contains("scenarios.sideways") })
        assertTrue(result.errors.any { it.contains("risk_veto.verdict") })
        assertTrue(result.errors.any { it.contains("risk_veto.reasons") })
        assertTrue(result.errors.any { it.contains("expiry") })
    }

    @Test
    fun blankStringsAndEmptyFeedAreRejected() {
        val fields = validFields()
        fields["provider"] = " "
        fields["feed_identity"] = ""
        fields["invalidation"] = emptyMap<String, Any>()
        fields["analysis_id"] = ""
        val result = StructuredResponseSchemaValidator.validateFields(fields)
        assertFalse(result.valid)
        assertTrue(result.errors.any { it.contains("field 'provider' must be a non-blank string") })
        assertTrue(result.errors.any { it.contains("field 'feed_identity'") })
        assertTrue(result.errors.any { it.contains("field 'invalidation'") })
        assertTrue(result.errors.any { it.contains("field 'analysis_id' must be a non-blank string") })
    }

    @Test
    fun assertValidThrowsForInvalidFieldsAndReturnsForValid() {
        val thrown = runCatching { StructuredResponseSchemaValidator.assertValid(emptyMap()) }.exceptionOrNull()
        assertTrue(thrown is IllegalArgumentException)
        val valid = StructuredResponseSchemaValidator.assertValid(validFields())
        assertTrue(valid.isNotEmpty())
    }
}
