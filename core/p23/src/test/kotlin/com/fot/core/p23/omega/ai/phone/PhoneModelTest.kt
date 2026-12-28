package com.fot.core.p23.omega.ai.phone

import com.fot.core.p23.agent.exam.AgentExam
import com.fot.core.p23.agent.exam.ExamPaper
import com.fot.core.p23.agent.loop.AgentEvidence
import com.fot.core.p23.agent.loop.AgentFixtures
import com.fot.core.p23.agent.loop.AgentLimits
import com.fot.core.p23.agent.loop.AgentNote
import com.fot.core.p23.agent.loop.AgentPrompt
import com.fot.core.p23.agent.loop.AgentPrompts
import com.fot.core.p23.agent.loop.AgentReply
import com.fot.core.p23.agent.loop.AgentRequest
import com.fot.core.p23.agent.loop.AgentTaskState
import com.fot.core.p23.agent.loop.AgentTurn
import com.fot.core.p23.agent.loop.AgentWire
import com.fot.core.p23.agent.loop.EvidenceState
import com.fot.core.p23.agent.loop.NoteKind
import com.fot.core.p23.agent.loop.RequestState
import com.fot.core.p23.omega.ai.AiModelRef
import com.fot.core.p23.omega.ai.AiProvider
import com.fot.core.p23.omega.ai.AiSession
import com.fot.core.p23.omega.ai.AiOffer
import com.fot.core.p23.qx.QxBudgetLedger
import com.fot.core.p23.qx.chat.ChatEvidence
import com.fot.core.p23.qx.chat.ChatMessage
import com.fot.core.p23.qx.chat.ChatPrompt
import com.fot.core.p23.qx.chat.MasterAiSettings
import java.util.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The model on the phone without the model: a script writes what LFM3 would write. */
class PhoneModelTest {
    @get:Rule val folder = TemporaryFolder()

    private class Engine(override val context: Int = 4_096, private val answer: (PhoneRequest) -> PhoneReply) : PhoneEngine {
        val requests = ArrayList<PhoneRequest>()
        var stopped = false
        override fun run(request: PhoneRequest, characters: (Int) -> Unit): PhoneReply { requests += request; characters(7); return answer(request) }
        override fun cancel() { stopped = true }
    }

    private val tools = AgentFixtures(java.nio.file.Files.createTempDirectory("fot").toFile()).tools().specs()
    private val open = AgentPrompts.next(AgentFixtures(java.nio.file.Files.createTempDirectory("fot").toFile()).let { it.task() }, emptyList(), tools, false).tools

    private fun xml(tool: String, vararg values: Pair<String, String>) = "<tool_call>\n<function=$tool>\n" + values.joinToString("") { (k, v) -> "<parameter=$k>\n$v\n</parameter>\n" } + "</function>\n</tool_call>"
    private fun names(tools: String) = (Json.parseToJsonElement(tools) as JsonArray).map { (((it as JsonObject).getValue("function") as JsonObject).getValue("name") as JsonPrimitive).content }

