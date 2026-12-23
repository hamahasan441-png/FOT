package com.fot.core.p23.agent

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.charts.drawing.DrawingAnchor
import com.fot.core.charts.drawing.DrawingObject
import com.fot.core.charts.drawing.DrawingStyle
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.charts.drawing.DrawingValidator
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.quant.PriceRange
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import kotlin.math.abs

/** The drawings of the visible chart. Changes go through the editor of the owner, so the owner can undo them. */
interface ChartDrawings {
    /** False when the chart did not take the drawing. */
    fun add(drawing: DrawingObject): Boolean
    fun remove(id: String): Boolean
    /** Drawings of Master AI on the visible chart. */
    fun own(): List<DrawingObject>
}

/** Turns a typed call into one drawing with a fixed ID. What was observed ends at the last closed bar. What goes on says that it was not observed. */
class ChartDrawingTools(
    private val series: MarketSeries,
    private val drawings: ChartDrawings,
    private val nowMs: Long,
    /** What entry and exit cost together at a price. Null when nothing is known about the costs of this market. */
    private val cost: ((Double) -> Double)? = null,
) {
    private val step = series.timeframe.minutes * 60_000L
    private val closed = if (series.isSynthetic) series.candles else series.candles.dropLastWhile { it.openTimeEpochMs + step > nowMs }

    /** [title] stands before the words of the model. [facts] go back to the model. */
    private class Shape(val tool: DrawingTool, val anchors: List<DrawingAnchor>, val title: String = "AI: ", val facts: Map<String, String> = emptyMap(), val note: String = "It marks past prices and proves nothing about later ones.")

    fun draw(input: Map<String, String>): Map<String, String> {
        if (closed.isEmpty()) error("The visible series has no closed bar.")
        val kind = input.getValue("kind")
        val words = input.getValue("label").trim()
        if (words.isEmpty() || words.any { it.isISOControl() }) error("The label needs plain words.")
        val shape = Call(kind, input).shape()
        val id = PREFIX + Hashing.sha256("${series.symbol}|$kind|" + shape.anchors.joinToString("|") { "${it.timeMs}:${it.price}" }).take(12)
        val own = drawings.own()
        if (own.any { it.id == id }) error("The same drawing is on the chart as $id.")
        if (own.size >= MAX_OWN) error("The chart holds $MAX_OWN drawings of Master AI. Remove one first.")
        val drawing = DrawingObject(id = id, tool = shape.tool, anchors = shape.anchors, label = shape.title + words,
            style = if (kind in EXPECTED) DrawingStyle(colorToken = "unknown", lineWidth = 1.5f, dashed = true) else DrawingStyle(colorToken = "info", lineWidth = 1.5f),
            createdAtEpochMs = nowMs, updatedAtEpochMs = nowMs, symbol = series.symbol)
        DrawingValidator.validate(drawing).firstOrNull()?.let { error(it) }
        val scope = ToolExecutionScope.current() ?: error("Drawing needs an active tool execution scope.")
        if (!scope.mutate { drawings.add(drawing) }) error("The chart did not take the drawing.")
        return mapOf("status" to "DRAWN", "id" to id, "kind" to kind, "from" to shape.anchors.minOf { it.timeMs }.toString(), "to" to shape.anchors.maxOf { it.timeMs }.toString(), "label" to drawing.label) +
            shape.facts + ("note" to shape.note)
    }

    private inner class Call(private val kind: String, private val input: Map<String, String>) {
        private val last = closed.last()
        private val lastMs = last.openTimeEpochMs

        fun shape(): Shape = when (kind) {
            "LEVEL" -> Shape(DrawingTool.HORIZONTAL_LINE, listOf(DrawingAnchor(seen("time1") ?: lastMs, price("price1"))))
            "NOTE" -> Shape(DrawingTool.TEXT_ANNOTATION, listOf(DrawingAnchor(seen("time1") ?: lastMs, price("price1"))))
            "LINE" -> Shape(DrawingTool.TRENDLINE, line())
            "FIBONACCI" -> Shape(DrawingTool.FIBONACCI_RETRACEMENT, line())
            "CHANNEL" -> line().let { Shape(DrawingTool.PARALLEL_CHANNEL, it + DrawingAnchor(it.first().timeMs, price("price3"))) }
            "ZONE" -> Shape(DrawingTool.RECTANGLE, listOf(DrawingAnchor(seen("time1") ?: needs("time1"), price("price1")), DrawingAnchor(seen("time2") ?: lastMs, price("price2"))))
            "PATH" -> {
                val corners = points().map { (t, p) -> DrawingAnchor(barOf("A point", t), p) }
                if (corners.size !in 2..MAX_POINTS) error("PATH needs 2 to $MAX_POINTS points.")
                Shape(DrawingTool.PATH, corners)
            }
            "PROJECTION" -> projection()
            "LONG_IDEA", "SHORT_IDEA" -> idea(kind == "LONG_IDEA")
            "RANGE" -> range()
            else -> error("There is no kind $kind.")
        }

        private fun needs(name: String): Nothing = error("$kind needs '$name'.")

        private fun line() = listOf(DrawingAnchor(seen("time1") ?: needs("time1"), price("price1")), DrawingAnchor(seen("time2") ?: needs("time2"), price("price2")))

        private fun near(name: String, p: Double): Double {
            val low = closed.minOf { it.low }
            val high = closed.maxOf { it.high }
            if (!(p >= low / 2 && p <= high * 2)) error("$name is far away from the visible prices ($low to $high).")
            return p
        }

        private fun price(name: String) = near(name, input[name]?.toDouble() ?: needs(name))

        /** The bar that holds the time, so the drawing keeps its place when the timeframe has gaps. */
        private fun barOf(name: String, t: Long): Long {
            if (t < closed.first().openTimeEpochMs) error("$name is before the first visible bar.")
            if (t >= lastMs + step) error("$name is after the last closed bar. Only ${EXPECTED.joinToString(", ")} reach into the future.")
            return closed[closed.binarySearchBy(t) { it.openTimeEpochMs }.let { if (it >= 0) it else -it - 2 }].openTimeEpochMs
        }

        private fun seen(name: String): Long? = input[name]?.let { barOf(name, instant(it)) }

        private fun later(name: String, t: Long): Long = t.also { if (it <= lastMs || it > lastMs + MAX_AHEAD * step) error("$name has to be 1 to $MAX_AHEAD bars after the last closed bar.") }

        private fun points(): List<Pair<Long, Double>> = (input["points"] ?: needs("points")).split(',').map { text ->
            val parts = text.split('@')
            val p = parts.getOrNull(1)?.trim()?.toDoubleOrNull()
            if (parts.size != 2 || p == null || !p.isFinite()) error("'${text.trim()}' is no point like 2026-01-31 14:00 @ 101.5.")
            instant(parts[0]) to near("A point", p)
        }.also { list -> if (list.zipWithNext().any { (a, b) -> b.first <= a.first }) error("The points need rising times.") }

        /** A way that the price may take. Several of them show several scenarios. */
        private fun projection(): Shape {
            val at = seen("time1") ?: lastMs
            val start = DrawingAnchor(at, if ("price1" in input) price("price1") else closed.first { it.openTimeEpochMs == at }.close)
            val way = if ("points" in input) points().map { (t, p) -> DrawingAnchor(later("A point", t), p) } else listOf(DrawingAnchor(later("time2", instant(input["time2"] ?: needs("time2"))), price("price2")))
            if (way.size >= MAX_POINTS) error("PROJECTION takes at most ${MAX_POINTS - 1} points.")
            return Shape(DrawingTool.PATH, listOf(start) + way, "AI projection, not observed: ", note = "A projection is an idea about the future. Nothing of it was observed.")
        }

        /** Entry, stop and target with what they need to pay. */
        private fun idea(long: Boolean): Shape {
            val (entry, stop, target) = listOf("price1", "price2", "price3").map(::price)
            if (if (long) !(stop < entry && entry < target) else !(target < entry && entry < stop)) error("price1 is the entry, price2 the stop and price3 the target. $kind needs ${if (long) "stop < entry < target" else "target < entry < stop"}.")
            val end = later("time2", input["time2"]?.let(::instant) ?: (lastMs + IDEA_BARS * step))
            val risk = abs(entry - stop)
            val reward = abs(target - entry)
            val paid = cost?.invoke(entry)
            val needed = paid?.let { (risk + it) / (risk + reward) }
            if (needed != null && needed >= 1) error("Entry and exit cost about ${number(paid)}, and the target is only ${number(reward)} away. The trade loses even when it reaches its target.")
            return Shape(if (long) DrawingTool.LONG_POSITION else DrawingTool.SHORT_POSITION, listOf(DrawingAnchor(lastMs, entry), DrawingAnchor(end, stop), DrawingAnchor(end, target)), "AI idea, no order, not observed: ",
                mapOf("rewardToRisk" to number(reward / risk), "reachedByChance" to "${percent(risk / (risk + reward))} of the cases: a price without direction reaches this target before this stop so often",
                    "neededAfterCosts" to (needed?.let { "${percent(it)} of the cases have to reach the target before the stop, else the trades lose" } ?: "unknown, because no costs are known for this market")),
                "An idea on the chart. FOT sent no order and tested nothing.")
        }

        /** Where the price was in most cases after so many bars. FOT calculates it, the model only says how far ahead. */
        private fun range(): Shape {
            val ahead = ((later("time2", instant(input["time2"] ?: needs("time2"))) - lastMs + step - 1) / step).toInt()
            val closes = closed.map { it.close }
            fun of(bars: Int) = PriceRange.of(closes, bars) ?: error("A range $bars bars ahead needs ${PriceRange.MIN_CASES * bars + 1} closed bars. The chart has ${closes.size}.")
            val r = of(ahead)
            val share = percent(r.share)
            if (!r.fits) error("A range for $share of the cases held only ${r.held} of ${r.checked} times in the later half of the chart: the price moved more than the bars before it had shown. So nothing was drawn.")
            fun at(bars: Int, p: Double) = DrawingAnchor(lastMs + bars * step, p)
            // The range grows faster at first, so it bends at a quarter of the way.
            val bend = if (ahead >= 4) of(ahead / 4) else null
            val outline = listOfNotNull(at(0, r.from), bend?.let { at(it.ahead, it.high) }, at(ahead, r.high), at(ahead, r.low), bend?.let { at(it.ahead, it.low) }, at(0, r.from))
            return Shape(DrawingTool.PATH, outline, "AI projection, not observed: $share range, held ${r.held} of ${r.checked} times. ",
                mapOf("low" to number(r.low), "high" to number(r.high), "bars" to "$ahead ahead, from the moves of the last ${r.bars} bars", "held" to "${r.held} of ${r.checked} times in the later half of the chart, each time with earlier bars only"),
                "After $ahead bars the close was so near in $share of the cases. The range says nothing about the direction, and the other cases go further.")
        }
    }

    private fun number(x: Double) = String.format(Locale.ROOT, "%.6g", x).let { if ('.' in it && 'e' !in it) it.trimEnd('0').trimEnd('.') else it }

    private fun percent(x: Double) = String.format(Locale.ROOT, "%.0f %%", x * 100)

    private fun instant(text: String): Long = text.trim().toLongOrNull()?.takeIf { it > 100_000_000_000L } ?: try {
        LocalDateTime.parse(text.trim().removeSuffix("UTC").trim().removeSuffix("Z").replace('T', ' ').take(16), FORMAT).toInstant(ZoneOffset.UTC).toEpochMilli()
    } catch (e: DateTimeParseException) { error("'${text.trim()}' is no time like 2026-01-31 14:00 UTC.") }

    companion object {
        const val PREFIX = "ai_"
        const val MAX_OWN = 30
        const val MAX_AHEAD = 200
        private const val MAX_POINTS = 8
        /** An idea without an end is drawn over so many bars. */
        private const val IDEA_BARS = 20
        /** They reach beyond the last closed bar. */
        private val EXPECTED = listOf("PROJECTION", "RANGE", "LONG_IDEA", "SHORT_IDEA")
        val KINDS = listOf("LEVEL", "LINE", "CHANNEL", "PATH", "ZONE", "NOTE", "FIBONACCI") + EXPECTED
        private val FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

        fun remove(drawings: ChartDrawings, id: String): Map<String, String> {
            if (!id.startsWith(PREFIX) || drawings.own().none { it.id == id }) error("Master AI has no drawing $id here.")
            val scope = ToolExecutionScope.current() ?: error("Drawing needs an active tool execution scope.")
            if (!scope.mutate { drawings.remove(id) }) error("The drawing is locked or gone.")
            return mapOf("status" to "REMOVED", "id" to id)
        }
    }
}
