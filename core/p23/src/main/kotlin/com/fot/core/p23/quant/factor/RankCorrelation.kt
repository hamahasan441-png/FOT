package com.fot.core.p23.quant.factor

import kotlin.math.sqrt

/** Spearman rank correlation. Equal values share their mean rank. */
object RankCorrelation {
    /** Null when one side has a single rank only. */
    fun of(a: DoubleArray, b: DoubleArray): Double? {
        require(a.size == b.size)
        val x = ranks(a)
        val y = ranks(b)
        val center = (x.size - 1) / 2.0
        var xx = 0.0
        var xy = 0.0
        var yy = 0.0
        for (i in x.indices) {
            val p = x[i] - center
            val q = y[i] - center
            xx += p * p
            yy += q * q
            xy += p * q
        }
        return if (xx == 0.0 || yy == 0.0) null else (xy / sqrt(xx * yy)).coerceIn(-1.0, 1.0)
    }

    /** Ranks from 0; equal values share their mean rank. */
    internal fun ranks(values: DoubleArray): DoubleArray {
        val order = values.indices.sortedBy { values[it] }
        val ranks = DoubleArray(order.size)
        var start = 0
        while (start < order.size) {
            var end = start + 1
            while (end < order.size && values[order[end]] == values[order[start]]) end++
            for (i in start until end) ranks[order[i]] = (start + end - 1) / 2.0
            start = end
        }
        return ranks
    }
}
