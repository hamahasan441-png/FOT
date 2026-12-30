package com.fot.feature.workspace.terminal

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.fot.core.autonomous.live.CursorColors
import com.fot.core.autonomous.live.CursorLabels
import com.fot.core.autonomous.live.CursorState
import com.fot.core.autonomous.live.LiveMark
import com.fot.core.autonomous.live.LiveMarket
import com.fot.core.autonomous.live.LiveScene
import com.fot.core.autonomous.live.LiveTrade
import com.fot.core.autonomous.live.LiveWindow
import com.fot.core.autonomous.live.ResearchCursor
import com.fot.core.autonomous.live.ResearchEventKind
import com.fot.core.autonomous.live.ResearchRole
import com.fot.core.autonomous.live.RunState
import com.fot.core.autonomous.live.WindowPhase
import com.fot.core.charts.ChartViewport
import com.fot.core.charts.engine.ChartGeometry
import com.fot.core.charts.engine.ChartTimePriceMapper
import com.fot.core.designsystem.fx.fxMoves
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.theme.FotTokens
import java.util.Locale
import kotlin.math.abs

/*
 * Running research above the bars: windows, trades, findings and one cursor for every part that works. Everything here
 * has its place from an event of an engine, and the bars below are never drawn again because of it.
 */

/** The colour of a part of Master AI. Its name always stands beside it. */
internal fun ResearchRole.color(t: FotTokens): Color = when (this) {
    ResearchRole.MASTER_AI -> t.colors.accent
    ResearchRole.STRUCTURE -> t.chart.structure
    ResearchRole.LEVELS -> t.colors.info
    ResearchRole.LIQUIDITY -> t.chart.cvd
    ResearchRole.PATTERNS -> t.colors.synthetic
    ResearchRole.MATH -> t.chart.vwap
    ResearchRole.RISK -> t.colors.warning
    ResearchRole.VALIDATION -> t.colors.positive
}

/** The way of one cursor from its last place to the next one, in time and price, so it stays right when the chart moves. */
internal class CursorMotion(private val moveMs: Int) {
    private class Way(val fromTime: Double, val fromPrice: Double, val toTime: Long, val toPrice: Double, val start: Long)
    private val ways = HashMap<ResearchRole, Way>()

    fun forget(keep: Set<ResearchRole>) { ways.keys.retainAll(keep) }

    /** Time and price at [now]. A new cursor stands at its place at once. */
    fun at(role: ResearchRole, time: Long, price: Double, now: Long): Pair<Long, Double> {
        val before = ways[role]
        if (before == null || moveMs <= 0) { ways[role] = Way(time.toDouble(), price, time, price, now); return time to price }
        val here = place(before, now)
        if (before.toTime != time || before.toPrice != price) ways[role] = Way(here.first, here.second, time, price, now)
        return place(ways.getValue(role), now).let { it.first.toLong() to it.second }
    }

    private fun place(w: Way, now: Long): Pair<Double, Double> {
        val part = ((now - w.start).toFloat() / moveMs).coerceIn(0f, 1f).let { 1f - (1f - it) * (1f - it) }.toDouble()
        return w.fromTime + (w.toTime - w.fromTime) * part to w.fromPrice + (w.toPrice - w.fromPrice) * part
    }
}

/** Draws [live] on the chart of [market]. The layer is drawn again when [view], the bars in view, changes. */
@Composable
internal fun LiveLayer(live: LiveResearch, frame: ChartFrame, view: ChartViewport, market: LiveMarket, textPx: Float, marks: List<AnswerMark> = emptyList()) {
    val t = FotTheme.tokens
    val moves = fxMoves()
    val motion = remember(moves) { CursorMotion(if (moves) t.fx.time.cursorMs else 0) }
    var now by remember { mutableLongStateOf(0L) }
    val roles by remember(live) { derivedStateOf { live.cursors.map { it.role } } }
    LaunchedEffect(roles.isNotEmpty(), moves) { while (roles.isNotEmpty() && moves) now = withFrameMillis { it } }
    val about = if (roles.isEmpty()) "" else "Works on the chart: " + roles.joinToString { it.label }
    Spacer(Modifier.fillMaxSize().graphicsLayer().testTag("chart_live_layer").semantics { contentDescription = about }.drawBehind {
        val scene = live.scene ?: return@drawBehind
        val s = live.settings
        if (!s.liveView || !market.sameAs(scene.market)) return@drawBehind
        val g = frame.geometry ?: return@drawBehind
        val mapper = frame.mapper ?: return@drawBehind
        if (g.candles.isEmpty() || view.visibleCount <= 0) return@drawBehind
        val plot = g.plot
        clipRect(plot.left, plot.top, plot.right, plot.bottom) {
            if (s.windows) drawWindows(scene, g, mapper, t, textPx)
            // A finding that has a number needs no second frame.
            if (s.findings) scene.marks.filterNot { m -> marks.any { it.place.timeMs == m.fromMs && it.place.price == m.price } }.takeLast(MARKS).let { list -> list.forEachIndexed { i, m -> drawMark(m, mapper, t, textPx, named = i >= list.size - NAMED_MARKS) } }
            if (s.trades) drawTrades(scene, g, mapper, t, textPx)
            scene.test?.takeIf { !it.done && scene.state == RunState.RUNNING }?.let { test ->
                val x = mapper.xForTime(test.atMs)
                drawLine(t.colors.textMuted.copy(alpha = 0.7f), Offset(x, plot.top), Offset(x, plot.bottom), density)
            }
        }
        if (live.cursors.isNotEmpty()) drawCursors(live.cursors, g, mapper, motion, if (moves) now else 0L, s.cursorColors, t, textPx)
    })
}

