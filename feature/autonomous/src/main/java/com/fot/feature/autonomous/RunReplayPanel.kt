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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.fot.core.autonomous.execution.RulePartEffect
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotDisclosure
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotMeter
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.agent.knowledge.KnowledgePack
import com.fot.core.p23.qx.QxReplayWindow
import com.fot.core.p23.qx.QxRunReplay
import java.util.Locale
import kotlin.math.abs

/** The trades and the parts of the tested rule of [planId]: as pictures here, and window by window on the chart. */
@Composable
internal fun RunReplaySection(controller: AutonomousController, planId: String, onOpenChart: () -> Unit) {
    val replays = controller.replays
    val colors = FotTheme.tokens.colors
    val run = replays.shown?.takeIf { it.planId == planId }
    when {
        run != null -> RunReplayView(controller, run, onOpenChart)
        replays.working == planId -> {
            FotNotice("The rule is tested again to show its trades. A year of bars takes a moment.", tone = colors.info)
            FotButton("Stop", onClick = replays::close, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
        }
        else -> {
            FotButton("Show its trades", onClick = { replays.open(planId) }, enabled = replays.working == null, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "replay_open_${planId.take(12)}")
            replays.problem?.takeIf { it.first == planId }?.let { FotNotice(it.second, tone = colors.warning, testTag = "replay_problem") }
        }
    }
}

@Composable
private fun RunReplayView(controller: AutonomousController, run: QxRunReplay, onOpenChart: () -> Unit) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    var number by remember(run) { mutableIntStateOf((run.windows.firstOrNull { it.trades.isNotEmpty() } ?: run.windows.first()).number) }
    var list by remember(run) { mutableStateOf(false) }
    val window = run.windows[number - 1]
    Column(Modifier.fillMaxWidth().testTag("replay_view"), verticalArrangement = Arrangement.spacedBy(tokens.space.space2)) {
        when (run.sameAsStored) {
            true -> Unit
            false -> FotNotice("These trades differ from the stored test, because this version of the app computes something in another way. Test the rule again before you use either.", tone = colors.warning, testTag = "replay_differs")
            null -> FotNotice("There is no stored test to compare these trades with.", tone = colors.info)
        }
        run.rule.forEach { (name, text) -> FotKeyValueRow(name, text, mono = false) }

        Text("Return over the test windows, after costs", style = tokens.type.label, color = colors.textSecondary)
        val lines = listOf(
            Line("Rule", colors.accentPressed, false, growth(run.windows) { it.returnPct }),
            Line("Simple trend rule", tokens.chart.bid, false, growth(run.windows) { it.baselinePct }),
            Line("Price", tokens.chart.structure, true, growth(run.windows) { it.holdPct }),
        )
        GrowthChart(lines, run.windows, number) { number = it }
        lines.forEach { line ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tokens.space.space2)) {
                Box(Modifier.size(tokens.space.space3).background(line.color, CircleShape))
                Text(line.name + if (line.dashed) " (dashed)" else "", Modifier.weight(1f), style = tokens.type.caption, color = colors.textSecondary)
                Text(percent(line.values.last()), style = tokens.type.caption, color = colors.textPrimary)
            }
        }
        if (run.windows.any { !it.counted }) Text("The line at the bottom marks the windows that the stored test counts. In the others the bars before did not support the rule.", style = tokens.type.caption, color = colors.textMuted)

        Text("Test window $number of ${run.windows.size}, ${KnowledgePack.day(window.fromMs)} to ${KnowledgePack.day(window.toMs)}: ${window.trades.size} trades. " +
            "Rule ${percent(window.returnPct)}, simple rule ${percent(window.baselinePct)}, price ${percent(window.holdPct)}.",
            style = tokens.type.body, color = colors.textPrimary, modifier = Modifier.testTag("replay_window_text"))
        QuantActionRow {
            FotButton("Window before", onClick = { number-- }, enabled = number > 1, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "replay_window_before")
            FotButton("Next window", onClick = { number++ }, enabled = number < run.windows.size, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "replay_window_next")
            FotButton("Walk through it on the chart", onClick = { controller.openRunWindow(run, number); onOpenChart() }, size = FotButtonSize.SMALL, testTag = "replay_on_chart")
        }

        FotDisclosure("The numbers of these windows together", testTag = "replay_numbers") {
            run.numbers.forEach { n ->
                FotKeyValueRow(n.name, n.value, mono = false)
                FotText(n.how, style = tokens.type.caption, color = colors.textMuted)
            }
        }
        run.parts?.let { Parts(it) }
        RunAccountSection(controller, run)
        RunQuotesSection(controller)

        QuantActionRow {
            FotFilterChip("All windows as a list", list, { list = !list }, testTag = "replay_list_toggle")
            FotButton("Close", onClick = controller.replays::close, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "replay_close")
        }
        if (list) run.windows.forEach { w ->
            FotKeyValueRow("${w.number} · ${KnowledgePack.day(w.fromMs)}" + if (w.counted) "" else " · not counted", "${percent(w.returnPct)} / ${percent(w.baselinePct)} / ${percent(w.holdPct)} · ${w.trades.size} trades")
        }
    }
}

private class Line(val name: String, val color: Color, val dashed: Boolean, val values: List<Double>)

/** Percent since the first window, one value before it and one after each window. */
private fun growth(windows: List<QxReplayWindow>, of: (QxReplayWindow) -> Double): List<Double> = windows.runningFold(1.0) { a, w -> a * (1 + of(w) / 100) }.map { (it - 1) * 100 }

