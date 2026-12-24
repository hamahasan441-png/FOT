package com.fot.core.charts.ink

import com.fot.core.charts.drawing.DrawingAnchor
import com.fot.core.charts.drawing.DrawingMath
import com.fot.core.charts.drawing.DrawingObject
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.charts.engine.ChartGeometry
import com.fot.core.charts.engine.ChartTimePriceMapper
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Colour of a part of a drawing. The theme gives it a value. */
enum class InkTone { OWN, TEXT, INFO, DANGER, BULL }

/** [hair] is a line of one pixel. Other lines have the width that the owner chose. */
class InkStroke(val path: InkPath, val tone: InkTone = InkTone.OWN, val alpha: Float = 1f, val hair: Boolean = false, val dashed: Boolean = false)

/** A filled shape ([corners] holds x and y in turns). Without [alpha] it has the one of the drawing. */
class InkArea(val corners: FloatArray, val tone: InkTone = InkTone.OWN, val alpha: Float? = null) {
    /** The shape while it unfolds from its middle line. After the whole way (1) it is the shape itself. */
    fun unfolded(part: Float): FloatArray {
        if (part >= 1f) return corners
        var low = Float.MAX_VALUE
        var high = -Float.MAX_VALUE
        for (i in 1 until corners.size step 2) { low = min(low, corners[i]); high = max(high, corners[i]) }
        val middle = (low + high) / 2f
        return FloatArray(corners.size) { if (it % 2 == 0) corners[it] else middle + (corners[it] - middle) * part.coerceAtLeast(0f) }
    }
}

class InkText(val text: String, val x: Float, val y: Float, val tone: InkTone = InkTone.OWN)

/**
 * How one drawing looks on the screen: its lines, areas and texts in pixels. The chart draws all of it. While a
 * drawing is made, the pen of light draws parts of the same lines, so it can only end in the drawing that stays.
 */
class DrawingInk(val strokes: List<InkStroke>, val areas: List<InkArea> = emptyList(), val texts: List<InkText> = emptyList(), /** Corners that the owner or Master AI chose, x and y in turns. */ val anchors: FloatArray = FloatArray(0)) {

