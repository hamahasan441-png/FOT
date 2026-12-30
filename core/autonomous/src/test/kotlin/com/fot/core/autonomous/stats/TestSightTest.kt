package com.fot.core.autonomous.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.sqrt

class TestSightTest {
    /** [n] results of a trade that wins 2 R or loses 1 R, with the mean [mean]. */
    private fun trades(n: Int, mean: Double, seed: Long = 1): DoubleArray {
        val random = Random(seed)
        return DoubleArray(n) { if (random.nextDouble() < (1 + mean) / 3) 2.0 else -1.0 }
    }

    @Test fun moreTradesSeeASmallerEdge() {
        val few = TestSight.of(trades(100, 0.0), 2)!!
        val many = TestSight.of(trades(2_500, 0.0), 2)!!
        assertEquals("a quarter of the edge needs sixteen times the trades", few.smallestR / 5, many.smallestR, 0.02)
        assertTrue("more tries need a larger edge", TestSight.of(trades(100, 0.0), 200)!!.smallestR > few.smallestR)
        assertTrue(few.open && !many.open)
        assertTrue(few.text(), few.text().endsWith("so it cannot tell."))
        assertTrue(many.text(), many.text().startsWith("With 2500 trades") && many.text().endsWith("nothing worth having."))
    }

    @Test fun theDeflatedSharpeRatioPassesAsOftenAsTheSightSays() {
        for ((n, tries) in listOf(150 to 2, 600 to 2, 400 to 20)) {
            val edge = TestSight.of(trades(n, 0.0), tries)!!.smallestR
            val passed = (1L..600L).count { DeflatedSharpe.evaluate(trades(n, edge, it), tries).verdict.outcome == StatOutcome.PASS }
            assertEquals("$n trades and $tries tries", TestSight.POWER, passed / 600.0, 0.08)
        }
    }

    @Test fun aRisingMarketIsNoEdgeOfTheEntry() {
        val r = trades(400, 0.3)
        assertTrue(TestSight.of(r, 2)!!.open)
        val asRandom = TestSight.of(r, 2, advantageR = 0.0, spreadR = 0.04)!!
        assertFalse("random entries earned the same", asRandom.open)
        assertEquals(1.645 * 0.04, asRandom.possibleR, 0.001)
    }

    @Test fun thePossibleEdgeHoldsTheTrueOneAsOftenAsItSays() {
        val held = (1L..1_000L).count { TestSight.of(trades(200, 0.1, it), 2)!!.possibleR >= 0.1 }
        assertEquals(TestSight.SURE, held / 1_000.0, 0.02)
    }

    @Test fun nothingIsSaidWithoutEnoughTrades() {
        assertNull(TestSight.of(trades(29, 0.0), 2))
        assertNull("equal results have no spread", TestSight.of(DoubleArray(60) { -1.0 }, 2))
        assertNull(TestSight.of(DoubleArray(60) { if (it == 3) Double.NaN else it.toDouble() }, 2))
        assertTrue(sqrt(StatMath.variance(trades(60, 0.0))) > 1)
    }
}
