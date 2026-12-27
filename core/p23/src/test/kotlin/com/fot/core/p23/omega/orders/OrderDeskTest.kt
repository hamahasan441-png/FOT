package com.fot.core.p23.omega.orders

import com.fot.core.p23.marketdata.events.BrokerOrderState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OrderDeskTest {
    @get:Rule val folder = TemporaryFolder()
    private val broker = MadeBroker()
    private var ids = 0
    private fun desk(dir: File? = folder.root) = OrderDesk(dir, broker, { broker.now }, { "fot_${++ids}" })
    private fun later(ms: Long) { broker.now += ms; broker.price = broker.price?.let { quote(BTC, it.bid.toDouble(), it.ask.toDouble(), broker.now) } }
    private fun OrderDesk.place(ask: OrderAsk = buy()): SendResult = send(ticket(ask))
    private fun SendResult.order() = (this as SendResult.Sent).order
    private fun SendResult.why() = (this as SendResult.Stopped).reasons.joinToString(" ")
    private fun limitBuy(lots: Double = 0.1) = buy(lots, stop = 98.0, target = 105.0, kind = OrderKind.LIMIT, price = 99.0)

    @Test fun anOrderIsSavedBeforeItIsSentAndKeepsItsId() {
        var savedBefore: OrderRecord? = null
        broker.beforeAnswer = { savedBefore = OrderDesk(folder.root, MadeBroker(), { broker.now }, { "x" }).state.records.single() }
        val d = desk()
        val sent = d.place().order()
        assertEquals("fot_1", sent.id)
        assertEquals(sent.id, savedBefore!!.id)
        assertEquals(BrokerOrderState.UNCERTAIN, savedBefore!!.state)
        assertEquals(BrokerOrderState.ACCEPTED, sent.state)
        assertEquals(listOf("SEND", "ACCEPTED"), d.history().map { it.what })
    }

    @Test fun aSecondPressSendsNothing() {
        val d = desk()
        val ticket = d.ticket(buy())
        d.send(ticket); d.send(ticket)
        assertEquals(1, broker.sent.size)
        // The same order from a new ticket a moment later is the same press.
        assertTrue(d.place().why().contains("Not twice"))
        assertEquals(1, broker.sent.size)
    }

    @Test fun anOrderWithoutAnAnswerIsLookedUpAndNeverSentAgain() {
        val d = desk()
        broker.way = "silent"; broker.lists = false
        val order = d.place().order()
        // The look right after it found the order.
        assertEquals(BrokerOrderState.ACCEPTED, order.state)
        assertEquals(1, broker.sent.size)
    }

    @Test fun whileOneOrderIsUncertainNoOtherIsSent() {
        val d = desk()
        broker.way = "lost"
        assertEquals(BrokerOrderState.UNCERTAIN, d.place().order().state)
        later(20_000)
        val other = d.place(limitBuy())
        assertTrue(other.why(), other.why().contains("no answer yet"))
        assertEquals(1, broker.sent.size)
        // After a minute the broker still does not have it, so it was not taken. It is not sent again.
        later(41_000)
        d.refresh()
        assertEquals(BrokerOrderState.REJECTED, d.state.records.single().state)
        assertTrue(d.state.records.single().assumed)
        broker.way = "answered"
        assertEquals(BrokerOrderState.ACCEPTED, d.place(limitBuy()).order().state)
        assertEquals(2, broker.sent.size)
        // It turns up after all. What the broker says counts more than what was concluded.
        broker.held["fot_1"] = broker.update("fot_1", BrokerOrderState.FILLED, 0.4, 100.01)
        d.refresh()
        assertEquals(BrokerOrderState.FILLED, d.state.records.first { it.id == "fot_1" }.state)
        assertEquals(100.01, d.state.records.first { it.id == "fot_1" }.averagePrice!!, 0.0)
    }

    @Test fun anOrderSurvivesTheDeathOfTheAppBetweenSavingAndTheAnswer() {
        val first = desk()
        broker.beforeAnswer = { throw IllegalStateException("The app is gone.") }
        val t = first.ticket(buy())
        first.send(t)
        broker.beforeAnswer = {}
        // A new start finds the order and asks for it. The broker had it.
        broker.held[t.id] = broker.update(t.id, BrokerOrderState.FILLED, 0.4, 100.0)
        val second = desk()
        assertEquals(BrokerOrderState.UNCERTAIN, second.state.records.single().state)
        assertFalse(second.compared)
        second.refresh()
        assertEquals(BrokerOrderState.FILLED, second.state.records.single().state)
        assertEquals(1, broker.sent.size)
    }

    @Test fun afterALostConnectionNothingIsSentBeforeEverythingWasCompared() {
        val d = desk()
        broker.online = false
        val r = d.ticket(buy()).result
        assertFalse(r.allowed)
        assertTrue(r.stops.any { it.name == "Account" } && r.stops.any { it.name == "Compared with the broker" })
        broker.online = true
        assertTrue(d.ticket(buy()).result.allowed)
        d.offline()
        assertFalse(d.compared)
        assertNull(d.account)
    }

    @Test fun whatSomethingElseOpenedIsNamedAndCountsForTheLimits() {
        broker.open = listOf(BrokerPosition("p9", null, BTC, OrderSide.SELL, 0.9, 100.0, null, null, T0))
        val d = desk()
        val r = d.ticket(buy(0.4)).result
        assertEquals(listOf("Sell 0.9 BTCUSDT was not opened by FOT on this phone."), d.differences)
        assertTrue(r.stops.toString(), r.stops.any { it.name == "One market" })
        d.refresh()
        assertEquals(1, d.history().count { it.what == "DIFFERENCE" })
    }

    @Test fun theStopButtonCancelsOrdersAndLeavesPositionsOpen() {
        val d = desk()
        d.place(limitBuy())
        broker.open = listOf(BrokerPosition("p1", null, BTC, OrderSide.BUY, 0.1, 99.0, 98.0, 105.0, T0))
        assertEquals(emptyList<OrderRecord>(), d.stopAll())
        assertEquals(BrokerOrderState.CANCELLED, d.state.records.single().state)
        assertEquals(1, d.positions!!.size)
        assertEquals(0, broker.closeCalls.size)
        later(60_000)
        assertTrue(d.place().why().contains("Orders are stopped"))
        // It holds after a restart too, and a position can still be closed.
        val again = desk()
        assertNotNull(again.stopped)
        assertTrue(again.place().why().contains("Orders are stopped"))
        assertNull(again.close("p1"))
        assertEquals(1, broker.sent.size)
        assertTrue(again.allowAgain())
        assertEquals(2, again.place().order().let { broker.sent.size })
    }

    @Test fun aStopDuringASendKeepsTheOrderFromLeaving() {
        // The stop comes from another thread while the desk still asks the broker for the account.
        val d = desk()
        val t = d.ticket(buy())
        val slow = object : OrderBroker by broker {
            override fun send(order: OrderRecord): BrokerAnswer = error("It must not be sent.")
        }
        val other = OrderDesk(null, slow, { broker.now }, { "y" })
        val ticket = other.ticket(t.ask)
        val stopper = Thread { other.stopAll() }
        synchronized(other) {
            stopper.start()
            val until = System.nanoTime() + 5_000_000_000L
            while (other.stopped == null && System.nanoTime() < until) Thread.sleep(1)
            assertTrue(other.send(ticket).why().contains("Orders are stopped"))
        }
        stopper.join()
        assertNotNull(other.state.stopped)
    }

    @Test fun aCancelThatTheBrokerDidNotConfirmIsAskedAgainAndTheOrderCountsAsOpen() {
        val d = desk()
        d.place(limitBuy())
        broker.cancels = false
        assertEquals(1, d.stopAll().size)
        assertTrue(d.state.records.single().working)
        broker.cancels = true
        d.refresh()
        assertEquals(BrokerOrderState.CANCELLED, d.state.records.single().state)
        assertEquals(1, d.history().count { it.what == "CANCEL ASKED" })
    }

    @Test fun anOrderThatIsFilledBeforeTheCancelStaysFilled() {
        val d = desk()
        val id = d.place(limitBuy()).order().id
        broker.held[id] = broker.update(id, BrokerOrderState.FILLED, 0.1, 99.0)
        d.cancel(id)
        assertEquals(BrokerOrderState.FILLED, d.state.records.single().state)
        assertEquals(0, broker.closeCalls.size)
    }

    @Test fun olderNewsChangesNothing() {
        val o = OrderRecord("a", TradeMode.DEMO, "x", buy(), T0, BrokerOrderState.PARTLY_FILLED, filledLots = 0.3)
        assertEquals(o, o.after(broker.update("a", BrokerOrderState.ACCEPTED), T0 + 1))
        assertEquals(o, o.after(broker.update("a", BrokerOrderState.PARTLY_FILLED, 0.2), T0 + 1))
        val done = o.after(broker.update("a", BrokerOrderState.FILLED, 0.4, 100.0), T0 + 1)
        assertEquals(done, done.after(broker.update("a", BrokerOrderState.CANCELLED, 0.4), T0 + 2))
    }

    @Test fun aRefusedOrderIsOverAndSaysWhy() {
        broker.way = "refused"
        val o = desk().place().order()
        assertEquals(BrokerOrderState.REJECTED, o.state)
        assertEquals("Not enough margin.", o.note)
        assertFalse(o.assumed)
    }

    @Test fun anOldTicketIsNotSent() {
        val d = desk()
        val t = d.ticket(buy())
        later(OrderDesk.TICKET_MS + 1)
        assertTrue(d.send(t).why().contains("older than"))
        assertEquals(0, broker.sent.size)
    }

    @Test fun thePricesOfNowDecideAndNotThoseOfTheTicket() {
        val d = desk()
        val t = d.ticket(buy())
        assertTrue(t.result.allowed)
        broker.price = quote(BTC, 100.0, 101.0, broker.now)
        assertTrue(d.send(t).why().contains("Spread"))
        assertEquals(0, broker.sent.size)
    }

    @Test fun anAccountThatIsNotADemoAccountGetsNoOrder() {
        broker.demo = false
        assertTrue(desk().place().why().contains("not a demo account"))
        broker.demo = null
        assertTrue(desk().place().why().contains("Account"))
        assertEquals(0, broker.sent.size)
    }

    @Test fun ordersOfAnotherAccountAreNotLookedUpInThisOne() {
        val d = desk()
        d.place(limitBuy())
        broker.accountId = "demo-2"; broker.held = LinkedHashMap()
        later(120_000)
        d.refresh()
        assertEquals(BrokerOrderState.ACCEPTED, d.state.records.single().state)
        assertEquals(0, d.orders().size)
    }

    @Test fun aLimitOfLossesStaysReachedWhenThePriceComesBackAndAfterARestart() {
        desk().refresh()
        broker.equity = 97.0
        desk().refresh()
        broker.equity = 100.0
        val d = desk()
        assertTrue(d.place().why().contains("Loss of the day"))
        later(86_400_000)
        assertTrue(d.ticket(buy()).result.allowed)
    }

    @Test fun anOrderThatCannotBeSavedIsNotSent() {
        val d = desk()
        d.refresh()
        // A folder in place of the file: writing it must fail.
        File(folder.root, "orders-demo.json").delete()
        File(folder.root, "orders-demo.json/x").mkdirs()
        assertTrue(d.place().why().contains("could not be saved"))
        assertEquals(0, broker.sent.size)
        assertNotNull(d.warning)
        // The stop counts all the same.
        d.stopAll()
        assertNotNull(d.stopped)
    }

    @Test fun aDamagedFileStopsOrdersUntilTheOwnerAllowsThem() {
        desk().refresh()
        folder.root.listFiles()!!.filter { it.name.startsWith("orders-demo.json") && !it.name.endsWith("l") }.forEach { it.writeText("{") }
        assertNotNull(desk().stopped)
        // The damaged file is away now. The stop must not go with it.
        val d = desk()
        assertTrue(d.place().why().contains("damaged"))
        d.allowAgain()
        assertEquals(BrokerOrderState.ACCEPTED, d.place().order().state)
    }

    @Test fun aFileOfANewerVersionIsNeverOverwritten() {
        val file = File(folder.root, "orders-demo.json").apply { writeText("""{"schemaVersion":9,"payloadSha256":"x","payload":{}}""") }
        val d = desk()
        assertFalse(d.allowAgain())
        assertTrue(d.place().why().contains("newer version"))
        assertTrue(file.readText().contains("\"schemaVersion\":9"))
    }

    @Test fun limitsSavedBeforeTheCostLimitGetItsUsualValue() {
        val old = kotlinx.serialization.json.Json.decodeFromString(OrderLimits.serializer(), """{"riskPct":0.25,"moreAfterLoss":true}""")
        assertEquals(OrderLimits(riskPct = 0.25, moreAfterLoss = true, costOfRiskPct = 20.0), old)
    }

    @Test fun wrongLimitsAreNotUsed() {
        val d = desk()
        assertNotNull(d.change(OrderLimits(riskPct = 50.0)))
        assertNotNull(d.change(OrderLimits(leverage = Double.NaN)))
        assertEquals(OrderLimits(), d.state.limits)
        assertNull(d.change(OrderLimits(riskPct = 0.1)))
        assertTrue(desk().place().why().contains("Risk of the order"))
    }

    @Test fun aPositionIsAskedToCloseOnceAndAfterAMinuteAgain() {
        val d = desk()
        broker.open = listOf(BrokerPosition("p1", null, BTC, OrderSide.BUY, 0.1, 99.0, 98.0, 105.0, T0))
        d.refresh()
        broker.online = false
        assertTrue(d.close("p1")!!.contains("may still be open"))
        broker.online = true
        d.refresh()
        assertTrue(d.close("p1")!!.contains("already"))
        assertEquals(1, broker.closeCalls.size)
        later(OrderDesk.ON_ITS_WAY_MS)
        assertNull(d.close("p1"))
        assertEquals(emptyList<BrokerPosition>(), d.positions)
    }

    @Test fun theLargestSizeFitsAndOneStepMoreDoesNot() {
        // Twice 0.1 percent would take more than a fifth of a risk of one percent, and then no size is allowed.
        broker.fee = 0.1
        assertEquals(listOf("Costs against the risk"), desk().let { d -> d.ticket(buy(d.size(buy())!!)).result.stops.map { it.name } })
        broker.fee = 0.05
        val d = desk()
        val size = d.size(buy())!!
        assertTrue(size > 0)
        assertEquals(d.ticket(buy(size)).result.stops.toString(), true, d.ticket(buy(size)).result.allowed)
        val more = java.math.BigDecimal(size.toString()).add(java.math.BigDecimal("0.001")).toDouble()
        assertFalse(d.ticket(buy(more)).result.allowed)
        broker.price = null
        assertNull(d.size(buy()))
    }

    @Test fun itWorksWithoutAFolder() {
        val d = desk(null)
        assertEquals(BrokerOrderState.ACCEPTED, d.place().order().state)
        assertNull(d.warning)
        assertTrue(d.history().isNotEmpty())
    }
}
