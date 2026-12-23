package com.fot.core.p23.quant.pattern

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The shape of every window of [size] bars: the logarithm of the close, moved to mean 0 and scaled to deviation 1.
 * Two shapes are compared by their correlation, which gives the same order as the distance of a matrix profile.
 * A window is named by its LAST bar, so nothing here can point at a bar before its shape was complete.
 */
internal class Shapes(closes: DoubleArray, val size: Int) {
    init { require(size in 4..500 && closes.all { it > 0 && it.isFinite() }) { "Shapes need positive prices and windows of 4 to 500 bars." } }

    private val x = DoubleArray(closes.size) { Math.log(closes[it]) }.also { v -> val m = v.average(); for (i in v.indices) v[i] -= m }
    private val mean = DoubleArray(x.size) { Double.NaN }
    /** 1 / (deviation * sqrt(size)), or 0 for a window without a shape. */
    private val scale = DoubleArray(x.size)
    val bars: Int get() = x.size

    init {
        for (t in size - 1 until x.size) {
            var sum = 0.0
            for (i in t - size + 1..t) sum += x[i]
            val m = sum / size
            var squares = 0.0
            for (i in t - size + 1..t) squares += (x[i] - m) * (x[i] - m)
            mean[t] = m
            // A flat window has rounding noise and no shape.
            scale[t] = if (squares > 1e-16) 1 / sqrt(squares) else 0.0
        }
    }

    fun has(end: Int): Boolean = end in size - 1 until x.size && scale[end] > 0

    /** The scaled shape that ends at [end]: mean 0, sum of squares 1. */
    fun shape(end: Int): DoubleArray { require(has(end)); return DoubleArray(size) { (x[end - size + 1 + it] - mean[end]) * scale[end] } }

    /** Correlation of [shape] with the window that ends at [end]; NaN without a shape. */
    fun like(shape: DoubleArray, end: Int): Double {
        if (!has(end)) return Double.NaN
        var sum = 0.0
        val from = end - size + 1
        for (i in 0 until size) sum += shape[i] * x[from + i]
        return sum * scale[end]
    }

    /**
     * Visits every window from [from] on, oldest first, with its correlation to every EARLIER window that ended at
     * least [lag] bars before. The products move along the diagonals of the distance matrix, as in the STOMP
     * algorithm of Zhu et al. (2016); every [REFRESH] rows they are computed new, so rounding cannot grow.
     * `like[e]` holds the value for the window that ends at e, for e in size - 1..last; NaN without a shape.
     */
    fun sweep(from: Int, lag: Int, visit: (end: Int, like: DoubleArray, last: Int) -> Unit) {
        require(lag >= 1)
        val product = DoubleArray(x.size)
        val like = DoubleArray(x.size) { Double.NaN }
        var known = false
        for (t in maxOf(from, size - 1 + lag) until x.size) {
            val last = t - lag
            if (!known || t % REFRESH == 0) {
                for (e in size - 1..last) product[e] = dot(t, e)
                known = true
            } else {
                for (e in last downTo size) product[e] = product[e - 1] - x[t - size] * x[e - size] + x[t] * x[e]
                product[size - 1] = dot(t, size - 1)
            }
            val s = scale[t]
            val m = mean[t] * size
            for (e in size - 1..last) like[e] = if (s == 0.0 || scale[e] == 0.0) Double.NaN else ((product[e] - m * mean[e]) * s * scale[e]).coerceIn(-1.0, 1.0)
            visit(t, like, last)
        }
    }

    private fun dot(a: Int, b: Int): Double {
        var sum = 0.0
        for (i in 0 until size) sum += x[a - i] * x[b - i]
        return sum
    }

    companion object {
        private const val REFRESH = 256

        /** The [count] best values of `like[from..to]` that lie at least [apart] bars from each other, best first. */
        fun best(like: DoubleArray, from: Int, to: Int, count: Int, apart: Int): List<Int> {
            val out = ArrayList<Int>(count)
            repeat(count) {
                var at = -1
                for (e in from..to) if (like[e] > (if (at < 0) Double.NEGATIVE_INFINITY else like[at]) && out.none { abs(it - e) < apart }) at = e
                if (at < 0) return out
                out += at
            }
            return out
        }

        /**
         * Dynamic time warping: the smallest sum of squared differences when one shape may run up to [band] bars faster
         * or slower than the other (Sakoe and Chiba, 1978). Stops early above [limit] and gives infinity then.
         */
        fun warped(a: DoubleArray, b: DoubleArray, band: Int, limit: Double = Double.POSITIVE_INFINITY): Double {
            require(a.size == b.size && band >= 0)
            var before = DoubleArray(b.size) { Double.POSITIVE_INFINITY }
            var row = DoubleArray(b.size)
            for (i in a.indices) {
                row.fill(Double.POSITIVE_INFINITY)
                var least = Double.POSITIVE_INFINITY
                for (j in maxOf(0, i - band)..minOf(b.size - 1, i + band)) {
                    val best = if (i == 0 && j == 0) 0.0 else minOf(before[j], if (j > 0) row[j - 1] else Double.POSITIVE_INFINITY, if (j > 0) before[j - 1] else Double.POSITIVE_INFINITY)
                    row[j] = best + (a[i] - b[j]) * (a[i] - b[j])
                    least = minOf(least, row[j])
                }
                if (least > limit) return Double.POSITIVE_INFINITY
                before = row.also { row = before }
            }
            return before[b.size - 1]
        }
    }
}
