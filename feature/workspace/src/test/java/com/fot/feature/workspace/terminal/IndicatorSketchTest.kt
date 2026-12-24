package com.fot.feature.workspace.terminal

import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorOutput
import com.fot.core.indicators.IndicatorPane
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.indicators.IndicatorResult
import com.fot.core.model.Candle
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The small pictures of indicators show values that the indicator really has. */
class IndicatorSketchTest {
    private val bars = List(420) { i -> (100 + 8 * sin(i / 9.0) + i * 0.02).let { Candle(i * 3_600_000L, it, it + 1.2, it - 0.9, it + 0.3, 50.0 + i % 7) } }
    private fun line(key: String, pane: IndicatorPane, ownScale: Boolean = false, value: (Int) -> Double?) = IndicatorOutput(key, key, pane, List(bars.size, value), ownScale)
    private fun result(vararg lines: IndicatorOutput) = IndicatorResult("x", "X", "1", emptyMap(), lines.toList())

    @Test
    fun aReplayShowsNoLaterValue() {
        val sketch = IndicatorSketch.of(result(line("a", IndicatorPane.OVERLAY) { it.toDouble() }), bars.take(200))!!
        assertEquals((128..199).map(Int::toDouble), sketch.lines.single())
        assertEquals(bars.subList(128, 200).map { it.close }, sketch.price)
    }

    @Test
    fun unknownValuesStayEmpty() {
        val sketch = IndicatorSketch.of(result(line("a", IndicatorPane.SEPARATE_PANE) { if (it < 20) null else if (it == 25) Double.NaN else it.toDouble() }), bars.take(30))!!
        val values = sketch.lines.single()
        assertEquals("as wide as any other picture", IndicatorSketch.BARS, values.size)
        assertEquals((20..29).map { if (it == 25) null else it.toDouble() }, values.takeLast(10))
        assertTrue(values.dropLast(10).all { it == null })
        assertNull("a line below the chart has no prices behind it", sketch.price)
        assertNull("nothing is known yet", IndicatorSketch.of(result(line("a", IndicatorPane.OVERLAY) { null }), bars))
    }

    @Test
    fun linesOfDifferentScalesDoNotStandTogether() {
        fun lines(vararg l: IndicatorOutput) = IndicatorSketch.of(result(*l), bars)!!.lines.map { it.last() }
        val below = line("below", IndicatorPane.SEPARATE_PANE) { 1.0 }
        val own = line("own", IndicatorPane.SEPARATE_PANE, ownScale = true) { 500.0 }
        assertEquals("prices first", listOf(7.0), lines(below, line("over", IndicatorPane.OVERLAY) { 7.0 }))
        assertEquals(listOf(1.0), lines(own, below))
        assertEquals("the first of several scales stands for all", listOf(500.0), lines(own, own.copy(key = "own2", values = List(bars.size) { 2.0 })))
    }

    @Test
    fun everyIndicatorOfTheLibraryHasAPictureOfItsOwnLastValue() {
        for (indicator in IndicatorRegistry.all) {
            val meta = indicator.metadata
            val result = indicator.calculate(IndicatorInput(bars, meta.params.associate { it.key to it.defaultValue }))
            val sketch = IndicatorSketch.of(result, bars)
            if (result.outputs.all { o -> o.values.takeLast(IndicatorSketch.BARS).all { it == null || !it.isFinite() } }) { assertNull(meta.id, sketch); continue }
            assertNotNull(meta.id, sketch)
            assertTrue(meta.id, sketch!!.lines.all { l -> result.outputs.any { o -> o.values.takeLast(IndicatorSketch.BARS).map { v -> v?.takeIf(Double::isFinite) } == l } })
        }
    }

    @Test
    fun aValueIsWrittenLikeItsMarketOrShort() {
        val price = line("p", IndicatorPane.OVERLAY) { null }
        val other = line("o", IndicatorPane.SEPARATE_PANE) { null }
        assertEquals("1.08342", price.shortValue(1.083421, 5))
        assertEquals(listOf("54321.0", "61.23", "0.00012"), listOf(54321.04, 61.2345, 0.000123).map { other.shortValue(it, 5) })
    }
}
