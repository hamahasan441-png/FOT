package com.fot.feature.autonomous

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotMeter
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.quant.factor.FoundFormula
import com.fot.core.p23.quant.factor.RankIc
import com.fot.core.p23.quant.factor.TimingResult
import com.fot.core.p23.quant.factor.TimingStudy
import com.fot.core.p23.qx.QxFactorTest
import com.fot.core.p23.qx.QxFormulaDiscovery
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Looks for formulas that time one imported instrument, or asks the same questions about a written one.
 * Research only. [onTest] receives an untested recipe for the
 * walk-forward protocol, and [onChart] a formula to draw.
 */
@Composable
internal fun FormulaPanel(formulas: FormulaResearch, datasetId: String?, onTest: (QxFactorTest) -> Unit, onChart: (String) -> Unit) {
    val colors = FotTheme.tokens.colors
    var written by rememberSaveable { mutableStateOf("") }
    val busy = formulas.working != null
    QuantActionRow {
        FotButton(if (busy) "Stop the search" else "Search for formulas that time this market", onClick = { if (busy) formulas.stop() else datasetId?.let(formulas::search) },
            enabled = busy || datasetId != null, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "formula_search")
    }
    FotTextField(written, { written = it.take(QxFormulaText.MAX) }, "Or write a formula, such as close / mean(close, 20)", testTag = "formula_text")
    QuantActionRow {
        FotButton("Examine this formula", onClick = { datasetId?.let { formulas.examine(it, written) } }, enabled = !busy && datasetId != null && written.isNotBlank(),
            variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "formula_examine")
    }
    if (busy) {
        val p = formulas.progress
        FotNotice(if (p == null) "Reading the bars." else "Formula ${p.first} of ${p.second}.", tone = colors.info)
        if (p != null) FotMeter(p.first.toFloat() / p.second)
    }
    formulas.note?.takeIf { it.first == datasetId }?.let { FotNotice(it.second, tone = colors.info, testTag = "formula_note") }
    val done = formulas.result?.takeIf { it.first == datasetId }?.second ?: return
    done.trials?.takeIf { !it.verified }?.let { FotNotice("The trial count could not be saved. A later test will be inconclusive.", tone = colors.warning) }
    val shown = done.search.found.sortedWith(compareByDescending<FoundFormula> { it.result.holds(done.search.found.size) }.thenBy { it.result.explainedBy != null })
    shown.forEachIndexed { i, f -> Found(done, f, i, onTest, onChart) }
}

private object QxFormulaText { const val MAX = 300 }

@Composable
private fun Found(done: QxFormulaDiscovery.Result.Done, found: FoundFormula, place: Int, onTest: (QxFactorTest) -> Unit, onChart: (String) -> Unit) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    val r = found.result
    val holds = r.holds(done.search.found.size)
    var open by remember(found) { mutableStateOf(place == 0) }
    var chosen by remember(found) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("formula_$place"), verticalArrangement = Arrangement.spacedBy(tokens.space.space1)) {
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Close" else "Show what it does") { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            Text(r.expression.text, Modifier.weight(1f), style = tokens.type.body, color = colors.textPrimary)
            when {
                !holds -> FotBadge("Not in the later part", FotTone.NEUTRAL)
                r.explainedBy != null -> FotBadge("Held, simpler cause", FotTone.WARNING)
                else -> FotBadge("Held", FotTone.INFO)
            }
        }
        if (!open) return@Column
        Groups(r)
        Correlations(r)
        Decay(r)
        FotKeyValueRow("Shifted copies as strong", String.format(Locale.ROOT, "%.1f %%", r.shiftedP * 100))
        FotKeyValueRow("Origin", found.origin.label + if (found.parents.isEmpty()) "" else " from ${found.parents.joinToString(" and ")}", mono = false)
        val test = remember(found) { QxFormulaDiscovery.test(done, found) }
        QuantActionRow {
            FotButton("Draw it on the chart", onClick = { onChart(r.expression.text) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "formula_chart_$place")
            if (test != null) FotButton("Test as a rule on ${test.draft.symbol}", onClick = { chosen = true; onTest(test) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "formula_test_$place")
        }
        if (chosen) FotNotice("The rule is in the Frozen research form below. Enter your costs, then save the plan.", tone = colors.info)
    }
}

/** The mean move after the lowest to the highest fifth of the values, in the later part. */
@Composable
private fun Groups(r: TimingResult) {
    val tokens = FotTheme.tokens
    Text("Mean move of the next ${TimingStudy.HORIZON} bars, from the lowest to the highest values. Right of the line the price rose. Costs are not deducted.", style = tokens.type.caption, color = tokens.colors.textMuted)
    val widest = r.groups.maxOf { abs(it.percent) }.coerceAtLeast(1e-9)
    r.groups.forEachIndexed { i, g ->
        val name = when (i) { 0 -> "Lowest fifth"; r.groups.lastIndex -> "Highest fifth"; else -> "Fifth ${i + 1}" }
        val text = String.format(Locale.ROOT, "%+.3f %%", g.percent)
        FotKeyValueRow("$name · ${g.samples} periods", text)
        RangeBar(g.percent, minOf(0.0, g.percent), maxOf(0.0, g.percent), widest, "$name $text")
    }
}

@Composable
private fun Correlations(r: TimingResult) {
    val rows = listOf("Earlier part" to r.first, "Later part" to r.later) + r.heldEqual.map { "Later part, ${it.name.lowercase()} held equal" to it.left } +
        r.regimes.map { "Later part, only ${it.name.lowercase().replace('_', ' ')}" to it.ic }
    Ranges("Rank correlation with the next move and its 95 % range. An effect that ends when something is held equal comes from that.", rows)
}

/** How long a value matters. */
@Composable
private fun Decay(r: TimingResult) {
    val rows = r.decay.mapIndexed { k, x -> (if (k == 0) "The next ${TimingStudy.HORIZON} bars" else "Bars ${k * TimingStudy.HORIZON + 1} to ${(k + 1) * TimingStudy.HORIZON}") to x }
    if (rows.size > 1) Ranges("How long it matters: the same value with the moves that come later, in the earlier part.", rows, Modifier.testTag("formula_decay"))
}

/** Rank correlations with their 95 % ranges on one scale. */
@Composable
private fun Ranges(about: String, rows: List<Pair<String, RankIc>>, modifier: Modifier = Modifier) {
    val tokens = FotTheme.tokens
    fun half(x: RankIc) = 1.96 / sqrt(x.periods.toDouble())
    val widest = rows.maxOf { abs(it.second.mean) + half(it.second) }
    Text(about, modifier, style = tokens.type.caption, color = tokens.colors.textMuted)
    rows.forEach { (name, x) ->
        val text = String.format(Locale.ROOT, "%+.3f", x.mean)
        FotKeyValueRow(name, text)
        RangeBar(x.mean, x.mean - half(x), x.mean + half(x), widest, "$name $text")
    }
}
