package com.fot.feature.workspace.terminal

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.fot.core.charts.ChartViewport
import com.fot.core.charts.engine.ChartGeometry
import com.fot.core.charts.engine.ChartTimePriceMapper
import com.fot.core.charts.template.ReadingMode
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.theme.FotTokens
import com.fot.core.designsystem.fx.fotSurface
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.p23.omega.chart.ChartReading
import com.fot.core.p23.omega.chart.MarkRole
import com.fot.core.p23.omega.chart.ReadingMark
import com.fot.core.p23.omega.chart.ReadingMarks
import com.fot.core.p23.omega.chart.ReadingWords
import com.fot.core.p23.omega.engine.Certainty
import com.fot.core.p23.omega.engine.Verdict
import com.fot.core.p23.omega.exam.ExamWords
import kotlin.math.abs
import kotlin.math.max

/** Where a mark of the reading was drawn last, for a tap. */
internal class ReadingBox(val source: String, val box: Rect)

/** The source of the mark under [tap], the nearest one first. A finger needs [least] pixels in each direction. */
internal fun List<ReadingBox>.sourceAt(tap: Offset, least: Float): String? = filter { b ->
    val x = maxOf(0f, (least - b.box.width) / 2)
    val y = maxOf(0f, (least - b.box.height) / 2)
    tap.x in b.box.left - x..b.box.right + x && tap.y in b.box.top - y..b.box.bottom + y
}.minByOrNull { (it.box.center - tap).getDistanceSquared() }?.source

private fun MarkRole.color(t: FotTokens, side: Direction = Direction.NEUTRAL): Color = when (this) {
    MarkRole.ENTRY -> t.colors.accent
    MarkRole.STOP, MarkRole.RESISTANCE -> t.colors.negative
    MarkRole.TARGET, MarkRole.SUPPORT -> t.colors.positive
    MarkRole.POC -> t.chart.poc
    MarkRole.VALUE_EDGE -> t.chart.valueArea
    MarkRole.HVN -> t.chart.hvn
    MarkRole.LVN -> t.chart.lvn
    MarkRole.BIG_TRADE -> if (side == Direction.SHORT) t.chart.bigTradeSell else t.chart.bigTradeBuy
    MarkRole.ABSORPTION -> t.colors.info
    MarkRole.SWEEP -> t.chart.structure
    MarkRole.SIGNAL -> if (side == Direction.SHORT) t.colors.negative else t.colors.positive
    MarkRole.EVIDENCE -> if (side == Direction.SHORT) t.colors.negative else if (side == Direction.LONG) t.colors.positive else t.colors.textSecondary
}

/** Paths and lists that the layer uses again in every frame. */
private class ReadingBrush {
    val path = Path()
    val boxes = ArrayList<ReadingBox>()
    val taken = ArrayList<ClosedFloatingPointRange<Float>>()
}

/**
 * The marks of the reading above the bars. The bars are never drawn again because of it. [stamp] holds everything that
 * changes the scale without changing [view]. A dashed line may still change, a solid one does not.
 */
@Composable
internal fun ReadingLayer(
    marks: List<ReadingMark>, chosen: String?, frame: ChartFrame, view: ChartViewport, stamp: Any?, textPx: Float, price: (Double) -> String,
    /** Who made the marks, for a screen reader, and the name of the layer. */
    title: String = "Reading of the engines", tag: String = "chart_reading_layer",
    /** Takes the places of the marks for a tap. */
    keep: (List<ReadingBox>) -> Unit = { frame.readings = it },
    onOpen: (String) -> Unit,
) {
    val t = FotTheme.tokens
    val brush = remember { ReadingBrush() }
    val about = remember(marks, title) { "$title. " + ReadingMarks.spoken(marks, price) }
    val named = remember(marks) { marks.filter { it.source != null }.distinctBy { it.source }.take(ACTIONS) }
    Spacer(Modifier.fillMaxSize().graphicsLayer().testTag(tag).semantics {
        contentDescription = about
        customActions = named.map { m -> CustomAccessibilityAction("Open ${m.words}") { onOpen(m.source!!); true } }
    }.drawBehind {
        stamp.hashCode()
        brush.boxes.clear(); brush.taken.clear()
        keep(brush.boxes)
        val g = frame.geometry ?: return@drawBehind
        val mapper = frame.mapper ?: return@drawBehind
        if (g.candles.isEmpty() || view.visibleCount <= 0) return@drawBehind
        val plot = g.plot
        clipRect(plot.left, plot.top, plot.right, plot.bottom) {
            for (m in marks) when (m) {
                is ReadingMark.Fan -> drawFan(m, g, mapper, brush.path, t)
                is ReadingMark.Strip -> drawStrip(m, g, mapper, t)
                is ReadingMark.Zone -> drawZone(m, mapper, g, t, textPx, chosen, brush)
                is ReadingMark.Line -> drawLevel(m, mapper, g, t, textPx, price, chosen, brush)
                is ReadingMark.Spot -> drawSpot(m, mapper, g, t, textPx, chosen, brush)
            }
        }
        ChartRenderProbe.lastReadings = brush.boxes.map { it.source to it.box.center }
    })
}