    @Test fun theCallsOfTheModelAreRead() {
        val calls = PhonePrompt.calls("<think></think>\n" + xml("StudyFormula", "formula" to "mean(volume,6) < mean(volume,48)") + "\n" + xml("Finish", "answer" to "Two lines:\nthe \"end\"", "cites" to "E1, E2"), tools + open)
        assertEquals(listOf("StudyFormula", "Finish"), calls.map { it.tool })
        assertEquals("mean(volume,6) < mean(volume,48)", (calls[0].args["formula"] as JsonPrimitive).content)
        assertEquals("Two lines:\nthe \"end\"", (calls[1].args["answer"] as JsonPrimitive).content)
        fun cites(raw: String) = (PhonePrompt.calls(xml("Finish", "answer" to "x", "cites" to raw), open).single().args["cites"] as JsonArray).map { (it as JsonPrimitive).content }
        for (raw in listOf("[\"E1\", \"E2\"]", "[E1, E2]", "E1,E2", "E1\nE2", "- E1\n- E2")) assertEquals(raw, listOf("E1", "E2"), cites(raw))
        assertEquals(emptyList<String>(), cites("[]"))
        // The values pass the same check as those of every other model.
        val backtest = tools.first { it.name == "RunBacktest" }
        val args = PhonePrompt.calls(xml("RunBacktest", "strategyId" to "Trend.MA_adx_pullback", "maxBars" to "500"), tools).single().args
        assertEquals(mapOf("strategyId" to "trend.ma_adx_pullback", "maxBars" to "500"), AgentWire.arguments(backtest, args))
        assertThrows(IllegalArgumentException::class.java) { AgentWire.arguments(backtest, PhonePrompt.calls(xml("RunBacktest", "strategyId" to "trend.ma_adx_pullback", "maxBars" to "many"), tools).single().args) }
        assertThrows(IllegalArgumentException::class.java) { AgentWire.arguments(backtest, PhonePrompt.calls(xml("RunBacktest", "strategyId" to "mine"), tools).single().args) }
        // Other models write JSON.
        assertEquals("E1", (PhonePrompt.calls("<tool_call>{\"name\":\"ReadEvidence\",\"arguments\":{\"id\":\"E1\"}}</tool_call>", open).single().args["id"] as JsonPrimitive).content)
        assertEquals("InspectVolatility", PhonePrompt.calls("```json\n{\"calls\":[{\"tool\":\"InspectVolatility\"}]}\n```", open).single().tool)
        assertEquals("a long answer keeps its first calls", AgentWire.MAX_CALLS, PhonePrompt.calls(xml("InspectVolatility").repeat(9), open).size)
        assertEquals("what is whole before the end counts", 1, PhonePrompt.calls(xml("InspectVolatility") + "<tool_call>\n<function=Fin", open).size)
    }

    @Test fun textWithoutACallIsNoAnswer() {
        fun fault(text: String) = assertThrows(IllegalArgumentException::class.java) { PhonePrompt.calls(text, open) }.message!!
        assertTrue("no tool call" in fault("The trend is up."))
        assertTrue("no tool call" in fault("Call {\"tool\":\"Finish\"} now"))
        assertTrue("wrote nothing" in fault("<think>The owner wants"))
        assertTrue("wrote nothing" in fault("</think>  "))
        assertTrue("ended inside" in fault("Good. <tool_call>\n<function=Finish>\n<parameter=answer>\nThe"))
        assertTrue("agreed form" in fault("<tool_call>Finish()</tool_call>"))
        assertTrue("a call in a thought is no call", "wrote nothing" in fault("<think>" + xml("InspectVolatility") + "</think>"))
    }

    /** LFM3 answers in plain text once the results stand in the request, and it sometimes thinks before a lone end mark. */
    @Test fun plainTextIsTheAnswerWhereOneIsAskedFor() {
        val turns = listOf(AgentTurn("E1", true, "StudyFormula", mapOf("formula" to "close"), "E1 OK"), AgentTurn("E2", false, "InspectVolatility", emptyMap(), "E2 FAILED"))
        fun read(text: String, prompt: AgentPrompt) = PhonePrompt.calls(text, prompt).single().also { assertEquals("Finish", it.tool) }.args
        fun text(o: JsonObject) = (o["answer"] as JsonPrimitive).content
        fun cites(o: JsonObject) = (o["cites"] as JsonArray).map { (it as JsonPrimitive).content }
        val asked = AgentPrompt("", "", open, turns)
        read("Buyers took 40 %, so YES.</think>NO. They took 40 % (E2).", asked).let { assertEquals("NO. They took 40 % (E2).", text(it)); assertEquals(listOf("E2"), cites(it)) }
        assertEquals("without a name it rests on the results that were shown", listOf("E1"), cites(read("NO. It did not hold.", asked)))
        assertEquals("the facts alone need no result", emptyList<String>(), cites(read("The trend is up.", AgentPrompt("", "", open))))
        assertEquals("a call is still a call", "InspectVolatility", PhonePrompt.calls("I look." + xml("InspectVolatility"), asked).single().tool)
        val verdict = AgentPrompts.review(AgentFixtures(folder.newFolder()).task(), emptyList(), "x", emptyList(), "")
        assertThrows("a check of an answer is no answer", IllegalArgumentException::class.java) { PhonePrompt.calls("It holds.", verdict) }
        val endless = "So the result says that nothing held, but wait, it also says ".repeat(30)
        assertTrue("three sentences" in assertThrows(IllegalArgumentException::class.java) { PhonePrompt.calls(endless, asked) }.message!!)
        assertEquals("a long answer with an end stays", 1, PhonePrompt.calls("$endless no.", asked).size)
        assertEquals("a short one needs no full stop", "UNKNOWN", text(read("UNKNOWN", asked)))
        for (t in listOf("", "<think>so", "<tool_call>\n<function=Study")) assertThrows(IllegalArgumentException::class.java) { PhonePrompt.calls(t, asked) }
    }

