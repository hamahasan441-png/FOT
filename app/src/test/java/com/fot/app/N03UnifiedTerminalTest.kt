package com.fot.app

import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.fot.feature.autonomous.UnifiedTerminalWorkspace
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** V5 N03 acceptance 1 and 5 on a phone: one terminal route, legacy routes land on it, one bottom bar plus a selector. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class N03UnifiedTerminalPhoneTest {
    @get:Rule
    val rule = createComposeRule()
    private lateinit var nav: NavHostController

    private fun launch() {
        rule.setContent {
            nav = rememberNavController()
            FotApp(uiState = FotUiState(), navController = nav)
        }
        rule.waitForIdle()
    }

    private fun count(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun route(): String? = rule.runOnIdle { nav.currentDestination?.route }
    private fun go(route: String) {
        rule.runOnIdle { nav.navigate(route) }
        rule.waitForIdle()
    }

    @Test
    fun theTerminalOpensOnAdvancedChartWithOneBottomBarAndAWorkspaceSelector() {
        launch()
        assertEquals("terminal", route())
        rule.onNodeWithTag("unified_terminal_advanced").assertExists()
        rule.onNodeWithTag("chart_terminal_screen").assertExists()
        assertEquals(1, count("fot_bottom_bar"))
        assertEquals(1, count("unified_workspace_selector"))
        assertEquals("the strip is Medium+ only", 0, count("unified_workspace_strip"))
    }

    @Test
    fun legacyAndWorkspaceRoutesLandOnTheOneTerminalRoute() {
        launch()
        val cases = listOf(
            "institutional-terminal" to "focus",
            "terminal/footprint" to "footprint",
            "terminal/dualhvn" to "dualhvn",
            "workspace" to "advanced",
            "terminal/bigtrade" to "bigtrade",
            "chart" to "advanced",
            "market-watch" to "advanced",
            "terminal/liquidity" to "liquidity",
        )
        for ((legacy, tag) in cases) {
            go(legacy)
            assertEquals(legacy, "terminal", route())
            rule.onNodeWithTag("unified_terminal_$tag").assertExists()
            assertEquals(legacy, 1, count("fot_bottom_bar"))
            assertEquals(legacy, 1, count("unified_workspace_selector"))
            assertEquals("$legacy: no institutional back button inside the unified terminal", 0, count("institutional_back"))
        }
        // The redirects reuse the terminal entry rather than stacking new ones.
        assertEquals(1, rule.runOnIdle { nav.currentBackStack.value.count { it.destination.route == "terminal" } })
    }

    @Test
    fun theSelectorSwitchesWorkspacesAndTheChoicePersistsAcrossNavigation() {
        launch()
        rule.onNodeWithTag("unified_workspace_selector").performClick()
        rule.onNodeWithTag("unified_ws_menu_bigtrade").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("unified_terminal_bigtrade").assertExists()
        rule.onNodeWithTag("institutional_terminal").assertExists()

        rule.onNodeWithTag("bottom_nav_research").performClick()
        rule.waitForIdle()
        assertEquals(0, count("unified_terminal"))
        rule.onNodeWithTag("bottom_nav_chart").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("unified_terminal_bigtrade").assertExists()
    }

    @Test
    fun dualHvnShowsTheDualHvnViewOfTheProfileData() {
        launch()
        go("terminal/dualhvn")
        rule.onNodeWithText("DUAL HVN ANALYTICS", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("DUAL HVN · PROFILE A VS PROFILE B", useUnmergedTree = true).assertExists() // section titles render upper-case
    }

    @Test
    fun marketWatchOpensTheTerminalWatchlistPanel() {
        launch()
        go("market-watch")
        rule.onNodeWithTag("unified_terminal_advanced").assertExists()
        rule.onNodeWithTag("terminal_panel_WATCHLIST").assertExists()
    }

    @Test
    fun aQuantOsSectionRouteOpensThatSection() {
        launch()
        go("quant-os/backtest_lab")
        assertEquals("research/{section}", route())
        rule.onNodeWithTag("quant_os_screen").assertExists()
        val selected = rule.onNodeWithTag("quant_dest_backtest_lab").fetchSemanticsNode().config
        assertEquals("Selected", selected.getOrElse(SemanticsProperties.StateDescription) { "" })
    }

    @Test
    fun anUnknownWorkspaceRouteStillOpensTheTerminal() {
        launch()
        go("terminal/not-a-workspace")
        assertEquals("terminal", route())
        rule.onNodeWithTag("unified_terminal").assertExists()
    }
}

/** V5 N03 on Expanded: the strip, unified keys, and no second strip or back button inside the workspaces. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-mdpi")
class N03UnifiedTerminalExpandedTest {
    @get:Rule
    val rule = createComposeRule()

    private fun count(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun theStripListsEveryWorkspaceAndReplacesTheInstitutionalStrip() {
        rule.setContent { FotApp(uiState = FotUiState()) }
        rule.waitForIdle()
        rule.onNodeWithTag("unified_workspace_strip").assertExists()
        UnifiedTerminalWorkspace.entries.forEach { assertEquals(it.name, 1, count("unified_ws_${it.tag}")) }
        assertEquals("the strip replaces the selector on Medium+", 0, count("unified_workspace_selector"))

        rule.onNodeWithTag("unified_ws_footprint").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("unified_terminal_footprint").assertExists()
        rule.onNodeWithTag("institutional_terminal").assertExists()
        assertEquals(0, count("institutional_back"))
        assertEquals("one strip only", 0, count("institutional_ws_footprint"))
        assertEquals(0, count("institutional_workspace_selector"))
        rule.onNodeWithTag("institutional_overlays_button").assertExists()
        rule.onNodeWithTag("institutional_templates_button").assertExists()

        rule.onNodeWithTag("unified_ws_advanced").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("chart_terminal_screen").assertExists()
        rule.onNodeWithTag("terminal_chart_pane_0").assertExists()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun bracketKeysCycleTheUnifiedWorkspaces() {
        rule.setContent {
            val input = LocalInputModeManager.current
            androidx.compose.runtime.LaunchedEffect(Unit) { input.requestInputMode(InputMode.Keyboard) }
            FotApp(uiState = FotUiState())
        }
        rule.waitForIdle()
        rule.onNodeWithTag("unified_terminal_advanced").assertExists()
        rule.onNodeWithTag("unified_terminal").requestFocus()
        rule.onNodeWithTag("unified_terminal").performKeyInput { pressKey(Key.RightBracket) }
        rule.waitForIdle()
        rule.onNodeWithTag("unified_terminal_footprint").assertExists()
        rule.onNodeWithTag("unified_terminal").performKeyInput { pressKey(Key.LeftBracket) }
        rule.onNodeWithTag("unified_terminal").performKeyInput { pressKey(Key.LeftBracket) }
        rule.waitForIdle()
        rule.onNodeWithTag("unified_terminal_focus").assertExists()
    }
}
