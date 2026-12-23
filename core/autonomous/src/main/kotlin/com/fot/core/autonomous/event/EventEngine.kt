package com.fot.core.autonomous.event

import java.security.MessageDigest
import java.util.PriorityQueue
import java.util.concurrent.CancellationException

/** Limits that every order of the device must pass. They are plain rules; no AI can change or skip them. */
data class RiskLimits(
    val maxOrderLots: Long,
    val maxPositionLots: Long,
    val maxOpenOrders: Int = 20,
    /** After a loss of this much money only orders that close the position pass. */
    val maxLoss: Double? = null,
    val maxOrdersPerMinute: Int = 60,
) {
    init {
        require(maxOrderLots > 0 && maxPositionLots > 0 && maxOpenOrders > 0 && maxOrdersPerMinute > 0) { "Limits must be positive." }
        require(maxLoss == null || maxLoss.isFinite() && maxLoss > 0.0) { "The loss limit must be positive." }
    }
}

/** What a strategy can see and do. Everything here is as old as the delays make it. */
interface Desk {
    val nowUs: Long
    val spec: InstrumentSpec
    val position: PositionBook
    /** Result in money after costs with the position at the last known price. */
    val result: Double
    val openOrders: List<Order>
    fun order(id: String): Order?
    /** Sends an order. It is DENIED at once when a risk limit forbids it. */
    fun submit(request: OrderRequest): Order
    fun cancel(id: String): Boolean
    fun change(id: String, lots: Long? = null, limit: Long? = null, trigger: Long? = null): Boolean
}

interface EventStrategy {
    fun onMarket(e: MarketEvent, desk: Desk)
    fun onOrder(order: Order, e: OrderEvent, desk: Desk) = Unit
}

class EventFill(val orderId: String, val side: Side, val tag: String, val fill: OrderEvent.Filled)

/** What the exchange booked for funding; negative when it was received. */
class FundingPaid(val atUs: Long, val amount: Double)

class EventRunResult(
    val assumptions: Assumptions,
    /** Why the result says nothing, or null. */
    val problem: String?,
    val orders: List<Order>,
    val fills: List<EventFill>,
    val funding: List<FundingPaid>,
    val position: PositionBook,
    val lastPrice: Long?,
    /** Result in money after fees and funding, with an open position at the last price. */
    val result: Double,
    val events: Map<String, Int>,
    /** Events that were older than the one before them and were left out. */
    val outOfOrder: Int,
    val bookHoles: Int,
    val unclearBars: Int,
    /** Differences between the device and the exchange after the last report; empty when they agree. */
    val differences: List<String>,
    /** The same data, strategy and assumptions give the same text. */
    val digest: String,
) {
    val limitations: String get() = assumptions.fidelity.text
}

/**
 * Runs a strategy over market events. The exchange handles an event at its own time; the strategy sees it after
 * the data delay, its orders arrive after the order delay, and it learns the answer after the report delay.
 */
class EventEngine(private val spec: InstrumentSpec, private val assumptions: Assumptions, private val risk: RiskLimits) {

    private class Task(val atUs: Long, val rank: Int, val number: Long, val run: () -> Unit)

    fun run(events: Iterator<MarketEvent>, strategy: EventStrategy, cancelled: () -> Boolean = { false }): EventRunResult {
        val tasks = PriorityQueue<Task>(compareBy({ it.atUs }, { it.rank }, { it.number }))
        var number = 0L
        fun later(atUs: Long, rank: Int, run: () -> Unit) { tasks += Task(atUs, rank, number++, run) }

        val digest = MessageDigest.getInstance("SHA-256")
        val fills = ArrayList<EventFill>()
        val funding = ArrayList<FundingPaid>()
        val counts = sortedMapOf<String, Int>()
        var stamp = Long.MIN_VALUE
        lateinit var device: Device
        fun news(atUs: Long, text: String, deliver: () -> Unit) {
            digest.update((text + "\n").toByteArray())
            // News keeps its order.
            stamp = maxOf(stamp, atUs)
            later(stamp + assumptions.reportLatencyUs, REPORT, deliver)
        }
        val exchange = Exchange(spec, assumptions, { e, paid -> funding += FundingPaid(e.eventUs, paid); news(e.eventUs, "FUNDING|$paid") { device.position.paid(paid) } }) { r ->
            news(r.event.atUs, "${r.orderId}|${r.event}|${r.opened}") { device.receive(r) }
        }
        device = Device(strategy, fills) { act -> later(device.nowUs + assumptions.orderLatencyUs, COMMAND) { act(exchange, device.arrival) } }

        var previous = Long.MIN_VALUE
        var outOfOrder = 0
        var next = if (events.hasNext()) events.next() else null
        var steps = 0
        while (true) {
            if (++steps and 1023 == 0 && cancelled()) throw CancellationException("The simulation was canceled.")
            val e = next
            val head = tasks.peek()
            if (e != null && (head == null || e.eventUs <= head.atUs)) {
                next = if (events.hasNext()) events.next() else null
                if (e.eventUs < previous) { outOfOrder++; continue }
                previous = e.eventUs
                counts.merge(e::class.simpleName!!, 1, Int::plus)
                exchange.on(e)
                later(maxOf(e.eventUs, e.receivedUs) + assumptions.dataLatencyUs, DATA) { device.see(e) }
            } else if (head != null) {
                tasks.poll()
                device.arrival = head.atUs
                if (head.rank != COMMAND) device.nowUs = maxOf(device.nowUs, head.atUs)
                head.run()
            } else break
        }

        val needed = when (assumptions.fidelity) {
            Fidelity.BARS -> listOf("BarTick")
            Fidelity.TRADES -> listOf("TradeTick")
            Fidelity.QUOTES -> listOf("QuoteTick")
            Fidelity.DEPTH -> listOf("DepthSnapshot")
        }.firstOrNull { it !in counts }
        val mark = exchange.mark
        return EventRunResult(
            assumptions, needed?.let { "The data has no $it events, so nothing could be filled." }, device.orders.values.toList(), fills, funding, device.position, mark,
            device.position.result(mark ?: 0), counts, outOfOrder, exchange.book.holes, exchange.unclearBars, device.compare(exchange),
            digest.digest().joinToString("") { "%02x".format(it) },
        )
    }

