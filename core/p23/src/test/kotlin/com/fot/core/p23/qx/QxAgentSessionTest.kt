package com.fot.core.p23.qx

import com.fot.core.p23.agent.ToolInputField
import com.fot.core.p23.agent.ToolInputType
import com.fot.core.p23.agent.loop.AgentLimits
import com.fot.core.p23.agent.loop.AgentPrompt
import com.fot.core.p23.agent.loop.AgentReply
import com.fot.core.p23.agent.loop.AgentToolSpec
import com.fot.core.p23.agent.loop.AgentWire
import java.math.BigDecimal
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class QxAgentSessionTest {
    @get:Rule val folder = TemporaryFolder()
    private val ledger by lazy { QxBudgetLedger(folder.root.resolve("budget")) }
    private val route = QxRoute("vendor/model-2026", "vendor/us", "Vendor", BigDecimal("0.000001"), BigDecimal("0.000002"))
    private var routes = listOf(QxAgentRoute(route, tools = true, choice = true))
    private var answer = body("""[{"id":"1","type":"function","function":{"name":"Look","arguments":"{\"n\":3}"}}]""")
    private val payloads = ArrayList<String>()
    private var status = 0
    private var now = 0L
    private var lists = 0
    private val key = ByteArray(32) { 65 }
    private val http = object : QxAgentHttp {
        override fun agentRoutes(model: String) = routes.also { lists++ }
        override fun complete(key: ByteArray, payload: String): String {
            assertTrue("the price is set aside before the request leaves", ledger.total()!!.signum() > 0)
            payloads += payload
            if (status != 0) throw QxHttpFailure(status)
            return answer
        }
        override fun cancel() = Unit
    }
    private val tool = AgentToolSpec("Look", "Looks at n things.", listOf(ToolInputField("n", ToolInputType.INTEGER, true, minNumber = 1.0, maxNumber = 9.0), ToolInputField("kind", ToolInputType.STRING, allowedValues = listOf("A", "B")), ToolInputField("names", ToolInputType.STRING_LIST)))
    private val prompt = AgentPrompt("Rules", "State", listOf(tool))

    private fun body(calls: String, content: String = "null", end: String = "tool_calls", cost: String = "0.001") =
        """{"provider":"Vendor","model":"vendor/model","usage":{"cost":$cost,"prompt_tokens":420,"completion_tokens":120},"choices":[{"finish_reason":"$end","message":{"role":"assistant","content":$content,"tool_calls":$calls}}]}"""

    private fun session() = QxAgentSession(ledger, { key.copyOf() }, http) { now }
    private fun QxAgentSession.quote(requests: Int = 3, cap: String = "5") = (preview("vendor/model", AgentLimits(requests), cap) as QxAgentPreview.Ready).choices.first()

    @Test fun oneConsentCoversSeveralRequestsUpToItsSum() {
        val s = session()
        val q = s.quote()
        assertEquals("a price needs no key and sends nothing", 0, payloads.size)
        assertEquals(BigDecimal.ZERO, ledger.total())
        val model = s.open(q)
        val got = model.ask("t-1", prompt) as AgentReply.Calls
        assertEquals("Look", got.calls.single().tool)
        assertEquals(mapOf("n" to "3"), AgentWire.arguments(tool, got.calls.single().args))
        assertEquals(got.reservedUsd, ledger.total())
        assertTrue(got.reservedUsd < q.atMostUsd / BigDecimal(3))
        val wire = Json.parseToJsonElement(payloads.single()).jsonObject
        assertEquals("required", wire.getValue("tool_choice").jsonPrimitive.content)
        assertEquals("Look", wire.getValue("tools").jsonArray.single().jsonObject.getValue("function").jsonObject.getValue("name").jsonPrimitive.content)
        val p = wire.getValue("provider").jsonObject
        assertEquals(JsonPrimitive(true), p["zdr"])
        assertEquals(JsonPrimitive(false), p["allow_fallbacks"])
        assertEquals(JsonPrimitive("deny"), p["data_collection"])
        // The same number cannot be used twice, and the sum of the consent holds over sessions.
        assertTrue(model.ask("t-1", prompt) is AgentReply.Failed)
        val late = session().open(q, spent = q.atMostUsd).ask("t-9", prompt) as AgentReply.Failed
        assertEquals("The agreed sum of this task is used up.", late.reason)
        assertEquals(1, payloads.size)
    }

    @Test fun theLimitOfThePhoneAndAChangedPriceStopTheTask() {
        assertTrue(session().preview("vendor/model", AgentLimits(24), "0.05") is QxAgentPreview.Blocked)
        assertTrue(session().preview("openrouter/auto", AgentLimits(), "5") is QxAgentPreview.Blocked)
        val q = session().quote()
        lists = 0
        val model = session().open(q)
        assertTrue(model.ask("t-1", prompt) is AgentReply.Calls)
        assertTrue(model.ask("t-2", prompt) is AgentReply.Calls)
        assertEquals("the list is read once in ten minutes", 1, lists)
        routes = listOf(QxAgentRoute(route.copy(input = BigDecimal("0.000003")), tools = true, choice = true))
        now = 601_000_000_000L
        val changed = model.ask("t-3", prompt) as AgentReply.Failed
        assertTrue(changed.reason, "changed" in changed.reason)
        assertEquals(BigDecimal.ZERO, changed.reservedUsd)
        assertEquals(2, payloads.size)
    }

    @Test fun failuresKeepTheReservationAndNeverRepeatThemselves() {
        val model = session().open(session().quote())
        status = 429
        val busy = model.ask("t-1", prompt) as AgentReply.Failed
        assertTrue(busy.again && busy.reservedUsd.signum() > 0)
        status = 401
        assertFalse((model.ask("t-2", prompt) as AgentReply.Failed).again)
        status = 0
        assertEquals(2, payloads.size)
        answer = body("""[]""", content = "\"I looked.\"", end = "stop")
        val told = model.ask("t-3", prompt) as AgentReply.Unreadable
        assertTrue(told.reason, "no tool call" in told.reason)
        answer = body("""[]""", cost = "0.9")
        assertTrue((session().open(session().quote()).ask("t-4", prompt) as AgentReply.Failed).reason.contains("cost more"))
    }

    @Test fun onlyCallsInTheAgreedFormAreRead() {
        val r = routes.single()
        fun read(body: String, route: QxAgentRoute = r) = runCatching { QxAgentContract.decode("vendor/model", route, body, BigDecimal("0.01")) }
        assertEquals(1, read(answer).getOrThrow().size)
        for (bad in listOf(answer.replace("\"provider\":\"Vendor\"", "\"provider\":\"Other\""), answer.replace("vendor/model", "vendor/x"), answer.replace("\"tool_calls\",\"message\"", "\"length\",\"message\""),
            answer.replace("{\\\"n\\\":3}", "n=3"), answer.replace("0.001", "0.2"), answer.replace("\"cost\":0.001,", ""), "{}", "not json")) assertTrue(bad, read(bad).isFailure)
        val five = (1..5).joinToString(",", "[", "]") { """{"id":"$it","type":"function","function":{"name":"Look","arguments":"{}"}}""" }
        assertTrue(read(body(five)).isFailure)
        // A model without tool calls writes JSON; the same strictness holds.
        val text = QxAgentRoute(route, tools = false, choice = false)
        fun json(raw: String) = read(body("null", content = JsonPrimitive(raw).toString(), end = "stop"), text)
        assertEquals("Look", json("""{"calls":[{"tool":"Look","args":{"n":1}}]}""").getOrThrow().single().tool)
        for (bad in listOf("""{"calls":[]}""", """{"calls":[{"tool":"Look","args":{},"note":"x"}]}""", """{"calls":[{"tool":"Look","args":[1]}],"answer":"x"}""", "Look(n=1)")) assertTrue(bad, json(bad).isFailure)
        val wire = Json.parseToJsonElement(QxAgentContract.encode("vendor/model", text, prompt)).jsonObject
        assertFalse("tools" in wire)
        assertTrue("- Look(n: integer 1..9, kind?: A|B, names?: array of strings)" in wire.getValue("messages").jsonArray.first().jsonObject.getValue("content").jsonPrimitive.content)
    }

    @Test fun valuesOfTheWrongKindAreRefusedWithAReason() {
        fun args(json: String) = runCatching { AgentWire.arguments(tool, Json.parseToJsonElement(json).jsonObject) }
        assertEquals(mapOf("n" to "4", "names" to "a,b"), args("""{"n":4.0,"names":["a","b"],"kind":null}""").getOrThrow())
        for ((bad, word) in mapOf("""{}""" to "needs 'n'", """{"n":"x"}""" to "integer", """{"n":1.5}""" to "integer", """{"n":1,"kind":"C"}""" to "one of A, B", """{"n":1,"names":"a"}""" to "array", """{"n":1,"x":2}""" to "no field 'x'"))
            assertTrue(bad, args(bad).exceptionOrNull()!!.message!!.contains(word))
    }

    @Test fun endpointsAreTakenOnlyWithToolsOrJsonAndEnoughRoom() {
        fun row(parameters: String, context: Int = 64_000, tag: String = "vendor/us") = """{"model_id":"vendor/model","provider_name":"Vendor","tag":"$tag","status":0,"service_tier":null,"context_length":$context,"max_prompt_tokens":null,"max_completion_tokens":4000,"safety_retention":false,"supported_parameters":[$parameters],"pricing":{"prompt":"0.000001","completion":"0.000002"}}"""
        fun of(vararg rows: String) = QxAgentContract.routes("""{"data":[${rows.joinToString(",")}]}""", "vendor/model", route.canonical)
        assertEquals(listOf(QxAgentRoute(route, true, true)), of(row("\"max_tokens\",\"tools\",\"tool_choice\"")))
        assertEquals(listOf(QxAgentRoute(route, true, false)), of(row("\"max_tokens\",\"tools\",\"response_format\"")))
        assertEquals(listOf(QxAgentRoute(route, false, false)), of(row("\"max_tokens\",\"response_format\"")))
        assertEquals(emptyList<QxAgentRoute>(), of(row("\"max_tokens\"")))
        assertEquals(emptyList<QxAgentRoute>(), of(row("\"max_tokens\",\"tools\"", context = 20_000)))
    }
}
