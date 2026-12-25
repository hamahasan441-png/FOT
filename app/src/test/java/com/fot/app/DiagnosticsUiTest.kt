package com.fot.app

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.common.HandledErrors
import com.fot.core.designsystem.perf.FotFrames
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.qx.mission.PhoneHeat
import com.fot.core.p23.qx.mission.PhoneState
import com.fot.core.p23.qx.mission.ResourceProfile
import com.fot.core.p23.qx.mission.ScreenRate
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantSettingsSections
import com.fot.feature.autonomous.SettingsCategory
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDisplayManager
import java.io.File

/** Settings show what was measured, and the resource profile has an effect. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class DiagnosticsUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val temp = TemporaryFolder()

    @After fun forget() { FotFrames.meter.clear(); HandledErrors.clear() }

    private fun controller(dir: File) = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun show(c: AutonomousController, category: SettingsCategory) {
        rule.setContent { FotTheme { Column { QuantSettingsSections(c, startOpen = setOf(category)) } } }
        rule.waitForIdle()
    }
    private fun selected(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription) == "Selected"

    @Test
    fun theOwnerSeesAndCopiesWhatWasMeasured() {
        val meter = FotFrames.meter.apply { clear(); screenHz = 120f }
        repeat(99) { meter.add(0, 5_000_000, null, false) }
        meter.add(0, 40_000_000, null, true)
        show(controller(temp.newFolder()), SettingsCategory.ABOUT)
        rule.onNode(hasText("120 Hz, 8.33 ms for a frame", substring = true)).assertExists()
        assertTrue("one of a hundred was late", rule.onAllNodes(hasText("1 (1.0 %)", substring = true)).fetchSemanticsNodes().isNotEmpty())
        click("diagnostics_copy")
        val text = (rule.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip!!.getItemAt(0).text.toString()
        assertTrue(text, "95 % were ready in: 5.0 ms" in text && "Slowest: 40.0 ms" in text && "While the chart moves\nNot measured" in text)
        click("diagnostics_clear")
        rule.onAllNodes(hasText("Not measured yet", substring = true)).fetchSemanticsNodes().let { assertEquals("${it.size}", 2, it.size) }
    }

    @Test
    fun anErrorThatTheAppSurvivedIsShownAndCopied() {
        HandledErrors.clear()
        show(controller(temp.newFolder()), SettingsCategory.ABOUT)
        rule.onNodeWithTag("diagnostics_no_errors").assertExists()
        repeat(2) { HandledErrors.note("Journal of the research", java.io.IOException("disk is full")) }
        rule.waitUntil(10_000) { rule.onAllNodes(hasText("disk is full", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasText("IOException, disk is full (2 times)", substring = true)).assertExists()
        click("diagnostics_copy")
        val text = (rule.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip!!.getItemAt(0).text.toString()
        assertTrue(text, "Journal of the research: IOException, disk is full (2 times)" in text)
        click("diagnostics_clear")
        rule.onNodeWithTag("diagnostics_no_errors").assertExists()
    }

    @Test
    fun theProfileIsSavedAndCountsAtOnce() {
        val dir = temp.newFolder()
        val c = controller(dir)
        show(c, SettingsCategory.RESEARCH)
        assertTrue(selected("power_profile_balanced"))
        click("power_profile_omega")
        assertEquals(ResourceProfile.OMEGA, c.power.pace)
        assertEquals("the next start of the app knows it", ResourceProfile.OMEGA, controller(dir).power.rules.profile)
        rule.onNodeWithTag("power_slowed").assertDoesNotExist()
    }

    @Test
    fun aWarmPhoneGetsTheSmallestProfileAndTheOwnerIsTold() {
        val c = controller(temp.newFolder())
        c.power.phone = { PhoneState(heat = PhoneHeat.WARM) }
        show(c, SettingsCategory.RESEARCH)
        rule.waitUntil(10_000) { c.power.pace == ResourceProfile.ECO }
        rule.waitForIdle()
        rule.onNodeWithTag("power_slowed").assertExists()
        assertEquals("the choice of the owner stays", ResourceProfile.BALANCED, c.power.rules.profile)
        c.power.phone = { PhoneState() }
        c.power.look()
        assertEquals(ResourceProfile.BALANCED, c.power.pace)
    }

    @Test
    fun theScreenIsAskedForTheRateOfTheProfile() {
        fun mode(id: Int, height: Int, hz: Float) = ShadowDisplayManager.ModeBuilder.modeBuilder(id).setWidth(824).setHeight(height).setRefreshRate(hz).build()
        fun asked(rate: ScreenRate): Float { askForRate(rule.activity, rate); return rule.activity.window.attributes.preferredRefreshRate }
        assertEquals("a screen that names no rates stays with Android", 0f, asked(ScreenRate.FASTEST), 0f)
        ShadowDisplayManager.setSupportedModes(0, mode(0, 1830, 60f), mode(1, 1830, 90f), mode(2, 1830, 120f), mode(3, 915, 144f))
        assertEquals("not the one with fewer pixels", 120f, asked(ScreenRate.FASTEST), 0f)
        assertEquals(60f, asked(ScreenRate.SAVING), 0f)
        assertEquals(0f, asked(ScreenRate.SYSTEM), 0f)
    }
}
