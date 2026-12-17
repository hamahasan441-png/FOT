package com.fot.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Roborazzi screenshots for the V4 views inside the existing AI Intelligence destination. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class V4ScreenshotsTest {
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
    fun shot_v4CommandCenterDesktop() {
        val c = controller()
        c.selectDestination(QuantDestination.AI_INTELLIGENCE)
        c.runV4Cycle()
        assertTrue(c.latestV4Report != null)
        rule.captureFot("v4_command_center_desktop") { QuantOsScreen(controller = c, onBack = {}) }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
    fun shot_v4CommandCenterPhone() {
        val c = controller()
        c.selectDestination(QuantDestination.AI_INTELLIGENCE)
        c.runV4Cycle()
        assertTrue(c.latestV4Report != null)
        rule.captureFot("v4_command_center_phone") { QuantOsScreen(controller = c, onBack = {}) }
        assertTrue(rule.onAllNodesWithText("LIVE", substring = false).fetchSemanticsNodes().isEmpty())
    }
}
