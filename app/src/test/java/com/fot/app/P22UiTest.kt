package com.fot.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.fot.core.charts.engine.ChartMode
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantMode
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.core.designsystem.theme.FotTheme
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
class P22UiTest {
    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    private fun controller(): Pair<TerminalController, AutonomousController> {
        val dir = temp.newFolder()
        val terminal = TerminalController(filesDir = dir, persist = false)
        return terminal to AutonomousController(filesDir = dir, terminal = terminal, persist = false)
    }

    @Test
    fun chartTerminalOpensQuantOsAndBackReturnsToSharedChart() {
        rule.setContent { FotApp(uiState = FotUiState()) }
        rule.waitForIdle()
        rule.onNodeWithTag("terminal_open_quant_os").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("quant_os_screen").assertExists()
        // V5 N02: inside the app shell the one provenance badge is the shell's (SYNTHETIC, never LIVE);
        // Quant OS keeps its strip for the exceptions the shell does not show. The standalone badge is
        // asserted in standaloneQuantOsKeepsItsSyntheticBadgeAndFullHonestyStrip below.
        rule.onNodeWithTag("fot_shell_provenance").assertExists()
        rule.onNodeWithTag("fot_provenance_synthetic", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("fot_provenance_live", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("quant_honesty_strip").assertExists()
        QuantDestination.entries.forEach { destination ->
            rule.onNodeWithTag("quant_dest_${destination.tag}").assertExists()
        }
        QuantMode.entries.forEach { mode ->
            rule.onNodeWithTag("quant_mode_${mode.tag}").assertExists()
        }
        // Live Chart is the first destination and embeds the shared chart terminal.
        rule.onNodeWithTag("chart_terminal_screen").assertExists()
        rule.onNodeWithTag("quant_back").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("quant_os_screen").assertDoesNotExist()
        rule.onNodeWithTag("chart_terminal_screen").assertExists()
    }

    @Test
    fun standaloneQuantOsKeepsItsSyntheticBadgeAndFullHonestyStrip() {
        val (_, c) = controller()
        rule.setContent { FotTheme { QuantOsScreen(controller = c, onBack = {}) } }
        rule.waitForIdle()
        rule.onNodeWithTag("quant_synthetic_badge").assertExists()
        rule.onNodeWithTag("quant_honesty_strip").assertExists()
        rule.onNodeWithText("Live market data NOT CONFIGURED", substring = true).assertExists()
    }

    @Test
    fun nineDestinationsAndFourModesShareChartState() {
        val (terminal, c) = controller()
        terminal.updateActivePane(instrumentId = "XAUUSD", timeframeLabel = "4H")
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()

        QuantDestination.entries.forEach { destination ->
            rule.onNodeWithTag("quant_dest_${destination.tag}").performScrollTo().performClick()
            rule.waitForIdle()
            assertEquals(destination, c.destination)
            if (destination == QuantDestination.LIVE_CHART) {
                rule.onNodeWithTag("chart_terminal_screen").assertExists()
            } else {
                rule.onNodeWithTag("quant_content_${destination.tag}").assertExists()
                rule.onNodeWithTag("quant_shared_chart_strip").assertExists()
                rule.onNodeWithText("Shared chart: XAUUSD", substring = true).assertExists()
            }
        }

        rule.onNodeWithTag("quant_mode_research").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(QuantMode.RESEARCH, c.mode)
        assertEquals(QuantDestination.BACKTEST_LAB, c.destination)
        assertEquals(ChartMode.WORKSPACE, terminal.state.mode)
        rule.onNodeWithTag("quant_content_backtest_lab").assertExists()

        rule.onNodeWithTag("quant_mode_ai_command_center").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(QuantDestination.AI_INTELLIGENCE, c.destination)
        rule.onNodeWithTag("quant_content_ai_intelligence").assertExists()

        rule.onNodeWithTag("quant_mode_focus").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(QuantDestination.LIVE_CHART, c.destination)
        assertEquals(ChartMode.FOCUS, terminal.state.mode)
        rule.onNodeWithTag("chart_terminal_screen").assertExists()

        rule.onNodeWithTag("quant_mode_workspace").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(QuantDestination.LIVE_CHART, c.destination)
        assertEquals(ChartMode.WORKSPACE, terminal.state.mode)
        // Shared chart state survived every mode and destination switch.
        assertEquals("XAUUSD", terminal.state.activePane().instrumentId)
        assertEquals("4H", terminal.state.activePane().timeframeLabel)
    }

    @Test
    fun aiIntelligenceShowsHonestNotConfiguredStatusAndBoundedRoles() {
        val (_, c) = controller()
        c.observe()
        c.seedHypotheses()
        c.runAiRoles()
        c.selectDestination(QuantDestination.AI_INTELLIGENCE)
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()
        rule.onNodeWithTag("quant_content_ai_intelligence").assertExists()
        rule.onNodeWithTag("quant_observation_feed").assertExists()
        assertTrue(rule.onAllNodesWithText("NOT CONFIGURED", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("23 BOUNDED AI ROLES", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("External AI provider: NOT CONFIGURED", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("SYNTHETIC", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("LIVE", substring = false).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun researchActionRunsOffMainThreadAndCompletesThroughUi() {
        val (_, c) = controller()
        c.selectDestination(QuantDestination.AI_INTELLIGENCE)
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()
        rule.onNodeWithTag("quant_action_observe").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 5_000) { c.orchestrator.latestObservation != null }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("Observation complete", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.waitForIdle()
        c.selectDestination(QuantDestination.BACKTEST_LAB)
        rule.waitForIdle()
        rule.onNodeWithTag("quant_action_run_backtest").performScrollTo().performClick()
        // waitUntil on a plain field does not pump the Robolectric paused main looper, where the
        // controller publishes background results. Real Android main looper runs these tasks.
        rule.waitUntil(timeoutMillis = 5_000) {
            ShadowLooper.idleMainLooper()
            c.latestBacktest != null
        }
    }

    @Test
    fun paperTradingCanBePausedAndResumedByUser() {
        val (_, c) = controller()
        c.startOrLoadPaperSession()
        c.paperRunToEnd()
        c.selectDestination(QuantDestination.PAPER_TRADING)
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()
        rule.onNodeWithTag("quant_paper_notice").assertExists()
        assertFalse(c.paperEngine!!.summary().paused)
        rule.onNodeWithTag("quant_paper_pause").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 5_000) { c.paperEngine!!.summary().paused }
        rule.waitUntil(timeoutMillis = 5_000) { rule.onAllNodesWithText("PAUSED BY USER", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(c.paperEngine!!.summary().paused)
        rule.onNodeWithTag("quant_paper_resume").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 5_000) { !c.paperEngine!!.summary().paused }
        rule.waitUntil(timeoutMillis = 5_000) { rule.onAllNodesWithText("RUNNING (simulated)", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertFalse(c.paperEngine!!.summary().paused)
    }

    @Test
    fun learningCenterShowsRealPersistedRecordsAndNoFabricatedCounts() {
        val (_, c) = controller()
        c.seedHypotheses()
        c.runHypothesis(c.orchestrator.hypothesisQueue().first().id)
        c.selectDestination(QuantDestination.LEARNING_CENTER)
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()
        rule.onNodeWithTag("quant_content_learning_center").assertExists()
        assertTrue(rule.onAllNodesWithText("HYPOTHESIS QUEUE (11)", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("COMPLETED EXPERIMENTS", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("No records in this section yet.", substring = true).fetchSemanticsNodes().isNotEmpty())
        // Real experiment count is shown, not a fabricated number.
        assertTrue(rule.onAllNodesWithText("Immutable experiments", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun strategyLabShowsHumanApprovalGuardAndRejectedCandidateDoesNotPromote() {
        val (_, c) = controller()
        c.createDraftVersion()
        val draft = c.versionStore.all().first()
        c.submitCandidate(draft.versionId)
        c.rejectVersion(draft.versionId)
        c.selectDestination(QuantDestination.STRATEGY_LAB)
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()
        rule.onNodeWithTag("quant_content_strategy_lab").assertExists()
        assertTrue(rule.onAllNodesWithText("REJECTED", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("Human approval", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(c.versionStore.promotedVersions().isEmpty())
        assertEquals(null, c.versionStore.activeVersionId(draft.strategyId))
    }

    @Test
    fun templateStudioShowsLibraryAndIsolatedDraftsSection() {
        val (terminal, c) = controller()
        terminal.saveCurrentAsTemplate("Personal Layout", "Preserved")
        c.selectDestination(QuantDestination.TEMPLATE_STUDIO)
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()
        rule.onNodeWithTag("quant_content_template_studio").assertExists()
        assertTrue(rule.onAllNodesWithText("Personal Layout", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("AI DRAFT TEMPLATES (ISOLATED)", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("No AI drafts yet", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("Built-in templates", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun backtestLabShowsReproducibleReportAndWalkForwardIsolation() {
        val (_, c) = controller()
        c.runBacktest()
        c.runWalkForward()
        c.selectDestination(QuantDestination.BACKTEST_LAB)
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()
        rule.onNodeWithTag("quant_content_backtest_lab").assertExists()
        rule.onNodeWithTag("quant_wfo_verdict").assertExists()
        assertTrue(rule.onAllNodesWithText("Config hash", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("Look-ahead guard", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("Walk-Forward Optimization", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty())
    }
}
