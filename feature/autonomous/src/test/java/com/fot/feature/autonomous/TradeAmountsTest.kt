package com.fot.feature.autonomous

import com.fot.core.p23.quant.FootprintLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class TradeAmountsTest {
    @Test
    fun smallAmountsAreNotShownAsZero() {
        assertEquals("0.00012", fmtSize(BigDecimal("0.00012")))
        assertEquals("0.04000", fmtSize(BigDecimal("0.04")))
        assertEquals("2.500", fmtSize(BigDecimal("2.5")))
        assertEquals("-12.3", fmtSize(BigDecimal("-12.34")).replace('\u2212', '-'))
        assertEquals("0", fmtSize(BigDecimal.ZERO))
        assertEquals(fmtBd(null), fmtSize(null))
    }

    @Test
    fun theLadderShowsTheRowsAroundTheMostTradedPriceFromHighToLow() {
        val zero = BigDecimal.ZERO
        fun levels(count: Int, poc: Int) = (0 until count).map { i ->
            FootprintLevel(BigDecimal(1000 - i), zero, zero, zero, zero, zero, 0, 0, 0, 0, null, zero, null, null, false, false, false, false, isPoc = i == poc)
        }
        for (count in listOf(1, 5, 24, 25, 100)) for (poc in 0 until count) {
            val rows = ladder(levels(count, poc))
            assertEquals(minOf(24, count), rows.size)
            assertEquals(rows.sortedByDescending { it.price }, rows)
            assertTrue("$poc of $count", rows.any { it.isPoc })
        }
        assertTrue(ladder(emptyList()).isEmpty())
    }
}
