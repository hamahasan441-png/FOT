package com.fot.core.charts.orderflow

import com.fot.core.charts.engine.ChartPlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowPanesTest {

    private val both = listOf(FlowPaneSpec(FlowPaneLayout.DELTA, 0.13f), FlowPaneSpec(FlowPaneLayout.CVD, 0.13f))

    @Test
    fun panesAreDisjointFromPriceAndEachOther() {
        val (priceBottom, plots) = FlowPaneLayout.split(2f, 900f, 30f, 700f, 800f, both)
        assertEquals(2, plots.size)
        val (delta, cvd) = plots
        assertTrue(priceBottom < delta.top)
        assertTrue(delta.bottom < cvd.top)
        assertEquals(700f, cvd.bottom, 0.001f)
        assertEquals(0.13f * 800f, delta.height, 0.5f)
        assertTrue(priceBottom - 30f >= 800f * FlowPaneLayout.MIN_PRICE_FRACTION)
        plots.forEach { assertEquals(2f, it.left, 0f); assertEquals(900f, it.right, 0f) }
    }

    @Test
    fun heightsAreClampedToTokenLimits() {
        assertEquals(FlowPaneLayout.MAX_FRACTION, FlowPaneLayout.clampFraction(0.9f), 0f)
        assertEquals(FlowPaneLayout.MIN_FRACTION, FlowPaneLayout.clampFraction(0.0f), 0f)
        assertEquals(FlowPaneLayout.DEFAULT_FRACTION, FlowPaneLayout.clampFraction(Float.NaN), 0f)
        val (_, plots) = FlowPaneLayout.split(0f, 500f, 0f, 1000f, 1000f, listOf(FlowPaneSpec("x", 5f)))
        assertEquals(FlowPaneLayout.MAX_FRACTION * 1000f, plots.single().height, 0.5f)
    }

    @Test
    fun tooLittleRoomDropsPanesAndKeepsThePricePlot() {
        val (priceBottom, plots) = FlowPaneLayout.split(0f, 300f, 20f, 120f, 140f, both)
        assertTrue(plots.isEmpty())
        assertEquals(120f, priceBottom, 0f)
        val (b2, none) = FlowPaneLayout.split(0f, 300f, 20f, 500f, 600f, emptyList())
        assertTrue(none.isEmpty())
        assertEquals(500f, b2, 0f)
    }

    @Test
    fun axesAreIndependentPerPane() {
        val plot = ChartPlot(0f, 100f, 400f, 200f)
        val delta = PaneAxis.symmetric(listOf(-5.0, 20.0, 3.0))
        val cvd = PaneAxis.including0(listOf(1_000.0, 4_000.0, 2_500.0))
        // Delta is symmetric about zero; its range ignores the CVD magnitudes.
        assertEquals(-delta.low, delta.high, 1e-9)
        assertEquals(22.0, delta.high, 1e-9)
        assertEquals(150f, delta.zeroY(plot)!!, 0.001f)
        // CVD keeps zero on its axis and spans its own data.
        assertTrue(cvd.low <= 0.0 && cvd.high >= 4_000.0)
        assertEquals(plot.bottom, cvd.y(cvd.low, plot), 0.001f)
        assertEquals(plot.top, cvd.y(cvd.high, plot), 0.001f)
        // Values map inside the pane bounds whatever their size.
        assertEquals(plot.top, delta.y(1e9, plot), 0f)
        assertEquals(plot.bottom, delta.y(-1e9, plot), 0f)
        // Flat and empty input still give a usable axis.
        assertEquals(PaneAxis(-1.0, 1.0), PaneAxis.symmetric(emptyList()))
        assertTrue(PaneAxis.including0(listOf(0.0, 0.0)).high > 0.0)
        assertNull(PaneAxis(1.0, 2.0).zeroY(plot))
    }
}
