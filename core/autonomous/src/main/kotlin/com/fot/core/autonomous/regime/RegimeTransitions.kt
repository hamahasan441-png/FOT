package com.fot.core.autonomous.regime

import com.fot.core.autonomous.execution.RegimePerformance
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.stats.StatPolicy
import kotlinx.serialization.Serializable
import java.util.Locale

/**
 * Empirical regime transition matrix for one dataset and one model version: `counts[from][to]` is
 * the number of consecutive bar pairs labelled `from` then `to` (self-transitions included). These
 * are historical frequencies on this dataset, never a forecast.
 */
@Serializable
data class RegimeTransitionMatrix(
    val regimeModel: String,
    val datasetId: String?,
    val labels: List<RegimeLabel>,
    val counts: List<List<Int>>,
    /** Bars labelled UNKNOWN (warm-up or indicator failure), counted and reported. */
    val unknownBars: Int,
    val bars: Int,
    val semantics: String = SEMANTICS,
) {
    fun count(from: RegimeLabel, to: RegimeLabel): Int = counts[labels.indexOf(from)][labels.indexOf(to)]

    fun rowTotal(from: RegimeLabel): Int = counts[labels.indexOf(from)].sum()

    /** Empirical frequency of `from → to` among bars that left `from`; null when `from` never occurs. */
    fun frequency(from: RegimeLabel, to: RegimeLabel): Double? {
        val total = rowTotal(from)
        return if (total == 0) null else count(from, to).toDouble() / total
    }

    /** Transitions that change the label, both sides known (the regime changes the evaluation uses). */
    val regimeChanges: Int
        get() = labels.indices.sumOf { i -> labels.indices.sumOf { j -> if (i != j && labels[i] != RegimeLabel.UNKNOWN && labels[j] != RegimeLabel.UNKNOWN) counts[i][j] else 0 } }

    /** Labels that never occur on this dataset (shown as such, not as zero-frequency rows). */
    val absentLabels: List<RegimeLabel> get() = labels.filter { l -> rowTotal(l) == 0 && labels.none { counts[labels.indexOf(it)][labels.indexOf(l)] > 0 } }

    companion object {
        const val SEMANTICS = "Historical transition frequencies on this dataset and model version; not a forecast."
    }
}

/** Where a trade was entered relative to the latest regime change. */
@Serializable
enum class RegimePhase { TRANSITIONAL, STABLE, UNKNOWN_REGIME }

/**
 * Metrics for one bucket. When `n < minimum` every metric is null and [display] reads
 * "Insufficient sample (n = 4, minimum 30)": an under-sampled bucket never shows a metric.
 */
@Serializable
data class RegimeBucketMetrics(
    val bucket: String,
    val n: Int,
    val minimum: Int,
    val winRatePct: Double?,
    val avgR: Double?,
    val netPnl: Double?,
) {
    val sufficient: Boolean get() = n >= minimum

    val display: String
        get() = if (!sufficient) RegimeSampleRule.insufficient(n, minimum)
        else "n = $n · win rate ${fmt(winRatePct)}% · avg R ${fmt(avgR, 3)} · net ${fmt(netPnl)}"

    private fun fmt(v: Double?, d: Int = 2): String = v?.let { String.format(Locale.US, "%.${d}f", it) } ?: "—"
}

/** Trades split by whether they were entered within [windowBars] bars after a regime change. */
@Serializable
data class TransitionConditionedEvaluation(
    val regimeModel: String,
    val windowBars: Int,
    val transitional: RegimeBucketMetrics,
    val stable: RegimeBucketMetrics,
    val unknownRegime: RegimeBucketMetrics,
    val policyVersion: String,
    val semantics: String = "Trades entered within N bars after a regime change versus in a stable regime; historical, not a forecast.",
)

/** The R02 minimum-sample rule applied to regime buckets (`StatPolicy.minTrades`). */
object RegimeSampleRule {
    fun insufficient(n: Int, minimum: Int): String = "Insufficient sample (n = $n, minimum $minimum)"

    fun bucket(name: String, pnl: List<Double>, r: List<Double>, policy: StatPolicy = StatPolicy.DEFAULT): RegimeBucketMetrics {
        val n = pnl.size
        val ok = n >= policy.minTrades
        return RegimeBucketMetrics(
            bucket = name,
            n = n,
            minimum = policy.minTrades,
            winRatePct = if (ok) pnl.count { it > 0.0 }.toDouble() / n * 100.0 else null,
            avgR = if (ok) r.average() else null,
            netPnl = if (ok) pnl.sum() else null,
        )
    }

