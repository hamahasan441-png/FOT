package com.fot.core.indicators.factor

import com.fot.core.model.Candle
import com.fot.core.model.FuturesState
import com.fot.core.model.OtherBar
import java.util.Random
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sqrt

/**
 * Compares what formulas calculate instead of how they are written. Every formula runs on two made markets: in one no
 * price comes twice, in the other prices and volumes often repeat. Bars have gaps between them, so nothing is equal only
 * because a bar opens where the last one closed. The markets are the same on every phone.
 */
object FormulaValues {
    private const val MARKETS = 6
    private const val BARS = 600
    private const val SAME = 1e-6
    private const val STEP = 0.5

    /** Whether one formula is the other times a number plus a number on every bar, and has a value on the same bars. */
    fun same(a: FactorExpression, b: FactorExpression): Boolean = find(a, listOf(b)) { it } != null

    /** The first of [known] whose [formula] says the same as [e], or null. */
    fun <T> find(e: FactorExpression, known: List<T>, formula: (T) -> FactorExpression): T? {
        // Formulas with another reach have their first value on another bar.
        val like = known.filter { formula(it).lookback == e.lookback }
        if (like.isEmpty()) return null
        val bars = max(BARS, e.lookback + BARS / 2)
        val values = of(e, bars) ?: return null
        return like.firstOrNull { k -> of(formula(k), bars)?.let { same(values, it) } == true }
    }

    /** Values on both markets that [same] can compare. */
    internal fun of(e: FactorExpression, bars: Int = BARS): DoubleArray? {
        val row = made(bars).flatMap { FactorEngine.evaluate(e, it) }
        return comparable(DoubleArray(row.size * bars) { row[it / bars][it % bars] })
    }

    /** Moves [out] to mean 0 and size 1. Null when it never changes or has too few values. */
    internal fun comparable(out: DoubleArray): DoubleArray? {
        var n = 0
        var mean = 0.0
        for (x in out) if (x.isFinite()) { n++; mean += (x - mean) / n }
        var square = 0.0
        for (x in out) if (x.isFinite()) square += (x - mean) * (x - mean)
        val size = sqrt(square / max(n, 1))
        if (n < 200 || !(size > 1e-12 * max(1.0, abs(mean)))) return null
        for (i in out.indices) out[i] = (out[i] - mean) / size
        return out
    }

    internal fun same(a: DoubleArray, b: DoubleArray): Boolean {
        var side = 0.0
        for (i in a.indices) {
            if (a[i].isNaN() != b[i].isNaN()) return false
            if (a[i].isNaN()) continue
            if (side == 0.0 && abs(a[i]) > 0.1) side = if ((a[i] < 0) == (b[i] < 0)) 1.0 else -1.0
        }
        return a.indices.all { a[it].isNaN() || abs(a[it] - side * b[it]) <= SAME }
    }

    private var kept: Pair<Int, List<FactorPanel>>? = null

    @Synchronized private fun made(bars: Int): List<FactorPanel> =
        kept?.takeIf { it.first == bars }?.second ?: listOf(0.0, STEP).map { step -> panel(bars, step) }.also { kept = bars to it }

    private fun panel(bars: Int, step: Double): FactorPanel {
        val markets = List(MARKETS) { market(it + 1L, bars, step) }
        fun column(read: (Candle) -> Double) = markets.map { m -> DoubleArray(bars) { read(m[it]) } }
        return FactorPanel(List(MARKETS) { "M$it" }, bars, mapOf(
            FactorField.OPEN to column { it.open }, FactorField.HIGH to column { it.high }, FactorField.LOW to column { it.low }, FactorField.CLOSE to column { it.close },
            FactorField.VOLUME to column { it.volume }, FactorField.VWAP to column { it.tradedValue!! / it.volume }, FactorField.BOUGHT to column { it.boughtVolume!! },
            FactorField.FUNDING to column { it.futures!!.fundingRate!! }, FactorField.OPEN_INTEREST to column { it.futures!!.openInterest!! },
            FactorField.LONG_SHORT to column { it.futures!!.longShort!! }, FactorField.TOP_LONG_SHORT to column { it.futures!!.topLongShort!! },
            FactorField.OTHER_HIGH to column { it.other!!.high }, FactorField.OTHER_LOW to column { it.other!!.low }, FactorField.OTHER_CLOSE to column { it.other!!.close }))
    }

    /** One made market. With a [step] its prices are rounded to it. */
    fun market(seed: Long, bars: Int, step: Double): List<Candle> {
        val random = Random(seed)
        val futures = MadeFutures(seed + 1_000)
        val other = MadeOther(seed + 2_000)
        fun price(x: Double) = if (step > 0) round(x / step) * step else x
        var last = 100.0
        return List(bars) { i ->
            val open = last * (1 + 0.002 * random.nextGaussian())
            last = open * (1 + 0.004 * random.nextGaussian() + 0.002 * kotlin.math.sin(i / 37.0))
            val high = max(open, last) * (1 + 0.003 * random.nextDouble())
            val low = min(open, last) * (1 - 0.003 * random.nextDouble())
            val volume = if (step > 0) 200.0 * (1 + random.nextInt(5)) else 100 + 900 * random.nextDouble()
            Candle(START + i * 300_000L, price(open), price(high), price(low), price(last), volume, volume * (price(low) + random.nextDouble() * (price(high) - price(low))), volume * random.nextDouble(), futures.next(), other.next())
        }
    }

    private const val START = 1_600_000_200_000L
}

/** Invented funding and positions for invented bars of a perpetual. Every call gives the ones of the next bar. */
class MadeFutures(seed: Long) {
    private val random = Random(seed)
    private var bar = 0
    private var rate = 0.0001
    private var open = 50_000.0
    private var crowd = 1.2
    private var large = 1.1

    fun next(): FuturesState {
        val paid = bar++ % 8 == 7
        if (paid) rate = 0.7 * rate + 0.00003 + 0.0001 * random.nextGaussian()
        open *= 1 + 0.004 * random.nextGaussian()
        crowd *= 1 + 0.01 * random.nextGaussian()
        large *= 1 + 0.01 * random.nextGaussian()
        return FuturesState(0.0, if (paid) rate else 0.0, rate, open, crowd, large)
    }
}

/** An invented second market. Every call gives its next bar. */
class MadeOther(seed: Long) {
    private val random = Random(seed)
    private var last = 40.0

    fun next(): OtherBar {
        val open = last
        last *= 1 + 0.005 * random.nextGaussian()
        return OtherBar(max(open, last) * (1 + 0.003 * random.nextDouble()), min(open, last) * (1 - 0.003 * random.nextDouble()), last)
    }
}
