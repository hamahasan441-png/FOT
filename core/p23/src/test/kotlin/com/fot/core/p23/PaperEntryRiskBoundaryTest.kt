package com.fot.core.p23

import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.orchestration.AutonomousOrchestrator
import com.fot.core.autonomous.paper.PaperSessionSummary
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.AgentToolCall
import com.fot.core.p23.agent.ToolCancellation
import com.fot.core.p23.agent.ToolExecutionContext
import com.fot.core.p23.agent.ToolExecutor
import com.fot.core.p23.agent.ToolPermission
import com.fot.core.p23.agent.ToolResult
import com.fot.core.p23.risk.RiskContext
import com.fot.core.p23.risk.SimulationRiskContextModel
import com.fot.core.p23.v4.V4RiskContextResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Workstream A: the RequestPaperEntry executor boundary enforces the authoritative deterministic
 * V4 risk snapshot and records no accepted simulated intent on any rejection.
 */
class PaperEntryRiskBoundaryTest {
    private val paperPerms = setOf(ToolPermission.PAPER_REQUEST, ToolPermission.RISK_READ, ToolPermission.MARKET_DATA_READ)
    private val baseSeries: MarketSeries = P23TestFixtures.syntheticSeries(timeframe = Timeframe.M1, count = 120)
    private val closedAt: Long = baseSeries.candles.last().openTimeEpochMs + baseSeries.timeframe.minutes * 60_000L
    private val baseNow: Long = closedAt + 1_000L
    private val maxAccountAgeMs: Long = 3L * 60_000L
    private val baseSummary: PaperSessionSummary by lazy { P23TestFixtures.paperSessionSummary(baseSeries, baseNow) }

    private class Harness(
        val facade: P23Facade,
        val clock: AtomicLong,
        val summaryRef: AtomicReference<PaperSessionSummary?>,
        val seriesRef: AtomicReference<MarketSeries?>,
    )

    private fun harness(
        now: Long = baseNow,
        summary: PaperSessionSummary? = baseSummary,
        withSession: Boolean = true,
        series: MarketSeries? = baseSeries,
    ): Harness {
        val clock = AtomicLong(now)
        val summaryRef = AtomicReference(if (withSession) summary else null)
        val seriesRef = AtomicReference(series)
        val facade = P23Facade(
            filesDir = File(System.getProperty("java.io.tmpdir"), "fot-paper-gate-" + System.nanoTime()),
            nowMs = { clock.get() },
            persist = false,
            syntheticSeries = { _, tf, limit -> P23TestFixtures.syntheticSeries(timeframe = tf, count = limit).candles },
        )
        facade.toolBackend.currentSeries = { seriesRef.get() }
        facade.toolBackend.activePaperSummary = { summaryRef.get() }
        return Harness(facade, clock, summaryRef, seriesRef)
    }

    private fun entry(
        h: Harness,
        symbol: String = "EURUSD",
        direction: String = "LONG",
        entry: String = "1.08500",
        stopLoss: String? = "1.08400",
        takeProfit: String? = "1.08750",
        quantity: String? = "1000",
        agentId: String = "paper_trading_operator",
        permissions: Set<ToolPermission> = paperPerms,
        extra: Map<String, String> = emptyMap(),
        cancellation: ToolCancellation? = null,
    ): ToolResult {
        val input = buildMap {
            put("symbol", symbol)
            put("direction", direction)
            put("entry", entry)
            if (stopLoss != null) put("stopLoss", stopLoss)
            if (takeProfit != null) put("takeProfit", takeProfit)
            if (quantity != null) put("quantity", quantity)
            putAll(extra)
        }
        return h.facade.invokeTool(
            AgentToolCall("RequestPaperEntry", agentId, input, requestedAtMs = h.clock.get()),
            ToolExecutionContext(
                permissions = permissions,
                nowMs = h.clock.get(),
                dataSources = setOf("synthetic-demo"),
                cancellation = cancellation,
            ),
        )
    }

    private fun output(result: ToolResult): Map<String, String> {
        assertTrue("expected registry success carrying a decision map, was $result", result is ToolResult.Success)
        return (result as ToolResult.Success).output
    }

