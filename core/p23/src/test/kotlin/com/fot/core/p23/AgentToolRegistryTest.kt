package com.fot.core.p23

import com.fot.core.p23.agent.AgentSkill
import com.fot.core.p23.agent.AgentSkills
import com.fot.core.p23.agent.AgentToolCall
import com.fot.core.p23.agent.AgentToolCatalog
import com.fot.core.p23.agent.AgentToolRegistry
import com.fot.core.p23.agent.MemoryRecordResult
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.RunCardBuilder
import com.fot.core.p23.agent.RunCardInput
import com.fot.core.p23.agent.SkillRegistryValidator
import com.fot.core.p23.agent.ToolDescriptor
import com.fot.core.p23.agent.ToolExecutionContext
import com.fot.core.p23.agent.ToolExecutor
import com.fot.core.p23.agent.ToolPermission
import com.fot.core.p23.agent.ToolResourceLimits
import com.fot.core.p23.agent.ToolResult
import com.fot.core.p23.agent.ToolInputField
import com.fot.core.p23.agent.ToolInputType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AgentToolRegistryTest {
    private val now = 1_797_292_900_000L

    @Test
    fun catalog_has_24_typed_tools_nine_specialists_and_no_unrestricted_capability() {
        val tools = AgentToolCatalog.all
        assertEquals(24, tools.size)
        assertEquals(24, tools.map { it.name }.toSet().size)
        val expected = listOf(
            "GetMarketSnapshot", "GetHistoricalCandles", "GetMarketStructure", "GetAvailableIndicators", "CalculateIndicator",
            "InspectLiquidity", "InspectVolatility", "CompareTimeframes", "InspectSpread", "GetOrderBook", "RunBacktest",
            "RunVectorBTResearch", "RunWalkForward", "RunReplay", "EvaluateHypothesis", "InspectPaperPosition", "RequestPaperEntry",
            "RequestPaperExit", "RequestPaperCancellation", "InspectRiskPolicy", "CompareTemplates", "ProposeChartLayer",
            "ProposeTemplateDraft", "InspectLearningHistory",
        )
        assertEquals(expected.toSet(), tools.map { it.name }.toSet())
        assertTrue(tools.all { it.timeoutMs > 0 && it.resourceLimits.maxInputBytes > 0 && it.resourceLimits.maxBars > 0 && it.auditRequired })
        assertTrue(tools.all { it.failureBehavior.isNotBlank() && it.supportedDataSources.isNotEmpty() })
        assertTrue(tools.all { it.validationRules.isNotEmpty() || it.name == "GetAvailableIndicators" || it.name == "InspectRiskPolicy" })
        val forbidden = listOf("shell", "sql", "execute", "arbitrary", "readfile", "writefile")
        assertTrue(tools.none { t -> forbidden.any { t.name.lowercase().contains(it) } })
        assertEquals(9, AgentSkills.all.size)
        assertEquals(9, AgentSkills.all.map { it.id }.toSet().size)
        assertTrue(AgentSkills.all.all { it.responsibility.isNotBlank() && it.toolNames.isNotEmpty() && it.requiredEvidence.isNotEmpty() })
        assertTrue(SkillRegistryValidator.validate().isEmpty())
        // Paper requests are only available to the Paper Trading Operator.
        val paperRequestSkills = AgentSkills.all.filter { "RequestPaperEntry" in it.toolNames }.map { it.id }
        assertEquals(listOf("paper_trading_operator"), paperRequestSkills)
    }

    @Test
    fun registry_enforces_unknown_tool_permission_validation_limits_timeout_and_audit() {
        val registry = AgentToolRegistry()
        val allPerms = ToolPermission.entries.toSet()
        val okExecutor = ToolExecutor { call, _ -> mapOf("status" to "OK", "tool" to call.toolName) }

        val unknown = registry.invoke(AgentToolCall("RunShellCommand", "x"), ToolExecutionContext(allPerms, nowMs = now), okExecutor)
        assertTrue(unknown is ToolResult.Failure)
        assertEquals("UNKNOWN_TOOL", (unknown as ToolResult.Failure).code)

        val noPerm = registry.invoke(AgentToolCall("RequestPaperEntry", "market_structure_researcher"), ToolExecutionContext(setOf(ToolPermission.MARKET_DATA_READ), nowMs = now), okExecutor)
        assertTrue(noPerm is ToolResult.Failure)
        assertEquals("PERMISSION_DENIED", (noPerm as ToolResult.Failure).code)

        val missing = registry.invoke(AgentToolCall("GetMarketSnapshot", "quant_researcher", mapOf("symbol" to "EURUSD")), ToolExecutionContext(allPerms, nowMs = now), okExecutor)
        assertTrue(missing is ToolResult.Failure)
        assertEquals("INVALID_INPUT", (missing as ToolResult.Failure).code)
        assertTrue((missing as ToolResult.Failure).message.contains("timeframe"))

        val invalidValue = registry.invoke(AgentToolCall("GetMarketSnapshot", "q", mapOf("symbol" to "EURUSD", "timeframe" to "7H")), ToolExecutionContext(allPerms, nowMs = now), okExecutor)
        assertEquals("INVALID_INPUT", (invalidValue as ToolResult.Failure).code)

        val invalidNum = registry.invoke(AgentToolCall("GetHistoricalCandles", "q", mapOf("symbol" to "EURUSD", "timeframe" to "1H", "limit" to "999999")), ToolExecutionContext(allPerms, nowMs = now), okExecutor)
        assertEquals("INVALID_INPUT", (invalidNum as ToolResult.Failure).code)

        val tooManyBars = registry.invoke(AgentToolCall("GetHistoricalCandles", "q", mapOf("symbol" to "EURUSD", "timeframe" to "1H", "limit" to "100"), requestedBars = 6000), ToolExecutionContext(allPerms, nowMs = now), okExecutor)
        assertEquals("RESOURCE_LIMIT_BARS", (tooManyBars as ToolResult.Failure).code)

        val unknownField = registry.invoke(AgentToolCall("GetMarketSnapshot", "q", mapOf("symbol" to "EURUSD", "timeframe" to "1H", "shell" to "rm -rf /")), ToolExecutionContext(allPerms, nowMs = now), okExecutor)
        assertEquals("INVALID_INPUT", (unknownField as ToolResult.Failure).code)

        val ok = registry.invoke(
            AgentToolCall("GetMarketSnapshot", "data_quality_analyst", mapOf("symbol" to "EURUSD", "timeframe" to "1H"), requestedAtMs = now),
            ToolExecutionContext(setOf(ToolPermission.MARKET_DATA_READ), nowMs = now, dataSources = setOf("synthetic-demo")),
            okExecutor,
        )
        assertTrue(ok is ToolResult.Success)
        assertTrue((ok as ToolResult.Success).simulationOnly)
        assertTrue(registry.auditLog().isNotEmpty())
        assertEquals("SUCCESS", registry.auditLog().last().outcome)

        val badSource = registry.invoke(AgentToolCall("GetOrderBook", "q", mapOf("symbol" to "BTCUSD")), ToolExecutionContext(setOf(ToolPermission.MARKET_DATA_READ), nowMs = now, dataSources = setOf("dukascopy")), okExecutor)
        assertEquals("UNSUPPORTED_DATA_SOURCE", (badSource as ToolResult.Failure).code)

        // Timeout and exceptions fail closed with audit entries.
        val fastTimeout = ToolDescriptor(
            name = "SlowTestTool", description = "slow", requiredPermission = ToolPermission.MARKET_DATA_READ,
            inputFields = listOf(ToolInputField("x", ToolInputType.STRING)), outputDescription = "x", validationRules = listOf("none"),
            timeoutMs = 40, resourceLimits = ToolResourceLimits(), failureBehavior = "typed error", supportedDataSources = listOf("synthetic-demo"),
        )
        val tiny = AgentToolRegistry(listOf(fastTimeout))
        val taskStarted = CountDownLatch(1)
        val taskInterrupted = CountDownLatch(1)
        val startedAt = System.nanoTime()
        val timedOut = tiny.invoke(
            AgentToolCall("SlowTestTool", "a", mapOf("x" to "1")),
            ToolExecutionContext(setOf(ToolPermission.MARKET_DATA_READ), nowMs = now),
            ToolExecutor { _, _ ->
                taskStarted.countDown()
                try {
                    Thread.sleep(5_000)
                } catch (interrupted: InterruptedException) {
                    taskInterrupted.countDown()
                    throw interrupted
                }
                mapOf("ok" to "1")
            },
        )
        val callerDurationMs = (System.nanoTime() - startedAt) / 1_000_000L
        assertEquals("TIMEOUT", (timedOut as ToolResult.Failure).code)
        assertTrue("Tool must have started before the deadline", taskStarted.await(1, TimeUnit.SECONDS))
        assertTrue("Timed-out tool must receive interruption", taskInterrupted.await(1, TimeUnit.SECONDS))
        assertTrue("Caller must return close to the configured deadline", callerDurationMs < 1_000L)
        assertEquals("TIMEOUT", tiny.auditLog().first().outcome)
        assertTrue(tiny.auditLog().first().durationMs >= 20L)
        val failed = tiny.invoke(AgentToolCall("SlowTestTool", "a", mapOf("x" to "1")), ToolExecutionContext(setOf(ToolPermission.MARKET_DATA_READ), nowMs = now), ToolExecutor { _, _ -> throw IllegalStateException("boom") })
        assertEquals("TOOL_ERROR", (failed as ToolResult.Failure).code)
        assertEquals(2, tiny.auditLog().size)
    }

    private fun sampleCard(runId: String = "run-1", status: String = "COMPLETED") = RunCardBuilder.build(
        RunCardInput(
            runId = runId,
            researchQuestion = "Does a filter improve OOS expectancy?",
            datasetFingerprint = "dataset-fp-1",
            instrument = "EURUSD",
            timeframe = "1H",
            dataSourceIdentity = "synthetic-demo-fixture",
            strategyVersion = "research.base.trend_pullback@1.0.0",
            templateVersion = "builtin.quant_flow@v1",
            engineVersion = "fot-shared-execution-2.2.1",
            configurationHash = "config-hash-1",
            costsAndAssumptions = "synthetic costs",
            startedAtMs = now,
            finishedAtMs = now + 10,
            resultMetrics = mapOf("tradeCount" to "3"),
            reproducibilityInfo = "dataset=fp; config=hash",
            status = status,
            syntheticResearchOnly = true,
        ),
    )

    @Test
    fun run_cards_are_immutable_hashed_and_memory_separates_categories_with_fail_closed_verified_findings() {
        val card = sampleCard()
        assertTrue(RunCardBuilder.verify(card))
        assertEquals(card.cardHash, RunCardBuilder.verify(card.copy()).let { RunCardBuilder.build(
            RunCardInput(card.runId, card.researchQuestion, card.datasetFingerprint, card.instrument, card.timeframe, card.dataSourceIdentity, card.strategyVersion, card.templateVersion, card.engineVersion, card.modelIdentity, card.configurationHash, card.costsAndAssumptions, card.startedAtMs, card.finishedAtMs, card.resultMetrics, card.errors, card.warnings, card.reproducibilityInfo, card.status, card.syntheticResearchOnly),
        ).cardHash.let { if (it == card.cardHash) card.cardHash else it } })
        assertTrue(RunCardBuilder.verify(card))
        assertFalse(RunCardBuilder.verify(card.copy(resultMetrics = card.resultMetrics + ("tampered" to "1"))))

        val dir = File(System.getProperty("java.io.tmpdir"), "fot-p23-mem-" + System.nanoTime()).apply { mkdirs() }
        val store = ResearchMemoryStore(File(dir, "memory.json"), { now })
        // VERIFIED finding without stored run card is rejected.
        val noCard = store.record("missing-run", ResearchMemoryCategory.VERIFIED_FINDING, "Verified claim", listOf("evidence"), recordedAtMs = now)
        assertTrue(noCard is MemoryRecordResult.Rejected)
        assertEquals("VERIFIED_WITHOUT_RUN_CARD", (noCard as MemoryRecordResult.Rejected).code)

        assertTrue(store.recordRunCard(card))
        val noEvidence = store.record(card.runId, ResearchMemoryCategory.VERIFIED_FINDING, "Verified claim", emptyList(), recordedAtMs = now)
        assertEquals("VERIFIED_WITHOUT_EVIDENCE", (noEvidence as MemoryRecordResult.Rejected).code)
        val incomplete = sampleCard("run-incomplete", status = "INCOMPLETE")
        assertTrue(store.recordRunCard(incomplete))
        val nonCompleted = store.record(incomplete.runId, ResearchMemoryCategory.VERIFIED_FINDING, "claim", listOf("e"), recordedAtMs = now)
        assertEquals("VERIFIED_NON_COMPLETED_RUN", (nonCompleted as MemoryRecordResult.Rejected).code)

        val verified = store.record(card.runId, ResearchMemoryCategory.VERIFIED_FINDING, "OOS evidence met criteria", listOf("exp://x", "runcard:${card.cardHash}"), listOf("synthetic limits"), "uncertainty separate", now)
        assertTrue(verified is MemoryRecordResult.Recorded)
        val rejected = store.record(card.runId, ResearchMemoryCategory.REJECTED_HYPOTHESIS, "Hypothesis rejected", listOf("exp://x"), recordedAtMs = now)
        assertTrue(rejected is MemoryRecordResult.Recorded)
        val inconclusive = store.record(card.runId, ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT, "Inconclusive", emptyList(), recordedAtMs = now)
        assertTrue(inconclusive is MemoryRecordResult.Recorded)
        val untested = store.record(card.runId, ResearchMemoryCategory.UNTESTED_ASSUMPTION, "Assumption", emptyList(), recordedAtMs = now)
        assertTrue(untested is MemoryRecordResult.Recorded)
        assertEquals(1, store.counts()[ResearchMemoryCategory.VERIFIED_FINDING])
        assertEquals(1, store.counts()[ResearchMemoryCategory.REJECTED_HYPOTHESIS])
        assertEquals(1, store.counts()[ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT])
        assertEquals(1, store.counts()[ResearchMemoryCategory.UNTESTED_ASSUMPTION])
        assertTrue(store.byCategory(ResearchMemoryCategory.REJECTED_HYPOTHESIS).single().statement.contains("rejected"))

        // Corrupt card is rejected by hash verification.
        assertFalse(store.recordRunCard(card.copy(resultMetrics = mapOf("x" to "y"))))

        // Persistence across restart.
        val restored = ResearchMemoryStore(File(dir, "memory.json"), { now })
        assertEquals(2, restored.cards().size)
        assertEquals(4, restored.all().size)
        assertEquals(card.cardHash, restored.cards().first().cardHash)
    }
}
