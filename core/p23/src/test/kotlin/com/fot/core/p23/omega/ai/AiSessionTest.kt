package com.fot.core.p23.omega.ai

import com.fot.core.p23.agent.ToolInputField
import com.fot.core.p23.agent.ToolInputType
import com.fot.core.p23.agent.loop.AgentPrompt
import com.fot.core.p23.agent.loop.AgentReply
import com.fot.core.p23.agent.loop.AgentToolSpec
import com.fot.core.p23.ai.RemoteModelRecord
import com.fot.core.p23.qx.QxBudgetLedger
import com.fot.core.p23.qx.chat.ChatEvidence
import com.fot.core.p23.qx.chat.ChatMessage
import com.fot.core.p23.qx.chat.ChatPrompt
import com.fot.core.p23.qx.chat.MasterAiSettings
import java.math.BigDecimal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The answers are made by hand from the documented formats of the providers. Every request ends before the network, and no real key is used. */
class AiSessionTest {
    @get:Rule val folder = TemporaryFolder()
    private val ledger by lazy { QxBudgetLedger(folder.root.resolve("budget")) }
    private val secret = "test-key-" + "A".repeat(23)
    private val seen = ArrayList<Request>()
    private val bodies = ArrayList<JsonObject>()
    private var status = 200
    private var reply = ""
    private var type = "text/event-stream; charset=utf-8"
    private var wait: String? = null
    private var during: () -> Unit = {}
    private val prices = HashMap<String, AiModelPrice>()
    private val shown = ArrayList<AiProgress>()

    private val http = AiHttpClient(OkHttpClient.Builder().addInterceptor { chain ->
        val r = chain.request()
        seen += r
        r.body?.let { b -> bodies += Json.parseToJsonElement(Buffer().also(b::writeTo).readUtf8()).jsonObject }
        if (r.method == "POST") assertTrue("the money is set aside before the request leaves", ledger.total()!!.signum() > 0)
        during()
        Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(status).message("made").apply { wait?.let { header("retry-after", it) } }.body(reply.toResponseBody(type.toMediaType())).build()
    }.build())
    private fun session() = AiSession(ledger, { prices[it.text] }, { secret.toByteArray() }, http)

    private val tool = AgentToolSpec("Look", "Looks at n things.", listOf(ToolInputField("n", ToolInputType.INTEGER, true, minNumber = 1.0, maxNumber = 9.0)))
    private val prompt = AgentPrompt("Rules", "State", listOf(tool))
    private val claude = "anthropic:claude-opus-5-6"
    private val gpt = "openai:gpt-5"
    private val gemini = "gemini:gemini-2.5-pro"
    private val all = listOf(claude, gpt, gemini)

    init { all.forEach { prices[it] = AiModelPrice(it, "4", "20") } }

    private fun events(vararg data: String) = data.joinToString("") { "data: $it\n\n" }

    private fun answer(model: String, args: String = """{"n":3}""", name: String = AiModelRef.parse(model)!!.id): String {
        val text = Json.encodeToString(kotlinx.serialization.serializer<String>(), args)
        return when (model) {
            claude -> "event: ping\n" + events("""{"type":"ping"}""", """{"type":"message_start","message":{"model":"$name","usage":{"input_tokens":400,"cache_read_input_tokens":20,"output_tokens":1}}}""",
                """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}""", """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"x"}}""", """{"type":"content_block_stop","index":0}""",
                """{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"t","name":"Look","input":{}}}""",
                """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":""}}""", """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":$text}}""", """{"type":"content_block_stop","index":1}""",
                """{"type":"message_delta","delta":{"stop_reason":"tool_use"},"usage":{"output_tokens":120}}""", """{"type":"message_stop"}""")
            gpt -> events("""{"type":"response.created","response":{"status":"in_progress"}}""", """{"type":"response.output_item.added","item":{"type":"function_call","name":"Look"}}""", """{"type":"response.function_call_arguments.delta","delta":$text}""",
                """{"type":"response.completed","response":{"status":"completed","model":"$name","usage":{"input_tokens":420,"output_tokens":120},"output":[{"type":"reasoning"},{"type":"function_call","name":"Look","arguments":$text,"call_id":"c"}]}}""")
            else -> events("""{"candidates":[{"content":{"parts":[{"text":"I look","thought":true}]}}],"modelVersion":"$name"}""",
                """{"candidates":[{"content":{"parts":[{"functionCall":{"name":"Look","args":$args}}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":420,"candidatesTokenCount":20,"thoughtsTokenCount":100},"modelVersion":"$name"}""")
        }
    }

    private var number = 0
    private fun ask(model: String, session: AiSession = session()): AgentReply =
        session.open(session.priceTask(model, 3, "50") as AiOffer.Ready, progress = { shown += it }).ask("t-${++number}", prompt)

