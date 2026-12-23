package com.fot.feature.workspace.terminal

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import com.fot.core.charts.ChartViewport
import com.fot.core.charts.activity.ActivityKind
import com.fot.core.charts.drawing.DrawingObject
import com.fot.core.charts.engine.ChartGeometry
import com.fot.core.charts.engine.ChartPlot
import com.fot.core.charts.engine.ChartTimePriceMapper
import com.fot.core.charts.ink.DrawingInk
import com.fot.core.charts.ink.InkPath
import com.fot.core.charts.ink.Light
import com.fot.core.charts.ink.PenTime
import com.fot.core.designsystem.fx.drawComet
import com.fot.core.designsystem.fx.drawCometAround
import com.fot.core.designsystem.fx.drawInk
import com.fot.core.designsystem.fx.drawRipple
import com.fot.core.designsystem.fx.drawSpark
import com.fot.core.designsystem.fx.fxMoves
import com.fot.core.designsystem.fx.rememberFxLoop
import com.fot.core.designsystem.theme.FotFxTokens
import com.fot.core.designsystem.theme.FotSoftLanding
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.agent.ChartDrawingTools
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * The lights above the chart (V5-DEC-09). They lie in a layer of their own, so a movement never draws the bars again.
 * They take every place from the last picture of the chart: a light can stand only where a bar, a price or a line of
 * a drawing is. No light changes a price, a bar or a drawing.
 */

/** What the chart drew last. The chart writes it while it draws, and the lights read it in the same frame. */
internal class ChartFrame {
    var geometry: ChartGeometry? = null
    var mapper: ChartTimePriceMapper? = null
    var subPlots: List<ChartPlot> = emptyList()
    var volumePlot: ChartPlot? = null
}

/**
 * What changed on the chart and the owner did not see yet: a light draws each new drawing and indicator once, and a
 * drawing that was taken away breaks into sparks. This is not stored: after a restart everything on the chart is known.
 */
@Stable
class ChartNews {
    private val waiting = mutableStateListOf<String>()
    private val left = mutableStateListOf<DrawingObject>()

    /** Drawings that are not on the chart any more. */
    val gone: List<DrawingObject> get() = left

    fun add(id: String) { if (id !in waiting) { if (waiting.size >= MOST) waiting.removeAt(0); waiting.add(id) } }
    fun leave(drawing: DrawingObject) { waiting.remove(drawing.id); if (!drawing.hidden) { if (left.size >= MOST) left.removeAt(0); left.add(drawing) } }
    /** The light has shown [ids]. */
    fun seen(ids: Collection<String>) {
        if (waiting.any { it in ids }) waiting.removeAll(ids.toSet())
        if (left.any { leaving(it) in ids }) left.removeAll { leaving(it) in ids }
    }
    operator fun contains(id: String) = id in waiting

    companion object {
        private const val MOST = 200
        fun indicator(pane: Int, id: String) = "indicator:$pane:$id"
        internal fun leaving(drawing: DrawingObject) = "gone:${drawing.id}"
    }
}

/** Something that a light shows now for [ms] milliseconds. [id] is its name in [ChartNews]. */
internal class Making(val id: String, val ms: Int)

/** Progress of everything that is being made, from 0 to 1. It is read only while drawing. */
internal class MakingClock(private val nextMs: Int) {
    private val starts = HashMap<String, Long>()
    private var now by mutableLongStateOf(0L)

    fun done(item: Making): Float {
        val time = now
        return ((time - (starts[item.id] ?: return 0f)).toFloat() / item.ms).coerceIn(0f, 1f)
    }

    /** One frame. New items begin one after the other. Returns the items that are whole. */
    fun frame(timeMs: Long, items: List<Making>): List<String> {
        starts.keys.retainAll(items.map { it.id }.toSet())
        // Many drawings at once follow each other faster, so that nobody waits for the last one.
        val gap = min(nextMs, WAIT_MS / items.size.coerceAtLeast(1))
        items.forEach { i -> if (i.id !in starts) starts[i.id] = max(timeMs, (starts.values.maxOrNull() ?: (timeMs - gap)) + gap) }
        now = timeMs
        return items.filter { timeMs - starts.getValue(it.id) >= it.ms }.map { it.id }
    }

