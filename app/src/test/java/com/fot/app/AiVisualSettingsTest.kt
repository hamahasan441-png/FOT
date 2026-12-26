package com.fot.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.autonomous.live.AiVisualSettings
import com.fot.core.autonomous.live.CursorColors
import com.fot.core.autonomous.live.CursorCount
import com.fot.core.autonomous.live.ResearchPace
import com.fot.core.designsystem.theme.FotTheme
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantSettingsSections
import com.fot.feature.autonomous.SettingsCategory
import com.fot.feature.workspace.terminal.TerminalController
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Every choice about live research reaches the live view and is there after a restart. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class AiVisualSettingsTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private fun controller(dir: File) = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }

    @Test
    fun everyChoiceCountsAtOnceAndAfterARestart() {
        val dir = temp.newFolder()
        val c = controller(dir)
        var still = false
        rule.setContent { FotTheme { Column(Modifier.verticalScroll(rememberScrollState())) {
            QuantSettingsSections(c, startOpen = setOf(SettingsCategory.AI_VISUAL), reduceMotion = still, onReduceMotionChange = { still = it })
        } } }
        rule.waitForIdle()
        assertEquals(AiVisualSettings(), c.research.settings)
        listOf("open_chart", "camera", "clean_up", "trades", "windows", "findings", "cursor_count_TWO", "cursor_colors_ONE", "pace_FAST", "reduce_motion").forEach { click("visual_$it") }
        val chosen = AiVisualSettings(openChart = false, camera = false, cleanUp = false, trades = false, windows = false, findings = false,
            cursorCount = CursorCount.TWO, cursorColors = CursorColors.ONE, pace = ResearchPace.FAST)
        assertEquals(chosen, c.research.settings)
        assertTrue(still)
        assertEquals("after a restart", chosen, controller(dir).research.settings)

        // What has no effect without its parent is not offered.
        click("visual_cursors")
        rule.onNodeWithTag("visual_cursor_count_ONE").assertDoesNotExist()
        rule.onNodeWithTag("visual_cursor_colors_ONE").assertDoesNotExist()
        click("visual_live")
        rule.onNodeWithTag("visual_camera").assertDoesNotExist()
        rule.onNodeWithTag("visual_pace_FAST").assertDoesNotExist()
        rule.onNodeWithTag("visual_reduce_motion").assertExists()
        assertEquals(chosen.copy(cursors = false, liveView = false), controller(dir).research.settings)
    }

    @Test
    fun theBrokersSayWhatIsMissingAndOfferNoConnection() {
        val c = controller(temp.newFolder())
        rule.setContent { FotTheme { Column(Modifier.verticalScroll(rememberScrollState())) { QuantSettingsSections(c, startOpen = setOf(SettingsCategory.ABOUT)) } } }
        rule.waitForIdle()
        rule.onNodeWithTag("broker_jforex").assert(hasAnyDescendant(hasText("Available: login, live bid and ask, past bars, list of instruments", substring = true)))
            .assert(hasAnyDescendant(hasText("Off in this app: balance, equity and margin", substring = true)))
        rule.onNodeWithTag("broker_dukascopy.binary").assert(hasAnyDescendant(hasText("Not supported: login", substring = true)))
        rule.onNodeWithTag("broker_rithmic").assert(hasAnyDescendant(hasText("Blocked: login", substring = true))).assert(hasAnyDescendant(hasText("conformance test", substring = true)))
        listOf("broker_jforex", "broker_dukascopy.binary", "broker_rithmic").forEach {
            rule.onNodeWithTag(it).assert(hasAnyDescendant(hasText("Off in this app: orders with real money")))
            rule.onNodeWithTag(it).assert(hasAnyDescendant(hasClickAction()).not())
        }
    }
}
