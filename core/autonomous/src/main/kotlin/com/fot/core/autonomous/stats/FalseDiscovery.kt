package com.fot.core.autonomous.stats

/**
 * Corrects tests that were all made at once (Benjamini and Hochberg 1995). Of everything that is called a finding at a
 * limit of 5 %, about 5 % are expected to be luck. It holds for independent tests and for tests that tend to agree.
 * [ErrorBudget] does the same for tests that come one after the other, without an end.
 */
object FalseDiscovery {
    const val LIMIT = 0.05

    /** For each chance in [p] the smallest limit at which it would still be a finding. The order stays. */
    fun adjusted(p: List<Double>): List<Double> {
        require(p.all { it in 0.0..1.0 }) { "A chance lies between 0 and 1." }
        val order = p.indices.sortedByDescending { p[it] }
        val out = DoubleArray(p.size)
        var least = 1.0
        order.forEachIndexed { k, i ->
            least = minOf(least, p[i] * p.size / (p.size - k))
            out[i] = least
        }
        return out.toList()
    }
}
