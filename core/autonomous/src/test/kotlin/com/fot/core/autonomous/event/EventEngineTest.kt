package com.fot.core.autonomous.event

import com.fot.core.autonomous.P22TestFixtures
import com.fot.core.autonomous.execution.ExecutionConfig
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.ExecutionStatus
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.SharedExecutionEngine
import com.fot.core.autonomous.execution.StrategySignal
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.FuturesState
import com.fot.core.model.Timeframe
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.TargetRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import kotlin.random.Random

class EventEngineTest {
    private val spec = InstrumentSpec("TEST", BigDecimal("0.1"), BigDecimal("0.01"), makerFeePct = 0.01, takerFeePct = 0.05)
    private val wide = RiskLimits(1_000_000_000_000, 1_000_000_000_000, maxOpenOrders = 1000, maxOrdersPerMinute = 100_000)

    private fun trades(vararg prices: Long) = prices.mapIndexed { i, p -> TradeTick((i + 1) * 1000L, i.toLong(), p, 100, null) }

    private class Once(private val at: Long, private val act: (Desk) -> Unit) : EventStrategy {
        private var done = false
        val seen = ArrayList<Pair<Long, Long>>()
        override fun onMarket(e: MarketEvent, desk: Desk) {
            seen += e.eventUs to desk.nowUs
            if (!done && e.eventUs >= at) { done = true; act(desk) }
        }
    }

    @Test fun aSlowOrderGetsALaterPrice() {
        val prices = trades(100, 101, 102, 103, 104, 105)
        fun price(a: Assumptions) = EventEngine(spec, a, wide).run(prices.iterator(), Once(2000) { it.submit(OrderRequest("a", Side.BUY, OrderType.MARKET, 1)) }).fills.single().fill.ticks
        assertEquals(102L, price(Assumptions(Fidelity.TRADES)))
        assertEquals(103L, price(Assumptions(Fidelity.TRADES, orderLatencyUs = 1500)))
        assertEquals(104L, price(Assumptions(Fidelity.TRADES, orderLatencyUs = 1500, dataLatencyUs = 1000)))
    }

    @Test fun aStrategySeesNothingBeforeItArrives() {
        val late = trades(100, 101, 102).map { it.copy(receivedUs = it.eventUs + 700) }
        val s = Once(0) {}
        EventEngine(spec, Assumptions(Fidelity.TRADES), wide).run(late.iterator(), s)
        assertEquals(listOf(1000L to 1700L, 2000L to 2700L, 3000L to 3700L), s.seen)
    }

    @Test fun aCancelThatComesTooLateChangesNothing() {
        val s = object : EventStrategy {
            override fun onMarket(e: MarketEvent, desk: Desk) {
                if (e.eventUs == 1000L) desk.submit(OrderRequest("a", Side.BUY, OrderType.MARKET, 1))
                if (e.eventUs == 2000L) assertTrue(desk.cancel("a"))
            }
        }
        val r = EventEngine(spec, Assumptions(Fidelity.TRADES, orderLatencyUs = 500, reportLatencyUs = 5000), wide).run(trades(100, 101, 102).iterator(), s)
        assertEquals(OrderStatus.FILLED, r.orders.single().status)
        assertTrue(r.orders.single().events.last() is OrderEvent.RequestRefused)
        assertEquals(emptyList<String>(), r.differences)
    }

    @Test fun riskLimitsStopOrdersOnTheDevice() {
        val tight = RiskLimits(maxOrderLots = 10, maxPositionLots = 15, maxOpenOrders = 3, maxLoss = 0.05, maxOrdersPerMinute = 50)
        val reasons = ArrayList<String>()
        val s = object : EventStrategy {
            fun order(desk: Desk, id: String, side: Side, lots: Long, limit: Long? = null, closes: Boolean = false) {
                val o = desk.submit(OrderRequest(id, side, if (limit == null) OrderType.MARKET else OrderType.LIMIT, lots, limit, reduceOnly = closes))
                reasons += "$id " + ((o.events.last() as? OrderEvent.Denied)?.reason ?: "sent")
            }
            override fun onMarket(e: MarketEvent, desk: Desk) {
                when (e.eventUs) {
                    1000L -> { order(desk, "big", Side.BUY, 11); order(desk, "a", Side.BUY, 10); order(desk, "b", Side.BUY, 6); order(desk, "c", Side.BUY, 5, 10); order(desk, "d", Side.SELL, 1, 9999); order(desk, "e", Side.SELL, 1, 9999) }
                    4000L -> { order(desk, "f", Side.SELL, 1); order(desk, "g", Side.SELL, 10, closes = true) }
                }
            }
        }
        val r = EventEngine(spec, Assumptions(Fidelity.TRADES), tight).run(trades(100, 100, 90, 90, 90).iterator(), s)
        assertEquals(listOf("big The order is larger than the limit.", "a sent", "b The position would be larger than the limit.", "c sent", "d sent", "e More than 3 open orders.", "f The loss limit is reached.", "g sent"), reasons)
        assertEquals(0L, r.position.lots)
        assertTrue("big" !in r.fills.map { it.orderId })
    }