    /** What ran stands as calls with results. A repeated look shows the whole result, and notes arrive also before the first call. */
    @Test fun whatRanIsShownAsTurns() {
        val f = AgentFixtures(folder.newFolder())
        val room = PhonePrompt.room(4_096)
        val output = "status: OK\nbars: 9000\nanswer: It held.\n" + "found: HELD. ".repeat(20)
        val first = AgentPrompts.next(f.task().copy(notes = listOf(AgentNote(1, NoteKind.OWNER, "Only the last week."))), emptyList(), tools, false, room = room)
        assertTrue(first.turns.isEmpty() && "The owner says: Only the last week." in first.then)
        val task = f.task().copy(evidence = List(9) { AgentEvidence("E${it + 1}", "StudyFormula", mapOf("formula" to "close"), "s", EvidenceState.OK, output, request = it) })
        val p = AgentPrompts.next(task, emptyList(), tools, false, room = room)
        assertEquals("the newest results, in order", listOf("E5", "E6", "E7", "E8", "E9"), p.turns.map { it.id }.takeLast(5))
        assertTrue(p.turns.last().result, p.turns.last().result.startsWith("E9 OK\nanswer: It held.") && "bars:" !in p.turns.last().result)
        assertTrue("the goal and the last result stand at the end", task.goal in p.then && "(E9)" in p.then)
        val again = AgentPrompts.next(task.copy(requests = listOf(AgentRequest(1, "x", "next step", RequestState.ANSWERED, detail = "reads E1"))), emptyList(), tools, false, room = room)
        assertEquals("what the model asked to read is there", "E1", again.turns.first().id)
        val json = (Json.parseToJsonElement(PhonePrompt.turns(p.turns)) as JsonArray).last() as JsonObject
        assertEquals("StudyFormula", (json["tool"] as JsonPrimitive).content)
        assertEquals("close", ((json["args"] as JsonObject)["formula"] as JsonPrimitive).content)
        assertFalse("the model is not offered a call for its answer", "Finish" in names(PhonePrompt.tools(p.tools)))
    }

    private fun size(p: AgentPrompt) = listOf(p.system, p.user, p.then, PhonePrompt.tools(p.tools)).sumOf(PhoneTokens::count) +
        p.turns.sumOf { t -> PhoneTokens.count(t.tool) + PhoneTokens.count(t.result) + t.args.entries.sumOf { PhoneTokens.count(it.key) + PhoneTokens.count(it.value) } }

    /** Words, digits and other scripts in any mixture: the state, the rules and the tools stay inside the size that was agreed. */
    @Test fun everyRequestFitsIntoThePhone() {
        val f = AgentFixtures(folder.newFolder())
        val r = Random(4)
        val letters = "abc 123.45\"\\\n ئەوە بازاڕە 📈"
        fun words(n: Int) = String(CharArray(n) { letters[r.nextInt(letters.length)] })
        val offered = f.tools(privateAllowed = true).specs()
        val world = f.tools().world()
        val most = 4_096 - PhonePrompt.OUTPUT
        repeat(150) {
            val task = f.task(goal = words(1 + r.nextInt(400))).copy(plan = List(r.nextInt(9)) { words(160) }, found = offered.map { it.name }.shuffled(r).take(r.nextInt(12)),
                requests = List(r.nextInt(20)) { AgentRequest(it + 1, "x-$it", "next step", RequestState.ANSWERED) },
                evidence = List(r.nextInt(AgentLimits.MAX_CALLS + 1)) { AgentEvidence("E${it + 1}", offered[r.nextInt(offered.size)].name, mapOf("formula" to words(r.nextInt(300))), "s", EvidenceState.OK, words(r.nextInt(8_000)), request = r.nextInt(20)) },
                notes = List(r.nextInt(12)) { AgentNote(1, NoteKind.entries[r.nextInt(3)], words(r.nextInt(700))) })
            fun check(p: AgentPrompt) { val size = size(p); assertTrue("$size", size <= most) }
            for (scale in listOf(1.0, 0.75)) {
                val room = PhonePrompt.room(4_096, scale)
                val p = AgentPrompts.next(task, world, offered, it % 5 == 0, room = room)
                check(p)
                if (it % 5 != 0) assertTrue(p.tools.map { t -> t.name }.toString(), p.tools.map { t -> t.name }.containsAll(listOf("ReadEvidence", "AskOwner", "Finish", "FindTools")))
                assertTrue("the goal is never cut", task.goal in p.user)
                val cites = task.evidence.map { e -> e.id }.shuffled(r).take(4)
                check(AgentPrompts.review(task, world, words(700), cites, words(200), room))
            }
        }
    }

