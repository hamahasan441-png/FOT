package com.fot.core.p23.omega.orders

import com.fot.core.autonomous.paper.SharedPaperRisk
import com.fot.core.p23.marketdata.MarketSessions
import com.fot.core.p23.marketdata.events.BrokerOrderState
import com.fot.core.p23.marketdata.events.ContractSpec
import com.fot.core.p23.marketdata.events.FeedFlag
import com.fot.core.p23.marketdata.events.Quote
import com.fot.core.p23.omega.engine.CheckState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrderGateTest {
    private val none = SharedPaperRisk(0.0, 0.0, 0.0)

    private fun input(
        ask: OrderAsk = buy(), limits: OrderLimits = OrderLimits(), now: Long = T0, stopped: String? = null, compared: Boolean = true, equity: Double = 100.0, account: Boolean = true,
        losses: SharedPaperRisk? = none, quote: Quote? = quote(BTC, 100.0, 100.01, T0), contract: ContractSpec? = contract(), rate: Double? = 1.0, fee: Double? = 0.0,
        positions: List<BrokerPosition>? = emptyList(), closed: List<ClosedPosition>? = emptyList(), records: List<OrderRecord> = emptyList(),
    ) = GateInput(ask, TradeMode.PAPER, limits, now, stopped, compared, if (account) MadeBroker().apply { this.equity = equity }.account() else null, losses, quote, contract, { if (it == BTC) contract else null },
        { a, b -> if (a == b) 1.0 else rate }, fee, positions, closed, records)

    private fun stops(x: GateInput) = OrderGate.check(x).stops.associate { it.name to it.state }
    private fun record(lots: Double = 0.4, sentMs: Long = T0 - 100_000, state: BrokerOrderState = BrokerOrderState.FILLED, ask: OrderAsk = buy(lots)) =
        OrderRecord("r$sentMs$lots", TradeMode.PAPER, "demo-1", ask, sentMs, state, filledLots = if (state == BrokerOrderState.FILLED) lots else 0.0)

    @Test fun aSoundOrderPassesEveryCheck() {
        val r = OrderGate.check(input())
        assertTrue(r.stops.toString(), r.allowed)
        assertEquals(0.404, r.risk!!, 1e-9)
        assertEquals("USD", r.currency)
    }

    /** Every single thing that is missing stops the order as not known. Nothing falls back to a default. */
    @Test fun whateverIsNotKnownStopsTheOrder() {
        val missing = mapOf(
            "account" to input(account = false), "price" to input(quote = null), "contract" to input(contract = null), "losses" to input(losses = null),
            "positions" to input(positions = null), "rate" to input(contract = contract(currency = "EUR"), rate = null), "comparison" to input(compared = false),
            "equity" to input(equity = Double.MIN_VALUE * 0), "flagged price" to input(quote = quote(BTC, 100.0, 100.01, T0).let { it.copy(head = it.head.copy(flags = setOf(FeedFlag.INVALID))) }),
            "hours" to input(contract = contract().copy(sessionId = "SOMEWHERE")), "wrong contract" to input(contract = contract().copy(tickSize = 0.0)),
            "uncertain order" to input(records = listOf(record(state = BrokerOrderState.UNCERTAIN))),
        )
        missing.forEach { (what, x) ->
            val r = OrderGate.check(x)
            assertFalse(what, r.allowed)
            assertTrue("$what: ${r.stops}", r.stops.any { it.state == CheckState.UNKNOWN })
        }
    }

    @Test fun everyLimitOfTheOwnerHolds() {
        fun one(name: String, x: GateInput) = assertEquals("$name: ${stops(x)}", CheckState.BLOCK, stops(x)[name])
        one("Stop button", input(stopped = "The owner pressed stop."))
        one("Limits", input(limits = OrderLimits(riskPct = 0.0)))
        one("Risk of the order", input(buy(0.6)))
        one("Loss at the stop with fees", input(buy(0.45), fee = 0.1))
        one("Loss of the day", input(losses = SharedPaperRisk(-2.0, -2.0, 2.0)))
        one("Loss of the week", input(losses = SharedPaperRisk(0.0, -5.0, 5.0)))
        one("Loss from the highest value", input(losses = SharedPaperRisk(0.0, 0.0, 10.0)))
        one("Leverage", input(buy(2.5, stop = 99.99, target = 101.0), limits = OrderLimits(oneMarket = 30.0, spreadOfStopPct = 50.0)))
        one("One market", input(buy(1.5, stop = 99.9, target = 101.0)))
        one("Spread", input(quote = quote(BTC, 100.0, 100.2, T0)))
        // One hundredth of spread and a fifth of fees on a way of about one.
        one("Costs against the risk", input(buy(0.2), fee = 0.1))
        one("Costs against the risk", input(limits = OrderLimits(costOfRiskPct = 0.5)))
        one("Fresh price", input(now = T0 + 5_001, quote = quote(BTC, 100.0, 100.01, T0)))
        one("Fresh price", input(quote = quote(BTC, 100.0, 100.01, T0 + 2_000)))
        one("Target against risk", input(buy(target = 100.5)))
        one("Target against risk", input(buy(target = 100.5)))
        one("Stop and target", input(buy(stop = 101.0)))
        one("Number of orders", input(records = listOf(record(sentMs = T0 - 50_000), record(sentMs = T0 - 40_000))))
        one("Number of orders", input(records = (1..20).map { record(sentMs = T0 - it * 3_600_000L + 1) }))
        one("Number of orders", input(limits = OrderLimits(openOrders = 1), records = listOf(record(0.001, state = BrokerOrderState.ACCEPTED))))
        one("Not twice", input(records = listOf(record(sentMs = T0 - 9_000))))
    }

    @Test fun theRulesOfTheMarketHold() {
        fun contractStops(x: GateInput) = assertEquals(stops(x).toString(), CheckState.BLOCK, stops(x)["Contract"])
        contractStops(input(buy(0.0004)))
        contractStops(input(buy(0.4005)))
        contractStops(input(buy(stop = 99.001)))
        contractStops(input(buy(101.0)))
        contractStops(input(contract = contract().copy(expiryMs = T0)))
        // Saturday: a currency market is closed.
        val saturday = T0 + 4 * 86_400_000L
        val fx = contract().copy(sessionId = MarketSessions.FX_WEEKEND_ID)
        assertEquals(CheckState.BLOCK, stops(input(now = saturday, quote = quote(BTC, 100.0, 100.01, saturday), contract = fx))["Trading hours"])
        assertTrue(OrderGate.check(input(contract = fx)).allowed)
    }

    @Test fun anOrderThatWouldBeFilledAtOnceDoesNotPassAsAWaitingOne() {
        fun side(kind: OrderKind, price: Double) = stops(input(buy(0.1, stop = 98.0, target = 105.0, kind = kind, price = price)))["Side of the price"]
        assertEquals(null, side(OrderKind.LIMIT, 99.5))
        assertEquals(CheckState.BLOCK, side(OrderKind.LIMIT, 100.01))
        assertEquals(null, side(OrderKind.STOP, 100.5))
        assertEquals(CheckState.BLOCK, side(OrderKind.STOP, 100.0))
        assertEquals(CheckState.BLOCK, stops(input(buy(kind = OrderKind.MARKET, price = 99.0)))["Numbers"])
        assertEquals(CheckState.BLOCK, stops(input(buy(kind = OrderKind.LIMIT)))["Numbers"])
    }

    @Test fun nothingGrowsAfterALoss() {
        val lost = ClosedPosition("p", "r", BTC, OrderSide.BUY, 0.2, 100.0, 99.0, T0 - 50_000, -0.2, "Stop")
        val before = listOf(record(0.2))
        assertEquals(CheckState.BLOCK, stops(input(records = before, closed = listOf(lost)))["After a loss"])
        assertTrue(OrderGate.check(input(buy(0.2, target = 103.5), records = before, closed = listOf(lost))).allowed)
        assertTrue(OrderGate.check(input(records = before, closed = listOf(lost.copy(result = 0.2)))).allowed)
        assertEquals(CheckState.UNKNOWN, stops(input(records = before, closed = null))["After a loss"])
        val losing = BrokerPosition("p", null, BTC, OrderSide.BUY, 0.1, 101.0, null, null, T0)
        assertEquals(CheckState.BLOCK, stops(input(buy(0.1), positions = listOf(losing)))["After a loss"])
        assertTrue(OrderGate.check(input(buy(0.1), positions = listOf(losing.copy(entry = 99.0)))).allowed)
        assertTrue(OrderGate.check(input(records = before, closed = listOf(lost), limits = OrderLimits(moreAfterLoss = true))).allowed)
    }

    @Test fun waitingOrdersCountAsOpen() {
        val waits = record(0.7, state = BrokerOrderState.ACCEPTED, ask = buy(0.7, stop = 98.0, target = 105.0, kind = OrderKind.LIMIT, price = 99.0))
        assertEquals(CheckState.BLOCK, stops(input(records = listOf(waits)))["One market"])
    }

    @Test fun anotherCurrencyIsConverted() {
        // One euro is worth 2 dollars here, so the same order risks twice as much.
        val r = OrderGate.check(input(buy(0.2), contract = contract(currency = "EUR"), rate = 2.0))
        assertTrue(r.stops.toString(), r.allowed)
        assertEquals(0.404, r.risk!!, 1e-9)
        assertEquals(CheckState.BLOCK, stops(input(buy(0.4), contract = contract(currency = "EUR"), rate = 2.0))["Risk of the order"])
    }

    @Test fun whatIsOpenIsValuedWithTheSizeOfTheContractAndItsCurrency() {
        // 10 units for one lot at 2 dollars for one euro: 0.03 lots at 100 are worth 60 dollars.
        val euro = contract(currency = "EUR").copy(multiplier = 10.0)
        val open = listOf(BrokerPosition("p", null, BTC, OrderSide.SELL, 0.03, 100.0, null, null, T0))
        val ask = buy(0.02, stop = 99.5, target = 101.5)
        assertTrue(OrderGate.check(input(ask, contract = euro, rate = 2.0)).allowed)
        assertTrue(OrderGate.check(input(ask, contract = euro, rate = 2.0, positions = open.map { it.copy(lots = 0.02) })).allowed)
        assertEquals(setOf("One market"), stops(input(buy(0.021, stop = 99.5, target = 101.5), contract = euro, rate = 2.0, positions = open)).keys)
        assertEquals(mapOf(BTC to 60.0), OrderGate.exposure("USD", open, emptyList(), { euro }, { _, _ -> 2.0 }))
    }

    @Test fun numbersThatAreNoNumbersNeverPass() {
        val bad = listOf(Double.NaN, Double.POSITIVE_INFINITY, 0.0, -1.0)
        for (v in bad) for (a in listOf(buy(lots = v), buy(stop = v), buy(target = v), buy(kind = OrderKind.LIMIT, price = v))) assertFalse("$a", OrderGate.check(input(a)).allowed)
        for (v in bad) assertFalse(OrderGate.check(input(equity = if (v.isFinite()) v else 0.0)).allowed)
        assertFalse(OrderGate.check(input(contract = contract(currency = "EUR"), rate = Double.NaN)).allowed)
        assertFalse(OrderGate.check(input(losses = SharedPaperRisk(Double.NaN, 0.0, 0.0))).allowed)
    }

    @Test fun theSameInputGivesTheSameAnswer() {
        val a = OrderGate.check(input()); val b = OrderGate.check(input())
        assertEquals(a.checks, b.checks)
    }
}