    @Test fun fundingReachesTheDevice() {
        val events = trades(1000, 1000, 1000) + FundingTick(3500, 9, 0.01, 1000)
        val r = EventEngine(spec, Assumptions(Fidelity.TRADES, reportLatencyUs = 50), wide).run(events.iterator(), Once(1000) { it.submit(OrderRequest("a", Side.BUY, OrderType.MARKET, 100)) })
        assertEquals(1000 * 100 * spec.unit * 0.0001, r.position.funding, 1e-12)
        assertEquals(emptyList<String>(), r.differences)
    }

    @Test fun dataThatCannotFillIsAProblemAndNotAZeroResult() {
        val r = EventEngine(spec, Assumptions(Fidelity.DEPTH), wide).run(trades(1, 2, 3).iterator(), Once(0) {})
        assertNotNull(r.problem)
        assertEquals(1, EventEngine(spec, Assumptions(Fidelity.TRADES), wide).run((trades(5, 6) + trades(7)).iterator(), Once(0) {}).outOfOrder)
    }

    // ---- Random markets and random orders ----

    private fun market(seed: Int, fidelity: Fidelity, count: Int): List<MarketEvent> {
        val r = Random(seed)
        val out = ArrayList<MarketEvent>()
        var mid = 5000L
        var seq = 1L
        for (i in 1..count) {
            val at = i * 1000L
            mid = maxOf(200L, mid + r.nextLong(-6, 7))
            fun levels(sign: Int) = List(5) { (mid + sign * (1 + it * 2L)) to r.nextLong(1, 60) }
            out += when {
                fidelity == Fidelity.BARS -> { val o = mid + r.nextLong(-3, 4); val c = mid + r.nextLong(-9, 10); BarTick(at - 1000, at, i.toLong(), o, maxOf(o, c) + r.nextLong(0, 9), minOf(o, c) - r.nextLong(0, 9), c, r.nextLong(1, 500)) }
                fidelity == Fidelity.TRADES || r.nextInt(3) == 0 -> TradeTick(at, i.toLong(), mid + r.nextLong(-2, 3), r.nextLong(1, 80), listOf(Side.BUY, Side.SELL, null).random(r))
                fidelity == Fidelity.QUOTES -> QuoteTick(at, i.toLong(), mid - 1, r.nextLong(0, 40), mid + 1, r.nextLong(1, 40))
                i % 25 == 1 || r.nextInt(4) == 0 -> DepthSnapshot(at, ++seq, levels(-1), levels(1))
                else -> DepthUpdate(at, ++seq, if (r.nextInt(40) == 0) seq + 5 else seq - 1, listOf((mid - 1) to r.nextLong(0, 60)), listOf((mid + 1) to r.nextLong(0, 60)))
            }
            if (r.nextInt(50) == 0) out += FundingTick(at, i.toLong(), 0.01, mid)
        }
        return out
    }