    private fun assertDenied(result: ToolResult, expectedRiskState: String): Map<String, String> {
        val out = output(result)
        assertEquals("DENIED_RISK_ENGINE", out["decision"])
        assertEquals(expectedRiskState, out["riskState"])
        assertEquals("true", out["simulatedOnly"])
        return out
    }

    private fun stateFingerprint(h: Harness): String = listOf(
        h.facade.acceptedPaperEntryAudits().size.toString(),
        h.facade.toolBackend.drawings?.own()?.size.toString(),
        h.facade.toolBackend.templateDrafts?.open()?.size.toString(),
        h.facade.runCards().size.toString(),
        h.facade.researchMemory().size.toString(),
        h.facade.verifyMemoryIntegrity().size.toString(),
        h.facade.toolBackend.paperPositionSummary(),
    ).joinToString("|")

    private fun baseContext(now: Long = baseNow): RiskContext =
        V4RiskContextResolver.fromPaperSummary("EURUSD", baseSeries, baseSummary, now)!!

    // 1. PASS on a valid fresh simulated paper session allows only a simulated entry.
    @Test
    fun freshSimulatedSessionPassesAtFinalGateAndRecordsOneSimulatedIntent() {
        val h = harness()
        val result = entry(h)
        val out = output(result)
        assertEquals("SIMULATED_PAPER_REQUEST_ACCEPTED", out["decision"])
        assertEquals("PASS", out["riskState"])
        assertEquals("true", out["simulatedOnly"])
        assertEquals("true", out["riskAuditSnapshotBound"])
        assertNotNull(out["riskAuditId"])
        assertFalse(out["riskAuditFingerprint"].isNullOrBlank())
        assertEquals("fot-risk-engine-2.2.2", out["riskAuditPolicyVersion"])
        assertEquals(baseNow.toString(), out["riskAuditEvaluatedAtMs"])
        assertTrue(out["note"]!!.contains("No real-money or broker order"))
        val success = result as ToolResult.Success
        assertTrue(success.simulationOnly)
        assertEquals("SIMULATED_PAPER_REQUEST", success.sideEffect)
        assertEquals(1, h.facade.acceptedPaperEntryAudits().size)
        val audit = h.facade.acceptedPaperEntryAudits().single()
        assertEquals("PASS", audit.finalState.name)
        assertTrue(audit.snapshotBound)
        assertTrue(audit.verifyPrecedence())
        assertEquals(baseNow, audit.evaluatedAtMs)
        assertFalse(audit.requestFingerprint.isBlank())
    }

    // 2. BLOCKED risk prevents all side effects.
    @Test
    fun blockedRiskPreventsAllSideEffects() {
        val h = harness()
        val before = stateFingerprint(h)
        val blocked = entry(h, stopLoss = "1.08600") // LONG stop above entry -> deterministic BLOCKED bracket
        assertDenied(blocked, "BLOCKED")
        assertEquals(before, stateFingerprint(h))
        assertTrue(h.facade.acceptedPaperEntryAudits().isEmpty())
    }

    // 3. UNKNOWN risk prevents all side effects.
    @Test
    fun unknownRiskPreventsAllSideEffects() {
        val h = harness(withSession = false)
        val before = stateFingerprint(h)
        val denied = assertDenied(entry(h), "UNKNOWN")
        assertTrue(denied["missingEvidence"]!!.contains("account"))
        assertEquals(before, stateFingerprint(h))
        assertTrue(h.facade.acceptedPaperEntryAudits().isEmpty())
    }

    // 4. WARNING follows the explicit policy: never silently treated as PASS.
    @Test
    fun warningStateIsNeverTreatedAsPass() {
        val h = harness()
        val warningCtx = baseContext().let { ctx -> ctx.copy(account = ctx.account!!.copy(currentDrawdownPct = 8.5)) }
        h.facade.toolBackend.v4RiskContextProvider = { _, _, _, _ -> warningCtx }
        val before = stateFingerprint(h)
        val denied = assertDenied(entry(h), "WARNING")
        assertEquals("true", denied["riskAuditSnapshotBound"])
        assertEquals(before, stateFingerprint(h))
        assertTrue(h.facade.acceptedPaperEntryAudits().isEmpty())
    }

