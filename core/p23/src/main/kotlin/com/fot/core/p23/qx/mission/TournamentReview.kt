package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.stats.MultipleTesting
import com.fot.core.autonomous.stats.StatMath
import com.fot.core.p23.omega.dna.DnaBench
import com.fot.core.p23.omega.dna.DnaTrial
import java.util.Locale
import kotlin.math.sqrt

/** Decisions use development bars only. Approximate p-values are a screen, never a final verdict. */
object TournamentReview {
    const val VERSION = "tournament-review-2"
    const val POLICY = "Overall order uses approximate one-sided Holm p across all trials, then robust score. " +
        "A p above 0.05 is exploratory. Skip correlated returns (≥ 0.90) and defer exploratory rules with repeated recent rejections."
    private const val SIMILAR = 0.90

    /** Both splits must support the effect. Use the less favourable of the original and trimmed statistics.
     * Unavailable, sparse and failed rows remain in the family with p = 1. */
    internal fun adjust(rows: List<StrategyTournament.Row>): Map<Int, Double> {
        val raw = DoubleArray(rows.size) { i ->
            val r = rows[i]
            val t = minOf(r.first?.t ?: 0.0, r.later?.t ?: 0.0, r.strength)
            if (r.reason != null || !t.isFinite() || t <= 0) 1.0 else StatMath.normalCdf(-t)
        }
        val adjusted = MultipleTesting.holm(raw)
        return rows.indices.associate { rows[it].trial.number to adjusted[it] }
    }

    /** Ten time-aligned block sums, including quiet blocks. A flat path has no defined correlation. */
    internal fun correlation(a: DnaTrial, b: DnaTrial): Double? {
        fun path(t: DnaTrial) = listOfNotNull(t.score, t.later).flatMap { it.blocks }
        val x = path(a)
        val y = path(b)
        if (x.size != 2 * DnaBench.BLOCKS || y.size != x.size) return null
        val mx = x.average()
        val my = y.average()
        var xx = 0.0
        var yy = 0.0
        var xy = 0.0
        for (i in x.indices) {
            val u = x[i] - mx
            val v = y[i] - my
            xx += u * u
            yy += v * v
            xy += u * v
        }
        return (xy / sqrt(xx * yy)).takeIf { it.isFinite() }?.coerceIn(-1.0, 1.0)
    }

    class Selection(val chosen: List<DnaTrial>, val skipped: Map<Int, String>)

    fun select(table: StrategyTournament.Table, slots: Int, memory: TournamentMemory? = null): Selection {
        val chosen = mutableListOf<DnaTrial>()
        val skipped = mutableMapOf<Int, String>()
        for (row in table.ranked) {
            if (chosen.size >= slots) break
            val prior = memory?.views?.get(StrategyTournament.OVERALL)?.get(row.trial.number)
            if (prior != null && prior.rejections >= 2 && prior.rejectionWeight > 1.0 &&
                (table.adjusted[row.trial.number] ?: 1.0) > 0.05) {
                skipped[row.trial.number] = "Deferred after repeated rejections · ${prior.text()}"
                continue
            }
            val twin = chosen.firstNotNullOfOrNull { previous ->
                correlation(previous, row.trial)?.takeIf { it >= SIMILAR }?.let {
                    String.format(Locale.ROOT, "Similar to #%d · correlation %.3f", previous.number, it)
                }
            }
            if (twin == null) chosen += row.trial else skipped[row.trial.number] = twin
        }
        return Selection(chosen, skipped)
    }

    /** Show the actual protocol verdicts. A missing grid or insufficient trades cannot become a pass. */
    fun checks(rule: MissionCandidate): String {
        if (rule.state != CandidateState.TESTED) return "${rule.origin} · ${rule.state.name}"
        fun outcome(key: String) = rule.checks.firstOrNull { it.name == key }?.outcome ?: "UNAVAILABLE"
        return "${rule.origin} · Monte Carlo ${outcome("BLOCK_BOOTSTRAP")} · parameter stability ${outcome("PARAMETER_STABILITY")} · costs ${outcome("COST_STRESS")}"
    }
}