    private companion object { const val WAIT_MS = 3_000 }
}

/** Runs while something is made and stops with it. [onMade] says what is whole now. Without movement everything is whole at once. */
@Composable
internal fun rememberMaking(items: List<Making>, onMade: (List<String>) -> Unit): MakingClock {
    val next = FotTheme.tokens.fx.time.penNextMs
    val clock = remember { MakingClock(next) }
    val moves = fxMoves()
    LaunchedEffect(items.map { it.id }, moves) {
        if (items.isEmpty()) return@LaunchedEffect
        if (!moves) return@LaunchedEffect onMade(items.map { it.id })
        while (true) {
            val whole = withFrameMillis { clock.frame(it, items) }
            // The list changes with the report, and this effect begins again with the rest.
            if (whole.isNotEmpty()) return@LaunchedEffect onMade(whole)
        }
    }
    return clock
}

/** A layer above the chart. Only what [draw] reads makes it draw again. */
@Composable
private fun LightLayer(draw: DrawScope.() -> Unit) = Spacer(Modifier.fillMaxSize().graphicsLayer().drawBehind(draw))

/** The layer for things that are made now, with the places of the last picture of the chart. */
@Composable
internal fun MakingLights(frame: ChartFrame, draw: DrawScope.(ChartGeometry, ChartTimePriceMapper) -> Unit) = LightLayer {
    val geometry = frame.geometry
    val mapper = frame.mapper
    if (geometry != null && mapper != null) draw(geometry, mapper)
}

/** Short lights: under the finger, at a bar that just ended, and when the view went to another place without the hand of the owner. */
@Composable
internal fun ChartMoments(frame: ChartFrame, finger: Offset?, touch: State<Float>, arrived: State<Float>, moved: State<Float>) {
    val fx = FotTheme.tokens.fx
    if (!fx.lit) return
    LightLayer {
        val g = frame.geometry ?: return@LightLayer
        val plot = g.plot
        val beam = fx.size.beam.toPx()
        clipRect(plot.left, plot.top, plot.right, plot.bottom) {
            if (finger != null) drawRipple(finger, touch.value, beam * 2f, beam * 24f, fx.gold, beam)
            if (g.candles.isNotEmpty()) drawRipple(Offset(g.xForVisible(g.candles.lastIndex), g.yForPrice(g.candles.last().close)), arrived.value, beam * 2f, beam * 30f, fx.cyan, beam * 1.4f)
            val go = moved.value
            if (go < 1f) {
                val middle = Offset((plot.left + plot.right) / 2f, (plot.top + plot.bottom) / 2f)
                val far = maxOf(plot.width, plot.height) * 0.6f
                drawRipple(middle, go, far * 0.1f, far, fx.violet, beam * 2f)
                drawRipple(middle, (go * 1.25f - 0.25f).coerceIn(0f, 1f), far * 0.05f, far * 0.8f, fx.gold, beam * 1.5f)
                drawFrameCorners(plot, go, fx)
            }
        }
    }
}

/** Four corners of gold come from the middle to the edges of the plot and go out. */
private fun DrawScope.drawFrameCorners(plot: ChartPlot, go: Float, fx: FotFxTokens) {
    val beam = fx.size.beam.toPx()
    val inset = beam * 5f + (1f - go) * min(plot.width, plot.height) * 0.3f
    val arm = beam * 16f
    val color = fx.gold.copy(alpha = Light.wave(go))
    for (sx in listOf(1f, -1f)) for (sy in listOf(1f, -1f)) {
        val x = if (sx > 0f) plot.left + inset else plot.right - inset
        val y = if (sy > 0f) plot.top + inset else plot.bottom - inset
        drawInk(InkPath.of(x + sx * arm, y, x, y, x, y + sy * arm), color, beam * 1.4f)
    }
}

