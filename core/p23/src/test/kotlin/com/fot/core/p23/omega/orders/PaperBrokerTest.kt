package com.fot.core.p23.omega.orders

import com.fot.core.model.Candle
import com.fot.core.p23.marketdata.events.BrokerOrderState
import com.fot.core.p23.marketdata.events.Quote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PaperBrokerTest {
    @get:Rule val folder = TemporaryFolder()
    private var now = T0
    private var price: Quote? = quote(BTC, 100.0, 100.01, T0)
    private var fee = 0.0
    private val file get() = File(folder.root, "paper.json")
    private fun broker(f: File? = file) = PaperBroker(f, { if (it == BTC) price else null }, { if (it == BTC) contract() else null }, { now }, { fee }, startMoney = 1_000.0)
    private fun at(bid: Double, ask: Double = bid + 0.01, after: Long = 5_000) { now += after; price = quote(BTC, bid, ask, now) }
    private fun order(ask: OrderAsk, id: String = "a") = OrderRecord(id, TradeMode.PAPER, "x", ask, now)
    private fun BrokerAnswer.known() = (this as BrokerAnswer.Known).order
    private fun minute(at: Long, open: Double, high: Double, low: Double, close: Double) = Candle(at, open, high, low, close, 1.0)

    @Test fun aMarketOrderPaysTheOtherSideAndALittleMore() {
        val b = broker()
        val o = b.send(order(buy(1.0))).known()
        assertEquals(BrokerOrderState.FILLED, o.state)
        assertEquals(100.01 * 1.0001, o.averagePrice!!.toDouble(), 1e-9)
        // At once the account is worth less by the spread and the slip.
        assertTrue(b.account()!!.equity!!.toDouble() < 1_000.0)
    }

    @Test fun theSameOrderIsNeverThereTwice() {
        val b = broker()
        b.send(order(buy(1.0))); b.send(order(buy(1.0)))
        assertEquals(1, b.state.positions.size)
        assertEquals(1, b.state.orders.size)
    }

    @Test fun aStopIsFilledAtThePriceThatWasSeen() {
        val b = broker()
        b.send(order(buy(1.0, stop = 99.0)))
        at(97.0)
        assertTrue(b.look(BTC))
        val c = b.state.closed.single()
        assertEquals("Stop", c.why)
        assertEquals(97.0 * 0.9999, c.exit, 1e-9)
        assertEquals(c.exit - c.entry, c.result, 1e-9)
        assertEquals(1_000.0 + c.result, b.account()!!.equity!!.toDouble(), 1e-6)
    }

    @Test fun theMoneyAddsUpWithFeesOnBothSides() {
        fee = 0.1
        val b = broker()
        b.send(order(buy(1.0, target = 103.0)))
        at(104.0)
        b.look(BTC)
        val c = b.state.closed.single()
        assertEquals(103.0, c.exit, 0.0)
        assertEquals(103.0 - c.entry - 0.001 * (103.0 + c.entry), c.result, 1e-9)
        assertEquals(1_000.0 + c.result, b.state.money, 1e-9)
    }

    @Test fun aLimitOrderWaitsAndIsFilledAtItsOwnPrice() {
        val b = broker()
        assertEquals(BrokerOrderState.ACCEPTED, b.send(order(buy(1.0, stop = 98.0, kind = OrderKind.LIMIT, price = 99.0))).known().state)
        at(99.2); assertFalse(b.look(BTC))
        at(98.5); assertTrue(b.look(BTC))
        assertEquals(99.0, b.find("a").known().averagePrice!!.toDouble(), 0.0)
        // It is a position now, so it cannot be cancelled, and the answer says so.
        assertEquals(BrokerOrderState.FILLED, b.cancel("a").known().state)
        assertEquals(1, b.state.positions.size)
    }

    @Test fun aCancelledOrderIsNeverFilled() {
        val b = broker()
        b.send(order(buy(1.0, stop = 98.0, kind = OrderKind.LIMIT, price = 99.0)))
        assertEquals(BrokerOrderState.CANCELLED, b.cancel("a").known().state)
        at(90.0); assertFalse(b.look(BTC))
        assertEquals(0, b.state.positions.size)
    }

    @Test fun aPriceFromBeforeTheOrderDecidesNothing() {
        val b = broker()
        now += 10_000; price = quote(BTC, 100.0, 100.01, now)
        b.send(order(buy(1.0)))
        price = quote(BTC, 90.0, 90.01, now - 5_000)
        assertFalse(b.look(BTC))
        assertEquals(1, b.state.positions.size)
    }

    @Test fun aShortPositionIsTheMirrorOfALongOne() {
        val b = broker()
        b.send(order(OrderAsk(BTC, OrderSide.SELL, OrderKind.MARKET, 1.0, 101.0, 97.0)))
        assertEquals(100.0 * 0.9999, b.state.positions.single().entry, 1e-9)
        at(96.0, 96.5); b.look(BTC)
        assertEquals("Target", b.state.closed.single().why)
        assertTrue(b.state.closed.single().result > 0)
    }

    /** The app was closed. The minutes decide, and the worse of two answers counts. */
    @Test fun missedMinutesAreLookedAtAndTheStopCountsFirst() {
        val b = broker()
        b.send(order(buy(1.0, stop = 99.0, target = 103.0)))
        val first = T0 + 60_000
        val again = broker()
        assertEquals(T0, again.missedSince(BTC))
        again.bars(BTC, listOf(minute(first, 100.0, 101.0, 99.5, 100.0), minute(first + 60_000, 100.0, 104.0, 98.0, 102.0)), 60_000)
        val c = again.state.closed.single()
        assertEquals("Stop", c.why)
        assertEquals(99.0 * 0.9999, c.exit, 1e-9)
        assertEquals(first + 120_000, c.closedMs)
        assertNull(again.missedSince(BTC))
    }

    @Test fun aJumpOverTheStopCostsMore() {
        val b = broker()
        b.send(order(buy(1.0, stop = 99.0)))
        b.bars(BTC, listOf(minute(T0 + 60_000, 95.0, 96.0, 94.0, 95.0)), 60_000)
        assertEquals(95.0 * 0.9999, b.state.closed.single().exit, 1e-9)
    }

    @Test fun inItsFirstBarAPositionCanLoseButNotWin() {
        val b = broker()
        now = T0 + 30_000; price = quote(BTC, 100.0, 100.01, now)
        b.send(order(buy(1.0, stop = 99.0, target = 103.0)))
        b.bars(BTC, listOf(minute(T0, 100.0, 104.0, 99.5, 100.0)), 60_000)
        assertEquals(1, b.state.positions.size)
        val c = broker(null).also { it.send(order(buy(1.0, stop = 99.0, target = 103.0))); it.bars(BTC, listOf(minute(T0, 100.0, 104.0, 98.0, 100.0)), 60_000) }
        assertEquals("Stop", c.state.closed.single().why)
    }

    @Test fun aLimitOrderNeedsAPriceBeyondItInABar() {
        val b = broker()
        b.send(order(buy(1.0, stop = 98.0, target = 103.0, kind = OrderKind.LIMIT, price = 99.0)))
        b.bars(BTC, listOf(minute(T0 + 60_000, 100.0, 100.0, 99.0, 99.5)), 60_000)
        assertEquals(0, b.state.positions.size)
        b.bars(BTC, listOf(minute(T0 + 120_000, 99.5, 104.0, 98.5, 100.0)), 60_000)
        assertEquals(99.0, b.state.positions.single().entry, 0.0)
        // A bar that was seen counts once.
        b.bars(BTC, listOf(minute(T0 + 120_000, 99.5, 104.0, 90.0, 100.0)), 60_000)
        assertEquals(1, b.state.positions.size)
    }

    @Test fun withoutAFreshPriceTheValueIsNotKnownAndNothingCloses() {
        val b = broker()
        b.send(order(buy(1.0)))
        now += 120_000
        assertNull(b.account()!!.equity)
        assertTrue(b.close("p-a") is BrokerAnswer.Refused)
        assertEquals(1, b.state.positions.size)
        // After a longer time a price is not enough. What happened in between comes first.
        at(101.0, after = 60_000)
        assertTrue(b.behind(BTC))
        assertFalse(b.look(BTC))
        assertTrue((b.close("p-a") as BrokerAnswer.Refused).reason.contains("while it was closed"))
        b.bars(BTC, emptyList(), 60_000, now - 30_000)
        b.close("p-a")
        assertEquals("Closed by the owner", b.state.closed.single().why)
    }

    @Test fun itIsTheSameAfterARestart() {
        broker().send(order(buy(1.0)))
        val a = broker()
        assertEquals(1, a.state.positions.size)
        assertEquals("", a.state.note)
        file.writeText("{"); File(folder.root, "paper.json.bak1").delete(); File(folder.root, "paper.json.bak2").delete()
        now += 10_000
        val b = broker()
        assertTrue(b.state.note.contains("damaged"))
        assertNotEquals(a.accountId, b.accountId)
        assertEquals(b.accountId, broker().accountId)
    }

    @Test fun aNewAccountHasItsOwnLossesAndOrders() {
        val b = broker()
        val d = OrderDesk(folder.root, b, { now }, { "id-$now" })
        d.send(d.ticket(buy(1.0, stop = 97.0, target = 109.0)))
        at(80.0); b.look(BTC); d.refresh()
        assertEquals(1, d.orders().size)
        assertTrue(d.ticket(buy(0.1, stop = 79.0, target = 85.0)).result.stops.any { it.name == "Loss of the day" })
        assertTrue(b.begin(500.0))
        assertTrue(d.ticket(buy(0.1, stop = 79.0, target = 85.0)).result.stops.toString(), d.ticket(buy(0.1, stop = 79.0, target = 85.0)).result.allowed)
        assertEquals(0, d.orders().size)
        assertEquals(500.0, d.account!!.equity!!.toDouble(), 0.0)
        assertFalse(b.begin(-1.0))
    }

    @Test fun theDeskAndThePaperBrokerAgreeThroughAWholeTrade() {
        val b = broker()
        val d = OrderDesk(folder.root, b, { now }, { "id-$now" })
        val o = (d.send(d.ticket(buy(1.0, stop = 99.0, target = 103.0))) as SendResult.Sent).order
        assertEquals(BrokerOrderState.FILLED, o.state)
        assertEquals(o.id, d.positions!!.single().orderId)
        assertEquals(emptyList<String>(), d.differences)
        d.stopAll()
        assertEquals(1, d.positions!!.size)
        at(103.5); b.look(BTC); d.refresh()
        assertEquals(0, d.positions!!.size)
        assertEquals("Target", d.closed!!.single().why)
        assertEquals(1_000.0 + d.closed!!.single().result, d.account!!.equity!!.toDouble(), 1e-6)
    }
}