/** The first free place for a text at [baseline], a step up or down, or null when there is none near. */
private fun ReadingBrush.place(baseline: Float, textPx: Float, top: Float, bottom: Float): Float? {
    for (step in STEPS) {
        val at = baseline + step * textPx * 1.15f
        val from = at - textPx; val to = at + textPx * 0.2f
        if (from < top || to > bottom || taken.any { it.start < to && it.endInclusive > from }) continue
        taken += from..to
        return at
    }
    return null
}

private fun DrawScope.drawLevel(m: ReadingMark.Line, mapper: ChartTimePriceMapper, g: ChartGeometry, t: FotTokens, textPx: Float, price: (Double) -> String, chosen: String?, brush: ReadingBrush) {
    val plot = g.plot
    val y = mapper.yForPrice(m.price)
    if (y !in plot.top..plot.bottom) return
    val node = m.role == MarkRole.HVN || m.role == MarkRole.LVN
    val left = if (node) plot.right - plot.width * NODE_PART else m.fromMs?.let { mapper.xForTime(it).coerceIn(plot.left, plot.right) } ?: plot.left
    val right = m.untilMs?.let { mapper.xForTime(it).coerceIn(plot.left, plot.right) } ?: plot.right
    if (right - left < 1f) return
    val color = m.role.color(t)
    val plan = m.role == MarkRole.ENTRY || m.role == MarkRole.STOP || m.role == MarkRole.TARGET
    val wide = (if (plan || m.source != null && m.source == chosen) 1.6f else 1f) * density
    drawLine(color.copy(alpha = if (plan) 0.95f else 0.7f), Offset(left, y), Offset(right, y), wide, pathEffect = if (m.certainty == Certainty.TENTATIVE) dash(density) else null)
    if (node) return
    val text = if (plan) "${m.words} ${price(m.price)}${if (m.certainty == Certainty.TENTATIVE) "?" else ""}" else m.words
    val at = brush.place(y - 3 * density, textPx, plot.top, plot.bottom) ?: return
    val length = ChartText.width(text, color.toArgb(), textPx)
    val x = (right - length - 4 * density).coerceAtLeast(plot.left)
    drawRect(t.colors.canvas.copy(alpha = 0.72f), Offset(x - 2 * density, at - textPx), Size(length + 4 * density, textPx * 1.25f))
    drawLabel(text, x, at, color, textPx)
    m.source?.let { brush.boxes += ReadingBox(it, Rect(x, at - textPx, x + length, at + textPx * 0.25f)) }
}

private fun DrawScope.drawZone(m: ReadingMark.Zone, mapper: ChartTimePriceMapper, g: ChartGeometry, t: FotTokens, textPx: Float, chosen: String?, brush: ReadingBrush) {
    val plot = g.plot
    val top = mapper.yForPrice(m.high); val bottom = mapper.yForPrice(m.low)
    if (bottom < plot.top || top > plot.bottom) return
    val color = m.role.color(t)
    val left = mapper.xForTime(m.fromMs).coerceIn(plot.left, plot.right)
    val high = max(bottom - top, 2 * density)
    drawRect(color.copy(alpha = if (m.source != null && m.source == chosen) 0.24f else 0.12f), Offset(left, top), Size(plot.right - left, high))
    drawLine(color.copy(alpha = 0.55f), Offset(left, if (m.role == MarkRole.SUPPORT) top else top + high), Offset(plot.right, if (m.role == MarkRole.SUPPORT) top else top + high), density)
    val at = brush.place(if (m.role == MarkRole.SUPPORT) top + high + textPx else top - 3 * density, textPx, plot.top, plot.bottom) ?: return
    val x = left + 4 * density
    drawLabel(m.label, x, at, color, textPx)
    m.source?.let { brush.boxes += ReadingBox(it, Rect(x, at - textPx, x + ChartText.width(m.label, color.toArgb(), textPx), at + textPx * 0.25f)) }
}