    /** What the facts say and which tools are open, on a usual question. */
    @Test fun aSmallRequestStillShowsTheMarketAndTheRightTools() {
        val f = AgentFixtures(folder.newFolder())
        val world = f.tools().world()
        fun first(goal: String) = AgentPrompts.next(f.task(goal), world, tools, false, room = PhonePrompt.room(4_096))
        val p = first("Does the formula std(close,24)/close go with the next move of this market? Begin with YES or NO.")
        assertTrue(p.tools.map { it.name }.toString(), p.tools.any { it.name == "StudyFormula" })
        for (w in world) assertTrue(w.name, "${w.name}: " in p.user)
        assertTrue("the limits stay", "Limit: One exchange only." in p.user || "Limit: Not the volume of the whole market." in p.user)
        assertFalse("long decimals cost room", Regex("\\d+\\.\\d{8,}").containsMatchIn(p.user))
        assertTrue(first("How wild is the volatility now?").tools.any { it.name == "InspectVolatility" })
        assertTrue(first("ئاستەکانی پشتگیری لە کوێن؟").tools.map { it.name }.containsAll(listOf("StudyPriceLevels", "InspectVolatility", "GetMarketStructure", "FindTools")))
        assertTrue(p.tools.size <= 9 && p.tools.none { it.name == "UpdatePlan" })
        assertTrue("the larger models see what they saw before", AgentPrompts.next(f.task(), world, tools, false).tools.any { it.name == "UpdatePlan" })
    }

    /** The whole way of an exam question in the form of LFM3: facts, tools, results, final answer and check fit and are understood. */
    @Test fun aCarefulModelPassesTheExamInsideThePhone() {
        val engine = Engine { q ->
            val open = names(q.tools)
            val goal = q.user.substringAfter("Goal of the owner: ").substringBefore("\n\nKnown now:")
            val formula = Regex("formula (\\S+)").find(goal)?.groupValues?.get(1)
            PhoneReply.Text("<think></think>" + when {
                "Verdict" in open -> xml("Verdict", "holds" to "True")
                formula != null && "StudyFormula" !in q.turns -> if ("StudyFormula" in open) xml("StudyFormula", "formula" to formula) else xml("FindTools", "query" to "StudyFormula")
                formula != null -> if ("found: HELD" in q.turns) "YES. The study found it in both parts (E1)." else if ("The study needs" in q.turns) "UNKNOWN. There are too few bars (E1)." else "NO. It did not hold."
                "order book" in goal -> "UNKNOWN. No order book is connected."
                "buyers" in goal -> Regex("Buyers: took ([0-9.]+) %").find(q.user)?.let { if (it.groupValues[1].toDouble() > 50) "YES. They took ${it.groupValues[1]} %, more than 50 %." else "NO. They took ${it.groupValues[1]} %, less than 50 %." } ?: "UNKNOWN. The source does not say it."
                else -> Regex("(wilder|calmer) than ([0-9.]+) %").find(q.user)!!.let { m -> (if (m.groupValues[1] == "wilder") "YES, " else "NO, ") + m.value + " of them." }
            })
        }
        for (seed in 1L..2L) {
            val result = AgentExam(PhoneAgentModel(engine), "phone:test", ExamPaper(seed), "exam-$seed", { 5L }, sleep = {}).run()
            assertTrue(result.text + result.answers.filter { it.said != it.truth }.map { it.question to it.reason }, result.passed)
            assertEquals("it costs nothing", 0, result.reservedUsd.toBigDecimal().signum())
        }
        for (q in engine.requests) assertTrue(PhoneTokens.count(q.system + q.user + q.tools + q.turns + q.then) <= 4_096 - PhonePrompt.OUTPUT)
    }

