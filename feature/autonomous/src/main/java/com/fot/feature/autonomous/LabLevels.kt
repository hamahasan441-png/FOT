package com.fot.feature.autonomous

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.qx.chat.ChatLanguage
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.qx.mission.levels.LevelReport
import com.fot.core.p23.qx.mission.levels.LevelRun
import com.fot.core.p23.qx.mission.levels.LevelVerdict
import com.fot.core.p23.qx.mission.levels.MeanInterval
import java.util.Locale

internal fun ResearchMission.words(en: String, ku: String) =
    if (ChatLanguage.of(mandate?.form?.originalGoal?.ifBlank { null } ?: goal.text) == ChatLanguage.KURDISH) ku else en

internal fun amount(x: Double?) = x?.let { String.format(Locale.ROOT, "%.4f", it) } ?: "—"

private fun interval(x: MeanInterval): String =
    "${amount(x.mean)} R/day · 95% [${amount(x.lower)}, ${amount(x.upper)}] · ${x.days} days ${x.reason}".trim()

@Composable
internal fun LevelNote(text: String) = FotText(text, color = FotTheme.tokens.colors.textSecondary, style = FotTheme.tokens.type.caption)

/** Signed net R is independent of percentage equity. Always keep zero on the scale. */
@Composable
internal fun RiskCurve(curve: List<Double>) {
    if (curve.isEmpty()) return
    val t = FotTheme.tokens
    val low = minOf(0.0, curve.min())
    val high = maxOf(0.0, curve.max())
    val range = high - low
    val summary = "Cumulative net R · minimum ${amount(low)}, maximum ${amount(high)}, last ${amount(curve.last())}"
    Canvas(Modifier.fillMaxWidth().height(t.space.touchTarget * 1.6f)
        .semantics { contentDescription = summary }.testTag("level_equity")) {
        fun y(r: Double) = if (range == 0.0) center.y else size.height * (0.95f - 0.9f * ((r - low) / range).toFloat())
        fun at(i: Int) = Offset(size.width * i / curve.lastIndex.coerceAtLeast(1), y(curve[i]))
        drawLine(t.colors.borderControl, Offset(0f, y(0.0)), Offset(size.width, y(0.0)), 1.5f)
        for (i in 1 until curve.size) {
            drawLine(if (curve[i] >= 0.0) t.colors.positive else t.colors.negative, at(i - 1), at(i), 2f)
        }
    }
}

@Composable
internal fun LevelOutcomePanel(m: ResearchMission, choose: (LabSection) -> Unit) {
    val t = FotTheme.tokens
    val run = m.levelRun ?: return
    FotText(LevelReport.conclusion(m), style = t.type.body, modifier = Modifier.testTag("lab_result"))
    if (run.plan.synthetic) LevelNote(m.words("Synthetic data · engineering checks only", "داتای دەستکرد · تەنها بۆ تاقیکردنەوەی کۆد"))
    val v = run.validation
    if (v != null) {
        FotKeyValueRow(m.words("Outer windows", "پەنجەرەکانی تاقیکردنەوە"), "${run.receipts.size} · ${v.positiveWindows} positive")
        FotKeyValueRow(m.words("After costs", "دوای خەرجی"), "${v.selected.metrics.trades} trades · ${amount(v.selected.metrics.totalR)} R")
        LevelNote(interval(v.outer))
        RiskCurve(v.selected.metrics.equity)
        if (!v.passed) LevelNote(m.words("No confirmed advantage. No activation.", "هیچ سوودێک پشتڕاست نەکراوەتەوە. هیچ یاسایەک چالاک نەکرا."))
    }
    FotKeyValueRow(m.words("Final reserve", "بەشی پارێزراو"), m.holdout?.outcome?.label ?: m.words("Sealed", "داخراو"))
    QuantActionRow {
        FotButton(m.words("Compare & replay", "بەراورد و دووبارەبینینەوە"), { choose(LabSection.COMPARE) },
            size = FotButtonSize.SMALL, testTag = "lab_compare_results")
        FotButton(m.words("Evidence", "بەڵگە"), { choose(LabSection.EVIDENCE) },
            size = FotButtonSize.SMALL, variant = FotButtonVariant.SECONDARY, testTag = "lab_levels_evidence")
        FotButton(m.words("Lessons", "وانەکان"), { choose(LabSection.LEARNING) },
            size = FotButtonSize.SMALL, variant = FotButtonVariant.SECONDARY, testTag = "lab_lessons")
    }
}

