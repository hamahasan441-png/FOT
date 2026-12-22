package com.fot.core.p23.qx

import kotlin.math.sqrt

/** Descriptive single-instrument rank correlation. Every score uses only the bars up to that
 * observation. Adjacent three-bar return intervals can share an endpoint, never a return.
 */
object QxFactorStudy {
    data class Result(val pairs: Int, val correlation: Double?, val detail: String)
    private const val HORIZON = 3
    private const val MIN_PAIRS = 20
    private const val MAX_PAIRS = 256

    fun evaluate(id: String, snapshot: QxSnapshotStudy): Result {
        if (id !in QxPriceFactors.ids) return Result(0, null, "This factor has no Android calculator.")
        val bars = snapshot.bars
        if (bars.isEmpty()) return Result(0, null, "A reviewed closed-bar snapshot is required.")
        val scores = ArrayList<Double>()
        val returns = ArrayList<Double>()
        // Keep the stride aligned to the snapshot start as more bars become visible.
        val last = bars.lastIndex - HORIZON
        if (last >= 0) {
            val first = ((last / HORIZON - MAX_PAIRS + 1).coerceAtLeast(0)) * HORIZON
            for (i in first..last step HORIZON) {
                val score = QxPriceFactors.value(id, bars.subList(0, i + 1)) ?: continue
                val close = bars[i].close
                if (close <= 0.0) continue
                val forward = bars[i + HORIZON].close / close - 1.0
                if (forward.isFinite()) {
                    scores.add(score)
                    returns.add(forward)
                }
            }
        }
        if (scores.size < MIN_PAIRS) return Result(scores.size, null,
            "At least 20 usable completed three-bar intervals are required.")
        val x = ranks(scores)
        val y = ranks(returns)
        val center = (x.size - 1) / 2.0
        var xx = 0.0
        var xy = 0.0
        var yy = 0.0
        for (i in x.indices) {
            val a = x[i] - center
            val b = y[i] - center
            xx += a * a
            yy += b * b
            xy += a * b
        }
        if (xx == 0.0 || yy == 0.0) return Result(x.size, null, "The factor or forward returns have constant ranks.")
        return Result(x.size, (xy / sqrt(xx * yy)).coerceIn(-1.0, 1.0),
            "Single-instrument development statistic, using up to 256 intervals in the visible snapshot. No costs, significance test or final holdout.")
    }

    private fun ranks(values: List<Double>): DoubleArray {
        val order = values.indices.sortedBy { values[it] }
        val ranks = DoubleArray(order.size)
        var start = 0
        while (start < order.size) {
            var end = start + 1
            while (end < order.size && values[order[end]] == values[order[start]]) end++
            val meanRank = (start + end - 1) / 2.0
            for (i in start until end) ranks[order[i]] = meanRank
            start = end
        }
        return ranks
    }
}
