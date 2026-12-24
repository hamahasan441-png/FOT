package com.fot.feature.workspace.terminal

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.fot.core.charts.drawing.DrawingObject
import com.fot.core.charts.engine.ChartGeometry
import com.fot.core.charts.engine.ChartPlot
import com.fot.core.charts.engine.ChartTimePriceMapper
import com.fot.core.charts.ink.DrawingInk
import com.fot.core.charts.ink.InkTone
import com.fot.core.charts.ink.PenTime
import com.fot.core.designsystem.fx.drawGlow
import com.fot.core.designsystem.fx.drawSpark
import com.fot.core.designsystem.fx.toPath
import com.fot.core.designsystem.theme.FotColors
import com.fot.core.designsystem.theme.FotFxTokens
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Colours, widths and light of one drawing. */
internal class InkLook(val own: Color, private val colors: FotColors, val width: Float, val fillAlpha: Float, val textPx: Float, val glow: Float) {
    fun tone(t: InkTone): Color = when (t) {
        InkTone.OWN -> own
        InkTone.TEXT -> colors.textPrimary
        InkTone.INFO -> colors.info
        InkTone.DANGER -> colors.danger
        InkTone.BULL -> colors.bull
    }

    companion object {
        /** [glow] 1 is the light of a selected drawing. The others have a soft one, and the high-contrast look has none. */
        fun of(obj: DrawingObject, colors: FotColors, density: Float, textPx: Float, fx: FotFxTokens, selected: Boolean) = InkLook(
            own = colors.colorForToken(obj.style.colorToken), colors = colors, width = obj.style.lineWidth * density,
            fillAlpha = obj.style.fillAlpha.coerceIn(0.03f, 0.5f), textPx = textPx, glow = fx.light * if (selected) 1f else 0.45f,
        )
    }
}

private const val TEXT_STEPS = 6f

/** Draws the part [done] of a drawing. 1 is the drawing as it stays. The caller clips to the plot. */
internal fun DrawScope.drawInk(ink: DrawingInk, look: InkLook, done: Float = 1f) {
    val open = PenTime.area(done)
    if (open > 0f) ink.areas.forEach { area ->
        val corners = area.unfolded(open)
        val path = Path().apply {
            moveTo(corners[0], corners[1])
            for (i in 2 until corners.size step 2) lineTo(corners[i], corners[i + 1])
            close()
        }
        val color = look.tone(area.tone)
        val alpha = (area.alpha ?: look.fillAlpha) * open
        val bounds = path.getBounds()
        // Glass: more colour at the top. The middle has the strength that the owner chose.
        if (look.glow > 0f && bounds.height > 1f) drawPath(path, Brush.verticalGradient(listOf(color.copy(alpha = min(1f, alpha * 1.45f)), color.copy(alpha = alpha * 0.55f)), bounds.top, bounds.bottom))
        else drawPath(path, color.copy(alpha = alpha))
    }
    ink.strokes.forEachIndexed { i, stroke ->
        val path = (stroke.path.piece(0f, PenTime.line(done, i, ink.strokes.size)) ?: return@forEachIndexed).toPath()
        val color = look.tone(stroke.tone)
        val width = if (stroke.hair) 1f else look.width
        if (!stroke.hair) drawGlow(path, color, width, look.glow)
        drawPath(path, color.copy(alpha = color.alpha * stroke.alpha), style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = if (stroke.dashed) dashed() else null))
    }
    // In steps, because each colour of a text needs a paint of its own.
    val shown = (PenTime.text(done) * TEXT_STEPS).roundToInt() / TEXT_STEPS
    if (shown > 0f) ink.texts.forEach { t -> drawLabel(t.text, t.x, t.y, look.tone(t.tone).copy(alpha = shown), look.textPx) }
}

/** The corners of a selected drawing as small jewels. */
internal fun DrawScope.drawJewels(ink: DrawingInk, look: InkLook, colors: FotColors, fx: FotFxTokens) {
    for (i in 0 until ink.anchors.size / 2) {
        val at = Offset(ink.anchors[2 * i], ink.anchors[2 * i + 1])
        val r = 6.5f * density
        if (fx.lit) drawCircle(Brush.radialGradient(listOf(look.own.copy(alpha = 0.6f), look.own.copy(alpha = 0f)), at, r * 2.6f), r * 2.6f, at)
        val gem = Path().apply { moveTo(at.x, at.y - r); lineTo(at.x + r, at.y); lineTo(at.x, at.y + r); lineTo(at.x - r, at.y); close() }
        drawPath(gem, colors.canvas)
        drawPath(gem, colors.focusRing, style = Stroke(1.6f * density, join = StrokeJoin.Round))
        drawCircle(look.own, radius = 2.6f * density, center = at)
    }
}

internal fun inkOf(obj: DrawingObject, mapper: ChartTimePriceMapper, geometry: ChartGeometry, density: Float, precision: Int, tickSize: Double?): DrawingInk? =
    DrawingInk.of(obj, mapper, geometry, density, price = { formatPrice(it, precision, tickSize) }, number = ::fixed)

/** A paint with one gradient from the top to the bottom of a plot. It is made again only when its place or its colours change. */
private class Shade {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var top = Float.NaN
    private var bottom = Float.NaN
    private var from = 0
    private var to = 0

    fun of(plot: ChartPlot, first: Color, last: Color): Paint {
        val a = first.toArgb()
        val b = last.toArgb()
        if (plot.top != top || plot.bottom != bottom || a != from || b != to) {
            top = plot.top; bottom = plot.bottom; from = a; to = b
            paint.shader = LinearGradient(0f, top, 0f, bottom, a, b, Shader.TileMode.CLAMP)
        }
        paint.style = Paint.Style.FILL
        return paint
    }
}

