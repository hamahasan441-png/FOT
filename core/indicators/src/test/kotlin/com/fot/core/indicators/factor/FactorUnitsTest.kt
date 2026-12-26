package com.fot.core.indicators.factor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FactorUnitsTest {
    private fun conflict(text: String) = FactorExpression.parse(text).unitConflict

    @Test
    fun aSumOrAComparisonNeedsTheSameUnit() {
        assertEquals("'(close + volume)' mixes price with volume.", conflict("close + volume"))
        assertEquals("'(close - other_close)' mixes price with price of the other market.", conflict("rank(close - other_close)"))
        assertEquals("'(high < mean(volume, 5))' mixes price with volume.", conflict("if(high < mean(volume, 5), 1, 0)"))
        assertEquals("'max((close * volume), close)' mixes price x volume with price.", conflict("max(close * volume, close)"))
        assertEquals("'(std(close, 5) + (close / close))' mixes price with a plain number.", conflict("std(close, 5) + close / close"))
        assertEquals("'and(close, (low < high))' needs a plain number and gets price.", conflict("and(close, low < high)"))
        assertEquals("'pow(close, (close / open))' needs a plain number and gets price.", conflict("pow(close, close / open)"))
        assertEquals("'(pow(volume, 0.5) - volume)' mixes volume^0.5 with volume.", conflict("pow(volume, 0.5) - volume"))
    }

    @Test
    fun ratiosPlacesAndNumbersGoWithEverything() {
        listOf(
            "(close - open) / (high - low + 1e-12)", "close / open - other_close / delay(other_close, 1)", "delta(log(volume), 1) + ts_rank(close, 5)",
            "corr(close, volume, 10) - rank(volume)", "bought / volume - long_short", "pow(high * low, 0.5) - vwap", "cov(close, volume, 5) - close * volume",
            "delta(open_interest, 5) / volume", "if(close < open, close, open) - low", "sign(close - open) * volume - bought", "-1 * close",
        ).forEach { assertNull(it, conflict(it)) }
    }

    @Test
    fun onlyAFewPublishedFormulasMixUnits() {
        val mixed = FactorLibrary.all().filter { it.expression.unitConflict != null }.map { it.id }
        // For example alpha 28 adds a correlation to a price, exactly as it was published.
        assertEquals(listOf("alpha101_001", "alpha101_018", "alpha101_028", "alpha101_084", "gtja191_010", "gtja191_017", "gtja191_026", "gtja191_054", "gtja191_154", "gtja191_173", "gtja191_180", "gtja191_191"), mixed.sorted())
    }
}
