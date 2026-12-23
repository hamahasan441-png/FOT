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
        val v0 = ChartInteraction.initialViewport(total = 100, visibleBars = 30, rightOffsetBars = 4)
        assertEquals(ChartViewport(66, 30), v0)
        assertEquals(ChartViewport(59, 30), ChartInteraction.pan(v0, 100, -7))
        assertEquals(ChartViewport(70, 30), ChartInteraction.pan(v0, 100, 99))
        assertEquals(ChartViewport(0, 30), ChartInteraction.pan(v0, 100, -999))

        val zoomedOut = ChartInteraction.zoom(v0, 100, 2.0)
        assertEquals(60, zoomedOut.visibleCount)
        val zoomedIn = ChartInteraction.zoom(v0, 100, 0.25)
        assertEquals(ChartInteraction.MIN_VISIBLE_BARS, zoomedIn.visibleCount)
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
