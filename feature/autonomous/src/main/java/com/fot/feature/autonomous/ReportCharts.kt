package com.fot.feature.autonomous

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.fot.core.autonomous.execution.CurveStrip
import com.fot.core.autonomous.execution.ReportPictures
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.execution.StrategyComparisonRow
import com.fot.core.autonomous.execution.WalkForwardFoldResult
import com.fot.core.autonomous.execution.WalkForwardRatioReport
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.fx.fotUnveil
import com.fot.core.designsystem.theme.FotTheme
import java.util.Locale
import kotlin.math.abs

/** The capital of a run, and under it how far it was below its highest point. A touch shows the numbers of a place. */
@Composable
internal fun CapitalChart(curve: List<Double>) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    val strips = remember(curve) { ReportPictures.capital(curve) }
    if (strips.isEmpty()) return
    var chosen by remember(curve) { mutableStateOf<Int?>(null) }
    val deepest = strips.maxOf { it.drawdown }
    val choose = Modifier.pointerInput(strips) { detectTapGestures { at -> chosen = (at.x / size.width * strips.size).toInt().coerceIn(0, strips.lastIndex) } }

    Column(Modifier.fillMaxWidth().testTag("capital_chart"), verticalArrangement = Arrangement.spacedBy(tokens.space.space1)) {
        Text("Capital since the start, after costs", style = tokens.type.label, color = colors.textSecondary)
        StripPlot(strips, chosen, colors.accentPressed, minOf(0.0, strips.minOf { it.low }), maxOf(0.0, strips.maxOf { it.high }), choose.height(tokens.space.space8 * 4)
            .semantics { contentDescription = "Capital after costs: ${percent(strips.last().end)} at the end, between ${percent(strips.minOf { it.low })} and ${percent(strips.maxOf { it.high })}." }) { it.low to it.high }
        Text("Below the highest point", style = tokens.type.label, color = colors.textSecondary)
        StripPlot(strips, chosen, tokens.chart.structure, -deepest, 0.0, choose.height(tokens.space.space8 * 2)
            .semantics { contentDescription = "The deepest fall from a highest point is ${percent(-deepest)}." }, filled = true) { -it.drawdown to -it.drawdown }
        val at = chosen?.let { strips[it] }
        Text(if (at == null) "Touch the chart to read a place." else "Bar ${at.lastBar + 1} of ${strips.last().lastBar + 1}: capital ${percent(at.end)}, deepest fall ${percent(-at.drawdown)}.",
            style = tokens.type.caption, color = if (at == null) colors.textMuted else colors.textPrimary, modifier = Modifier.testTag("capital_place"))
    }
}

/** One value or range for each strip, from [low] to [high], with the zero line. */
@Composable
private fun StripPlot(strips: List<CurveStrip>, chosen: Int?, color: Color, low: Double, high: Double, modifier: Modifier, filled: Boolean = false, of: (CurveStrip) -> Pair<Double, Double>) {
    val tokens = FotTheme.tokens
    val measurer = rememberTextMeasurer()
    Canvas(modifier.fillMaxWidth().fotUnveil(strips)) {
        val label = tokens.type.caption.copy(color = tokens.colors.textMuted)
        val edge = measurer.measure("0", label).size.height.toFloat()
        val step = size.width / strips.size
        val span = (high - low).coerceAtLeast(1e-9)
        fun y(v: Double) = edge + ((high - v) / span).toFloat() * (size.height - 2 * edge)
        for (v in setOf(high, 0.0, low)) drawLine(tokens.chart.grid, Offset(0f, y(v)), Offset(size.width, y(v)), 1.dp.toPx())
        chosen?.let { drawRect(tokens.colors.accentSubtle, Offset(step * it, 0f), Size(maxOf(step, tokens.space.space1.toPx()), size.height)) }
        val path = Path()
        if (filled) path.moveTo(0f, y(0.0))
        strips.forEachIndexed { i, s ->
            val (a, b) = of(s)
            val x = step * (i + 0.5f)
            if (i == 0 && !filled) path.moveTo(x, y(b)) else path.lineTo(x, y(b))
            if (a != b) path.lineTo(x, y(a))
        }
        if (filled) { path.lineTo(size.width, y(0.0)); path.close(); drawPath(path, color.copy(alpha = 0.35f)) }
        else drawPath(path, color, style = Stroke(tokens.space.space1.toPx() / 2, cap = StrokeCap.Round))
        if (high > 0) drawText(measurer, percent(high), Offset(0f, y(high) - edge), label)
        if (low < 0) drawText(measurer, percent(low), Offset(0f, y(low)), label)
    }
}