    // 5. No active paper session -> fail closed (and a mismatched-symbol session is not used).
    @Test
    fun noActiveOrMismatchedPaperSessionFailsClosed() {
        val none = harness(withSession = false)
        assertDenied(entry(none), "UNKNOWN")
        assertTrue(none.facade.acceptedPaperEntryAudits().isEmpty())

        val wrongSymbolSession = harness(summary = baseSummary.copy(symbol = "XAUUSD"))
        val denied = assertDenied(entry(wrongSymbolSession), "UNKNOWN")
        assertTrue(denied["missingEvidence"]!!.contains("account"))
        assertTrue(wrongSymbolSession.facade.acceptedPaperEntryAudits().isEmpty())
    }

    // 6. Stale account summary -> fail closed.
    @Test
    fun staleAccountSummaryFailsClosed() {
        val h = harness()
        h.summaryRef.set(baseSummary.copy(asOfMs = baseNow - maxAccountAgeMs - 1L))
        val denied = assertDenied(entry(h), "UNKNOWN")
        assertTrue(denied["missingEvidence"]!!.contains("account.freshness.stale"))
        assertTrue(h.facade.acceptedPaperEntryAudits().isEmpty())
    }

    // 7. Stale market series -> fail closed.
    @Test
    fun staleMarketSeriesFailsClosed() {
        val staleNow = closedAt + 180_001L
        val h = harness(now = staleNow, summary = baseSummary.copy(asOfMs = staleNow))
        val denied = assertDenied(entry(h), "UNKNOWN")
        assertTrue(denied["missingEvidence"]!!.contains("freshnessWindow.stale"))
        assertTrue(h.facade.acceptedPaperEntryAudits().isEmpty())
    }

    // 8. Future timestamp / excessive clock skew -> fail closed.
    @Test
    fun futureTimestampsAndClockSkewFailClosed() {
        val futureMarketNow = closedAt - 5_001L
        val market = harness(now = futureMarketNow, summary = baseSummary.copy(asOfMs = futureMarketNow))
        val marketDenied = assertDenied(entry(market), "UNKNOWN")
        assertTrue(marketDenied["missingEvidence"]!!.contains("freshnessWindow.invalidOrder"))
        assertTrue(market.facade.acceptedPaperEntryAudits().isEmpty())

        val account = harness()
        account.summaryRef.set(baseSummary.copy(asOfMs = baseNow + 5_001L))
        val accountDenied = assertDenied(entry(account), "UNKNOWN")
        assertTrue(accountDenied["missingEvidence"]!!.contains("account.freshness.futureTimestamp"))
        assertTrue(account.facade.acceptedPaperEntryAudits().isEmpty())
    }

    // 9. Missing instrument / tick metadata or missing provider context -> fail closed.
    @Test
    fun missingInstrumentMetadataFailsClosed() {
        val noInstrument = harness()
        val base = baseContext()
        noInstrument.facade.toolBackend.v4RiskContextProvider = { _, _, _, _ -> base.copy(instrument = null) }
        assertDenied(entry(noInstrument), "UNKNOWN").let { assertTrue(it["missingEvidence"]!!.contains("instrument")) }

        val noTick = harness()
        noTick.facade.toolBackend.v4RiskContextProvider = { _, _, _, _ -> base.copy(instrument = base.instrument!!.copy(tickSize = null)) }
        assertDenied(entry(noTick), "UNKNOWN").let { assertTrue(it["missingEvidence"]!!.contains("instrument.tickSize")) }

        val nullContext = harness()
        nullContext.facade.toolBackend.v4RiskContextProvider = { _, _, _, _ -> null }
        assertDenied(entry(nullContext), "UNKNOWN").let { assertTrue(it["missingEvidence"]!!.contains("riskContext")) }
        assertTrue(noInstrument.facade.acceptedPaperEntryAudits().isEmpty())
        assertTrue(noTick.facade.acceptedPaperEntryAudits().isEmpty())
        assertTrue(nullContext.facade.acceptedPaperEntryAudits().isEmpty())
    }

