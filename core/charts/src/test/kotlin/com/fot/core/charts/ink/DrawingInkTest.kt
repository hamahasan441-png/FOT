package com.fot.core.charts.ink

import com.fot.core.charts.ChartViewport
import com.fot.core.charts.drawing.DrawingAnchor
import com.fot.core.charts.drawing.DrawingObject
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.charts.drawing.DrawingValidator
import com.fot.core.charts.engine.ChartGeometry
import com.fot.core.charts.engine.ChartPlot
import com.fot.core.charts.engine.ChartTimePriceMapper
import com.fot.core.model.Candle
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawingInkTest {
    private val hour = 3_600_000L
    private val bars = List(50) { i -> Candle(i * hour, 100.0 + i, 102.0 + i, 98.0 + i, 101.0 + i, 10.0) }
    private val plot = ChartPlot(0f, 0f, 500f, 300f)
    private val geometry = ChartGeometry.build(bars, ChartViewport(0, 50), plot)!!
    private val mapper = ChartTimePriceMapper(geometry, hour)

    /** Places in the middle of the plot, in the order that each tool needs. */
    private fun drawing(tool: DrawingTool): DrawingObject {
        val prices = when (tool) {
            DrawingTool.LONG_POSITION -> listOf(120.0, 115.0, 130.0)
            DrawingTool.SHORT_POSITION -> listOf(120.0, 125.0, 110.0)
            else -> listOf(110.0, 130.0, 118.0)
        }
        val anchors = List(tool.requiredAnchors) { DrawingAnchor((12L + 9 * it) * hour, prices[it]) }
        return DrawingObject("d", tool, anchors, label = "Label").also { assertEquals(tool.name, emptyList<String>(), DrawingValidator.validate(it)) }
    }

    private fun ink(obj: DrawingObject) = DrawingInk.of(obj, mapper, geometry, 1f, { "%.2f".format(java.util.Locale.US, it) }, { v, n -> "%.${n}f".format(java.util.Locale.US, v) })

    @Test
    fun everyToolHasLinesInThePlotAndItsLabel() {
        DrawingTool.entries.forEach { tool ->
            val ink = ink(drawing(tool))
            assertNotNull(tool.name, ink)
            assertTrue(tool.name, ink!!.strokes.isNotEmpty())
            ink.strokes.forEach { s -> s.path.points.forEachIndexed { i, v -> assertTrue("${tool.name} $v", if (i % 2 == 0) v in -0.01f..500.01f else v in -0.01f..300.01f) } }
            // A measurement shows what it measures.
            assertTrue(tool.name, ink.texts.any { (if (tool == DrawingTool.MEASUREMENT) "18.18%" else "Label") in it.text })
        }
    }

    @Test
    fun atTheEndOfItsMakingADrawingIsTheOneThatStays() {
        DrawingTool.entries.forEach { tool ->
            val ink = ink(drawing(tool))!!
            ink.strokes.forEachIndexed { i, s ->
                assertSame("${tool.name} line $i", s.path, s.path.piece(0f, PenTime.line(1f, i, ink.strokes.size)))
                assertNull("nothing is there before the pen begins", s.path.piece(0f, PenTime.line(0f, i, ink.strokes.size)))
            }
            ink.areas.forEach { a -> assertSame(a.corners, a.unfolded(PenTime.area(1f))) }
            assertEquals(1f, PenTime.text(1f), 0f)
            assertEquals(0f, PenTime.light(1f), 0f)
        }
    }

    @Test
    fun aLineNeverGoesBackWhileItIsDrawn() {
        for (n in 1..12) for (i in 0 until n) {
            var before = 0f
            for (step in 0..200) {
                val now = PenTime.line(step / 200f, i, n)
                assertTrue(now >= before && now in 0f..1f)
                before = now
            }
            assertEquals(1f, PenTime.line(0.75f, i, n), 0f)
        }
        var area = 0f
        for (step in 0..200) { val now = PenTime.area(step / 200f); assertTrue(now >= area); area = now }
    }

    @Test
    fun anAreaUnfoldsFromItsMiddle() {
        val zone = ink(drawing(DrawingTool.PRICE_ZONE))!!.areas.single()
        val half = zone.unfolded(0.5f)
        val height = zone.corners[5] - zone.corners[1]
        assertEquals(height / 2f, half[5] - half[1], 1e-3f)
        assertEquals("the middle stays", (zone.corners[5] + zone.corners[1]) / 2f, (half[5] + half[1]) / 2f, 1e-3f)
        assertEquals(zone.corners[0], half[0], 0f)
    }

    @Test
    fun theFourSidesOfABoxAreOneWay() {
        val box = ink(drawing(DrawingTool.RECTANGLE))!!
        val side = box.strokes.single().path
        assertEquals(10, side.points.size)
        assertEquals(side.points[0], side.points[8], 0f)
        val top = side.points[1]
        assertEquals(geometry.yForPrice(130.0), top, 1e-3f)
    }

    @Test
    fun aBoxThatReachesOutOfTheViewHasNoSideThere() {
        val wide = DrawingObject("w", DrawingTool.RECTANGLE, listOf(DrawingAnchor(10 * hour, 110.0), DrawingAnchor(500 * hour, 130.0)))
        val ink = ink(wide)!!
        ink.strokes.forEach { s -> assertTrue(s.path.points.filterIndexed { i, _ -> i % 2 == 0 }.all { it <= 500.01f }) }
        val open = ink.strokes.sumOf { it.path.length.toDouble() }
        assertTrue("the right side is outside the plot", ink.strokes.none { s -> s.path.points.size == 10 } && open > 0)
        assertArrayEquals("the area ends at the edge of the plot", floatArrayOf(500f), floatArrayOf(ink.areas.single().corners[2]), 0f)
    }

    @Test
    fun whatIsOutsideTheViewOrHiddenIsNotDrawn() {
        val far = DrawingObject("f", DrawingTool.TRENDLINE, listOf(DrawingAnchor(900 * hour, 110.0), DrawingAnchor(950 * hour, 120.0)))
        assertNull(ink(far))
        assertNull(ink(drawing(DrawingTool.TRENDLINE).copy(hidden = true)))
        assertNull(ink(DrawingObject("h", DrawingTool.HORIZONTAL_LINE, listOf(DrawingAnchor(0, 900.0)))))
    }

    @Test
    fun theTextsSayTheSameNumbersAsBefore() {
        assertEquals(listOf("110.00"), ink(drawing(DrawingTool.HORIZONTAL_LINE).copy(label = ""))!!.texts.map { it.text })
        assertEquals("LONG R:R 2.00", ink(drawing(DrawingTool.LONG_POSITION))!!.texts.first().text)
        assertEquals("Δ 20.00 (18.18%) · 9h", ink(drawing(DrawingTool.MEASUREMENT).copy(label = ""))!!.texts.single().text)
        val fib = ink(drawing(DrawingTool.FIBONACCI_RETRACEMENT))!!
        assertTrue(fib.texts.any { it.text == "0.500  120.00" })
    }

    @Test
    fun theLightIsBrightOnlyWhereItIs() {
        assertEquals(1f, Light.near(0f, 10f), 0f)
        assertEquals(0f, Light.near(10f, 10f), 0f)
        assertEquals(Light.near(-4f, 10f), Light.near(4f, 10f), 0f)
        assertEquals(0f, Light.near(1f, 0f), 0f)
        repeat(200) { i -> assertTrue(Light.spark(i, 3) in 0f..1f) }
        assertEquals("a spark keeps its way", Light.spark(7, 1), Light.spark(7, 1), 0f)
        assertEquals(0.25f, Light.turn(-0.75f), 1e-6f)
        assertEquals(1f, Light.wave(0.5f), 1e-5f)
    }
}