/**
 * How bars look. All bars of a direction share the gradient of the plot and one paint, so many bars cost no more
 * than plain ones. Without light a bar has its one plain colour.
 */
internal class BarLook {
    private val up = Shade()
    private val down = Shade()
    private val volumeUp = Shade()
    private val volumeDown = Shade()
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Bodies and wicks. [hollow] is the ground colour that fills hollow bodies. */
    fun candles(scope: DrawScope, g: ChartGeometry, bull: Color, bear: Color, star: Color, light: Float, hollow: Color?) = with(scope) {
        val canvas = drawContext.canvas.nativeCanvas
        fun shade(s: Shade, c: Color) = s.of(g.plot, lerp(c, star, 0.34f * light), lerp(c, Color.Black, 0.16f * light))
        val rising = shade(up, bull)
        val falling = shade(down, bear)
        val body = (g.barWidth * 0.66f).coerceAtLeast(1.2f).coerceAtMost(16f * density)
        val wick = 1.1f * density
        val outline = 1.2f * density
        g.candles.forEachIndexed { i, c ->
            val paint = if (c.close >= c.open) rising else falling
            val x = g.xForVisible(i)
            val high = g.yForPrice(c.high)
            canvas.drawRect(x - wick / 2f, high, x + wick / 2f, max(g.yForPrice(c.low), high + 1f), paint)
            val top = min(g.yForPrice(c.open), g.yForPrice(c.close))
            val height = abs(g.yForPrice(c.close) - g.yForPrice(c.open)).coerceAtLeast(1f)
            if (hollow == null) canvas.drawRect(x - body / 2f, top, x + body / 2f, top + height, paint) else {
                drawRect(hollow, Offset(x - body / 2f, top), Size(body, height))
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = outline
                canvas.drawRect(x - body / 2f, top, x + body / 2f, top + height, paint)
                paint.style = Paint.Style.FILL
            }
        }
        // A line of light on the left side of each body, when bodies are wide enough to have a side.
        if (light > 0f && hollow == null && body >= 5f * density) {
            edge.color = star.copy(alpha = 0.30f * light).toArgb()
            g.candles.forEachIndexed { i, c ->
                val height = abs(g.yForPrice(c.close) - g.yForPrice(c.open))
                if (height < 3f * density) return@forEachIndexed
                val left = g.xForVisible(i) - body / 2f
                val top = min(g.yForPrice(c.open), g.yForPrice(c.close))
                canvas.drawRect(left + density * 0.6f, top + density, left + density * 1.5f, top + height - density, edge)
            }
        }
    }

    /** The volume of each bar in its pane. The highest bar in view fills it. */
    fun volume(scope: DrawScope, g: ChartGeometry, plot: ChartPlot, bull: Color, bear: Color, light: Float) = with(scope) {
        val most = g.candles.maxOfOrNull { it.volume }?.takeIf { it > 0.0 } ?: 1.0
        val canvas = drawContext.canvas.nativeCanvas
        fun shade(s: Shade, c: Color) = s.of(plot, c.copy(alpha = 0.55f + 0.3f * light), c.copy(alpha = 0.55f - 0.25f * light))
        val rising = shade(volumeUp, bull)
        val falling = shade(volumeDown, bear)
        g.candles.forEachIndexed { i, c ->
            val height = ((c.volume / most) * plot.height).toFloat().coerceAtLeast(0.5f)
            val left = plot.left + i * g.barWidth + g.barWidth * 0.2f
            canvas.drawRect(left, plot.bottom - height, left + g.barWidth * 0.6f, plot.bottom, if (c.close >= c.open) rising else falling)
        }
    }
}

/** The close as a line of light, for charts that show closes only. */
internal fun DrawScope.drawCloseLine(path: Path, color: Color, last: Offset, fx: FotFxTokens) {
    drawGlow(path, color, 1.6f * density, fx.light * 0.8f)
    drawPath(path, color, style = Stroke(width = 1.6f * density, cap = StrokeCap.Round, join = StrokeJoin.Round))
    if (fx.lit) drawSpark(last, 2f * density, color, fx.star, 0.9f)
}

/** Soft lights in the ground of the plot. They are faint enough that every bar and every text keeps its contrast. */
internal fun DrawScope.drawPlotGround(plot: ChartPlot, fx: FotFxTokens) {
    if (!fx.lit) return
    val far = max(plot.width, plot.height).coerceAtLeast(1f)
    fun soft(color: Color, alpha: Float, x: Float, y: Float) {
        val at = Offset(plot.left + plot.width * x, plot.top + plot.height * y)
        drawRect(Brush.radialGradient(listOf(color.copy(alpha = alpha), color.copy(alpha = 0f)), at, far * 0.75f), Offset(plot.left, plot.top), Size(plot.width, plot.height))
    }
    soft(fx.violet, 0.085f, 0f, 0f)
    soft(fx.gold, 0.045f, 1f, 1f)
}

/** A small star where two lines of the grid cross. */
internal fun DrawScope.drawGridStars(xs: List<Float>, ys: List<Float>, fx: FotFxTokens) {
    if (!fx.lit || xs.isEmpty() || ys.isEmpty()) return
    drawPoints(xs.flatMap { x -> ys.map { y -> Offset(x, y) } }, PointMode.Points, fx.star.copy(alpha = 0.22f), strokeWidth = 1.8f * density, cap = StrokeCap.Round)
}