    // 10. Wrong symbol / missing series identity -> fail closed.
    @Test
    fun wrongSymbolOrMissingSeriesIdentityFailsClosed() {
        val wrongSymbol = harness()
        val denied = assertDenied(entry(wrongSymbol, symbol = "XAUUSD"), "UNKNOWN")
        assertTrue(denied["missingEvidence"]!!.contains("riskContext"))
        assertTrue(wrongSymbol.facade.acceptedPaperEntryAudits().isEmpty())

        val noSeries = harness()
        noSeries.seriesRef.set(null)
        val noSeriesDenied = assertDenied(entry(noSeries), "UNKNOWN")
        assertTrue(noSeriesDenied["missingEvidence"]!!.contains("riskContext"))
        assertTrue(noSeries.facade.acceptedPaperEntryAudits().isEmpty())
    }

    // 11. Invalid direction, entry, stop, target or quantity -> no mutation.
    @Test
    fun invalidDirectionBracketAndQuantityCreateNoMutation() {
        val h = harness()
        val before = stateFingerprint(h)
        val registryRejections = listOf(
            entry(h, direction = "SIDEWAYS"),
            entry(h, entry = "not-a-number"),
            entry(h, entry = "-1"),
            entry(h, stopLoss = "0"),
            entry(h, takeProfit = "abc"),
            entry(h, quantity = "0"),
            entry(h, quantity = "-1000"),
            entry(h, quantity = "abc"),
            entry(h, takeProfit = null),
        )
        registryRejections.forEach { result ->
            assertTrue("expected registry failure, was $result", result is ToolResult.Failure)
            assertEquals("INVALID_INPUT", (result as ToolResult.Failure).code)
        }
        // Misaligned quantity reaches deterministic request contract validation and is BLOCKED.
        assertDenied(entry(h, quantity = "1000.12345"), "BLOCKED")
        // Invalid stop/target direction for LONG is BLOCKED by the Risk Engine.
        assertDenied(entry(h, stopLoss = "1.08600"), "BLOCKED")
        assertDenied(entry(h, takeProfit = "1.08450"), "BLOCKED")
        assertEquals(before, stateFingerprint(h))
        assertTrue(h.facade.acceptedPaperEntryAudits().isEmpty())
    }

    // 12. Direct RequestPaperEntry invocation cannot bypass the V4 final gate or use the legacy provider.
    @Test
    fun directInvocationCannotBypassFinalV4Gate() {
        val h = harness(withSession = false)
        h.facade.toolBackend.riskContextProvider = { symbol, series, at ->
            SimulationRiskContextModel.contextFor(symbol, series, at) // legacy flat-account provider would PASS
        }
        val legacyWouldPass = h.facade.evaluatePaperRisk("EURUSD", Direction.LONG, 1.085, 1.084, 1.0875, 1000.0, baseSeries, baseNow)
        assertEquals(RiskState.PASS, legacyWouldPass.risk.state)
        val denied = assertDenied(entry(h), "UNKNOWN")
        assertTrue(denied["missingEvidence"]!!.contains("account"))
        assertTrue(h.facade.acceptedPaperEntryAudits().isEmpty())

        // Even a passing custom V4 context cannot pass when no active series identity exists.
        val noSeries = harness()
        noSeries.seriesRef.set(null)
        noSeries.facade.toolBackend.v4RiskContextProvider = { _, _, _, _ -> baseContext() }
        assertDenied(entry(noSeries), "UNKNOWN")
        assertTrue(noSeries.facade.acceptedPaperEntryAudits().isEmpty())
    }

    // 13. Coordinator/earlier PASS followed by changed account/session state before execution is rejected.
    @Test
    fun earlierPassFollowedByChangedStateIsRejectedAtFinalRevalidation() {
        val h = harness()
        val earlier = h.facade.evaluateV4PaperRisk(
            "EURUSD", Direction.LONG, 1.085, 1.084, 1.0875, 1000.0, series = baseSeries, atMs = baseNow,
        )
        assertEquals(RiskState.PASS, earlier.risk.state)
        // Account state changes after the earlier PASS: session becomes stale.
        h.summaryRef.set(baseSummary.copy(asOfMs = baseNow - maxAccountAgeMs - 1L))
        val deniedStale = assertDenied(entry(h), "UNKNOWN")
        assertTrue(deniedStale["missingEvidence"]!!.contains("account.freshness.stale"))
        assertTrue(h.facade.acceptedPaperEntryAudits().isEmpty())
        // Session disappears entirely.
        h.summaryRef.set(null)
        assertDenied(entry(h), "UNKNOWN")
        assertTrue(h.facade.acceptedPaperEntryAudits().isEmpty())
        // Restore session but market data becomes stale before execution.
        h.summaryRef.set(baseSummary)
        h.clock.set(closedAt + 180_001L)
        h.summaryRef.set(baseSummary.copy(asOfMs = h.clock.get()))
        val deniedMarket = assertDenied(entry(h), "UNKNOWN")
        assertTrue(deniedMarket["missingEvidence"]!!.contains("freshnessWindow.stale"))
        assertTrue(h.facade.acceptedPaperEntryAudits().isEmpty())
    }

