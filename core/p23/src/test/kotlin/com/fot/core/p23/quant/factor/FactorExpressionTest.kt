package com.fot.core.p23.quant.factor

import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorField
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.indicators.factor.FactorNeed
import com.fot.core.indicators.factor.FactorSyntaxException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FactorExpressionTest {
    private fun print(text: String) = FactorExpression.parse(text).fingerprint
    private fun signal(text: String) = FactorExpression.parse(text).signalFingerprint

    @Test fun sameCalculationsInOtherWordsHaveOneFingerprint() {
        for ((a, b) in listOf(
            "close - open" to "-open + close",
            "delta(close, 5)" to "close - delay(close, 5)",
            "delay(delay(close, 2), 3)" to "delay(close, 5)",
            "delay(high * volume, 2)" to "delay(volume, 2) * delay(high, 2)",
            "sum(close, 10) / 10" to "mean(close, 10)",
            "mean(high + low, 5)" to "mean(low, 5) + mean(high, 5)",
            "close / mean(close, 6) - 1" to "(close - mean(close, 6)) / mean(close, 6)",
            "corr(close, volume, 10)" to "corr(3 * volume + 1, 2 * close, 10)",
            "ts_max(-1 * close, 9)" to "-1 * ts_min(close, 9)",
            "close > open" to "open < close",
            "2 * close > 2 * open" to "close - open > 0",
            "sma(close, 10, 2)" to "sma(close, 5, 1)",
            "max(close - open, 0)" to "(close - open) * 0.5 + abs(open - close) / 2",
        )) assertEquals("$a = $b", print(a), print(b))
    }

    @Test fun differentCalculationsKeepDifferentFingerprints() {
        val texts = listOf("close", "open", "delay(close, 1)", "mean(close, 5)", "mean(close, 6)", "std(close, 5)", "close * 2", "-close",
            "close / open", "open / close", "close > open", "close >= open", "close < open", "ts_rank(close, 5)", "rank(close)",
            "corr(close, open, 5)", "cov(close, open, 5)", "sma(close, 5, 1)", "sma(close, 5, 2)", "close - open", "close * open",
            "pow(close, 2)", "close * close", "log(close)", "max(close, open)", "min(close, open)", "if(close > open, high, low)",
            "if(close > open, low, high)", "quantile(close, 5, 0.2)", "quantile(close, 5, 0.8)", "abs(close - open)", "abs(close - 1)")
        assertEquals(texts.size, texts.map(::print).toSet().size)
        // Scale, offset and direction do not make a new signal.
        assertEquals(signal("close - open"), signal("3 - 2 * (close - open)"))
        assertNotEquals(signal("close - open"), signal("close / open"))
    }

    @Test fun aFormulaCannotLookAheadOrLeaveTheLanguage() {
        for (text in listOf("delay(close, 0)", "delay(close, -1)", "delta(close, -5)", "mean(close, 2.5)", "mean(close, 9999)",
            "corr(close, open, 1)", "mean(close, open)", "future(close, 1)", "close.shift(1)", "System", "close; open", "1 + 2",
            "mean(close)", "mean(close, 5, 6)", "close +", "(close", "close)", "", "quantile(close, 5, 2)", "sma(close, 5, 6)",
            "sum(sum(sum(sum(close, 500), 500), 500), 500)", "(".repeat(40) + "close" + ")".repeat(40),
            List(400) { "close" }.joinToString("+"), "close + " + "1".repeat(3000))
        ) assertThrows(text.take(60), FactorSyntaxException::class.java) { FactorExpression.parse(text) }
    }

    @Test fun reachAndNeedsAreReadFromTheFormula() {
        val formula = FactorExpression.parse("-1 * ts_max(corr(ts_rank(volume, 5), ts_rank(high, 5), 5), 3)")
        assertEquals(10, formula.lookback)
        assertEquals(setOf(FactorField.VOLUME, FactorField.HIGH), formula.fields)
        assertTrue(!formula.crossSectional && !formula.recursive)
        assertTrue(FactorExpression.parse("rank(sma(close, 5, 1))").run { crossSectional && recursive })
        assertEquals(setOf(FactorNeed.TRADED_VOLUME), FactorLibrary.find("gtja191_005")!!.needs)
        assertEquals(setOf(FactorNeed.PANEL), FactorLibrary.find("academic_bab")!!.needs)
    }
}
