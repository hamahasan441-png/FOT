package com.fot.core.autonomous.event

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class ExchangeTest {
    private val spec = InstrumentSpec("TEST", BigDecimal("0.1"), BigDecimal("0.01"), makerFeePct = 0.01, takerFeePct = 0.05)
    private val reports = ArrayList<Report>()

    private fun exchange(f: Fidelity, change: Assumptions.() -> Assumptions = { this }) = Exchange(spec, Assumptions(f).change()) { reports += it }
    private fun fills(id: String) = reports.filter { it.orderId == id }.mapNotNull { it.event as? OrderEvent.Filled }.map { it.ticks to it.lots }
    private fun last(id: String) = reports.last { it.orderId == id }.event
    private fun buy(id: String, lots: Long, limit: Long? = null) = OrderRequest(id, Side.BUY, if (limit == null) OrderType.MARKET else OrderType.LIMIT, lots, limit)
    private fun sell(id: String, lots: Long, limit: Long? = null) = buy(id, lots, limit).copy(side = Side.SELL)
    private fun snapshot(at: Long, seq: Long = at) = DepthSnapshot(at, seq, listOf(100L to 10L, 99L to 20L), listOf(101L to 5L, 102L to 7L, 103L to 9L))
    private fun trade(at: Long, ticks: Long, lots: Long, taker: Side? = null) = TradeTick(at, at, ticks, lots, taker)
    private fun bar(n: Int, open: Long, high: Long, low: Long, close: Long, lots: Long = 1000) = BarTick(n * 60_000_000L, (n + 1) * 60_000_000L, n.toLong(), open, high, low, close, lots)

    @Test fun aMarketOrderTakesLevelByLevelAndNoLotTwice() {
        val x = exchange(Fidelity.DEPTH)
        x.on(snapshot(1))
        x.submit(2, buy("a", 8))
        assertEquals(listOf(101L to 5L, 102L to 3L), fills("a"))
        x.submit(3, buy("b", 5))
        assertEquals(listOf(102L to 4L, 103L to 1L), fills("b"))
        // The book says that these levels are still the same, so what was taken stays taken.
        x.on(DepthUpdate(4, 4, 1, listOf(98L to 1L), emptyList()))
        x.submit(5, buy("c", 20))
        assertEquals(listOf(103L to 8L), fills("c"))
        assertTrue((last("c") as OrderEvent.Canceled).reason.contains("too thin"))
        // New lots at a level can be taken.
        x.on(DepthUpdate(6, 6, 4, emptyList(), listOf(101L to 6L)))
        x.submit(7, buy("d", 6))
        assertEquals(listOf(101L to 6L), fills("d"))
    }

    @Test fun aRestingOrderWaitsForTheLotsInFrontOfIt() {
        val x = exchange(Fidelity.DEPTH)
        x.on(snapshot(1))
        x.submit(2, buy("a", 3, 100))
        x.submit(2, buy("b", 4, 100))
        x.on(trade(3, 100, 6, Side.SELL))
        assertEquals(emptyList<Any>(), fills("a"))
        // A buyer took this one, so it says nothing about the waiting bids.
        x.on(trade(4, 100, 50, Side.BUY))
        assertEquals(emptyList<Any>(), fills("a"))
        // 4 lots are still in front. The other 5 are shared by both orders in their order.
        x.on(trade(5, 100, 9, Side.SELL))
        assertEquals(listOf(100L to 3L), fills("a"))
        assertEquals(listOf(100L to 2L), fills("b"))
        assertTrue((reports.last { it.event is OrderEvent.Filled }.event as OrderEvent.Filled).maker)
    }

    @Test fun whoLeavesTheLineMakesItShorterAndWhoComesDoesNot() {
        val x = exchange(Fidelity.DEPTH)
        x.on(snapshot(1))
        x.submit(2, buy("a", 3, 100))
        x.on(DepthUpdate(3, 3, 1, listOf(100L to 2L), emptyList()))
        x.on(DepthUpdate(4, 4, 3, listOf(100L to 90L), emptyList()))
        x.on(trade(5, 100, 4, Side.SELL))
        assertEquals(listOf(100L to 2L), fills("a"))
    }

    @Test fun aPriceBelowTheKnownLevelsHasAnUnknownLine() {
        val x = exchange(Fidelity.DEPTH)
        x.on(snapshot(1))
        x.submit(2, buy("a", 3, 95))
        x.on(trade(3, 95, 1000, Side.SELL))
        assertEquals(emptyList<Any>(), fills("a"))
        // A trade below the order went through it, but it cannot give more than it had.
        x.on(trade(4, 94, 2, Side.SELL))
        assertEquals(listOf(95L to 2L), fills("a"))
    }

    @Test fun aHoleInTheBookStopsFillsUntilTheNextSnapshot() {
        val x = exchange(Fidelity.DEPTH)
        x.on(snapshot(1))
        x.on(DepthUpdate(3, 9, 7, emptyList(), listOf(101L to 50L)))
        assertEquals(BookState.HOLE, x.book.state)
        assertNull(x.book.bestAsk)
        x.submit(4, buy("a", 2))
        assertEquals(emptyList<Any>(), fills("a"))
        x.on(snapshot(5, 10))
        assertEquals(listOf(101L to 2L), fills("a"))
        assertEquals(1, x.book.holes)
    }

    @Test fun aBookWhoseSidesCrossIsNotUsed() {
        val x = exchange(Fidelity.DEPTH)
        x.on(DepthSnapshot(1, 1, listOf(102L to 1L), listOf(101L to 1L)))
        assertEquals(BookState.HOLE, x.book.state)
    }

    @Test fun oneTradeTooSmallForAMarketOrderFillsOnlyItsPart() {
        val x = exchange(Fidelity.TRADES) { copy(slippagePct = 1.0) }
        x.on(trade(1, 1000, 5))
        x.submit(2, buy("a", 7))
        assertEquals(emptyList<Any>(), fills("a"))
        x.on(trade(3, 1000, 4))
        x.on(trade(4, 1100, 4))
        assertEquals(listOf(1010L to 4L, 1111L to 3L), fills("a"))
    }

    @Test fun withTradesOnlyATouchDoesNotFill() {
        val x = exchange(Fidelity.TRADES)
        x.on(trade(1, 1000, 5))
        x.submit(2, buy("a", 5, 990))
        x.on(trade(3, 990, 100, Side.SELL))
        assertEquals(emptyList<Any>(), fills("a"))
        x.on(trade(4, 989, 3, Side.SELL))
        assertEquals(listOf(990L to 3L), fills("a"))
    }

    @Test fun aStopGetsThePriceAfterItsTrigger() {
        val x = exchange(Fidelity.TRADES)
        x.on(trade(1, 1000, 5))
        x.submit(2, buy("in", 5))
        x.on(trade(3, 1000, 5))
        x.submit(4, OrderRequest("stop", Side.SELL, OrderType.STOP, 5, trigger = 950, reduceOnly = true))
        x.on(trade(5, 951, 5))
        x.on(trade(6, 940, 50))
        assertTrue(last("stop") is OrderEvent.Triggered)
        x.on(trade(7, 930, 50))
        assertEquals(listOf(930L to 5L), fills("stop"))
        assertEquals(0L, x.position.lots)
        assertEquals(5 * (930 - 1000) * spec.unit, x.position.realized, 1e-9)
    }

    @Test fun aStopLimitDoesNotSellBelowItsLimit() {
        val x = exchange(Fidelity.TRADES)
        x.on(trade(1, 1000, 5))
        x.submit(2, buy("in", 5))
        x.on(trade(3, 1000, 5))
        x.submit(4, OrderRequest("s", Side.SELL, OrderType.STOP_LIMIT, 5, limit = 945, trigger = 950, reduceOnly = true))
        x.on(trade(5, 940, 50))
        x.on(trade(6, 930, 50))
        assertEquals(emptyList<Any>(), fills("s"))
        x.on(trade(7, 946, 2))
        assertEquals(listOf(945L to 2L), fills("s"))
    }

    @Test fun ordersThatMakeNoSenseAreRejected() {
        val x = exchange(Fidelity.DEPTH)
        x.on(snapshot(1))
        fun reason(r: OrderRequest): String { x.submit(2, r); return (last(r.id) as OrderEvent.Rejected).reason }
        assertTrue(reason(buy("post", 1, 101).copy(postOnly = true)).contains("take a price"))
        assertTrue(reason(sell("close", 1).copy(reduceOnly = true)).contains("no position"))
        assertTrue(reason(buy("late", 1, 99).copy(tif = TimeInForce.GTD, expiresUs = 2)).contains("passed"))
        assertTrue(reason(buy("zero", 0)).contains("positive"))
        x.submit(3, buy("same", 1, 90))
        x.submit(4, buy("same", 1, 90))
        assertTrue((last("same") as OrderEvent.Rejected).reason.contains("before"))
    }

    @Test fun immediateOrdersDoNotRest() {
        val x = exchange(Fidelity.DEPTH)
        x.on(snapshot(1))
        x.submit(2, buy("ioc", 9, 101).copy(tif = TimeInForce.IOC))
        assertEquals(listOf(101L to 5L), fills("ioc"))
        assertTrue(last("ioc") is OrderEvent.Canceled)
        x.submit(3, buy("fok", 20, 103).copy(tif = TimeInForce.FOK))
        assertEquals(emptyList<Any>(), fills("fok"))
        assertTrue(last("fok") is OrderEvent.Canceled)
        x.submit(4, buy("fok2", 16, 103).copy(tif = TimeInForce.FOK))
        assertEquals(listOf(102L to 7L, 103L to 9L), fills("fok2"))
        assertTrue(x.open().isEmpty())
    }

    @Test fun anOrderWithAnEndTimeExpiresBeforeALaterTrade() {
        val x = exchange(Fidelity.TRADES)
        x.on(trade(1, 1000, 5))
        x.submit(2, buy("a", 5, 990).copy(tif = TimeInForce.GTD, expiresUs = 10))
        x.on(trade(11, 900, 50))
        assertEquals(OrderEvent.Expired(10), last("a"))
    }

    @Test fun insideABarTheStopComesFirst() {
        val x = exchange(Fidelity.BARS)
        x.on(bar(0, 1000, 1010, 990, 1000))
        x.submit(60_000_000, buy("in", 5).copy(bracket = Bracket(stopTicks = 20.0, targetR = 1.0)))
        x.on(bar(1, 1000, 1030, 970, 1010))
        assertEquals(listOf(1000L to 5L), fills("in"))
        assertEquals(listOf(980L to 5L), fills("in.stop"))
        assertTrue(last("in.target") is OrderEvent.Canceled)
        assertEquals(1, x.unclearBars)
        assertEquals(0L, x.position.lots)
    }

    @Test fun aBarThatOpensBehindTheStopFillsAtItsOpen() {
        val x = exchange(Fidelity.BARS)
        x.submit(0, buy("in", 5).copy(bracket = Bracket(stopTicks = 20.0, targetTicks = 30.0)))
        x.on(bar(0, 1000, 1010, 990, 1000))
        x.on(bar(1, 950, 1100, 940, 1000))
        assertEquals(listOf(950L to 5L), fills("in.stop"))
    }

    @Test fun aTargetNeedsAPriceBeyondItUnlessTheCandleRulesApply() {
        for (rules in listOf(false, true)) {
            reports.clear()
            val x = exchange(Fidelity.BARS) { copy(candleRules = rules) }
            x.submit(0, buy("in", 5).copy(bracket = Bracket(stopTicks = 50.0, targetTicks = 30.0)))
            x.on(bar(0, 1000, 1010, 990, 1000))
            x.on(bar(1, 1000, 1030, 990, 1000))
            assertEquals(if (rules) listOf(1030L to 5L) else emptyList(), fills("in.target"))
        }
    }

    @Test fun anOrderThatArrivesInsideABarWaitsForTheNextOne() {
        val x = exchange(Fidelity.BARS)
        x.on(bar(0, 1000, 1010, 990, 1000))
        x.submit(60_000_000 + 5_000_000, buy("a", 5))
        x.on(bar(1, 1000, 1010, 990, 1005))
        assertEquals(emptyList<Any>(), fills("a"))
        x.on(bar(2, 1006, 1010, 990, 1005))
        assertEquals(listOf(1006L to 5L), fills("a"))
    }

    @Test fun exitsGrowWithTheEntryAndEndIt() {
        val x = exchange(Fidelity.TRADES)
        x.on(trade(1, 1000, 5))
        x.submit(2, buy("in", 10, 1001).copy(bracket = Bracket(stopTicks = 20.0, targetTicks = 20.0)))
        x.on(trade(3, 1000, 4))
        assertEquals(4L, x.open()["in.stop"])
        x.on(trade(4, 1000, 3))
        assertEquals(mapOf("in" to 3L, "in.stop" to 7L, "in.target" to 7L), x.open())
        // A part of the target makes the stop smaller, and the rest of the entry ends.
        x.on(trade(5, 1021, 2, Side.BUY))
        assertEquals(mapOf("in.stop" to 5L, "in.target" to 5L), x.open().filterKeys { it != "in" })
        assertTrue("in" !in x.open())
        assertEquals(Math.abs(x.position.lots), x.open().getValue("in.stop"))
    }

    @Test fun aMarketExitTakesTheBracketWithIt() {
        val x = exchange(Fidelity.TRADES)
        x.on(trade(1, 1000, 5))
        x.submit(2, buy("in", 5).copy(bracket = Bracket(stopTicks = 20.0)))
        x.on(trade(3, 1000, 9))
        x.submit(4, sell("out", 50).copy(reduceOnly = true))
        x.on(trade(5, 1001, 9))
        assertEquals(listOf(1001L to 5L), fills("out"))
        assertEquals(emptyMap<String, Long>(), x.open())
    }

    @Test fun aNewPriceGoesToTheEndOfTheLine() {
        val x = exchange(Fidelity.DEPTH)
        x.on(snapshot(1))
        x.submit(2, buy("a", 3, 100))
        x.on(trade(3, 100, 9, Side.SELL))
        x.change(4, "a", 3, 99, null)
        x.on(trade(5, 99, 20, Side.SELL))
        assertEquals(emptyList<Any>(), fills("a"))
        x.change(6, "a", 3, 101, null)
        assertEquals(listOf(101L to 3L), fills("a"))
        x.change(7, "a", 5, 101, null)
        assertTrue(last("a") is OrderEvent.RequestRefused)
    }

    @Test fun quotesWithoutAmountsFillATakerButGiveNoLine() {
        val x = exchange(Fidelity.QUOTES)
        x.on(QuoteTick(1, 1, 100, 0, 101, 0))
        x.submit(2, buy("t", 500))
        assertEquals(listOf(101L to 500L), fills("t"))
        x.submit(3, buy("r", 5, 100))
        x.on(TradeTick(4, 4, 100, 900, Side.SELL))
        assertEquals(emptyList<Any>(), fills("r"))
        x.on(QuoteTick(5, 5, 99, 0, 100, 0))
        assertEquals(listOf(100L to 5L), fills("r"))
    }

    @Test fun aDealerCanQuoteOnePriceForBothSidesButNotABidAboveTheAsk() {
        val x = exchange(Fidelity.QUOTES)
        x.on(QuoteTick(1, 1, 100, 0, 100, 0))
        x.submit(2, buy("t", 5))
        assertEquals(listOf(100L to 5L), fills("t"))
        x.on(QuoteTick(3, 3, 101, 0, 100, 0))
        x.submit(4, buy("u", 5))
        assertEquals(emptyList<Any>(), fills("u"))
        // Orders of one exchange at the same price would have traded with each other.
        val book = OrderBook().apply { apply(DepthSnapshot(1, 1, listOf(100L to 1L), listOf(100L to 1L))) }
        assertEquals(BookState.HOLE, book.state)
    }

    @Test fun moneyIsCountedOnce() {
        val p = PositionBook(spec)
        p.fill(Side.BUY, 1000, 10, 1.0)
        p.fill(Side.BUY, 1100, 10, 1.0)
        assertEquals(1050.0, p.averageTicks, 1e-9)
        p.fill(Side.SELL, 1200, 30, 1.0)
        assertEquals(-10L, p.lots)
        assertEquals(1200.0, p.averageTicks, 1e-9)
        assertEquals(150 * 20 * spec.unit, p.realized, 1e-9)
        assertEquals(0.0, p.imbalance(1300), 1e-9)
        // A short position receives a positive rate.
        assertEquals(-10 * 1200 * spec.unit * 0.0001, p.fund(0.01, 1200), 1e-12)
        assertEquals((150 * 20 - 10 * 100) * spec.unit - 3.0 + 10 * 1200 * spec.unit * 0.0001, p.result(1300), 1e-9)
    }

    @Test fun anOrderAcceptsOnlyWhatCanHappen() {
        val o = Order(buy("a", 5))
        assertThrows(IllegalOrderEvent::class.java) { o.apply(OrderEvent.Filled(1, 100, 1, false, 0.0, "")) }
        o.apply(OrderEvent.Sent(1))
        o.apply(OrderEvent.CancelSent(2))
        // The cancel is on its way when the exchange accepts and fills.
        o.apply(OrderEvent.Accepted(3))
        o.apply(OrderEvent.Filled(4, 100, 2, false, 0.0, ""))
        assertEquals(OrderStatus.CANCEL_SENT, o.status)
        assertThrows(IllegalOrderEvent::class.java) { o.apply(OrderEvent.Filled(5, 100, 4, false, 0.0, "")) }
        o.apply(OrderEvent.RequestRefused(5, "no", cancel = true))
        assertEquals(OrderStatus.PARTLY_FILLED, o.status)
        o.apply(OrderEvent.Canceled(6, "x"))
        assertThrows(IllegalOrderEvent::class.java) { o.apply(OrderEvent.Filled(7, 100, 1, false, 0.0, "")) }
        assertEquals(o.status to o.filledLots, Order.replay(o.request, o.events).let { it.status to it.filledLots })
    }
}
