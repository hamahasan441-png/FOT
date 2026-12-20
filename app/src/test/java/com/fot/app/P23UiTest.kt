package com.fot.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.fot.core.p23.ai.AiExecutionStatus
import com.fot.core.p23.ai.AiMessage
import com.fot.core.p23.ai.AiTaskKind
import com.fot.core.p23.ai.AiExecutionRequest
import com.fot.core.p23.ai.PrivacyPolicy
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertIsEnabled
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class P23UiTest {
    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    private fun controller(): AutonomousController {
        val dir = temp.newFolder()
        val terminal = TerminalController(filesDir = dir, persist = false)
        return AutonomousController(filesDir = dir, terminal = terminal, persist = false)
    }

    @Test
    fun researchDataDestinationShowsHonestStatusesAndNoExactLiveLabel() {
        val c = controller()
        c.selectDestination(QuantDestination.RESEARCH_DATA)
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()
        rule.onNodeWithTag("quant_content_research_data").assertExists()
        rule.onNodeWithTag("p23_research_data").assertExists()
        rule.onNodeWithTag("p23_honesty_strip").assertExists()
        rule.onNodeWithTag("p23_status_market.data.dukascopy").assertExists()
        rule.onNodeWithTag("p23_status_ai.openrouter").assertExists()
        rule.onNodeWithTag("p23_run_master_cycle").assertExists()
        rule.onNodeWithTag("p23_refresh_health").assertExists()
        rule.onNodeWithTag("p23_refresh_models").assertExists()
        rule.onNodeWithTag("p23_gateway_url_input").assertExists()
        rule.onNodeWithTag("p23_gateway_token_input").assertExists()
        assertTrue(rule.onAllNodesWithText("BLOCKED", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("NOT CONFIGURED", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("IMPLEMENTED", substring = true).fetchSemanticsNodes().isNotEmpty())
        // The UI must never show the exact standalone label LIVE.
        assertTrue(rule.onAllNodesWithText("LIVE", substring = false).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun gatewayConfigurationFromUiRejectsInsecureRemoteUrlAndKeepsTokenOutOfPersistence() {
        val c = controller()
        c.selectDestination(QuantDestination.RESEARCH_DATA)
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()
        rule.onNodeWithTag("p23_gateway_url_input").performScrollTo().performTextInput("http://example.com")
        rule.onNodeWithTag("p23_gateway_token_input").performScrollTo().performTextInput("tok-ui-1")
        rule.onNodeWithTag("p23_configure_gateway").performScrollTo().performClick()
        rule.waitForIdle()
        rule.waitUntil(timeoutMillis = 10_000) {
            ShadowLooper.idleMainLooper()
            c.message != null && rule.onAllNodesWithTag("quant_busy").fetchSemanticsNodes().isEmpty()
        }
        assertEquals("", c.p23Facade.config.gatewayBaseUrl)
        assertFalse(c.p23Facade.gatewayConfigured)

        // Replace URL with a secure HTTPS URL; save should persist URL only and clear token input.
        rule.waitForIdle()
        rule.onNodeWithTag("p23_gateway_url_input").performScrollTo().performTextClearance()
        rule.onNodeWithTag("p23_gateway_url_input").performTextInput("https://gateway.example.test")
        // V5 D02: with 11sp text the button sits just below the viewport. While the URL field keeps
        // focus, Robolectric's semantic scroll (performScrollTo) is cancelled by the field's
        // bring-into-view, so the button's own click action is invoked; a touch swipe scrolls fine.
        rule.onNodeWithTag("p23_configure_gateway").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = 10_000) {
            ShadowLooper.idleMainLooper()
            c.p23Facade.gatewayConfigured && rule.onAllNodesWithTag("quant_busy").fetchSemanticsNodes().isEmpty()
        }
        rule.waitForIdle()
        assertEquals("https://gateway.example.test", c.p23Facade.config.gatewayBaseUrl)
        assertTrue(c.p23Facade.gatewayConfigured)
        assertTrue(c.p23Facade.gatewayTokenHeldInMemory)
        assertTrue(c.message!!.contains("memory only"))
        assertTrue(rule.onAllNodesWithText("NOT CONFIGURED", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("LIVE", substring = false).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun masterTraderReportIsRenderedWithSeparateConfidenceAndRiskVeto() {
        val c = controller()
        c.selectDestination(QuantDestination.RESEARCH_DATA)
        c.runMasterCycle()
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()
        val report = c.latestMasterReport
        assertNotNull(report)
        assertTrue(report!!.simulatedOnly)
        assertNotNull(report.runCard)
        rule.onNodeWithTag("p23_run_master_cycle").assertExists()
        assertTrue(rule.onAllNodesWithText("Simulated decision", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("Combined score", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("intentionally not produced", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("Risk Engine state", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("LIVE", substring = false).fetchSemanticsNodes().isEmpty())
    }
}
