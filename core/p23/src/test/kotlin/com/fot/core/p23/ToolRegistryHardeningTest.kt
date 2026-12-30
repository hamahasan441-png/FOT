package com.fot.core.p23

import com.fot.core.p23.agent.AgentToolCall
import com.fot.core.p23.agent.AgentToolRegistry
import com.fot.core.p23.agent.ToolCancellation
import com.fot.core.p23.agent.ToolDescriptor
import com.fot.core.p23.agent.ToolExecutionContext
import com.fot.core.p23.agent.ToolExecutionScope
import com.fot.core.p23.agent.ToolExecutor
import com.fot.core.p23.agent.ToolInputField
import com.fot.core.p23.agent.ToolInputType
import com.fot.core.p23.agent.ToolPermission
import com.fot.core.p23.agent.ToolResourceLimits
import com.fot.core.p23.agent.ToolResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class ToolRegistryHardeningTest {
    private val now = 1_797_292_900_000L
    private val perms = setOf(ToolPermission.MARKET_DATA_READ)

    private fun descriptor(name: String, timeoutMs: Long, maxInputBytes: Int = 128, maxInputLength: Int = 512) = ToolDescriptor(
        name = name, description = "hardening test tool", requiredPermission = ToolPermission.MARKET_DATA_READ,
        inputFields = listOf(ToolInputField("x", ToolInputType.STRING, required = false, maxLength = maxInputLength)),
        outputDescription = "x", validationRules = listOf("none"), timeoutMs = timeoutMs,
        resourceLimits = ToolResourceLimits(maxInputBytes = maxInputBytes, maxBars = 10, maxRecords = 10),
        failureBehavior = "typed error", supportedDataSources = listOf("synthetic-demo"),
    )

    private fun customContext(cancellation: ToolCancellation? = null) =
        ToolExecutionContext(perms, nowMs = now, cancellation = cancellation, enforceAgentAllowlist = false)

    @Test
    fun workersStartOnlyForAdmittedWorkAndCloseWithTheRegistry() {
        val registry = AgentToolRegistry(listOf(descriptor("Read", 2_000)))
        val call = AgentToolCall("Read", "tester")
        val run = ToolExecutor { _, _ -> mapOf("status" to "OK") }
        try {
            assertEquals(0, registry.metrics().pooledThreads)
            val denied = registry.invoke(call, customContext().copy(permissions = emptySet()), run)
            assertEquals("PERMISSION_DENIED", (denied as ToolResult.Failure).code)
            assertEquals(0, registry.metrics().pooledThreads)
            assertTrue(registry.invoke(call, customContext(), run) is ToolResult.Success)
            assertEquals(1, registry.metrics().pooledThreads)
        } finally {
            registry.close()
        }
        assertEquals(0, registry.metrics().pooledThreads)
        assertEquals(0, registry.metrics().active)
    }

    @Test
    fun limitsApplyToEscapedOutputAndNegativeRequestsAreRejectedBeforeDispatch() {
        val d = descriptor("Bounded", 2000).let { it.copy(resourceLimits = it.resourceLimits.copy(maxOutputBytes = 12)) }
        val registry = AgentToolRegistry(listOf(d))
        val call = AgentToolCall(d.name, "tester")
        var count = 0
        fun invoke(bars: Int, x: String) = registry.invoke(call.copy(requestedBars = bars), customContext(), ToolExecutor { _, _ ->
            count++
            mapOf("x" to x)
        })
        assertTrue(invoke(0, "abcd") is ToolResult.Success)
        assertEquals("RESOURCE_LIMIT_OUTPUT", (invoke(1, "ئئئ") as ToolResult.Failure).code)
        assertEquals("RESOURCE_LIMIT_OUTPUT", (invoke(1, "\n\n\n") as ToolResult.Failure).code)
        assertEquals("RESOURCE_LIMIT_BARS", (invoke(-1, "private") as ToolResult.Failure).code)
        assertEquals(3, count)
        assertEquals(4, registry.auditLog().size)
        assertFalse(registry.auditLog().toString().contains("private"))
    }

    @Test
    fun onlyReadOperationsUseTheBoundedRetryPolicy() {
        fun run(effect: String): Int {
            val d = descriptor("Read", 2000).copy(maxRetries = 2, idempotent = true, sideEffect = effect)
            val registry = AgentToolRegistry(listOf(d))
            var calls = 0
            val result = registry.invoke(AgentToolCall(d.name, "tester"), customContext(), ToolExecutor { _, _ ->
                calls++
                if (calls < 3) throw com.fot.core.p23.agent.ToolRetryableException("transient")
                mapOf("x" to "bounded")
            })
            if (effect == "NONE") {
                assertEquals(3, (result as ToolResult.Success).attempts)
                assertEquals(2L, registry.metrics().retried)
            } else assertFalse((result as ToolResult.Failure).retryable)
            return calls
        }
        assertEquals(3, run("NONE"))
        assertEquals(1, run("ARTIFACT"))
    }

    @Test
    fun timeoutDiscardsLateResultCancelsTokenAndBlocksMutation() {
        val cancellation = ToolCancellation()
        val mutatedAfterTimeout = AtomicBoolean(false)
        val registry = AgentToolRegistry(listOf(descriptor("SlowMutation", timeoutMs = 30)), maxConcurrency = 2, queueCapacity = 4)
        val executor = ToolExecutor { _, _ ->
            val scope = ToolExecutionScope.current()
            try {
                Thread.sleep(220)
            } catch (_: InterruptedException) {
                // Executor ignores interruption and tries a late mutation anyway.
            }
            if (scope?.authorizeMutation() == true) {
                scope.mutate { mutatedAfterTimeout.set(true) }
            }
            mapOf("status" to "OK", "late" to "true")
        }
        val started = System.nanoTime()
        val result = registry.invoke(
            AgentToolCall("SlowMutation", "tester", requestedAtMs = now),
            customContext(cancellation),
            executor,
        )
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
        assertTrue(result is ToolResult.Failure)
        assertEquals("TIMEOUT", (result as ToolResult.Failure).code)
        assertTrue("timeout should return promptly, was ${elapsedMs}ms", elapsedMs < 200)
        assertTrue("timeout must cancel cooperative token", cancellation.isCancelled)
        Thread.sleep(260)
        assertFalse("late executor must not mutate after timeout", mutatedAfterTimeout.get())
        val stats = registry.metrics()
        assertEquals(1, stats.timedOut)
        assertEquals(0, stats.succeeded)
        assertEquals(0, stats.active)
        registry.close()
    }

    @Test
    fun callerCancellationStopsWaitingAndDiscardsOutput() {
        val cancellation = ToolCancellation()
        val registry = AgentToolRegistry(listOf(descriptor("SlowRead", timeoutMs = 2_000)), maxConcurrency = 2, queueCapacity = 4)
        val started = CountDownLatch(1)
        val executor = ToolExecutor { _, _ ->
            started.countDown()
            Thread.sleep(400)
            mapOf("status" to "OK")
        }
        val caller = Thread {
            Thread.sleep(40)
            cancellation.cancel()
        }
        caller.start()
        val result = registry.invoke(
            AgentToolCall("SlowRead", "tester", requestedAtMs = now),
            customContext(cancellation),
            executor,
        )
        caller.join(1_000)
        assertTrue(result is ToolResult.Failure)
        assertEquals("CANCELLED", (result as ToolResult.Failure).code)
        assertEquals(1, registry.metrics().cancelled)
        assertEquals(0, registry.metrics().succeeded)
        registry.close()
    }

    @Test
    fun boundedExecutorSaturatesExplicitlyAndRecovers() {
        // 1 worker + 1 queue slot; third concurrent call must fail explicitly as SATURATED, never queue unbounded.
        val registry = AgentToolRegistry(listOf(descriptor("Blocking", timeoutMs = 1_500)), maxConcurrency = 1, queueCapacity = 1)
        val release = CountDownLatch(1)
        val entered = AtomicInteger(0)
        val executor = ToolExecutor { _, _ ->
            entered.incrementAndGet()
            release.await(1_000, TimeUnit.MILLISECONDS)
            mapOf("status" to "OK")
        }
        val results = java.util.Collections.synchronizedList(ArrayList<ToolResult>())
        val threads = (1..3).map { i ->
            Thread {
                results.add(
                    registry.invoke(
                        AgentToolCall("Blocking", "tester$i", requestedAtMs = now),
                        customContext(),
                        executor,
                    ),
                )
            }.also { it.start() }
        }
        // Wait until worker is busy and queue is full.
        val deadline = System.currentTimeMillis() + 1_000
        while (results.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        Thread.sleep(60)
        release.countDown()
        threads.forEach { it.join(2_000) }
        val codes = results.filterIsInstance<ToolResult.Failure>().map { it.code }
        assertTrue("expected at least one SATURATED failure, got $codes", codes.contains("SATURATED"))
        assertTrue(registry.metrics().saturated >= 1)
        assertTrue(registry.metrics().active == 0)
        // After load drops, executor recovers.
        val recovered = registry.invoke(
            AgentToolCall("Blocking", "after", requestedAtMs = now),
            customContext(),
            ToolExecutor { _, _ -> mapOf("status" to "OK") },
        )
        assertTrue(recovered is ToolResult.Success)
        registry.close()
    }

    @Test
    fun inputLimitCountsUtf8BytesOfCanonicalJsonAndRejectsBeforeExecution() {
        val executed = AtomicInteger(0)
        val executor = ToolExecutor { _, _ -> executed.incrementAndGet(); mapOf("status" to "OK") }
        fun call(name: String, limit: Int, input: Map<String, String>, maxLength: Int = 1_024): ToolResult {
            val registry = AgentToolRegistry(listOf(descriptor(name, timeoutMs = 500, maxInputBytes = limit, maxInputLength = maxLength)))
            return try {
                registry.invoke(AgentToolCall(name, "tester", input, requestedAtMs = now), customContext(), executor)
            } finally {
                registry.close()
            }
        }

        // Empty map serializes as {} = 2 bytes.
        assertTrue(call("EmptyAt", 2, emptyMap()) is ToolResult.Success)
        assertEquals("RESOURCE_LIMIT_INPUT", (call("EmptyOver", 1, emptyMap()) as ToolResult.Failure).code)

        // ASCII: {"x":"abc"} = 11 bytes.
        assertTrue(call("AsciiAt", 11, mapOf("x" to "abc")) is ToolResult.Success)
        assertEquals("RESOURCE_LIMIT_INPUT", (call("AsciiOver", 10, mapOf("x" to "abc")) as ToolResult.Failure).code)

        // Multi-byte UTF-8: é is 2 bytes; 20 chars -> JSON 8 + 40 = 48 bytes, but only 28 UTF-16 chars.
        val multibyte = "é".repeat(20)
        assertEquals(28, "{\"x\":\"$multibyte\"}".length)
        assertEquals("RESOURCE_LIMIT_INPUT", (call("MultiOverBytes", 40, mapOf("x" to multibyte)) as ToolResult.Failure).code)
        assertEquals("RESOURCE_LIMIT_INPUT", (call("MultiJustUnder", 47, mapOf("x" to multibyte)) as ToolResult.Failure).code)
        assertTrue(call("MultiExact", 48, mapOf("x" to multibyte)) is ToolResult.Success)

        // Emoji: each is 4 UTF-8 bytes (2 UTF-16 units); 10 emoji -> JSON 48 bytes, 28 UTF-16 chars.
        val emoji = "😀".repeat(10)
        assertEquals(28, "{\"x\":\"$emoji\"}".length)
        assertEquals("RESOURCE_LIMIT_INPUT", (call("EmojiOver", 47, mapOf("x" to emoji)) as ToolResult.Failure).code)
        assertTrue(call("EmojiExact", 48, mapOf("x" to emoji)) is ToolResult.Success)

        // JSON escaping: a"b\c (5 chars) serializes to 7 JSON bytes + 8 overhead = 15 bytes.
        val escaped = "a\"b\\c"
        assertEquals(5, escaped.length)
        assertEquals("RESOURCE_LIMIT_INPUT", (call("JsonOver", 14, mapOf("x" to escaped)) as ToolResult.Failure).code)
        assertTrue(call("JsonExact", 15, mapOf("x" to escaped)) is ToolResult.Success)

        // Oversized input is rejected before executor invocation.
        val before = executed.get()
        val oversized = call("OverBeforeExec", 16, mapOf("x" to "y".repeat(100)))
        assertTrue(oversized is ToolResult.Failure)
        assertEquals("RESOURCE_LIMIT_INPUT", (oversized as ToolResult.Failure).code)
        assertEquals("RESOURCE_LIMIT", oversized.category)
        assertEquals(before, executed.get())
    }

    @Test
    fun inputLimitDoesNotLeakSensitivePayloadInFailureOrAudit() {
        val secret = "SECRET_TOKEN_" + "z".repeat(120)
        val registry = AgentToolRegistry(listOf(descriptor("LeakCheck", timeoutMs = 500, maxInputBytes = 32, maxInputLength = 512)))
        val result = registry.invoke(
            AgentToolCall("LeakCheck", "tester", mapOf("x" to secret), requestedAtMs = now),
            customContext(),
            ToolExecutor { _, _ -> mapOf("status" to "OK") },
        )
        val audit = registry.auditLog()
        registry.close()
        assertTrue(result is ToolResult.Failure)
        val failure = result as ToolResult.Failure
        assertEquals("RESOURCE_LIMIT_INPUT", failure.code)
        assertFalse(failure.message.contains(secret))
        assertFalse(failure.message.contains("SECRET_TOKEN"))
        assertEquals(1, audit.size)
        assertEquals("RESOURCE_LIMIT_INPUT", audit.last().outcome)
        assertFalse(audit.toString().contains("SECRET_TOKEN"))
    }

    @Test
    fun malformedUnicodeInputIsHandledSafelyWithoutPayloadLeak() {
        val malformed = "x\uD800y"
        val registry = AgentToolRegistry(listOf(descriptor("MalformedUnicode", timeoutMs = 500, maxInputBytes = 64, maxInputLength = 64)))
        val result = registry.invoke(
            AgentToolCall("MalformedUnicode", "tester", mapOf("x" to malformed), requestedAtMs = now),
            customContext(),
            ToolExecutor { _, _ -> mapOf("status" to "OK") },
        )
        val audit = registry.auditLog()
        registry.close()
        assertTrue(result is ToolResult.Success || (result is ToolResult.Failure && result.code == "INVALID_INPUT"))
        assertEquals(1, audit.size)
        assertFalse(audit.toString().contains(malformed))
    }

    @Test
    fun interruptionIsSafeAndCancelledBeforeInvocationNeverExecutes() {
        val registry = AgentToolRegistry(listOf(descriptor("Fast", timeoutMs = 500)), maxConcurrency = 2, queueCapacity = 2)
        val cancellation = ToolCancellation()
        cancellation.cancel()
        val executed = AtomicBoolean(false)
        val preCancelled = registry.invoke(
            AgentToolCall("Fast", "tester", requestedAtMs = now),
            customContext(cancellation),
            ToolExecutor { _, _ -> executed.set(true); mapOf("status" to "OK") },
        )
        assertTrue(preCancelled is ToolResult.Failure)
        assertEquals("CANCELLED", (preCancelled as ToolResult.Failure).code)
        assertFalse(executed.get())
        registry.close()
    }
}
