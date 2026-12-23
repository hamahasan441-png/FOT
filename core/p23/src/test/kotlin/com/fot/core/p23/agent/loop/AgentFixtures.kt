package com.fot.core.p23.agent.loop

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.P23Facade
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import java.io.File
import java.math.BigDecimal
import java.util.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Real tools of FOT on made prices, and a model that follows a script. No network and no AI model take part. */
internal class AgentFixtures(folder: File, bars: Int = 1_200) {
    val hour = 3_600_000L
    private val start = 1_600_000_000_000L - 1_600_000_000_000L % (24 * hour)
    var series: MarketSeries = random(bars)
    var now = series.candles.last().openTimeEpochMs + hour
    val trials = TrialRegistry(folder.resolve("trials"))
    val facade = P23Facade(filesDir = null, nowMs = { now }).also { it.toolBackend.currentSeries = { series }; it.toolBackend.trials = { trials } }
    val store = AgentTaskStore(folder.resolve("agent")) { now }
    val shown = ArrayList<AgentTask>()

    fun random(bars: Int, symbol: String = "COIN"): MarketSeries {
        val random = Random(5)
        var price = 100.0
        return MarketSeries(symbol, Timeframe.H1, List(bars) { i ->
            val open = price
            price = open * (1 + 0.004 * random.nextGaussian())
            Candle(start + i * hour, open, maxOf(open, price) * 1.001, minOf(open, price) * 0.999, price, 100.0 + random.nextInt(50))
        }, isSynthetic = false, volumeAvailable = true, datasetId = "set-1", volumeSemantics = DatasetVolumeSemantics.EXCHANGE.label)
    }

    fun tools(privateAllowed: Boolean = false) = FotAgentTools(facade, { now }, { privateAllowed })

    fun task(goal: String = "How strong does the price move, and what is the structure?", limits: AgentLimits = AgentLimits(usd = "1")) =
        AgentTask("agent-test-1", goal, "vendor/model", tools().market()!!, limits, now)

    fun runner(model: AgentModel, tools: AgentTools = tools(), save: (AgentTask) -> Boolean = store::save) =
        AgentRunner(model, tools, save, { now }, { shown += it }, sleep = { now += it })

    companion object {
        fun call(tool: String, args: String = "{}") = ModelCall(tool, Json.parseToJsonElement(args) as JsonObject)
        fun finish(answer: String, vararg cites: String, missing: String = "") =
            call("Finish", """{"answer":${Json.encodeToString(kotlinx.serialization.serializer<String>(), answer)},"cites":[${cites.joinToString(",") { "\"$it\"" }}],"missing":${Json.encodeToString(kotlinx.serialization.serializer<String>(), missing)}}""")
        val ACCEPT = call("Verdict", """{"holds":true}""")
    }

    /** Answers the requests one after the other. A step gets the request, so it can use what the tools returned. */
    class Script(vararg steps: (AgentPrompt) -> List<ModelCall>) : AgentModel {
        private val steps = ArrayDeque(steps.toList())
        val prompts = ArrayList<AgentPrompt>()
        val ids = ArrayList<String>()
        override fun ask(requestId: String, prompt: AgentPrompt): AgentReply {
            ids += requestId
            prompts += prompt
            val step = steps.removeFirstOrNull() ?: return AgentReply.Failed("The script is over.", BigDecimal.ZERO)
            return AgentReply.Calls(step(prompt), BigDecimal("0.01"))
        }
        override fun cancel() = Unit
    }
}
