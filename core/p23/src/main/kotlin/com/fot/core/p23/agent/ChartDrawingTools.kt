package com.fot.core.p23.agent

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.charts.drawing.DrawingAnchor
import com.fot.core.charts.drawing.DrawingObject
import com.fot.core.charts.drawing.DrawingStyle
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.charts.drawing.DrawingValidator
import com.fot.core.p23.common.Hashing
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/** The drawings of the visible chart. Changes go through the editor of the owner, so the owner can undo them. */
interface ChartDrawings {
    /** False when the chart did not take the drawing. */
    fun add(drawing: DrawingObject): Boolean
    fun remove(id: String): Boolean
    /** Drawings of Master AI on the visible chart. */
    fun own(): List<DrawingObject>
}

/** Turns a typed call into one drawing with a fixed ID. What was observed ends at the last closed bar; only a projection goes on. */
class ChartDrawingTools(private val series: MarketSeries, private val drawings: ChartDrawings, private val nowMs: Long) {
    private val step = series.timeframe.minutes * 60_000L
    private val closed = if (series.isSynthetic) series.candles else series.candles.dropLastWhile { it.openTimeEpochMs + step > nowMs }

    fun draw(input: Map<String, String>): Map<String, String> {
        val last = closed.lastOrNull()?.openTimeEpochMs ?: error("The visible series has no closed bar.")
        val kind = input.getValue("kind")
        val tool = KINDS.getValue(kind)
        val projection = kind == PROJECTION
        fun time(name: String): Long? = input[name]?.let(::instant)
        fun price(name: String): Double {
            val p = input[name]?.toDouble() ?: error("$kind needs '$name'.")
            val low = closed.minOf { it.low }
            val high = closed.maxOf { it.high }
            if (!(p >= low / 2 && p <= high * 2)) error("$name is far away from the visible prices ($low to $high).")
            return p
        }
        fun seen(name: String, t: Long): Long {
            if (t < closed.first().openTimeEpochMs) error("$name is before the first visible bar.")
            if (t >= last + step) error("$name is after the last closed bar. Only a $PROJECTION reaches into the future.")
            // The bar that holds the time, so the drawing keeps its place when the timeframe has gaps.
            return closed[closed.binarySearchBy(t) { it.openTimeEpochMs }.let { if (it >= 0) it else -it - 2 }].openTimeEpochMs
        }
        val first = DrawingAnchor(seen("time1", time("time1") ?: if (tool.requiredAnchors == 1 || projection) last else error("$kind needs 'time1'.")), price("price1"))
        val anchors = if (tool.requiredAnchors == 1) listOf(first) else {
            val end = time("time2") ?: if (kind == "ZONE") last else error("$kind needs 'time2'.")
            val t = if (!projection) seen("time2", end) else end.also { if (it <= last || it > last + MAX_AHEAD * step) error("A projection ends 1 to $MAX_AHEAD bars after the last closed bar.") }
            listOf(first, DrawingAnchor(t, price("price2")))
        }
        val label = input.getValue("label").trim()
        if (label.isEmpty() || label.any { it.isISOControl() }) error("The label needs plain words.")
        val id = PREFIX + Hashing.sha256("${series.symbol}|$kind|" + anchors.joinToString("|") { "${it.timeMs}:${it.price}" }).take(12)
        val own = drawings.own()
        if (own.any { it.id == id }) error("The same drawing is on the chart as $id.")
        if (own.size >= MAX_OWN) error("The chart holds $MAX_OWN drawings of Master AI. Remove one first.")
        val drawing = DrawingObject(id = id, tool = tool, anchors = anchors, label = if (projection) "AI projection, not observed: $label" else "AI: $label",
            style = if (projection) DrawingStyle(colorToken = "unknown", lineWidth = 1.5f, dashed = true) else DrawingStyle(colorToken = "info", lineWidth = 1.5f),
            createdAtEpochMs = nowMs, updatedAtEpochMs = nowMs, symbol = series.symbol)
        DrawingValidator.validate(drawing).firstOrNull()?.let { error(it) }
        val scope = ToolExecutionScope.current() ?: error("Drawing needs an active tool execution scope.")
        if (!scope.mutate { drawings.add(drawing) }) error("The chart did not take the drawing.")
        return mapOf("status" to "DRAWN", "id" to id, "kind" to kind, "from" to first.timeMs.toString(), "to" to anchors.last().timeMs.toString(), "label" to drawing.label,
            "note" to if (projection) "A projection is an idea about the future. Nothing of it was observed." else "It marks past prices and proves nothing about later ones.")
    }

    private fun instant(text: String): Long = text.toLongOrNull()?.takeIf { it > 100_000_000_000L } ?: try {
        LocalDateTime.parse(text.trim().removeSuffix("UTC").trim().removeSuffix("Z").replace('T', ' ').take(16), FORMAT).toInstant(ZoneOffset.UTC).toEpochMilli()
    } catch (e: DateTimeParseException) { error("'$text' is no time like 2026-01-31 14:00 UTC.") }

    companion object {
        const val PREFIX = "ai_"
        const val PROJECTION = "PROJECTION"
        const val MAX_OWN = 30
        const val MAX_AHEAD = 200
        val KINDS = linkedMapOf("LEVEL" to DrawingTool.HORIZONTAL_LINE, "LINE" to DrawingTool.TRENDLINE, "ZONE" to DrawingTool.RECTANGLE, "NOTE" to DrawingTool.TEXT_ANNOTATION,
            "FIBONACCI" to DrawingTool.FIBONACCI_RETRACEMENT, PROJECTION to DrawingTool.TRENDLINE)
        private val FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

        fun remove(drawings: ChartDrawings, id: String): Map<String, String> {
            if (!id.startsWith(PREFIX) || drawings.own().none { it.id == id }) error("Master AI has no drawing $id here.")
            val scope = ToolExecutionScope.current() ?: error("Drawing needs an active tool execution scope.")
            if (!scope.mutate { drawings.remove(id) }) error("The drawing is locked or gone.")
            return mapOf("status" to "REMOVED", "id" to id)
        }
    }
}
