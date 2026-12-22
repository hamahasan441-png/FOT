package com.fot.core.indicators

import com.fot.core.indicators.factor.FactorSyntaxException
import com.fot.core.indicators.factor.FormulaIndicator
import com.fot.core.model.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.sqrt

class FormulaIndicatorTest {
    private val bars = Random(4).let { r ->
        var price = 100.0
        List(300) { i -> val open = price; price += r.nextGaussian(); Candle(i * 60_000L, open, maxOf(open, price) + 0.1, minOf(open, price) - 0.1, price, 10.0 + i) }
    }

    private fun line(text: String, score: Double, volume: Boolean = false, n: Int = bars.size) =
        FormulaIndicator.of(text, volume).calculate(IndicatorInput(bars.take(n), mapOf(FormulaIndicator.SCORE_BARS to score)))

    @Test fun theLineIsTheScoreThatARuleReads() {
        val value = line("close - open", 0.0).output("value")!!
        assertEquals(bars[250].close - bars[250].open, value[250]!!, 1e-12)
        val score = line("close - open", 60.0).output("value")!!
        val window = value.subList(191, 251).map { it!! }
        val sd = sqrt(window.sumOf { (it - window.average()) * (it - window.average()) } / 59)
        assertEquals((value[250]!! - window.average()) / sd, score[250]!!, 1e-9)
        assertNull("no score while the window is not full", score[58])
        assertNotNull(score[59])
    }

    @Test fun laterBarsNeverChangeAnEarlierValue() {
        val whole = line("close / mean(close, 20)", 60.0).output("value")!!
        assertEquals(whole.take(200), line("close / mean(close, 20)", 60.0, n = 200).output("value"))
    }

    @Test fun aFormulaWithoutItsVolumeStaysEmptyAndSaysWhy() {
        val none = line("volume / mean(volume, 20)", 0.0)
        assertTrue(none.output("value")!!.all { it == null } && none.warnings.single().contains("traded volume"))
        assertNotNull(line("volume / mean(volume, 20)", 0.0, volume = true).output("value")!!.last())
    }

    @Test fun whatAChartCannotDrawIsRefused() {
        for (text in listOf("rank(close)", "vwap - close", "close +", "7", "x(close)")) assertThrows(text, FactorSyntaxException::class.java) { FormulaIndicator.of(text) }
        assertEquals("the same calculation has one name", FormulaIndicator.of("close + open").metadata.id, FormulaIndicator.of("open + close").metadata.id)
    }
}
