package com.fot.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.fot.core.p23.agent.exam.AgentExam
import com.fot.core.p23.omega.ai.phone.PhoneModelStore
import com.fot.core.phonemodel.ModelAnswer
import com.fot.core.phonemodel.ModelQuestion
import com.fot.core.phonemodel.ModelSetup
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.MasterAiContent
import com.fot.feature.autonomous.PhoneModels
import com.fot.feature.autonomous.PhoneRuntime
import com.fot.feature.autonomous.QuantSettingsSections
import com.fot.feature.autonomous.directConnection
import com.fot.core.model.layout.LayoutStore
import com.fot.feature.workspace.terminal.TerminalController
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The model of the phone from the file that the owner picks to the answers of Master AI. A script answers in the form of LFM3. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class PhoneModelUiTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    @get:Rule val temp = TemporaryFolder()

    private val asked: MutableList<Pair<ModelSetup, ModelQuestion>> = Collections.synchronizedList(ArrayList())
    @Volatile private var closed = 0
    @Volatile private var stopped = CountDownLatch(1)
    @Volatile private var answer: (ModelSetup, ModelQuestion) -> ModelAnswer = { _, _ -> done("It shows the mean of the last closes.") }

    private fun done(text: String) = ModelAnswer(ModelAnswer.State.DONE, text, 900, 4_100, 6_500)
    private fun broken(state: ModelAnswer.State, text: String = "") = ModelAnswer(state, text, 0, 0, 0)
    private fun xml(tool: String, vararg values: Pair<String, String>) = done("<think></think><tool_call>\n<function=$tool>\n" + values.joinToString("") { (k, v) -> "<parameter=$k>\n$v\n</parameter>\n" } + "</function>\n</tool_call>")
    private fun open(q: ModelQuestion) = (Json.parseToJsonElement(q.tools) as JsonArray).map { (((it as JsonObject).getValue("function") as JsonObject).getValue("name") as JsonPrimitive).content }

    private fun phone(supported: Boolean = true, memory: Long = 12_000_000_000) = PhoneModels(
        PhoneModelStore(File(temp.root, "phone_model"), { 5L }) { 50_000_000_000 }, File(temp.root, "phone_cache"),
        object : PhoneRuntime {
            override fun ask(setup: ModelSetup, question: ModelQuestion, characters: (Int) -> Unit): ModelAnswer { asked += setup to question; characters(3); return answer(setup, question) }
            override fun cancel() { stopped.countDown() }
            override fun close() { closed++ }
        }, supported, memory) { android.os.Handler(android.os.Looper.getMainLooper()).post(it) }.also { PhoneModels.shared = it }

    @After fun end() { PhoneModels.shared = null; LayoutStore.dropSharedInstances() }

    private fun controller(dir: File = temp.newFolder()) = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
        .also { it.chat.connection = directConnection(rule.activity, it) }
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun until(what: () -> Boolean) { rule.waitUntil(60_000) { mainTurn(); what() }; rule.waitForIdle() }
    private fun shown(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun has(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private val body = "LITERTLM".toByteArray() + ByteArray(3_000_000) { (it % 253).toByte() }

    /** Chooses [bytes] in the picker of Android. */
    private fun pick(name: String, bytes: ByteArray) {
        click("phone_model_import")
        val started = shadowOf(rule.activity).nextStartedActivityForResult
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, started.intent.action)
        val uri = Uri.parse("content://files/$name")
        shadowOf(rule.activity.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(bytes) }
        rule.runOnUiThread { shadowOf(rule.activity).receiveResult(started.intent, Activity.RESULT_OK, Intent().setData(uri)) }
        until { PhoneModels.shared!!.copied == null }
    }

    private fun imported(c: AutonomousController): String {
        val phone = PhoneModels.shared!!
        rule.runOnUiThread { phone.load(); phone.import("LFM3-test_ekv4096.litertlm", body.size.toLong()) { ByteArrayInputStream(body) } }
        until { phone.file != null && phone.copied == null }
        return phone.file!!.ref.text.also { m -> rule.runOnUiThread { c.chat.changeSettings(c.chat.settings.with(m)) }; rule.waitForIdle() }
    }

    @Test fun theOwnerImportsTestsAndDeletesAModel() {
        val phone = phone()
        val c = controller()
        rule.setContent { QuantSettingsSections(c) }
        rule.waitForIdle()
        click("ai_provider_PHONE")
        until { has("phone_model_none") }
        assertTrue(shown("huggingface.co/litert-community/LFM3-1.7B-LiteRT") && shown("Nothing is sent, and no request costs money."))
        for (tag in listOf("ai_key", "ai_key_state", "ai_price_input", "master_ai_limit", "master_ai_model", "master_ai_save")) assertFalse(tag, has(tag))

        pick("page.html.litertlm", "<!DOCTYPE html>".toByteArray())
        assertTrue(has("phone_model_notice") && shown("page was saved"))
        assertNull(phone.file)
        pick("LFM3-1.7B_mixed_int4_ekv2048.litertlm", body)
        assertTrue(has("phone_model_notice") && shown("needs 4096"))

        pick("LFM3-test_ekv4096.litertlm", body)
        val ref = phone.file!!.ref.text
        assertTrue(ref, ref.startsWith("phone:LFM3-test_ekv4096-"))
        assertEquals("the first model works for Master AI at once", ref, c.chat.settings.model)
        assertTrue(shown("the graphics chip") && shown("FOT does not know this model"))
        assertFalse(has("phone_model_notice"))

        click("phone_model_test")
        until { has("phone_model_trial") }
        rule.onNodeWithTag("phone_model_trial").assertExists()
        assertTrue(shown("It shows the mean of the last closes."))
        assertTrue(shown("Graphics chip: ready after 4.1 s, answer after 6.5 s"))
        assertTrue(asked.single().first.gpu && File(asked.single().first.path).length() == body.size.toLong())

        // The same settings after a restart, and a second model takes the place of the first one.
        assertEquals(body.size.toLong(), phone().also { it.load(); until { it.ready } }.file!!.bytes)
        PhoneModels.shared = phone
        pick("other_ekv4096.litertlm", body + byteArrayOf(1))
        assertTrue(c.chat.settings.model.startsWith("phone:other_ekv4096-"))
        click("phone_model_unuse")
        assertEquals("", c.chat.settings.model)
        click("phone_model_use")
        click("phone_model_delete")
        assertTrue("it asks first", phone.file != null)
        click("phone_model_delete")
        until { phone.file == null }
        assertEquals("", c.chat.settings.model)
        assertTrue(has("phone_model_none") && closed > 0)
        assertTrue(File(temp.root, "phone_model").listFiles().orEmpty().isEmpty())
    }

    @Test fun aGraphicsChipThatFailsIsNotAskedAgain() {
        val phone = phone()
        val c = controller()
        rule.setContent { QuantSettingsSections(c) }
        rule.waitForIdle()
        imported(c)
        click("ai_provider_PHONE")
        answer = { s, _ -> if (s.gpu) broken(ModelAnswer.State.DIED) else done("The mean.") }
        click("phone_model_test")
        until { has("phone_model_trial") }
        assertEquals("a process that dies gets a second chance", listOf(true, true, false), asked.map { it.first.gpu })
        assertTrue(shown("Processor: ready after") && has("phone_model_gpu") && shown("the processor, slower"))
        click("phone_model_test")
        until { !phone.working && asked.size == 4 && has("phone_model_trial") }
        assertFalse(asked.last().first.gpu)
        click("phone_model_gpu_again")
        until { phone.file!!.gpuProblem.isEmpty() }

        // When the processor fails too, nothing says that the graphics chip is broken.
        answer = { _, _ -> broken(ModelAnswer.State.FAILED, "LiteRtLmJniException: bad file") }
        click("phone_model_test")
        until { has("phone_model_trial") }
        assertTrue(shown("The model could not work: LiteRtLmJniException: bad file"))
        assertEquals("", phone.file!!.gpuProblem)

        // The owner stops an answer that takes too long.
        answer = { _, _ -> stopped.await(20, TimeUnit.SECONDS); broken(ModelAnswer.State.STOPPED) }
        stopped = CountDownLatch(1)
        val before = asked.size
        click("phone_model_test")
        until { phone.working }
        click("phone_model_stop")
        until { has("phone_model_trial") }
        assertEquals("a stop is no reason for the processor", before + 1, asked.size)
    }

    @Test fun masterAiAnswersAndWorksWithToolsOnThePhone() {
        phone()
        val c = controller()
        rule.setContent { MasterAiContent(c) }
        rule.waitForIdle()
        val model = imported(c)
        rule.onNodeWithTag("chat_input").performTextInput("What is the trend?")
        click("chat_send")
        until { !c.chat.busy && c.chat.messages.size == 2 }
        val (question, fot) = c.chat.messages
        assertTrue("the model works only when the owner asks it", asked.isEmpty())

        // An answer to the question starts without a price, because there is none.
        answer = { _, _ -> done("<think></think>{\"answer\":\"The trend is as FOT says.\",\"cites\":[\"E1\"],\"missing\":\"\"}") }
        click("chat_ask_model_${fot.id}")
        until { !c.chat.busy && c.chat.messages.size == 3 }
        assertNull(c.chat.offer)
        assertEquals("The trend is as FOT says." to model, c.chat.messages.last().let { it.text to it.model })
        assertTrue(asked.single().second.let { it.tools.isEmpty() && "What is the trend?" in it.user && !it.more })

        // A task still waits for the owner, because it can change the chart.
        asked.clear()
        click("chat_task_${question.id}")
        until { c.chat.tasks.offer != null }
        assertTrue(shown("10 requests, no cost") && shown("go to the model on this phone") && shown("Nothing is sent, and no request costs money."))
        assertFalse(shown("USD 0"))
        answer = { _, q ->
            when {
                "Verdict" in open(q) -> xml("Verdict", "holds" to "true")
                // The result stands in the request as a call that ran, and the last answer is plain text.
                "bias: " in q.turns -> done("The bias is ${Regex("bias: (\\w+)").find(q.turns)!!.groupValues[1]} (E1).")
                else -> xml("GetMarketStructure")
            }
        }
        click("chat_task_start")
        until { c.chat.messages.last().taskId.isNotEmpty() }
        assertTrue(c.chat.messages.last().text.startsWith("The bias is "))
        assertEquals(listOf("GetMarketStructure"), c.p23Facade.toolRegistry.auditLog().map { it.toolName })
        assertTrue("the next engine is made while the tools run", asked.all { it.second.more })
        assertTrue(shown("3 of 10 requests, 1 tool calls") && !shown("reserved"))

        // The answer to every question is a choice, and it has no price either.
        rule.runOnUiThread { c.chat.changeSettings(c.chat.settings.copy(answerAtOnce = true)) }
        answer = { _, _ -> done("{\"answer\":\"Yes.\",\"cites\":[\"E1\"],\"missing\":\"\"}") }
        val until = c.chat.messages.size
        rule.onNodeWithTag("chat_input").performTextInput("Where are support and resistance?")
        click("chat_send")
        until { !c.chat.busy && c.chat.messages.size == until + 3 }
        assertEquals("Yes.", c.chat.messages.last().text)

        // Another file in its place does not speak in its name.
        rule.runOnUiThread { PhoneModels.shared!!.import("b.litertlm", null) { ByteArrayInputStream(body + 7) } }
        until { PhoneModels.shared!!.file!!.fileName == "b.litertlm" }
        click("chat_task_${c.chat.messages.last { it.fromOwner }.id}")
        until { c.chat.tasks.notice != null }
        assertTrue(shown("not on this phone any more"))
    }

    @Test fun theModelTakesTheExamAndTheMarksAreHonest() {
        phone()
        val c = controller()
        rule.setContent { MasterAiContent(c) }
        rule.waitForIdle()
        val model = imported(c)
        answer = { _, q -> assertTrue(q.tools.isNotEmpty()); if ("Verdict" in open(q)) xml("Verdict", "holds" to "true") else done("UNKNOWN. I cannot tell.") }
        click("ai_exam_price")
        until { c.chat.exam.offer != null }
        assertTrue(shown("${AgentExam.REQUESTS} requests, no cost") && shown("Nothing leaves this phone"))
        click("ai_exam_start")
        until { c.chat.exam.running == null && c.chat.exam.results.isNotEmpty() }
        val r = c.chat.exam.results.single()
        assertEquals(model, r.model)
        assertTrue(r.finished && !r.passed)
        assertEquals(4, r.right)
        assertEquals(0, r.reservedUsd.toBigDecimal().signum())
    }

    @Test fun aPhoneWithoutTheRightProcessorSaysSo() {
        phone(supported = false)
        val c = controller()
        rule.setContent { QuantSettingsSections(c) }
        rule.waitForIdle()
        click("ai_provider_PHONE")
        assertTrue(has("phone_model_unsupported"))
        assertFalse(has("phone_model_import"))
        // A little memory is no reason to refuse, but the owner should know.
        PhoneModels.shared = null
        phone(memory = 3_800_000_000)
        click("ai_provider_OPENROUTER")
        click("ai_provider_PHONE")
        until { has("phone_model_import") }
        assertTrue(has("phone_model_memory"))
    }
}