/** How often each result came. Losses stand left of the upright line and wins right of it. */
@Composable
internal fun ResultChart(trades: List<SimulatedTrade>) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    val bins = remember(trades) { ReportPictures.results(trades) }
    if (bins.isEmpty()) return
    val most = bins.maxOf { it.count }
    val wins = bins.filter { it.win }.sumOf { it.count }
    val losses = bins.sumOf { it.count } - wins
    fun edge(v: Double?, else_: String) = v?.let { String.format(Locale.ROOT, "%+.1f", it) } ?: else_
    Column(Modifier.fillMaxWidth().testTag("result_chart"), verticalArrangement = Arrangement.spacedBy(tokens.space.space1)) {
        Text("Results of the trades, in units of their first risk", style = tokens.type.label, color = colors.textSecondary)
        Canvas(Modifier.fillMaxWidth().height(tokens.space.space8 * 2).fotUnveil(trades).semantics {
            contentDescription = "$losses trades lost and $wins trades did not lose. " + bins.filter { it.count > 0 }.joinToString { "${edge(it.from, "below")} to ${edge(it.to, "above")}: ${it.count}" }
        }) {
            val step = size.width / bins.size
            val gap = 1.dp.toPx()
            bins.forEachIndexed { i, b ->
                val h = size.height * b.count / most
                if (b.count > 0) drawRoundRect(if (b.win) tokens.chart.upCandle else tokens.chart.downCandle, Offset(step * i + gap, size.height - h), Size((step - 2 * gap).coerceAtLeast(gap), h), CornerRadius(tokens.space.space1.toPx() / 2))
            }
            drawLine(tokens.chart.grid, Offset(0f, size.height), Offset(size.width, size.height), gap)
            val zero = bins.indexOfFirst { it.win }.let { if (it < 0) bins.size else it }
            drawLine(colors.borderControl, Offset(step * zero, 0f), Offset(step * zero, size.height), gap)
        }
        Row(Modifier.fillMaxWidth()) {
            Text("Lost: $losses", Modifier.weight(1f), style = tokens.type.caption, color = colors.textSecondary)
            Text("Not lost: $wins", style = tokens.type.caption, color = colors.textSecondary)
        }
    }
}

/** One signed value on a scale from -[widest] to [widest], drawn from the zero line. */
@Composable
internal fun SignedBar(value: Double, widest: Double, modifier: Modifier = Modifier.fillMaxWidth()) {
    val tokens = FotTheme.tokens
    Canvas(modifier.height(tokens.space.space2).fotUnveil(value)) {
        val zero = size.width / 2
        val end = zero + (value / widest.coerceAtLeast(1e-9)).coerceIn(-1.0, 1.0).toFloat() * zero
        drawRoundRect(if (value >= 0) tokens.chart.upCandle else tokens.chart.downCandle, Offset(minOf(zero, end), 0f), Size(abs(end - zero), size.height), CornerRadius(size.height / 2))
        drawLine(tokens.colors.borderControl, Offset(zero, 0f), Offset(zero, size.height), 1.dp.toPx())
    }
}

/** A name with the average result of its trades. A null value says why there is none. */
internal class GroupResult(val name: String, val trades: Int, val averageR: Double?)

@Composable
internal fun GroupChart(title: String, groups: List<GroupResult>, tag: String) {
    val tokens = FotTheme.tokens
    if (groups.isEmpty()) return
    val widest = groups.maxOf { abs(it.averageR ?: 0.0) }
    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(tokens.space.space1)) {
        Text(title, style = tokens.type.label, color = tokens.colors.textSecondary)
        groups.forEach { g ->
            FotKeyValueRow(g.name, g.averageR?.let { String.format(Locale.ROOT, "%+.2f R · %d trades", it, g.trades) } ?: "Too few trades (${g.trades})")
            g.averageR?.let { SignedBar(it, widest) }
        }
    }
}

/** The strategies under each other: the return after costs, and the deepest fall as a bar to the left. */
@Composable
internal fun ComparisonChart(rows: List<StrategyComparisonRow>) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    val widest = rows.maxOfOrNull { maxOf(abs(it.netReturnPct ?: 0.0), abs(it.maxDrawdownPct ?: 0.0)) } ?: return
    Column(Modifier.fillMaxWidth().testTag("comparison_chart"), verticalArrangement = Arrangement.spacedBy(tokens.space.space3)) {
        rows.forEach { row ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(tokens.space.space1)) {
                Text(row.label, style = tokens.type.body, color = colors.textPrimary)
                val net = row.netReturnPct
                val fall = row.maxDrawdownPct
                if (net == null || fall == null) Text("No result: ${row.status.lowercase().replace('_', ' ')}", style = tokens.type.caption, color = colors.warning)
                else {
                    FotKeyValueRow("Return after costs", percent(net))
                    SignedBar(net, widest)
                    FotKeyValueRow("Deepest fall", percent(-fall))
                    SignedBar(-fall, widest)
                }
                Text("${row.tradeCount} trades" + (row.expectancyR?.let { String.format(Locale.ROOT, " · %+.2f R on average", it) } ?: ""), style = tokens.type.caption, color = colors.textSecondary)
            }
        }
    }
}

