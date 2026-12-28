package com.fot.core.p23.qx.researcher

import com.fot.core.indicators.factor.FactorEngine
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.indicators.factor.FormulaIndicator
import com.fot.core.p23.agent.hasTradedVolume
import com.fot.core.p23.omega.engine.EngineInput
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.qx.mission.QuestionKind
import java.util.Locale

/** Descriptive only. Overlapping measurements never contribute extra votes to WorldModel. */
internal object SchoolReadings {
    private val scores by lazy {
        SchoolLibrary.factors.values.associateWith {
            FactorExpression.parse(FormulaIndicator.scoreText(it.expression!!.text, it.trigger.values.first().toInt()))
        }
    }

    /** Same threshold crossing as FORMULA_EXTREME, before any optional state, costs or risk limits. */
    fun snapshot(input: EngineInput, check: () -> Unit = {}): String {
        if (input.bars.isEmpty()) return "No finished bars."
        val bars = input.bars.takeLast(scores.values.maxOf { it.lookback } + 2)
        val panel = FactorPanel.of(input.series.symbol, bars, input.series.hasTradedVolume)
        val events = mutableListOf<String>()
        val missing = linkedSetOf<String>()
        var known = 0
        for ((study, score) in scores) {
            check()
            val need = score.missing(panel.fields)
            if (need != null) { missing.add(need); continue }
            if (bars.size < score.lookback + 2) continue
            val values = FactorEngine.evaluate(score, panel).single()
            val prev = values[values.lastIndex - 1]
            val now = values.last()
            if (!now.isFinite() || !prev.isFinite()) continue
            known++
            val threshold = study.trigger.values.last()
            if (prev <= threshold && now > threshold || prev >= -threshold && now < -threshold)
                events.add("${study.factorId} ${String.format(Locale.ROOT, "%+.2f", now)}")
        }
        val absent = if (missing.isEmpty()) "" else " Missing: ${missing.joinToString()}."
        return "$known/${scores.size} scores defined on both closes. Crossings: ${events.joinToString(limit = 8).ifEmpty { "none" }}.$absent Overlapping research proxies only. No vote or trade."
    }

    /** Only compare the exact prescribed pair on the same development sample. Exclude every retry. */
    fun controls(mission: ResearchMission): List<String> {
        val question = mission.question ?: return emptyList()
        if (question.kind != QuestionKind.SCHOOL) return emptyList()
        val tested = mission.candidates.filter { it.refines == null && it.state == CandidateState.TESTED }
            .associateBy { it.draft.recipe.configurationKey() }
        return question.rules.groupBy { it.recipe.dna?.sides }.mapNotNull { (side, rules) ->
            if (side == null) return@mapNotNull null
            val plain = rules.singleOrNull { it.recipe.dna!!.states.isEmpty() }
            val variant = rules.singleOrNull { it.recipe.dna!!.states.size == 1 }
            val base = plain?.let { tested[it.recipe.configurationKey()] }
            val filtered = variant?.let { tested[it.recipe.configurationKey()] }
            val label = "${side.label} · ${variant?.recipe?.dna?.states?.single()?.kind?.label ?: "filter unavailable"}"
            val before = base?.netReturnPct
            val after = filtered?.netReturnPct
            if (before == null || after == null || !before.isFinite() || !after.isFinite() || base.trades == 0 || filtered.trades == 0)
                "$label — no matched comparison with trades."
            else "$label — ${base.trades} to ${filtered.trades} test-window trades. Change in development net return: " +
                String.format(Locale.ROOT, "%+.3f percentage points. Descriptive only.", after - before)
        }
    }
}
