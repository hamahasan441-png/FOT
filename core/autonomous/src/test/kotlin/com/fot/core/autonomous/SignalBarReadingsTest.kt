package com.fot.core.autonomous

import com.fot.core.autonomous.research.SignalBarReadings
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Random

class SignalBarReadingsTest {
    /** The failure analysis read the indicators from the bars up to the signal of each trade. */
    @Test fun onePassGivesExactlyTheValuesOfAPassForEveryTrade() {
        val random = Random(7)
        var price = 100.0
        val candles = List(700) { i ->
            val open = price
            price *= 1 + random.nextGaussian() / 200
            Candle(i * 300_000L, open, maxOf(open, price) * 1.001, minOf(open, price) * 0.999, price, 1.0)
        }
        val readings = SignalBarReadings(candles)
        for (index in listOf(0, 13, 14, 18, 19, 20, 57, 333, 698, 699)) {
            val prefix = candles.take(index + 1)
            fun last(id: String, period: Double, from: Int) =
                if (prefix.size >= from) IndicatorRegistry.compute(id, IndicatorInput(prefix, mapOf("period" to period)))!!.output(id)!!.last() else null
            assertEquals("ema $index", last("ema", 20.0, 20), readings.ema20(index))
            assertEquals("atr $index", last("atr", 14.0, 15), readings.atr14(index))
            assertEquals("rsi $index", last("rsi", 14.0, 15), readings.rsi14(index))
        }
        assertNull(readings.ema20(-1))
        assertNull(readings.rsi14(700))
    }
}
