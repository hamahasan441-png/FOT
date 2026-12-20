package com.fot.app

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
        // V5 N02 (V5-DEC-02 decided (a)): the phone bar is Home · Trade · Intelligence · Research · More.
        // It replaced Dashboard · Workspace · Signals · Virtual · More; Signals now belongs to
        // Intelligence and Virtual (Paper Trading) to Portfolio & Risk, reached through More.
        rule.onNodeWithTag("bottom_nav_home").assertIsDisplayed()
        rule.onNodeWithTag("bottom_nav_trade").assertExists()
        rule.onNodeWithTag("bottom_nav_intelligence").assertExists()
        rule.onNodeWithTag("bottom_nav_research").assertExists()
        rule.onNodeWithTag("bottom_nav_more").assertExists()
        listOf("Sign in", "Log in", "Create account", "Forgot password").forEach { forbidden ->
            assertTrue(
                "No conventional login UI is allowed: found '$forbidden'",
                rule.onAllNodesWithText(forbidden, substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty(),
            )
        }
    }

    @Test
    fun bottomBarNavigatesToWorkspaceTerminalSignalsVirtualAndMore() {
        rule.setContent { FotApp(uiState = FotUiState()) }
        rule.waitForIdle()

        // V5 N02: Workspace became Trade (same terminal route and behaviour).
        rule.onNodeWithTag("bottom_nav_trade").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("chart_terminal_screen").assertExists()
        rule.onNodeWithTag("terminal_chart_pane_0").assertExists()
        rule.onNodeWithTag("terminal_mode_workspace").assertExists()

        // V5 N02: Intelligence lands on the AI Command Center; Signals is reached from the More hub.
        rule.onNodeWithTag("bottom_nav_intelligence").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("AI Intelligence Center").assertExists()

        rule.onNodeWithTag("bottom_nav_research").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Quant Research").assertExists()

        rule.onNodeWithTag("bottom_nav_more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("more_list").assertExists()
        rule.onNodeWithTag("more_list").performScrollToNode(hasTestTag("more_screen_SCR-05"))
        rule.onNodeWithTag("more_screen_SCR-05").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Signal Center").assertExists()

        // V5 N02: Virtual (Paper Trading) is in Portfolio & Risk, reached through More on a phone.
        rule.onNodeWithTag("bottom_nav_more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("more_list").performScrollToNode(hasTestTag("more_screen_SCR-12"))
        rule.onNodeWithTag("more_screen_SCR-12").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Virtual Trading").assertExists()
    }

    @Test
    fun bottomBarWorkspaceReturnsToTerminalAfterMoreHub() {
        rule.setContent { FotApp(uiState = FotUiState()) }
        rule.waitForIdle()
        rule.onNodeWithTag("bottom_nav_more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("more_list").assertExists()
        rule.onNodeWithTag("bottom_nav_trade").performClick() // V5 N02: Workspace became Trade
        rule.waitForIdle()
        rule.onNodeWithTag("chart_terminal_screen").assertExists()
        rule.onNodeWithTag("terminal_chart_pane_0").assertExists()
        rule.onNodeWithContentDescription("Trade tab, selected").assertExists()
    }

    @Test
    fun moreHubListsAll25CanonicalScreensAndOpensSettings() {
        rule.setContent { FotApp(uiState = FotUiState()) }
        rule.waitForIdle()
        rule.onNodeWithTag("bottom_nav_more").performClick()
        rule.waitForIdle()

        val entries = FotScreen.entries
        assertTrue("Canonical catalogue must contain 25 screens", entries.size == 25)
        entries.forEach { screen ->
            rule.onNodeWithTag("more_screen_${screen.id}", useUnmergedTree = true).assertExists()
        }

        rule.onNodeWithTag("more_list").performScrollToNode(hasTestTag("more_screen_SCR-24"))
        rule.waitForIdle()
        rule.onNodeWithTag("more_screen_SCR-24").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Settings").assertExists()
        rule.onNodeWithTag("settings_identity_card").assertExists()
        rule.onNodeWithTag("settings_appearance_card").assertExists()
    }

    @Test
    fun moreHubOpensPreservedWorkspaceAndChartCanonicalScreens() {
        rule.setContent { FotApp(uiState = FotUiState()) }
        rule.waitForIdle()
        rule.onNodeWithTag("bottom_nav_more").performClick()
        rule.waitForIdle()

        rule.onNodeWithTag("more_list").performScrollToNode(hasTestTag("more_screen_SCR-02"))
        rule.onNodeWithTag("more_screen_SCR-02").performClick()
        rule.waitForIdle()
        // V5 N03 (§6.5): the P2 `workspace` route opens the Unified Terminal's Advanced Chart, so this
        // asserts the chart terminal (was the retired P2 `workspace_chart_area`). P2 WorkspaceScreen keeps its
        // own smoke test in AccessibilityAndStatesTest.
        rule.onNodeWithTag("unified_terminal_advanced").assertExists()
        rule.onNodeWithTag("chart_terminal_screen").assertExists()

        rule.onNodeWithTag("bottom_nav_more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("more_list").performScrollToNode(hasTestTag("more_screen_SCR-03"))
        rule.onNodeWithTag("more_screen_SCR-03").performClick()
        rule.waitForIdle()
        // V5 N03 (§6.5): the P2 `chart` route opens Advanced Chart in Focus mode (was the retired P2 ChartScreen,
        // "Institutional Chart").
        rule.onNodeWithTag("unified_terminal_advanced").assertExists()
        rule.onNodeWithTag("terminal_mode_focus").assertExists()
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
        rule.onNodeWithTag("rail_nav_trade").performClick() // V5 N02: Workspace became Trade
        rule.waitForIdle()
        rule.onNodeWithTag("chart_terminal_screen").assertExists()
        rule.onNodeWithTag("terminal_chart_pane_0").assertExists()

        rule.onNodeWithTag("workspace_left_panel_WATCHLIST").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("terminal_panel_WATCHLIST").assertExists()

        rule.onNodeWithTag("workspace_right_panel_AI_INTELLIGENCE").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("terminal_panel_AI_INTELLIGENCE").assertExists()

        rule.onNodeWithTag("workspace_bottom_panel_INDICATORS").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("terminal_panel_INDICATORS").assertExists()
    }
}
