package com.fot.core.p23

import com.fot.core.p23.agent.AgentToolCall
import com.fot.core.p23.agent.AgentToolCatalog
import com.fot.core.p23.agent.AgentToolRegistry
import com.fot.core.p23.agent.BoundedCanonicalJson
import com.fot.core.p23.agent.BoundedInputEncoding
import com.fot.core.p23.agent.ToolCancellation
import com.fot.core.p23.agent.ToolDescriptor
import com.fot.core.p23.agent.ToolExecutionContext
import com.fot.core.p23.agent.ToolExecutor
import com.fot.core.p23.agent.ToolInputField
import com.fot.core.p23.agent.ToolInputType
import com.fot.core.p23.agent.ToolPermission
import com.fot.core.p23.agent.ToolResourceLimits
import com.fot.core.p23.agent.ToolResult
import com.fot.core.p23.common.Hashing
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.AbstractMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Workstream C: bounded canonical JSON serialization of tool input. The UTF-8 byte limit is
 * enforced while streaming into a fixed buffer + SHA-256 digest; accepted payloads match
 * kotlinx.serialization Json byte for byte.
 */
class BoundedToolInputTest {
    private val now = 1_797_292_900_000L
    private val perms = setOf(ToolPermission.MARKET_DATA_READ)

    private fun canonicalJson(input: Map<String, String>): String =
        Json.encodeToString(MapSerializer(String.serializer(), String.serializer()), input.toSortedMap())

    private fun canonicalBytes(input: Map<String, String>): ByteArray = canonicalJson(input).toByteArray(Charsets.UTF_8)

    private fun accepted(input: Map<String, String>, limit: Int): BoundedInputEncoding.Accepted {
        val result = BoundedCanonicalJson.encodeSortedStringMap(input, limit)
        assertTrue("expected Accepted for $input at limit $limit, was $result", result is BoundedInputEncoding.Accepted)
        return result as BoundedInputEncoding.Accepted
    }

    private fun exceeded(input: Map<String, String>, limit: Int): BoundedInputEncoding.Exceeded {
        val result = BoundedCanonicalJson.encodeSortedStringMap(input, limit)
        assertTrue("expected Exceeded for limit $limit, was $result", result is BoundedInputEncoding.Exceeded)
        return result as BoundedInputEncoding.Exceeded
    }

    private fun descriptor(name: String = "BoundTool", maxInputBytes: Int = 128, maxInputLength: Int = 1_024, fields: List<ToolInputField>? = null) = ToolDescriptor(
        name = name, description = "bounded input test tool", requiredPermission = ToolPermission.MARKET_DATA_READ,
        inputFields = fields ?: listOf(ToolInputField("x", ToolInputType.STRING, required = false, maxLength = maxInputLength)),
        outputDescription = "x", validationRules = listOf("none"), timeoutMs = 1_000,
        resourceLimits = ToolResourceLimits(maxInputBytes = maxInputBytes, maxBars = 10, maxRecords = 10),
        failureBehavior = "typed error", supportedDataSources = listOf("synthetic-demo"),
    )

    private fun context(cancellation: ToolCancellation? = null) =
        ToolExecutionContext(perms, nowMs = now, cancellation = cancellation, enforceAgentAllowlist = false)

    private val corpus: List<Map<String, String>> = listOf(
        emptyMap(),
        mapOf("x" to ""),
        mapOf("x" to "abc"),
        mapOf("x" to "abc", "a" to "z", "m" to ""),
        mapOf("é" to "€", "a" to "Ω", "😀" to "你"),
        mapOf("x" to "a\"b\\c/d"),
        mapOf("x" to "\b\t\n\u000C\r"),
        mapOf("x" to (0..0x1F).map { it.toChar() }.joinToString("")),
        mapOf("x" to "\u007F\u2028\u2029"),
        mapOf("x" to "\uD800"),
        mapOf("x" to "\uDC00"),
        mapOf("x" to "x\uD800y"),
        mapOf("x" to "\uD83D"),
        mapOf("x" to "\uDE00"),
        mapOf("x" to "\uD83D\uDE00"),
        mapOf("k\u00E9y" to "v\u00E4lue", "\"" to "\\", "x" to "😀😀😀"),
    )

