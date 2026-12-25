package com.fot.core.p23.omega.orders

import com.fot.core.p23.marketdata.DataProvenance
import com.fot.core.p23.marketdata.events.AccountSnapshot
import com.fot.core.p23.marketdata.events.BrokerOrderState
import com.fot.core.p23.marketdata.events.ContractSpec
import com.fot.core.p23.marketdata.events.EventHead
import com.fot.core.p23.marketdata.events.InstrumentKind
import com.fot.core.p23.marketdata.events.OrderUpdate
import com.fot.core.p23.marketdata.events.Quote
import java.math.BigDecimal

internal const val T0 = 1_797_336_000_000L // Tuesday 2026-12-15 08:00 UTC
internal const val BTC = "BTCUSDT"

internal fun head(symbol: String, atMs: Long) = EventHead("made", "made", symbol, atMs, atMs, provenance = DataProvenance("made", "made", symbol, "made", "Made", atMs))
internal fun quote(symbol: String, bid: Double, ask: Double, atMs: Long) = Quote(head(symbol, atMs), BigDecimal(bid.toString()), BigDecimal(ask.toString()))
internal fun contract(symbol: String = BTC, currency: String = "USD") =
    ContractSpec(symbol, symbol, "made", InstrumentKind.SPOT, 0.01, 1.0, currency, lotStep = 0.001, minLots = 0.001, maxLots = 100.0, source = "made", readAtMs = T0)

/** Buys 0.4 at about 100 with a stop 1 below: a risk of 0.40, or 0.4 % of an account of 100. */
internal fun buy(lots: Double = 0.4, stop: Double = 99.0, target: Double = 103.0, kind: OrderKind = OrderKind.MARKET, price: Double? = null, symbol: String = BTC) =
    OrderAsk(symbol, OrderSide.BUY, kind, lots, stop, target, price)

/** A broker whose answers the test decides. It keeps every order that reached it, also when its answer was lost. */
internal class MadeBroker(var now: Long = T0) : OrderBroker {
    override val mode = TradeMode.DEMO
    override val holdsStops = true
    override val rules = "made"
    var demo: Boolean? = true
    var accountId = "demo-1"
    var equity = 100.0
    var online = true
    var accountAge = 0L
    var price: Quote? = quote(BTC, 100.0, 100.01, T0)
    var fee: Double? = 0.0
    /** What happens to the next order: it arrives and is answered, arrives without an answer, is lost on its way, or is refused. */
    var way = "answered"
    /** False while the broker does not name the new orders in its list. */
    var lists = true
    var cancels = true
    val sent = ArrayList<OrderRecord>()
    val cancelled = ArrayList<String>()
    val closeCalls = ArrayList<String>()
    var held = LinkedHashMap<String, OrderUpdate>()
    var open = listOf<BrokerPosition>()
    var over: List<ClosedPosition>? = emptyList()
    var beforeAnswer: () -> Unit = {}

    fun update(id: String, state: BrokerOrderState, filled: Double = 0.0, price: Double? = null) =
        OrderUpdate(head(BTC, now), id, "b-$id", state, BigDecimal(filled.toString()), price?.let { BigDecimal(it.toString()) })

    override fun account() = if (!online) null else AccountSnapshot(head("", now - accountAge), accountId, demo, "USD", BigDecimal(equity.toString()), BigDecimal(equity.toString()))
    override fun quote(symbol: String) = if (symbol == BTC) price else null
    override fun contract(symbol: String): ContractSpec? = if (symbol == BTC) contract() else null
    override fun feePct(symbol: String) = fee
    override fun send(order: OrderRecord): BrokerAnswer {
        sent += order
        beforeAnswer()
        if (way == "refused") return BrokerAnswer.Refused("Not enough margin.")
        if (way != "lost") held[order.id] = update(order.id, BrokerOrderState.ACCEPTED)
        if (way != "answered") throw java.net.SocketTimeoutException()
        return BrokerAnswer.Known(held.getValue(order.id))
    }
    override fun find(orderId: String): BrokerAnswer = if (!online) throw java.io.IOException() else held[orderId]?.let { BrokerAnswer.Known(it) } ?: BrokerAnswer.NotThere
    override fun cancel(orderId: String): BrokerAnswer {
        cancelled += orderId
        if (!online) throw java.io.IOException()
        if (!cancels) return BrokerAnswer.NoAnswer("Busy.")
        val o = held[orderId] ?: return BrokerAnswer.NotThere
        if (!o.state.final) held[orderId] = update(orderId, BrokerOrderState.CANCELLED)
        return BrokerAnswer.Known(held.getValue(orderId))
    }
    override fun close(positionId: String): BrokerAnswer {
        closeCalls += positionId
        if (!online) throw java.io.IOException()
        open = open.filter { it.id != positionId }
        return BrokerAnswer.NotThere
    }
    override fun book() = if (!online) null else BrokerBook(if (lists) held.values.toList() else emptyList(), open, over)
}
