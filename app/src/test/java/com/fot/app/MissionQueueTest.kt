package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.fot.core.model.layout.LayoutStore
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionTurn
import com.fot.core.p23.qx.mission.PhoneState
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The owner lines up missions. The next one starts when the running one ends, and a pause of the owner holds all of them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class MissionQueueTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    @After fun dropStores() = LayoutStore.dropSharedInstances()

    private val noModel = { _: com.fot.core.p23.qx.QxDirectIdea, _: String -> QxDiscoveryResult.Blocked("no model") }
    private fun controller(dir: File) = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true).apply {
        power.checkEveryMs = 50
        selectDestination(QuantDestination.DISCOVERY)
    }
    private fun click(tag: String) = rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
    private fun count(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().size
    private fun waitUntil(condition: () -> Boolean) = rule.waitUntil(timeoutMillis = 90_000) { mainTurn(); condition() }
    private fun another(text: String) {
        click("work_another")
        rule.waitForIdle()
        write(text)
        waitUntil { count("mission_start") == 0 }
        rule.waitForIdle()
    }
    private fun write(text: String) { rule.onNodeWithTag("mission_text").performTextInput(text); click("mission_rules_1"); click("mission_start") }

    @Test
    fun theNextMissionStartsWhenTheRunningOneEnds() {
        val c = controller(temp.newFolder())
        c.importTestGold(9_000, seed = 4)
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        rule.onNodeWithTag("work_empty").assertExists()
        write("Gold M5: find a trend rule")
        waitUntil { c.missionRunning }
        assertTrue(c.missionRunning)
        rule.waitForIdle()
        val first = c.mission!!.id
        rule.onNodeWithTag("work_state_$first").assert(hasAnyDescendant(hasText("Works")))

        click("work_another")
        rule.waitForIdle()
        rule.onNode(hasText("Start after the running one")).assertExists()
        write("Gold M5: find why support levels break")
        waitUntil { c.missions.any { it.id != first && (it.queued || it.state != MissionState.READY) } }
        val second = c.missions.first { it.id != first }.id
        waitUntil { !c.missionActive && c.missions.size == 2 && c.missions.all { it.state == MissionState.COMPLETE } }
        assertTrue("the second one is on the screen now", c.mission!!.id == second)
        rule.waitForIdle()
        rule.onNodeWithTag("work_empty").assertExists()
    }

    @Test
    fun aPauseOfTheOwnerHoldsTheQueueAlsoAfterARestart() {
        val dir = temp.newFolder()
        val c = controller(dir)
        c.importTestGold(5_000, seed = 4)
        // An empty battery lets the first mission wait, so nothing here depends on how fast this computer is.
        c.power.phone = { PhoneState(batteryPercent = 3) }
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        write("Gold M5: find a trend rule")
        waitUntil { c.missionWaiting }
        val first = c.mission!!.id
        another("Gold M5: find why support levels break")
        waitUntil { c.missions.count { it.queued } == 1 }
        rule.waitForIdle()
        val second = c.missions.first { it.queued }.id
        rule.onNodeWithTag("work_state_$second").assert(hasAnyDescendant(hasText("Has a place in the queue")))
        click("work_turn_last_$second")
        waitUntil { c.missions.first { it.id == second }.turn == MissionTurn.LAST }

        click("mission_pause")
        waitUntil { c.missions.first { it.id == first }.state == MissionState.PAUSED }
        rule.waitForIdle()
        rule.onNodeWithTag("work_held").assertExists()
        c.power.phone = { PhoneState(batteryPercent = 100, charging = true) }
        assertFalse(c.missionActive)
        assertFalse("a new start of the app keeps the pause", controller(dir).resumeMission(noModel))

        click("work_go_on")
        waitUntil { !c.missionActive && c.missions.first { it.id == second }.state == MissionState.COMPLETE }
        assertEquals("the paused one stays where it is", MissionState.PAUSED, c.missions.first { it.id == first }.state)
        rule.waitForIdle()
        assertEquals(0, count("work_held"))
        click("work_cancel_$first")
        rule.waitForIdle()
        assertEquals("a question comes first", MissionState.PAUSED, c.missions.first { it.id == first }.state)
    }

    @Test
    fun aQueuedMissionStartsAfterARestartAndCanLeaveTheQueue() {
        val dir = temp.newFolder()
        val c = controller(dir)
        c.importTestGold(5_000, seed = 4)
        c.power.phone = { PhoneState(batteryPercent = 3) }
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        write("Gold M5: find a trend rule")
        waitUntil { c.missionWaiting }
        val first = c.mission!!.id
        another("Gold M5: find why support levels break")
        another("Gold M5: find how often highs hold")
        waitUntil { c.missions.count { it.queued } == 2 }
        rule.waitForIdle()
        val out = c.missions.filter { it.queued }.maxBy { it.createdAtMs }.id
        click("work_out_$out")
        waitUntil { c.missions.count { it.queued } == 1 }
        rule.waitForIdle()
        rule.onNodeWithTag("work_state_$out").assert(hasAnyDescendant(hasText("Rests")))
        val next = c.missions.first { it.queued }.id

        // The app ends here. The new one has a full battery.
        val again = controller(dir)
        again.resumeMissionLater(noModel)
        waitUntil { !again.missionActive && again.missions.count { it.state == MissionState.COMPLETE } == 2 }
        assertEquals(setOf(first, next), again.missions.filter { it.state == MissionState.COMPLETE }.map { it.id }.toSet())
        assertEquals(MissionState.READY, again.missions.first { it.id == out }.state)
    }
}