    /** Sends anything that an owner could send. Its choices depend only on what it sees. */
    private class Monkey(seed: Int) : EventStrategy {
        private val r = Random(seed)
        private var n = 0
        override fun onMarket(e: MarketEvent, desk: Desk) {
            if (r.nextInt(6) != 0) return
            val price = when (e) { is TradeTick -> e.ticks; is BarTick -> e.close; is QuoteTick -> e.bid; is DepthSnapshot -> e.bids[0].first; else -> return }
            val open = desk.openOrders
            if (open.isNotEmpty() && r.nextInt(3) == 0) {
                val o = open.random(r)
                if (r.nextBoolean()) desk.cancel(o.id)
                else desk.change(o.id, lots = maxOf(1, o.lots + r.nextLong(-5, 6)), limit = o.limit?.plus(r.nextLong(-3, 4)), trigger = o.trigger?.plus(r.nextLong(-3, 4)))
                return
            }
            val side = if (r.nextBoolean()) Side.BUY else Side.SELL
            val type = OrderType.entries.random(r)
            val limit = if (type == OrderType.LIMIT || type == OrderType.STOP_LIMIT) price + r.nextLong(-8, 9) else null
            val tif = TimeInForce.entries.random(r)
            val closes = r.nextInt(4) == 0
            desk.submit(OrderRequest("o${++n}", side, type, r.nextLong(1, 90), limit, if (type == OrderType.STOP || type == OrderType.STOP_LIMIT) price + side.sign * r.nextLong(-2, 9) else null, tif,
                postOnly = r.nextInt(4) == 0, reduceOnly = closes, expiresUs = if (tif == TimeInForce.GTD) desk.nowUs + r.nextLong(1, 9000) else null,
                bracket = if (!closes && r.nextBoolean()) Bracket(stopTicks = r.nextDouble(1.0, 15.0), targetR = if (r.nextBoolean()) 1.5 else null) else null))
        }
    }

    @Test fun deviceAndExchangeAlwaysAgreeAndNothingLooksAhead() {
        var fills = 0
        for (f in Fidelity.entries) for (seed in 1..60) {
            val a = Assumptions(f, orderLatencyUs = seed * 90L, reportLatencyUs = seed * 70L, dataLatencyUs = seed * 30L, slippagePct = if (seed % 3 == 0) 0.05 else 0.0,
                volumeShare = if (seed % 2 == 0) 0.5 else null, openGraceUs = 200, candleRules = seed % 5 == 0)
            val events = market(seed, f, 400)
            fun run(e: List<MarketEvent>) = EventEngine(spec, a, wide).run(e.iterator(), Monkey(seed))
            val r = run(events)
            val where = "$f $seed"
            assertEquals(where, emptyList<String>(), r.differences)
            assertEquals(where, 0.0, r.position.imbalance(r.lastPrice!!), 1e-6)
            assertEquals(where, r.digest, run(events).digest)
            fills += r.fills.size
            for (o in r.orders) {
                val again = Order.replay(o.request, o.events)
                assertEquals(where, listOf(o.status, o.filledLots, o.value), listOf(again.status, again.filledLots, again.value))
                // A limit holds, whatever the costs are.
                if (!a.candleRules && o.request.type == OrderType.LIMIT) {
                    var limit = o.request.limit!!
                    for (x in o.events) { if (x is OrderEvent.Changed) limit = x.limit!!; if (x is OrderEvent.Filled) assertTrue("$where ${o.request} $x", o.side.sign * (limit - x.ticks) >= 0) }
                }
            }
            // One trade never gives more lots than it had.
            if (f == Fidelity.TRADES) {
                val lots = events.filterIsInstance<TradeTick>().associate { it.eventUs to it.lots }
                r.fills.groupBy { it.fill.atUs }.forEach { (at, x) -> assertTrue("$where $at", x.sumOf { it.fill.lots } <= lots.getValue(at)) }
            }
            // The past does not change when the future is missing.
            val cut = events.size * 2 / 3
            val until = events[cut].eventUs
            fun before(x: EventRunResult) = x.fills.filter { it.fill.atUs < until - 1000 }.map { Triple(it.orderId, it.fill.atUs, it.fill.ticks to it.fill.lots) }
            assertEquals(where, before(r), before(run(events.subList(0, cut))))
        }
        assertTrue("$fills fills", fills > 5000)
    }

    // ---- The candle engine ----

    private fun candles(seed: Int, count: Int): List<Candle> {
        val r = Random(seed)
        var price = 1000.0
        return List(count) { i ->
            val open = price * (1 + (r.nextDouble() - 0.5) * 0.002)
            price = open * (1 + (r.nextDouble() - 0.5) * 0.02)
            Candle(1_700_000_000_000L + i * 3_600_000L, open, maxOf(open, price) * (1 + r.nextDouble() * 0.006), minOf(open, price) * (1 - r.nextDouble() * 0.006), price, 1000.0)
        }
    }

