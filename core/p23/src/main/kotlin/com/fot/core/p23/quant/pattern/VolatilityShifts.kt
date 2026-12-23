package com.fot.core.p23.quant.pattern

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * The size of the moves changed at bar [at], which the bars up to [knownAt] showed for the first time.
 * [ratio] is the new typical size divided by the old one. Between [at] and [knownAt] nobody could know it.
 */
class VolatilityShift(val at: Int, val knownAt: Int, val ratio: Double)

/**
 * Finds bars at which the typical size of the moves changed for longer. The logarithm of the absolute returns is cut
 * into parts with their own mean at the smallest squared error plus a price for every cut: the exact search of Jackson
 * et al. (2005), which PELT only makes faster. Its forward pass already holds the best cuts of every shorter history,
 * so the bar at which a cut became known costs nothing more.
 */
internal object VolatilityShifts {
    const val MIN_PART = 24

    fun find(closes: DoubleArray, minPart: Int = MIN_PART): List<VolatilityShift> {
        val n = closes.size - 1
        require(minPart >= 5)
        if (n < 4 * minPart) return emptyList()
        val size = DoubleArray(n) { abs(ln(closes[it + 1] / closes[it])) }
        // A return of zero would count as an endless jump down. The offset uses the first part only, so it is known early.
        val small = size.copyOf(4 * minPart).also { it.sort() }.let { it[it.size / 2] } * 0.1
        if (small <= 0.0) return emptyList()
        val y = DoubleArray(n) { ln(size[it] + small) }
        val sum = DoubleArray(n + 1)
        val square = DoubleArray(n + 1)
        for (i in 0 until n) { sum[i + 1] = sum[i] + y[i]; square[i + 1] = square[i] + y[i] * y[i] }
        // Neighbours differ by noise only, so their differences measure it without the shifts.
        var noise = 0.0
        fun cost(a: Int, b: Int) = square[b] - square[a] - (sum[b] - sum[a]).let { it * it / (b - a) }
        val best = DoubleArray(n + 1) { Double.POSITIVE_INFINITY }
        val cut = IntArray(n + 1)
        best[0] = 0.0
        val open = ArrayList<Int>()
        // For every length of the history: where its last part starts.
        for (t in 1..n) {
            if (t > 1) noise += (y[t - 1] - y[t - 2]).let { it * it } / 2
            if (t < minPart) continue
            // Candidates that could not be the start of a part yet join when the part is long enough.
            val join = t - minPart
            if (join == 0 || join >= minPart) open += join
            val price = PRICE * (noise / (t - 1)) * ln(t.toDouble())
            var least = Double.POSITIVE_INFINITY
            for (s in open) {
                val c = best[s] + cost(s, t) + (if (s == 0) 0.0 else price)
                if (c < least) { least = c; cut[t] = s }
            }
            best[t] = least
        }
        val cuts = ArrayList<Int>()
        var t = n
        while (t > 0) { cuts += t; t = cut[t] }
        cuts += 0
        cuts.reverse()
        return (1 until cuts.size - 1).map { i ->
            val at = cuts[i]
            // The first history from which on every longer one has a cut near this one.
            var known = n
            while (known > 4 * minPart && near(cut, known - 1, at, minPart)) known--
            // Return number i runs from bar i to bar i + 1, and a history of k returns ends at bar k.
            VolatilityShift(at + 1, known, exp(mean(sum, at, cuts[i + 1]) - mean(sum, cuts[i - 1], at)))
        }
    }

    private fun mean(sum: DoubleArray, a: Int, b: Int) = (sum[b] - sum[a]) / (b - a)

    private fun near(cut: IntArray, length: Int, at: Int, minPart: Int): Boolean {
        var t = length
        while (t > 0) { if (abs(cut[t] - at) <= minPart / 2 && cut[t] > 0) return true; t = cut[t]; if (t < at - minPart) return false }
        return false
    }

    /** Price of a cut in units of the noise and the logarithm of the length. */
    private const val PRICE = 4.0
}
