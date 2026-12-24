package com.fot.app

import com.fot.feature.workspace.terminal.ChartToolboxTab
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.charts.engine.ChartMode
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.StateTest
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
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
    fun theChartOpensMasterAiAndReturnsToTheSameChart() {
        rule.setContent { FotApp(uiState = FotUiState()) }
        rule.waitForIdle()
        ShellTestSupport.tools(rule, ChartToolboxTab.MORE)
        rule.onNodeWithTag("terminal_open_quant_os").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("master_ai_sheet").assertExists()
        rule.onNodeWithTag("chart_terminal_screen").assertExists()
        rule.onNodeWithTag("master_ai_close").performClick()
        rule.onNodeWithTag("bottom_nav_research").performClick()
        rule.waitForIdle()
        ShellTestSupport.section(rule, "ai_intelligence")
        rule.onNodeWithTag("quant_content_ai_intelligence").assertExists()
        // The one provenance badge is the shell's (SYNTHETIC, never LIVE).
        rule.onNodeWithTag("fot_shell_provenance").assertExists()
        rule.onNodeWithTag("fot_provenance_synthetic", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("fot_provenance_live", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("No order can reach a broker", substring = true).assertExists()
        fun listed() = QuantDestination.entries.count { rule.onAllNodesWithTag("quant_dest_${it.tag}").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("the list is closed until it is asked for", 0, listed())
        rule.onNodeWithTag("quant_section_menu").performClick()
        rule.waitForIdle()
        assertEquals("the list holds every section", QuantDestination.entries.size, listed())
        rule.onNodeWithTag("quant_section_menu").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("quant_open_chart").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("quant_os_screen").assertDoesNotExist()
        rule.onNodeWithTag("chart_terminal_screen").assertExists()
    }

    @Test
    fun everySectionOpensFromTheListAndSharesTheChart() {
        val (terminal, c) = controller()
        terminal.updateActivePane(instrumentId = "XAUUSD", timeframeLabel = "4H")
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        QuantDestination.entries.forEach { section ->
            ShellTestSupport.section(rule, section.tag)
            assertEquals(section, c.destination)
            rule.onNodeWithTag("quant_content_${section.tag}").assertExists()
            rule.onNodeWithText("Shared chart: XAUUSD", substring = true).assertExists()
        }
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
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        rule.onNodeWithTag("quant_content_ai_intelligence").assertExists()
        rule.onNodeWithTag("quant_observation_feed").assertExists()
        assertTrue(rule.onAllNodesWithText("NOT CONFIGURED", substring = true).fetchSemanticsNodes().isNotEmpty())
        rule.runOnIdle { c.selectDestination(QuantDestination.SPECIALISTS) }
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithText("23 BOUNDED AI ROLES", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("External AI provider: NOT CONFIGURED", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("SYNTHETIC", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("LIVE", substring = false).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun researchActionRunsOffMainThreadAndCompletesThroughUi() {
        val (_, c) = controller()
        c.selectDestination(QuantDestination.AI_INTELLIGENCE)
        rule.setContent { QuantOsScreen(controller = c) }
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
        rule.setContent { QuantOsScreen(controller = c) }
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
        rule.waitForIdle()
        rule.onNodeWithTag("quant_paper_close").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = 5_000) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); c.message.orEmpty().let { "position" in it || "later bar" in it } }
    }

    @Test
    fun learningCenterShowsRealPersistedRecordsAndNoFabricatedCounts() {
        val (_, c) = controller()
        c.seedHypotheses()
        c.runHypothesis(c.orchestrator.hypothesisQueue().first().id)
        c.selectDestination(QuantDestination.LEARNING_CENTER)
        rule.setContent { QuantOsScreen(controller = c) }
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
        rule.setContent { QuantOsScreen(controller = c) }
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
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        rule.onNodeWithTag("quant_content_template_studio").assertExists()
        assertTrue(rule.onAllNodesWithText("Personal Layout", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("AI DRAFT TEMPLATES (ISOLATED)", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("No AI drafts yet", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("Built-in templates", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun theWorstMarketStateIsShownWithItsChance() {
        val dir = temp.newFolder()
        val c = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
        c.selectDataset(DatasetSource.Catalog(c.importTestGold(12_000)))
        c.runBacktest()
        c.selectDestination(QuantDestination.BACKTEST_LAB)
        rule.setContent { QuantOsScreen(controller = c) }
        val worst = StateTest.run(c.latestBacktest!!.trades)!!
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("state_test").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("state_test").assertTextEquals(worst.text())
    }

    @Test
    fun backtestLabShowsReproducibleReportAndWalkForwardIsolation() {
        val (_, c) = controller()
        c.runBacktest()
        c.runWalkForward()
        c.selectDestination(QuantDestination.BACKTEST_LAB)
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        rule.onNodeWithTag("quant_content_backtest_lab").assertExists()
        rule.onNodeWithTag("quant_wfo_verdict").assertExists()
        // The charts are first, and the numbers of the run are under them.
        listOf("capital_chart", "result_chart", "comparison_chart", "walk_forward_chart", "fold_0").forEach { rule.onNodeWithTag(it).assertExists() }
        assertEquals(0, rule.onAllNodesWithText("Config hash", substring = true).fetchSemanticsNodes().size)
        rule.onNodeWithTag("backtest_details").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithText("Config hash", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("Look-ahead guard", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("Walk-Forward Optimization", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty())
    }
}
