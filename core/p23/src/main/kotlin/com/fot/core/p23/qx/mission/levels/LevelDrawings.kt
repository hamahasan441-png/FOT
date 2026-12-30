package com.fot.core.p23.qx.mission.levels

import com.fot.core.charts.drawing.DrawingAnchor
import com.fot.core.charts.drawing.DrawingObject
import com.fot.core.charts.drawing.DrawingStyle
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.qx.mission.MissionEvidence

internal object LevelDrawings {
    fun make(records: List<LevelRecord>, symbol: String, now: Long): List<MissionEvidence> {
        val recordsWithTrades = records.filter { it.chosen.trades.isNotEmpty() }
        val example = recordsWithTrades.lastOrNull() ?: records.lastOrNull() ?: return emptyList()
        val key = example.choice.seal
        val prefix = if (example.synthetic) "Synthetic · " else "Historical · "
        val rule = if (example.chosen.trades.isEmpty()) LevelRule.RECLAIM else example.choice.rule
        val trades = example.ledgers.getValue(rule.name).trades.takeLast(5)
        fun line(
            event: String, label: String, start: Long, a: Double, end: Long, b: Double,
            style: String, seen: Long, tool: DrawingTool = DrawingTool.TRENDLINE,
        ) = DrawingObject(
            id = "level_" + Hashing.sha256("$key/$event/$label").take(16), tool = tool,
            anchors = listOf(DrawingAnchor(start, a), DrawingAnchor(end, b)),
            style = DrawingStyle(colorToken = style), label = prefix + label, symbol = symbol,
            createdAtEpochMs = now, updatedAtEpochMs = now, seenUntilMs = maxOf(seen, end),
        )
        return buildList {
            val rows = example.predictions.filter { p -> trades.isEmpty() || trades.any { it.event == p.id } }.takeLast(5)
            if (rows.isNotEmpty()) add(MissionEvidence(prefix + "Approach zones",
                "Frozen at the M5 close. H1 pivots start only after two later H1 closes.",
                rows.map { p ->
                    line(p.id, p.source, p.activated, p.level - 0.1 * p.atr, p.predictedAt, p.level + 0.1 * p.atr,
                        if (p.support) "bull" else "bear", p.predictedAt, DrawingTool.RECTANGLE)
                }))
            if (trades.isNotEmpty()) add(MissionEvidence(prefix + rule.title,
                "Outer window ${example.choice.index + 1} · filled entries, exits, stops and targets. ${example.digest}",
                trades.flatMap { t ->
                    val colour = if (t.net > 0) "bull" else "bear"
                    listOf(
                        line(t.event, "${t.reason} · ${t.r} R", t.entryMs, t.entry, t.exitMs, t.exit, colour, t.exitMs),
                        line(t.event, "Stop", t.entryMs, t.stop, t.exitMs, t.stop, "bear", t.exitMs),
                        line(t.event, "Target", t.entryMs, t.target, t.exitMs, t.target, "bull", t.exitMs),
                    )
                }))
        }
    }
}
