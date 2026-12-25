package com.fot.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.p23.agent.loop.AgentModel
import com.fot.core.p23.agent.loop.AgentPrompt
import com.fot.core.p23.agent.loop.AgentReply
import com.fot.core.p23.agent.loop.AgentTaskState
import com.fot.core.p23.agent.loop.ModelCall
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.core.p23.qx.mission.MissionState
import com.fot.feature.autonomous.AgentPrice
import com.fot.feature.autonomous.AiConnection
import com.fot.feature.autonomous.AiPrice
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.MasterAiContent
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.TerminalController
import java.math.BigDecimal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** What Master AI writes down for the owner: a mission and a download. Neither starts before the owner taps. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class AiProposalsUiTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    @get:Rule val temp = TemporaryFolder()

    private val script = ArrayDeque<(AgentPrompt) -> ModelCall>()
    private fun call(tool: String, args: String = "{}") = ModelCall(tool, Json.parseToJsonElement(args) as JsonObject)
    private val connection = AiConnection(
        price = { _, _ -> AiPrice.None("not used") }, mission = { _, _ -> QxDiscoveryResult.Blocked("not used") },
        agent = { model, requests, _ ->
            AgentPrice.Offer(model, "Test provider", requests, BigDecimal("0.30"), nativeCalls = true) {
                object : AgentModel {
                    override fun ask(requestId: String, prompt: AgentPrompt): AgentReply = AgentReply.Calls(listOf(script.removeFirst()(prompt)), BigDecimal("0.01"))
                    override fun cancel() = Unit
                }
            }
        },
    )
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 60_000_000_000L
        while (!done()) {
            assertTrue("timed out: $what", System.nanoTime() < end)
            ShadowLooper.idleMainLooper()
            Thread.sleep(5)
        }
        rule.waitForIdle()
    }
    private fun text(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text

    @Test fun aMissionAndADownloadWaitForTheOwner() {
        val dir = temp.newFolder()
        val c = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
        val dataset = c.importTestGold(9_000, seed = 4)
        c.chat.connection = connection
        c.chat.changeSettings(c.chat.settings.with("vendor/model", "2.50"))
        var section by mutableStateOf<QuantDestination?>(null)
        rule.setContent { if (section == null) MasterAiContent(c, onOpenChart = {}, onSection = { section = it }) else QuantOsScreen(controller = c) }
        rule.waitForIdle()
        c.chat.send("Why do levels break?")
        until("the first answer") { !c.chat.busy && c.chat.messages.lastOrNull()?.fromOwner == false }
        val q = c.chat.messages.first { it.fromOwner }.id
        click("chat_task_$q")
        until("the offer") { c.chat.tasks.offer != null }
        rule.onNode(hasText("It cannot start a mission or a download", substring = true)).assertExists()

        script += { _ -> call("FindTools", """{"query":"write down a mission, suggest a download"}""") }
        script += { _ -> call("CreateMission", """{"dataset":"$dataset","idea":"Find why levels break","rules":1,"tries":0,"minutes":5}""") }
        script += { _ -> call("SuggestDownload", """{"asset":"ETHUSDT","barSize":"4H","from":"2024-01","to":"2024-02"}""") }
        script += { p -> assertTrue(p.user, "WAITS_FOR_OWNER" in p.user); call("Finish", """{"answer":"A mission and a download wait for you.","cites":["E1","E2"]}""") }
        script += { _ -> call("Verdict", """{"holds":true}""") }
        click("chat_task_start")
        until("the end of the task") { c.chat.messages.last().taskId.isNotEmpty() || c.chat.tasks.of(q)?.state == AgentTaskState.PAUSED || c.chat.tasks.notice != null }
        val done = c.chat.tasks.of(q)!!
        assertEquals("${c.chat.tasks.notice} ${done.message} ${done.notes}", AgentTaskState.DONE, done.state)
        val m = c.missions.single()
        assertTrue(m.waitsForOwner && m.proposedBy == "Master AI" && !c.missionRunning)
        assertNull("the page of the owner did not change", c.mission)
        assertNull("nothing is loaded", c.archiveProgress)
        assertFalse(c.suggestedDownload!!.termsAccepted)

        // The download: the form is filled, and the terms are not accepted.
        click("chat_task_download")
        assertEquals(QuantDestination.RESEARCH_DATA, section)
        rule.runOnIdle { c.selectDestination(QuantDestination.RESEARCH_DATA) }
        rule.waitForIdle()
        rule.onNodeWithTag("archive_suggested").assertExists()
        assertEquals(listOf("ETHUSDT", "2024-01", "2024-02"), listOf(text("archive_symbol"), text("archive_from"), text("archive_to")))
        rule.onNodeWithTag("archive_terms").assert(hasStateDescription("Not selected"))
        click("archive_start")
        until("the refusal") { c.lastArchiveOutcome != null }
        rule.onNodeWithTag("archive_result").assertExists()
        assertNull("the owner answered the proposal", c.suggestedDownload)

        // The mission: what was written down is shown before the start.
        rule.runOnIdle { section = null }
        rule.waitForIdle()
        click("chat_task_mission_${m.id}")
        rule.runOnIdle { c.selectDestination(QuantDestination.DISCOVERY) }
        rule.waitForIdle()
        rule.onNodeWithTag("mission_proposal").assertExists()
        rule.onNode(hasText("Nothing has run", substring = true)).assertExists()
        rule.onNode(hasText("Start")).assertExists()
        assertEquals(MissionState.READY, c.mission!!.state)
        click("mission_continue")
        until("the end of the mission") { !c.missionRunning && c.mission?.state?.finished == true }
        assertEquals("${c.mission!!.message}", MissionState.COMPLETE, c.mission!!.state)
        rule.onNodeWithTag("mission_proposal").assertDoesNotExist()
        assertTrue("- Written down by Master AI, started by the owner" in c.mission!!.report)
    }
}