private fun DrawScope.drawSpot(m: ReadingMark.Spot, mapper: ChartTimePriceMapper, g: ChartGeometry, t: FotTokens, textPx: Float, chosen: String?, brush: ReadingBrush) {
    val plot = g.plot
    val x = mapper.xForTime(m.atMs); val y = mapper.yForPrice(m.price)
    if (x !in plot.left..plot.right || y !in plot.top..plot.bottom) return
    val color = m.role.color(t, m.side)
    val on = m.source != null && m.source == chosen
    val up = m.side == Direction.LONG
    val r = when (m.role) { MarkRole.BIG_TRADE -> (3f + 7f * m.weight.toFloat()) * density; else -> 5f * density }
    var center = Offset(x, y)
    when (m.role) {
        MarkRole.BIG_TRADE -> { drawCircle(color.copy(alpha = 0.28f), r, center); drawCircle(color, r, center, style = Stroke(density)) }
        MarkRole.EVIDENCE -> { drawCircle(t.colors.canvas, r, center); drawCircle(color, r, center, style = Stroke((if (m.certainty == Certainty.TENTATIVE) 1f else 2f) * density)) }
        else -> {
            // An arrow stands beside the bar and points at it, up below the bar and down above it.
            val away = (if (up) 1 else -1) * (r + 4 * density)
            center = Offset(x, (y + away).coerceIn(plot.top + r, plot.bottom - r))
            brush.path.rewind()
            when (m.role) {
                MarkRole.ABSORPTION -> { brush.path.moveTo(center.x, center.y - r); brush.path.lineTo(center.x + r, center.y); brush.path.lineTo(center.x, center.y + r); brush.path.lineTo(center.x - r, center.y) }
                else -> { val tip = if (up) -r else r; brush.path.moveTo(center.x, center.y + tip); brush.path.lineTo(center.x + r, center.y - tip); brush.path.lineTo(center.x - r, center.y - tip) }
            }
            brush.path.close()
            if (m.role == MarkRole.SIGNAL) drawPath(brush.path, color) else drawPath(brush.path, color, style = Stroke(1.4f * density))
        }
    }
    if (on) drawCircle(t.colors.textPrimary, r + 3 * density, center, style = Stroke(1.6f * density))
    m.source?.let { brush.boxes += ReadingBox(it, Rect(center, r)) }
}

/** Bought minus sold along the lower edge. */
private fun DrawScope.drawStrip(m: ReadingMark.Strip, g: ChartGeometry, mapper: ChartTimePriceMapper, t: FotTokens) {
    val plot = g.plot
    val from = g.candles.first().openTimeEpochMs; val to = g.candles.last().openTimeEpochMs
    var most = 0.0
    for ((ms, v) in m.values) if (ms in from..to) most = max(most, abs(v))
    if (most <= 0) return
    val half = plot.height * STRIP_PART / 2
    val middle = plot.bottom - half - 2 * density
    val wide = (g.barWidth * 0.6f).coerceAtLeast(1f)
    drawLine(t.colors.borderControl, Offset(plot.left, middle), Offset(plot.right, middle), 1f)
    for ((ms, v) in m.values) {
        if (ms !in from..to) continue
        val h = (abs(v) / most).toFloat() * half
        drawRect((if (v >= 0) t.chart.bigTradeBuy else t.chart.bigTradeSell).copy(alpha = 0.6f), Offset(mapper.xForTime(ms) - wide / 2, if (v >= 0) middle - h else middle), Size(wide, h))
    }
}

/** The bands of the scenarios: half of the paths in the inner one, nine of ten in the outer one. */
private fun DrawScope.drawFan(m: ReadingMark.Fan, g: ChartGeometry, mapper: ChartTimePriceMapper, path: Path, t: FotTokens) {
    val x0 = mapper.xForTime(m.fromMs - m.barMs)
    if (m.points.isEmpty() || x0 > g.plot.right) return
    val y0 = mapper.yForPrice(m.price)
    fun x(bars: Int) = x0 + bars * g.barWidth
    fun band(low: (Int) -> Double, high: (Int) -> Double, alpha: Float) {
        path.rewind(); path.moveTo(x0, y0)
        for (i in m.points.indices) path.lineTo(x(m.points[i].bars), mapper.yForPrice(high(i)))
        for (i in m.points.indices.reversed()) path.lineTo(x(m.points[i].bars), mapper.yForPrice(low(i)))
        path.close()
        drawPath(path, t.colors.info.copy(alpha = alpha))
    }
    band({ m.points[it].low }, { m.points[it].high }, 0.10f)
    band({ m.points[it].lower }, { m.points[it].upper }, 0.14f)
    path.rewind(); path.moveTo(x0, y0)
    m.points.forEach { path.lineTo(x(it.bars), mapper.yForPrice(it.middle)) }
    drawPath(path, t.colors.info.copy(alpha = 0.8f), style = Stroke(density, pathEffect = dash(density)))
}

