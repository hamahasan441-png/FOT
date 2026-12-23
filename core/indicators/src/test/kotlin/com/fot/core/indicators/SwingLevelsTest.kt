package com.fot.core.indicators

import com.fot.core.model.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwingLevelsTest {
    /** Lows are given; every bar closes 1 above its low and has its high 2 above it. */
    private fun bars(vararg lows: Double) = lows.mapIndexed { i, low -> Candle(i * 60_000L, low + 1, low + 2, low, low + 1, 1.0) }

    private fun walk(bars: List<Candle>, maxAge: Int = 500): List<SwingLevels.Bar> = ArrayList<SwingLevels.Bar>().also { out -> SwingLevels.walk(bars, 2, maxAge) { out += it } }

    @Test fun aLevelAppearsAfterItsConfirmationAndEndsWithACloseBeyondIt() {
        //                      0     1     2    3     4     5     6     7    8
        val states = walk(bars(14.0, 12.0, 10.0, 12.0, 14.0, 13.0, 12.0, 9.5, 8.0))
        assertNull("bar 3 cannot know the swing of bar 2", states[3].support)
        assertEquals(10.0, states[4].support!!.price, 0.0)
        assertEquals(2, states[4].support!!.formedAt)
        assertNull(states[4].supportVisit)
        // Bar 7 has its low at 9.5 and closes at 10.5: it visits the level and holds it.
        assertEquals(10.0, states[7].supportVisit!!.level.price, 0.0)
        assertEquals(0, states[7].supportVisit!!.visitsBefore)
        // Bar 8 closes at 9.
        assertNull(states[8].support)
        assertNull(states[8].supportVisit)
    }

    @Test fun aVisitIsCountedOnceWhilePriceStaysAtTheLevel() {
        val states = walk(bars(14.0, 12.0, 10.0, 12.0, 14.0, 9.8, 9.7, 13.0, 9.9, 13.0))
        assertEquals(listOf(5, 8), states.filter { it.supportVisit != null }.map { it.index })
        assertEquals(1, states[8].supportVisit!!.visitsBefore)
    }

    @Test fun anOldLevelIsForgottenAndResistanceIsTheMirrorImage() {
        val lows = doubleArrayOf(14.0, 12.0, 10.0, 12.0, 14.0, 13.0, 12.5, 12.6, 12.7, 9.8)
        assertEquals(1, walk(bars(*lows)).count { it.supportVisit != null })
        assertEquals(0, walk(bars(*lows), maxAge = 6).count { it.supportVisit != null })
        val mirrored = bars(*lows).map { Candle(it.openTimeEpochMs, -it.open, -it.low, -it.high, -it.close, 1.0) }
        val up = walk(bars(*lows))
        val down = walk(mirrored)
        assertEquals(up.map { it.support?.price }, down.map { it.resistance?.price?.let { p -> -p } })
        assertEquals(up.map { it.supportVisit?.index }, down.map { it.resistanceVisit?.index })
    }

    @Test fun theIndicatorsShowTheSameLevels() {
        val bars = bars(14.0, 12.0, 10.0, 12.0, 14.0, 13.0, 12.0, 9.5, 8.0)
        val levels = IndicatorRegistry.compute("swing_levels", IndicatorInput(bars, mapOf("side" to 2.0)))!!.output("support")!!
        assertEquals(listOf(null, null, null, null, 10.0, 10.0, 10.0), levels.take(7))
        val visits = IndicatorRegistry.compute("level_visit", IndicatorInput(bars, mapOf("side" to 2.0)))!!.output("support")!!
        assertEquals(listOf(null, null, null, null, 0.0, 0.0, 0.0, 1.0, 0.0), visits)
        assertTrue(SwingLevels.pivots(bars.take(4), 2, 2).isEmpty())
    }
}