    /** A regime-performance row as text: metrics only when the bucket meets the minimum. */
    fun summary(rp: RegimePerformance, policy: StatPolicy = StatPolicy.DEFAULT): String =
        if (rp.tradeCount < policy.minTrades) insufficient(rp.tradeCount, policy.minTrades)
        else String.format(
            Locale.US, "trades %d · net %.2f · win rate %s · avg R %s · total R %.2f",
            rp.tradeCount, rp.netPnl, rp.winRatePct?.let { String.format(Locale.US, "%.2f%%", it) } ?: "—",
            rp.avgR?.let { String.format(Locale.US, "%.3f", it) } ?: "—", rp.totalR,
        )
}

object RegimeTransitions {
    /** Transition matrix over per-bar [labels] (one label per bar, in order). */
    fun matrix(labels: List<RegimeLabel>, regimeModel: String, datasetId: String? = null): RegimeTransitionMatrix {
        val vocab = RegimeLabel.entries
        val counts = Array(vocab.size) { IntArray(vocab.size) }
        for (i in 1 until labels.size) counts[labels[i - 1].ordinal][labels[i].ordinal]++
        return RegimeTransitionMatrix(
            regimeModel = regimeModel,
            datasetId = datasetId,
            labels = vocab,
            counts = counts.map { it.toList() },
            unknownBars = labels.count { it == RegimeLabel.UNKNOWN },
            bars = labels.size,
        )
    }

    /** Indices where the label differs from the previous bar's and both are known. */
    fun changePoints(labels: List<RegimeLabel>): List<Int> =
        (1 until labels.size).filter { i ->
            labels[i] != labels[i - 1] && labels[i] != RegimeLabel.UNKNOWN && labels[i - 1] != RegimeLabel.UNKNOWN
        }

    /**
     * Phase of each bar: TRANSITIONAL when the latest change point `c` satisfies `0 <= i - c <= windowBars`,
     * UNKNOWN_REGIME when the bar's own label is UNKNOWN, STABLE otherwise. Causal (looks back only).
     */
    fun phases(labels: List<RegimeLabel>, windowBars: Int): List<RegimePhase> {
        require(windowBars >= 0) { "windowBars must be >= 0" }
        val changes = changePoints(labels).toHashSet()
        var lastChange = Int.MIN_VALUE / 2
        return labels.indices.map { i ->
            if (i in changes) lastChange = i
            when {
                labels[i] == RegimeLabel.UNKNOWN -> RegimePhase.UNKNOWN_REGIME
                i - lastChange <= windowBars -> RegimePhase.TRANSITIONAL
                else -> RegimePhase.STABLE
            }
        }
    }

    /** Transition-conditioned metrics for [trades] with the minimum-sample rule. The phase is the one at the close of the signal bar. */
    fun evaluate(
        trades: List<SimulatedTrade>,
        labels: List<RegimeLabel>,
        regimeModel: String,
        windowBars: Int = DEFAULT_WINDOW_BARS,
        policy: StatPolicy = StatPolicy.DEFAULT,
    ): TransitionConditionedEvaluation {
        val phases = phases(labels, windowBars)
        val grouped = trades.groupBy { phases.getOrNull(it.entrySignalIndex) ?: RegimePhase.UNKNOWN_REGIME }
        fun b(phase: RegimePhase): RegimeBucketMetrics {
            val list = grouped[phase].orEmpty()
            return RegimeSampleRule.bucket(phase.name, list.map { it.netPnl }, list.map { it.rMultiple }, policy)
        }
        return TransitionConditionedEvaluation(
            regimeModel = regimeModel,
            windowBars = windowBars,
            transitional = b(RegimePhase.TRANSITIONAL),
            stable = b(RegimePhase.STABLE),
            unknownRegime = b(RegimePhase.UNKNOWN_REGIME),
            policyVersion = policy.version,
        )
    }

    /** Default window: trades entered within 5 bars of a change count as transitional (PROVISIONAL). */
    const val DEFAULT_WINDOW_BARS = 5
}