/** The running bar, open on purpose: it can still change, and no engine that confirms anything has seen it. */
@Composable
internal fun FormingLayer(bar: Candle, frame: ChartFrame, view: ChartViewport, stamp: Any?, price: (Double) -> String) {
    val t = FotTheme.tokens
    val about = "Running bar, not finished: ${price(bar.close)}, high ${price(bar.high)}, low ${price(bar.low)}"
    Spacer(Modifier.fillMaxSize().graphicsLayer().testTag("chart_forming_bar").semantics { contentDescription = about }.drawBehind {
        stamp.hashCode()
        val g = frame.geometry ?: return@drawBehind
        val mapper = frame.mapper ?: return@drawBehind
        if (g.candles.isEmpty() || view.space <= 0) return@drawBehind
        val x = mapper.xForTime(bar.openTimeEpochMs)
        val plot = g.plot
        if (x > plot.right || x < plot.left) return@drawBehind
        clipRect(plot.left, plot.top, plot.right, plot.bottom) {
            val color = if (bar.close >= bar.open) t.chart.upCandle else t.chart.downCandle
            val high = mapper.yForPrice(bar.high); val low = mapper.yForPrice(bar.low)
            val a = mapper.yForPrice(max(bar.open, bar.close)); val b = mapper.yForPrice(minOf(bar.open, bar.close))
            val wide = (g.barWidth * 0.7f).coerceAtLeast(2f)
            val line = (1.2f * density).coerceAtMost(wide / 2)
            drawLine(color, Offset(x, high), Offset(x, a), line)
            drawLine(color, Offset(x, b), Offset(x, low), line)
            drawRect(color, Offset(x - wide / 2, a), Size(wide, max(b - a, density)), style = Stroke(line))
            val now = mapper.yForPrice(bar.close)
            drawLine(color.copy(alpha = 0.8f), Offset(plot.left, now), Offset(plot.right, now), density, pathEffect = dash(density))
        }
    })
}

/** The answer of the engines in one short line. A tap opens its page. The place that a finger needs is larger than what is seen. */
@Composable
internal fun ReadingPill(readings: ChartReadings, reading: ChartReading?, modifier: Modifier = Modifier) {
    val t = FotTheme.tokens
    val mode = readings.mode
    if (mode == ReadingMode.OFF) return
    val verdict = reading?.world?.verdict
    val answer = verdict?.label ?: if (readings.problem != null) "No reading" else "Reads the chart"
    val change = reading?.let(ReadingWords::change)
    val line = reading?.let { ReadingWords.line(mode, it) } ?: mode.label
    // A side without a proof is an idea, and it says so where it is read first.
    val standing = reading?.let { ExamWords.standing(it.judgement, it.world) }
    val tint = when (verdict) { Verdict.BUY -> t.colors.positive; Verdict.SELL -> t.colors.negative; Verdict.NO_TRADE -> t.colors.warning; else -> t.colors.textPrimary }
    val spoken = listOfNotNull("${mode.label} mode", answer, standing?.short?.replaceFirstChar(Char::uppercase), change?.let { "The running bar may change it to ${it.dropLast(1)}" }, line.takeIf { it != mode.label }, readings.fresh?.let { "New confirmed signal" }).joinToString(". ")
    Box(
        modifier.heightIn(min = t.space.touchTarget).clickable(role = Role.Button, onClickLabel = "Open the reading") { readings.show(readings.fresh?.id) }
            .semantics(mergeDescendants = true) { contentDescription = spoken; if (readings.fresh != null) liveRegion = LiveRegionMode.Polite }.testTag("reading_pill"),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(Modifier.fotSurface(t.radius.tight).padding(horizontal = t.space.space3, vertical = t.space.space1), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
            FotText(answer, color = tint, style = t.type.label, maxLines = 1, modifier = Modifier.testTag("reading_verdict"))
            if (standing != null) FotText(standing.short, color = t.colors.textSecondary, style = t.type.caption, maxLines = 1, modifier = Modifier.testTag("reading_standing"))
            if (change != null) FotText(change, color = t.colors.textMuted, style = t.type.caption, maxLines = 1, modifier = Modifier.testTag("reading_change"))
            if (readings.fresh != null) FotText("New", color = t.colors.accent, style = t.type.caption, maxLines = 1, modifier = Modifier.testTag("reading_new"))
            FotText(line, color = t.colors.textSecondary, style = t.type.caption, maxLines = 1, modifier = Modifier.testTag("reading_line"))
        }
    }
}

private fun dash(density: Float) = PathEffect.dashPathEffect(floatArrayOf(5f * density, 4f * density), 0f)

private const val ACTIONS = 8
private const val NODE_PART = 0.08f
private const val STRIP_PART = 0.10f
private val STEPS = intArrayOf(0, -1, 1, -2, 2)