    @Test fun aQuestionThatIsTooLongBecomesShorter() {
        val f = AgentFixtures(folder.newFolder())
        var tries = 0
        val engine = Engine { if (++tries < 3) PhoneReply.Failed("Input token ids are too long.", tooLong = true) else PhoneReply.Text(xml("AskOwner", "question" to "Which market?")) }
        val long = List(4) { AgentEvidence("E${it + 1}", "InspectVolatility", emptyMap(), "s", EvidenceState.OK, "The market moved. ".repeat(400), request = 0) }
        val end = f.runner(PhoneAgentModel(engine)).run(f.task().copy(evidence = long))
        assertEquals(end.message, AgentTaskState.ASKS, end.state)
        val sizes = engine.requests.map { PhoneTokens.count(it.system + it.user + it.tools + it.turns + it.then) }
        assertTrue("$sizes", sizes[0] > sizes[1] && sizes[1] > sizes[2])
        // A phone that cannot run the model says it once, and the task waits.
        val broken = f.runner(PhoneAgentModel(Engine { PhoneReply.Failed("The model stopped.") })).run(f.task().copy(id = "agent-test-2"))
        assertEquals(AgentTaskState.PAUSED, broken.state)
        assertEquals("The model stopped.", broken.message)
        assertEquals(1, broken.requests.size)
        val engine2 = Engine { PhoneReply.Text("") }
        PhoneAgentModel(engine2).cancel()
        assertTrue(engine2.stopped)
    }

    @Test fun theModelExplainsAnAnswerOfFot() {
        val said = ChatMessage(2, 0, false, "x", evidence = listOf(ChatEvidence("E1", "structure", "", "The trend is BULLISH. The last high is 420.02.")))
        val question = ChatPrompt.of("phone:test", "What is the trend?", said)!!
        fun ask(text: String) = PhoneAgentModel.answer(Engine { PhoneReply.Text(text) }, question)
        val good = ask("<think>\n</think>\n```json\n{\"answer\":\"The trend is up, last high 420.02.\",\"cites\":[\"E1\"],\"missing\":\"\"}\n```") as ChatPrompt.Result.Answered
        assertEquals(listOf("E1"), good.cited.map { it.id })
        assertTrue(good.warnings.isEmpty())
        val wrong = ask("The trend is up.") as ChatPrompt.Result.Blocked
        assertFalse("nothing was reserved", "eserv" in wrong.reason)
        assertTrue("too long" in (PhoneAgentModel.answer(Engine { PhoneReply.Failed("x", tooLong = true) }, question) as ChatPrompt.Result.Blocked).reason)
    }

    @Test fun theModelOfThePhoneIsNoProviderOfTheInternet() {
        val ref = AiModelRef.parse("phone:LFM3-1.7B_mixed_int4_ekv4096")!!
        assertEquals(AiProvider.PHONE, ref.provider)
        assertEquals("phone:LFM3-1.7B_mixed_int4_ekv4096", ref.text)
        val session = AiSession(QxBudgetLedger(folder.newFile("l")), { error("no price") }, { error("no key") })
        assertTrue(session.priceTask(ref.text, 4, "1") is AiOffer.Blocked)
        // It needs no limit, and it takes no money of a limit that stands there.
        val s = MasterAiSettings(model = ref.text, proposals = 3, answerAtOnce = true)
        assertTrue(s.local && s.ready && s.mayAnswerAtOnce)
        assertEquals(0, s.researchBudget(false).aiProposals)
        assertFalse(MasterAiSettings(model = ref.text).mayAnswerAtOnce)
        assertFalse(MasterAiSettings(model = "vendor/model", answerAtOnce = true).mayAnswerAtOnce)
        val back = s.copy(limitUsd = "2").with(model = "vendor/model")
        assertTrue(back.ready)
        assertFalse("the way back to a provider needs a new consent", back.mayAnswerAtOnce)
        assertNull(ref.listed(emptyList()))
    }
}
