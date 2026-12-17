package com.fot.core.p23

import com.fot.core.p23.agent.AgentSkills
import com.fot.core.p23.agent.AgentToolCall
import com.fot.core.p23.agent.AgentToolRegistry
import com.fot.core.p23.agent.ToolCancellation
import com.fot.core.p23.agent.ToolDescriptor
import com.fot.core.p23.agent.ToolExecutionContext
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
import java.lang.reflect.Modifier
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Workstream D: caller, allowlist and failure-path audit of the tool registry. Production
 * defaults are least-privilege; raw executors and legacy opt-outs cannot bypass them.
 */
class ToolRegistryCallerSecurityTest {
    private val now = 1_797_292_900_000L
    private val paperPerms = setOf(ToolPermission.PAPER_REQUEST, ToolPermission.RISK_READ, ToolPermission.MARKET_DATA_READ)

    private fun descriptor(name: String, timeoutMs: Long = 1_000, sideEffect: String = "NONE", idempotent: Boolean? = null) = ToolDescriptor(
        name = name, description = "security audit test tool", requiredPermission = ToolPermission.PAPER_REQUEST,
        inputFields = listOf(ToolInputField("x", ToolInputType.STRING, maxLength = 64)),
        outputDescription = "x", validationRules = listOf("none"), timeoutMs = timeoutMs,
        resourceLimits = ToolResourceLimits(maxInputBytes = 128, maxBars = 10, maxRecords = 10),
        failureBehavior = "typed error", supportedDataSources = listOf("synthetic-demo"),
        sideEffect = sideEffect, idempotent = idempotent ?: (sideEffect == "NONE"), maxRetries = if (sideEffect == "NONE") 2 else 0,
    )

    @Test
    fun productionDefaultsAreLeastPrivilegeAndLegacyOptOutIsExplicitOnly() {
        assertTrue("allowlist enforcement must be the default", ToolExecutionContext(permissions = emptySet()).enforceAgentAllowlist)
        assertTrue(ToolExecutionContext(permissions = paperPerms).enforceAgentAllowlist)
        assertFalse(ToolExecutionContext(permissions = paperPerms, enforceAgentAllowlist = false).enforceAgentAllowlist)

        val executed = AtomicInteger(0)
        val registry = AgentToolRegistry()
        val executor = ToolExecutor { _, _ -> executed.incrementAndGet(); mapOf("status" to "OK") }
        val validInput = mapOf("symbol" to "EURUSD", "direction" to "LONG", "entry" to "1.085", "stopLoss" to "1.084", "takeProfit" to "1.0875")
        try {
            // Disallowed specialist with all permissions is rejected by allowlist (default context, no explicit flag).
            val disallowed = registry.invoke(
                AgentToolCall("RequestPaperEntry", "market_structure_researcher", validInput),
                ToolExecutionContext(permissions = paperPerms, nowMs = now),
                executor,
            )
            assertTrue(disallowed is ToolResult.Failure)
            assertEquals("TOOL_NOT_ALLOWED_FOR_SPECIALIST", (disallowed as ToolResult.Failure).code)
            assertEquals("AUTHORIZATION", disallowed.category)

            // Unknown agent/LLM identity is rejected.
            val unknown = registry.invoke(
                AgentToolCall("RequestPaperEntry", "llm_agent", validInput),
                ToolExecutionContext(permissions = paperPerms, nowMs = now),
                executor,
            )
            assertEquals("UNKNOWN_SPECIALIST", (unknown as ToolResult.Failure).code)

            // Authorized specialist without any granted permission is rejected even with an empty permission set.
            val noPermission = registry.invoke(
                AgentToolCall("RequestPaperEntry", "paper_trading_operator", validInput),
                ToolExecutionContext(permissions = emptySet(), nowMs = now),
                executor,
            )
            assertEquals("PERMISSION_DENIED", (noPermission as ToolResult.Failure).code)
            assertEquals("AUTHORIZATION", noPermission.category)

            // Empty tool allowlist for the registered specialist is rejected for this tool.
            val researchSkill = AgentSkills.byId("market_structure_researcher")!!
            assertFalse("market_structure_researcher" in researchSkill.toolNames.filter { it == "RequestPaperEntry" })
            val emptyAllowlist = registry.invoke(
                AgentToolCall("RequestPaperEntry", "market_structure_researcher", validInput),
                ToolExecutionContext(permissions = ToolPermission.entries.toSet(), nowMs = now),
                executor,
            )
            assertEquals("TOOL_NOT_ALLOWED_FOR_SPECIALIST", (emptyAllowlist as ToolResult.Failure).code)

            assertEquals("rejected calls must never reach the executor", 0, executed.get())
            val outcomes = registry.auditLog().map { it.outcome }
            assertEquals(listOf("TOOL_NOT_ALLOWED_FOR_SPECIALIST", "UNKNOWN_SPECIALIST", "PERMISSION_DENIED", "TOOL_NOT_ALLOWED_FOR_SPECIALIST"), outcomes)
            assertTrue(registry.auditLog().all { it.errorCategory == "AUTHORIZATION" })

            // Explicit test-only opt-out still works and only for the fixture-style call.
            val legacy = registry.invoke(
                AgentToolCall("RequestPaperEntry", "market_structure_researcher", validInput),
                ToolExecutionContext(permissions = paperPerms, nowMs = now, enforceAgentAllowlist = false),
                executor,
            )
            assertTrue(legacy is ToolResult.Success)
            assertEquals(1, executed.get())
        } finally {
            registry.close()
        }
    }

