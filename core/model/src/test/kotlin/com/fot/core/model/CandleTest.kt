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

    @Test fun theDeltaIsWhatBuyersTookMinusWhatSellersTook() {
        assertEquals(40.0, a.volumeDelta!!, 0.0)
        assertEquals(-40.0, b.volumeDelta!!, 0.0)
    }
}
