package com.fot.core.indicators.factor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormulaValuesTest {
    private fun same(a: String, b: String) = FormulaValues.same(FactorExpression.parse(a), FactorExpression.parse(b))

    @Test fun whatIsCalculatedDecidesAndNotHowItIsWritten() {
        assertTrue(same("rank(close)", "-3 * rank(close) + 2"))
        assertTrue("a / (a + b) is 1 - b / (a + b)", same("high / (high + low)", "low / (high + low)"))
        assertTrue(same("rank(scale(close))", "rank(close)"))
        assertFalse(same("mean(close, 5)", "mean(close, 6)"))
        assertFalse("equal only while no volume is exactly the mean", same("if(volume > mean(volume, 5), 1, 0)", "if(volume >= mean(volume, 5), 1, 0)"))
        assertFalse("equal only while every bar opens where the last one closed", same("max(high - delay(close, 1), 0)", "high - open"))
        assertFalse("a constant says nothing", same("close - close + 1", "close - close + 2"))
        assertTrue("a long reach has enough bars too", same("mean(close, 500)", "2 * mean(close, 500)"))
    }

    /** The library may name a formula twice, but every pair that says the same must be known. */
    @Test fun everyPairOfTheLibraryThatSaysTheSameIsKnown() {
        assertEquals(443, FactorLibrary.signals.sumOf { it.size })
        assertEquals(381, FactorLibrary.signals.size)
        assertEquals(listOf("gtja191_049", "gtja191_051"), FactorLibrary.sameSignal("gtja191_050"))
        assertEquals(emptyList<String>(), FactorLibrary.sameSignal("alpha101_001"))
        val group = FactorLibrary.signals.flatMapIndexed { i, g -> g.map { it.id to i } }.toMap()
        // These two need ranks that change within four bars. With six markets they often do not, and then there is no value.
        val (silent, values) = FactorLibrary.all().map { it.id to FormulaValues.of(it.expression) }.partition { it.second == null }
        assertEquals(listOf("alpha101_096", "gtja191_064"), silent.map { it.first })
        assertTrue(silent.all { FactorLibrary.sameSignal(it.first).isEmpty() })
        val wrong = ArrayList<String>()
        for ((i, a) in values.withIndex()) for (b in values.drop(i + 1)) {
            val says = FormulaValues.same(a.second!!, b.second!!)
            if (says != (group[a.first] == group[b.first])) wrong += "${a.first} ${b.first} equal values: $says"
        }
        assertEquals(emptyList<String>(), wrong)
    }
}
