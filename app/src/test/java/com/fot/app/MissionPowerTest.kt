package com.fot.app

import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.testing.TestListenableWorkerBuilder
import com.fot.core.model.layout.LayoutStore
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStore
import com.fot.core.p23.qx.mission.PhoneHeat
import com.fot.core.p23.qx.mission.PhoneState
import com.fot.core.p23.qx.mission.ResourceProfile
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.autonomous.QuantSettingsSections
import com.fot.feature.autonomous.readPhone
import com.fot.feature.workspace.terminal.TerminalController
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** A mission waits for the phone, goes on by itself and survives the end of the app. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class MissionPowerTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    @After fun dropStores() = LayoutStore.dropSharedInstances()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val noModel = { _: com.fot.core.p23.qx.QxDirectIdea, _: String -> QxDiscoveryResult.Blocked("no model") }
    private fun controller(dir: File) = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true).apply {
        power.checkEveryMs = 50
        selectDestination(QuantDestination.DISCOVERY)
    }
    private fun click(tag: String) = rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
    private fun waitUntil(condition: () -> Boolean) = rule.waitUntil(timeoutMillis = 60_000) { mainTurn(); condition() }

    /** Android runs a worker beside the main thread, which the worker needs. */
    private fun work(): ListenableWorker.Result {
        val end = AtomicReference<ListenableWorker.Result?>()
        thread { end.set(runBlocking { TestListenableWorkerBuilder<MissionWorker>(context).build().doWork() }) }
        waitUntil { end.get() != null }
        return end.get()!!
    }

    @Test
    fun aHotPhoneHoldsTheMissionAndItGoesOnByItself() {
        val c = controller(temp.newFolder())
        c.importTestGold(5_000, seed = 4)
        var heat = PhoneHeat.HOT
        var askedAndroid = 0
        c.power.phone = { PhoneState(batteryPercent = 80, heat = heat) }
        c.power.finishLater = { askedAndroid++ }
        val priorities = java.util.Collections.synchronizedList(ArrayList<Int>())
        c.power.threadPriority = { { nice -> priorities += nice } }
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        rule.onNodeWithTag("mission_text").performTextInput("Gold M5: find a trend rule")
        click("mission_rules_1")
        click("mission_start")
        waitUntil { !c.missionRunning && c.mission?.state == MissionState.WAITS }
        rule.waitForIdle()
        rule.onNode(hasText("cooled down", substring = true)).assertExists()
        assertTrue(c.missionWaiting)
        heat = PhoneHeat.WARM
        Thread.sleep(200)
        assertTrue("warm is not cool", c.missionWaiting)
        heat = PhoneHeat.NORMAL
        waitUntil { c.mission?.state == MissionState.COMPLETE && !c.missionActive }
        assertEquals("one request for each start", 2, askedAndroid)
        assertEquals("a hot phone gets the smallest profile", ResourceProfile.ECO.researchNice, priorities.first())
        assertTrue("$priorities", ResourceProfile.BALANCED.researchNice in priorities)
        assertEquals("the thread gets its priority back", 0, priorities.last())
    }

    @Test
    fun theOwnerCanEndTheWaiting() {
        val dir = temp.newFolder()
        val c = controller(dir)
        c.importTestGold(5_000, seed = 4)
        c.power.phone = { PhoneState(batteryPercent = 3) }
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        rule.onNodeWithTag("mission_text").performTextInput("Gold M5: find a trend rule")
        click("mission_start")
        waitUntil { !c.missionRunning && c.mission?.state == MissionState.WAITS }
        rule.waitForIdle()
        click("mission_pause")
        waitUntil { c.mission?.state == MissionState.PAUSED }
        c.power.phone = { PhoneState(batteryPercent = 100, charging = true) }
        Thread.sleep(200)
        assertFalse(c.missionActive)
        assertFalse("a new start of the app respects it", controller(dir).resumeMission(noModel))
    }

    @Test
    fun theWorkerGoesOnWithAMissionAfterTheAppEnded() {
        val app = FotControllers.shared(context)
        assertSame("a second activity finds the same research", app, FotControllers.shared(context))
        app.autonomous.importTestGold(5_000, seed = 4)
        // The first app is killed while it waits for the phone.
        app.autonomous.power.phone = { PhoneState(heat = PhoneHeat.HOT) }
        app.autonomous.power.finishLater = {}
        app.autonomous.power.checkEveryMs = 600_000
        rule.setContent { QuantOsScreen(controller = app.autonomous.apply { selectDestination(QuantDestination.DISCOVERY) }) }
        rule.waitForIdle()
        rule.onNodeWithTag("mission_text").performTextInput("Gold M5: find a trend rule")
        click("mission_rules_1")
        click("mission_start")
        waitUntil { app.autonomous.missionWaiting }
        assertTrue("the phone still needs a rest", work() is ListenableWorker.Result.Retry)
        LayoutStore.dropSharedInstances()

        val again = FotControllers.shared(context)
        assertNotSame(app, again)
        again.autonomous.power.phone = { PhoneState(batteryPercent = 90) }
        again.autonomous.power.finishLater = {}
        assertTrue(work() is ListenableWorker.Result.Success)
        assertEquals(MissionState.COMPLETE, MissionStore(File(context.filesDir, "fot/p2.2/qx-missions")).all()!!.single().state)
    }

    @Test
    fun theWorkWaitsForBatteryAndStorage() {
        val scheduled = MissionWork.request(true, "future", 120_000L).workSpec
        assertEquals(120_000L, scheduled.initialDelay)
        assertEquals("future", scheduled.input.getString(MissionWorker.SCHEDULED_ID))
        assertEquals(NetworkType.CONNECTED, scheduled.constraints.requiredNetworkType)
        val constraints = MissionWork.request(needsNetwork = false).workSpec.constraints
        assertTrue(constraints.requiresBatteryNotLow() && constraints.requiresStorageNotLow())
        assertEquals(NetworkType.NOT_REQUIRED, constraints.requiredNetworkType)
        assertEquals(NetworkType.CONNECTED, MissionWork.request(needsNetwork = true).workSpec.constraints.requiredNetworkType)
    }

    @Test
    fun theSettingsAreSavedAndShowThePhone() {
        @Suppress("DEPRECATION")
        context.sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, 30).putExtra(BatteryManager.EXTRA_SCALE, 200)
            .putExtra(BatteryManager.EXTRA_PLUGGED, 0).putExtra(BatteryManager.EXTRA_TEMPERATURE, 470))
        val phone = readPhone(context)
        assertEquals(15, phone.batteryPercent)
        assertEquals(PhoneHeat.HOT, phone.heat)
        assertNotNull(phone.freeBytes)
        val dir = temp.newFolder()
        val c = controller(dir)
        c.power.phone = { phone.copy(heat = PhoneHeat.NORMAL) }
        rule.setContent { androidx.compose.foundation.layout.Column { QuantSettingsSections(c) } }
        waitUntil { rule.waitForIdle(); runCatching { rule.onNodeWithTag("power_hold").assertExists() }.isSuccess }
        click("power_battery_40")
        click("power_background")
        click("power_storage_5")
        rule.waitForIdle()
        val saved = controller(dir).power.rules
        assertEquals(40, saved.minBattery)
        assertFalse(saved.inBackground)
        assertEquals(5_000_000_000L, saved.maxDatasetBytes)
    }
}
