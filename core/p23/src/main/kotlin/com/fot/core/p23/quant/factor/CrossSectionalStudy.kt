package com.fot.core.p23.quant.factor

import com.fot.core.indicators.factor.Factor
import com.fot.core.indicators.factor.FactorEngine
import com.fot.core.indicators.factor.FactorField
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.autonomous.stats.StatMath
import kotlin.math.abs
import kotlin.math.sqrt

/** Mean rank correlation between a factor and later returns, over separate periods. */
data class RankIc(val periods: Int, val mean: Double, val tStat: Double) {
    /** Two-sided, normal approximation. */
    val pValue: Double get() = 2 * (1 - StatMath.normalCdf(abs(tStat)))
}

data class FactorScore(
    val id: String,
    /** The part of the data that the ranking uses. */
    val selection: RankIc,
    /** The later part, which the ranking does not see. */
    val check: RankIc,
    /** Selection p-value multiplied by the number of different signals tried (Bonferroni). */
    val adjustedP: Double,
) {
    /** Passed the adjusted test, and the later part agrees in direction at 5% one-sided. */
    val holds: Boolean get() = adjustedP < 0.05 && check.mean * selection.mean > 0 && check.pValue < 0.10
}

/**
 * [scores] is ordered by the strength of the selection part. [tried] holds the signal fingerprint of
 * every formula that ran. [skipped] counts factors without a result.
 */
data class FactorScreen(val scores: List<FactorScore>, val tried: List<String>, val skipped: Int, val cancelled: Boolean) {
    val signalsTried: Int get() = tried.size
}

/**
 * Orders the instruments of a panel by a factor and compares that order with their next returns.
 * The factor is known at the close of a bar. The return runs from the next open to the open
 * [HORIZON] bars later, and the periods do not overlap. No costs are deducted.
 */
object CrossSectionalStudy {
    const val HORIZON = 3
    const val MIN_PERIODS = 30
    private const val SELECTION_SHARE = 0.7

    /** Rank correlation of every period in time order; NaN where fewer than five instruments have values. */
    fun periodIcs(values: List<DoubleArray>, panel: FactorPanel): DoubleArray {
        val open = panel.column(FactorField.OPEN)
        val out = ArrayList<Double>()
        var t = 0
        while (t + 1 + HORIZON < panel.size) {
            val x = ArrayList<Double>()
            val y = ArrayList<Double>()
            for (r in values.indices) {
                val change = open[r][t + 1 + HORIZON] / open[r][t + 1] - 1.0
                if (values[r][t].isFinite() && change.isFinite()) { x += values[r][t]; y += change }
            }
            out += (if (x.size < FactorLibrary.MIN_PANEL) null else RankCorrelation.of(x.toDoubleArray(), y.toDoubleArray())) ?: Double.NaN
            t += HORIZON
        }
        return out.toDoubleArray()
    }

    fun summarize(ics: List<Double>): RankIc? {
        val x = ics.filter { it.isFinite() }
        if (x.size < MIN_PERIODS) return null
        val mean = x.average()
        val sd = sqrt(x.sumOf { (it - mean) * (it - mean) } / (x.size - 1))
        return if (sd == 0.0) null else RankIc(x.size, mean, mean / (sd / sqrt(x.size.toDouble())))
    }

    /** Tests every factor the data allows. Formulas that give the same order count and run once. */
    fun screen(
        market: FactorMarket.Ready,
        factors: List<Factor> = FactorLibrary.all(),
        cancelled: () -> Boolean = { false },
        progress: (Int, Int) -> Unit = { _, _ -> },
    ): FactorScreen {
        val usable = factors.filter { market.blockReason(it) == null }
        val signals = usable.distinctBy { it.expression.signalFingerprint }
        val found = ArrayList<Triple<String, RankIc, RankIc>>()
        for ((n, factor) in signals.withIndex()) {
            if (cancelled()) return FactorScreen(emptyList(), signals.take(n).map { it.expression.signalFingerprint }, factors.size - n, true)
            progress(n, signals.size)
            val ics = periodIcs(FactorEngine.evaluate(factor.expression, market.panel), market.panel).toList()
            val cut = (ics.size * SELECTION_SHARE).toInt()
            val selection = summarize(ics.take(cut)) ?: continue
            val check = summarize(ics.drop(cut)) ?: continue
            found += Triple(factor.id, selection, check)
        }
        // Every signal that ran counts as a try, including those without a result.
        val scores = found.map { (id, s, c) -> FactorScore(id, s, c, minOf(1.0, s.pValue * signals.size)) }
            .sortedByDescending { abs(it.selection.tStat) }
        return FactorScreen(scores, signals.map { it.expression.signalFingerprint }, factors.size - scores.size, false)
    }
}
