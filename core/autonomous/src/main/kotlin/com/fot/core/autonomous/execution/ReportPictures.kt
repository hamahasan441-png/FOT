package com.fot.core.autonomous.execution

import kotlin.math.floor

/** One upright strip of the capital curve: the lowest and highest return and the deepest fall inside it, in percent. */
data class CurveStrip(val firstBar: Int, val lastBar: Int, val low: Double, val high: Double, val end: Double, val drawdown: Double)

/** Trades whose result lies from [from] to [to], in units of the first risk. Null means no limit on that side. */
data class ResultBin(val from: Double?, val to: Double?, val count: Int) {
    val win: Boolean get() = from != null && from >= 0
}

/**
 * Turns the numbers of a report into the few points that a screen can show. A year of bars has more points
 * than a screen has pixels, so every strip keeps its extremes: no fall gets lost by leaving bars out.
 */
object ReportPictures {
    const val STRIPS = 240
    private const val STEP = 0.5
    private const val EDGE = 3.0

    /** The capital [curve] as percent since its first value. Empty when there is nothing to draw. */
    fun capital(curve: List<Double>, strips: Int = STRIPS): List<CurveStrip> {
        val start = curve.firstOrNull() ?: return emptyList()
        if (curve.size < 2 || start <= 0 || curve.any { !it.isFinite() }) return emptyList()
        val n = minOf(strips, curve.size)
        var peak = start
        return List(n) { k ->
            val from = (k.toLong() * curve.size / n).toInt()
            val to = ((k + 1L) * curve.size / n).toInt()
            var low = Double.POSITIVE_INFINITY
            var high = Double.NEGATIVE_INFINITY
            var fall = 0.0
            for (i in from until to) {
                val v = curve[i]
                peak = maxOf(peak, v)
                low = minOf(low, v)
                high = maxOf(high, v)
                fall = maxOf(fall, (peak - v) / peak)
            }
            CurveStrip(from, to - 1, (low / start - 1) * 100, (high / start - 1) * 100, (curve[to - 1] / start - 1) * 100, fall * 100)
        }
    }

    /** How often each result came, in steps of half the first risk. Results beyond three risks share the outer bins. */
    fun results(trades: List<SimulatedTrade>): List<ResultBin> {
        val r = trades.map { it.rMultiple }.filter { it.isFinite() }
        if (r.isEmpty()) return emptyList()
        val inner = (EDGE * 2 / STEP).toInt()
        val counts = IntArray(inner + 2)
        for (x in r) counts[if (x < -EDGE) 0 else if (x >= EDGE) inner + 1 else floor((x + EDGE) / STEP).toInt() + 1]++
        val all = counts.mapIndexed { i, c ->
            ResultBin(if (i == 0) null else -EDGE + (i - 1) * STEP, if (i == inner + 1) null else -EDGE + i * STEP, c)
        }
        return all.subList(all.indexOfFirst { it.count > 0 }, all.indexOfLast { it.count > 0 } + 1)
    }
}