    @Test
    fun acceptedEncodingMatchesKotlinxSerializationByteForByteAndHashForCorpus() {
        for (input in corpus) {
            val expected = canonicalBytes(input)
            val result = accepted(input, expected.size + 1_000)
            assertEquals("byte count mismatch for $input", expected.size, result.byteCount)
            assertEquals("SHA-256 mismatch for $input", Hashing.sha256(expected), result.sha256Hex)

            // Exact boundary: limit == payload size is accepted, limit - 1 is rejected at limit + 1.
            val exact = accepted(input, expected.size)
            assertEquals(expected.size, exact.byteCount)
            assertEquals(Hashing.sha256(expected), exact.sha256Hex)
            if (expected.size > 0) {
                val over = exceeded(input, expected.size - 1)
                assertEquals(expected.size - 1, over.bytesAccepted)
                assertEquals(expected.size, over.bytesAttempted)
            }
        }
        // Accepted map is sorted: insertion order in the input map must not change bytes or digest.
        val a = linkedMapOf("b" to "2", "a" to "1")
        val b = linkedMapOf("a" to "1", "b" to "2")
        assertEquals(accepted(a, 64).sha256Hex, accepted(b, 64).sha256Hex)
        assertEquals("""{"a":"1","b":"2"}""", canonicalJson(a))
    }

    @Test
    fun asciiTwoByteThreeByteAndFourByteUtf8Boundaries() {
        val asciiValue = "a".repeat(20)
        val asciiExpected = canonicalBytes(mapOf("x" to asciiValue))
        assertEquals(28, asciiExpected.size) // {"x":""} overhead 8 + 20 ASCII bytes
        assertEquals(asciiExpected.size, accepted(mapOf("x" to asciiValue), asciiExpected.size).byteCount)
        exceeded(mapOf("x" to asciiValue), asciiExpected.size - 1)

        val twoByte = "é".repeat(5) // 2 bytes each = 10 bytes in UTF-8
        val twoExpected = canonicalBytes(mapOf("x" to twoByte))
        assertEquals(8 + 10, twoExpected.size)
        assertEquals(twoExpected.size, accepted(mapOf("x" to twoByte), twoExpected.size).byteCount)
        exceeded(mapOf("x" to twoByte), twoExpected.size - 1)

        val threeByte = "€".repeat(4) // 3 bytes each = 12 bytes
        val threeExpected = canonicalBytes(mapOf("x" to threeByte))
        assertEquals(8 + 12, threeExpected.size)
        assertEquals(threeExpected.size, accepted(mapOf("x" to threeByte), threeExpected.size).byteCount)
        exceeded(mapOf("x" to threeByte), threeExpected.size - 1)

        val fourByte = "😀".repeat(3) // 4 bytes each = 12 bytes, 2 UTF-16 code units each
        val fourExpected = canonicalBytes(mapOf("x" to fourByte))
        assertEquals(8 + 12, fourExpected.size)
        assertEquals(fourExpected.size, accepted(mapOf("x" to fourByte), fourExpected.size).byteCount)
        exceeded(mapOf("x" to fourByte), fourExpected.size - 1)
    }

