package com.fot.core.autonomous.stats

import java.util.Locale
import kotlin.math.sqrt

/**
 * What a test could see at all. A rule that is not accepted is not refuted as long as an edge that is worth having still fits
 * its trades. All values are net results of a trade in units of the first risk (R). Nothing is accepted or rejected faster
 * because of them: they only say which of the two a "no" is.
 */
class TestSight private constructor(
    val trades: Int,
    val meanR: Double,
    /** The smallest true edge that this many trades show in [POWER] of all cases, after the correction for the number of tries. */
    val smallestR: Double,
    /** The largest true edge that still fits the result, with [SURE] certainty. */
    val possibleR: Double,
) {
    /** True when an edge worth having is still possible, so a "no" only says that the test could not tell. */
    val open: Boolean get() = possibleR >= WORTH_R

    fun text(): String = "With $trades trades this test sees an edge from about ${signed(smallestR)} R a trade on. " +
        if (open) "Up to ${signed(possibleR)} R is still possible, so it cannot tell." else "More than ${signed(possibleR)} R is not likely any more, so there is nothing worth having."

    private fun signed(x: Double) = String.format(Locale.ROOT, "%+.2f", x).let { if (it == "-0.00") "+0.00" else it }

    companion object {
        /** Names under which a run records the two values. */
        const val SMALLEST = "SMALLEST_EDGE"
        const val POSSIBLE = "POSSIBLE_EDGE"
        /** An edge below this is not worth having: a small change of the costs takes it away. */
        const val WORTH_R = 0.1
        const val POWER = 0.8
        const val SURE = 0.95

        /**
         * [r] holds the net results of the trades that count, and [tries] all rules that the correction for luck counts. An entry
         * that earns no more than a random one adds nothing, so with [advantageR] and [spreadR] of
         * [com.fot.core.autonomous.execution.RandomEntryTest] the smaller of the two possible edges counts. Null for fewer trades
         * than a verdict needs.
         */
        fun of(r: DoubleArray, tries: Int, advantageR: Double? = null, spreadR: Double? = null, policy: StatPolicy = StatPolicy.DEFAULT): TestSight? {
            if (r.size < policy.minTrades || !StatMath.allFinite(r)) return null
            val error = sqrt(StatMath.variance(r) / r.size)
            if (!error.isFinite() || error <= 0.0) return null
            val mean = StatMath.mean(r)
            // The deflated Sharpe ratio asks for this many standard errors: the best of that many tries without any edge, and its own certainty.
            val luck = DeflatedSharpe.expectedMaxSharpe(tries.coerceAtLeast(1), 1.0)
            val smallest = (luck + StatMath.normalQuantile(policy.minDeflatedSharpe) + StatMath.normalQuantile(POWER)) * error
            val sure = StatMath.normalQuantile(SURE)
            val overChance = if (advantageR != null && spreadR != null) advantageR + sure * spreadR else Double.POSITIVE_INFINITY
            return TestSight(r.size, mean, smallest, minOf(mean + sure * error, overChance))
        }
    }
}
