package com.fot.core.p23

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.charts.drawing.DrawingEditor
import com.fot.core.charts.drawing.DrawingObject
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.AgentSkills
import com.fot.core.p23.agent.AgentToolCall
import com.fot.core.p23.agent.ChartDrawingTools
import com.fot.core.p23.agent.ChartDrawings
import com.fot.core.p23.agent.ToolExecutionContext
import com.fot.core.p23.agent.ToolResult
import com.fot.core.p23.agent.loop.FotAgentTools
import com.fot.core.p23.risk.InstrumentSpec
import com.fot.core.p23.risk.MarketContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartDrawingToolsTest {
    private val hour = 3_600_000L
    private val start = 1_600_000_000_000L / hour * hour
    // A gap of two days after 50 bars, as in a market that closes.
    private val bars = List(100) { i -> Candle(start + i * hour + if (i >= 50) 48 * hour else 0, 100.0 + i, 101.0 + i, 99.0 + i, 100.5 + i, 1.0) }
    private val series = MarketSeries("COIN", Timeframe.H1, bars, isSynthetic = false)
    private val last = bars.last().openTimeEpochMs
    private val editor = DrawingEditor()
    private val chart = object : ChartDrawings {
        override fun add(drawing: DrawingObject) = editor.addExisting(drawing)
        override fun remove(id: String) = editor.delete(id)
        override fun own() = editor.state.objects.filter { it.id.startsWith("ai_") }
    }
    private var now = last + hour
    private val facade = P23Facade(filesDir = null, nowMs = { now }).also { it.toolBackend.currentSeries = { series }; it.toolBackend.drawings = chart }

    private fun call(tool: String, vararg input: Pair<String, String>) = facade.invokeTool(AgentToolCall(tool, "chart_intelligence_analyst", input.toMap()), ToolExecutionContext(AgentSkills.byId("chart_intelligence_analyst")!!.permissions))
    private fun draw(vararg input: Pair<String, String>) = call("DrawOnChart", "symbol" to "COIN", "timeframe" to "1H", "label" to "Reason", *input)
    private fun ToolResult.ok() = (this as? ToolResult.Success ?: throw AssertionError("$this")).output
    private fun ToolResult.refused() = (this as ToolResult.Failure).message
    private fun date(ms: Long) = FotAgentTools.date(ms)

    @Test fun observedPricesAndProjectionsAreDrawnApart() {
        val line = draw("kind" to "LINE", "time1" to date(bars[10].openTimeEpochMs + 20 * 60_000), "price1" to "110", "time2" to date(last), "price2" to "150").ok()
        val drawn = editor.state.objects.single()
        assertEquals(line["id"], drawn.id)
        assertEquals("the bar that holds the time", bars[10].openTimeEpochMs, drawn.anchors[0].timeMs)
        assertEquals("AI: Reason", drawn.label)
        assertEquals("COIN", drawn.symbol)
        assertTrue(!drawn.style.dashed)

        draw("kind" to "PROJECTION", "price1" to "199", "time2" to date(last + 10 * hour), "price2" to "230").ok()
        val idea = editor.state.objects.last()
        assertTrue(idea.style.dashed && idea.label.startsWith("AI projection, not observed") && idea.style.colorToken != drawn.style.colorToken)
        assertEquals(last, idea.anchors[0].timeMs)

        draw("kind" to "ZONE", "time1" to date(bars[60].openTimeEpochMs), "price1" to "150", "price2" to "160").ok()
        assertEquals(DrawingTool.RECTANGLE, editor.state.objects.last().tool)
        assertTrue("the owner can undo it", editor.undo() && editor.state.objects.size == 2 && editor.redo())
        // The same call gives the same ID and no second object.
        assertTrue(draw("kind" to "LINE", "time1" to date(bars[10].openTimeEpochMs), "price1" to "110", "time2" to date(last), "price2" to "150").refused().contains(drawn.id))
    }

    @Test fun nothingObservedReachesIntoTheFutureOrFarAway() {
        assertTrue(draw("kind" to "LINE", "time1" to date(bars[10].openTimeEpochMs), "price1" to "110", "time2" to date(last + hour), "price2" to "150").refused().contains("after the last closed bar"))
        assertTrue(draw("kind" to "LEVEL", "price1" to "5").refused().contains("far away"))
        assertTrue(draw("kind" to "NOTE", "price1" to "150", "time1" to date(start - hour)).refused().contains("before the first"))
        assertTrue(draw("kind" to "PROJECTION", "price1" to "199", "time2" to date(last), "price2" to "210").refused().contains("1 to 200 bars after"))
        assertTrue(draw("kind" to "LINE", "price1" to "110").refused().contains("needs 'time1'"))
        assertTrue(draw("kind" to "LEVEL", "price1" to "150", "time1" to "yesterday").refused().contains("no time like"))
        assertTrue(draw("kind" to "SCRIPT", "price1" to "150").refused().isNotEmpty())
        // The open bar is no observation yet.
        now = last + hour - 1
        assertTrue(draw("kind" to "NOTE", "price1" to "150", "time1" to date(last)).refused().contains("after the last closed bar"))
        assertTrue(editor.state.objects.isEmpty())
    }

    @Test fun channelsAndPathsFollowObservedBars() {
        draw("kind" to "CHANNEL", "time1" to date(bars[10].openTimeEpochMs), "price1" to "110", "time2" to date(last), "price2" to "190", "price3" to "120").ok()
        val channel = editor.state.objects.last()
        assertEquals(DrawingTool.PARALLEL_CHANNEL, channel.tool)
        assertEquals("the other side begins at the same bar", listOf(bars[10].openTimeEpochMs to 110.0, last to 190.0, bars[10].openTimeEpochMs to 120.0), channel.anchors.map { it.timeMs to it.price })

        // The middle point lies in the gap: the last bar before it counts.
        draw("kind" to "PATH", "points" to "${date(bars[20].openTimeEpochMs)} @ 120, ${date(bars[49].openTimeEpochMs + 9 * hour)} @ 150.5,${date(bars[70].openTimeEpochMs)}@140").ok()
        val path = editor.state.objects.last()
        assertEquals(DrawingTool.PATH, path.tool)
        assertEquals(listOf(bars[20].openTimeEpochMs to 120.0, bars[49].openTimeEpochMs to 150.5, bars[70].openTimeEpochMs to 140.0), path.anchors.map { it.timeMs to it.price })
        assertTrue(!path.style.dashed && path.label == "AI: Reason")

        assertTrue(draw("kind" to "PATH", "points" to "${date(bars[20].openTimeEpochMs)} @ 120").refused().contains("2 to 8 points"))
        assertTrue(draw("kind" to "PATH", "points" to "${date(bars[20].openTimeEpochMs)} @ 120,${date(last + hour)} @ 130").refused().contains("after the last closed bar"))
        assertTrue(draw("kind" to "PATH", "points" to "${date(bars[20].openTimeEpochMs)} @ 120,${date(bars[19].openTimeEpochMs)} @ 130").refused().contains("rising times"))
        assertTrue(draw("kind" to "PATH", "points" to "${date(bars[20].openTimeEpochMs)} at 120,x").refused().contains("no point like"))
        assertTrue(draw("kind" to "PATH", "points" to "${date(bars[20].openTimeEpochMs)} @ 120,${date(last)} @ NaN").refused().contains("no point like"))
        assertTrue(draw("kind" to "CHANNEL", "time1" to date(bars[10].openTimeEpochMs), "price1" to "110", "time2" to date(last), "price2" to "190").refused().contains("needs 'price3'"))
        assertEquals(2, editor.state.objects.size)
    }

    @Test fun scenariosStartAtTheLastCloseAndSayThatTheyAreIdeas() {
        val up = "${date(last + 5 * hour)} @ 210,${date(last + 12 * hour)} @ 205,${date(last + 20 * hour)} @ 230"
        val r = draw("kind" to "PROJECTION", "points" to up).ok()
        assertTrue(r.getValue("note").contains("Nothing of it was observed"))
        draw("kind" to "PROJECTION", "time2" to date(last + 20 * hour), "price2" to "170").ok()
        val (first, second) = editor.state.objects
        assertEquals(listOf(last to 199.5, last + 5 * hour to 210.0, last + 12 * hour to 205.0, last + 20 * hour to 230.0), first.anchors.map { it.timeMs to it.price })
        assertEquals("both begin at the same close", first.anchors[0], second.anchors[0])
        for (d in listOf(first, second)) assertTrue(d.style.dashed && d.label == "AI projection, not observed: Reason")
        assertTrue(draw("kind" to "PROJECTION", "points" to "${date(last - hour)} @ 190").refused().contains("1 to 200 bars after"))
        assertTrue(draw("kind" to "PROJECTION").refused().contains("needs 'time2'"))
    }

    @Test fun aTradeIdeaTellsWhatItNeedsAfterCosts() {
        val r = draw("kind" to "LONG_IDEA", "price1" to "200", "price2" to "190", "price3" to "220").ok()
        val d = editor.state.objects.single()
        assertEquals(DrawingTool.LONG_POSITION, d.tool)
        assertEquals("AI idea, no order, not observed: Reason", d.label)
        assertEquals(listOf(last to 200.0, last + 20 * hour to 190.0, last + 20 * hour to 220.0), d.anchors.map { it.timeMs to it.price })
        assertEquals("2", r["rewardToRisk"])
        assertTrue(r.getValue("reachedByChance"), r.getValue("reachedByChance").startsWith("33 % of the cases"))
        // Nothing is known about the costs of COIN.
        assertTrue(r.getValue("neededAfterCosts").startsWith("unknown"))
        assertTrue(facade.acceptedPaperEntryAudits().isEmpty())

        facade.toolBackend.contract = { symbol, _ -> MarketContract(InstrumentSpec(symbol, 0.01, 0.01, 0.01, 1e6, 1.0, "CRYPTO", "USD", "test", 0L), ExecutionCosts(slippagePct = 0.5, commissionPct = 0.25), "test", "") }
        // 200 * 0.75 % twice = 3: (10 + 3) / 30.
        assertTrue(draw("kind" to "SHORT_IDEA", "price1" to "200", "price2" to "210", "price3" to "180", "time2" to date(last + 9 * hour)).ok().getValue("neededAfterCosts").startsWith("43 % of the cases"))
        assertEquals(DrawingTool.SHORT_POSITION, editor.state.objects.last().tool)
        assertTrue(draw("kind" to "LONG_IDEA", "price1" to "200", "price2" to "190", "price3" to "202").refused().contains("loses even when it reaches its target"))
        assertTrue(draw("kind" to "LONG_IDEA", "price1" to "200", "price2" to "210", "price3" to "220").refused().contains("stop < entry < target"))
        assertTrue(draw("kind" to "SHORT_IDEA", "price1" to "200", "price2" to "190", "price3" to "180").refused().contains("target < entry < stop"))
        assertTrue(draw("kind" to "LONG_IDEA", "price1" to "200", "price2" to "190", "price3" to "220", "time2" to date(last)).refused().contains("after the last closed bar"))
    }

    @Test fun fotCalculatesTheRangeAndSaysHowOftenItHeld() {
        val random = java.util.Random(4)
        var log = Math.log(100.0)
        fun walk(count: Int, size: Double) = List(count) { log += random.nextGaussian() * size; Math.exp(log) }
        fun bars(closes: List<Double>) = closes.mapIndexed { i, c -> Candle(start + i * hour, c, c * 1.001, c * 0.999, c, 1.0) }
        val calm = walk(900, 0.01)
        val long = MarketSeries("COIN", Timeframe.H1, bars(calm), isSynthetic = false)
        facade.toolBackend.currentSeries = { long }
        val end = long.candles.last()
        now = end.openTimeEpochMs + hour

        // 13 and a half hours are 14 bars.
        val r = draw("kind" to "RANGE", "time2" to date(end.openTimeEpochMs + 13 * hour + 30 * 60_000)).ok()
        val d = editor.state.objects.single()
        val t = end.openTimeEpochMs
        assertEquals("a closed outline that bends at a quarter of the way", listOf(t, t + 3 * hour, t + 14 * hour, t + 14 * hour, t + 3 * hour, t), d.anchors.map { it.timeMs })
        assertEquals(end.close, d.anchors[0].price, 0.0)
        assertTrue(d.anchors[2].price > d.anchors[1].price && d.anchors[1].price > end.close && d.anchors[3].price < d.anchors[4].price && d.anchors[4].price < end.close)
        assertTrue(d.label, Regex("AI projection, not observed: 80 % range, held \\d+ of 32 times\\. Reason").matches(d.label))
        assertTrue(d.style.dashed && r.getValue("note").contains("says nothing about the direction"))
        assertTrue(draw("kind" to "RANGE", "time2" to date(t + 2 * hour)).ok().getValue("bars").startsWith("2 ahead"))
        assertEquals("too short to bend", 4, editor.state.objects.last().anchors.size)
        assertTrue(draw("kind" to "RANGE", "time2" to date(t + 60 * hour)).refused().contains("needs 1201 closed bars. The chart has 900."))

        // When the market got much wilder, the past tells too little.
        val wild = MarketSeries("COIN", Timeframe.H1, bars(calm.take(450) + walk(450, 0.05)), isSynthetic = false)
        facade.toolBackend.currentSeries = { wild }
        assertTrue(draw("kind" to "RANGE", "time2" to date(t + 5 * hour)).refused().contains("moved more than the bars before it had shown"))
        assertEquals(2, editor.state.objects.size)
    }

    @Test fun onlyOwnDrawingsCanBeRemoved() {
        val mine = editor.add(DrawingTool.HORIZONTAL_LINE, listOf(com.fot.core.charts.drawing.DrawingAnchor(last, 150.0)))!!
        val id = draw("kind" to "LEVEL", "price1" to "160").ok().getValue("id")
        assertTrue(call("RemoveDrawing", "id" to mine.id).refused().contains("no drawing"))
        call("RemoveDrawing", "id" to id).ok()
        assertEquals(listOf(mine.id), editor.state.objects.map { it.id })
        repeat(ChartDrawingTools.MAX_OWN) { draw("kind" to "LEVEL", "price1" to "${120 + it}").ok() }
        assertTrue(draw("kind" to "LEVEL", "price1" to "180").refused().contains("Remove one first"))
    }
}