    @Test
    fun jsonEscapingExpansionQuotesBackslashesAndControlCharactersAreCountedAsSerializedBytes() {
        val quote = "a\"b"
        assertEquals("""{"x":"a\"b"}""", canonicalJson(mapOf("x" to quote)))
        assertEquals(12, canonicalBytes(mapOf("x" to quote)).size)
        assertEquals(12, accepted(mapOf("x" to quote), 12).byteCount)
        exceeded(mapOf("x" to quote), 11)

        val backslash = "a\\b"
        assertEquals("""{"x":"a\\b"}""", canonicalJson(mapOf("x" to backslash)))
        assertEquals(12, canonicalBytes(mapOf("x" to backslash)).size)
        assertEquals(12, accepted(mapOf("x" to backslash), 12).byteCount)
        exceeded(mapOf("x" to backslash), 11)

        // Control character U+0001 expands to 6 bytes ("\u0001"); U+0008/U+000A expand to 2 bytes.
        val control = "\u0001"
        val controlExpected = canonicalBytes(mapOf("x" to control))
        assertEquals(14, controlExpected.size) // 8 overhead + 6 bytes for \u0001
        assertEquals(14, accepted(mapOf("x" to control), 14).byteCount)
        exceeded(mapOf("x" to control), 13)
        val newline = "\n"
        assertEquals(10, canonicalBytes(mapOf("x" to newline)).size)
        assertEquals(10, accepted(mapOf("x" to newline), 10).byteCount)
        exceeded(mapOf("x" to newline), 9)
        val escaped = "\"\\\b\t\n\u000C\r"
        val escapedExpected = canonicalBytes(mapOf("x" to escaped))
        assertEquals(8 + 14, escapedExpected.size) // 7 chars, each escaped to 2 bytes
        assertEquals(escapedExpected.size, accepted(mapOf("x" to escaped), escapedExpected.size).byteCount)
        exceeded(mapOf("x" to escaped), escapedExpected.size - 1)
    }

    @Test
    fun keysAndValuesBothContributeToTheByteLimit() {
        val input = mapOf("kéy€" to "väl😀", "a" to "")
        val expected = canonicalBytes(input)
        val result = accepted(input, expected.size)
        assertEquals(expected.size, result.byteCount)
        exceeded(input, expected.size - 1)
        // Key-only overflow: long multibyte key with empty value.
        val longKey = mapOf("😀é€".repeat(10) to "")
        val keyExpected = canonicalBytes(longKey)
        exceeded(longKey, keyExpected.size - 1)
        assertEquals(keyExpected.size, accepted(longKey, keyExpected.size).byteCount)
        // Empty map and empty strings.
        assertEquals(2, accepted(emptyMap(), 2).byteCount)
        assertEquals(BoundedInputEncoding.Accepted(2, Hashing.sha256("{}")), accepted(emptyMap(), 10))
        assertEquals(8, accepted(mapOf("x" to ""), 8).byteCount)
        exceeded(mapOf("x" to ""), 7)
    }

    @Test
    fun zeroNegativeAndInvalidLimitsAreRejectedNotUnlimited() {
        val empty = BoundedCanonicalJson.encodeSortedStringMap(emptyMap(), 0)
        assertEquals(BoundedInputEncoding.Exceeded(0, 0, 1), empty)
        val negative = BoundedCanonicalJson.encodeSortedStringMap(mapOf("x" to "y"), -7)
        assertEquals(BoundedInputEncoding.Exceeded(-7, 0, 1), negative)
        val zeroWithInput = BoundedCanonicalJson.encodeSortedStringMap(mapOf("x" to "y"), 0)
        assertEquals(BoundedInputEncoding.Exceeded(0, 0, 1), zeroWithInput)

        // Registry configuration with non-positive input limits or timeouts is invalid, never unlimited.
        for (badLimit in listOf(0, -1, Int.MIN_VALUE)) {
            try {
                AgentToolRegistry(listOf(descriptor("InvalidLimit", maxInputBytes = badLimit)))
                fail("maxInputBytes=$badLimit must be rejected as invalid configuration")
            } catch (expected: IllegalArgumentException) {
                // expected
            }
        }
        assertTrue(AgentToolCatalog.all.all { it.resourceLimits.maxInputBytes > 0 && it.timeoutMs > 0L })
        assertFalse(AgentToolCatalog.all.any { it.resourceLimits.maxInputBytes == Int.MAX_VALUE })
    }

