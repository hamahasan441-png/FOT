package com.fot.core.charts.overlay

import kotlin.math.abs

enum class TradeSide { LONG, SHORT }

enum class TradeOutcome(val label: String) { WIN("Win"), LOSS("Loss"), BREAKEVEN("Breakeven"), OPEN("Open") }

/** Where a trade came from. The overlay looks the same for every source. */
enum class TradeSource(val label: String) { BACKTEST("Backtest"), REPLAY("Replay"), PAPER("Paper"), RULE("Approved rule") }

data class TradePoint(val timeMs: Long, val price: Double)

/**
 * V5 C03: one strategy trade drawn on the chart. Derived from engine output (backtest, replay or paper);
 * never persisted. [stopHistory] holds every stop level after the first when the stop moved
 * (a trailing or breakeven stop); [partials] holds partial exits.
 */
data class TradeOverlay(
    val tradeId: String,
    val side: TradeSide,
    val entry: TradePoint,
    val exit: TradePoint?,
    val stop: Double?,
    val target: Double?,
    val partials: List<TradePoint> = emptyList(),
    val outcome: TradeOutcome,
    val stopHistory: List<TradePoint> = emptyList(),
    val rMultiple: Double? = null,
    val source: TradeSource,
) {
    val isOpen: Boolean get() = exit == null

    /** What was known of the trade at [timeMs]: nothing before the entry, and no exit or result before the exit. */
    fun asOf(timeMs: Long): TradeOverlay? = when {
        entry.timeMs > timeMs -> null
        exit == null || exit.timeMs <= timeMs -> this
        else -> copy(exit = null, outcome = TradeOutcome.OPEN, rMultiple = null, partials = partials.filter { it.timeMs <= timeMs }, stopHistory = stopHistory.filter { it.timeMs <= timeMs })
    }
}

enum class TradeMarkerKind(val label: String) {
    ENTRY("Entry"),
    EXIT("Exit"),
    STOP("Stop"),
    TARGET("Target"),
    TRAILING_STOP("Trailing stop"),
    PARTIAL_EXIT("Partial exit"),
}

enum class TradeGlyph { TRIANGLE_UP, TRIANGLE_DOWN, CIRCLE, DIAMOND, DASHED_LEVEL, DOTTED_LEVEL }

/** Colour roles from the chart palette (`06 §1.3`): `positive`/`negative` candle pair, `danger`, `info`, `structure`. */
enum class TradeColorRole { POSITIVE, NEGATIVE, DANGER, INFO, STRUCTURE }

data class TradeMarker(
    val kind: TradeMarkerKind,
    val glyph: TradeGlyph,
    val color: TradeColorRole,
    val timeMs: Long,
    val price: Double,
)

/**
 * The one glyph and colour set for trades (`06 §1.3`, trade overlay row). Backtest, replay and paper
 * views all draw through [markers] and [bracketColor], so a trade looks the same in each.
 */
object TradeOverlaySpec {
    /** Breakeven band: |net| below this share of the planned risk counts as breakeven. */
    const val BREAKEVEN_R = 0.05

    fun glyph(kind: TradeMarkerKind, side: TradeSide): TradeGlyph = when (kind) {
        TradeMarkerKind.ENTRY -> if (side == TradeSide.LONG) TradeGlyph.TRIANGLE_UP else TradeGlyph.TRIANGLE_DOWN
        TradeMarkerKind.EXIT -> TradeGlyph.CIRCLE
        TradeMarkerKind.PARTIAL_EXIT -> TradeGlyph.DIAMOND
        TradeMarkerKind.STOP, TradeMarkerKind.TARGET -> TradeGlyph.DASHED_LEVEL
        TradeMarkerKind.TRAILING_STOP -> TradeGlyph.DOTTED_LEVEL
    }

    fun color(kind: TradeMarkerKind, side: TradeSide): TradeColorRole = when (kind) {
        TradeMarkerKind.ENTRY -> if (side == TradeSide.LONG) TradeColorRole.POSITIVE else TradeColorRole.NEGATIVE
        TradeMarkerKind.EXIT, TradeMarkerKind.PARTIAL_EXIT -> TradeColorRole.STRUCTURE
        TradeMarkerKind.STOP, TradeMarkerKind.TRAILING_STOP -> TradeColorRole.DANGER
        TradeMarkerKind.TARGET -> TradeColorRole.POSITIVE
    }

