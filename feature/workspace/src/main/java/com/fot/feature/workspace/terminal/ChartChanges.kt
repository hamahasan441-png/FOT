package com.fot.feature.workspace.terminal

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntSize
import com.fot.core.charts.ChartViewport
import com.fot.core.charts.activity.ActivityKind
import com.fot.core.charts.drawing.DrawingObject
import com.fot.core.charts.engine.ChartGeometry
import com.fot.core.charts.engine.ChartPlot
import com.fot.core.charts.engine.ChartTimePriceMapper
import com.fot.core.charts.ink.DrawingInk
import com.fot.core.charts.orderflow.FlowPaneSpec
import com.fot.core.designsystem.fx.fxMoves
import com.fot.core.designsystem.theme.FotSoftLanding
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.theme.FotTokens
import com.fot.core.model.Candle
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * What changes on the chart. A new drawing or indicator draws itself once, quickly, in a layer of its own, so the bars
 * are not drawn again. No movement changes a price, a bar or a drawing, and nobody waits for one.
 */

/** Everything that decides where the bars of a pane stand. */
internal class PaneInputs(
    val bars: List<Candle>, val viewport: ChartViewport, val barMs: Long, val subCount: Int, val showVolume: Boolean, val padding: Double, val gutters: ChartGutters,
    val flowSpecs: List<FlowPaneSpec>, val ahead: List<Double>,
    /** False for bars that stand for many. Such a chart moves by whole ones. */
    val exact: Boolean,
) {
    fun same(o: PaneInputs?): Boolean = o != null && bars === o.bars && viewport == o.viewport && barMs == o.barMs && subCount == o.subCount && showVolume == o.showVolume &&
        padding == o.padding && gutters == o.gutters && flowSpecs == o.flowSpecs && ahead == o.ahead && exact == o.exact
}

/** The places of a pane as they are drawn. */
internal class PanePlaces(val layout: PaneLayout, val geometry: ChartGeometry, val mapper: ChartTimePriceMapper)

/** What a pane and the layers above it share while they draw: one set of places, worked out once for each change by whoever asks first. */
internal class ChartFrame {
    val motion = ChartMotion()
    var size: IntSize = IntSize.Zero
    var inputs: PaneInputs? = null
    private var places: PanePlaces? = null
    private var madeOf: PaneInputs? = null
    private var madeSize = IntSize.Zero
    private var madeShift = 0f

    /** Null without bars. Whoever reads this while drawing draws again when the chart moves by a part of a bar. */
    fun places(): PanePlaces? {
        val shift = motion.shift
        val now = inputs ?: return null
        if (size.width <= 0 || size.height <= 0) return null
        if (now !== madeOf && !now.same(madeOf) || size != madeSize || shift != madeShift) {
            places = paneLayout(size.width.toFloat(), size.height.toFloat(), now, if (now.exact) shift else 0f)?.let { (layout, geometry) -> PanePlaces(layout, geometry, ChartTimePriceMapper(geometry, now.barMs)) }
            madeSize = size
            madeShift = shift
            made++
        }
        madeOf = now
        return places
    }

    internal companion object { @Volatile var made = 0 }

    val geometry: ChartGeometry? get() = places()?.geometry
    val mapper: ChartTimePriceMapper? get() = places()?.mapper
    val subPlots: List<ChartPlot> get() = places()?.layout?.subPlots.orEmpty()
    /** The marks of Master AI that are in view. */
    var marks: List<MarkBox> = emptyList()
    /** The marks of the engines that are in view. */
    var readings: List<ReadingBox> = emptyList()
    /** The marks of SNRZ that are in view. */
    var snrz: List<ReadingBox> = emptyList()
}

/**
 * What changed on the chart and the owner did not see yet: each new drawing and indicator draws itself once, and a
 * drawing that was taken away fades. This is not stored: after a restart everything on the chart is known.
 */
@Stable
class ChartNews {
    private val waiting = mutableStateListOf<String>()
    private val left = mutableStateListOf<DrawingObject>()

    /** Drawings that are not on the chart any more. */
    val gone: List<DrawingObject> get() = left

    fun add(id: String) { if (id !in waiting) { if (waiting.size >= MOST) waiting.removeAt(0); waiting.add(id) } }
    fun leave(drawing: DrawingObject) { waiting.remove(drawing.id); if (!drawing.hidden) { if (left.size >= MOST) left.removeAt(0); left.add(drawing) } }
    /** The chart has shown [ids]. */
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

/** Something that appears or goes now, for [ms] milliseconds. [id] is its name in [ChartNews]. */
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

    private companion object { const val WAIT_MS = 600 }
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
private fun Layer(draw: DrawScope.() -> Unit) = Spacer(Modifier.fillMaxSize().graphicsLayer().drawBehind(draw))

/** The layer for things that are made now, with the places of the last picture of the chart. */
@Composable
internal fun MakingLayer(frame: ChartFrame, draw: DrawScope.(ChartGeometry, ChartTimePriceMapper) -> Unit) = Layer {
    val geometry = frame.geometry
    val mapper = frame.mapper
    if (geometry != null && mapper != null) draw(geometry, mapper)
}

/** A drawing that went away: it fades. */
internal fun DrawScope.drawLeaving(ink: DrawingInk, look: InkLook, done: Float) = drawInk(ink, look, alpha = 1f - done)

/** The colour of a kind of work in the list of steps. The sign beside it differs too. */
fun ActivityKind.color(t: FotTokens): Color = when (this) {
    ActivityKind.THINK, ActivityKind.KNOWLEDGE, ActivityKind.PATTERNS -> t.colors.synthetic
    ActivityKind.READ, ActivityKind.FLOW, ActivityKind.LEVELS -> t.colors.info
    ActivityKind.RESEARCH, ActivityKind.DRAW, ActivityKind.OPEN, ActivityKind.SHOW, ActivityKind.SAVE -> t.colors.accent
    ActivityKind.RISK -> t.colors.warning
}

/** The view that a glide shows. When Master AI or the owner's own button chose the view, it moves there from the last one. */
@Composable
internal fun glideTo(target: ChartViewport, total: Int, series: Any, token: Int): ChartViewport {
    val before = remember { Seen() }
    val moves = fxMoves()
    val from = remember(token, series) { before.port.takeIf { before.series == series && before.token != token && moves } }
    val run = remember(token, series) { Animatable(if (from == null) 1f else 0f) }
    val time = FotTheme.tokens.fx.time.cameraMs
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