/** The pen of light: it draws the lines of a drawing one after the other, then its areas unfold and its texts appear. */
internal fun DrawScope.drawMaking(ink: DrawingInk, look: InkLook, done: Float, fx: FotFxTokens) {
    drawInk(ink, look, done)
    val light = PenTime.light(done)
    val radius = fx.size.beam.toPx() * 1.5f
    for (i in 0 until ink.anchors.size / 2) {
        // Each corner answers when the pen begins.
        drawRipple(Offset(ink.anchors[2 * i], ink.anchors[2 * i + 1]), (done * 3f - i * 0.3f).coerceIn(0f, 1f), radius, radius * 7f, look.own, radius * 0.6f)
    }
    if (light <= 0f) return
    ink.strokes.forEachIndexed { i, stroke ->
        val part = PenTime.line(done, i, ink.strokes.size)
        if (part <= 0f || part >= 1f) return@forEachIndexed
        val color = look.tone(stroke.tone)
        drawComet(stroke.path, part, min(0.3f, part), color, fx.star, radius * 0.9f, light)
        // Sparks fall from the pen and go out.
        for (k in 0 until PEN_SPARKS) {
            val age = Light.turn(part * 5f + Light.spark(k, i))
            val from = (part - age * 0.12f).coerceAtLeast(0f)
            val at = Offset(stroke.path.x(from) + (Light.spark(k, i + 7) - 0.5f) * radius * 9f * age, stroke.path.y(from) + radius * 11f * age * age)
            drawCircle(color.copy(alpha = light * (1f - age) * 0.9f), radius * 0.45f * (1f - age * 0.5f), at)
        }
    }
}

/** A small star of Master AI at the first corner of a drawing that it made. */
internal fun DrawScope.drawMaker(obj: DrawingObject, ink: DrawingInk, fx: FotFxTokens) {
    if (fx.lit && obj.id.startsWith(ChartDrawingTools.PREFIX) && ink.anchors.size >= 2) drawSpark(Offset(ink.anchors[0], ink.anchors[1]), fx.size.beam.toPx(), fx.violet, fx.star, 0.8f)
}

/** A drawing that went away: its lines break into sparks. */
internal fun DrawScope.drawLeaving(ink: DrawingInk, look: InkLook, done: Float, fx: FotFxTokens) {
    val radius = fx.size.beam.toPx()
    ink.strokes.forEachIndexed { i, stroke ->
        val color = look.tone(stroke.tone)
        for (k in 0 until LEAVING_SPARKS) {
            val at = Light.spark(k, i)
            val out = done * radius * 16f
            drawCircle(
                color.copy(alpha = (1f - done) * 0.9f), radius * (1f - done * 0.6f),
                Offset(stroke.path.x(at) + (Light.spark(k, i + 3) - 0.5f) * out, stroke.path.y(at) + (Light.spark(k, i + 5) - 0.7f) * out),
            )
        }
    }
}

/**
 * The light of the step that Master AI works on. [turn] runs from 0 to 1 again and again. The light falls only on
 * what the chart shows anyway: its bars, its closes, its highest and its lowest price, its last price.
 */
