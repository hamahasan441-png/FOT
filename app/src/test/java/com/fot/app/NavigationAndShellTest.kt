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
    fun phoneShellStartsOnDashboardWithNoLoginScreenAndBottomBar() {
        rule.setContent { FotApp(uiState = FotUiState()) }
        rule.waitForIdle()
        rule.onNodeWithText("Main Dashboard").assertExists()
        rule.onNodeWithTag("bottom_nav_dashboard").assertIsDisplayed()
        rule.onNodeWithTag("bottom_nav_workspace").assertExists()
        rule.onNodeWithTag("bottom_nav_signals").assertExists()
        rule.onNodeWithTag("bottom_nav_virtual").assertExists()
        rule.onNodeWithTag("bottom_nav_more").assertExists()
        listOf("Sign in", "Log in", "Create account", "Forgot password").forEach { forbidden ->
            assertTrue(
                "No conventional login UI is allowed: found '$forbidden'",
                rule.onAllNodesWithText(forbidden, substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty(),
            )
        }
    }

    @Test
    fun bottomBarNavigatesToWorkspaceSignalsVirtualAndMore() {
        rule.setContent { FotApp(uiState = FotUiState()) }
        rule.waitForIdle()

        rule.onNodeWithTag("bottom_nav_workspace").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Trading Workspace").assertExists()
        rule.onNodeWithTag("workspace_chart_area").assertExists()

        rule.onNodeWithTag("bottom_nav_signals").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Signal Center").assertExists()

        rule.onNodeWithTag("bottom_nav_virtual").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Virtual Trading").assertExists()

        rule.onNodeWithTag("bottom_nav_more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("more_list").assertExists()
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
    fun moreHubOpensWorkspaceAndChartViaCatalogueRows() {
        rule.setContent { FotApp(uiState = FotUiState()) }
        rule.waitForIdle()
        rule.onNodeWithTag("bottom_nav_more").performClick()
        rule.waitForIdle()

        rule.onNodeWithTag("more_list").performScrollToNode(hasTestTag("more_screen_SCR-02"))
        rule.onNodeWithTag("more_screen_SCR-02").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("workspace_chart_area").assertExists()

        rule.onNodeWithTag("bottom_nav_more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("more_list").performScrollToNode(hasTestTag("more_screen_SCR-03"))
        rule.onNodeWithTag("more_screen_SCR-03").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Institutional Chart").assertExists()
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-mdpi")
class TabletShellTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun expandedWidthUsesNavigationRailInsteadOfBottomBar() {
        rule.setContent { FotApp(uiState = FotUiState()) }
        rule.waitForIdle()
        assertTrue(
            "Bottom bar must be absent at expanded width",
            rule.onAllNodesWithTag("bottom_nav_dashboard").fetchSemanticsNodes().isEmpty(),
        )
        rule.onNodeWithContentDescription("Research tab").assertExists()
        rule.onNodeWithContentDescription("Risk tab").assertExists()
        rule.onNodeWithContentDescription("Workspace tab").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Trading Workspace").assertExists()
        rule.onNodeWithTag("workspace_watchlist_pane").assertExists()
        rule.onNodeWithTag("workspace_plan_pane").assertExists()
        rule.onNodeWithTag("workspace_bottom_pane").assertExists()
    }
}
