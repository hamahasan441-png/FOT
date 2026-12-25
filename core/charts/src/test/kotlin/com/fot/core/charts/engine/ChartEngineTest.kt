package com.fot.core.charts.engine

import com.fot.core.charts.ChartViewport
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartEngineTest {
    private fun candles(n: Int, start: Double = 100.0, step: Double = 0.5): List<Candle> =
        (0 until n).map { i ->
            val open = start + i * step
            val close = open + if (i % 2 == 0) 0.4 else -0.2
            Candle(1_700_000_000_000L + i * 3_600_000L, open, maxOf(open, close) + 0.3, minOf(open, close) - 0.3, close, 1_000.0 + i)
        }

    @Test
    fun chartTypesAndTransformsCoverAllRequiredTypesCausally() {
        val src = candles(40)
        val allTypes = ChartType.entries.toSet()
        assertEquals(
            setOf("CANDLESTICK", "OHLC_BARS", "LINE", "AREA", "BASELINE", "HEIKIN_ASHI", "HOLLOW_CANDLES", "RENKO"),
            allTypes.map { it.name }.toSet(),
        )
        val ha = ChartSeriesTransforms.transform(src, ChartType.HEIKIN_ASHI)
        assertEquals(src.size, ha.candles.size)
        assertTrue(ha.isProvisional)
        assertTrue(ha.notes.any { it.contains("provisional", ignoreCase = true) })
        // Hand-checked first Heikin-Ashi values.
        val c0 = src[0]
        assertEquals((c0.open + c0.close) / 2.0, ha.candles[0].open, 1e-9)
        assertEquals((c0.open + c0.high + c0.low + c0.close) / 4.0, ha.candles[0].close, 1e-9)
        assertEquals(maxOf(c0.high, ha.candles[0].open, ha.candles[0].close), ha.candles[0].high, 1e-9)
        // Prefix invariance (causal transform).
        val half = ChartSeriesTransforms.heikinAshi(src.take(20))
        assertEquals(half, ha.candles.take(20))

        val renko = ChartSeriesTransforms.transform(src, ChartType.RENKO, renkoBoxSize = 1.0)
        assertTrue(renko.candles.isNotEmpty())
        assertTrue(renko.notes.any { it.contains("closing prices only", ignoreCase = true) })
        assertEquals("Renko bricks must all have the same body size", 1.0, kotlin.math.abs(renko.candles[0].close - renko.candles[0].open), 1e-9)
        renko.candles.forEach { b ->
            assertEquals(1.0, kotlin.math.abs(b.close - b.open), 1e-9)
            assertTrue(b.close >= b.open && b.low == b.open && b.high == b.close || b.close <= b.open && b.high == b.open && b.low == b.close)
        }
        // Renko ignores wicks/time: modifying a wick without changing closes does not change bricks.
        val wickChanged = src.mapIndexed { i, c -> if (i == 5) c.copy(high = c.high + 50.0, low = c.low - 50.0) else c }
        assertEquals(renko.candles.map { it.open to it.close }, ChartSeriesTransforms.renko(wickChanged, 1.0).map { it.open to it.close })
        // Line-family types keep source candles unchanged.
        listOf(ChartType.CANDLESTICK, ChartType.OHLC_BARS, ChartType.LINE, ChartType.AREA, ChartType.BASELINE, ChartType.HOLLOW_CANDLES).forEach { type ->
            assertEquals(src, ChartSeriesTransforms.transform(src, type).candles)
        }
        assertTrue(ChartSeriesTransforms.heikinAshi(emptyList()).isEmpty())
        assertTrue(ChartSeriesTransforms.renko(emptyList(), 1.0).isEmpty())
    }

    @Test
    fun viewportPanZoomClampAndReplayAreBounded() {
        // Thirty places: the 26 newest bars, then four empty ones. No bar is hidden behind them.
        val v0 = ChartInteraction.initialViewport(total = 100, visibleBars = 30, ahead = 4)
        assertEquals(ChartViewport(74, 26, space = 4), v0)
        assertEquals(ChartViewport(67, 30), ChartInteraction.pan(v0, 100, -7, ahead = 4))
        assertEquals(ChartViewport(72, 28, space = 2), ChartInteraction.pan(v0, 100, -2, ahead = 4))
        assertEquals(v0, ChartInteraction.pan(v0, 100, 99, ahead = 4))
        assertEquals(ChartViewport(0, 30), ChartInteraction.pan(v0, 100, -999, ahead = 4))
        assertEquals("without empty places the last bar ends the view", ChartViewport(70, 30), ChartInteraction.initialViewport(total = 100, visibleBars = 30))

        val zoomedOut = ChartInteraction.zoom(v0, 100, 2.0)
        assertEquals(60, zoomedOut.places)
        assertEquals("the last bar stays in view", 100, zoomedOut.firstVisibleIndex + zoomedOut.visibleCount)
        val zoomedIn = ChartInteraction.zoom(v0, 100, 0.25)
        assertEquals(ChartInteraction.MIN_VISIBLE_BARS, zoomedIn.places)
        assertEquals(100, zoomedIn.firstVisibleIndex + zoomedIn.visibleCount)
        assertEquals("the middle stays in the middle of the past", ChartViewport(35, 30), ChartInteraction.zoom(ChartViewport(20, 60), 100, 0.5))
        val capped = ChartInteraction.zoom(ChartViewport(0, 100), 1000, 100.0)
        assertEquals(ChartInteraction.MAX_VISIBLE_BARS, capped.visibleCount)
        // Anchor candle stays inside the viewport after zoom.
        val anchor = 80
        val z = ChartInteraction.zoom(v0, 100, 0.5, anchorIndex = anchor)
        assertTrue(anchor in z.visibleRange(100))
        assertTrue(z.visibleCount < v0.visibleCount)

        val series = candles(30)
        val step = series[1].openTimeEpochMs - series[0].openTimeEpochMs
        assertEquals(series, ChartInteraction.asOfWindow(series, step, null))
        assertEquals(series.take(11), ChartInteraction.asOfWindow(series, step, series[10].openTimeEpochMs + step))
        assertEquals("a candle that still runs is not shown", series.take(10), ChartInteraction.asOfWindow(series, step, series[10].openTimeEpochMs + step - 1))
        assertEquals(emptyList<Candle>(), ChartInteraction.asOfWindow(series, step, series[0].openTimeEpochMs))
        assertEquals(series, ChartInteraction.asOfWindow(series, step, Long.MAX_VALUE))
        val gap = series.take(5) + series.drop(9)
        assertEquals("after a gap the last candle before it is known", 5, ChartInteraction.endedBy(gap, step, series[8].openTimeEpochMs))
        assertNull(ChartInteraction.stepReplay(30, 29, 1))
        assertEquals(28, ChartInteraction.stepReplay(30, 27, 1))
        assertEquals(19, ChartInteraction.stepReplay(30, null, -10)) // from head 29 back 10 bars
        assertEquals(0, ChartInteraction.stepReplay(30, 2, -10))
    }

    @Test
    fun aDrawingAfterTheLastBarHasRoomAndPrices() {
        val series = candles(100)
        val step = series[1].openTimeEpochMs - series[0].openTimeEpochMs
        val last = series.last()
        val plot = ChartPlot(0f, 0f, 1_000f, 300f)
        // A drawing reaches 60 bars ahead: the bars get narrower and stay in view.
        val view = ChartInteraction.initialViewport(100, visibleBars = 90, ahead = 60)
        assertEquals(ChartViewport(55, 45, space = 60), view)
        val target = last.close * 1.01
        val geometry = ChartGeometry.build(series, view, plot, ahead = listOf(target))!!
        val mapper = ChartTimePriceMapper(geometry, step)
        val x = mapper.xForAnchor(last.openTimeEpochMs + 60 * step)
        val y = mapper.yForPrice(target)
        assertTrue("$x $y", x < plot.right && y > plot.top && y < plot.bottom)
        assertEquals("a tap after the last bar gives the time of the next one", last.openTimeEpochMs + 3 * step, mapper.barTimeForX(mapper.xForTime(last.openTimeEpochMs + 3 * step) + 2f))
        assertNull("no bar is there", geometry.absoluteIndexAtX(x))
        assertEquals(99, geometry.absoluteIndexAtX(mapper.xForTime(last.openTimeEpochMs)))
        // A price far away does not press the bars into a line.
        val bars = ChartGeometry.build(series, view, plot)!!
        val far = ChartGeometry.build(series, view, plot, ahead = listOf(last.close * 100))!!
        assertTrue((bars.priceHigh - bars.priceLow) / (far.priceHigh - far.priceLow) > 0.2)
        // In the past nothing of it counts.
        val past = ChartGeometry.build(series, ChartViewport(0, 45), plot, ahead = listOf(target))!!
        assertEquals(ChartGeometry.build(series, ChartViewport(0, 45), plot)!!.priceHigh, past.priceHigh, 0.0)
    }

    @Test
    fun theViewOfTheOwnerStaysWhenTheSeriesGrows() {
        val view = ChartInteraction.zoom(ChartInteraction.initialViewport(500, 90, ahead = 4), 500, 0.5)
        assertEquals(45, view.places)
        assertEquals("one bar more, the same zoom", view.copy(firstVisibleIndex = view.firstVisibleIndex + 1), ChartInteraction.keepEnd(view, 501, 4, 4))
        val withDrawing = ChartInteraction.keepEnd(view, 500, 4, 34)
        assertEquals(34, withDrawing.space)
        assertEquals(500, withDrawing.firstVisibleIndex + withDrawing.visibleCount)
        assertTrue(withDrawing.visibleCount >= view.places / 2)
        assertEquals("a shorter drawing gives its places to the bars", withDrawing.places, ChartInteraction.keepEnd(withDrawing, 500, 34, 4).places)
        val short = ChartInteraction.initialViewport(5, 90, ahead = 4)
        assertEquals(ChartViewport(0, 5, space = 4), short)
        assertEquals(ChartViewport(0, 0), ChartInteraction.keepEnd(short, 0, 4, 4))
        // The view may go on until one bar is left, and it comes back.
        val end = ChartInteraction.pan(ChartInteraction.initialViewport(500, 20, ahead = 100), 500, 1_000, ahead = 100)
        assertTrue(end.visibleCount >= 1 && end.firstVisibleIndex + end.visibleCount == 500)
    }

    @Test
    fun theChartMovesByPartsOfABarAndLosesNone() {
        val start = ChartViewport(200, 50)
        // Many small moves are the same as one large one.
        var view = start
        var shift = 0f
        repeat(37) { ChartInteraction.slide(view, 500, shift, 0.3f, ahead = 4).let { assertFalse(it.stopped); view = it.viewport; shift = it.shift } }
        assertEquals(200 - 11, view.firstVisibleIndex)
        assertEquals(0.1f, shift, 1e-3f)
        repeat(37) { ChartInteraction.slide(view, 500, shift, -0.3f, ahead = 4).let { view = it.viewport; shift = it.shift } }
        assertEquals(200f, view.firstVisibleIndex - shift, 1e-3f)
        // At both ends it stands still, on a whole bar.
        assertEquals(ChartSlide(ChartViewport(0, 50), 0f, true), ChartInteraction.slide(ChartViewport(0, 50), 500, 0f, 0.4f, ahead = 4))
        assertEquals(ChartSlide(ChartViewport(0, 50), 0f, true), ChartInteraction.slide(ChartViewport(3, 50), 500, 0.5f, 20f, ahead = 4))
        val end = ChartInteraction.initialViewport(500, 50, ahead = 4)
        assertEquals(ChartSlide(end, 0f, true), ChartInteraction.slide(end, 500, 0f, -0.4f, ahead = 4))
        assertEquals("away from the end it moves at once", 0.4f, ChartInteraction.slide(end, 500, 0f, 0.4f, ahead = 4).shift, 0f)
        assertTrue(ChartInteraction.slide(ChartViewport(0, 0), 0, 0f, 3f).stopped)
    }

    @Test
    fun aPartOfABarMovesEverythingByTheSameWay() {
        val series = candles(120)
        val plot = ChartPlot(10f, 0f, 810f, 400f)
        val view = ChartViewport(40, 40)
        val still = ChartGeometry.build(series, view, plot)!!
        val time = series[60].openTimeEpochMs
        for (shift in listOf(0.25f, -0.75f)) {
            val g = ChartGeometry.build(series, view, plot, shift = shift)!!
            val m = ChartTimePriceMapper(g, 3_600_000L)
            assertEquals(still.xForAbsoluteIndex(60)!! + shift * still.barWidth, g.xForAbsoluteIndex(60)!!, 0.01f)
            assertEquals(g.xForAbsoluteIndex(60)!!, m.xForAnchor(time), 0.01f)
            assertEquals("a finger finds the bar that it sees", 60, g.absoluteIndexAtX(g.xForAbsoluteIndex(60)!!))
            assertEquals(time, m.barTimeForX(g.xForAbsoluteIndex(60)!!))
            assertEquals("one bar more comes into view", 41, g.candles.size)
            assertEquals(if (shift > 0) 39 else 40, g.firstIndex)
            assertTrue("no empty strip on the left", g.leftOf(0) <= plot.left)
            assertTrue("and none on the right", g.leftOf(g.candles.size) >= plot.right)
        }
        assertEquals("the first bar has none before it", 40, ChartGeometry.build(series, ChartViewport(0, 40), plot, shift = 0.5f)!!.candles.size)
    }

    @Test
    fun aLineKeepsItsSlopeOutsideTheView() {
        val bar = 3_600_000L
        // Two days without bars between the 30th and the 31st bar, and prices that rise by one with every bar.
        val series = List(100) { i -> Candle(1_600_000_000_000L + i * bar + if (i < 30) 0L else 48 * bar, 100.0 + i, 101.0 + i, 99.0 + i, 100.0 + i, 1.0) }
        val plot = ChartPlot(0f, 0f, 400f, 200f)
        val geometry = ChartGeometry.build(series, ChartViewport(60, 20), plot)!!
        val mapper = ChartTimePriceMapper(geometry, bar)
        // From the 6th bar to the last one: both ends are far outside, in time and in price.
        val from = mapper.xForAnchor(series[5].openTimeEpochMs) to mapper.yForPrice(105.0)
        val to = mapper.xForAnchor(series[99].openTimeEpochMs) to mapper.yForPrice(199.0)
        assertTrue(from.second > plot.bottom && to.second < plot.top)
        val part = plot.clip(from.first, from.second, to.first, to.second)!!
        for (i in 60..79) {
            val x = mapper.xForAnchor(series[i].openTimeEpochMs)
            val share = (x - part[0]) / (part[2] - part[0])
            assertEquals("the line meets the close of bar $i", mapper.yForPrice(100.0 + i), part[1] + share * (part[3] - part[1]), 0.5f)
        }
        assertFalse("a price above the view is not on its edge", geometry.showsPrices(190.0, 199.0))
        assertTrue(geometry.showsPrices(90.0, 300.0))
        // A line beside the plot has no part in it, and one inside stays whole.
        assertNull(plot.clip(-50f, -10f, 500f, -5f))
        assertNull(plot.clip(-50f, 100f, -5f, 100f))
        assertEquals(listOf(10f, 20f, 30f, 40f), plot.clip(10f, 20f, 30f, 40f)!!.toList())
        assertEquals(listOf(0f, 100f, 400f, 100f), plot.clip(-1e6f, 100f, 1e6f, 100f)!!.toList())
    }

    @Test
    fun geometryMapsPriceAndIndexAndInspectorNeverFabricatesBidAsk() {
        val series = candles(60)
        val plot = ChartPlot(left = 0f, top = 0f, right = 600f, bottom = 300f)
        val viewport = ChartViewport(30, 20)
        val geometry = ChartGeometry.build(series, viewport, plot, PriceScale.LINEAR)!!
        assertEquals(30, geometry.firstIndex)
        assertEquals(20, geometry.candles.size)
        val midY = geometry.yForPrice((geometry.priceLow + geometry.priceHigh) / 2.0)
        assertEquals(150f, midY, 1.0f)
        val price = geometry.priceForY(geometry.yForPrice(series[45].close))
        assertEquals(series[45].close, price, 1e-6)
        assertEquals(15, geometry.visibleIndexAtX(geometry.xForVisible(15)))
        assertEquals(45, geometry.absoluteIndexAtX(geometry.xForVisible(15)))
        assertNull(geometry.absoluteIndexAtX(-10f))
        assertNull(geometry.absoluteIndexAtX(999f))
        assertNull(ChartGeometry.build(emptyList(), viewport, plot))

        val logGeo = ChartGeometry.build(series, viewport, plot, PriceScale.LOG)!!
        assertEquals(300f, logGeo.yForPrice(logGeo.priceLow), 0.5f)
        assertEquals(0f, logGeo.yForPrice(logGeo.priceHigh), 0.5f)

        val indicator = listOf<Double?>(null, null, 42.0) + List(series.size - 3) { it.toDouble() }
        val atX = geometry.xForAbsoluteIndex(40)!!
        val noQuote = ChartInspector.inspect(geometry, atX, mapOf("rsi.rsi" to indicator))!!
        assertEquals(40, noQuote.candleIndex)
        assertEquals(37.0, noQuote.indicatorValues["rsi.rsi"]!!, 1e-9)
        assertFalse(noQuote.bidAskAvailable)
        assertNull(noQuote.bid)
        assertNull(noQuote.ask)
        assertTrue(noQuote.bidAskNote.contains("unavailable", ignoreCase = true))

        // Synthetic/non-live bid-ask is refused even if passed in.
        val syntheticQuote = BidAsk(1.0835, 1.0837, "synthetic fixture", isLive = false)
        val refused = ChartInspector.inspect(geometry, atX, emptyMap(), syntheticQuote)!!
        assertFalse(refused.bidAskAvailable)
        assertNull(refused.bid)
        val live = ChartInspector.inspect(geometry, atX, emptyMap(), BidAsk(1.0835, 1.0837, "licensed feed", isLive = true))!!
        assertTrue(live.bidAskAvailable)
        assertEquals(1.0835, live.bid!!, 1e-9)
        assertEquals(0.0002, live.spread!!, 1e-9)
    }

    @Test
    fun drawingsStayAnchoredToTimeAndPriceAcrossZoomAndScroll() {
        val series = candles(120)
        val plot = ChartPlot(0f, 0f, 800f, 400f)
        val barMs = 3_600_000L
        val anchorTime = series[80].openTimeEpochMs
        val anchorPrice = series[80].close
        val v1 = ChartViewport(60, 40)
        val v2 = ChartViewport(30, 90)
        val g1 = ChartGeometry.build(series, v1, plot)!!
        val g2 = ChartGeometry.build(series, v2, plot)!!
        val m1 = ChartTimePriceMapper(g1, barMs)
        val m2 = ChartTimePriceMapper(g2, barMs)
        // The anchor maps to the centre of the same candle (series[80]) in both viewports.
        val x1 = m1.xForAnchor(anchorTime)
        val x2 = m2.xForAnchor(anchorTime)
        assertEquals(g1.xForAbsoluteIndex(80)!!, x1, 0.01f)
        assertEquals(g2.xForAbsoluteIndex(80)!!, x2, 0.01f)
        assertEquals(m1.xForAnchor(anchorTime), m1.xForTime(anchorTime), 0.01f)
        // Drawings are anchored to price: the y-axis band may rescale per viewport, but the
        // anchor's price round-trips exactly through each mapper.
        assertEquals(anchorPrice, m1.priceForY(m1.yForPrice(anchorPrice)), 1e-6)
        assertEquals(anchorPrice, m2.priceForY(m2.yForPrice(anchorPrice)), 1e-6)
        val roundTripTime = m1.timeForX(x1)
        assertEquals(anchorTime.toDouble(), roundTripTime.toDouble(), barMs / 2.0)
        // Visible history is independent of the full series: anchors stay on the same time.
        val mIndependent = ChartTimePriceMapper(ChartGeometry.build(series.takeLast(60), ChartViewport(0, 60), plot)!!, barMs)
        // takeLast(60) starts 20 bars before the anchor: the anchor is bar 20 of the 60-bar window.
        assertEquals(20.5f * (plot.width / 60f), mIndependent.xForAnchor(anchorTime), 0.02f)
    }

    @Test
    fun multiChartLinksLayoutCrosshairAndSerializationBehaveAsSpecified() {
        val s0 = ChartState()
        val two = ChartInteraction.setLayout(s0, ChartPaneLayout.TWO_VERTICAL)
        assertEquals(2, two.panes.size)
        assertEquals("pane_2", two.panes[1].paneId)
        val linked = ChartInteraction.updatePane(two, 0, instrumentId = "XAUUSD", timeframeLabel = "4H")
        assertTrue(linked.panes.all { it.instrumentId == "XAUUSD" && it.timeframeLabel == "4H" })
        assertEquals(Timeframe.H4, linked.panes[0].timeframe())

        val independent = two.copy(linkedSymbol = false, linkedTimeframe = false)
        val changed = ChartInteraction.updatePane(independent, 1, instrumentId = "BTCUSD", timeframeLabel = "15m", chartType = ChartType.LINE)
        assertEquals("EURUSD", changed.panes[0].instrumentId)
        assertEquals("BTCUSD", changed.panes[1].instrumentId)
        assertEquals(ChartType.LINE, changed.panes[1].chartType)
        assertEquals(ChartType.CANDLESTICK, changed.panes[0].chartType)

        val symbolOnly = two.copy(linkedSymbol = true, linkedTimeframe = false)
        val sym = ChartInteraction.updatePane(symbolOnly, 0, instrumentId = "NAS100", timeframeLabel = "1D")
        assertEquals("NAS100", sym.panes[1].instrumentId)
        assertEquals("1H", sym.panes[1].timeframeLabel)

        val four = ChartInteraction.setLayout(two, ChartPaneLayout.FOUR)
        assertEquals(4, four.panes.size)
        assertEquals(2, ChartInteraction.setLayout(four, ChartPaneLayout.TWO_VERTICAL).panes.size)

        val cross = ChartInteraction.updateCrosshair(two, 0, 42)
        assertEquals(42, cross.crosshairIndex)
        assertEquals(0, cross.crosshairPaneIndex)
        assertEquals(null, ChartInteraction.updateCrosshair(independent.copy(linkedCrosshair = false), 0, 42).crosshairIndex)

        val order = ChartInteraction.reorderSetting(listOf("a", "b", "c"), "c", moveUp = true)
        assertEquals(listOf("a", "c", "b"), order)
        assertEquals(listOf("b", "a", "c"), ChartInteraction.reorderSetting(listOf("a", "b", "c"), "a", moveUp = false))
        assertEquals(listOf("a", "b", "c"), ChartInteraction.reorderSetting(listOf("a", "b", "c"), "a", moveUp = true))
        val toggled = ChartInteraction.toggleOverlay(mapOf("grid" to true), "grid")
        assertEquals(false, toggled["grid"])
        assertEquals(true, ChartInteraction.toggleOverlay(toggled, "grid")["grid"])

        val json = Json { encodeDefaults = true }
        val saved = SavedChartLayout("layout-1", "Two charts", four.copy(mode = ChartMode.WORKSPACE), 123L)
        val encoded = json.encodeToString(saved)
        val decoded = json.decodeFromString(SavedChartLayout.serializer(), encoded)
        assertEquals(saved, decoded)
        assertEquals(ChartMode.WORKSPACE, decoded.state.mode)
        assertEquals(4, decoded.state.panes.size)
    }

    @Test
    fun aClosedMarketDoesNotMoveWhatIsDrawnAfterIt() {
        val bar = 300_000L
        // Two days without bars between the 30th and the 31st bar.
        val bars = List(60) { i -> Candle(1_600_000_000_000L + i * bar + if (i < 30) 0L else 48 * 3_600_000L, 1.0, 2.0, 0.5, 1.5, 1.0) }
        val plot = ChartPlot(0f, 0f, 600f, 100f)
        val mapper = ChartTimePriceMapper(ChartGeometry.build(bars, ChartViewport(0, 60), plot)!!, bar)
        bars.forEachIndexed { i, c ->
            assertEquals((i + 0.5f) * 10f, mapper.xForTime(c.openTimeEpochMs), 0.02f)
            assertEquals(c.openTimeEpochMs, mapper.timeForX(mapper.xForTime(c.openTimeEpochMs)), 2_000L)
        }
        assertEquals("a time without bars is between its neighbours", 305f, mapper.xForTime(bars[29].openTimeEpochMs + 24 * 3_600_000L), 0.02f)
        assertEquals(615f, mapper.xForTime(bars.last().openTimeEpochMs + 2 * bar), 0.02f)
        assertEquals(-15f, mapper.xForTime(bars.first().openTimeEpochMs - 2 * bar), 0.02f)
    }

    private fun assertEquals(expected: Long, actual: Long, delta: Long) = org.junit.Assert.assertTrue("$expected but was $actual", kotlin.math.abs(expected - actual) <= delta)
}
