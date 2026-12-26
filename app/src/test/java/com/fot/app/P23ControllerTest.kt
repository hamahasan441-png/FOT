package com.fot.app

import com.fot.core.autonomous.ai.RiskState
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.AgentToolCall
import com.fot.core.p23.agent.MasterTraderAction
import com.fot.core.p23.agent.RunCardBuilder
import com.fot.core.p23.agent.ToolExecutionContext
import com.fot.core.p23.agent.ToolPermission
import com.fot.core.p23.agent.ToolResult
import com.fot.core.p23.common.IntegrationStatus
import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.p23.marketdata.RoutedResult
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class P23ControllerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun pair(dir: File = temp.newFolder(), persist: Boolean = true): Pair<TerminalController, AutonomousController> {
        val terminal = TerminalController(filesDir = dir, persist = persist)
        return terminal to AutonomousController(filesDir = dir, terminal = terminal, persist = persist)
    }

    @Test
    fun tenDestinationsIncludeResearchDataAndStatusesAreHonest() {
        val (_, c) = pair(persist = false)
        c.selectDestination(QuantDestination.RESEARCH_DATA)
        assertEquals(QuantDestination.RESEARCH_DATA, c.destination)
        val facade = c.p23Facade
        assertEquals(IntegrationStatus.IMPLEMENTED, facade.status("core.p23")!!.status)
        assertEquals(IntegrationStatus.BLOCKED, facade.status("market.data.dukascopy")!!.status)
        assertEquals(IntegrationStatus.NOT_CONFIGURED, facade.status("market.data.bitfinex")!!.status)
        assertEquals("built, never tried with an account", IntegrationStatus.NOT_TESTED, facade.status("jforex.live")!!.status)
        assertEquals(IntegrationStatus.BLOCKED, facade.status("rithmic.live")!!.status)
        assertEquals(IntegrationStatus.NOT_CONFIGURED, facade.status("ai.openrouter")!!.status)
        assertEquals(IntegrationStatus.NOT_CONFIGURED, facade.status("ai.gateway")!!.status)
        assertEquals(IntegrationStatus.IMPLEMENTED, facade.status("research.vectorbt.worker")!!.status)
        assertEquals(IntegrationStatus.NOT_CONFIGURED, facade.status("research.vectorbt.adapter")!!.status)
        assertEquals(IntegrationStatus.IMPLEMENTED, facade.status("agent.tool.registry")!!.status)
        assertEquals(IntegrationStatus.IMPLEMENTED, facade.status("integrity.guardian")!!.status)
        // No external component is CONNECTED or VERIFIED without live evidence.
        assertTrue(facade.statuses().none { it.status == IntegrationStatus.CONNECTED || it.status == IntegrationStatus.VERIFIED })
        assertEquals("NOT CONFIGURED", facade.statusLabel("ai.openrouter"))
        assertEquals("BLOCKED", facade.statusLabel("market.data.dukascopy"))
        assertEquals(53, facade.toolRegistry.tools().size)
    }

    @Test
    fun gatewayConfigurationRejectsInsecureRemoteHttpPersistsUrlOnlyAndHoldsTokenInMemory() {
        val dir = temp.newFolder()
        val (_, c) = pair(dir)
        assertNotNull(c.configureP23Gateway("http://example.com", null))
        assertEquals("", c.p23Facade.config.gatewayBaseUrl)
        assertFalse(c.p23Facade.gatewayConfigured)

        val token = "gateway-secret-token-xyz-123"
        assertNull(c.configureP23Gateway("https://gateway.example.test", token))
        assertTrue(c.p23Facade.gatewayConfigured)
        assertTrue(c.p23Facade.gatewayTokenHeldInMemory)
        assertEquals("https://gateway.example.test", c.p23Facade.config.gatewayBaseUrl)
        // Token must never be persisted anywhere under the app files directory.
        val p23Dir = File(dir, "p2.3")
        val leaked = p23Dir.walkTopDown().filter { it.isFile }.any { it.readText().contains(token) }
        assertFalse("Gateway token must not be persisted", leaked)
        assertTrue(c.message!!.contains("memory only"))

        // Health check against an unreachable loopback URL produces an honest failure state.
        assertNull(c.configureP23Gateway("http://127.0.0.1:1", null))
        assertFalse(c.p23Facade.gatewayTokenHeldInMemory)
        c.refreshP23GatewayHealth()
        assertTrue(c.message!!.startsWith("Gateway health failed:"))
        assertEquals(IntegrationStatus.UNAVAILABLE, c.p23Facade.status("ai.gateway")!!.status)
        assertFalse(c.p23Facade.status("ai.gateway")!!.liveEvidence)
        c.refreshP23Models()
        assertTrue(c.message!!.startsWith("Model discovery failed:") || c.message!!.contains("NOT_CONFIGURED"))

        // Clearing removes the URL and sets NOT CONFIGURED again.
        assertNull(c.configureP23Gateway("", null))
        assertFalse(c.p23Facade.gatewayConfigured)
        assertEquals("", c.p23Facade.config.gatewayBaseUrl)
        assertEquals(IntegrationStatus.NOT_CONFIGURED, c.p23Facade.status("ai.gateway")!!.status)
        assertEquals(IntegrationStatus.NOT_CONFIGURED, c.p23Facade.status("ai.openrouter")!!.status)
        c.refreshP23GatewayHealth()
        assertTrue(c.message!!.contains("GATEWAY_NOT_CONFIGURED"))
    }

    @Test
    fun masterTraderCycleRunsOnSyntheticDataPersistsRunCardsAndRespectsPaperToggle() {
        val dir = temp.newFolder()
        val (_, c) = pair(dir)
        val report = c.runMasterCycle()
        assertNotNull(report)
        report!!
        assertEquals(c.latestMasterReport?.cycleId, report.cycleId)
        assertTrue(report.simulatedOnly)
        assertEquals(DataQualityState.SYNTHETIC, report.dataQuality)
        assertTrue(RunCardBuilder.verify(report.runCard))
        assertTrue(report.runCard.modelIdentity.contains("NOT_CONFIGURED"))
        assertNull(report.confidence.combinedScore)
        assertNull(report.confidence.modelConfidence)
        assertNull(report.confidence.estimatedProbability)
        assertNotNull(report.confidence.dataQuality)
        assertEquals(report.risk.state, report.confidence.riskStatus)
        assertTrue(report.confidence.modelConfidenceNote.contains("NOT CONFIGURED"))
        assertTrue(report.actionReason.isNotBlank())
        assertTrue(c.p23Facade.runCards().any { it.cardHash == report.runCard.cardHash })
        assertTrue(c.p23Facade.researchMemory().isNotEmpty())
        assertTrue(c.p23Facade.agentActivity().isNotEmpty())
        if (report.risk.state != RiskState.PASS) {
            assertFalse(report.action == MasterTraderAction.REQUEST_SIMULATED_PAPER_ENTRY)
        }

        // User can disable simulated paper requests; the choice persists across restart.
        assertTrue(c.setP23PaperTradingEnabled(false))
        assertFalse(c.p23Facade.config.paperTradingEnabled)
        val (_, restored) = pair(dir)
        assertFalse(restored.p23Facade.config.paperTradingEnabled)
        assertTrue(restored.p23Facade.runCards().isNotEmpty())
        assertTrue(restored.p23Facade.runCards().any { it.cardHash == report.runCard.cardHash })
        assertTrue(restored.p23Facade.researchMemory().isNotEmpty())
        // Re-enable for subsequent sessions.
        assertTrue(restored.setP23PaperTradingEnabled(true))
        assertTrue(restored.p23Facade.config.paperTradingEnabled)
    }

    @Test
    fun dataSourceSelectionIsExplicitAndFailsClosedForBlockedOrUnconfiguredProviders() {
        val (_, c) = pair(persist = false)
        val series = c.activeSeries()
        val synthetic = c.selectP23DataSource("EURUSD", Timeframe.H1, "synthetic-demo-fixture")
        assertTrue(synthetic is RoutedResult.Success)
        val routed = (synthetic as RoutedResult.Success).value
        assertEquals("synthetic-demo-fixture", routed.providerId)
        assertEquals(DataQualityState.SYNTHETIC, routed.qualityReport.quality)
        assertTrue(routed.qualityReport.isSynthetic)
        assertTrue(routed.candles.isNotEmpty())
        assertTrue(c.message!!.contains("quality=SYNTHETIC"))
        assertEquals("synthetic-demo-fixture", c.p23Facade.config.preferredProviders["EURUSD"])

        val duka = c.selectP23DataSource("EURUSD", Timeframe.H1, "dukascopy")
        assertTrue(duka is RoutedResult.Failure)
        assertEquals("PROVIDER_BLOCKED", (duka as RoutedResult.Failure).code)
        assertFalse(c.p23Facade.config.preferredProviders.values.contains("dukascopy"))
        assertTrue(c.message!!.contains("PROVIDER_BLOCKED"))

        val bfx = c.selectP23DataSource("BTCUSD", Timeframe.H1, "bitfinex")
        assertTrue(bfx is RoutedResult.Failure)
        assertEquals("PROVIDER_NOT_CONFIGURED", (bfx as RoutedResult.Failure).code)
        assertFalse(c.p23Facade.config.preferredProviders.values.contains("bitfinex"))

        val cmp = c.compareP23Providers("EURUSD", series.timeframe, listOf("synthetic-demo-fixture", "dukascopy"))
        assertFalse(cmp.compatible)
        assertEquals(0, cmp.alignedTimestamps)
        assertTrue(cmp.note.contains("never merged") || cmp.note.contains("No feed was merged"))
        assertEquals(0, c.p23Facade.marketDataRouter.automaticFallbackCount)
    }

    @Test
    fun paperRequestsAreSimulatedOnlyAndBlockedByDeterministicRiskEngineVeto() {
        val (_, c) = pair(persist = false)
        val facade = c.p23Facade
        val perms = setOf(ToolPermission.PAPER_REQUEST, ToolPermission.RISK_READ, ToolPermission.MARKET_DATA_READ)
        // No active simulated paper session: the final V4 gate fails closed to UNKNOWN (never the legacy flat PASS).
        val noSession = facade.invokeTool(
            AgentToolCall(
                toolName = "RequestPaperEntry", agentId = "paper_trading_operator",
                input = mapOf("symbol" to "EURUSD", "direction" to "LONG", "entry" to "1.10", "stopLoss" to "1.095", "takeProfit" to "1.12"),
                requestedAtMs = 1_797_292_900_000L,
            ),
            ToolExecutionContext(permissions = perms, nowMs = 1_797_292_900_000L, dataSources = setOf("synthetic-demo")),
        )
        assertTrue(noSession is ToolResult.Success)
        val noSessionOut = (noSession as ToolResult.Success).output
        assertEquals("DENIED_RISK_ENGINE", noSessionOut["decision"])
        assertEquals("UNKNOWN", noSessionOut["riskState"])
        assertTrue(noSessionOut["missingEvidence"]!!.contains("account"))
        assertEquals("true", noSessionOut["simulatedOnly"])
        assertTrue(facade.acceptedPaperEntryAudits().isEmpty())

        // Start a fresh simulated paper session and step it to the end of the active series.
        c.startOrLoadPaperSession()
        c.paperRunToEnd()
        val session = c.paperEngine!!.summary()
        // Deterministic flat paper account fields; symbol/strategy/timestamp come from the stepped engine.
        facade.toolBackend.activePaperSummary = {
            session.copy(
                initialEquity = 100_000.0, balance = 100_000.0, equity = 100_000.0,
                realizedPnl = 0.0, unrealizedPnl = 0.0, equityReturnPct = 0.0,
                highWaterMark = 100_000.0, maxDrawdownPct = 0.0, dailyPnlPct = 0.0, weeklyPnlPct = 0.0, openExposure = 0.0,
            )
        }
        val denied = facade.invokeTool(
            AgentToolCall(
                toolName = "RequestPaperEntry", agentId = "paper_trading_operator",
                input = mapOf("symbol" to "EURUSD", "direction" to "LONG", "entry" to "1.10", "stopLoss" to "1.11", "takeProfit" to "1.12"),
                requestedAtMs = 1_797_292_900_000L,
            ),
            ToolExecutionContext(permissions = perms, nowMs = 1_797_292_900_000L, dataSources = setOf("synthetic-demo")),
        )
        assertTrue(denied is ToolResult.Success)
        val output = (denied as ToolResult.Success).output
        assertEquals("DENIED_RISK_ENGINE", output["decision"])
        assertEquals("BLOCKED", output["riskState"])
        assertEquals("true", output["simulatedOnly"])
        assertTrue(facade.acceptedPaperEntryAudits().isEmpty())

        // Disabled user enablement blocks even a risk-valid simulated request.
        c.setP23PaperTradingEnabled(false)
        val disabled = facade.invokeTool(
            AgentToolCall(
                toolName = "RequestPaperEntry", agentId = "paper_trading_operator",
                input = mapOf("symbol" to "EURUSD", "direction" to "LONG", "entry" to "1.10", "stopLoss" to "1.095", "takeProfit" to "1.12", "quantity" to "1000"),
                requestedAtMs = 1_797_292_900_000L,
            ),
            ToolExecutionContext(permissions = perms, nowMs = 1_797_292_900_000L, dataSources = setOf("synthetic-demo")),
        )
        assertTrue(disabled is ToolResult.Success)
        val out = (disabled as ToolResult.Success).output
        assertEquals("true", out["simulatedOnly"])
        assertEquals("DENIED_PAPER_TRADING_DISABLED", out["decision"])
        assertEquals("PASS", out["riskState"])
        assertEquals("true", out["simulatedOnly"])
        assertTrue(facade.acceptedPaperEntryAudits().isEmpty())
    }
}