/** Training bars and test bars of the window that runs, and the result of the ones before it along the lower edge. */
private fun DrawScope.drawWindows(scene: LiveScene, g: ChartGeometry, mapper: ChartTimePriceMapper, t: FotTokens, textPx: Float) {
    val plot = g.plot
    fun band(from: Long, to: Long, color: Color, name: String) {
        val a = mapper.xForTime(from).coerceIn(plot.left, plot.right)
        val b = mapper.xForTime(to).coerceIn(plot.left, plot.right)
        if (b - a < 1f) return
        drawRect(color.copy(alpha = 0.08f), Offset(a, plot.top), Size(b - a, plot.height))
        drawLine(color.copy(alpha = 0.8f), Offset(a, plot.top), Offset(a, plot.bottom), density)
        drawRect(color.copy(alpha = 0.8f), Offset(a, plot.top), Size(b - a, 2f * density))
        if (ChartText.width(name, color.toArgb(), textPx) < b - a) drawLabel(name, a + 4f * density, plot.top + textPx + 4f * density, color, textPx)
    }
    scene.window?.let { w ->
        band(w.trainFromMs, w.trainToMs, t.colors.info, "${if (w.fixed) "Before" else "Training"} ${w.number}/${w.count}")
        // The bars between the two parts are left out on purpose, so the gap stays without a colour.
        band(w.testFromMs, w.testToMs, t.colors.accent, if (w.phase == WindowPhase.TRAINING) "Test, not seen yet" else "Test, frozen ${w.version}")
    }
    scene.windows.forEach { w -> drawResult(w, mapper, plot.bottom, t) }
}

private fun DrawScope.drawResult(w: LiveWindow, mapper: ChartTimePriceMapper, bottom: Float, t: FotTokens) {
    val a = mapper.xForTime(w.testFromMs)
    val b = mapper.xForTime(w.testToMs)
    val r = w.result
    val color = if (r == null || w.phase == WindowPhase.NOT_TESTED) t.colors.unknown else if (r > 0) t.colors.positive else t.colors.negative
    drawRect(color.copy(alpha = 0.85f), Offset(a, bottom - 4f * density), Size((b - a - density).coerceAtLeast(density), 4f * density))
}

private fun DrawScope.drawTrades(scene: LiveScene, g: ChartGeometry, mapper: ChartTimePriceMapper, t: FotTokens, textPx: Float) {
    val plot = g.plot
    val end = scene.test?.atMs ?: return
    val seen = scene.trades.filter { mapper.xForTime(it.exitMs ?: end) >= plot.left && mapper.xForTime(it.entryMs) <= plot.right }
    val named = g.barWidth > 3f * density
    seen.forEachIndexed { i, trade ->
        val color = (trade.r?.let { it > 0 } ?: trade.long).let { if (it) t.chart.upCandle else t.chart.downCandle }
        val from = Offset(mapper.xForTime(trade.entryMs), mapper.yForPrice(trade.entry))
        drawSide(from, trade.long, color)
        val exit = trade.exit
        if (exit != null && trade.exitMs != null) {
            val to = Offset(mapper.xForTime(trade.exitMs!!), mapper.yForPrice(exit))
            drawLine(color, from, to, 1.4f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f * density, 3f * density)))
            drawCircle(color, 2.6f * density, to)
            if (named && i >= seen.size - NAMED_TRADES) drawLabel(String.format(Locale.ROOT, "%+.1f R", trade.r ?: 0.0), to.x + 4f * density, to.y - 4f * density, color, textPx)
        } else {
            val x = mapper.xForTime(end)
            fun level(price: Double?, tone: Color) { if (price != null) mapper.yForPrice(price).let { y -> drawLine(tone, Offset(from.x, y), Offset(x, y), 1.4f * density) } }
            level(trade.stop, t.colors.negative)
            level(trade.target, t.colors.positive)
            drawLine(color, from, Offset(x, from.y), density)
        }
    }
}

