package com.fot.core.p23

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
        assertTrue(draw("kind" to "PROJECTION", "price1" to "199", "time2" to date(last), "price2" to "210").refused().contains("1 to 200 bars"))
        assertTrue(draw("kind" to "LINE", "price1" to "110").refused().contains("needs 'time1'"))
        assertTrue(draw("kind" to "LEVEL", "price1" to "150", "time1" to "yesterday").refused().contains("no time like"))
        assertTrue(draw("kind" to "SCRIPT", "price1" to "150").refused().isNotEmpty())
        // The open bar is no observation yet.
        now = last + hour - 1
        assertTrue(draw("kind" to "NOTE", "price1" to "150", "time1" to date(last)).refused().contains("after the last closed bar"))
        assertTrue(editor.state.objects.isEmpty())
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