private const val SHOWN_FOLDS = 12

/**
 * Every window of a walk-forward test on the time line: where the parameters were chosen, where the choice was
 * checked, and the later part that was used once. The bar at the right is the return of that later part.
 */
@Composable
internal fun WalkForwardChart(reports: List<WalkForwardRatioReport>, recommended: String?) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    var label by remember(reports) { mutableStateOf(recommended ?: reports.firstOrNull()?.ratioLabel) }
    var all by remember(reports) { mutableStateOf(false) }
    val report = reports.firstOrNull { it.ratioLabel == label } ?: return
    if (report.folds.isEmpty()) return
    val first = report.plans.minOf { it.trainStart }
    val last = report.plans.maxOf { it.testEnd }
    val returns = report.folds.associate { it.plan.index to it.testReport?.metrics?.netReturnPct }
    val widest = returns.values.maxOf { abs(it ?: 0.0) }
    Column(Modifier.fillMaxWidth().testTag("walk_forward_chart"), verticalArrangement = Arrangement.spacedBy(tokens.space.space2)) {
        if (reports.size > 1) QuantActionRow {
            reports.forEach { r -> FotFilterChip("Split ${r.ratioLabel}", r.ratioLabel == label, { label = r.ratioLabel }, testTag = "walk_forward_split_${r.ratioLabel}") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(tokens.space.space3), verticalAlignment = Alignment.CenterVertically) {
            Key(tokens.chart.neutralData, "Choose")
            Key(tokens.chart.bid, "Check")
            Key(colors.accentPressed, "Test")
        }
        report.folds.take(if (all) report.folds.size else SHOWN_FOLDS).forEach { FoldRow(it, first, last, returns[it.plan.index], widest) }
        if (report.folds.size > SHOWN_FOLDS) FotButton(if (all) "Show fewer" else "Show all ${report.folds.size} windows", onClick = { all = !all }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "walk_forward_all")
        Text("A window is tested only when the check before it passed.", style = tokens.type.caption, color = colors.textMuted)
        val luck = report.monteCarlo
        val low = luck.p05TotalR
        val middle = luck.p50TotalR
        val high = luck.p95TotalR
        if (low != null && middle != null && high != null) {
            Text("The same trades, drawn at random ${luck.runs} times", style = tokens.type.label, color = colors.textSecondary)
            val words = String.format(Locale.ROOT, "%+.1f R in the middle, 90 %% of them from %+.1f R to %+.1f R", middle, low, high)
            RangeBar(middle, low, high, maxOf(abs(low), abs(high), 1e-9), words)
            Text(words, style = tokens.type.caption, color = colors.textSecondary)
        }
    }
}

@Composable
private fun Key(color: Color, name: String) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space1)) {
    Box(Modifier.size(FotTheme.tokens.space.space3).background(color, RoundedCornerShape(FotTheme.tokens.space.space1)))
    Text(name, style = FotTheme.tokens.type.caption, color = FotTheme.tokens.colors.textSecondary)
}

@Composable
private fun FoldRow(fold: WalkForwardFoldResult, first: Int, last: Int, result: Double?, widest: Double) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    val p = fold.plan
    val words = result?.let(::percent) ?: if (fold.validationPassed) "No result" else "Not tested"
    Row(Modifier.fillMaxWidth().testTag("fold_${p.index}"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tokens.space.space2)) {
        Canvas(Modifier.weight(3f).height(tokens.space.space3).semantics {
            contentDescription = "Window ${p.index + 1}: chosen on bars ${p.trainStart} to ${p.trainEnd}, checked on ${p.validationStart} to ${p.validationEnd}, test on ${p.testStart} to ${p.testEnd}. $words."
        }) {
            val scale = size.width / (last - first).coerceAtLeast(1)
            fun part(from: Int, to: Int, color: Color, hollow: Boolean = false) {
                val at = Offset((from - first) * scale, 0f)
                val area = Size(((to - from) * scale - 1.dp.toPx()).coerceAtLeast(1.dp.toPx()), size.height)
                if (hollow) drawRect(color, at, area, style = Stroke(1.dp.toPx())) else drawRect(color, at, area)
            }
            drawLine(tokens.chart.grid, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.dp.toPx())
            part(p.trainStart, p.trainEnd, tokens.chart.neutralData)
            part(p.validationStart, p.validationEnd, tokens.chart.bid)
            part(p.testStart, p.testEnd, colors.accentPressed, hollow = fold.testReport == null)
        }
        SignedBar(result ?: 0.0, widest, Modifier.weight(1f))
        Text(words, Modifier.weight(1f), style = tokens.type.caption, color = if (result == null) colors.textMuted else colors.textPrimary)
    }
}
