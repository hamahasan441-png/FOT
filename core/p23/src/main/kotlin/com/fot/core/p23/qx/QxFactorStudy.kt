package com.fot.core.p23.qx

import com.fot.core.p23.quant.factor.RankCorrelation

/** Descriptive single-instrument rank correlation. Every score uses only the bars up to that
 * observation. Adjacent three-bar return intervals can share an endpoint, never a return.
 */
object QxFactorStudy {
    data class Result(val pairs: Int, val correlation: Double?, val detail: String)
    private const val HORIZON = 3
    private const val MIN_PAIRS = 20
    private const val MAX_PAIRS = 256

    fun evaluate(id: String, snapshot: QxSnapshotStudy): Result {
        snapshot.factorBlockReason(id)?.let { return Result(0, null, it) }
        val bars = snapshot.bars
        val scores = ArrayList<Double>()
        val returns = ArrayList<Double>()
        // Keep the stride aligned to the snapshot start as more bars become visible.
        val last = bars.lastIndex - HORIZON
        if (last >= 0) {
            val first = ((last / HORIZON - MAX_PAIRS + 1).coerceAtLeast(0)) * HORIZON
            for (i in first..last step HORIZON) {
                val score = snapshot.factorValue(id, i) ?: continue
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
        val correlation = RankCorrelation.of(scores.toDoubleArray(), returns.toDoubleArray())
            ?: return Result(scores.size, null, "The factor or forward returns have constant ranks.")
        return Result(scores.size, correlation,
            "Single-instrument development statistic, using up to 256 intervals in the visible snapshot. No costs, significance test or final holdout.")
    }
}