    @Test fun everyProviderGetsItsOwnFormatAndTheKeyOnlyInItsHeader() {
        for (m in all) {
            seen.clear(); bodies.clear(); shown.clear()
            reply = answer(m)
            val before = ledger.total()!!
            val r = ask(m) as AgentReply.Calls
            assertEquals("Look", r.calls.single().tool)
            assertEquals("3", r.calls.single().args.getValue("n").jsonPrimitive.content)
            // 420 tokens at USD 4 and 120 at USD 20 for a million.
            assertEquals(m, AiUsage(420, 120, BigDecimal("0.004080")), r.usage)
            assertEquals(r.reservedUsd, ledger.total()!! - before)
            assertTrue(r.reservedUsd > r.usage!!.costUsd)
            assertEquals("Look", shown.last().tool)
            val sent = seen.single()
            val body = bodies.single()
            assertEquals(AiModelRef.provider(m).host, sent.url.host)
            assertTrue(sent.url.isHttps && sent.body!!.isOneShot())
            assertFalse(secret in body.toString() || secret in sent.url.toString())
            assertEquals(1, sent.headers.count { secret in it.second })
        }
    }

    @Test fun theRequestsHoldWhatTheProvidersAskFor() {
        for (m in all) { reply = answer(m); ask(m) }
        val (a, o, g) = bodies
        assertEquals("2026-10-21", seen[0].header("anthropic-version"))
        assertEquals(secret, seen[0].header("x-api-key"))
        assertEquals("/v1/messages", seen[0].url.encodedPath)
        assertEquals("Rules", a["system"]!!.jsonPrimitive.content)
        assertEquals("a forced call is refused by current models", "auto", a["tool_choice"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("object", a["tools"]!!.jsonArray.single().jsonObject["input_schema"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertTrue(a.keys.none { it in setOf("temperature", "top_p", "top_k", "fallbacks", "thinking") })

        assertEquals("Bearer $secret", seen[1].header("Authorization"))
        assertEquals("/v1/responses", seen[1].url.encodedPath)
        assertEquals("false", o["store"]!!.jsonPrimitive.content)
        assertEquals("required", o["tool_choice"]!!.jsonPrimitive.content)
        assertEquals("Look", o["tools"]!!.jsonArray.single().jsonObject["name"]!!.jsonPrimitive.content)

        assertEquals(secret, seen[2].header("x-goog-api-key"))
        assertEquals("/v1beta/models/gemini-2.5-pro:streamGenerateContent", seen[2].url.encodedPath)
        assertEquals("alt=sse", seen[2].url.query)
        assertEquals("false", g["store"]!!.jsonPrimitive.content)
        assertEquals("ANY", g["toolConfig"]!!.jsonObject["functionCallingConfig"]!!.jsonObject["mode"]!!.jsonPrimitive.content)
        for (b in listOf(a, o)) assertEquals("true", b["stream"]!!.jsonPrimitive.content)
    }

    @Test fun anAnswerThatIsCutOffOrDamagedIsNeverUsed() {
        for (m in all) {
            // The last event is missing, then its end, then the connection brings nothing.
            for (cut in listOf(answer(m).trimEnd().substringBeforeLast("data: "), answer(m).trimEnd().dropLast(5), "")) {
                reply = cut
                assertFalse("$m: ${cut.takeLast(60)}", ask(m) is AgentReply.Calls)
            }
            reply = answer(m, args = "[1]")
            assertFalse(m, ask(m) is AgentReply.Calls)
            reply = "data: no json\n\n"
            assertTrue(m, ask(m) is AgentReply.Failed)
            type = "text/html"; reply = answer(m)
            assertTrue(m, ask(m) is AgentReply.Failed)
            type = "text/event-stream"
        }
        reply = answer(claude).replace("\"tool_use\"},\"usage\"", "\"max_tokens\"},\"usage\"")
        assertEquals("The answer was cut off.", (ask(claude) as AgentReply.Unreadable).reason)
        reply = answer(claude).replace("\"tool_use\"},\"usage\"", "\"refusal\"},\"usage\"")
        assertEquals("The model refused.", (ask(claude) as AgentReply.Unreadable).reason)
        reply = answer(gemini).replace("\"STOP\"", "\"SAFETY\"")
        assertTrue("SAFETY" in (ask(gemini) as AgentReply.Unreadable).reason)
        reply = answer(gpt).replace("\"status\":\"completed\"", "\"status\":\"incomplete\",\"incomplete_details\":{\"reason\":\"max_output_tokens\"}")
        assertEquals("The answer was cut off.", (ask(gpt) as AgentReply.Unreadable).reason)
    }

    @Test fun anotherModelThanTheChosenOneIsRefused() {
        reply = answer(gpt, name = "gpt-5-2025-08-07")
        assertTrue("a version with a date is the same model", ask(gpt) is AgentReply.Calls)
        for (name in listOf("gpt-5-mini", "gpt-5.5", "gpt-4o", "")) {
            reply = answer(gpt, name = name)
            val r = ask(gpt) as AgentReply.Failed
            assertTrue(r.reason, "not with gpt-5" in r.reason && !r.again)
        }
    }

    @Test fun aRefusedRequestSaysWhyWithoutTheKey() {
        type = "application/json"
        fun failed(code: Int, message: String, m: String = gpt): AgentReply.Failed {
            status = code
            reply = """{"error":{"message":"$message","type":"x"}}"""
            return ask(m) as AgentReply.Failed
        }
        val denied = failed(401, "Incorrect API key provided: $secret")
        assertTrue("denied access" in denied.reason && !denied.again && secret !in denied.reason)
        assertFalse(secret in failed(400, "Bad header $secret").reason)
        assertTrue("credit balance" in failed(400, "Your credit balance is too low", claude).reason)
        assertTrue("does not know the model" in failed(404, "").reason)
        for (code in listOf(429, 500, 503, 529)) assertTrue(failed(code, "busy", claude).again)
        wait = "7"
        assertEquals(7_000L, failed(429, "slow down").waitMs)
        wait = null
        status = 429
        reply = """{"error":{"status":"RESOURCE_EXHAUSTED","details":[{"@type":"a"},{"retryDelay":"31.5s"}]}}"""
        assertEquals(31_500L, (ask(gemini) as AgentReply.Failed).waitMs)
        // The same words can come in the middle of an answer.
        status = 200
        type = "text/event-stream"
        reply = events("""{"type":"message_start","message":{"model":"claude-opus-5-6","usage":{"input_tokens":9}}}""", """{"type":"error","error":{"type":"overloaded_error","message":"x"}}""")
        val late = ask(claude) as AgentReply.Failed
        assertTrue(late.again && late.usage!!.input == 9)
    }

    @Test fun nothingLeavesThePhoneWithoutAPriceAndRoomInTheLimit() {
        val s = session()
        fun blocked(o: AiOffer) = (o as AiOffer.Blocked).reason
        assertTrue("Enter the price" in blocked(s.priceTask("openai:gpt-6", 3, "50")))
        assertTrue("more than what is left" in blocked(s.priceTask(claude, 3, "0.10")))
        assertTrue("exact name" in blocked(s.priceTask("vendor/model", 3, "50")))
        assertTrue("limit" in blocked(s.priceTask(claude, 3, "many")))
        val offer = s.priceTask(claude, 2, "50") as AiOffer.Ready
        // 33,200 tokens at USD 4 and 8,192 at USD 20 for a million, twice.
        assertEquals(BigDecimal("0.593280"), offer.atMostUsd)
        assertTrue(seen.isEmpty() && ledger.total()!!.signum() == 0)
        // A price that the owner raises after the consent does not raise what was agreed.
        prices[claude] = AiModelPrice(claude, "400", "2000")
        assertTrue("agreed sum" in (s.open(offer).ask("late", prompt) as AgentReply.Failed).reason)
        prices.remove(claude)
        assertTrue("missing" in (s.open(offer).ask("later", prompt) as AgentReply.Failed).reason)
        assertTrue(seen.isEmpty() && ledger.total()!!.signum() == 0)
    }

    @Test fun theAgreedSumEndsATask() {
        val s = session()
        val model = s.open(s.priceTask(claude, 1, "50") as AiOffer.Ready)
        reply = answer(claude)
        val first = model.ask("a", prompt)
        assertTrue(first is AgentReply.Calls)
        val second = model.ask("b", prompt) as AgentReply.Failed
        assertTrue("agreed sum" in second.reason)
        assertEquals(first.reservedUsd, ledger.total())
    }

    @Test fun aCancelledRequestStaysReservedAndGivesNoAnswer() {
        val s = session()
        val model = s.open(s.priceTask(claude, 3, "50") as AiOffer.Ready)
        reply = answer(claude)
        during = { model.cancel() }
        val r = model.ask("a", prompt) as AgentReply.Failed
        assertEquals("Cancelled.", r.reason)
        assertTrue(r.reservedUsd.signum() > 0 && !r.again)
        assertEquals(1, seen.size)
        assertTrue(model.ask("b", prompt) is AgentReply.Failed)
        assertEquals("nothing is sent after a cancellation", 1, seen.size)
    }

    @Test fun anAnswerToAQuestionIsCheckedLikeEveryOther() {
        val question = ChatPrompt.of(claude, "Where is support?", ChatMessage(2, 0, false, "x", evidence = listOf(ChatEvidence("S1", "chart", "Support 1.10", "Support 1.10"))))!!
        fun says(text: String) = events("""{"type":"message_start","message":{"model":"claude-opus-5-6","usage":{"input_tokens":90,"output_tokens":1}}}""", """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":${Json.encodeToString(kotlinx.serialization.serializer<String>(), text)}}}""", """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":40}}""", """{"type":"message_stop"}""")
        fun send(): ChatPrompt.Result = session().let { it.send(it.priceAnswer(question, "50") as AiOffer.Ready, question) }
        reply = says("```json\n{\"answer\":\"Support is at 1.10.\",\"cites\":[\"S1\"],\"missing\":\"\"}\n```")
        assertEquals("Support is at 1.10.", (send() as ChatPrompt.Result.Answered).text)
        reply = says("{\"answer\":\"Support is at 1.10.\",\"cites\":[\"S9\"],\"missing\":\"\"}")
        assertTrue(send() is ChatPrompt.Result.Blocked)
        assertNull("no tools are offered for one answer", bodies.last()["tools"])
    }

    @Test fun theNameOfAModelDecidesTheProvider() {
        assertEquals(AiModelRef(AiProvider.OPENROUTER, "vendor/model"), AiModelRef.parse("vendor/model"))
        for (m in all) assertEquals(m, AiModelRef.parse(m)!!.text)
        assertEquals("claude-opus-5-6", AiModelRef.name(claude))
        assertEquals("model", AiModelRef.name("vendor/model"))
        for (bad in listOf("", "model", "other:model", "openai:", "gemini:gemini-pro-latest", "openai:a b", "anthropic:../x", "openrouter/auto", "gemini:a/b")) assertNull(bad, AiModelRef.parse(bad))
        assertEquals("gemini-2.5-pro", AiModelRef.of(AiProvider.GEMINI, "models/gemini-2.5-pro")!!.id)
        // The public list writes a point where Anthropic writes a dash.
        val list = listOf(RemoteModelRecord("anthropic/claude-opus-5.6", promptPricePerToken = 0.000004, completionPricePerToken = 0.00002), RemoteModelRecord("google/gemini-2.5-pro", promptPricePerToken = 0.00000125, completionPricePerToken = 0.0))
        assertEquals(AiModelPrice(claude, "4", "20"), AiModelRef.parse(claude)!!.listed(list))
        assertNull("a price of nothing is no price", AiModelRef.parse(gemini)!!.listed(list))
        assertFalse(AiModelPrice(claude, "0", "1").valid || AiModelPrice(claude, "-1", "1").valid || AiModelPrice(claude, "1e9", "1").valid)
    }

    @Test fun anotherModelLimitOrPriceEndsTheConsent() {
        val price = AiModelPrice(claude, "4", "20")
        val s = MasterAiSettings().with(claude, "5", price).copy(answerAtOnce = true)
        assertTrue(s.mayAnswerAtOnce)
        assertTrue(s.with(claude, "5", price).mayAnswerAtOnce)
        assertFalse(s.with(claude, "5", price.copy(inputUsd = "9")).mayAnswerAtOnce)
        assertFalse(s.with(claude, "6", price).mayAnswerAtOnce)
        assertFalse(s.with(gpt, "5").mayAnswerAtOnce)
        assertNotNull("the price of the earlier model stays", s.with(gpt, "5", AiModelPrice(gpt, "1", "2")).price(AiModelRef.parse(claude)!!))
        assertEquals("settings of an earlier version stay readable", "vendor/model", Json.decodeFromString(MasterAiSettings.serializer(), """{"model":"vendor/model","limitUsd":"2"}""").model)
    }

    @Test fun aKeyIsCheckedWithTheListOfModels() {
        type = "application/json"
        reply = """{"data":[{"id":"gpt-5"},{"id":"gpt-5"},{"id":"gpt-latest"},{"id":"a-model"}]}"""
        assertEquals(listOf("a-model", "gpt-5"), (session().check(AiProvider.OPENAI) as AiKeyCheck.Works).models)
        reply = """{"models":[{"name":"models/gemini-2.5-pro","supportedGenerationMethods":["generateContent"]},{"name":"models/embed","supportedGenerationMethods":["embedContent"]}]}"""
        assertEquals(listOf("gemini-2.5-pro"), (session().check(AiProvider.GEMINI) as AiKeyCheck.Works).models)
        assertTrue(seen.all { it.method == "GET" })
        status = 401
        assertEquals("Anthropic did not accept the key.", (session().check(AiProvider.ANTHROPIC) as AiKeyCheck.Failed).reason)
        assertEquals("a check costs nothing", 0, ledger.total()!!.signum())
    }
}
