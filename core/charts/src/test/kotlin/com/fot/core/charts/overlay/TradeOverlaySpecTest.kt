package com.fot.core.charts.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** V5 C03: the shared trade glyph and colour set. */
class TradeOverlaySpecTest {
    private fun trade(source: TradeSource, exit: TradePoint? = TradePoint(5_000, 110.0), r: Double? = 1.0) = TradeOverlay(
        tradeId = "t1", side = TradeSide.LONG, entry = TradePoint(1_000, 100.0), exit = exit, stop = 95.0, target = 110.0,
        partials = listOf(TradePoint(3_000, 105.0)), outcome = TradeOverlaySpec.outcomeOf(r, null, exit == null),
        stopHistory = listOf(TradePoint(3_000, 100.0)), rMultiple = r, source = source,
    )

    @Test
    fun markersDoNotDependOnSource() {
        val sigs = TradeSource.entries.map { TradeOverlaySpec.signature(trade(it)) }
        assertEquals(1, sigs.distinct().size)
    }

    @Test
    fun glyphsAndColoursFollowTheSpec() {
        val m = TradeOverlaySpec.markers(trade(TradeSource.BACKTEST)).associateBy { it.kind }
        assertEquals(TradeGlyph.TRIANGLE_UP, m.getValue(TradeMarkerKind.ENTRY).glyph)
        assertEquals(TradeColorRole.POSITIVE, m.getValue(TradeMarkerKind.ENTRY).color)
        assertEquals(TradeGlyph.CIRCLE, m.getValue(TradeMarkerKind.EXIT).glyph)
        assertEquals(TradeGlyph.DIAMOND, m.getValue(TradeMarkerKind.PARTIAL_EXIT).glyph)
        assertEquals(TradeGlyph.DOTTED_LEVEL, m.getValue(TradeMarkerKind.TRAILING_STOP).glyph)
        assertEquals(TradeColorRole.DANGER, m.getValue(TradeMarkerKind.STOP).color)
        assertEquals(TradeGlyph.TRIANGLE_DOWN, TradeOverlaySpec.glyph(TradeMarkerKind.ENTRY, TradeSide.SHORT))
        assertEquals(TradeColorRole.NEGATIVE, TradeOverlaySpec.color(TradeMarkerKind.ENTRY, TradeSide.SHORT))
    }

    @Test
    fun bracketShadingByOutcome() {
        assertEquals(TradeOutcome.WIN, TradeOverlaySpec.outcomeOf(1.2, null, false))
        assertEquals(TradeOutcome.LOSS, TradeOverlaySpec.outcomeOf(-1.0, null, false))
        assertEquals(TradeOutcome.BREAKEVEN, TradeOverlaySpec.outcomeOf(0.01, null, false))
        assertEquals(TradeOutcome.OPEN, TradeOverlaySpec.outcomeOf(null, null, true))
        assertEquals(TradeOutcome.LOSS, TradeOverlaySpec.outcomeOf(null, -3.0, false))
        assertEquals(TradeColorRole.POSITIVE, TradeOverlaySpec.bracketColor(TradeOutcome.WIN))
        assertEquals(TradeColorRole.NEGATIVE, TradeOverlaySpec.bracketColor(TradeOutcome.LOSS))
        assertEquals(TradeColorRole.INFO, TradeOverlaySpec.bracketColor(TradeOutcome.OPEN))
    }

    @Test
    fun openTradeHasNoExitMarkerAndHitTestUsesLastTime() {
        val open = trade(TradeSource.PAPER, exit = null, r = null)
        assertNull(TradeOverlaySpec.markers(open).firstOrNull { it.kind == TradeMarkerKind.EXIT })
        assertEquals("t1", TradeOverlaySpec.tradeAt(listOf(open), 9_000, lastTimeMs = 10_000)?.tradeId)
        assertNull(TradeOverlaySpec.tradeAt(listOf(trade(TradeSource.BACKTEST)), 9_000, lastTimeMs = 10_000))
    }

    @Test
    fun positionOverlayUnrealizedRUsesEnginesRiskPerUnit() {
        val p = PositionOverlay("p1", "XAUUSD", TradeSide.SHORT, TradePoint(0, 2000.0), 0.5, 2010.0, 1980.0, riskPerUnit = 10.0, riskStatus = "APPROVED", decisionId = "d1")
        assertEquals(1.5, p.unrealizedR(1985.0)!!, 1e-9)
        assertNull(p.copy(riskPerUnit = null).unrealizedR(1985.0))
        assertEquals("Paper short 0.5", p.sizeLabel())
    }

    @Test
    fun beforeItsExitATradeHasNoResult() {
        val t = TradeOverlay("a", TradeSide.LONG, TradePoint(1_000, 10.0), TradePoint(5_000, 12.0), stop = 9.0, target = 12.0, partials = listOf(TradePoint(3_000, 11.0)),
            outcome = TradeOutcome.WIN, stopHistory = listOf(TradePoint(4_000, 10.0)), rMultiple = 2.0, source = TradeSource.REPLAY)
        org.junit.Assert.assertNull(t.asOf(999))
        val early = t.asOf(3_500)!!
        assertEquals(t.copy(exit = null, outcome = TradeOutcome.OPEN, rMultiple = null, stopHistory = emptyList()), early)
        assertEquals(t, t.asOf(5_000))
        assertEquals("an open trade stays as it is", early, early.asOf(9_000))
    }
}