    /** Fill of the entry-to-exit bracket, by outcome. */
    fun bracketColor(outcome: TradeOutcome): TradeColorRole = when (outcome) {
        TradeOutcome.WIN -> TradeColorRole.POSITIVE
        TradeOutcome.LOSS -> TradeColorRole.NEGATIVE
        TradeOutcome.BREAKEVEN -> TradeColorRole.STRUCTURE
        TradeOutcome.OPEN -> TradeColorRole.INFO
    }

    fun outcomeOf(rMultiple: Double?, netPnl: Double?, open: Boolean): TradeOutcome = when {
        open -> TradeOutcome.OPEN
        rMultiple != null && rMultiple.isFinite() -> when {
            abs(rMultiple) < BREAKEVEN_R -> TradeOutcome.BREAKEVEN
            rMultiple > 0 -> TradeOutcome.WIN
            else -> TradeOutcome.LOSS
        }
        netPnl != null && netPnl.isFinite() -> when {
            netPnl > 0 -> TradeOutcome.WIN
            netPnl < 0 -> TradeOutcome.LOSS
            else -> TradeOutcome.BREAKEVEN
        }
        else -> TradeOutcome.BREAKEVEN
    }

    /**
     * Markers for one trade, in draw order. Depends only on the overlay's prices, times and side, never
     * on [TradeOverlay.source], which is what keeps the three views identical.
     */
    fun markers(trade: TradeOverlay): List<TradeMarker> {
        val out = ArrayList<TradeMarker>()
        fun add(kind: TradeMarkerKind, timeMs: Long, price: Double) {
            if (price.isFinite()) out += TradeMarker(kind, glyph(kind, trade.side), color(kind, trade.side), timeMs, price)
        }
        trade.stop?.let { add(TradeMarkerKind.STOP, trade.entry.timeMs, it) }
        trade.target?.let { add(TradeMarkerKind.TARGET, trade.entry.timeMs, it) }
        trade.stopHistory.forEach { add(TradeMarkerKind.TRAILING_STOP, it.timeMs, it.price) }
        add(TradeMarkerKind.ENTRY, trade.entry.timeMs, trade.entry.price)
        trade.partials.forEach { add(TradeMarkerKind.PARTIAL_EXIT, it.timeMs, it.price) }
        trade.exit?.let { add(TradeMarkerKind.EXIT, it.timeMs, it.price) }
        return out
    }

    /** Source-free form of a trade used to compare the three views. */
    fun signature(trade: TradeOverlay): List<Any?> =
        listOf(trade.side, bracketColor(trade.outcome), trade.outcome) + markers(trade)

    /**
     * The trade whose bracket spans [timeMs] (entry to exit, or entry onward for an open trade).
     * When brackets overlap the latest entry wins. [lastTimeMs] closes open brackets.
     */
    fun tradeAt(trades: List<TradeOverlay>, timeMs: Long, lastTimeMs: Long): TradeOverlay? =
        trades.filter { t -> timeMs >= t.entry.timeMs && timeMs <= (t.exit?.timeMs ?: lastTimeMs) }
            .maxByOrNull { it.entry.timeMs }
}

/**
 * V5 C03: the open paper position on the chart. Every level comes from the paper engine and the Risk
 * Engine decision that admitted the trade; this class computes no risk verdict of its own.
 */
data class PositionOverlay(
    val positionId: String,
    val symbol: String,
    val side: TradeSide,
    val entry: TradePoint,
    val quantity: Double,
    val stop: Double?,
    val target: Double?,
    val riskPerUnit: Double?,
    /** Risk Engine status recorded at entry, as the engine labelled it. */
    val riskStatus: String,
    val decisionId: String,
) {
    /** Unrealized R at [lastPrice]: price move in the trade's favour divided by the planned risk per unit. */
    fun unrealizedR(lastPrice: Double): Double? {
        val risk = riskPerUnit ?: return null
        if (!risk.isFinite() || risk <= 0.0 || !lastPrice.isFinite()) return null
        val move = if (side == TradeSide.LONG) lastPrice - entry.price else entry.price - lastPrice
        return move / risk
    }

    fun sizeLabel(): String = "Paper ${side.name.lowercase()} ${trimQty(quantity)}"

    private fun trimQty(q: Double): String =
        if (q == Math.rint(q)) q.toLong().toString() else String.format(java.util.Locale.US, "%.4f", q).trimEnd('0').trimEnd('.')
}