internal fun DrawScope.drawStepLight(kind: ActivityKind, frame: ChartFrame, turn: Float, strength: Float, fx: FotFxTokens, bull: Color, bear: Color) {
    val g = frame.geometry ?: return
    val plot = g.plot
    if (g.candles.isEmpty() || strength <= 0f) return
    val beam = fx.size.beam.toPx()
    val color = kind.color(fx)
    clipRect(plot.left, plot.top, plot.right, plot.bottom) {
        when (kind) {
            ActivityKind.THINK, ActivityKind.KNOWLEDGE -> drawStars(plot, turn, strength, color, fx, linked = kind == ActivityKind.KNOWLEDGE)
            ActivityKind.READ, ActivityKind.FLOW -> drawReading(g, turn, strength, color, fx, bull, bear)
            ActivityKind.LEVELS -> drawLevelScan(g, turn, strength, color, fx)
            ActivityKind.PATTERNS -> drawLens(g, turn, strength, color, fx)
            ActivityKind.RESEARCH -> closes(g)?.let { way ->
                // Runs through the history again and again, as a test does.
                for (k in 0 until RUNNERS) drawComet(way, Light.turn(turn + k / RUNNERS.toFloat()), 0.16f, if (k % 2 == 0) color else fx.violet, fx.star, beam * 1.2f, strength * (1f - 0.22f * k))
            }
            ActivityKind.RISK -> {
                val last = Offset(g.xForVisible(g.candles.lastIndex), g.yForPrice(g.candles.last().close))
                for (k in 0..1) drawRipple(last, Light.turn(turn + k / 2f), beam * 4f, beam * 34f, color, beam, strength)
            }
            // These leave something on the chart. The light of that thing follows as soon as it is there.
            ActivityKind.DRAW, ActivityKind.OPEN, ActivityKind.SHOW, ActivityKind.SAVE -> {
                val at = Offset(plot.left + plot.width * turn, plot.top + plot.height * (0.5f + 0.18f * kotlin.math.sin(turn * 2f * Math.PI.toFloat())))
                drawSpark(at, beam * 2f, color, fx.star, strength * Light.wave(turn))
            }
        }
    }
    if (kind == ActivityKind.FLOW) frame.volumePlot?.let { v ->
        val x = v.left + v.width * turn
        val reach = v.width * 0.12f
        drawRect(Brush.horizontalGradient(listOf(color.copy(alpha = 0f), color.copy(alpha = 0.35f * strength), color.copy(alpha = 0f)), x - reach, x + reach), Offset(v.left, v.top), Size(v.width, v.height))
    }
}

/** Two lights around the chart while Master AI works. */
internal fun DrawScope.drawWorkEdge(turn: Float, strength: Float, fx: FotFxTokens, second: Color) {
    if (strength <= 0f || size.minDimension < 40f) return
    val beam = fx.size.beam.toPx()
    val way = InkPath.around(beam, beam, size.width - beam, size.height - beam, beam * 6f)
    drawInk(way, fx.violet.copy(alpha = 0.28f * strength), beam * 0.7f)
    drawCometAround(way, turn, 0.18f, fx.gold, fx.star, beam, strength)
    drawCometAround(way, Light.turn(turn + 0.5f), 0.18f, second, fx.star, beam, strength)
}

/** A beam goes over the bars. The bars that it reaches light up, and sparks rise from them. */
private fun DrawScope.drawReading(g: ChartGeometry, turn: Float, strength: Float, color: Color, fx: FotFxTokens, bull: Color, bear: Color) {
    val plot = g.plot
    val reach = max(plot.width * 0.13f, g.barWidth * 3f)
    val x = plot.left - reach + (plot.width + 2f * reach) * turn
    val beam = fx.size.beam.toPx()
    drawRect(Brush.horizontalGradient(listOf(color.copy(alpha = 0f), color.copy(alpha = 0.15f * strength), color.copy(alpha = 0f)), x - reach, x + reach * 0.35f), Offset(plot.left, plot.top), Size(plot.width, plot.height))
    val first = (((x - reach - plot.left) / g.barWidth).toInt()).coerceIn(0, g.candles.lastIndex)
    val last = (((x + reach - plot.left) / g.barWidth).toInt()).coerceIn(0, g.candles.lastIndex)
    val body = (g.barWidth * 0.66f).coerceIn(1.2f, 16f * density)
    // Far zoomed out, some bars stand for their neighbours: the light needs no more points than the eye can part.
    val step = max(1, (last - first) / 60)
    for (i in first..last step step) {
        val near = Light.near(g.xForVisible(i) - x, reach) * strength
        if (near < 0.03f) continue
        val c = g.candles[i]
        val cx = g.xForVisible(i)
        val top = g.yForPrice(max(c.open, c.close))
        val bottom = g.yForPrice(min(c.open, c.close))
        val tint = if (c.close >= c.open) bull else bear
        drawRect(tint.copy(alpha = 0.30f * near), Offset(cx - body, top - beam * 2f), Size(body * 2f, bottom - top + beam * 4f))
        drawRect(fx.star.copy(alpha = 0.75f * near), Offset(cx - body / 2f, top), Size(body, (bottom - top).coerceAtLeast(1f)))
        val rise = Light.turn(turn * 6f + Light.spark(i, 1))
        drawCircle(color.copy(alpha = near * (1f - rise)), beam * 0.6f, Offset(cx + (Light.spark(i, 2) - 0.5f) * reach * 0.3f, g.yForPrice(c.high) - rise * reach * 0.5f))
    }
    drawRect(Brush.verticalGradient(listOf(color.copy(alpha = 0f), fx.star.copy(alpha = 0.8f * strength), color.copy(alpha = 0f)), plot.top, plot.bottom), Offset(x - beam / 2f, plot.top), Size(beam, plot.height))
}

