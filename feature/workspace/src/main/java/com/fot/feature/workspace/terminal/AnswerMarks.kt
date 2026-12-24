package com.fot.feature.workspace.terminal

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import com.fot.core.autonomous.live.CursorLabels
import com.fot.core.autonomous.live.FoundPlace
import com.fot.core.autonomous.live.LiveMarket
import com.fot.core.charts.ChartViewport
import com.fot.core.designsystem.fx.fxMoves
import com.fot.core.designsystem.theme.FotTheme

/** One place of an answer. [number] is the number of the source that it comes from, so several places can have the same one. */
data class AnswerMark(val number: Int, val place: FoundPlace) {
    val name: String get() = "$number ${place.text}"
}

/** The places that the newest answer of Master AI rests on. A mark on the chart leads to its source, and the source to its marks. */
@Stable
class AnswerMarks {
    /** The answer that the marks belong to, or 0. */
    var answer: Long by mutableStateOf(0L)
        private set
    private var all: List<AnswerMark> by mutableStateOf(emptyList())
    /** The owner can take the marks away and bring them back. */
    var shown: Boolean by mutableStateOf(true)
    /** The source that the owner looks at, or 0. */
    var chosen: Int by mutableStateOf(0)
        private set
    /** The answer whose marks came one after the other already. This happens once. */
    internal var placed: Long by mutableStateOf(0L)

    /** Opens the source of a mark in the conversation. Whoever holds the conversation sets it. */
    var openSource: (answer: Long, number: Int) -> Unit = { _, _ -> }

    /** Shows the places of [id]. Two sources at the same place make one mark, with the first number. */
    fun show(id: Long, marks: List<AnswerMark>, choose: Int = 0) {
        answer = id
        all = marks.distinctBy { it.place.timeMs to it.place.price }.take(MOST)
        shown = true
        chosen = choose
    }

    fun clear() { answer = 0L; all = emptyList(); chosen = 0 }

    /** The marks of the chart of [market]. A chart that stands at [asOfMs] shows none that needed a later bar. [drawings] are on it. */
    fun of(market: LiveMarket, asOfMs: Long?, drawings: Set<String>): List<AnswerMark> = all.filter { m ->
        val p = m.place
        isOn(p, market) && (asOfMs == null || p.seenUntilMs <= asOfMs) && (p.drawing.isEmpty() || p.drawing in drawings)
    }

    internal fun open(mark: AnswerMark) {
        chosen = mark.number
        openSource(answer, mark.number)
    }

    companion object {
        private const val MOST = 24
        /** The same prices, not only the same name. */
        fun isOn(place: FoundPlace, market: LiveMarket): Boolean = place.market.sameAs(market) && place.market.datasetId == market.datasetId && place.market.synthetic == market.synthetic
    }
}

/** Where a mark was drawn last, for a tap. */
internal class MarkBox(val mark: AnswerMark, val box: Rect)

/** The mark under [tap]. A finger needs [least] pixels in each direction, and the nearest one counts. */
internal fun List<MarkBox>.at(tap: Offset, least: Float): AnswerMark? = filter { b ->
    val x = maxOf(0f, (least - b.box.width) / 2)
    val y = maxOf(0f, (least - b.box.height) / 2)
    tap.x in b.box.left - x..b.box.right + x && tap.y in b.box.top - y..b.box.bottom + y
}.minByOrNull { (it.box.center - tap).getDistanceSquared() }?.mark

/**
 * The numbered marks above the bars. When they are new, the cursor of the part that found them sets them one after the
 * other. With Reduce Motion they are there at once.
 */
