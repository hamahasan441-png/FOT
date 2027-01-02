package com.fot.core.autonomous.live

import com.fot.core.autonomous.live.ResearchEventKind.*

enum class CursorState { WORKING, WAITING }

/** Where a part of Master AI works now. [price] is null when the work is about a time only. */
data class ResearchCursor(val role: ResearchRole, val timeMs: Long, val price: Double?, val text: String, val state: CursorState, val seq: Long)

enum class CursorCount(val label: String, val most: Int?) { ONE("1", 1), TWO("2", 2), FOUR("4", 4), SIX("6", 6), AUTO("Automatic", null) }

/**
 * Turns events into cursors. A cursor stands only where an event of its role was, and it leaves when
 * the work is over. When events come faster than the eye can follow, older places are left out here;
 * the events themselves stay in the journal.
 */
class CursorDirector(private val dwellMs: Long = 420L, private val lingerMs: Long = 3_500L) {
    private class Lane {
        val places = ArrayDeque<ResearchCursor>()
        var shownAt = 0L
        var heardAt = 0L
        /** True between the start and the end of a step of this role. */
        var busy = false
    }

    private val lanes = LinkedHashMap<ResearchRole, Lane>()
    private var waiting: String? = null
    private var market: LiveMarket? = null

    fun accept(e: ResearchEvent, nowMs: Long) {
        when (e.kind) {
            RESEARCH_STARTED -> { lanes.clear(); waiting = null; market = null }
            RESEARCH_COMPLETED -> { lanes.clear(); waiting = null; return }
            RESEARCH_WAITING -> { waiting = e.text; lanes.keys.retainAll(setOf(ResearchRole.MASTER_AI)); place(e, ResearchRole.MASTER_AI, e.toMs, null, e.text, nowMs); return }
            else -> waiting = null
        }
        // A place on another chart says nothing about this one.
        if (e.market != null && market?.sameAs(e.market) == false) lanes.values.forEach { it.places.clear() }
        market = e.market ?: market
        when (e.kind) {
            STAGE_STARTED -> { place(e, e.role, e.toMs, null, e.text, nowMs); lanes[e.role]?.busy = true }
            STAGE_COMPLETED -> lanes[e.role]?.let { it.busy = false; it.heardAt = nowMs }
            WALK_FORWARD_WINDOW_STARTED -> place(e, e.role, e.values["trainToMs"]?.toLong(), null, "${if (e.values["fixed"] == 1.0) "Window" else "Trains window"} ${e.values["window"]?.toInt()}", nowMs)
            WALK_FORWARD_WINDOW_FROZEN -> place(e, e.role, e.values["testFromMs"]?.toLong(), null, "Frozen: ${e.text}", nowMs)
            WALK_FORWARD_WINDOW_COMPLETED -> place(e, e.role, e.values["testToMs"]?.toLong(), null, e.text, nowMs)
            BARS_TESTED -> place(e, e.role, e.fromMs, e.price, "Tests bar ${e.values["bar"]?.toInt()} of ${e.values["bars"]?.toInt()}", nowMs)
            TRADE_OPENED -> place(e, ResearchRole.RISK, e.fromMs, e.price, if (e.values["side"] == -1.0) "Short, stop and target set" else "Long, stop and target set", nowMs)
            TRADE_CLOSED -> place(e, ResearchRole.RISK, e.toMs, e.toPrice, "${e.text.lowercase().replace('_', ' ')} ${String.format(java.util.Locale.ROOT, "%+.1f R", e.values["r"] ?: 0.0)}", nowMs)
            BACKTEST_COMPLETED, DATASET_REQUESTED -> Unit
            else -> place(e, e.role, e.toMs ?: e.fromMs, e.price?.let { p -> e.toPrice?.let { (p + it) / 2 } ?: p }, e.text, nowMs)
        }
    }

    private fun place(e: ResearchEvent, role: ResearchRole, timeMs: Long?, price: Double?, text: String, nowMs: Long) {
        if (timeMs == null) return
        val lane = lanes.getOrPut(role) { Lane() }
        lane.heardAt = nowMs
        val next = ResearchCursor(role, timeMs, price, text.take(MAX_TEXT), if (waiting != null) CursorState.WAITING else CursorState.WORKING, e.seq)
        // The next bar of a test replaces the last one: the way between them is not worth a queue.
        if (e.kind.flow && lane.places.isNotEmpty()) { lane.places.removeLast(); if (lane.places.isEmpty()) { lane.places.addLast(next); return } }
        lane.places.addLast(next)
        while (lane.places.size > MAX_QUEUE) lane.places.removeAt(1)
    }

    /** The cursors to show now, the one with the newest work first. */
    fun cursors(nowMs: Long, count: CursorCount, wide: Boolean = false): List<ResearchCursor> {
        for (lane in lanes.values) if (lane.places.size > 1 && nowMs - lane.shownAt >= dwellMs) { lane.places.removeFirst(); lane.shownAt = nowMs }
        lanes.values.removeAll { waiting == null && !it.busy && it.places.size <= 1 && nowMs - it.heardAt > lingerMs }
        return lanes.entries.mapNotNull { (_, lane) -> lane.places.firstOrNull() }.sortedByDescending { it.seq }.take(count.most ?: if (wide) 6 else 4)
    }

    companion object {
        const val MAX_QUEUE = 8
        private const val MAX_TEXT = 60
    }
}

/** Places the names of the cursors. The point of a cursor never moves away from its bar; only its name does. */
object CursorLabels {
    data class Box(val left: Float, val top: Float, val width: Float, val height: Float) {
        fun hits(o: Box) = left < o.left + o.width && o.left < left + width && top < o.top + o.height && o.top < top + height
    }

    /** [points] are the tips, [sizes] the sizes of the names, in the same order. The first one has the first choice. */
    fun place(points: List<Pair<Float, Float>>, sizes: List<Pair<Float, Float>>, width: Float, height: Float, gap: Float): List<Box> {
        val taken = ArrayList<Box>()
        return points.zip(sizes) { (x, y), (w, h) ->
            fun box(right: Boolean, step: Int) = Box((if (right) x + gap else x - gap - w).coerceIn(0f, maxOf(0f, width - w)), (y + gap + step * (h + gap / 2)).coerceIn(0f, maxOf(0f, height - h)), w, h)
            val tries = sequence { for (n in 0..12) for (s in if (n == 0) listOf(0) else listOf(n, -n)) { yield(box(x + gap + w <= width, s)); yield(box(x + gap + w > width, s)) } }
            val free = tries.firstOrNull { b -> taken.none(b::hits) } ?: box(true, 0)
            free.also(taken::add)
        }
    }
}
