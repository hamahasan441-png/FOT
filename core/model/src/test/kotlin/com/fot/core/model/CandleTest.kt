package com.fot.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CandleTest {
    private val a = Candle(0, 10.0, 12.0, 9.0, 11.0, 100.0, tradedValue = 1_050.0, boughtVolume = 70.0)
    private val b = Candle(60_000, 11.0, 11.5, 8.0, 8.5, 50.0, tradedValue = 480.0, boughtVolume = 5.0)

    @Test fun severalBarsBecomeOne() {
        assertEquals(Candle(0, 10.0, 12.0, 8.0, 8.5, 150.0, 1_530.0, 75.0), listOf(a, b).asOneBar())
        assertEquals(30_000L, listOf(a, b).asOneBar(30_000L).openTimeEpochMs)
    }

    @Test fun aDetailThatOneBarLacksIsUnknownForTheWhole() {
        val whole = listOf(a, b.copy(boughtVolume = null)).asOneBar()
        assertNull(whole.boughtVolume)
        assertNull(whole.volumeDelta)
        assertEquals(1_530.0, whole.tradedValue!!, 0.0)
    }

    /** A payment at the close of a bar that is not the last one falls inside the whole. Sizes and rates are those of the end. */
    @Test fun theFundingOfSeveralBarsIsNeitherLostNorCountedTwice() {
        fun bar(minute: Long, inside: Double?, atClose: Double?, interest: Double) = Candle(minute * 60_000, 10.0, 11.0, 9.0, 10.0, 1.0, futures = FuturesState(inside, atClose, 0.5, interest, 1.5, 2.5))
        val bars = listOf(bar(0, 0.0, 0.25, 7.0), bar(1, 0.125, 0.0, 8.0), bar(2, 0.0, 0.5, 9.0))
        assertEquals(FuturesState(0.375, 0.5, 0.5, 9.0, 1.5, 2.5), bars.asOneBar().futures)
        assertEquals("in two steps", bars.asOneBar(), listOf(bars.take(2).asOneBar(), bars[2]).asOneBar())
        assertEquals(bars[0], bars.take(1).asOneBar())
        assertNull("one bar does not say it", listOf(bars[0], bar(1, 0.0, null, 8.0), bars[2]).asOneBar().futures!!.fundingInside)
        assertNull(listOf(bars[0].copy(futures = null), bars[2]).asOneBar().futures!!.fundingInside)
        assertNull(listOf(a, b).asOneBar().futures)
    }

    @Test fun aLongerBarHasTheOtherMarketOnlyWhenEveryPartHasIt() {
        val x = a.copy(other = OtherBar(5.0, 3.0, 4.0))
        val y = b.copy(other = OtherBar(7.0, 4.0, 6.0))
        assertEquals(OtherBar(7.0, 3.0, 6.0), listOf(x, y).asOneBar().other)
        assertNull(listOf(a, y).asOneBar().other)
        assertNull(listOf(x, b).asOneBar().other)
    }

    @Test fun theDeltaIsWhatBuyersTookMinusWhatSellersTook() {
        assertEquals(40.0, a.volumeDelta!!, 0.0)
        assertEquals(-40.0, b.volumeDelta!!, 0.0)
    }
}
