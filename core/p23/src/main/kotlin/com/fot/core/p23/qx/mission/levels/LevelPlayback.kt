package com.fot.core.p23.qx.mission.levels

import com.fot.core.charts.drawing.DrawingAnchor
import com.fot.core.charts.drawing.DrawingObject
import com.fot.core.charts.drawing.DrawingStyle
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.qx.mission.levels.LevelRequest.Companion.BAR
import java.util.Locale

/** Playback of a verified, already scored *outer* window. Nothing here fits a model or runs a fill.
 * A frame exposes only what had occurred by its time. Names and money are copied from the ledger. */
class LevelPlayback(record: LevelRecord, rule: LevelRule, symbol: String) {
    enum class Kind { FORECAST, TOUCH, LABEL, ENTRY, EXIT }
    data class Frame(
        val marketMs: Long, val kind: Kind, val id: String, val text: String,
        val drawings: List<DrawingObject>, val realizedR: Double? = null,
    ) {
        val lastClosedOpen get() = marketMs - Math.floorMod(marketMs, BAR) - BAR
    }

    private val frames: List<Frame>
    private val curve: DoubleArray
    val count get() = frames.size
    operator fun get(index: Int) = frames[index]
    fun equity(index: Int): List<Double> {
        require(index in frames.indices)
        val stride = (index / 240 + 1)
        return buildList {
            add(0.0)
            for (i in 0 until index step stride) add(curve[i])
            add(curve[index])
        }
    }

    init {
        val ledger = record.ledgers.getValue(rule.name)
        val points = ArrayList<Frame>()
        fun number(n: Double) = String.format(Locale.ROOT, "%.5f", n)
        val label = if (record.synthetic) "Synthetic replay" else "Historical replay"
        fun line(
            event: String, name: String, colour: String, from: Long, a: Double, at: Long, b: Double,
            tool: DrawingTool = DrawingTool.TRENDLINE,
        ) = DrawingObject(
            id = "level_" + Hashing.sha256("${record.choice.seal}/$event/$name/$at").take(16),
            tool = tool, anchors = listOf(DrawingAnchor(from, a), DrawingAnchor(at, b)),
            style = DrawingStyle(colorToken = colour), label = "$label · $name", symbol = symbol,
            createdAtEpochMs = at, updatedAtEpochMs = at, seenUntilMs = at,
        )
        val byId = record.predictions.associateBy { it.id }
        fun zone(p: LevelPrediction, at: Long) = line(p.id, p.source, if (p.support) "bull" else "bear",
            p.activated, p.level - 0.1 * p.atr, at, p.level + 0.1 * p.atr, DrawingTool.RECTANGLE)
        for (p in record.predictions) {
            val probabilities = LevelOutcome.entries.zip(p.probabilities).joinToString(" · ") { (name, value) -> "$name ${number(value)}" }
            points += Frame(p.predictedAt, Kind.FORECAST, p.id, "${p.source} · ${p.level} ± ${number(0.1 * p.atr)} · $probabilities",
                listOf(zone(p, p.predictedAt)))
            p.touchClose?.let { points += Frame(it, Kind.TOUCH, p.id, "First touch closed · ${p.level}", listOf(zone(p, it))) }
            points += Frame(p.outcomeAt, Kind.LABEL, p.id, p.outcome?.name ?: "Censored · ${p.censored}", listOf(zone(p, p.outcomeAt)))
        }
        for (trade in ledger.trades) {
            val side = if (trade.direction > 0) "Long" else "Short"
            val open = "$side ${trade.entry} · stop ${trade.stop} · target ${trade.target}"
            val at = trade.entryMs
            val end = trade.exitMs
            val price = trade.entry
            val event = trade.event
            fun position(t: Long) = listOfNotNull(
                byId[event]?.let { zone(it, t) },
                line(event, side, "accent", trade.decisionMs - BAR, price, t, price),
                line(event, "Stop", "bear", trade.decisionMs - BAR, trade.stop, t, trade.stop),
                line(event, "Target", "bull", trade.decisionMs - BAR, trade.target, t, trade.target),
            )
            points += Frame(at, Kind.ENTRY, event, open, position(at))
            val path = line(event, trade.reason, if (trade.net > 0) "bull" else "bear", at, price, end, trade.exit)
            points += Frame(end, Kind.EXIT, event, "$open · ${trade.reason} ${trade.exit} · ${number(trade.r)} R · " +
                "gross ${number(trade.gross)} − spread ${number(trade.spread)} − slippage ${number(trade.slippage)} − fees ${number(trade.fees)} = ${number(trade.net)}",
                position(end) + path, trade.r)
        }
        frames = points.sortedBy { it.marketMs }
        var net = 0.0
        curve = DoubleArray(count) { i -> net += frames[i].realizedR ?: 0.0; net }
    }
}
