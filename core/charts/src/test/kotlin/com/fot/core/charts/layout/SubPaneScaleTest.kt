package com.fot.core.charts.layout

import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class SubPaneScaleTest {
    /** A trader reads the crossing of MACD and its signal, so it must be where the values cross. */
    @Test fun twoLinesCrossOnTheScreenWhereTheirValuesCross() {
        val bars = List(300) { i -> val p = 100 + 5 * sin(i / 9.0) + 2 * sin(i / 23.0); Candle(i * 60_000L, p, p + 0.5, p - 0.5, p, 1.0) }
        val macd = IndicatorRegistry.compute("macd", IndicatorInput(bars))!!
        val line = macd.output("macd")!!
        val signal = macd.output("signal")!!
        val view = 200..280
        val scale = SubPaneScale.of(macd.outputs.map { it.values }, view)!!
        var above = 0
        for (i in view) {
            val a = scale.y(line[i]!!, 40f, 90f)
            val b = scale.y(signal[i]!!, 40f, 90f)
            assertTrue("bar $i", a in 40f..130f && b in 40f..130f)
            if (line[i]!! > signal[i]!!) { above++; assertTrue("a higher value is higher on the screen, bar $i", a <= b) } else assertTrue("bar $i", a >= b)
        }
        assertTrue("the lines cross in view: $above", above in 10..70)
    }

    @Test fun edgesAndLinesWithoutValues() {
        assertNull(SubPaneScale.of(listOf(List(10) { null }), 0..9))
        assertNull("nothing in view", SubPaneScale.of(listOf(List(10) { 1.0 }), 20..30))
        assertEquals("a flat line stands in the middle", 50f, SubPaneScale.of(listOf(List(10) { 7.0 }), 0..9)!!.y(7.0, 0f, 100f), 1e-3f)
        val s = SubPaneScale.of(listOf(listOf(0.0, null, 10.0), listOf(5.0, 20.0)), 0..2)!!
        assertTrue("room above and below", s.y(20.0, 0f, 100f) in 5f..15f && s.y(0.0, 0f, 100f) in 85f..95f)
    }
}
