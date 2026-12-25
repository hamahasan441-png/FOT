package com.fot.feature.workspace.terminal

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import com.fot.core.charts.layout.LabelBox
import com.fot.core.charts.layout.LabelCandidate
import com.fot.core.charts.layout.LabelKind
import com.fot.core.charts.layout.LabelLayout
import com.fot.core.charts.layout.PriceAxis
import com.fot.core.charts.layout.TimeAxis
import java.util.concurrent.atomic.AtomicInteger

/**
 * V5 C01 text drawing for the chart canvas: one cached [Paint] per text style (colour, size,
 * weight) and an LRU of measured widths, so a steady pan or zoom creates no Paint and re-measures
 * no repeated string. The chart draws on the main thread only; this object is not thread-safe.
 */
internal object ChartText {
    /** Paints created since process start (the C01 allocation probe reads it). */
    val paintsCreated = AtomicInteger(0)

    private const val MAX_PAINTS = 96
    private const val MAX_WIDTHS = 1_024

    private val paints = object : LinkedHashMap<Long, Paint>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Paint>?): Boolean = size > MAX_PAINTS
    }

    private data class WidthKey(val styleKey: Long, val text: String)

    private val widths = object : LinkedHashMap<WidthKey, Float>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<WidthKey, Float>?): Boolean = size > MAX_WIDTHS
    }

    private fun key(argb: Int, sizePx: Float, bold: Boolean): Long =
        (argb.toLong() shl 32) or ((java.lang.Float.floatToIntBits(sizePx).toLong() and 0x7FFFFFFFL) shl 1) or (if (bold) 1L else 0L)

    fun paint(argb: Int, sizePx: Float, bold: Boolean = false): Paint {
        val k = key(argb, sizePx, bold)
        return paints.getOrPut(k) {
            paintsCreated.incrementAndGet()
            Paint().apply {
                color = argb
                textSize = sizePx
                isAntiAlias = true
                if (bold) typeface = Typeface.DEFAULT_BOLD
            }
        }
    }

    fun width(text: String, argb: Int, sizePx: Float, bold: Boolean = false): Float {
        val p = paint(argb, sizePx, bold)
        val k = WidthKey(key(argb, sizePx, bold), text)
        return widths.getOrPut(k) { p.measureText(text) }
    }

    /** Smallest text size drawn since the last [ChartRenderProbe.resetSmallestText] (V5 D02 probe). */
    @Volatile
    internal var smallestSizePx: Float = Float.MAX_VALUE

    fun draw(canvas: Canvas, text: String, x: Float, baseline: Float, argb: Int, sizePx: Float, bold: Boolean = false) {
        if (sizePx < smallestSizePx) smallestSizePx = sizePx
        canvas.drawText(text, x, baseline, paint(argb, sizePx, bold))
    }

    /** Height used for layout boxes: the text size plus a small leading. */
    fun lineHeight(sizePx: Float): Float = sizePx * 1.2f
}

/**
 * Per-frame collection of in-plot level labels. Labels are placed through [LabelLayout] at the end
 * of the frame, so lower-priority labels are dropped instead of overprinting higher ones.
 */
internal class ChartLabelBatch {
    private class Entry(val text: String, val argb: Int, val sizePx: Float)

    private val candidates = ArrayList<LabelCandidate>(64)
    private val entries = HashMap<String, Entry>(64)
    private val texts = HashSet<String>(64)
    private var seq = 0

    /** Texts dropped in the last [drawAll]; they stay available in the panels and the inspector. */
    var lastDropped: List<String> = emptyList()
        private set

    fun clear() {
        candidates.clear()
        entries.clear()
        texts.clear()
        seq = 0
    }

    /** [x] is the label's left edge, [baseline] its text baseline (as with Canvas.drawText). */
    fun add(text: String, x: Float, baseline: Float, argb: Int, sizePx: Float, kind: LabelKind, priority: Int = 0, canShiftY: Boolean = false) {
        if (text.isBlank()) return
        // The same text twice in one frame carries no new information (duplicate levels or markers).
        if (!texts.add(text)) return
        val id = "l${seq++}"
        val h = ChartText.lineHeight(sizePx)
        val w = ChartText.width(text, argb, sizePx)
        // Centre of the text box: the baseline sits about 80% down the line box.
        val centerY = baseline - sizePx * 0.8f + h / 2f
        candidates.add(LabelCandidate(id, text, w, h, x, centerY, kind, priority, canShiftY, if (canShiftY) h * 2f else 0f))
        entries[id] = Entry(text, argb, sizePx)
    }

    fun drawAll(canvas: Canvas, bounds: LabelBox) {
        val placement = LabelLayout.place(candidates, bounds, minGapPx = 1f)
        for (p in placement.placed) {
            val e = entries[p.id] ?: continue
            val baseline = p.box.top + e.sizePx * 0.8f + (p.box.height - ChartText.lineHeight(e.sizePx)) / 2f
            ChartText.draw(canvas, e.text, p.box.left, baseline, e.argb, e.sizePx)
        }
        lastDropped = placement.dropped.mapNotNull { entries[it]?.text }
        clear()
    }
}

/**
 * Read-only render facts for tests (V5 C01): the Paint allocation counter and the last axes the
 * chart drew. Holds references only; recording allocates nothing per frame.
 */
object ChartRenderProbe {
    val paintsCreated: Int get() = ChartText.paintsCreated.get()

    @Volatile
    internal var lastTimeAxis: TimeAxis? = null

    @Volatile
    internal var lastPriceAxis: PriceAxis? = null

    /** Number and middle of the marks of Master AI that were drawn last. */
    @Volatile
    var lastMarks: List<Pair<Int, androidx.compose.ui.geometry.Offset>> = emptyList()
        internal set

    /** Source and middle of the marks of the engines that were drawn last. */
    @Volatile
    var lastReadings: List<Pair<String, androidx.compose.ui.geometry.Offset>> = emptyList()
        internal set

    /** The first bar that was drawn last, with the part of a bar that it stood right of its place. */
    @Volatile
    var lastFirstBar: Float = 0f
        internal set

    /** How often the places of a pane were worked out. */
    val placesMade: Int get() = ChartFrame.made

    val lastTimeAxisLabels: List<String> get() = lastTimeAxis?.ticks?.map { it.label }.orEmpty()
    val lastTimeZoneLabel: String? get() = lastTimeAxis?.zoneLabel
    val lastPriceAxisLabels: List<String> get() = lastPriceAxis?.ticks?.map { it.label }.orEmpty()

    /** Smallest canvas text size in px drawn since [resetSmallestText] (`06 §2`: never below 10sp). */
    val smallestTextPx: Float get() = ChartText.smallestSizePx

    fun resetSmallestText() {
        ChartText.smallestSizePx = Float.MAX_VALUE
    }
}
