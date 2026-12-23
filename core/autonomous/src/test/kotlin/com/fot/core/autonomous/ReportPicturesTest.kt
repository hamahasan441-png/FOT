package com.fot.core.autonomous

import com.fot.core.autonomous.execution.ReportPictures
import com.fot.core.autonomous.parity.R01Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportPicturesTest {
    @Test fun aShortFallInALongCurveStaysVisible() {
        val curve = MutableList(100_000) { 1_000.0 + it / 100.0 }
        curve[50_000] = 900.0
        val strips = ReportPictures.capital(curve)
        assertEquals(ReportPictures.STRIPS, strips.size)
        assertEquals("every bar is in one strip", curve.size, strips.sumOf { it.lastBar - it.firstBar + 1 })
        val strip = strips.single { 50_000 in it.firstBar..it.lastBar }
        assertEquals(-10.0, strip.low, 1e-9)
        assertEquals((1_499.99 - 900) / 1_499.99 * 100, strip.drawdown, 1e-9)
        assertTrue(strips.filter { it !== strip }.all { it.drawdown == 0.0 })
        assertEquals((curve.last() / 1_000.0 - 1) * 100, strips.last().end, 1e-9)
    }

    @Test fun aShortCurveKeepsEveryBarAndNothingIsInvented() {
        assertEquals(listOf(0.0, 10.0, -1.0), ReportPictures.capital(listOf(100.0, 110.0, 99.0)).map { Math.round(it.end * 1e6) / 1e6 })
        assertEquals(10.0, ReportPictures.capital(listOf(100.0, 110.0, 99.0)).last().drawdown, 1e-9)
        assertTrue(ReportPictures.capital(emptyList()).isEmpty())
        assertTrue("one value is no curve", ReportPictures.capital(listOf(100.0)).isEmpty())
        assertTrue(ReportPictures.results(emptyList()).isEmpty())
    }

    @Test fun everyTradeIsInOneBinOnTheRightSideOfZero() {
        val r = listOf(-1.0, -1.0, -0.2, 0.0, 0.4, 2.0, 7.0, -4.0, Double.NaN)
        val bins = ReportPictures.results(r.mapIndexed { i, x -> R01Fixtures.trade(i, x, x) })
        assertEquals("a result that is no number is not counted", 8, bins.sumOf { it.count })
        assertEquals(4, bins.filter { it.win }.sumOf { it.count })
        assertEquals(2, bins.single { it.from == -1.0 }.count)
        assertEquals("the outer bins are open", null to null, bins.first().from to bins.last().to)
        assertEquals(1 to 1, bins.first().count to bins.last().count)
        assertEquals("empty bins between results stay", 14, bins.size)
    }
}