/** A line of light goes from the top to the bottom. The highest and the lowest price in view answer when it passes them. */
private fun DrawScope.drawLevelScan(g: ChartGeometry, turn: Float, strength: Float, color: Color, fx: FotFxTokens) {
    val plot = g.plot
    val beam = fx.size.beam.toPx()
    val y = plot.top + plot.height * Light.wave(turn)
    val reach = plot.height * 0.12f
    drawRect(Brush.verticalGradient(listOf(color.copy(alpha = 0f), color.copy(alpha = 0.16f * strength), color.copy(alpha = 0f)), y - reach, y + reach), Offset(plot.left, plot.top), Size(plot.width, plot.height))
    drawRect(Brush.horizontalGradient(listOf(color.copy(alpha = 0f), fx.star.copy(alpha = 0.85f * strength), color.copy(alpha = 0f)), plot.left, plot.right), Offset(plot.left, y - beam / 2f), Size(plot.width, beam))
    val high = g.candles.indices.maxBy { g.candles[it].high }
    val low = g.candles.indices.minBy { g.candles[it].low }
    for ((i, price) in listOf(high to g.candles[high].high, low to g.candles[low].low)) {
        val at = Offset(g.xForVisible(i), g.yForPrice(price))
        val near = Light.near(at.y - y, reach * 1.6f) * strength
        if (near <= 0f) continue
        drawSpark(at, beam * 1.4f, color, fx.star, near)
        drawCircle(color.copy(alpha = near), beam * (5f + 9f * (1f - near)), at, style = Stroke(beam * 0.7f))
    }
}

/** A lens goes over the bars, as a search for shapes does. The closes inside it shine. */
private fun DrawScope.drawLens(g: ChartGeometry, turn: Float, strength: Float, color: Color, fx: FotFxTokens) {
    val plot = g.plot
    val wide = min(plot.width * 0.24f, g.barWidth * 40f)
    val left = plot.left + (plot.width - wide) * Light.wave(turn)
    val beam = fx.size.beam.toPx()
    val from = ((left - plot.left) / g.barWidth).toInt().coerceIn(0, g.candles.lastIndex)
    val to = ((left + wide - plot.left) / g.barWidth).toInt().coerceIn(from, g.candles.lastIndex)
    var top = Float.MAX_VALUE
    var bottom = -Float.MAX_VALUE
    for (i in from..to) { top = min(top, g.yForPrice(g.candles[i].high)); bottom = max(bottom, g.yForPrice(g.candles[i].low)) }
    val pad = beam * 6f
    val frame = InkPath.around(left, max(plot.top + beam, top - pad), left + wide, min(plot.bottom - beam, bottom + pad), beam * 6f)
    drawInk(frame, color.copy(alpha = 0.55f * strength), beam * 0.8f)
    drawCometAround(frame, Light.turn(turn * 3f), 0.2f, color, fx.star, beam, strength)
    if (to > from) {
        val way = InkPath(FloatArray(2 * (to - from + 1)) { k -> val i = from + k / 2; if (k % 2 == 0) g.xForVisible(i) else g.yForPrice(g.candles[i].close) })
        drawInk(way, color.copy(alpha = 0.25f * strength), beam * 4f)
        drawInk(way, fx.star.copy(alpha = 0.85f * strength), beam * 0.8f)
    }
}

