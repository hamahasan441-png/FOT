package com.fot.core.autonomous.paper

import com.fot.core.model.Candle

/**
 * Takes the oldest bars out of a running session, so that it can go on without an end. A session counts its bars from
 * the first one it holds, so every bar number moves with them. The account, the open position and the waiting orders
 * stay as they are.
 */
object PaperSessionRoll {
    /** More than any indicator of a rule looks back, so its values are the ones of the whole series. */
    const val KEEP_BARS = 4_000

    class Rolled(val snapshot: PaperEngineSnapshot, val bars: List<Candle>)

    /**
     * Keeps the last [keepBars] of [bars], and more when a waiting order needs an older one. Records of bars that are
     * gone are dropped, except closed trades with their journal: they are the result. [keepRecords] shortens every
     * list of records further.
     */
    fun roll(session: PaperEngineSnapshot, bars: List<Candle>, keepBars: Int = KEEP_BARS, keepRecords: Int = Int.MAX_VALUE): Rolled {
        require(keepBars > 0 && keepRecords > 0)
        val needed = minOf(session.nextBarIndex - 1, session.pendingEntry?.signalBarIndex ?: Int.MAX_VALUE)
        val drop = (bars.size - keepBars).coerceAtMost(needed).coerceAtLeast(0)
        val kept = if (drop == 0) bars else bars.subList(drop, bars.size).toList()
        val sinceMs = kept.first().openTimeEpochMs
        val used = setOfNotNull(session.pendingEntry?.decisionId, session.position?.decisionId)
        fun PaperOrder.moved() = copy(signalBarIndex = signalBarIndex - drop, dueBarIndex = dueBarIndex - drop)
        fun PaperFill.moved() = copy(barIndex = barIndex - drop)
        return Rolled(
            session.copy(
                nextBarIndex = session.nextBarIndex - drop,
                startIndex = (session.startIndex - drop).coerceAtLeast(0),
                firstBarTimeMs = sinceMs,
                pendingEntry = session.pendingEntry?.moved(),
                pendingExit = session.pendingExit?.let { it.copy(dueIndex = (it.dueIndex - drop).coerceAtLeast(0)) },
                position = session.position?.let { p -> p.copy(entrySignalIndex = p.entrySignalIndex - drop, entryIndex = p.entryIndex - drop, fills = p.fills.map { it.moved() }) },
                decisions = session.decisions.filterIndexed { i, d -> d.id in used || d.timestampMs >= sinceMs && i >= session.decisions.size - keepRecords },
                orders = session.orders.filter { it.signalBarIndex >= drop }.takeLast(keepRecords).map { it.moved() },
                fills = session.fills.filter { it.barIndex >= drop }.takeLast(keepRecords).map { it.moved() },
                closedTrades = if (drop == 0) session.closedTrades else session.closedTrades.map { c ->
                    c.copy(trade = c.trade.copy(entrySignalIndex = c.trade.entrySignalIndex - drop, entryIndex = c.trade.entryIndex - drop, exitIndex = c.trade.exitIndex - drop,
                        fills = c.trade.fills.map { it.copy(index = it.index - drop) }))
                },
                audit = session.audit.filter { it.barIndex >= drop }.takeLast(keepRecords).map { it.copy(barIndex = it.barIndex - drop) },
                equityCurve = session.equityCurve.filter { it.barIndex >= drop }.takeLast(keepRecords).map { it.copy(barIndex = it.barIndex - drop) },
            ),
            kept,
        )
    }
}
