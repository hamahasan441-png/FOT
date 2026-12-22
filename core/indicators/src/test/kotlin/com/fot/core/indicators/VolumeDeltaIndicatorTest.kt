package com.fot.core.indicators

import com.fot.core.indicators.factor.FactorField
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.indicators.factor.FormulaIndicator
import com.fot.core.model.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeDeltaIndicatorTest {
    /** Buyers take 0, 1, 2 … of 10. */
    private val bars = List(8) { Candle(it * 60_000L, 10.0, 11.0, 9.0, 10.0, 10.0, tradedValue = 100.0 + it, boughtVolume = it.toDouble()) }

    @Test fun theDeltaAndItsSumFollowTheBuyVolume() {
        val r = IndicatorRegistry.compute("volume_delta", IndicatorInput(bars, mapOf("period" to 3.0)))!!
        assertEquals(List(8) { 2.0 * it - 10 }, r.output("delta"))
        assertEquals(listOf(null, null, -24.0, -18.0, -12.0, -6.0, 0.0, 6.0), r.output("delta_sum")!!.map { v -> v?.let { Math.round(it * 1e9) / 1e9 } })
        assertTrue(r.warnings.isEmpty())
    }

    @Test fun withoutBuyVolumeThereIsNoDelta() {
        val r = IndicatorRegistry.compute("volume_delta", IndicatorInput(bars.map { it.copy(boughtVolume = null) }))!!
        assertTrue(r.output("delta")!!.all { it == null })
        assertTrue(r.warnings.toString(), r.warnings.single().contains("does not state"))
        val gap = IndicatorRegistry.compute("volume_delta", IndicatorInput(bars.mapIndexed { i, b -> if (i == 4) b.copy(boughtVolume = null) else b }, mapOf("period" to 2.0)))!!
        assertNull(gap.output("delta")!![4])
        assertEquals("a sum over a missing bar is missing", listOf(4, 5), gap.output("delta_sum")!!.indices.filter { it > 0 && gap.output("delta_sum")!![it] == null })
    }

    @Test fun aFormulaReadsOnlyWhatTheMarketGives() {
        fun value(text: String, candles: List<Candle>, traded: Boolean = true) =
            FormulaIndicator.of(text, traded).calculate(IndicatorInput(candles, mapOf(FormulaIndicator.SCORE_BARS to 0.0)))
        assertEquals(-0.4, value("(2 * bought - volume) / volume", bars).output("value")!![3]!!, 1e-12)
        assertEquals(10.3, value("vwap", bars).output("value")!![3]!!, 1e-12)
        val plain = bars.map { it.copy(tradedValue = null, boughtVolume = null) }
        for ((text, need) in listOf("vwap" to "traded value", "bought" to "buyers took")) {
            val r = value(text, plain)
            assertTrue(r.output("value")!!.all { it == null })
            assertTrue(r.warnings.toString(), r.warnings.single().contains(need))
        }
        assertTrue("without traded volume none of them counts", value("bought", bars, traded = false).warnings.single().contains("exchange-reported volume"))
    }

    @Test fun aDetailThatManyBarsLackDoesNotCount() {
        val many = List(100) { bars[1].copy(openTimeEpochMs = it * 60_000L, boughtVolume = if (it < 5) null else 1.0, tradedValue = if (it < 6) null else 100.0) }
        assertEquals(setOf(FactorField.OPEN, FactorField.HIGH, FactorField.LOW, FactorField.CLOSE, FactorField.VOLUME, FactorField.BOUGHT), FactorPanel.fields(many, tradedVolume = true))
    }
}
