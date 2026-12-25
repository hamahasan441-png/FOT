package com.fot.core.p23.agent.loop

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.AgentChart
import com.fot.core.p23.agent.AgentToolCall
import com.fot.core.p23.agent.ChartControl
import com.fot.core.p23.agent.ChartLook
import com.fot.core.p23.agent.ChartMarket
import com.fot.core.p23.agent.ToolCancellation
import com.fot.core.p23.agent.ToolCapabilityState
import com.fot.core.p23.agent.ToolExecutionContext
import com.fot.core.p23.agent.ToolPermission
import com.fot.core.p23.agent.ToolResult
import com.fot.core.p23.agent.UndoneLook
import com.fot.core.p23.agent.loop.AgentFixtures.Companion.ACCEPT
import com.fot.core.p23.agent.loop.AgentFixtures.Companion.call
import com.fot.core.p23.agent.loop.AgentFixtures.Companion.finish
import com.fot.core.p23.agent.loop.AgentFixtures.Script
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Master AI opens charts and chooses what is in view. The chart behind it is a made one. */
class ChartControlTest {
    @get:Rule val folder = TemporaryFolder()
    private val f by lazy { AgentFixtures(folder.root) }

    /** A chart with two built-in markets, one live market and two datasets of the owner. */
    private inner class Chart : ChartControl {
        val all = listOf(ChartMarket("COIN", "COIN", "built-in demo prices", listed = true), ChartMarket("OTHER", "OTHER", "built-in demo prices", listed = true),
            ChartMarket("GOLDUSD", "Gold in dollars", "live"), ChartMarket("ds-1", "SILVER 1H, my-secret-file.csv", "imported bars", datasetId = "ds-1"), ChartMarket("ds-2", "SILVER 4H, second.csv", "imported bars", datasetId = "ds-2"))
        val looks = ArrayList<ChartLook>()
        var opened = 0
        var asOf = 0L
        override fun markets() = all
        override fun open(market: ChartMarket?, timeframe: Timeframe?, asOfMs: Long?): AgentChart {
            if (market?.key == "GOLDUSD") error("Live data is switched off.")
            opened++
            before.addLast(f.series to asOf)
            val name = market?.key ?: f.series.symbol
            val bars = f.random(1_200, name)
            asOf = asOfMs ?: asOf
            f.series = bars.copy(timeframe = timeframe ?: bars.timeframe, datasetId = market?.datasetId, candles = if (asOf > 0) bars.candles.filter { it.openTimeEpochMs + f.hour <= asOf } else bars.candles)
            return AgentChart(f.series, asOf)
        }
        override fun bars(market: ChartMarket, timeframe: Timeframe, count: Int, asOfMs: Long) = f.random(1_200, market.key)
        override val views = ChartControl.VIEWS
        override fun templates() = listOf("builtin.one", "user.custom_1")
        override fun show(look: ChartLook): Map<String, String> { looks += look; return mapOf("inView" to "10 bars") }
        val before = ArrayDeque<Pair<MarketSeries, Long>>()
        override fun undo(): UndoneLook {
            val (bars, time) = before.removeLastOrNull() ?: error("There is no change of Master AI that can be taken back.")
            f.series = bars
            asOf = time
            return UndoneLook("the opening of a chart", AgentChart(bars, time), before.size)
        }
    }
    private val chart by lazy { Chart().also { f.facade.toolBackend.chart = it } }
    private fun tools(names: Boolean = false) = FotAgentTools(f.facade, { f.now }, { false }, chart = { AgentChart(f.series, chart.asOf) }, view = { "view of ${f.series.symbol}" }, namesAllowed = { names })
    private fun date(ms: Long) = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneOffset.UTC).format(Instant.ofEpochMilli(ms))

    private fun run(tool: String, vararg input: Pair<String, String>) =
        f.facade.invokeTool(AgentToolCall(tool, "chart_intelligence_analyst", mapOf(*input), requestedAtMs = f.now), ToolExecutionContext(ToolPermission.entries.toSet(), nowMs = f.now))
    private fun ToolResult.ok() = (this as? ToolResult.Success)?.output ?: throw AssertionError((this as ToolResult.Failure).message)
    private fun ToolResult.refused() = (this as ToolResult.Failure).message

    @Test fun aMarketIsFoundByItsNameAndNothingPrivateIsNamedUnasked() {
        chart
        assertEquals("OTHER", run("OpenChart", "market" to "other").ok()["symbol"])
        assertEquals("ds-2", run("OpenChart", "market" to "silver 4h").ok()["datasetId"])
        val several = run("OpenChart", "market" to "silver", "ownNames" to "true").refused()
        assertTrue(several, "fits 2 markets" in several && "ds-1" in several && "ds-2" in several)
        for (quiet in listOf(run("OpenChart", "market" to "silver"), run("OpenChart", "market" to "silver", "ownNames" to "false")).map { it.refused() }) {
            assertTrue(quiet, "fits 2 markets" in quiet && "Ask the owner" in quiet)
            for (own in listOf("ds-1", "ds-2", "SILVER 1H", "secret")) assertFalse(quiet, own in quiet)
        }
        val none = run("OpenChart", "market" to "platinum").refused()
        assertTrue(none, "COIN, OTHER" in none)
        for (own in listOf("GOLDUSD", "ds-1", "secret")) assertFalse(none, own in none)
        assertTrue("two letters fit too much", "no market" in run("OpenChart", "market" to "ER").refused())
        assertTrue(run("OpenChart", "market" to "gold in DOLLARS").refused().contains("switched off"))

        assertTrue(run("OpenChart").refused().contains("needs market, barSize or asOf"))
        assertTrue(run("OpenChart", "barSize" to "7m").refused().contains("must be one of"))
        assertTrue(run("OpenChart", "asOf" to "soon").refused().contains("is no time"))
        assertTrue(run("OpenChart", "symbol" to "COIN").refused().contains("Unknown input"))

        // The model reads the names of the owner's markets only when the owner allowed it.
        val open = tools().world().single { it.name == "Markets for OpenChart" }
        assertTrue(open.line(), "COIN" in open.value && "OTHER" in open.value && "ds-1" !in open.line() && "GOLDUSD" !in open.line() && "secret" !in open.line() && "has more" in open.limit)
        val allowed = tools(names = true).world().single { it.name == "Markets for OpenChart" }
        assertTrue(allowed.line(), "GOLDUSD (Gold in dollars, live)" in allowed.value && "ds-1" in allowed.value && allowed.limit.isEmpty())
    }

    @Test fun aTimeOpensAReplayAndTheAnswerSaysWhatItIsWorth() {
        chart
        val time = f.series.candles[600].openTimeEpochMs + f.hour
        val r = run("OpenChart", "asOf" to date(time) + " UTC").ok()
        assertEquals(time.toString(), r["asOfMs"])
        assertEquals(601, f.series.candles.size)
        assertTrue(r.getValue("note"), "a judgement here is no test" in r.getValue("note"))
        assertEquals("a day alone is its start", 0L, run("OpenChart", "asOf" to date(time).take(10)).ok().getValue("asOfMs").toLong() % (24 * f.hour))
        assertEquals("0", run("OpenChart", "asOf" to "Latest").ok()["asOfMs"])
        assertEquals(1_200, f.series.candles.size)
    }

    @Test fun whatIsInViewIsCheckedBeforeItChanges() {
        chart
        run("ShowOnChart", "from" to "2020-09-20 10:00", "to" to "2020-09-21", "show" to "smc_evidence, volume", "hide" to "indicators", "view" to "FOOTPRINT", "template" to "builtin.one").ok().let { assertTrue(it.getValue("note").contains("built from bars")) }
        val look = chart.looks.single()
        assertEquals(listOf("smc_evidence", "volume"), look.show)
        assertEquals(listOf("indicators"), look.hide)
        assertEquals(14 * f.hour, look.toMs!! - look.fromMs!!)
        assertEquals("FOOTPRINT", look.view)
        for ((input, why) in listOf(
            arrayOf("to" to "2020-09-21") to "needs from, show", arrayOf("show" to "volume", "to" to "2020-09-21") to "'to' needs an earlier", arrayOf("from" to "2020-09-21", "to" to "2020-09-20") to "'to' needs an earlier",
            arrayOf("show" to "candle") to "no layer 'candle'", arrayOf("show" to "market_events") to "no layer", arrayOf("show" to "volume", "hide" to "volume") to "shown and hidden", arrayOf("view" to "PAPER_TRADING") to "must be one of",
        )) assertTrue("${input.toList()}: ${run("ShowOnChart", *input).refused()}", why in run("ShowOnChart", *input).refused())
        assertEquals("nothing of it reached the chart", 1, chart.looks.size)
    }

    @Test fun indicatorsAreNamedLikeInATemplate() {
        chart
        f.facade.artifacts.saveFormula("band", "upper = ts_max(high, 20); lower = ts_min(low, 20)", "The range of 20 bars", "vendor/model")
        run("ShowOnChart", "add" to "ema(50), my.band", "remove" to "rsi").ok()
        val look = chart.looks.single()
        assertEquals(listOf("ema", "my.band"), look.add.map { if (it.formula == null) it.indicatorId else it.label })
        assertEquals(50.0, look.add.first().params.getValue("period"), 0.0)
        assertEquals("the chart can calculate it", listOf("upper", "lower"), look.add.last().indicator()!!.metadata.outputs.map { it.key })
        assertEquals(listOf("rsi"), look.remove)
        run("ShowOnChart", "remove" to "my.band").ok()
        assertEquals(listOf(look.add.last().indicatorId), chart.looks.last().remove)
        for ((input, why) in listOf(arrayOf("add" to "magic") to "no indicator 'magic'", arrayOf("add" to "ema(0)") to "ema takes", arrayOf("add" to "ema", "remove" to "ema(20)") to "added and removed", arrayOf("add" to "my.other") to "no indicator 'my.other'"))
            assertTrue("${input.toList()}: ${run("ShowOnChart", *input).refused()}", why in run("ShowOnChart", *input).refused())
        assertEquals(2, chart.looks.size)
    }

    @Test fun onlyWhatIsConnectedIsOffered() {
        fun offered(t: FotAgentTools) = t.specs().associateBy { it.name }
        assertFalse(FotAgentTools.VIEW.any { it in offered(f.tools()) })
        assertEquals(ToolCapabilityState.NOT_CONFIGURED, f.facade.toolCapabilities().single { it.name == "OpenChart" }.state)
        assertTrue(run("OpenChart", "market" to "COIN").refused().contains("No chart can be changed here"))
        chart
        val show = offered(tools()).getValue("ShowOnChart")
        assertEquals(listOf("builtin.one", "user.custom_1"), show.fields.single { it.name == "template" }.allowedValues)
        // Without the screens around the chart the model does not hear of them.
        f.facade.toolBackend.chart = object : ChartControl by chart { override val views = emptyList<String>(); override fun templates() = emptyList<String>() }
        assertEquals(listOf("from", "to", "show", "hide", "add", "remove"), offered(tools()).getValue("ShowOnChart").fields.map { it.name })
        assertTrue("view" !in offered(tools()).getValue("OpenChart").fields.map { it.name })
    }

    @Test fun aTaskReadsTwoChartsAndNeverMixesThem() {
        chart
        val model = Script(
            { p -> assertFalse("one chart needs no name", " on COIN" in p.user); listOf(call("GetMarketStructure"), call("OpenChart", """{"market":"OTHER"}"""), call("GetMarketStructure")) },
            { p -> assertTrue(p.user, "E1 GetMarketStructure() OK on COIN 1H, dataset set-1" in p.user && "E3 GetMarketStructure() OK on OTHER 1H" in p.user)
                listOf(call("GetMarketStructure"), call("OpenChart", """{"market":"COIN","asOf":"${date(f.series.candles[800].openTimeEpochMs)}"}"""), call("GetMarketStructure")) },
            { p -> assertTrue(p.user, "already has the result E3" in p.user); listOf(finish("Both structures were read.", "E1", "E3", "E5", missing = "A test.")) },
            { p -> assertTrue(p.user, "E5 GetMarketStructure() OK on COIN 1H at ${date(f.series.candles.last().openTimeEpochMs + f.hour)}" in p.user); listOf(ACCEPT) },
        )
        val done = f.runner(model, tools()).run(f.task())
        assertEquals("${done.message} ${done.notes}", AgentTaskState.DONE, done.state)
        assertEquals(listOf("GetMarketStructure", "OpenChart", "GetMarketStructure", "OpenChart", "GetMarketStructure"), done.evidence.map { it.tool })
        assertEquals("the task ends on the chart that it opened last", tools().market(), done.market)
        assertTrue(done.market.asOfMs > 0 && done.evidence[4].output != done.evidence[0].output)
        assertEquals("the first view is the one of the owner", "view of COIN", done.viewBefore)
        assertEquals(done, f.store.load().single())
    }

    @Test fun aTaskGoesBackToTheChartFromBefore() {
        chart
        val model = Script(
            { p -> assertTrue("nothing to take back yet", p.tools.none { it.name == "UndoChart" }); listOf(call("OpenChart", """{"market":"OTHER"}"""), call("GetMarketStructure")) },
            { listOf(call("UndoChart"), call("GetMarketStructure")) },
            { p -> assertTrue(p.user, "E2 GetMarketStructure() OK on OTHER 1H" in p.user && "E4 GetMarketStructure() OK on COIN 1H" in p.user); listOf(finish("Both structures were read.", "E2", "E4")) },
            { listOf(ACCEPT) },
        )
        val done = f.runner(model, tools()).run(f.task())
        assertEquals("${done.message} ${done.notes}", AgentTaskState.DONE, done.state)
        assertEquals("the task ends on the chart from before", "COIN" to "set-1", done.market.symbol to done.market.datasetId)
        val undone = done.evidence.single { it.tool == "UndoChart" }.output
        assertTrue(undone, "tookBack: the opening of a chart" in undone && "earlierChanges: 0" in undone)
        assertTrue(run("UndoChart").refused().contains("no change of Master AI"))
    }

    @Test fun aChartThatSomebodyElseChangesStopsTheTask() {
        chart
        val real = tools()
        // The owner opens another market after the check and before the tool reads the chart.
        val hasty = object : AgentTools by real {
            override fun run(tool: String, args: Map<String, String>, cancellation: ToolCancellation): ToolRun {
                if (tool == "GetMarketStructure") f.series = f.random(1_200, "MINE")
                return real.run(tool, args, cancellation)
            }
        }
        val paused = f.runner(Script({ listOf(call("GetMarketStructure"), call("InspectVolatility")) }), hasty).run(f.task())
        assertEquals(AgentTaskState.PAUSED, paused.state)
        assertTrue(paused.message, "reads COIN 1H, and the chart shows MINE 1H" in paused.message)
        assertEquals(EvidenceState.FAILED, paused.evidence.single().state)
        assertTrue(paused.evidence.single().output, "left out" in paused.evidence.single().output)

        // A replay that the owner moves is another chart, too.
        f.series = f.random(1_200)
        val moved = f.runner(Script({ chart.asOf = f.series.candles[900].openTimeEpochMs; listOf(call("InspectVolatility")) }), real).run(f.task().copy(id = "agent-test-2"))
        assertEquals(AgentTaskState.PAUSED, moved.state)
        assertTrue(moved.message, "COIN 1H at 20" in moved.message)
        assertTrue(moved.evidence.isEmpty())
    }

    @Test fun aRefusedChartChangesNothingForTheTask() {
        chart
        val done = f.runner(Script(
            { listOf(call("OpenChart", """{"market":"GOLDUSD"}"""), call("InspectVolatility")) },
            { listOf(finish("The volatility was read.", "E2", missing = "Gold is not open.")) }, { listOf(ACCEPT) },
        ), tools()).run(f.task())
        assertEquals("${done.message} ${done.notes}", AgentTaskState.DONE, done.state)
        assertEquals(listOf(EvidenceState.FAILED, EvidenceState.OK), done.evidence.map { it.state })
        assertEquals("COIN", done.market.symbol)
        assertEquals("no second chart, no name", 1, done.evidence.map { it.chart }.distinct().size)
    }
}
