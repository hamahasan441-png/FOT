package com.fot.feature.autonomous

import com.fot.core.charts.activity.ActivityEnd
import com.fot.core.charts.activity.ActivityKind
import com.fot.core.charts.activity.ActivityStep
import com.fot.core.charts.activity.StepState
import com.fot.core.p23.agent.AgentToolCatalog
import com.fot.core.p23.agent.loop.AgentEvidence
import com.fot.core.p23.agent.loop.AgentLimits
import com.fot.core.p23.agent.loop.AgentMarket
import com.fot.core.p23.agent.loop.AgentRequest
import com.fot.core.p23.agent.loop.AgentTask
import com.fot.core.p23.agent.loop.AgentTaskState
import com.fot.core.p23.agent.loop.EvidenceState
import com.fot.core.p23.agent.loop.RequestState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiStepsTest {
    private val market = AgentMarket("BTCUSD", "1H", "feed")
    private fun request(n: Int, state: RequestState = RequestState.ANSWERED, purpose: String = "next step") = AgentRequest(n, "t-$n", purpose, state)
    private fun call(n: Int, tool: String, request: Int, state: EvidenceState = EvidenceState.OK, args: Map<String, String> = emptyMap()) = AgentEvidence("E$n", tool, args, "quant_researcher", state, request = request)
    private fun task(state: AgentTaskState, requests: List<AgentRequest>, calls: List<AgentEvidence>) = AgentTask("t", "goal", "vendor/model", market, AgentLimits(), 1, state = state, requests = requests, evidence = calls)

    @Test
    fun everyToolIsNamedInPlainWords() {
        val tools = AgentToolCatalog.all.map { it.name }
        assertEquals("a tool without words, or words without a tool", tools.toSet(), AiSteps.tools.keys)
        for (tool in tools) {
            val (_, text) = AiSteps.call(tool, emptyMap())
            assertFalse("$text shows the name of the tool", tool in text)
            assertTrue(text, text.length in 4..64)
        }
        // What the words name is an argument that the tool has.
        for (d in AgentToolCatalog.all) AiSteps.tools.getValue(d.name).detail.let { if (it.isNotEmpty()) assertTrue("${d.name}: $it", d.inputFields.any { f -> f.name == it }) }
        assertEquals(ActivityKind.THINK to "Uses TomorrowsTool", AiSteps.call("TomorrowsTool", emptyMap()))
    }

    @Test
    fun aStepSaysWhatItWorksOn() {
        assertEquals("Calculates rsi", AiSteps.call("CalculateIndicator", mapOf("indicator" to "rsi")).second)
        assertEquals("Opens ETHUSDT 4H", AiSteps.call("OpenChart", mapOf("market" to "ETHUSDT", "barSize" to "4H")).second)
        assertEquals("Opens the chart 4H", AiSteps.call("OpenChart", mapOf("barSize" to "4H")).second)
        assertEquals("Draws: Daily high", AiSteps.call("DrawOnChart", mapOf("kind" to "LEVEL", "label" to "Daily high")).second)
        assertEquals("Tests a formula: close / mean(close, 20)", AiSteps.call("StudyFormula", mapOf("formula" to "close /\n mean(close, 20)")).second)
        val long = AiSteps.call("StudyFormula", mapOf("formula" to "close + ".repeat(60))).second
        assertEquals("a long argument is cut", 64, long.length)
    }

    @Test
    fun theStepsOfATaskOnlyGrow() {
        // The order in which a task stores what it does: a request, its answer, the calls of that request, the next request.
        val history = listOf(
            task(AgentTaskState.RUNNING, listOf(request(1, RequestState.SENT)), emptyList()),
            task(AgentTaskState.RUNNING, listOf(request(1)), listOf(call(1, "GetMarketStructure", 1, EvidenceState.STARTED))),
            task(AgentTaskState.RUNNING, listOf(request(1)), listOf(call(1, "GetMarketStructure", 1), call(2, "OpenChart", 1, EvidenceState.FAILED))),
            task(AgentTaskState.RUNNING, listOf(request(1), request(2, RequestState.SENT)), listOf(call(1, "GetMarketStructure", 1), call(2, "OpenChart", 1, EvidenceState.FAILED))),
            task(AgentTaskState.DONE, listOf(request(1), request(2), request(3, purpose = "check of the answer")), listOf(call(1, "GetMarketStructure", 1), call(2, "OpenChart", 1, EvidenceState.FAILED), call(3, "DrawOnChart", 2))),
        ).map { AiSteps.of(it) }
        history.zipWithNext { a, b -> assertEquals("a step moved", a.map(ActivityStep::id), b.take(a.size).map(ActivityStep::id)) }
        assertEquals(listOf("R1", "E1", "E2", "R2", "E3", "R3"), history.last().map { it.id })
        assertEquals(listOf(StepState.DONE, StepState.DONE, StepState.FAILED, StepState.DONE, StepState.DONE, StepState.DONE), history.last().map { it.state })
        assertEquals(StepState.RUNS, history[0].single().state)
        assertEquals("Checks its answer again", history.last().last().text)
    }

    @Test
    fun anOldOrBrokenRequestIsNoFinishedStep() {
        for (state in listOf(RequestState.UNREADABLE, RequestState.FAILED, RequestState.LOST)) assertEquals(StepState.FAILED, AiSteps.step(request(1, state)).state)
        assertEquals(StepState.FAILED, AiSteps.step(call(1, "GetMarketStructure", 1, EvidenceState.INTERRUPTED)).state)
        // Evidence of a version that stored no request number stays in the list.
        assertEquals(listOf("E1", "R1"), AiSteps.of(task(AgentTaskState.DONE, listOf(request(1)), listOf(call(1, "GetMarketStructure", 0)))).map { it.id })
    }

    @Test
    fun theEndSaysHowTheTaskEnded() {
        fun end(state: AgentTaskState) = AiSteps.activity(task(state, listOf(request(1)), emptyList()), market)
        assertNull(end(AgentTaskState.RUNNING).end)
        assertEquals(ActivityEnd.DONE to "Master AI has an answer", end(AgentTaskState.DONE).run { this.end to ending })
        assertEquals(ActivityEnd.ASKS, end(AgentTaskState.ASKS).end)
        for (state in listOf(AgentTaskState.PAUSED, AgentTaskState.STOPPED, AgentTaskState.CANCELLED)) {
            assertEquals(ActivityEnd.STOPPED, end(state).end)
            assertFalse("an end without an answer never says that there is one", "has an answer" in end(state).ending)
        }
    }

    @Test
    fun lightsStandOnlyOnTheChartThatTheTaskReads() {
        val t = task(AgentTaskState.RUNNING, listOf(request(1)), emptyList())
        assertTrue(AiSteps.activity(t, market).onThisChart)
        assertTrue("the feed can have another name after a restart", AiSteps.activity(t, market.copy(feedId = "other", asOfMs = 5)).onThisChart)
        for (other in listOf(market.copy(symbol = "ETHUSD"), market.copy(timeframe = "4H"), market.copy(datasetId = "ds-1"))) {
            val a = AiSteps.activity(t, other)
            assertFalse(a.onThisChart)
            assertEquals("the capsule names the chart that is read", "BTCUSD 1H", a.market)
        }
    }
}