    companion object {
        /** Null when the drawing is hidden or nothing of it is in view. [price] and [number] write a value as the chart does. */
        fun of(obj: DrawingObject, mapper: ChartTimePriceMapper, geometry: ChartGeometry, density: Float, price: (Double) -> String, number: (Double, Int) -> String): DrawingInk? {
            if (obj.hidden) return null
            val plot = geometry.plot
            fun x(a: DrawingAnchor) = mapper.xForAnchor(a.timeMs)
            fun y(a: DrawingAnchor) = mapper.yForPrice(a.price)
            val at = FloatArray(obj.anchors.size * 2) { if (it % 2 == 0) x(obj.anchors[it / 2]) else y(obj.anchors[it / 2]) }
            val strokes = ArrayList<InkStroke>()
            val areas = ArrayList<InkArea>()
            val texts = ArrayList<InkText>()

            fun label(text: String, px: Float, py: Float) { if (text.isNotBlank()) texts += InkText(text, px + 4f * density, py - 4f * density) }

            /** Adds the parts of a line that are in the plot. Returns where the first of them begins. */
            fun line(vararg xy: Float, alpha: Float = 1f, hair: Boolean = false, dashed: Boolean = false, tone: InkTone = InkTone.OWN): Pair<Float, Float>? {
                val run = ArrayList<Float>()
                var first: Pair<Float, Float>? = null
                fun end() { if (run.size >= 4) strokes += InkStroke(InkPath(run.toFloatArray()), tone, alpha, hair, dashed); run.clear() }
                for (i in 0 until xy.size / 2 - 1) {
                    val part = plot.clip(xy[2 * i], xy[2 * i + 1], xy[2 * i + 2], xy[2 * i + 3])
                    if (part == null) { end(); continue }
                    if (first == null) first = part[0] to part[1]
                    // A corner outside the plot breaks the line in two.
                    if (run.isNotEmpty() && (abs(run[run.size - 2] - part[0]) > JOIN_PX || abs(run.last() - part[1]) > JOIN_PX)) end()
                    if (run.isEmpty()) { run += part[0]; run += part[1] }
                    run += part[2]; run += part[3]
                }
                end()
                return first
            }
            fun box(left: Float, top: Float, right: Float, bottom: Float, tone: InkTone, alpha: Float?) {
                val l = left.coerceIn(plot.left, plot.right)
                val r = right.coerceIn(plot.left, plot.right)
                val t = top.coerceIn(plot.top, plot.bottom)
                val b = bottom.coerceIn(plot.top, plot.bottom)
                areas += InkArea(floatArrayOf(l, t, r, t, r, b, l, b), tone, alpha)
            }
            /** True when a box between two points reaches into the plot. */
            fun inView(x0: Float, y0: Float, x1: Float, y1: Float) =
                max(x0, x1) >= plot.left && min(x0, x1) <= plot.right && max(y0, y1) >= plot.top && min(y0, y1) <= plot.bottom

            val ax = at[0]
            val ay = at[1]
            val two = obj.anchors.size >= 2
            val bx = if (two) at[2] else ax
            val by = if (two) at[3] else ay
            val three = obj.anchors.size >= 3
            val cx = if (three) at[4] else ax
            val cy = if (three) at[5] else ay
            when (obj.tool) {
                DrawingTool.HORIZONTAL_LINE -> if (ay in plot.top..plot.bottom) {
                    line(plot.left, ay, plot.right, ay, dashed = true)
                    label(obj.label.ifBlank { price(obj.anchors[0].price) }, plot.left, ay)
                }
                DrawingTool.VERTICAL_LINE -> if (ax in plot.left..plot.right) {
                    line(ax, plot.top, ax, plot.bottom, dashed = true)
                    label(obj.label, ax, plot.top + 14f * density)
                }
                DrawingTool.TRENDLINE, DrawingTool.PATH -> if (two) line(*at, dashed = obj.style.dashed)?.let { label(obj.label, it.first, it.second) }
                DrawingTool.EXTENDED_LINE, DrawingTool.RAY -> if (two) {
                    val dx = bx - ax
                    val dy = by - ay
                    val start = if (abs(dx) < 0.01f) line(ax, plot.top, ax, plot.bottom) else {
                        val toLeft = (plot.left - ax) / dx
                        val toRight = (plot.right - ax) / dx
                        val (t0, t1) = if (dx > 0) toLeft to toRight else toRight to toLeft
                        val from = if (obj.tool == DrawingTool.RAY) max(t0, 0f) else t0
                        if (t1 >= from) line(ax + dx * from, ay + dy * from, ax + dx * t1, ay + dy * t1) else null
                    }
                    start?.let { if (inView(ax, ay, ax, ay)) label(obj.label, ax, ay) else label(obj.label, it.first, it.second) }
                }
                DrawingTool.PARALLEL_CHANNEL -> if (three) {
                    val dx = cx + (bx - ax)
                    val dy = cy + (by - ay)
                    areas += InkArea(floatArrayOf(ax, ay, bx, by, dx, dy, cx, cy))
                    val first = line(ax, ay, bx, by)
                    val second = line(cx, cy, dx, dy)
                    line(ax, ay, cx, cy, alpha = 0.5f, hair = true, dashed = true)
                    (first ?: second)?.let { label(obj.label, it.first, it.second) }
                }
                DrawingTool.RECTANGLE, DrawingTool.PRICE_ZONE -> if (two && inView(ax, ay, bx, by)) {
                    val left = min(ax, bx)
                    val right = max(ax, bx)
                    val top = min(ay, by)
                    val bottom = max(ay, by)
                    box(left, top, right, bottom, InkTone.OWN, null)
                    line(left, top, right, top, right, bottom, left, bottom, left, top, dashed = obj.tool == DrawingTool.PRICE_ZONE)
                    label(obj.label, left, top)
                }
                DrawingTool.FIBONACCI_RETRACEMENT, DrawingTool.FIBONACCI_EXTENSION -> if (two) {
                    val left = min(ax, bx)
                    val right = max(ax, bx) + if (obj.tool == DrawingTool.FIBONACCI_EXTENSION) abs(bx - ax) * 0.6f else 0f
                    line(ax, ay, bx, by, alpha = 0.5f, hair = true)
                    if (right >= plot.left && left <= plot.right) obj.fibLevels.forEach { level ->
                        val value = obj.anchors[0].price + (obj.anchors[1].price - obj.anchors[0].price) * level
                        val y = geometry.yForPrice(value)
                        if (y !in plot.top..plot.bottom) return@forEach
                        line(left, y, right, y, alpha = 0.85f, hair = true)
                        texts += InkText("${number(level, 3)}  ${price(value)}", left + 3f * density, y - 2f * density)
                    }
                    if (inView(ax, ay, bx, by)) label(obj.label, left, min(ay, by))
                }
                DrawingTool.FIBONACCI_FAN -> if (two) {
                    obj.fibLevels.forEach { level -> line(ax, ay, ax + (bx - ax) * level.toFloat(), ay + (by - ay) * level.toFloat(), alpha = 0.8f, hair = true) }
                    line(ax, ay, bx, by)?.let { label(obj.label, it.first, it.second) }
                }
                DrawingTool.TEXT_ANNOTATION -> if (inView(ax, ay, ax, ay)) {
                    texts += InkText(obj.label.ifBlank { "Note" }, ax + 4f * density, ay - 4f * density, InkTone.TEXT)
                    line(ax, ay, ax + 16f * density, ay - 16f * density)
                }
                DrawingTool.LONG_POSITION, DrawingTool.SHORT_POSITION -> if (three) {
                    val right = max(ax, max(bx, cx)) + 24f * density
                    val left = min(ax, right - 40f * density)
                    val riskTop = min(ay, by)
                    val rewardTop = min(ay, cy)
                    if (!inView(left, min(riskTop, rewardTop), right, max(max(ay, by), max(ay, cy)))) return null
                    box(left, riskTop, right, max(ay, by), InkTone.DANGER, 0.14f)
                    box(left, rewardTop, right, max(ay, cy), InkTone.BULL, 0.14f)
                    line(left, ay, right, ay, tone = InkTone.INFO)
                    line(left, by, right, by, hair = true, dashed = true, tone = InkTone.DANGER)
                    line(left, cy, right, cy, hair = true, dashed = true, tone = InkTone.BULL)
                    val ratio = DrawingMath.positionRiskReward(obj.tool, obj.anchors[0].price, obj.anchors[1].price, obj.anchors[2].price)?.riskRewardRatio ?: 0.0
                    texts += InkText("${if (obj.tool == DrawingTool.LONG_POSITION) "LONG" else "SHORT"} R:R ${number(ratio, 2)}", left + 4f * density, ay - 4f * density, InkTone.TEXT)
                    label(obj.label, left, min(riskTop, rewardTop))
                }
                DrawingTool.MEASUREMENT -> if (two && inView(ax, ay, bx, by)) {
                    line(ax, ay, bx, by, dashed = true)
                    val delta = obj.anchors[1].price - obj.anchors[0].price
                    val percent = if (obj.anchors[0].price != 0.0) delta / obj.anchors[0].price * 100.0 else 0.0
                    val hours = abs((obj.anchors[1].timeMs - obj.anchors[0].timeMs) / 3_600_000L)
                    texts += InkText("Δ ${price(delta)} (${number(percent, 2)}%) · ${hours}h", min(ax, bx), min(ay, by) - 6f * density, InkTone.TEXT)
                }
            }
            return if (strokes.isEmpty() && areas.isEmpty() && texts.isEmpty()) null else DrawingInk(strokes, areas, texts, at)
        }

        private const val JOIN_PX = 0.5f
    }
}
