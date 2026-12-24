package com.fot.app

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.fot.core.model.FotScreen
import com.fot.feature.workspace.terminal.ChartToolboxTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class NavigationAndShellTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun phoneShellStartsOnChartTerminalWithNoLoginScreenAndBottomBar() {
        rule.setContent { FotApp(uiState = FotUiState()) }
        rule.waitForIdle()
        rule.onNodeWithTag("chart_terminal_screen").assertExists()
        rule.onNodeWithTag("terminal_chart_pane_0").assertExists()
        rule.onNodeWithTag("terminal_feed_badge").assertExists()
        listOf("chart", "research", "settings").forEach { rule.onNodeWithTag("bottom_nav_$it").assertIsDisplayed() }
        listOf("Sign in", "Log in", "Create account", "Forgot password").forEach { forbidden ->
            assertTrue(
                "No conventional login UI is allowed: found '$forbidden'",
                rule.onAllNodesWithText(forbidden, substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty(),
            )
        }
    }

    @Test
    fun researchHoldsAllAreasAndNoneShowsExampleData() {
        rule.setContent { FotApp(uiState = FotUiState()) }
        rule.waitForIdle()
        rule.onNodeWithTag("bottom_nav_research").performClick()
        rule.waitForIdle()
        for ((section, panel) in listOf("ai_intelligence" to "v4_command_center", "discovery" to "mission_panel", "knowledge" to "knowledge_panel")) {
            ShellTestSupport.section(rule, section)
            rule.onNodeWithTag("quant_section_title", useUnmergedTree = true).assertIsDisplayed()
            rule.onNodeWithTag(panel).assertExists()
        }
        rule.onNodeWithTag("bottom_nav_chart").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("chart_terminal_screen").assertExists()
        rule.onNodeWithTag("terminal_chart_pane_0").assertExists()
        rule.onNodeWithContentDescription("Chart tab, selected").assertExists()
    }

    @Test
    fun theChartReturnsAsItWasLeft() {
        rule.setContent { FotApp(uiState = FotUiState()) }
        rule.waitForIdle()
        ShellTestSupport.tools(rule, ChartToolboxTab.PANELS)
        rule.onNodeWithTag("terminal_mode_focus").performClick()
        rule.waitForIdle()
        val before = rule.onNodeWithTag("terminal_mode_focus").fetchSemanticsNode().config
        rule.onNodeWithTag("bottom_nav_research").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("quant_open_chart").performClick()
        rule.waitForIdle()
        assertEquals(before.getOrElse(SemanticsProperties.StateDescription) { "" }, rule.onNodeWithTag("terminal_mode_focus").fetchSemanticsNode().config.getOrElse(SemanticsProperties.StateDescription) { "" })
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-mdpi")
class TabletShellTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun expandedWidthUsesNavigationRailAndWorkspaceTabOpensChartTerminalWithDockablePanels() {
        rule.setContent { FotApp(uiState = FotUiState()) }
        rule.waitForIdle()
        assertTrue(
            "Bottom bar must be absent at expanded width",
            // V5 N02: the bar is tagged as a whole; its items were renamed (see the phone tests).
            rule.onAllNodesWithTag("fot_bottom_bar").fetchSemanticsNodes().isEmpty(),
        )
        rule.onNodeWithTag("rail_nav_research").assertExists()
        rule.onNodeWithTag("chart_terminal_screen").assertExists()
        rule.onNodeWithTag("rail_nav_chart").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("chart_terminal_screen").assertExists()
        rule.onNodeWithTag("terminal_chart_pane_0").assertExists()

        // The Chart tab keeps the mode that was on; the side panels belong to Workspace mode.
        ShellTestSupport.tools(rule, ChartToolboxTab.PANELS)
        rule.onNodeWithTag("terminal_mode_workspace").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("workspace_left_panel_WATCHLIST").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("terminal_panel_WATCHLIST").assertExists()

        rule.onNodeWithTag("workspace_right_panel_AI_INTELLIGENCE").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("terminal_panel_AI_INTELLIGENCE").assertExists()

        rule.onNodeWithTag("workspace_bottom_panel_INDICATORS").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("terminal_panel_INDICATORS").assertExists()
    }
}