    @Test
    fun rawExecutorIsNotExposedOnFacadeAndOnlyInvokeToolIsPublic() {
        val facade = P23Facade(
            filesDir = java.io.File(System.getProperty("java.io.tmpdir"), "fot-caller-audit-" + System.nanoTime()),
            nowMs = { now }, persist = false,
        )
        assertTrue(P23Facade::class.java.methods.none { it.name == "getToolExecutor" || it.name == "executeRawTool" })
        assertTrue(P23Facade::class.java.fields.none { it.name == "toolExecutor" && Modifier.isPublic(it.modifiers) })
        val invokeMethods = P23Facade::class.java.methods.filter { it.name == "invokeTool" }
        assertEquals(1, invokeMethods.size)
        assertTrue(Modifier.isPublic(invokeMethods.single().modifiers))
        // The public registry is exposed for inspection/audit only; its executor is supplied per call and never the facade backend.
        assertTrue(facade.toolRegistry.descriptor("RequestPaperEntry")!!.sideEffect == "SIMULATED_PAPER_REQUEST")
        assertFalse(facade.toolRegistry.descriptor("RequestPaperEntry")!!.idempotent)
        assertEquals(0, facade.toolRegistry.descriptor("RequestPaperEntry")!!.maxRetries)
    }

    @Test
    fun auditOutcomesDistinguishRejectedFailedTimedOutCancelledAndSucceeded() {
        val registry = AgentToolRegistry(
            listOf(descriptor("OutcomeTool", timeoutMs = 40), descriptor("BlockTool", timeoutMs = 1_500), descriptor("RetryableTool", timeoutMs = 500)),
            maxConcurrency = 1, queueCapacity = 1,
        )
        fun baseContext(cancellation: ToolCancellation? = null) =
            ToolExecutionContext(paperPerms, nowMs = now, cancellation = cancellation, enforceAgentAllowlist = false, dataSources = setOf("synthetic-demo"))
        try {
            // Rejected (validation).
            val rejected = registry.invoke(
                AgentToolCall("OutcomeTool", "paper_trading_operator", mapOf("unknown" to "x"), requestedAtMs = now),
                baseContext(), ToolExecutor { _, _ -> mapOf("ok" to "1") },
            )
            assertEquals("INVALID_INPUT", (rejected as ToolResult.Failure).code); assertEquals("VALIDATION", rejected.category)

            // Failed (executor exception).
            val failed = registry.invoke(
                AgentToolCall("OutcomeTool", "paper_trading_operator", mapOf("x" to "1"), requestedAtMs = now),
                baseContext(), ToolExecutor { _, _ -> throw IllegalStateException("boom") },
            )
            assertEquals("TOOL_ERROR", (failed as ToolResult.Failure).code); assertEquals("TOOL", failed.category)

            // Timed out.
            val timedOut = registry.invoke(
                AgentToolCall("OutcomeTool", "paper_trading_operator", mapOf("x" to "1"), requestedAtMs = now),
                baseContext(), ToolExecutor { _, _ -> Thread.sleep(200); mapOf("ok" to "1") },
            )
            assertEquals("TIMEOUT", (timedOut as ToolResult.Failure).code); assertEquals("TIMEOUT", timedOut.category)

            // Cancelled before execution.
            val cancelled = registry.invoke(
                AgentToolCall("OutcomeTool", "paper_trading_operator", mapOf("x" to "1"), requestedAtMs = now),
                baseContext(ToolCancellation().apply { cancel() }), ToolExecutor { _, _ -> mapOf("ok" to "1") },
            )
            assertEquals("CANCELLED", (cancelled as ToolResult.Failure).code); assertEquals("CANCELLATION", cancelled.category)

            // Saturated: 1 worker busy, 1 queue slot full, third call rejected immediately.
            val release = CountDownLatch(1)
            val entered = CountDownLatch(1)
            val blockingExecutor = ToolExecutor { _, _ -> entered.countDown(); release.await(1_000, TimeUnit.MILLISECONDS); mapOf("ok" to "1") }
            val results = java.util.Collections.synchronizedList(ArrayList<ToolResult>())
            val worker1 = Thread { results.add(registry.invoke(AgentToolCall("BlockTool", "paper_trading_operator", mapOf("x" to "1"), requestedAtMs = now), baseContext(), blockingExecutor)) }.also { it.start() }
            assertTrue(entered.await(1_000, TimeUnit.MILLISECONDS))
            val worker2 = Thread { results.add(registry.invoke(AgentToolCall("BlockTool", "paper_trading_operator", mapOf("x" to "1"), requestedAtMs = now), baseContext(), blockingExecutor)) }.also { it.start() }
            // Wait until the second call is queued, then the third must be rejected as SATURATED.
            val deadline = System.currentTimeMillis() + 1_000
            while (registry.metrics().queued == 0 && System.currentTimeMillis() < deadline) Thread.sleep(5)
            val saturated = registry.invoke(
                AgentToolCall("BlockTool", "paper_trading_operator", mapOf("x" to "1"), requestedAtMs = now),
                baseContext(), blockingExecutor,
            )
            assertEquals("SATURATED", (saturated as ToolResult.Failure).code); assertEquals("SATURATION", saturated.category)
            release.countDown()
            worker1.join(2_000); worker2.join(2_000)

            // Success after load drops.
            val success = registry.invoke(
                AgentToolCall("OutcomeTool", "paper_trading_operator", mapOf("x" to "1"), requestedAtMs = now),
                baseContext(), ToolExecutor { _, _ -> mapOf("ok" to "1") },
            )
            assertTrue(success is ToolResult.Success)
            assertEquals("SUCCESS", registry.auditLog().last().outcome)

            val drainDeadline = System.currentTimeMillis() + 1_000
            while ((registry.metrics().active > 0 || registry.metrics().queued > 0) && System.currentTimeMillis() < drainDeadline) Thread.sleep(5)
            val metrics = registry.metrics()
            assertEquals(1, metrics.timedOut)
            assertEquals(1, metrics.cancelled)
            assertTrue(metrics.saturated >= 1)
            assertEquals(0, metrics.active)
            assertEquals(0, metrics.queued)
            val outcomes = registry.auditLog().map { it.outcome }.toSet()
            assertTrue(outcomes.containsAll(setOf("INVALID_INPUT", "TOOL_ERROR", "TIMEOUT", "CANCELLED", "SATURATED", "SUCCESS")))
        } finally {
            registry.close()
        }
    }