    // 14. AI/agent recommendation or unknown fields cannot override deterministic rejection.
    @Test
    fun aiRecommendationOrNonOperatorCannotOverrideDeterministicRisk() {
        val h = harness()
        val before = stateFingerprint(h)
        val wrongAgent = entry(h, agentId = "market_structure_researcher")
        assertTrue(wrongAgent is ToolResult.Failure)
        assertEquals("TOOL_NOT_ALLOWED_FOR_SPECIALIST", (wrongAgent as ToolResult.Failure).code)
        val unknownAgent = entry(h, agentId = "llm_override_agent")
        assertEquals("UNKNOWN_SPECIALIST", (unknownAgent as ToolResult.Failure).code)
        val injectedField = entry(h, extra = mapOf("aiConfidence" to "0.99", "overrideRisk" to "true"))
        assertEquals("INVALID_INPUT", (injectedField as ToolResult.Failure).code)
        assertTrue((injectedField as ToolResult.Failure).message.contains("Unknown input field"))
        // Even the authorized operator with a conflicting AI-style override field is rejected by schema.
        val operatorInjected = entry(h, extra = mapOf("recommendation" to "ENTER_NOW"))
        assertEquals("INVALID_INPUT", (operatorInjected as ToolResult.Failure).code)
        // Deterministic veto still holds for the authorized operator.
        val vetoed = entry(h, direction = "SHORT", stopLoss = "1.08400", takeProfit = "1.08750")
        assertDenied(vetoed, "BLOCKED")
        assertEquals(before, stateFingerprint(h))
        assertTrue(h.facade.acceptedPaperEntryAudits().isEmpty())
    }

    // 15. Rejected entries leave ledger/proposals/persistence/audit state unchanged.
    @Test
    fun rejectedEntryLeavesObservableStateUnchanged() {
        val h = harness()
        val drawn = arrayListOf(com.fot.core.charts.drawing.DrawingObject("ai_1", com.fot.core.charts.drawing.DrawingTool.HORIZONTAL_LINE, listOf(com.fot.core.charts.drawing.DrawingAnchor(0, 1.0))))
        h.facade.toolBackend.drawings = object : com.fot.core.p23.agent.ChartDrawings {
            override fun add(drawing: com.fot.core.charts.drawing.DrawingObject) = drawn.add(drawing)
            override fun remove(id: String) = drawn.removeAll { it.id == id }
            override fun own() = drawn
        }
        val drafts = arrayListOf(com.fot.core.autonomous.template.TemplateIntelligenceEngine.generateDraftTemplates(baseNow, 1).single())
        h.facade.toolBackend.templateDrafts = object : com.fot.core.p23.agent.TemplateDrafts {
            override fun base(id: String?) = null
            override fun open() = drafts
            override fun store(draft: com.fot.core.autonomous.template.AiTemplateDraft) = com.fot.core.charts.template.TemplateOutcome.Ok(draft.also { drafts.add(it) })
        }
        val before = stateFingerprint(h)
        val auditCountBefore = h.facade.toolRegistry.auditLog().size
        assertDenied(entry(h, stopLoss = "1.08600"), "BLOCKED")
        assertDenied(entry(h, quantity = "1000.12345"), "BLOCKED")
        h.summaryRef.set(baseSummary.copy(asOfMs = baseNow - maxAccountAgeMs - 1L))
        assertDenied(entry(h), "UNKNOWN")
        h.summaryRef.set(baseSummary)
        h.clock.set(closedAt + 180_001L)
        h.summaryRef.set(baseSummary.copy(asOfMs = h.clock.get()))
        assertDenied(entry(h), "UNKNOWN")
        assertEquals(before, stateFingerprint(h))
        assertTrue(h.facade.acceptedPaperEntryAudits().isEmpty())
        assertEquals(auditCountBefore + 4, h.facade.toolRegistry.auditLog().size)
    }

