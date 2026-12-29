package com.fot.app

import com.fot.feature.autonomous.MasterAiContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.fot.core.charts.activity.ActivityEnd
import com.fot.core.charts.activity.StepState
import com.fot.core.p23.agent.loop.AgentModel
import com.fot.core.p23.agent.loop.AgentPrompt
import com.fot.core.p23.agent.loop.AgentReply
import com.fot.core.p23.agent.loop.AgentTaskState
import com.fot.core.p23.agent.loop.ModelCall
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.feature.autonomous.AgentPrice
import com.fot.feature.autonomous.AiConnection
import com.fot.feature.autonomous.AiPrice
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.TerminalController
import java.io.File
import java.math.BigDecimal
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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

/** A task of Master AI from the question to the answer, with the real tools of the app and a model that follows a script. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class MasterAiTaskTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    @get:Rule val temp = TemporaryFolder()

    private val prompts = java.util.Collections.synchronizedList(ArrayList<AgentPrompt>())
    private val priced = ArrayList<Int>()
    private var opened = 0
    private var script = ArrayDeque<(AgentPrompt) -> ModelCall>()

    private fun call(tool: String, args: String = "{}") = ModelCall(tool, Json.parseToJsonElement(args) as JsonObject)

    private val connection = AiConnection(
        price = { _, _ -> AiPrice.None("not used") }, mission = { _, _ -> QxDiscoveryResult.Blocked("not used") },
        agent = { model, requests, _ ->
            priced += requests
            AgentPrice.Offer(model, "Test provider", requests, BigDecimal("0.03") * requests.toBigDecimal(), nativeCalls = true) {
                opened++
                object : AgentModel {
                    override fun ask(requestId: String, prompt: AgentPrompt): AgentReply {
                        prompts += prompt
                        return AgentReply.Calls(listOf(script.removeFirst()(prompt)), BigDecimal("0.01"))
                    }
                    override fun cancel() = Unit
                }
            }
        },
    )

    private fun controller(dir: File) = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true).also { it.chat.connection = connection }
    private fun show(c: AutonomousController) { rule.setContent { if (c.destination == QuantDestination.KNOWLEDGE) QuantOsScreen(controller = c) else MasterAiContent(c) }; rule.waitForIdle() }
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun waitUntil(condition: () -> Boolean) { rule.waitUntil(timeoutMillis = 60_000) { mainTurn(); condition() }; rule.waitForIdle() }

    private fun question(c: AutonomousController): Long {
        rule.onNodeWithTag("chat_input").performTextInput("What is the trend?")
        click("chat_send")
        waitUntil { !c.chat.busy && c.chat.messages.lastOrNull()?.fromOwner == false }
        return c.chat.messages.first { it.fromOwner }.id
    }

    private val finish = { p: AgentPrompt -> call("Finish", """{"answer":"The bias is ${p.user.lines().first { it.startsWith("bias: ") }.substringAfter(": ")}.","cites":["E1"],"missing":"News"}""") }
    private val accept = { _: AgentPrompt -> call("Verdict", """{"holds":true}""") }

    @Test
    fun theModelWorksWithToolsAfterTheOwnerAgreed() {
        val dir = temp.newFolder()
        val c = controller(dir)
        show(c)
        assertNull(c.terminal.activity())
        rule.onNodeWithTag("master_ai_state").assertTextEquals("Ready for your question")
        val q = question(c)
        assertEquals(listOf("Reads the bars of the chart" to StepState.DONE), c.terminal.activity()!!.steps.map { it.text to it.state })
        rule.onNodeWithTag("chat_task_$q").assertDoesNotExist()
        c.chat.changeSettings(c.chat.settings.with("vendor/model", "2.50"))
        rule.waitForIdle()
        click("chat_task_$q")
        waitUntil { c.chat.tasks.offer != null }
        rule.onNodeWithTag("chat_task_offer").assertExists()
        rule.onNode(hasText("Your note about yourself goes there too.", substring = true)).assertDoesNotExist()
        // The offer says at once what a change of the settings adds to it.
        rule.runOnIdle { c.chat.changeSettings(c.chat.settings.copy(about = "I trade in the London session.")) }
        rule.waitForIdle()
        rule.onNode(hasText("Your note about yourself goes there too.", substring = true)).assertExists()
        rule.onNode(hasText("10 requests, USD 0.30 together", substring = true)).assertExists()
        assertEquals("nothing is connected before the consent", 0, opened)

        script = ArrayDeque(listOf({ _ -> call("GetMarketStructure") }, finish, accept))
        click("chat_task_start")
        waitUntil { c.chat.messages.last().taskId.isNotEmpty() }
        val answer = c.chat.messages.last()
        assertEquals("vendor/model", answer.model)
        assertTrue(answer.text, answer.text.startsWith("The bias is "))
        assertTrue("${answer.evidence}", answer.evidence.single().ref.startsWith("ran · GetMarketStructure") && answer.evidence.single().ref.endsWith("cited"))
        assertEquals(listOf("Not known: News"), answer.warnings)
        // The registry of the app ran the call; the task only reports it.
        assertEquals(listOf("GetMarketStructure"), c.p23Facade.toolRegistry.auditLog().map { it.toolName })
        rule.onNodeWithTag("chat_task_call_E1").assertExists()
        // The chart shows the same work: what was asked and what ran, and nothing else.
        val work = c.terminal.activity()!!
        assertEquals(listOf("R1", "E1", "R2", "R3"), work.steps.map { it.id })
        assertEquals(listOf("Thinks about the next step", "Looks for highs, lows and breaks", "Thinks about the next step", "Checks its answer again"), work.steps.map { it.text })
        assertTrue(work.onThisChart && work.end == ActivityEnd.DONE && work.steps.all { it.state == StepState.DONE })
        rule.onNodeWithTag("master_ai_state").assertTextEquals("Master AI has an answer")
        c.terminal.updateActivePane(timeframeLabel = "4H")
        assertFalse("another bar size is another chart", c.terminal.activity()!!.onThisChart)
        assertTrue("demo prices are named to the model", prompts.first().user.contains("Demo prices"))
        assertTrue(prompts.first().user, "Note of the owner: I trade in the London session. [the owner]" in prompts.first().user && "changes no rule" in prompts.first().user)
        assertTrue(prompts.none { p -> p.tools.any { it.name.startsWith("RequestPaper") || it.name == "InspectPaperPosition" } })
        rule.onNodeWithTag("chat_task_$q").assertDoesNotExist()

        val after = controller(dir)
        after.chat.tasks.load()
        waitUntil { after.chat.tasks.tasks.isNotEmpty() }
        assertEquals(c.chat.tasks.tasks.single(), after.chat.tasks.tasks.single())
    }

    @Test fun modelOrPrivacyChangesCannotReuseAnOlderConsent() {
        val c = controller(temp.newFolder())
        show(c)
        val approved = c.chat.settings.with("vendor/model", "2.50")
        c.chat.changeSettings(approved)
        val q = question(c)
        click("chat_task_$q")
        waitUntil { c.chat.tasks.offer != null }
        c.chat.changeSettings(approved.with("different/model", "2.50"))
        c.chat.tasks.start()
        assertEquals(0, opened)
        assertTrue(prompts.isEmpty())
        c.chat.changeSettings(approved)
        c.chat.tasks.price(q, "Study the trend")
        waitUntil { c.chat.tasks.offer != null }
        script = ArrayDeque(listOf({ _ -> call("AskOwner", """{"question":"Which time frame?"}""") }))
        c.chat.tasks.start()
        waitUntil { c.chat.tasks.of(q)?.state == AgentTaskState.ASKS && c.chat.tasks.working == null }
        c.chat.changeSettings(approved.copy(taskReadsAccount = true))
        c.chat.tasks.answer(c.chat.tasks.of(q)!!, "M5")
        rule.waitForIdle()
        assertEquals(1, prompts.size)
        assertNull(c.chat.tasks.working)
        assertTrue(c.chat.tasks.notice.orEmpty().contains("permissions"))
        assertEquals("vendor/model", c.chat.tasks.of(q)!!.model)
        assertFalse(c.chat.tasks.of(q)!!.mandate!!.access.account)
    }

    @Test
    fun aTaskAsksPausesAndGoesOnAfterARestart() {
        val dir = temp.newFolder()
        val c = controller(dir)
        show(c)
        c.chat.changeSettings(c.chat.settings.with("vendor/model", "2.50"))
        val q = question(c)
        click("chat_task_$q")
        waitUntil { c.chat.tasks.offer != null }
        val reached = CountDownLatch(1)
        val go = CountDownLatch(1)
        script = ArrayDeque(listOf({ _ -> call("AskOwner", """{"question":"Which time frame?"}""") }, { _ -> reached.countDown(); go.await(30, TimeUnit.SECONDS); call("GetMarketStructure") }))
        click("chat_task_start")
        waitUntil { c.chat.tasks.of(q)?.state == AgentTaskState.ASKS && c.chat.tasks.working == null }
        rule.onNodeWithTag("chat_task_reply").performTextInput("The one of the chart")
        click("chat_task_answer")
        waitUntil { reached.count == 0L }
        rule.waitForIdle()
        assertTrue("it works", c.terminal.activity()!!.let { it.end == null && it.steps.last().run { id == "R2" && state == StepState.RUNS } })
        rule.onNodeWithTag("chat_task_now").assertExists()
        click("chat_task_pause")
        go.countDown()
        waitUntil { c.chat.tasks.of(q)?.state == AgentTaskState.PAUSED && c.chat.tasks.working == null }
        assertEquals("one consent for the whole session", 1, opened)
        assertEquals(ActivityEnd.STOPPED, c.terminal.activity()!!.end)

        // After a restart the rest of the task gets a new price before anything is sent.
        val after = controller(dir)
        after.chat.tasks.load()
        waitUntil { after.chat.tasks.of(q) != null }
        val paused = after.chat.tasks.of(q)!!
        after.chat.tasks.goOn(paused)
        waitUntil { after.chat.tasks.offer != null }
        assertEquals(listOf(10, 8), priced)
        script = ArrayDeque(listOf({ p -> assertTrue("The one of the chart" in p.user); call("GetMarketStructure") }, finish, accept))
        after.chat.tasks.start()
        waitUntil { after.chat.tasks.of(q)?.state == AgentTaskState.DONE && after.chat.messages.last().taskId.isNotEmpty() }
        assertEquals(5, after.chat.tasks.of(q)!!.requests.size)
        assertNull(after.chat.tasks.notice)
    }

    @Test
    fun theOwnerEndsATaskAndSeesWhyNoneCanStart() {
        val c = controller(temp.newFolder())
        show(c)
        c.chat.changeSettings(c.chat.settings.with("vendor/model", "2.50"))
        val q = question(c)
        click("chat_task_$q")
        waitUntil { c.chat.tasks.offer != null }
        val reached = CountDownLatch(1)
        val go = CountDownLatch(1)
        script = ArrayDeque(listOf({ _ -> reached.countDown(); go.await(30, TimeUnit.SECONDS); call("GetMarketStructure") }))
        click("chat_task_start")
        waitUntil { reached.count == 0L }
        rule.waitForIdle()
        click("chat_task_cancel")
        go.countDown()
        waitUntil { c.chat.tasks.of(q)?.state == AgentTaskState.CANCELLED && c.chat.tasks.working == null }
        assertTrue(c.p23Facade.toolRegistry.auditLog().isEmpty())
        rule.onAllNodesWithTag("chat_task_go_on").assertCountEquals(0)
        assertFalse(c.chat.messages.any { it.taskId.isNotEmpty() })

        c.chat.connection = AiConnection({ _, _ -> AiPrice.None("") }, { _, _ -> QxDiscoveryResult.Blocked("") })
        c.chat.clear()
        val next = question(c)
        c.chat.tasks.price(next + 100, "Another goal")
        waitUntil { c.chat.tasks.notice != null }
        assertEquals("This connection has no tools.", c.chat.tasks.notice)
    }

    @Test
    fun aDrawingCanBeUndoneAndKeptStepsRunWithoutAModel() {
        val dir = temp.newFolder()
        val c = controller(dir)
        show(c)
        c.chat.changeSettings(c.chat.settings.with("vendor/model", "2.50"))
        val q = question(c)
        click("chat_task_$q")
        waitUntil { c.chat.tasks.offer != null }
        val price = c.activeSeries().candles.last().close
        script = ArrayDeque(listOf({ _ -> call("GetMarketStructure") }, { _ -> call("FindTools", """{"query":"draw chart"}""") }, { _ -> call("DrawOnChart", """{"kind":"LEVEL","price1":$price,"label":"Last close"}""") }, finish, accept))
        click("chat_task_start")
        waitUntil { c.chat.messages.last().taskId.isNotEmpty() }
        val pane = c.terminal.state.activePaneIndex
        assertEquals(listOf("AI: Last close"), c.terminal.drawingObjects(pane).map { it.label })
        assertEquals("another market does not show it", c.terminal.symbolOf(c.terminal.state.activePane()), c.terminal.drawingObjects(pane).single().symbol)
        // The swings of the first call and the drawing of the second one are marks with the numbers of their sources.
        fun marks() = c.terminal.marksOn(pane).map { it.name }
        assertTrue("${marks()}", marks().any { it.startsWith("1 Swing") } && "2 Last close" in marks())
        assertTrue(c.terminal.undoDrawing(pane) && c.terminal.drawingObjects(pane).isEmpty())
        assertTrue("the mark goes with the drawing", marks().isNotEmpty() && marks().all { it.startsWith("1 Swing") })

        rule.onNodeWithTag("chat_task_keep_name").performTextInput("trend_look")
        click("chat_task_keep")
        assertEquals("Stored as my.trend_look@1. Memory shows it.", c.chat.tasks.notice)
        rule.onNodeWithTag("chat_task_keep").assertDoesNotExist()

        val requests = prompts.size
        c.selectDestination(QuantDestination.KNOWLEDGE)
        rule.waitForIdle()
        click("artifact_run_my.trend_look@1")
        waitUntil { c.chat.tasks.repeat?.finished == true }
        assertEquals("drawing is no step", listOf("GetMarketStructure"), c.chat.tasks.repeat!!.results.map { it.tool })
        rule.onNode(hasText("1 of 1 steps ran", substring = true)).assertExists()
        assertEquals("no model took part", requests, prompts.size)
        click("artifact_retire_my.trend_look@1")
        rule.onNodeWithTag("artifact_run_my.trend_look@1").assertDoesNotExist()
        assertEquals(1, controller(dir).p23Facade.artifacts.all().size)
    }
}
