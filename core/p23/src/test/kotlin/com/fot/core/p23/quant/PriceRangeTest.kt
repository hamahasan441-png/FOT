package com.fot.core.p23.quant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

class PriceRangeTest {
    private fun walk(bars: Int, seed: Long, size: (Int) -> Double = { 0.01 }): List<Double> {
        val random = Random(seed)
        var log = ln(100.0)
        return List(bars) { log += random.nextGaussian() * size(it); exp(log) }
    }

    @Test fun itHoldsAsOftenAsItSaysOnRandomPrices() {
        for (ahead in listOf(1, 6, 24)) {
            var held = 0
            var checked = 0
            for (seed in 1L..20L) PriceRange.of(walk(4_000, seed), ahead)!!.let { held += it.held; checked += it.checked }
            assertTrue("$ahead bars: $held of $checked", abs(held.toDouble() / checked - PriceRange.SHARE) < 0.03)
        }
        // The width of a random walk is known: 1.2816 deviations hold 80 %, and they grow with the root of the time.
        val r = PriceRange.of(walk(4_000, 3), 16)!!
        assertEquals(1.2816 * 0.01 * 4, r.width, 0.012)
        assertEquals("the same distance up and down on a log scale", r.from * r.from, r.low * r.high, 1e-6)
    }

    @Test fun itKnowsNothingOfLaterBars() {
        val closes = walk(2_000, 5)
        val at = 1_500
        val then = PriceRange.of(closes.take(at), 10)!!
        // Wild prices afterwards change nothing about what was said at that time.
        val wild = closes.take(at) + walk(500, 9) { 0.2 }
        val again = PriceRange.of(wild.take(at), 10)!!
        assertEquals(then.width, again.width, 0.0)
        assertEquals(then.held, again.held)
        // A check that ends in the wild part cannot use it either: nearly all of them fail.
        val late = PriceRange.of(wild, 10)!!
        assertFalse("${late.held} of ${late.checked}", late.fits)
        assertTrue(late.held < late.checked * 0.65)
    }

    @Test fun calmPricesAreRefusedOnlyAsOftenAsChanceDoes() {
        val refused = (1L..60L).count { !PriceRange.of(walk(1_500, it), 10)!!.fits }
        assertTrue("$refused of 60", refused <= 7)
    }

    @Test fun aShortHistoryIsRefused() {
        val closes = walk(241, 1)
        assertNull(PriceRange.of(closes.dropLast(1), 12))
        val r = PriceRange.of(closes, 12)!!
        assertEquals(240, r.bars)
        assertEquals("checks do not overlap and lie in the later half", 10, r.checked)
        assertEquals(1_000, PriceRange.of(walk(3_000, 1), 12)!!.bars)
        assertEquals(4_000, PriceRange.of(walk(4_500, 1), 200)!!.bars)
    }

    @Test fun theChanceOfFewHitsIsExact() {
        assertEquals(0.6926683722441666, PriceRange.atMost(41, 50, 0.8), 1e-9)
        assertEquals(0.030803422782047542, PriceRange.atMost(34, 50, 0.8), 1e-9)
        assertEquals(0.008, PriceRange.atMost(0, 3, 0.8), 1e-12)
        assertEquals("500 tries do not run out of numbers", 0.01609180349401452, PriceRange.atMost(380, 500, 0.8), 1e-9)
        assertEquals(1.0, PriceRange.atMost(500, 500, 0.8), 1e-9)
    }
}
