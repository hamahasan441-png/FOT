package com.fot.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.FotDataState
import com.fot.feature.intelligence.AiIntelligenceScreen
import com.fot.feature.intelligence.RiskDashboardScreen
import com.fot.feature.settings.SettingsScreen
import com.fot.feature.workspace.WorkspaceScreen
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
class AccessibilityAndStatesTest {
    @get:Rule
    val rule = createComposeRule()

    private fun assertTagPresent(tag: String) {
        val nodes = rule.onAllNodesWithTag(tag).fetchSemanticsNodes()
        assertTrue("Expected at least one node with testTag '$tag'", nodes.isNotEmpty())
    }

    @Test
    fun aiIntelligenceRendersDistinctLoadingEmptyErrorUnavailableAndOfflineStates() {
        var state by mutableStateOf(FotDataState.LOADING)
        rule.setContent {
            FotTheme { AiIntelligenceScreen(state = state) }
        }
        rule.waitForIdle()
        assertTagPresent("state_loading")

        rule.runOnIdle { state = FotDataState.EMPTY }
        rule.waitForIdle()
        assertTagPresent("state_empty")

        rule.runOnIdle { state = FotDataState.ERROR }
        rule.waitForIdle()
        assertTagPresent("state_error")
        rule.onNodeWithText("Could not load this section").assertExists()
        rule.onNodeWithText("Retry").assertExists()

        rule.runOnIdle { state = FotDataState.UNAVAILABLE }
        rule.waitForIdle()
        assertTagPresent("state_unavailable")

        rule.runOnIdle { state = FotDataState.OFFLINE }
        rule.waitForIdle()
        rule.onNodeWithTag("state_offline").assertExists()
        rule.onNodeWithTag("state_offline").assertIsDisplayed()

        rule.runOnIdle { state = FotDataState.CONTENT }
        rule.waitForIdle()
        rule.onNodeWithTag("state_offline").assertDoesNotExist()
    }

    @Test
    fun workspaceSmokeTestShowsSyntheticChartAndNonExecutablePlanTab() {
        rule.setContent { FotTheme { WorkspaceScreen() } }
        rule.waitForIdle()
        rule.onNodeWithText("Trading Workspace").assertExists()
        rule.onNodeWithTag("workspace_chart_area").assertExists()
        assertTrue(
            "Workspace must carry visible DEMO/synthetic labelling",
            rule.onAllNodesWithText("DEMO", substring = true).fetchSemanticsNodes().isNotEmpty(),
        )

        rule.onNodeWithTag("workspace_tab_1").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("trade_plan").assertExists()
        rule.onNodeWithTag("review_trade_plan").assertIsNotEnabled()
        rule.onNodeWithTag("review_disabled_reason").assertExists()
    }

    @Test
    fun riskDashboardSwitchesFromHeatmapToExposureTable() {
        rule.setContent { FotTheme { RiskDashboardScreen() } }
        rule.waitForIdle()
        rule.onNodeWithTag("risk_heatmap_toggle").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("risk_exposure_table").assertExists()
    }

    @Test
    fun settingsShowsNoLoginIdentityBoundaryAndChangesHighContrast() {
        var appearance by mutableStateOf(FotAppearance.OBSIDIAN_DARK)
        val instrument = SyntheticFixtures.defaultInstrument
        rule.setContent {
            FotTheme(appearance = appearance) {
                SettingsScreen(
                    appearance = appearance,
                    onAppearanceChange = { appearance = it },
                    defaultInstrument = instrument,
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("settings_identity_card").assertExists()
        rule.onNodeWithText("FOT has no email/password login", substring = true).assertExists()
        rule.onNodeWithText("LOCAL_MOCK", substring = true).assertExists()

        rule.onNodeWithTag("appearance_HIGH_CONTRAST").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(FotAppearance.HIGH_CONTRAST, appearance)

        // Selector exposes labelled semantics; the Material3 dropdown popup is not exercised in Robolectric.
        rule.onNodeWithTag("instrument_selector").performScrollTo().assertExists()
        rule.onNodeWithTag("instrument_selector")
            .assertContentDescriptionContains("Instrument: EUR/USD, FX. Opens selector.")
    }
}