    @Test
    fun oversizedInputStopsAtLimitPlusOneWithoutAllocatingProportionalSerializedOutput() {
        val limit = 4_096
        val hugeValue = "x".repeat(4_000_000)
        val huge = exceeded(mapOf("x" to hugeValue), limit)
        assertEquals(limit, huge.bytesAccepted)
        assertEquals(limit + 1, huge.bytesAttempted)

        val hugeKey = "é".repeat(1_000_000)
        val keyExceeded = exceeded(mapOf(hugeKey to "v"), 1_024)
        assertEquals(1_024, keyExceeded.bytesAccepted)
        assertEquals(1_025, keyExceeded.bytesAttempted)

        val escapeHeavy = "\u0001".repeat(2_000_000)
        val escapeExceeded = exceeded(mapOf("x" to escapeHeavy), 512)
        assertEquals(512, escapeExceeded.bytesAccepted)
        assertEquals(513, escapeExceeded.bytesAttempted)

        // Through the registry: the oversized payload is rejected before executor invocation.
        val executed = AtomicInteger(0)
        val registry = AgentToolRegistry(listOf(descriptor("HugeTool", maxInputBytes = 512, maxInputLength = 10_000_000)))
        try {
            val result = registry.invoke(
                AgentToolCall("HugeTool", "tester", mapOf("x" to "y".repeat(2_000_000)), requestedAtMs = now),
                context(),
                ToolExecutor { _, _ -> executed.incrementAndGet(); mapOf("status" to "OK") },
            )
            assertTrue(result is ToolResult.Failure)
            val failure = result as ToolResult.Failure
            assertEquals("RESOURCE_LIMIT_INPUT", failure.code)
            assertEquals("RESOURCE_LIMIT", failure.category)
            assertEquals(0, executed.get())
            val audit = registry.auditLog().single()
            assertEquals("RESOURCE_LIMIT_INPUT", audit.outcome)
            assertEquals(24, audit.inputHash.length)
            assertFalse(audit.detail.contains("yyyy"))
            assertFalse(failure.message.contains("yyyy"))
            assertEquals(0, registry.metrics().active)
            assertEquals(0, registry.metrics().queued)
        } finally {
            registry.close()
        }
    }

    @Test
    fun malformedUtf16SurrogatesAreExplicitDeterministicAndCounted() {
        val loneHigh = mapOf("x" to "x\uD800y")
        val loneLow = mapOf("x" to "\uDC00")
        val highHigh = mapOf("x" to "\uD800\uD83D")
        val lowLow = mapOf("x" to "\uDE00\uDE00")
        val highNonLow = mapOf("x" to "\uD83Da")
        val pair = mapOf("x" to "\uD83D\uDE00")
        for (input in listOf(loneHigh, loneLow, highHigh, lowLow, highNonLow, pair)) {
            val expected = canonicalBytes(input)
            val first = accepted(input, expected.size)
            val second = accepted(input, expected.size)
            assertEquals(expected.size, first.byteCount)
            assertEquals(first.sha256Hex, second.sha256Hex)
            assertEquals(Hashing.sha256(expected), first.sha256Hex)
            if (expected.size > 0) exceeded(input, expected.size - 1)
        }
        // Unpaired surrogate is replaced explicitly by one '?' byte (0x3F); the valid pair is 4 UTF-8 bytes.
        assertEquals(Hashing.sha256("""{"x":"x?y"}""".toByteArray(Charsets.UTF_8)), accepted(loneHigh, 64).sha256Hex)
        assertEquals(11, accepted(loneHigh, 64).byteCount) // {"x":"x?y"} = 11 bytes
        assertEquals(12, accepted(pair, 64).byteCount) // {"x":""} overhead 8 + 4 emoji bytes
        assertEquals(Hashing.sha256(canonicalBytes(pair)), accepted(pair, 64).sha256Hex)
    }

    @Test
    fun acceptedRegistryCallKeepsCanonicalAuditHashAndTraceSemantics() {
        val registry = AgentToolRegistry(listOf(descriptor("HashCheck", maxInputBytes = 128, fields = listOf(
            ToolInputField("x", ToolInputType.STRING, maxLength = 64),
            ToolInputField("y", ToolInputType.STRING, maxLength = 64),
        ))))
        try {
            val input = linkedMapOf("y" to "é😀", "x" to "a\"b")
            val result = registry.invoke(
                AgentToolCall("HashCheck", "tester", input, requestedAtMs = now),
                context(),
                ToolExecutor { _, _ -> mapOf("status" to "OK") },
            )
            assertTrue(result is ToolResult.Success)
            val audit = registry.auditLog().single()
            val expectedHash = Hashing.sha256(canonicalBytes(input)).take(24)
            assertEquals(expectedHash, audit.inputHash)
            val expectedTrace = "tr-" + Hashing.sha256("tester|HashCheck|$expectedHash|$now|1").take(12)
            assertEquals(expectedTrace, audit.traceId)
            assertEquals(expectedTrace, (result as ToolResult.Success).traceId)
            assertEquals("SUCCESS", audit.outcome)
        } finally {
            registry.close()
        }
    }