    /** The prices are always the same. The amounts are too when a bar opens at the last close, from which an order takes its amount. */
    @Test fun aStopBehindTheStructureIsTheSameInBothEngines() {
        val fine = InstrumentSpec("TEST", BigDecimal("0.000001"), BigDecimal("0.000001"))
        var compared = 0
        for (seed in 1..12) {
            val r = Random(seed * 17)
            val gaps = seed > 6
            val data = candles(seed, 600).let { all -> if (gaps) all else all.mapIndexed { i, c -> val o = if (i == 0) c.open else all[i - 1].close; c.copy(open = o, high = maxOf(o, c.high), low = minOf(o, c.low)) } }
            val signals = List(data.size) { i -> StrategySignal(i, data[i].openTimeEpochMs, longEntry = r.nextInt(8) == 0, shortEntry = r.nextInt(8) == 0, exitLong = r.nextInt(20) == 0, exitShort = r.nextInt(20) == 0, invalidationLong = false, invalidationShort = false) }
            val strategy = P22TestFixtures.simpleStrategy().copy(stopRule = StopRule.Structure(3 + seed, scale = if (seed % 2 == 0) 1.0 else 1.5), targetRule = TargetRule.RiskReward(1.5))
            val old = SharedExecutionEngine(strategy, data, "TEST", "1H", ExecutionConfig(initialEquity = 10_000.0, warmUpBars = 50, riskPerTradePct = 1.0, costs = ExecutionCosts(slippagePct = 0.0)), Timeframe.H1, signals).run()
            assertEquals(old.errors.toString(), ExecutionStatus.OK, old.status)
            val atr = IndicatorRegistry.compute("atr", IndicatorInput(candles = data, params = mapOf("period" to 14.0)))!!.output("atr")!!
            val new = EventEngine(fine, Assumptions(Fidelity.BARS, candleRules = true), wide).run(data.asBarTicks(Timeframe.H1, fine).iterator(), SignalStrategy(strategy, signals, { atr }, 10_000.0, 1.0, from = 50, candles = data))
            val closed = old.trades.filter { it.exitReason != "END_OF_DATA" }
            val trips = roundTrips(new.fills, fine, new.funding)
            assertTrue("seed $seed: ${closed.size} and ${trips.size}", closed.size - trips.size in 0..1)
            for ((n, t) in trips.withIndex()) {
                val o = closed[n]
                assertEquals("seed $seed trade $n", o.entryPrice, fine.spec(t.entryTicks), 1e-4)
                assertEquals("seed $seed trade $n", o.exitPrice, fine.spec(t.exitTicks), 1e-4)
                if (!gaps) assertEquals("seed $seed trade $n", o.netPnl, t.result, 0.02)
                val edge = data.subList(o.entrySignalIndex - (2 + seed), o.entrySignalIndex + 1)
                assertTrue("the stop is behind the bars", if (o.direction == Direction.LONG) o.initialStopPrice < edge.minOf { it.low } else o.initialStopPrice > edge.maxOf { it.high })
                compared++
            }
        }
        assertTrue("$compared trades", compared > 200)
    }

