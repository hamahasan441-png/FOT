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
        assertTrue(none.output("value")!!.all { it == null } && none.warnings.single().contains("exchange-reported volume"))
        assertNotNull(line("volume / mean(volume, 20)", 0.0, volume = true).output("value")!!.last())
    }

    @Test fun whatAChartCannotDrawIsRefused() {
        for (text in listOf("rank(close)", "close +", "7", "x(close)")) assertThrows(text, FactorSyntaxException::class.java) { FormulaIndicator.of(text) }
        assertEquals("the same calculation has one name", FormulaIndicator.of("close + open").metadata.id, FormulaIndicator.of("open + close").metadata.id)
    }

    @Test fun namedLinesMakeOneIndicator() {
        val band = "Upper = mean(close, 20) + 2 * std(close, 20); mid = mean(close, 20);\n lower = mean(close, 20) - 2 * std(close, 20);"
        val made = FormulaIndicator.of(band)
        val r = made.calculate(IndicatorInput(bars))
        assertEquals(listOf("upper", "mid", "lower"), r.outputs.map { it.key })
        val window = bars.subList(231, 251).map { it.close }
        val sd = sqrt(window.sumOf { (it - window.average()) * (it - window.average()) } / 19)
        assertEquals(window.average() + 2 * sd, r.output("upper")!![250]!!, 1e-9)
        assertEquals(window.average(), r.output("mid")!![250]!!, 1e-9)
        assertNull("no value while the window is not full", r.output("lower")!![18])
        assertTrue("named lines show their values, so there is nothing to set", made.metadata.params.isEmpty())
        assertEquals("it reads itself again", made.metadata.id, FormulaIndicator.of(made.metadata.name).metadata.id)
        assertEquals("other names, the same calculation", made.metadata.id, FormulaIndicator.of("a = mean(close, 20); b = mean(close, 20) - 2 * std(close, 20); c = mean(close, 20) + 2 * std(close, 20)").metadata.id)
        assertEquals(r.outputs.map { it.values.take(200) }, made.calculate(IndicatorInput(bars.take(200))).outputs.map { it.values })
        assertEquals("a single name changes nothing", FormulaIndicator.of("close - open").metadata.id, FormulaIndicator.of("body = close - open").metadata.id)
    }

    @Test fun onlyPricesStandOnThePrices() {
        fun pane(text: String) = FormulaIndicator.of(text).metadata.let { m -> assertTrue(m.outputs.all { it.pane == m.pane }); m.pane }
        for (prices in listOf("a = ts_max(high, 20); b = ts_min(low, 20)", "a = vwap; b = mean(close, 5) * 1.01", "a = sum(close * volume, 20) / sum(volume, 20); b = delay(low, 3)", "a = if(close < open, high, low); b = (high + low) / 2"))
            assertEquals(prices, IndicatorPane.OVERLAY, pane(prices))
        for (other in listOf("a = close - open; b = high - low", "a = mean(close, 20); b = std(close, 20)", "a = close * 2; b = close", "a = volume; b = mean(volume, 20)", "a = log(close); b = close / open", "a = close + 900; b = close"))
            assertEquals(other, IndicatorPane.SEPARATE_PANE, pane(other))
    }

    @Test fun linesThatAreNoIndicatorAreRefusedWithAReason() {
        for ((text, why) in listOf("a = close; open" to "has no name", "a = close; a = open" to "same name", "a = close; b = close" to "same calculation", "close = open; b = close" to "word of the formula language",
            "a = close; b = open; c = high; d = low; e = vwap" to "4 lines at most", "a = close; b = rank(close)" to "compares several instruments", "a = close; b = close +" to "too early", " ; " to "too early"))
            assertTrue("$text: " + assertThrows(text, FactorSyntaxException::class.java) { FormulaIndicator.of(text) }.message, why in assertThrows(text, FactorSyntaxException::class.java) { FormulaIndicator.of(text) }.message!!)
        // A comparison is no name.
        assertEquals("close <= open", FormulaIndicator.of("close <= open").metadata.name)
        val none = FormulaIndicator.of("a = close; b = mean(volume, 5)").calculate(IndicatorInput(bars))
        assertTrue(none.outputs.all { o -> o.values.all { it == null } } && "exchange-reported volume" in none.warnings.single())
    }
}