/** A long points up from below its price, a short down from above it. */
private fun DrawScope.drawSide(at: Offset, long: Boolean, color: Color) {
    val r = 5f * density
    val s = if (long) 1f else -1f
    drawPath(Path().apply { moveTo(at.x, at.y + s * 2f * density); lineTo(at.x - r, at.y + s * (2f * density + r * 1.6f)); lineTo(at.x + r, at.y + s * (2f * density + r * 1.6f)); close() }, color)
}

private fun DrawScope.drawMark(m: LiveMark, mapper: ChartTimePriceMapper, t: FotTokens, textPx: Float, named: Boolean) {
    // A drawing of Master AI is an object of the chart itself; a second frame around it would only hide it.
    if (m.kind == ResearchEventKind.DRAWING_CREATED || m.kind == ResearchEventKind.DRAWING_UPDATED) return
    val price = m.price ?: return
    val failed = m.kind == ResearchEventKind.FAILURE_DETECTED
    val color = if (failed) t.colors.negative else m.role.color(t)
    val a = mapper.xForTime(m.fromMs)
    val b = mapper.xForTime(m.toMs)
    val y1 = mapper.yForPrice(price)
    val y2 = m.toPrice?.let(mapper::yForPrice) ?: y1
    val pad = 4f * density
    if (failed) {
        val at = Offset(b, y2)
        drawLine(color, at - Offset(pad, pad), at + Offset(pad, pad), 1.8f * density)
        drawLine(color, at + Offset(-pad, pad), at + Offset(pad, -pad), 1.8f * density)
    } else {
        drawRoundRect(color.copy(alpha = 0.9f), Offset(minOf(a, b) - pad, minOf(y1, y2) - pad), Size(abs(b - a) + 2 * pad, abs(y2 - y1) + 2 * pad), CornerRadius(pad), Stroke(1.2f * density))
    }
    if (named && m.text.isNotEmpty()) drawLabel(m.text.take(48), minOf(a, b), minOf(y1, y2) - pad - 3f * density, color, textPx)
}

private fun DrawScope.drawCursors(all: List<ResearchCursor>, g: ChartGeometry, mapper: ChartTimePriceMapper, motion: CursorMotion, now: Long, colors: CursorColors, t: FotTokens, textPx: Float) {
    val plot = g.plot
    motion.forget(all.map { it.role }.toSet())
    val pad = 4f * density
    class Tip(val cursor: ResearchCursor, val at: Offset, val inView: Boolean, val color: Color, val text: String)
    val tips = all.map { c ->
        // Work on a time only stands at the close of that bar.
        val price = c.price ?: g.series.let { bars -> bars[(bars.binarySearchBy(c.timeMs) { it.openTimeEpochMs }).let { if (it >= 0) it else -it - 2 }.coerceIn(0, bars.lastIndex)].close }
        val (time, y) = motion.at(c.role, c.timeMs, price, now)
        val raw = Offset(mapper.xForTime(time), mapper.yForPrice(y))
        val at = Offset(raw.x.coerceIn(plot.left, plot.right), raw.y.coerceIn(plot.top, plot.bottom))
        val color = if (colors == CursorColors.ONE) t.colors.accent else c.role.color(t)
        Tip(c, at, abs(raw.x - at.x) < 1f && abs(raw.y - at.y) < 1f, color, if (c.state == CursorState.WAITING) "${c.role.label} waits" else c.role.label)
    }
    val high = textPx + 2 * pad
    val boxes = CursorLabels.place(tips.map { it.at.x - plot.left to it.at.y - plot.top }, tips.map { ChartText.width(it.text, t.colors.canvas.toArgb(), textPx) + 2 * pad to high }, plot.width, plot.height, 9f * density)
    tips.zip(boxes) { tip, box ->
        // Work outside the view stands at the edge that leads to it, and pale.
        val alpha = if (!tip.inView) 0.45f else if (tip.cursor.state == CursorState.WAITING) 0.7f else 1f
        drawPointer(tip.at, tip.color.copy(alpha = alpha), t.colors.canvas.copy(alpha = alpha))
        drawRoundRect(tip.color.copy(alpha = alpha), Offset(plot.left + box.left, plot.top + box.top), Size(box.width, box.height), CornerRadius(pad))
        drawLabel(tip.text, plot.left + box.left + pad, plot.top + box.top + box.height - pad * 1.4f, t.colors.canvas, textPx)
    }
}

/** An arrow with its tip exactly at [at]. */
internal fun DrawScope.drawPointer(at: Offset, color: Color, edge: Color) {
    val u = density
    val arrow = Path().apply { moveTo(at.x, at.y); lineTo(at.x + 3.6f * u, at.y + 13f * u); lineTo(at.x + 6.4f * u, at.y + 7.6f * u); lineTo(at.x + 12f * u, at.y + 5.4f * u); close() }
    drawPath(arrow, color)
    drawPath(arrow, edge, style = Stroke(u, join = StrokeJoin.Round))
}

private const val MARKS = 24
private const val NAMED_MARKS = 3
private const val NAMED_TRADES = 6