    private inner class Device(private val strategy: EventStrategy, private val fills: MutableList<EventFill>, private val send: ((Exchange, Long) -> Unit) -> Unit) : Desk {
        override var nowUs = Long.MIN_VALUE / 2
        /** When the command that runs now reached the exchange. */
        var arrival = 0L
        override val spec get() = this@EventEngine.spec
        override val position = PositionBook(spec)
        val orders = LinkedHashMap<String, Order>()
        private val open = LinkedHashMap<String, Order>()
        private val sent = ArrayDeque<Long>()
        private var mark: Long? = null

        override val result: Double get() = position.result(mark ?: 0)
        override val openOrders: List<Order> get() = open.values.toList()
        override fun order(id: String) = orders[id]

        fun see(e: MarketEvent) {
            when (e) {
                is TradeTick -> mark = e.ticks
                is BarTick -> mark = e.close
                is QuoteTick -> mark = (e.bid + e.ask) / 2
                is FundingTick -> mark = e.mark
                else -> Unit
            }
            strategy.onMarket(e, this)
        }

        fun receive(r: Report) {
            val o = r.opened?.let { q -> Order(q).also { it.apply(OrderEvent.Sent(r.event.atUs)); orders[q.id] = it; open[q.id] = it } } ?: orders.getValue(r.orderId)
            o.apply(r.event)
            if (o.status.finished) open.remove(o.id)
            (r.event as? OrderEvent.Filled)?.let { f ->
                position.fill(o.side, f.ticks, f.lots, f.fee)
                fills += EventFill(o.id, o.side, o.request.tag, f)
            }
            strategy.onOrder(o, r.event, this)
        }

        override fun submit(request: OrderRequest): Order {
            val o = Order(request)
            val wrong = (if (request.id in orders) "This order ID was used before." else null) ?: request.problem() ?: refuses(request.side, request.lots, request.reduceOnly, null)
            if (request.id !in orders) orders[request.id] = o
            if (wrong != null) { o.apply(OrderEvent.Denied(nowUs, wrong)); return o }
            open[request.id] = o
            o.apply(OrderEvent.Sent(nowUs))
            sent += nowUs
            send { x, at -> x.submit(at, request) }
            return o
        }

        override fun cancel(id: String): Boolean {
            val o = open[id] ?: return false
            o.apply(OrderEvent.CancelSent(nowUs))
            send { x, at -> x.cancel(at, id) }
            return true
        }

        override fun change(id: String, lots: Long?, limit: Long?, trigger: Long?): Boolean {
            val o = open[id]?.takeIf { it.status != OrderStatus.CANCEL_SENT } ?: return false
            val newLots = lots ?: o.lots
            if (newLots > o.lots && refuses(o.side, newLots - o.filledLots, o.request.reduceOnly, o) != null) return false
            o.apply(OrderEvent.ChangeSent(nowUs))
            send { x, at -> x.change(at, id, newLots, limit ?: o.limit, trigger ?: o.trigger) }
            return true
        }

        private fun refuses(side: Side, lots: Long, reduceOnly: Boolean, instead: Order?): String? {
            while (sent.isNotEmpty() && sent.first() <= nowUs - 60_000_000) sent.removeFirst()
            if (sent.size >= risk.maxOrdersPerMinute) return "More than ${risk.maxOrdersPerMinute} orders in one minute."
            // An order that closes the position always passes the limits on size and loss.
            if (reduceOnly) return null
            if (open.size - (if (instead == null) 0 else 1) >= risk.maxOpenOrders) return "More than ${risk.maxOpenOrders} open orders."
            if (lots > risk.maxOrderLots) return "The order is larger than the limit."
            val waiting = open.values.filter { it !== instead && it.side == side && !it.request.reduceOnly }.sumOf { it.openLots }
            if (Math.abs(position.lots + side.sign * (waiting + lots)) > risk.maxPositionLots) return "The position would be larger than the limit."
            if (risk.maxLoss != null && result <= -risk.maxLoss) return "The loss limit is reached."
            return null
        }

        /** Everything the device believes about orders, position and money must be what the exchange has. */
        fun compare(x: Exchange): List<String> = buildList {
            val there = x.open()
            for ((id, lots) in there) if (open[id]?.openLots != lots) add("Order $id: the exchange has $lots open lots, the device ${open[id]?.openLots ?: 0}.")
            for (id in open.keys) if (id !in there) add("Order $id is open on the device only.")
            if (x.position.lots != position.lots || x.position.cash != position.cash) add("The positions differ: ${x.position.lots} at the exchange, ${position.lots} on the device.")
            if (Math.abs(x.position.fees - position.fees) > 1e-9 * maxOf(1.0, position.fees)) add("The fees differ.")
            if (Math.abs(x.position.funding - position.funding) > 1e-9 * maxOf(1.0, Math.abs(position.funding))) add("The funding differs.")
            val signed = orders.values.sumOf { it.side.sign * it.filledLots }
            if (signed != position.lots) add("The fills of all orders give $signed lots, the position has ${position.lots}.")
        }
    }

    private companion object {
        // At the same time the market comes first, then arriving orders, then news for the device.
        const val COMMAND = 1
        const val REPORT = 2
        const val DATA = 3
    }
}
