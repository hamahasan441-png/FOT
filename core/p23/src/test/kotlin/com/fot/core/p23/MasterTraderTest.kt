package com.fot.core.p23

import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.orchestration.AutonomousOrchestrator
import com.fot.core.p23.agent.MasterTraderAction
import com.fot.core.p23.agent.MasterTraderOrchestrator
import com.fot.core.p23.agent.RunCardBuilder
import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.p23.marketdata.RoutedResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MasterTraderTest {
    private val now = 1_797_292_900_000L

    private fun facade(dir: File = File(System.getProperty("java.io.tmpdir"), "fot-p23-master-" + System.nanoTime())): P23Facade =
        P23Facade(filesDir = dir, nowMs = { now }, persist = false, syntheticSeries = { symbol, tf, limit ->
            P23TestFixtures.syntheticSeries(symbol = if (symbol == "EURUSD") "EURUSD" else "EURUSD", timeframe = tf, count = limit).candles
        })

    @Test
    fun full_cycle_records_verified_run_card_memory_and_keeps_confidence_dimensions_separate() {
        val series = P23TestFixtures.syntheticSeries(count = 260)
        val facade = facade()
        facade.toolBackend.currentSeries = { series }
        val orchestrator = AutonomousOrchestrator(clock = { now })
        val master = MasterTraderOrchestrator(facade, orchestrator, { now }, paperTradingEnabled = { true }, criticGateEnabled = false)

        val report = master.runCycle(series, "Does the base strategy show reproducible edge on synthetic EURUSD H1?")
        assertNotNull(report.hypothesisId)
        assertNotNull(report.experimentVerdict)
        assertEquals(DataQualityState.SYNTHETIC, report.dataQuality)
        assertEquals("NOT_CONFIGURED (deterministic FOT engines used)", report.runCard.modelIdentity)
        assertTrue(report.runCard.modelIdentity.contains("NOT_CONFIGURED"))
        assertTrue(RunCardBuilder.verify(report.runCard))
        assertEquals("COMPLETED", report.runCard.status)
        assertTrue(facade.runCards().any { it.cardHash == report.runCard.cardHash })
        assertTrue(facade.researchMemory().isNotEmpty())
        assertTrue(report.memoryOutcome.startsWith("INCONCLUSIVE_EXPERIMENT") || report.memoryOutcome.startsWith("REJECTED_HYPOTHESIS") || report.memoryOutcome.startsWith("NOT_RECORDED"))
        // Confidence dimensions are separate: no combined score, no calibrated probability, model confidence absent.
        assertNull(report.confidence.combinedScore)
        assertNull(report.confidence.modelConfidence)
        assertNull(report.confidence.estimatedProbability)
        assertTrue(report.confidence.modelConfidenceNote.contains("NOT CONFIGURED"))
        assertNotNull(report.confidence.dataQuality)
        assertEquals(report.risk.state, report.confidence.riskStatus)
        assertTrue(report.confidence.uncertaintyNotes.any { it.contains("NOT CONFIGURED") })
        assertTrue(report.toolsInvoked.any { it.startsWith("GetMarketSnapshot:OK") })
        assertTrue(report.toolsInvoked.any { it.startsWith("InspectRiskPolicy:OK") })
        // Risk Engine veto rule: an entry request is only possible when risk state is PASS.
        if (report.risk.state != RiskState.PASS) assertFalse(report.action == MasterTraderAction.REQUEST_SIMULATED_PAPER_ENTRY)
        assertTrue(report.simulatedOnly)
        assertTrue(report.newHypothesisSuggestions.isNotEmpty())
        assertTrue(facade.agentActivity().isNotEmpty())
        assertNotNull(master.latestReport)
    }

    @Test
    fun low_quality_data_causes_abstain_and_persisted_state_survives_restart() {
        val base = P23TestFixtures.syntheticSeries(count = 80)
        val broken = base.copy(candles = P23TestFixtures.withCandleGap(base.candles), isSynthetic = false, feedId = "historical-test-feed", feedLabel = "Test historical feed", dataWarnings = listOf("gap"))
        val dir = File(System.getProperty("java.io.tmpdir"), "fot-p23-master-persist-" + System.nanoTime())
        val facade = P23Facade(filesDir = dir, nowMs = { now }, persist = true, syntheticSeries = { _, tf, limit -> P23TestFixtures.syntheticSeries(timeframe = tf, count = limit).candles })
        facade.toolBackend.currentSeries = { broken }
        val orchestrator = AutonomousOrchestrator(clock = { now })
        val master = MasterTraderOrchestrator(facade, orchestrator, { now }, paperTradingEnabled = { true }, criticGateEnabled = false)
        val report = master.runCycle(broken)
        assertEquals(DataQualityState.GAP_DETECTED, report.dataQuality)
        assertEquals(MasterTraderAction.ABSTAIN, report.action)
        assertEquals("ABSTAINED", report.status)
        assertTrue(report.actionReason.contains("not usable"))
        assertTrue(report.risk.state != RiskState.PASS)
        assertEquals("INCOMPLETE", report.runCard.status)
        assertTrue(facade.recordRunCard(report.runCard))
        assertTrue(facade.runCards().isNotEmpty())

        // Persistence across restart (config, run cards, memory, warnings).
        facade.setPaperTradingEnabled(false)
        val restored = P23Facade(filesDir = dir, nowMs = { now }, persist = true, syntheticSeries = { _, tf, limit -> P23TestFixtures.syntheticSeries(timeframe = tf, count = limit).candles })
        assertFalse(restored.config.paperTradingEnabled)
        assertTrue(restored.runCards().any { it.cardHash == report.runCard.cardHash })
        assertTrue(restored.researchMemory().isNotEmpty())
    }

    @Test
    fun risk_veto_blocks_entry_even_when_paper_trading_enabled_and_user_can_disable_paper() {
        val series = P23TestFixtures.syntheticSeries(count = 260)
        val facade = facade()
        facade.toolBackend.currentSeries = { series }
        val orchestrator = AutonomousOrchestrator(clock = { now })
        val master = MasterTraderOrchestrator(facade, orchestrator, { now }, paperTradingEnabled = { true }, criticGateEnabled = false)
        // The final V4 gate requires an active fresh simulated paper session; an invalid bracket on that session is BLOCKED.
        facade.toolBackend.activePaperSummary = { P23TestFixtures.paperSessionSummary(series, now) }
        // Direct tool request with an invalid bracket must be denied by the deterministic Risk Engine.
        val denied = facade.invokeTool(
            com.fot.core.p23.agent.AgentToolCall(
                "RequestPaperEntry", "paper_trading_operator",
                mapOf("symbol" to "EURUSD", "direction" to "LONG", "entry" to "1.10", "stopLoss" to "1.11", "takeProfit" to "1.12"),
                requestedAtMs = now,
            ),
            com.fot.core.p23.agent.ToolExecutionContext(
                permissions = setOf(com.fot.core.p23.agent.ToolPermission.PAPER_REQUEST, com.fot.core.p23.agent.ToolPermission.RISK_READ, com.fot.core.p23.agent.ToolPermission.MARKET_DATA_READ),
                nowMs = now, dataSources = setOf("synthetic-demo"),
            ),
        )
        assertTrue(denied is com.fot.core.p23.agent.ToolResult.Success)
        val output = (denied as com.fot.core.p23.agent.ToolResult.Success).output
        assertEquals("DENIED_RISK_ENGINE", output["decision"])
        assertEquals("BLOCKED", output["riskState"])
        assertEquals("true", output["simulatedOnly"])

        facade.setPaperTradingEnabled(false)
        val report = master.runCycle(series)
        if (report.risk.state == RiskState.PASS) {
            assertEquals(MasterTraderAction.WAIT, report.action)
            assertTrue(report.actionReason.contains("disabled by user") || report.actionReason.contains("critic"))
        }
        assertFalse(report.action == MasterTraderAction.REQUEST_SIMULATED_PAPER_ENTRY)
    }

    @Test
    fun market_data_statuses_are_honest_and_external_providers_fail_explicitly() {
        val facade = facade()
        assertEquals("BLOCKED", facade.statusLabel("market.data.dukascopy"))
        assertEquals("NOT CONFIGURED", facade.statusLabel("market.data.bitfinex"))
        assertEquals("NOT TESTED", facade.statusLabel("jforex.live"))
        assertEquals("NOT CONFIGURED", facade.statusLabel("ai.openrouter"))
        assertEquals("IMPLEMENTED", facade.statusLabel("core.p23"))
        val synthetic = facade.fetchHistorical("EURUSD", com.fot.core.model.Timeframe.H1, 30, providerId = "synthetic-demo-fixture", explicitUserSelection = true)
        assertTrue(synthetic is RoutedResult.Success)
        assertEquals(DataQualityState.SYNTHETIC, (synthetic as RoutedResult.Success).value.qualityReport.quality)
        val duka = facade.fetchHistorical("EURUSD", com.fot.core.model.Timeframe.H1, 30, providerId = "dukascopy", explicitUserSelection = true)
        assertTrue(duka is RoutedResult.Failure)
        assertEquals("PROVIDER_BLOCKED", (duka as RoutedResult.Failure).code)
        val bfx = facade.fetchHistorical("BTCUSD", com.fot.core.model.Timeframe.H1, 30, providerId = "bitfinex", explicitUserSelection = true)
        assertTrue(bfx is RoutedResult.Failure)
        // Synthetic provider has no BTCUSD mapping? It does; but explicit bitfinex is selected and unconfigured.
        assertTrue(listOf("PROVIDER_NOT_CONFIGURED", "PROVIDER_UNKNOWN").contains((bfx as RoutedResult.Failure).code))
        // Cross-provider comparison never merges unconfigured providers.
        val cmp = facade.compareProviders("EURUSD", com.fot.core.model.Timeframe.H1, listOf("synthetic-demo-fixture", "dukascopy"))
        assertFalse(cmp.compatible)
        assertEquals(0, cmp.alignedTimestamps)
    }
}