    @Test fun barsGiveTheSameTradesAsTheCandleEngine() {
        val fine = InstrumentSpec("TEST", BigDecimal("0.000001"), BigDecimal("0.000001"), makerFeePct = 0.05, takerFeePct = 0.05)
        val base = P22TestFixtures.simpleStrategy()
        var compared = 0
        var funded = 0
        for (seed in 1..40) {
            val r = Random(seed * 31)
            val plain = candles(seed, 600)
            // Every second market pays funding at the end of every eighth bar.
            val data = if (seed % 2 == 0) plain else plain.mapIndexed { i, c -> c.copy(futures = FuturesState(0.0, if (i % 8 == 7) (r.nextDouble() - 0.4) * 0.01 else 0.0)) }
            val signals = List(data.size) { i -> StrategySignal(i, data[i].openTimeEpochMs, longEntry = r.nextInt(8) == 0, shortEntry = r.nextInt(8) == 0, exitLong = r.nextInt(12) == 0, exitShort = r.nextInt(12) == 0, invalidationLong = r.nextInt(40) == 0) }
            val strategy = base.copy(stopRule = StopRule.AtrMultiple(1.5, 14), targetRule = if (seed % 2 == 0) TargetRule.RiskReward(1.5) else TargetRule.AtrMultiple(2.0, 14))
            val management = when (seed % 4) { 0 -> PositionManagement(maxBarsInTrade = 6); 1 -> PositionManagement(breakevenAtR = 1.0); 2 -> PositionManagement(trailingStopAtrMultiple = 2.0); else -> PositionManagement() }
            // The candle engine moves a stop without a delay; here the change needs its time like every order.
            val latency = if (seed % 4 == 1 || seed % 4 == 2) 0 else seed % 3
            val old = SharedExecutionEngine(strategy, data, "TEST", "1H", ExecutionConfig(initialEquity = 10_000.0, warmUpBars = 50, riskPerTradePct = 1.0, positionManagement = management,
                costs = ExecutionCosts(slippagePct = 0.03, commissionPct = 0.05, latencyBars = latency)), Timeframe.H1, signals).run()
            assertEquals(old.errors.toString(), ExecutionStatus.OK, old.status)
            val atr = IndicatorRegistry.compute("atr", IndicatorInput(candles = data, params = mapOf("period" to 14.0)))!!.output("atr")!!
            val new = EventEngine(fine, Assumptions(Fidelity.BARS, orderLatencyUs = latency * 3_600_000_000L, slippagePct = 0.03, candleRules = true), wide)
                .run(merged(data.asBarTicks(Timeframe.H1, fine).iterator(), data.asFundingTicks(Timeframe.H1, fine).iterator()), SignalStrategy(strategy, signals, { atr }, 10_000.0, 1.0, from = 50, management = management))
            val trips = roundTrips(new.fills, fine, new.funding)
            funded += trips.count { it.funding != 0.0 }
            // The candle engine closes the last position at the end of the data; the event engine leaves it open.
            val closed = old.trades.filter { it.exitReason != "END_OF_DATA" }
            // An exit that latency carries past the last bar is filled at the last close by the candle engine only.
            assertTrue("seed $seed: ${closed.size} and ${trips.size}", closed.size - trips.size in 0..1)
            for ((n, t) in trips.withIndex()) {
                val o = closed[n]
                val where = "seed $seed trade $n"
                assertEquals(where, o.direction == Direction.LONG, t.side == Side.BUY)
                assertEquals(where, o.entryPrice, fine.spec(t.entryTicks), 1e-4)
                assertEquals(where, o.exitPrice, fine.spec(t.exitTicks), 1e-4)
                assertEquals(where, o.netPnl, t.result, 0.02)
                assertEquals(where, o.swapCost, t.funding, 0.001)
                assertEquals(where, mapOf("STOP_LOSS" to "STOP", "TAKE_PROFIT" to "TARGET")[o.exitReason] ?: o.exitReason, t.why)
                compared++
            }
            assertEquals(emptyList<String>(), new.differences)
            assertEquals(closed.count { it.ambiguousIntrabar && it.exitReason == "STOP_LOSS" }.toDouble(), new.unclearBars.toDouble(), 3.0)
        }
        assertTrue("$compared trades", compared > 500)
        assertTrue("$funded trades with funding", funded > 100)
    }

    private fun InstrumentSpec.spec(ticks: Double) = ticks * tickSize.toDouble()

    @Test fun sourcesAreMergedInTime() {
        val a = trades(1, 2, 3)
        val b = listOf(QuoteTick(500, 1, 1, 1, 2, 1), QuoteTick(2000, 2, 1, 1, 2, 1))
        assertEquals(listOf(500L, 1000L, 2000L, 2000L, 3000L), merged(a.iterator(), b.iterator()).asSequence().map { it.eventUs }.toList())
        assertNotEquals(a.size, 0)
    }

    @Test fun aPriceIsTheNumberThatTheExchangeWrote() {
        // 8712345 * 0.01 is not the double of 87123.45.
        val cents = InstrumentSpec("X", java.math.BigDecimal("0.01"), java.math.BigDecimal.ONE, 0.0, 0.0)
        val r = java.util.Random(3)
        repeat(20_000) { val n = 1L + r.nextInt(20_000_000); assertEquals(java.math.BigDecimal(n).movePointLeft(2).toDouble(), cents.price(n), 0.0) }
        // A quarter of a point and a tick above one.
        assertEquals(4321.75, InstrumentSpec("ES", java.math.BigDecimal("0.25"), java.math.BigDecimal.ONE, 0.0, 0.0).price(17287), 0.0)
        assertEquals(15.0, InstrumentSpec("Y", java.math.BigDecimal("5"), java.math.BigDecimal.ONE, 0.0, 0.0).price(3), 0.0)
    }
}