/** Stars at fixed places in the background of the chart. When Master AI looks things up, threads join them. */
private fun DrawScope.drawStars(plot: ChartPlot, turn: Float, strength: Float, color: Color, fx: FotFxTokens, linked: Boolean) {
    val beam = fx.size.beam.toPx()
    fun at(i: Int) = Offset(plot.left + plot.width * (0.06f + 0.88f * Light.spark(i, 11)), plot.top + plot.height * (0.06f + 0.88f * Light.spark(i, 12)))
    for (i in 0 until STARS) {
        val shine = Light.wave(turn + Light.spark(i, 13)) * strength
        drawSpark(at(i), beam * (0.5f + 0.6f * Light.spark(i, 14)), color, fx.star, shine * 0.55f)
        if (linked && i > 0 && i % 5 != 0) drawLine(color.copy(alpha = 0.4f * shine), at(i - 1), at(i), beam * 0.5f)
    }
}

private fun closes(g: ChartGeometry): InkPath? {
    if (g.candles.size < 2) return null
    val step = max(1, g.candles.size / 160)
    val points = ArrayList<Float>()
    for (i in g.candles.indices step step) { points += g.xForVisible(i); points += g.yForPrice(g.candles[i].close) }
    return if (points.size < 4) null else InkPath(points.toFloatArray())
}

/** The colour of a kind of work, on the chart and in the list of steps. */
fun ActivityKind.color(fx: FotFxTokens): Color = when (this) {
    ActivityKind.THINK, ActivityKind.KNOWLEDGE, ActivityKind.PATTERNS -> fx.violet
    ActivityKind.READ, ActivityKind.FLOW, ActivityKind.LEVELS -> fx.cyan
    ActivityKind.RESEARCH, ActivityKind.DRAW, ActivityKind.OPEN, ActivityKind.SHOW, ActivityKind.SAVE -> fx.gold
    ActivityKind.RISK -> fx.ember
}

/** Another market or bar size came into the pane: a curtain of light opens it from left to right. */
@Composable
internal fun ChartCurtain(frame: ChartFrame, run: State<Float>, ground: Color) {
    val fx = FotTheme.tokens.fx
    if (!fx.lit) return
    LightLayer {
        val done = run.value
        val plot = frame.geometry?.plot ?: return@LightLayer
        if (done >= 1f) return@LightLayer
        val reach = plot.width * 0.16f
        val x = plot.left + (plot.width + reach) * done
        val beam = fx.size.beam.toPx()
        clipRect(plot.left, plot.top, plot.right, size.height) {
            drawRect(Brush.horizontalGradient(listOf(ground.copy(alpha = 0f), ground.copy(alpha = 0.94f)), x - reach, x), Offset(x - reach, plot.top), Size(plot.right - x + reach, size.height - plot.top))
            drawRect(Brush.horizontalGradient(listOf(fx.violet.copy(alpha = 0f), fx.gold.copy(alpha = 0.35f), fx.star.copy(alpha = 0.7f)), x - reach, x), Offset(x - reach, plot.top), Size(reach, size.height - plot.top))
            drawRect(fx.star, Offset(x - beam / 2f, plot.top), Size(beam, size.height - plot.top))
        }
    }
}

/** The view that a glide shows. When Master AI or the owner's own button chose the view, it moves there from the last one. */
@Composable
internal fun glideTo(target: ChartViewport, total: Int, series: Any, token: Int): ChartViewport {
    val before = remember { Seen() }
    val moves = fxMoves()
    val from = remember(token, series) { before.port.takeIf { before.series == series && before.token != token && moves } }
    val run = remember(token, series) { Animatable(if (from == null) 1f else 0f) }
    val time = FotTheme.tokens.fx.time.portalMs
    LaunchedEffect(run) { if (from != null) run.animateTo(1f, tween(time, easing = FotSoftLanding)) }
    val part = run.value
    val now = if (from == null || part >= 1f) target else ChartViewport(
        (from.firstVisibleIndex + (target.firstVisibleIndex - from.firstVisibleIndex) * part).roundToInt(),
        (from.visibleCount + (target.visibleCount - from.visibleCount) * part).roundToInt().coerceAtLeast(1),
        target.space,
    ).clamp(total)
    SideEffect { before.port = now; before.series = series; before.token = token }
    return now
}

private class Seen { var port: ChartViewport? = null; var series: Any? = null; var token = 0 }

private const val PEN_SPARKS = 9
private const val LEAVING_SPARKS = 26
private const val RUNNERS = 3
private const val STARS = 26
