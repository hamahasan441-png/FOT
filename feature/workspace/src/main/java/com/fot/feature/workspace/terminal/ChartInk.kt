package com.fot.feature.workspace.terminal

import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.fot.core.charts.drawing.DrawingObject
import com.fot.core.charts.engine.ChartGeometry
import com.fot.core.charts.engine.ChartPlot
import com.fot.core.charts.engine.ChartTimePriceMapper
import com.fot.core.charts.ink.DrawingInk
import com.fot.core.charts.ink.InkTone
import com.fot.core.charts.ink.PenTime
import com.fot.core.designsystem.fx.toPath
import com.fot.core.designsystem.theme.FotColors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Colours and widths of one drawing. */
internal class InkLook(val own: Color, private val colors: FotColors, val width: Float, val fillAlpha: Float, val textPx: Float) {
    fun tone(t: InkTone): Color = when (t) {
        InkTone.OWN -> own
        InkTone.TEXT -> colors.textPrimary
        InkTone.INFO -> colors.info
        InkTone.DANGER -> colors.danger
        InkTone.BULL -> colors.bull
    }

    companion object {
        fun of(obj: DrawingObject, colors: FotColors, density: Float, textPx: Float) = InkLook(
            own = colors.colorForToken(obj.style.colorToken), colors = colors, width = obj.style.lineWidth * density,
            fillAlpha = obj.style.fillAlpha.coerceIn(0.03f, 0.5f), textPx = textPx,
        )
    }
}

private const val TEXT_STEPS = 6f

/** Draws the part [done] of a drawing. 1 is the drawing as it stays. The caller clips to the plot. */
internal fun DrawScope.drawInk(ink: DrawingInk, look: InkLook, done: Float = 1f, alpha: Float = 1f) {
    val open = PenTime.area(done)
    if (open > 0f) ink.areas.forEach { area ->
        val corners = area.unfolded(open)
        val path = Path().apply {
            moveTo(corners[0], corners[1])
            for (i in 2 until corners.size step 2) lineTo(corners[i], corners[i + 1])
            close()
        }
        drawPath(path, look.tone(area.tone).copy(alpha = (area.alpha ?: look.fillAlpha) * open * alpha))
    }
    ink.strokes.forEachIndexed { i, stroke ->
        val path = (stroke.path.piece(0f, PenTime.line(done, i, ink.strokes.size)) ?: return@forEachIndexed).toPath()
        val color = look.tone(stroke.tone)
        val width = if (stroke.hair) 1f else look.width
        drawPath(path, color.copy(alpha = color.alpha * stroke.alpha * alpha), style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = if (stroke.dashed) dashed() else null))
    }
    // In steps, because each colour of a text needs a paint of its own.
    val shown = (PenTime.text(done) * alpha * TEXT_STEPS).roundToInt() / TEXT_STEPS
    if (shown > 0f) ink.texts.forEach { t -> drawLabel(t.text, t.x, t.y, look.tone(t.tone).copy(alpha = shown), look.textPx) }
}

/** The corners of a selected drawing, where a finger can take them. */
internal fun DrawScope.drawHandles(ink: DrawingInk, look: InkLook, colors: FotColors) {
    for (i in 0 until ink.anchors.size / 2) {
        val at = Offset(ink.anchors[2 * i], ink.anchors[2 * i + 1])
        drawCircle(colors.canvas, 6f * density, at)
        drawCircle(look.own, 6f * density, at, style = Stroke(1.8f * density))
    }
}

internal fun inkOf(obj: DrawingObject, mapper: ChartTimePriceMapper, geometry: ChartGeometry, density: Float, precision: Int, tickSize: Double?): DrawingInk? =
    DrawingInk.of(obj, mapper, geometry, density, price = { formatPrice(it, precision, tickSize) }, number = ::fixed)

/** How bars look. All bars of a direction share one paint. */
internal class BarLook {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Bodies and wicks. [hollow] is the ground colour that fills hollow bodies. */
    fun candles(scope: DrawScope, g: ChartGeometry, bull: Color, bear: Color, hollow: Color?) = with(scope) {
        val canvas = drawContext.canvas.nativeCanvas
        val rising = bull.toArgb()
        val falling = bear.toArgb()
        val body = (g.barWidth * 0.66f).coerceAtLeast(1.2f).coerceAtMost(16f * density)
        val wick = 1.1f * density
        paint.strokeWidth = 1.2f * density
        paint.style = Paint.Style.FILL
        g.candles.forEachIndexed { i, c ->
            paint.color = if (c.close >= c.open) rising else falling
            val x = g.xForVisible(i)
            val high = g.yForPrice(c.high)
            canvas.drawRect(x - wick / 2f, high, x + wick / 2f, max(g.yForPrice(c.low), high + 1f), paint)
            val top = min(g.yForPrice(c.open), g.yForPrice(c.close))
            val height = abs(g.yForPrice(c.close) - g.yForPrice(c.open)).coerceAtLeast(1f)
            if (hollow == null) canvas.drawRect(x - body / 2f, top, x + body / 2f, top + height, paint) else {
                drawRect(hollow, Offset(x - body / 2f, top), Size(body, height))
                paint.style = Paint.Style.STROKE
                canvas.drawRect(x - body / 2f, top, x + body / 2f, top + height, paint)
                paint.style = Paint.Style.FILL
            }
        }
    }

    /** The volume of each bar in its pane. The highest bar in view fills it. */
    fun volume(scope: DrawScope, g: ChartGeometry, plot: ChartPlot, bull: Color, bear: Color) = with(scope) {
        val most = g.candles.maxOfOrNull { it.volume }?.takeIf { it > 0.0 } ?: 1.0
        val canvas = drawContext.canvas.nativeCanvas
        val rising = bull.copy(alpha = 0.55f).toArgb()
        val falling = bear.copy(alpha = 0.55f).toArgb()
        paint.style = Paint.Style.FILL
        g.candles.forEachIndexed { i, c ->
            val height = ((c.volume / most) * plot.height).toFloat().coerceAtLeast(0.5f)
            val left = plot.left + i * g.barWidth + g.barWidth * 0.2f
            paint.color = if (c.close >= c.open) rising else falling
            canvas.drawRect(left, plot.bottom - height, left + g.barWidth * 0.6f, plot.bottom, paint)
        }
    }
}

/** The close as a line, for charts that show closes only. */
internal fun DrawScope.drawCloseLine(path: Path, color: Color) = drawPath(path, color, style = Stroke(width = 1.6f * density, cap = StrokeCap.Round, join = StrokeJoin.Round))
