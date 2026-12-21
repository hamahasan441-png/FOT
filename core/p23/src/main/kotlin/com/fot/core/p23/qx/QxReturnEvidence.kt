package com.fot.core.p23.qx

import com.fot.core.model.Candle
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/** Fixed-size closed-bar diagnostics. All three views share one return sample. */
internal data class QxReturnEvidence(
    val sigma: Double, val mean: Double, val blockError: Double, val upCount: Int,
    val latest: Double, val median: Double, val mad: Double, val robustZ: Double?,
) {
    companion object {
        fun measure(closed: List<Candle>): QxReturnEvidence? {
            if (closed.size < 65) return null
            val prices = closed.takeLast(65).map { it.close }
            if (prices.any { !it.isFinite() || it <= 0.0 }) return null
            val returns = prices.zipWithNext { a, b -> ln(b) - ln(a) }
            val mean = returns.average()
            val blocks = returns.chunked(8).map { it.average() }
            val error = sqrt(blocks.sumOf { (it - mean) * (it - mean) } / (8 * 7))
            val variance = returns.drop(1).fold(returns.first() * returns.first()) { v, r ->
                0.94 * v + 0.06 * r * r
            }
            // The observation under test cannot shift its own reference distribution.
            val reference = returns.dropLast(1).sorted()
            val median = reference[31]
            val mad = reference.map { abs(it - median) }.sorted()[31]
            val z = if (mad > 0) (0.67448975 * (returns.last() - median) / mad).takeIf { it.isFinite() } else null
            return QxReturnEvidence(sqrt(variance), mean, error, returns.count { it > 0 },
                returns.last(), median, mad, z)
        }
    }
}
