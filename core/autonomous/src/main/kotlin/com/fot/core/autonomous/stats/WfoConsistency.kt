package com.fot.core.autonomous.stats

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

/** In-sample and out-of-sample return of one walk-forward fold, both annualised the same way. */
@Serializable
data class FoldReturn(val inSampleReturn: Double, val outOfSampleReturn: Double)

@Serializable
data class WfoConsistencyResult(
    val folds: Int,
    val positiveOosShare: Double?,
    /** Walk-forward efficiency: mean OOS return ÷ mean IS return (Pardo 2008). */
    val walkForwardEfficiency: Double?,
    /** Standard deviation of OOS fold returns. */
    val foldDispersion: Double?,
    val verdict: StatVerdict,
)

/** Walk-forward consistency — Pardo, R. (2008), The Evaluation and Optimization of Trading Strategies, ch. 11. */
object WfoConsistency {
    const val METHOD = "WFO_CONSISTENCY"

    fun evaluate(folds: List<FoldReturn>, policy: StatPolicy = StatPolicy.DEFAULT): WfoConsistencyResult {
        val n = folds.size
        if (folds.any { !it.inSampleReturn.isFinite() || !it.outOfSampleReturn.isFinite() }) {
            return WfoConsistencyResult(n, null, null, null, StatVerdict.inconclusive(METHOD, policy, n, "Fold returns contain NaN or infinite values."))
        }
        val oos = folds.map { it.outOfSampleReturn }.toDoubleArray()
        val positive = if (n == 0) null else oos.count { it > 0.0 }.toDouble() / n
        val meanIs = folds.map { it.inSampleReturn }.average()
        val efficiency = if (n == 0 || meanIs <= 0.0) null else oos.average() / meanIs
        val dispersion = if (n >= 2) sqrt(StatMath.variance(oos)) else null
        val verdict = when {
            n < policy.minFolds -> StatVerdict.inconclusive(METHOD, policy, n, "Fewer than ${policy.minFolds} folds.", positive)
            efficiency == null -> StatVerdict.inconclusive(METHOD, policy, n, "In-sample return is not positive; efficiency is undefined.", positive)
            (positive ?: 0.0) >= policy.minPositiveFoldShare && efficiency >= policy.minWalkForwardEfficiency ->
                StatVerdict(METHOD, StatOutcome.PASS, efficiency, policy.version, n, "Positive OOS share ${fmt(positive)} and efficiency ${fmt(efficiency)} meet policy.")
            else -> StatVerdict(METHOD, StatOutcome.FAIL, efficiency, policy.version, n, "Positive OOS share ${fmt(positive)} or efficiency ${fmt(efficiency)} below policy (${policy.minPositiveFoldShare}, ${policy.minWalkForwardEfficiency}).")
        }
        return WfoConsistencyResult(n, positive, efficiency, dispersion, verdict)
    }

    private fun fmt(v: Double?) = v?.let { String.format(java.util.Locale.ROOT, "%.3f", it) } ?: "—"
}