@Composable
internal fun AnswerMarksLayer(state: AnswerMarks, marks: List<AnswerMark>, frame: ChartFrame, view: ChartViewport, textPx: Float, onOpen: (AnswerMark) -> Unit) {
    val t = FotTheme.tokens
    val moves = fxMoves()
    val answer = state.answer
    val sorted = remember(marks) { marks.sortedBy { it.place.timeMs } }
    // How many marks stand. Between two of them the cursor is on its way.
    var stand by remember(answer) { mutableFloatStateOf(if (moves && state.placed != answer) 0f else Float.MAX_VALUE) }
    LaunchedEffect(answer, moves) {
        val come = stand != Float.MAX_VALUE && moves
        state.placed = answer
        if (come) {
            val each = minOf(t.fx.time.cursorMs.toLong() * 2, LONGEST_MS / sorted.size.coerceAtLeast(1)).coerceAtLeast(1L)
            val start = withFrameMillis { it }
            while (stand < sorted.size) stand = withFrameMillis { (it - start).toFloat() / each }
        }
        stand = Float.MAX_VALUE
    }
    val about = "Marks by Master AI: " + sorted.joinToString { it.name }
    Spacer(Modifier.fillMaxSize().graphicsLayer().testTag("chart_answer_marks").semantics {
        contentDescription = about
        customActions = sorted.distinctBy { it.number }.map { m -> CustomAccessibilityAction("Open source ${m.name}") { onOpen(m); true } }
    }.drawBehind {
        frame.marks = emptyList()
        val g = frame.geometry ?: return@drawBehind
        val mapper = frame.mapper ?: return@drawBehind
        if (g.candles.isEmpty() || view.visibleCount <= 0) return@drawBehind
        val plot = g.plot
        val pad = 4 * density
        val radius = CornerRadius(pad)
        val high = textPx + 2 * pad
        fun tip(m: AnswerMark) = Offset(mapper.xForTime(m.place.timeMs), mapper.yForPrice(m.place.price))
        val seen = sorted.take(if (stand >= sorted.size) sorted.size else stand.toInt())
            .map { it to tip(it) }.filter { (_, at) -> at.x in plot.left..plot.right && at.y in plot.top..plot.bottom }
        // Few marks have room for their names. Of many only the source that the owner looks at is named.
        val texts = seen.map { (m, _) -> if (seen.size <= NAMED || m.number == state.chosen) m.name else "${m.number}" }
        val boxes = CursorLabels.place(seen.map { (_, at) -> at.x - plot.left to at.y - plot.top },
            texts.map { maxOf(high, ChartText.width(it, t.colors.canvas.toArgb(), textPx) + 2 * pad) to high }, plot.width, plot.height, 7 * density)
        seen.forEachIndexed { i, (m, at) ->
            val b = boxes[i]
            val box = Rect(Offset(plot.left + b.left, plot.top + b.top), Size(b.width, b.height))
            val color = m.place.role.color(t)
            val near = Offset(at.x.coerceIn(box.left, box.right), at.y.coerceIn(box.top, box.bottom))
            drawLine(color, at, near, 1.4f * density)
            drawCircle(t.colors.canvas, 4 * density, at)
            drawCircle(color, 2.8f * density, at)
            drawRoundRect(color, box.topLeft, box.size, radius)
            if (m.number == state.chosen) drawRoundRect(t.colors.textPrimary, box.topLeft - Offset(density, density), Size(box.width + 2 * density, box.height + 2 * density), radius, Stroke(1.6f * density))
            val wide = ChartText.width(texts[i], t.colors.canvas.toArgb(), textPx)
            drawLabel(texts[i], box.left + (box.width - wide) / 2, box.bottom - pad * 1.4f, t.colors.canvas, textPx)
        }
        frame.marks = seen.mapIndexed { i, (m, _) -> MarkBox(m, Rect(Offset(plot.left + boxes[i].left, plot.top + boxes[i].top), Size(boxes[i].width, boxes[i].height))) }
        ChartRenderProbe.lastMarks = frame.marks.map { it.mark.number to it.box.center }
        if (stand < sorted.size) {
            val n = stand.toInt()
            val to = tip(sorted[n])
            val from = if (n == 0) Offset(plot.left + plot.width / 2, plot.top + plot.height / 2) else tip(sorted[n - 1])
            val part = (stand - n).let { 1 - (1 - it) * (1 - it) }
            val way = from + (to - from) * part
            val at = Offset(way.x.coerceIn(plot.left, plot.right), way.y.coerceIn(plot.top, plot.bottom))
            val role = sorted[n].place.role
            val box = CursorLabels.place(listOf(at.x - plot.left to at.y - plot.top), listOf(ChartText.width(role.label, t.colors.canvas.toArgb(), textPx) + 2 * pad to high), plot.width, plot.height, 9 * density).single()
            drawPointer(at, role.color(t), t.colors.canvas)
            drawRoundRect(role.color(t), Offset(plot.left + box.left, plot.top + box.top), Size(box.width, box.height), radius)
            drawLabel(role.label, plot.left + box.left + pad, plot.top + box.top + box.height - pad * 1.4f, t.colors.canvas, textPx)
        }
    })
}

private const val NAMED = 4
/** All marks together take no longer than this. */
private const val LONGEST_MS = 2_400L