@Composable
private fun GrowthChart(lines: List<Line>, windows: List<QxReplayWindow>, chosen: Int, choose: (Int) -> Unit) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    val measurer = rememberTextMeasurer()
    val low = minOf(0.0, lines.minOf { it.values.min() })
    val high = maxOf(0.0, lines.maxOf { it.values.max() }).let { if (it - low < 1e-6) low + 1.0 else it }
    Canvas(
        Modifier.fillMaxWidth().height(tokens.space.space8 * 4)
            .semantics { contentDescription = "Return after costs over ${windows.size} test windows: " + lines.joinToString { "${it.name} ${percent(it.values.last())}" } + ". Window $chosen is chosen." }
            .pointerInput(windows) { detectTapGestures { at -> choose((at.x / size.width * windows.size).toInt().coerceIn(0, windows.lastIndex) + 1) } }
            .testTag("replay_chart"),
    ) {
        val label = tokens.type.caption.copy(color = colors.textMuted)
        val edge = measurer.measure("0", label).size.height.toFloat()
        val step = size.width / windows.size
        fun y(v: Double) = edge + ((high - v) / (high - low)).toFloat() * (size.height - 2 * edge)
        drawRect(colors.accentSubtle, Offset(step * (chosen - 1), 0f), androidx.compose.ui.geometry.Size(step, size.height))
        for (v in setOf(high, 0.0, low)) {
            drawLine(tokens.chart.grid, Offset(0f, y(v)), Offset(size.width, y(v)), 1.dp.toPx())
            // The zero line needs no number when an end of the scale is next to it.
            if (v != 0.0 || (y(0.0) - y(high) > edge && y(low) - y(0.0) > edge) || (high == 0.0 || low == 0.0)) drawText(measurer, percent(v), Offset(0f, y(v) - edge), label)
        }
        for (line in lines.reversed()) {
            val path = Path()
            line.values.forEachIndexed { i, v -> if (i == 0) path.moveTo(0f, y(v)) else path.lineTo(step * i, y(v)) }
            val width = tokens.space.space1.toPx()
            drawPath(path, line.color, style = Stroke(width, cap = StrokeCap.Round, pathEffect = if (line.dashed) PathEffect.dashPathEffect(floatArrayOf(3 * width, 3 * width)) else null))
        }
        windows.forEachIndexed { i, w -> if (w.counted) drawLine(colors.textMuted, Offset(step * i, size.height - 1.dp.toPx()), Offset(step * (i + 1), size.height - 1.dp.toPx()), tokens.space.space1.toPx()) }
    }
}

/** What each part of the rule adds, as the middle and the 90 % range around zero. */
@Composable
private fun Parts(parts: List<RulePartEffect>) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    val widest = parts.maxOfOrNull { maxOf(abs(it.mean), abs(it.low ?: 0.0), abs(it.high ?: 0.0)) }?.coerceAtLeast(1e-9) ?: return
    Text("What each part of the rule adds in a window", style = tokens.type.label, color = colors.textSecondary)
    parts.forEach { p ->
        val word = when (p.helped) { true -> "Helps"; false -> "Harms"; null -> "No clear effect" }
        val range = if (p.low == null || p.high == null) "too few windows" else "${percent(p.low!!)} to ${percent(p.high!!)}"
        Column(Modifier.fillMaxWidth().testTag("replay_part")) {
            Text("$word: ${p.part}", style = tokens.type.body, color = colors.textPrimary)
            Text("${percent(p.mean)} ($range) · ${p.trades} trades with it, ${p.tradesWithout} without", style = tokens.type.caption, color = colors.textSecondary)
            RangeBar(p.mean, p.low, p.high, widest, "$word: ${percent(p.mean)}, $range")
        }
    }
    Text("Each part was taken away once and the rule was tested again on the same windows. The line is the 90 % range, and the upright line is zero. Nothing is chosen with this: a shorter rule is a new rule and needs its own test.", style = tokens.type.caption, color = colors.textMuted)
}

/** A mean and its range on a scale from -[widest] to [widest]. The upright line is zero. */
@Composable
internal fun RangeBar(mean: Double, low: Double?, high: Double?, widest: Double, description: String) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    Canvas(Modifier.fillMaxWidth().height(tokens.space.space5).semantics { contentDescription = description }) {
        val middle = size.height / 2
        fun x(v: Double) = (size.width * (0.5 + 0.48 * v / widest)).toFloat()
        drawLine(colors.borderControl, Offset(x(0.0), 0f), Offset(x(0.0), size.height), 1.dp.toPx())
        if (low != null && high != null) drawLine(colors.accentPressed, Offset(x(low), middle), Offset(x(high), middle), tokens.space.space1.toPx(), StrokeCap.Round)
        drawCircle(colors.accentPressed, tokens.space.space2.toPx(), Offset(x(mean), middle))
    }
}

/** Returns in percent under each other, on one scale. */
@Composable
internal fun ReturnBars(returns: List<Pair<String, Double?>>) {
    val largest = returns.maxOfOrNull { abs(it.second ?: 0.0) }?.coerceAtLeast(1e-9) ?: return
    returns.forEach { (name, value) ->
        FotKeyValueRow(name, value?.let { String.format(Locale.ROOT, "%+.1f %%", it) } ?: "No result")
        FotMeter((abs(value ?: 0.0) / largest).toFloat(), tone = if ((value ?: 0.0) >= 0) FotTone.BULL else FotTone.DANGER)
    }
}

internal fun percent(x: Double) = String.format(Locale.ROOT, "%+.2f %%", if (abs(x) < 0.005) 0.0 else x)
