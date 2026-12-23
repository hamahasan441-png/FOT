package com.fot.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.fot.core.designsystem.components.FotStatefulScrollScreen
import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.FotDataState
import com.fot.core.model.Timeframe
import com.fot.feature.settings.PreferencesSections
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
    fun aScreenShowsDistinctLoadingEmptyErrorUnavailableAndOfflineStates() {
        var state by mutableStateOf(FotDataState.LOADING)
        rule.setContent {
            FotTheme {
                FotStatefulScrollScreen(
                    title = "Title", subtitle = "Subtitle", state = state, emptyTitle = "Nothing here", emptyMessage = "No entry yet.",
                    unavailableReason = "Not available on this device.", loadingLabels = listOf("First", "Second"),
                ) { degraded -> Text(if (degraded) "Old content" else "Content") }
            }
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
        rule.onNodeWithText("Content").assertExists()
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
    fun preferencesChangeToHighContrastAndNameTheInstrument() {
        var appearance by mutableStateOf(FotAppearance.OBSIDIAN_DARK)
        val instrument = SyntheticFixtures.defaultInstrument
        rule.setContent {
            FotTheme(appearance = appearance) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    PreferencesSections(
                        appearance = appearance, onAppearanceChange = { appearance = it }, reduceMotion = false, onReduceMotionChange = {},
                        workspaceLayout = "AUTO", onWorkspaceLayoutChange = {}, defaultInstrument = instrument, onDefaultInstrumentChange = {},
                        defaultTimeframe = Timeframe.H1, onDefaultTimeframeChange = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("appearance_HIGH_CONTRAST").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(FotAppearance.HIGH_CONTRAST, appearance)

        // Selector exposes labelled semantics; the Material3 dropdown popup is not exercised in Robolectric.
        rule.onNodeWithTag("instrument_selector").performScrollTo().assertExists()
        rule.onNodeWithTag("instrument_selector")
            .assertContentDescriptionContains("Instrument: EUR/USD, FX. Opens selector.")
    }
}