    @Test
    fun cancelledOrFailingSerializationNeverExecutesOrLeaksExecutorCapacity() {
        val executed = AtomicInteger(0)
        val registry = AgentToolRegistry(listOf(descriptor("CancelTool", maxInputBytes = 64, maxInputLength = 1_000_000)), maxConcurrency = 1, queueCapacity = 1)
        try {
            val cancellation = ToolCancellation().apply { cancel() }
            val cancelled = registry.invoke(
                AgentToolCall("CancelTool", "tester", mapOf("x" to "y".repeat(500_000)), requestedAtMs = now),
                context(cancellation),
                ToolExecutor { _, _ -> executed.incrementAndGet(); mapOf("status" to "OK") },
            )
            assertTrue(cancelled is ToolResult.Failure)
            assertEquals("CANCELLED", (cancelled as ToolResult.Failure).code)
            assertEquals(0, executed.get())
            assertEquals(0, registry.metrics().active)
            assertEquals(0, registry.metrics().queued)

            // Encoding exception: map throws during the canonical encoder's value lookup.
            val failing = AgentToolRegistry(listOf(descriptor("ThrowTool", maxInputBytes = 128, fields = listOf(
                ToolInputField("a", ToolInputType.STRING, maxLength = 64),
                ToolInputField("b", ToolInputType.STRING, maxLength = 64),
            ))))
            try {
                val throwingMap = ThrowingAfterGetsMap(failAfterGets = 2)
                val failed = failing.invoke(
                    AgentToolCall("ThrowTool", "tester", throwingMap, requestedAtMs = now),
                    context(),
                    ToolExecutor { _, _ -> executed.incrementAndGet(); mapOf("status" to "OK") },
                )
                assertTrue(failed is ToolResult.Failure)
                assertEquals("INVALID_INPUT", (failed as ToolResult.Failure).code)
                assertEquals("VALIDATION", (failed as ToolResult.Failure).category)
                assertEquals(0, executed.get())
                assertEquals(0, failing.metrics().active)
                assertEquals(0, failing.metrics().queued)
                // Executor capacity is intact and a normal call succeeds afterwards.
                val recovered = failing.invoke(
                    AgentToolCall("ThrowTool", "tester", mapOf("a" to "1", "b" to "2"), requestedAtMs = now),
                    context(),
                    ToolExecutor { _, _ -> executed.incrementAndGet(); mapOf("status" to "OK") },
                )
                assertTrue(recovered is ToolResult.Success)
                assertEquals(1, executed.get())
            } finally {
                failing.close()
            }
            // Original registry still accepts a valid call after the pre-cancelled one.
            val normal = registry.invoke(
                AgentToolCall("CancelTool", "tester", mapOf("x" to "ok"), requestedAtMs = now),
                context(),
                ToolExecutor { _, _ -> executed.incrementAndGet(); mapOf("status" to "OK") },
            )
            assertTrue(normal is ToolResult.Success)
            assertEquals(2, executed.get()) // 1 for recovered ThrowTool + 1 for CancelTool
        } finally {
            registry.close()
        }
    }

    private class ThrowingAfterGetsMap(private val failAfterGets: Int) : AbstractMap<String, String>() {
        private var gets = 0
        private val delegate = mutableMapOf("a" to "1", "b" to "2")
        override val entries: MutableSet<MutableMap.MutableEntry<String, String>> get() = delegate.entries
        override val keys: MutableSet<String> get() = delegate.keys
        override fun get(key: String): String? {
            gets++
            if (gets > failAfterGets) throw IllegalStateException("injected map failure")
            return delegate[key]
        }
    }
}