    // 16. Accepted entry records exactly one simulated intent; no automatic retry for the side-effect tool.
    @Test
    fun acceptedEntryCreatesExactlyOneIntentPerCallAndNeverAutoRetries() {
        val h = harness()
        val first = output(entry(h))
        assertEquals("SIMULATED_PAPER_REQUEST_ACCEPTED", first["decision"])
        assertEquals(1, h.facade.acceptedPaperEntryAudits().size)
        assertEquals(1, h.facade.acceptedPaperEntryAudits().map { it.evaluationId + it.contextFingerprint + it.requestFingerprint }.distinct().size)

        // A second explicit request is a second request (no silent merge), still one record per call.
        assertEquals("SIMULATED_PAPER_REQUEST_ACCEPTED", output(entry(h))["decision"])
        assertEquals(2, h.facade.acceptedPaperEntryAudits().size)

        // Concurrent accepted requests create one record per request and never extra duplicates.
        val start = CountDownLatch(1)
        val done = CountDownLatch(2)
        val outcomes = java.util.Collections.synchronizedList(ArrayList<Map<String, String>>())
        val threads = (1..2).map {
            Thread {
                start.await(2, TimeUnit.SECONDS)
                outcomes.add(output(entry(h)))
                done.countDown()
            }.also { it.start() }
        }
        start.countDown()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        threads.forEach { it.join(2_000) }
        assertEquals(2, outcomes.size)
        assertTrue(outcomes.all { it["decision"] == "SIMULATED_PAPER_REQUEST_ACCEPTED" })
        assertEquals(4, h.facade.acceptedPaperEntryAudits().size)

        // The side-effect tool is non-idempotent with zero registry retries; retryable errors are not retried.
        val descriptor = com.fot.core.p23.agent.AgentToolCatalog.all.first { it.name == "RequestPaperEntry" }
        assertFalse(descriptor.idempotent)
        assertEquals(0, descriptor.maxRetries)
        assertEquals("SIMULATED_PAPER_REQUEST", descriptor.sideEffect)
        val attempts = AtomicInteger(0)
        val registry = com.fot.core.p23.agent.AgentToolRegistry(listOf(descriptor))
        val result = registry.invoke(
            AgentToolCall(
                "RequestPaperEntry", "paper_trading_operator",
                mapOf("symbol" to "EURUSD", "direction" to "LONG", "entry" to "1.085", "stopLoss" to "1.084", "takeProfit" to "1.0875"),
                requestedAtMs = baseNow,
            ),
            ToolExecutionContext(paperPerms, nowMs = baseNow, dataSources = setOf("synthetic-demo")),
            ToolExecutor { _, _ -> attempts.incrementAndGet(); throw com.fot.core.p23.agent.ToolRetryableException("transient") },
        )
        registry.close()
        assertEquals(1, attempts.get())
        assertTrue(result is ToolResult.Failure)
        assertEquals("TOOL_ERROR", (result as ToolResult.Failure).code)
    }

    // 17. Pre-cancelled or cancelled-during-execution paper entry never records an accepted intent.
    @Test
    fun cancelledPaperEntryNeverRecordsAcceptedIntent() {
        val h = harness()
        val preCancelled = ToolCancellation().apply { cancel() }
        val pre = entry(h, cancellation = preCancelled)
        assertTrue(pre is ToolResult.Failure)
        assertEquals("CANCELLED", (pre as ToolResult.Failure).code)
        assertTrue(h.facade.acceptedPaperEntryAudits().isEmpty())

        val cancellation = ToolCancellation()
        val fresh = baseContext()
        h.facade.toolBackend.v4RiskContextProvider = { _, _, _, _ ->
            cancellation.cancel() // simulation of cancellation before the final commit/return
            fresh
        }
        val late = entry(h, cancellation = cancellation)
        assertTrue("cancelled executor output must be discarded, was $late", late is ToolResult.Failure)
        assertEquals("CANCELLED", (late as ToolResult.Failure).code)
        assertTrue(h.facade.acceptedPaperEntryAudits().isEmpty())
    }
}
