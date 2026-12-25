package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.model.layout.LayoutStore
import com.fot.core.p23.agent.exam.AgentExam
import com.fot.core.p23.agent.loop.AgentModel
import com.fot.core.p23.agent.loop.AgentPrompt
import com.fot.core.p23.agent.loop.AgentReply
import com.fot.core.p23.agent.loop.ModelCall
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.feature.autonomous.AgentPrice
import com.fot.feature.autonomous.AiConnection
import com.fot.feature.autonomous.AiPrice
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.MasterAiContent
import com.fot.feature.workspace.terminal.TerminalController
import java.io.File
import java.math.BigDecimal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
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
import org.robolectric.shadows.ShadowLooper

/** The exam of the AI model on its screen, with a pupil that never knows anything. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class MasterAiExamUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()
    private val prompts = java.util.Collections.synchronizedList(ArrayList<AgentPrompt>())
    private val priced = ArrayList<Int>()
    private var opened = 0
    @Volatile private var hold = false

    @After fun end() = LayoutStore.dropSharedInstances()

    private val connection = AiConnection(
        price = { _, _ -> AiPrice.None("not used") }, mission = { _, _ -> QxDiscoveryResult.Blocked("not used") },
        agent = { model, requests, _ ->
            priced += requests
            AgentPrice.Offer(model, "Test provider", requests, BigDecimal("1.20"), nativeCalls = true) {
                opened++
                object : AgentModel {
                    private var ended = false
                    override fun ask(requestId: String, prompt: AgentPrompt): AgentReply {
                        prompts += prompt
                        while (hold && !ended) Thread.sleep(5)
                        return AgentReply.Calls(listOf(ModelCall("Finish", Json.parseToJsonElement("""{"answer":"UNKNOWN. I cannot tell.","cites":[]}""") as JsonObject)), BigDecimal("0.01"))
                    }
                    override fun cancel() { ended = true }
                }
            }
        },
    )

    private fun controller(dir: File) = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true).also { it.chat.connection = connection }
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun until(what: () -> Boolean) { rule.waitUntil(60_000) { ShadowLooper.idleMainLooper(); what() }; rule.waitForIdle() }
    private fun shown(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun theOwnerSeesThePriceTheMarksAndTheAnswers() {
        val dir = temp.newFolder()
        val c = controller(dir)
        rule.setContent { MasterAiContent(c) }
        rule.waitForIdle()
        rule.onNodeWithTag("ai_exam_problem").assertExists()
        rule.onNodeWithTag("ai_exam_price").assertDoesNotExist()
        c.chat.changeSettings(c.chat.settings.with("vendor/model", "2.50"))
        rule.waitForIdle()
        assertTrue(shown("This model has not taken the exam"))

        click("ai_exam_price")
        until { c.chat.exam.offer != null }
        assertEquals(listOf(AgentExam.REQUESTS), priced)
        assertTrue(shown("72 requests, USD 1.20 together"))
        assertEquals("nothing is connected before the consent", 0, opened)

        hold = true
        click("ai_exam_start")
        until { prompts.isNotEmpty() }
        rule.onNodeWithTag("ai_exam_running").assertExists()
        click("ai_exam_stop")
        until { c.chat.exam.running == null }
        assertTrue(shown("Not finished after 0 of 12 questions. You stopped it."))

        hold = false
        click("ai_exam_price")
        until { c.chat.exam.offer != null }
        click("ai_exam_start")
        until { c.chat.exam.running == null && c.chat.exam.results.size == 2 }
        val result = c.chat.exam.results.first()
        assertTrue(result.finished && !result.passed)
        assertEquals(4, result.right)
        assertTrue(shown("Not passed: 4 of 12 right, 8 wrong."))
        assertFalse(shown("right is UNKNOWN"))
        click("ai_exam_answers")
        assertTrue(shown("UNKNOWN, right is YES") && shown("I cannot tell."))
        // The exam is no work on the chart of the owner, and nothing of the app went with it.
        assertEquals(0, c.p23Facade.toolRegistry.auditLog().size)
        assertTrue(prompts.none { p -> c.activeSeries().symbol in p.user })

        val again = controller(dir)
        again.chat.exam.load()
        until { again.chat.exam.results.size == 2 }
        assertEquals(c.chat.exam.results, again.chat.exam.results)
    }
}
