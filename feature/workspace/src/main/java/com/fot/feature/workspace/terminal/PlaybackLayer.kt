package com.fot.feature.workspace.terminal

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.fot.core.autonomous.live.CursorLabels
import com.fot.core.charts.ChartViewport
import com.fot.core.designsystem.theme.FotTheme

/** Who works at a place of a run. The cursor on the chart carries this name. */
internal fun workerOf(kind: PlayKind, f: PlayFrame): String = if (f.learning) "Learner" else if (kind == PlayKind.WALK_FORWARD) "Tester" else "Engine"

/**
 * A run that plays, above the bars: the learning and the unseen part of its window, the line of the last known bar, and a
 * cursor at the place where the engine worked. What comes after that line is not on the chart at all.
 */
@Composable
internal fun PlaybackLayer(player: RunPlayer, frame: ChartFrame, view: ChartViewport, textPx: Float) {
    val t = FotTheme.tokens
    val run = player.run
    val f = player.frame
    val worker = workerOf(run.kind, f)
    val doing = if (f.learning) "${f.tried} of ${run.legs[f.leg].tries.size}" else f.step.label
    Spacer(Modifier.fillMaxSize().graphicsLayer().testTag("chart_playback_layer").semantics { contentDescription = "$worker: $doing" }.drawBehind {
        val g = frame.geometry ?: return@drawBehind
        val mapper = frame.mapper ?: return@drawBehind
        if (g.candles.isEmpty() || view.visibleCount <= 0) return@drawBehind
        val plot = g.plot
        val half = g.barWidth / 2
        val now = mapper.xForTime(run.openMs(f.bar)) + half
        clipRect(plot.left, plot.top, plot.right, plot.bottom) {
            if (run.kind == PlayKind.WALK_FORWARD) {
                fun left(bar: Int) = mapper.xForTime(run.openMs(bar)) - half
                run.legs.forEachIndexed { n, leg ->
                    val report = leg.report?.takeIf { leg.tested }
                    if (n == f.leg) {
                        band(left(leg.learnFrom), left(leg.learnTo) + g.barWidth, t.colors.info, "Learning ${n + 1}/${run.legs.size}", plot.left, plot.right, plot.top, plot.height, textPx)
                        if (report != null && !f.learning) band(left(report.startIndex), now, t.colors.accent, "Unseen bars", plot.left, plot.right, plot.top, plot.height, textPx)
                    }
                    run.windowResult(n, f.at)?.let { r ->
                        val from = left(report!!.startIndex)
                        val color = if (r > 0) t.colors.positive else if (r < 0) t.colors.negative else t.colors.unknown
                        val to = left(report.endIndex) + g.barWidth
                        drawRect(color, Offset(from, plot.bottom - 4 * density), Size((to - from - density).coerceAtLeast(density), 4 * density))
                        val text = "${n + 1}: ${RunPlayback.percent(r)}"
                        if (ChartText.width(text, color.toArgb(), textPx) < to - from) drawLabel(text, from + 4 * density, plot.bottom - 8 * density, color, textPx)
                    }
                }
            }
            if (now < plot.right) {
                drawRect(t.colors.surfaceRaised.copy(alpha = 0.5f), Offset(now, plot.top), Size(plot.right - now, plot.height))
                drawRect(t.colors.textSecondary, Offset(now, plot.top), Size(density, plot.height))
                val text = "Not known yet"
                if (ChartText.width(text, t.colors.textSecondary.toArgb(), textPx) + 8 * density < plot.right - now) drawLabel(text, now + 4 * density, plot.top + plot.height / 2, t.colors.textSecondary, textPx)
            }
        }
        val tip = Offset(mapper.xForTime(run.openMs(f.bar)), mapper.yForPrice(f.price))
        // A cursor points only at a bar that is in view.
        if (tip.x < plot.left || tip.x > plot.right) return@drawBehind
        val at = Offset(tip.x, tip.y.coerceIn(plot.top, plot.bottom))
        val color = if (f.learning) t.colors.info else t.colors.accent
        val pad = 4 * density
        val text = "$worker · $doing"
        val box = CursorLabels.place(listOf(at.x - plot.left to at.y - plot.top), listOf(ChartText.width(text, t.colors.canvas.toArgb(), textPx) + 2 * pad to textPx + 2 * pad), plot.width, plot.height, 9 * density).single()
        drawPointer(at, color, t.colors.canvas)
        drawRoundRect(color, Offset(plot.left + box.left, plot.top + box.top), Size(box.width, box.height), CornerRadius(pad))
        drawLabel(text, plot.left + box.left + pad, plot.top + box.top + box.height - pad * 1.4f, t.colors.canvas, textPx)
    })
}

private fun DrawScope.band(from: Float, to: Float, color: Color, name: String, left: Float, right: Float, top: Float, height: Float, textPx: Float) {
    val a = from.coerceIn(left, right)
    val b = to.coerceIn(left, right)
    if (b - a < 1f) return
    drawRect(color.copy(alpha = 0.08f), Offset(a, top), Size(b - a, height))
    drawRect(color, Offset(a, top), Size(b - a, 2 * density))
    if (ChartText.width(name, color.toArgb(), textPx) < b - a) drawLabel(name, a + 4 * density, top + textPx + 4 * density, color, textPx)
}
