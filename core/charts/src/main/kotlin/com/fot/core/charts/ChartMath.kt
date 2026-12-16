package com.fot.core.charts

import com.fot.core.model.Candle
import kotlin.random.Random

/** Pure, renderer-neutral calculations used by previews and tests. */
object ChartMath {
    fun priceRange(candles: List<Candle>): ClosedFloatingPointRange<Double>? {
        if (candles.isEmpty()) return null
        var min = Double.MAX_VALUE
        var max = -Double.MAX_VALUE
        for (c in candles) {
            if (c.low < min) min = c.low
            if (c.high > max) max = c.high
        }
        if (min == max) {
            val pad = if (min == 0.0) 1.0 else kotlin.math.abs(min) * 0.001
            return (min - pad)..(max + pad)
        }
        val pad = (max - min) * 0.04
        return (min - pad)..(max + pad)
    }

    /** Simple moving average. Values before the window is full are null. Uses O(n) rolling sum. */
    fun sma(candles: List<Candle>, period: Int): List<Double?> {
        require(period > 0) { "period must be positive" }
        val out = ArrayList<Double?>(candles.size)
        var sum = 0.0
        for (i in candles.indices) {
            sum += candles[i].close
            if (i >= period) sum -= candles[i - period].close
            out.add(if (i >= period - 1) sum / period else null)
        }
        return out
    }

    /** Exponential moving average seeded with the first close. */
    fun ema(candles: List<Candle>, period: Int): List<Double?> {
        require(period > 0) { "period must be positive" }
        if (candles.isEmpty()) return emptyList()
        val k = 2.0 / (period + 1)
        val out = ArrayList<Double?>(candles.size)
        var prev = candles.first().close
        for (i in candles.indices) {
            prev = if (i == 0) candles[i].close else candles[i].close * k + prev * (1 - k)
            out.add(if (i >= period - 1) prev else null)
        }
        return out
    }

    fun changePercent(open: Double, last: Double): Double =
        if (open == 0.0) 0.0 else (last - open) / open * 100.0
}

/**
 * Deterministic synthetic series generator. Used only for DEMO fixtures, screenshots and the
 * chart-renderer benchmark. It is not market data and must never be presented as real prices.
 */
object SyntheticCandles {
    /** 2026-12-15T00:00:00Z. Fixed so fixtures and benchmarks are reproducible. */
    const val DEFAULT_END_TIME_MS: Long = 1_797_292_800_000L

    fun generate(
        count: Int,
        timeframeMinutes: Int = 5,
        startPrice: Double = 1.0850,
        seed: Long = 42L,
        endTimeMs: Long = DEFAULT_END_TIME_MS,
        volatilityPct: Double = 0.0009,
        volumeBase: Double = 5_000.0,
    ): List<Candle> {
        require(count > 0) { "count must be positive" }
        require(timeframeMinutes > 0) { "timeframeMinutes must be positive" }
        require(startPrice > 0.0) { "startPrice must be positive" }
        val stepMs = timeframeMinutes * 60_000L
        val startTime = endTimeMs - stepMs * count
        val rnd = Random(seed)
        var price = startPrice
        val out = ArrayList<Candle>(count)
        for (i in 0 until count) {
            val open = price
            // Small mean-reverting drift keeps the synthetic series bounded and plausible for layout tests.
            val drift = (startPrice - price) / startPrice * 0.00012
            val move = ((rnd.nextDouble() + rnd.nextDouble() + rnd.nextDouble()) - 1.5) * volatilityPct
            val close = (open * (1.0 + move + drift)).coerceAtLeast(startPrice * 0.05)
            val wickUp = rnd.nextDouble() * volatilityPct * open * 0.7
            val wickDown = rnd.nextDouble() * volatilityPct * open * 0.7
            val high = maxOf(open, close) + wickUp
            val low = maxOf(0.000001, minOf(open, close) - wickDown)
            val volume = volumeBase * (0.4 + rnd.nextDouble() * 1.6)
            out.add(
                Candle(
                    openTimeEpochMs = startTime + stepMs * i,
                    open = open,
                    high = high,
                    low = low,
                    close = close,
                    volume = volume,
                )
            )
            price = close
        }
        return out
    }
}