@Composable
internal fun LevelWindows(m: ResearchMission, run: LevelRun, replay: ((String) -> Unit)? = null) {
    val t = FotTheme.tokens
    val schedule = run.plan.schedule
    FotText(m.words("Rolling evaluation · UTC", "تاقیکردنەوەی خولەکی · ${levelLtr("UTC")}"), style = t.type.label,
        modifier = Modifier.testTag("lab_level_windows"))
    schedule.folds.forEachIndexed { index, window ->
        val choice = run.choices.getOrNull(index)
        val receipt = run.receipts.getOrNull(index)
        val label = choice?.rule?.title ?: "No frozen choice yet"
        Column(Modifier.fillMaxWidth().testTag("lab_level_window_$index"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
            FotText("${index + 1} · $label", style = t.type.label)
            LevelNote("Fit ${window.fit.dates} · ${window.checks.size} inner checks · test ${window.test.dates}")
            if (choice != null) LevelNote("Frozen ${choice.seal.take(16)}")
            if (receipt != null) {
                LevelNote("${receipt.events} approaches · ${receipt.trades} trades · ${amount(receipt.netR)} R" +
                    if (receipt.incomplete) " · incomplete" else "")
                receipt.equation?.let { eq -> LevelNote("P(bounce) · Brier ${amount(eq.brier)} vs frequency ${amount(eq.frequencyBrier)} · n=${eq.n}") }
                if (replay != null) FotButton(m.words("Replay window ${index + 1}", "دووبارەبینینەوەی پەنجەرەی ${index + 1}"),
                    { replay("level/$index") }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "level_replay_$index")
            }
        }
    }
    LevelNote("Final reserve · ${schedule.reserve.dates} · ${m.holdout?.outcome?.label ?: "closed"}")
}

@Composable
internal fun LevelStrategies(m: ResearchMission, run: LevelRun) {
    val t = FotTheme.tokens
    FotText(m.words("Frozen before each outer test", "پێش هەر تاقیکردنەوەیەک جێگیر کراوە"),
        style = t.type.label, modifier = Modifier.testTag("lab_level_choices"))
    LevelNote("${run.plan.version} · ${run.plan.hash.take(16)} · ${run.plan.request.prices.label}")
    run.plan.rules.forEach { rule -> LevelNote(rule.hypothesis) }
    if (run.choices.isEmpty()) return
    var index by rememberSaveable(m.id) { mutableIntStateOf(0) }
    QuantActionRow {
        run.choices.forEachIndexed { i, _ -> FotButton("${i + 1}", { index = i }, size = FotButtonSize.COMPACT,
            variant = if (index == i) FotButtonVariant.PRIMARY else FotButtonVariant.SECONDARY, testTag = "level_choice_$i") }
    }
    val choice = run.choices.getOrNull(index) ?: return
    val card = choice.card
    FotText(choice.rule.title, style = t.type.label)
    LevelNote("${card.version} · ${card.rows} samples · ${card.calibrationRows} for calibration · ${if (card.calibrated) "calibrated" else "frequency fallback"}")
    LevelNote("${card.training.dates} · ${card.features}")
    choice.trials.groupBy { it.rule }.forEach { (rule, trials) ->
        FotKeyValueRow(rule.title, "${trials.size} checks · ${amount(trials.sumOf { it.netR })} R", mono = false)
        choice.reasons[rule.name]?.let { LevelNote(it) }
    }
    choice.equation?.let { eq ->
        FotText("P(bounce) · ${eq.version}", style = t.type.label)
        LevelNote("${eq.trials.size} trials · ${eq.complexity} nodes · validation Brier ${amount(eq.selectedError)} vs ${amount(eq.simpleError)}. ${eq.reason}")
        eq.terms.forEach { term -> LevelNote("${amount(term.weight)} × standardized ${term.expression} · ${term.lookback} bars") }
    }
}

@Composable
internal fun LevelCompare(m: ResearchMission, run: LevelRun, replay: ((String) -> Unit)?) {
    val t = FotTheme.tokens
    val v = run.validation
    if (v != null) {
        FotText(m.words("Outer tests after costs", "ئەنجامی تاقیکردنەوە دوای خەرجی"), style = t.type.label, modifier = Modifier.testTag("lab_level_compare"))
        LevelNote("Matched UTC days including zero trades. Paired difference vs RECLAIM. A dash means unavailable.")
        val metrics = v.selected.metrics
        RiskCurve(metrics.equity)
        FotKeyValueRow("Maximum drawdown", "${amount(metrics.drawdownR)} R · ${metrics.drawdownDays} days")
        v.comparisons.forEach { c ->
            val x = c.metrics
            FotText("${c.strategy} · ${x.trades} trades · ${amount(x.totalR)} R", style = t.type.label)
            LevelNote("Mean ${amount(x.perTradeR)} R/trade · profit factor ${amount(x.profitFactor)} · hit rate ${amount(x.hitRate)}")
            LevelNote("${c.missedWinners} missed winners · ${c.avoidedLosses} avoided losses · ${interval(c.pairedVsBaseline)}")
        }
        v.stress.forEach { (k, r) -> FotKeyValueRow(k, "${amount(r)} R", mono = false) }
    }
    LevelWindows(m, run, replay)
}

@Composable
internal fun LevelFindings(m: ResearchMission, v: LevelVerdict?, rejected: Boolean) {
    if (v == null) {
        LevelNote(m.message.ifBlank { "Waiting for all outer windows." })
        return
    }
    if (rejected) {
        v.failures.forEach { LevelNote(it) }
        v.rejected.forEach { LevelNote(it) }
        v.comparisons.forEach { c ->
            if (c.rejected.isNotEmpty()) {
                FotText(c.strategy, style = FotTheme.tokens.type.label)
                c.rejected.forEach { (reason, count) -> FotKeyValueRow(reason, count.toString(), mono = false) }
            }
        }
        if (v.failures.isEmpty() && v.rejected.isEmpty()) LevelNote("No rejected development branches recorded.")
    } else {
        FotText(LevelReport.conclusion(m), style = FotTheme.tokens.type.body)
        LevelNote(m.words("Forecast before first touch · separate from trades", "پێشبینی پێش یەکەم بەرکەوتن · جیا لە مامەڵەکان"))
        val f = v.forecast
        LevelNote("Brier ${amount(f.brier)} vs frequency ${amount(f.frequencyBrier)} · n=${f.count}")
        LevelNote("Given touch ${amount(f.touchBrier)} vs ${amount(f.touchFrequencyBrier)} · n=${f.touched}")
        LevelNote("Without context ${amount(f.withoutContextBrier)} · shuffled ${amount(f.shuffledBrier)}")
        f.outcomes.forEach { (key, n) -> FotKeyValueRow(key, n.toString()) }
        f.censored.forEach { (key, n) -> FotKeyValueRow("Censored · $key", n.toString(), mono = false) }
        m.levelRun?.let { run ->
            com.fot.core.p23.qx.mission.levels.LevelKnowledge.diagnose(run).forEach {
                FotText(it.issue, style = FotTheme.tokens.type.label)
                LevelNote(it.impact)
                LevelNote(m.words("Next study", "توێژینەوەی داهاتوو") + " · " + it.nextStudy)
            }
        }
        v.regimes.forEach { (key, x) -> LevelNote("$key · ${interval(x)}") }
        v.failures.forEach { LevelNote(it) }
        v.excluded.forEach { LevelNote(it) }
    }
}