    @Test
    fun idempotentReadOnlyToolsMayRetryButSideEffectToolsNeverDo() {
        val registry = AgentToolRegistry(listOf(
            descriptor("ReadTool", timeoutMs = 500, sideEffect = "NONE", idempotent = true),
            descriptor("SideEffectTool", timeoutMs = 500, sideEffect = "SIMULATED_PAPER_REQUEST", idempotent = false),
        ))
        try {
            val readAttempts = AtomicInteger(0)
            val read = registry.invoke(
                AgentToolCall("ReadTool", "paper_trading_operator", mapOf("x" to "1"), requestedAtMs = now),
                ToolExecutionContext(paperPerms, nowMs = now, enforceAgentAllowlist = false, dataSources = setOf("synthetic-demo")),
                ToolExecutor { _, _ ->
                    if (readAttempts.incrementAndGet() == 1) throw com.fot.core.p23.agent.ToolRetryableException("transient read")
                    mapOf("ok" to "1")
                },
            )
            assertTrue(read is ToolResult.Success)
            assertEquals(2, readAttempts.get())
            assertEquals(2, (read as ToolResult.Success).attempts)

            val sideAttempts = AtomicInteger(0)
            val side = registry.invoke(
                AgentToolCall("SideEffectTool", "paper_trading_operator", mapOf("x" to "1"), requestedAtMs = now),
                ToolExecutionContext(paperPerms, nowMs = now, enforceAgentAllowlist = false, dataSources = setOf("synthetic-demo")),
                ToolExecutor { _, _ -> sideAttempts.incrementAndGet(); throw com.fot.core.p23.agent.ToolRetryableException("transient side effect") },
            )
            assertTrue(side is ToolResult.Failure)
            assertEquals(1, sideAttempts.get())
            assertEquals("TOOL_ERROR", (side as ToolResult.Failure).code)
            assertFalse(side.retryable)
        } finally {
            registry.close()
        }
    }
}
