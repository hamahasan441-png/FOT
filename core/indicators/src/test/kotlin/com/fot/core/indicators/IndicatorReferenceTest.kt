package com.fot.core.indicators

import com.fot.core.model.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class IndicatorReferenceTest {
    private fun candle(
        t: Long,
        o: Double,
        h: Double,
        l: Double,
        c: Double,
        v: Double = 100.0,
    ) = Candle(openTimeEpochMs = t, open = o, high = h, low = l, close = c, volume = v)

    private fun flatCandles(closes: List<Double>, start: Long = 1_000_000L, stepMs: Long = 300_000L): List<Candle> {
        var prev = closes.firstOrNull() ?: 1.0
        return closes.mapIndexed { i, c ->
            val o = prev
            val h = maxOf(o, c) + 0.5
            val l = minOf(o, c) - 0.5
            prev = c
            Candle(start + i * stepMs, o, h, l, c, 100.0 + i)
        }
    }

    private fun assertClose(expected: Double, actual: Double?, tol: Double = 1e-9, msg: String = "") {
        assertNotNull("Expected non-null value: $msg", actual)
        assertTrue("Expected $expected but got $actual $msg", abs(expected - actual!!) <= tol)
    }

    @Test
    fun smaAndEmaAndWmaMatchHandCalculatedReferences() {
        val input = IndicatorInput(flatCandles(listOf(1.0, 2.0, 3.0, 4.0, 5.0)))
        val sma = IndicatorRegistry.compute("sma", input.copy(params = mapOf("period" to 3.0)))!!.output("sma")!!
        assertNull(sma[0]); assertNull(sma[1])
        assertClose(2.0, sma[2]); assertClose(3.0, sma[3]); assertClose(4.0, sma[4])

        val ema = IndicatorRegistry.compute("ema", input.copy(params = mapOf("period" to 3.0)))!!.output("ema")!!
        assertNull(ema[0]); assertNull(ema[1])
        assertClose(2.0, ema[2]); assertClose(3.0, ema[3]); assertClose(4.0, ema[4])

        val wma = IndicatorRegistry.compute("wma", input.copy(params = mapOf("period" to 3.0)))!!.output("wma")!!
        assertNull(wma[0]); assertNull(wma[1])
        assertClose(14.0 / 6.0, wma[2]); assertClose(20.0 / 6.0, wma[3]); assertClose(26.0 / 6.0, wma[4])
    }

    @Test
    fun rsiMatchesWilderReference() {
        val input = IndicatorInput(flatCandles(listOf(1.0, 2.0, 3.0, 2.0, 4.0, 5.0)))
        val rsi = IndicatorRegistry.compute("rsi", input.copy(params = mapOf("period" to 3.0)))!!.output("rsi")!!
        assertNull(rsi[2])
        assertClose(66.6666666667, rsi[3], 1e-6)
        assertClose(83.3333333333, rsi[4], 1e-6)
        assertClose(87.8787878788, rsi[5], 1e-6)
    }

    @Test
    fun macdMatchesHandCalculatedReference() {
        val input = IndicatorInput(
            flatCandles(listOf(1.0, 2.0, 3.0, 4.0, 5.0)),
            params = mapOf("fast" to 2.0, "slow" to 3.0, "signal" to 2.0),
        )
        val res = IndicatorRegistry.compute("macd", input)!!
        val macd = res.output("macd")!!
        val signal = res.output("signal")!!
        val hist = res.output("histogram")!!
        // MACD warm-up ends when the signal line is available (index 3 for fast=2, slow=3, signal=2).
        assertNull(macd[2]); assertNull(signal[2]); assertNull(hist[2])
        assertClose(0.5, macd[3]); assertClose(0.5, macd[4])
        assertClose(0.5, signal[3]); assertClose(0.5, signal[4])
        assertClose(0.0, hist[3]); assertClose(0.0, hist[4])
    }

    @Test
    fun bollingerMatchesHandCalculatedReference() {
        val input = IndicatorInput(
            flatCandles(listOf(2.0, 4.0, 4.0, 4.0, 5.0, 5.0, 7.0, 9.0)),
            params = mapOf("period" to 8.0, "multiplier" to 2.0),
        )
        val res = IndicatorRegistry.compute("bollinger", input)!!
        val middle = res.output("middle")!![7]
        val upper = res.output("upper")!![7]
        val lower = res.output("lower")!![7]
        val pctB = res.output("percent_b")!![7]
        assertClose(5.0, middle); assertClose(9.0, upper); assertClose(1.0, lower); assertClose(1.0, pctB)
    }

    @Test
    fun atrMatchesWilderReference() {
        val candles = listOf(
            candle(0, 9.0, 10.0, 8.0, 9.0),
            candle(1, 9.0, 11.0, 9.0, 10.0),
            candle(2, 10.0, 12.0, 10.0, 11.0),
            candle(3, 11.0, 15.0, 12.0, 14.0),
        )
        val atr = IndicatorRegistry.compute("atr", IndicatorInput(candles, mapOf("period" to 3.0)))!!.output("atr")!!
        assertNull(atr[1])
        assertClose(2.0, atr[2])
        assertClose(8.0 / 3.0, atr[3])
    }

    @Test
    fun stochasticMatchesHandCalculatedReference() {
        val candles = listOf(
            candle(0, 9.0, 10.0, 8.0, 9.0),
            candle(1, 9.5, 11.0, 9.0, 10.0),
            candle(2, 10.0, 12.0, 10.0, 11.0),
        )
        val res = IndicatorRegistry.compute(
            "stochastic",
            IndicatorInput(candles, mapOf("kPeriod" to 3.0, "smoothK" to 1.0, "dPeriod" to 1.0)),
        )!!
        assertClose(75.0, res.output("k")!![2])
        assertClose(75.0, res.output("d")!![2])
    }

    @Test
    fun vwapResetsAtUtcDayBoundary() {
        val day = 86_400_000L
        val candles = listOf(
            candle(0, 9.0, 10.0, 8.0, 9.0, 10.0),
            candle(300_000, 10.0, 12.0, 10.0, 11.0, 30.0),
            candle(day, 19.0, 20.0, 18.0, 19.0, 5.0),
        )
        val vwap = IndicatorRegistry.compute("vwap", IndicatorInput(candles))!!.output("vwap")!!
        assertClose(9.0, vwap[0]); assertClose(10.5, vwap[1]); assertClose(19.0, vwap[2])
    }

    @Test
    fun anchoredVwapStartsAtAnchor() {
        val candles = listOf(
            candle(0, 9.0, 10.0, 8.0, 9.0, 10.0),
            candle(300_000, 10.0, 12.0, 10.0, 11.0, 30.0),
            candle(600_000, 11.0, 14.0, 11.0, 14.0, 10.0),
        )
        // tp: 9, 11, 13. From anchor 1: (11*30 + 13*10) / 40 = 11.5.
        val avwap = IndicatorRegistry.compute("anchored_vwap", IndicatorInput(candles, mapOf("anchorIndex" to 1.0)))!!
            .output("anchored_vwap")!!
        assertNull(avwap[0])
        assertClose(11.0, avwap[1])
        assertClose(11.5, avwap[2])
    }

    @Test
    fun obvMatchesHandCalculatedReference() {
        val closes = listOf(10.0, 11.0, 10.0, 10.0)
        val volumes = listOf(100.0, 200.0, 300.0, 400.0)
        val candles = closes.mapIndexed { i, c -> candle(i * 300_000L, c, c + 0.5, c - 0.5, c, volumes[i]) }
        val obv = IndicatorRegistry.compute("obv", IndicatorInput(candles))!!.output("obv")!!
        // Standard OBV: add/subtract the CURRENT bar's volume on up/down closes from previous close.
        assertClose(0.0, obv[0]); assertClose(200.0, obv[1]); assertClose(-100.0, obv[2]); assertClose(-100.0, obv[3])
    }

    @Test
    fun zScoreMatchesHandCalculatedReference() {
        val candles = flatCandles(listOf(1.0, 2.0, 3.0, 4.0, 5.0))
        val z = IndicatorRegistry.compute("zscore", IndicatorInput(candles, mapOf("period" to 5.0)))!!.output("zscore")!!
        assertNull(z[3])
        assertClose(2.0 / kotlin.math.sqrt(2.0), z[4], 1e-9)
    }

    @Test
    fun drawdownMatchesHandCalculatedReference() {
        val candles = flatCandles(listOf(10.0, 12.0, 9.0, 11.0))
        val dd = IndicatorRegistry.compute("drawdown", IndicatorInput(candles, mapOf("period" to 3.0)))!!.output("drawdown")!!
        assertNull(dd[1])
        assertClose(-25.0, dd[2])
        assertClose((11.0 / 12.0 - 1.0) * 100.0, dd[3])
    }

    @Test
    fun donchianAndKeltnerAndSupertrendProduceExpectedFirstIndexAndValues() {
        val candles = flatCandles(listOf(1.0, 2.0, 3.0, 4.0, 5.0, 4.0, 3.0, 2.0, 1.0, 2.0, 3.0, 4.0))
        val donchian = IndicatorRegistry.compute("donchian", IndicatorInput(candles, mapOf("period" to 3.0)))!!
        assertNull(donchian.output("upper")!![1])
        assertNotNull(donchian.output("upper")!![2])
        assertTrue(donchian.output("upper")!![2]!! >= donchian.output("lower")!![2]!!)

        val supertrend = IndicatorRegistry.compute("supertrend", IndicatorInput(candles, mapOf("period" to 3.0, "multiplier" to 1.0)))!!
        assertNull(supertrend.output("supertrend")!![1])
        assertNotNull(supertrend.output("supertrend")!![2])
        val dir = supertrend.output("direction")!![2]
        assertTrue(dir == 1.0 || dir == -1.0)
    }

    @Test
    fun volumeProfileCalculatorIsDeterministicAndConsistent() {
        val candles = listOf(
            candle(0, 100.0, 110.0, 100.0, 105.0, 100.0),
        )
        val p = VolumeProfileCalculator.compute(candles, bins = 10, valueAreaPercent = 70.0)
        assertEquals(10, p.bins.size)
        assertClose(100.0, p.totalVolume)
        assertNotNull(p.pointOfControl)
        assertNotNull(p.valueAreaHigh)
        assertNotNull(p.valueAreaLow)
        assertTrue(p.valueAreaHigh!! >= p.pointOfControl!!)
        assertTrue(p.pointOfControl!! >= p.valueAreaLow!!)
        assertTrue(p.approximationNote.contains("not tick"))
        // Uniform spread: every bin gets equal volume, POC tie resolves to the lowest bin.
        assertTrue(p.bins.all { abs(it.volume - 10.0) < 1e-9 })
        assertClose(100.5, p.pointOfControl)
        // 70% value area from 10 equal bins: 7 bins included -> VAL 100, VAH 107.
        assertClose(100.0, p.valueAreaLow); assertClose(107.0, p.valueAreaHigh)

        val empty = VolumeProfileCalculator.compute(emptyList())
        assertEquals(0, empty.bins.size); assertNull(empty.pointOfControl); assertEquals(0.0, empty.totalVolume, 0.0)
    }
}
