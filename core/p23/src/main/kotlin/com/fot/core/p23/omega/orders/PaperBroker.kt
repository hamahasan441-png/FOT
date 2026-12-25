package com.fot.core.p23.omega.orders

import com.fot.core.model.Candle
import com.fot.core.p23.marketdata.DataProvenance
import com.fot.core.p23.marketdata.MarketSessions
import com.fot.core.p23.marketdata.events.AccountSnapshot
import com.fot.core.p23.marketdata.events.BrokerOrderState
import com.fot.core.p23.marketdata.events.ContractSpec
import com.fot.core.p23.marketdata.events.EventHead
import com.fot.core.p23.marketdata.events.OrderUpdate
import com.fot.core.p23.marketdata.events.Quote
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import java.io.File
import java.math.BigDecimal

@Serializable
data class PaperOrder(
    val id: String, val ask: OrderAsk, val atMs: Long, val state: BrokerOrderState = BrokerOrderState.ACCEPTED,
    val filled: Double = 0.0, val price: Double? = null, val why: String = "",
)

/** The account, the orders and the positions of the paper broker. */
@Serializable
data class PaperBook(
    val money: Double,
    /** When this account began. It is part of its name, so a new account has its own losses and orders. */
    val sinceMs: Long,
    /** Something the owner has to know about the account, or empty. */
    val note: String = "",
    val orders: List<PaperOrder> = emptyList(),
    val positions: List<BrokerPosition> = emptyList(),
    val closed: List<ClosedPosition> = emptyList(),
    /** Until when the prices of each market were looked at. */
    val seenMs: Map<String, Long> = emptyMap(),
)

/**
 * A broker made of prices only. Orders, stops and targets are filled inside the phone by the fixed [rules], which are never better
 * than the price that was seen. While the app is closed nobody looks; [bars] looks again at the minutes that were missed.
 */
class PaperBroker(
    file: File?,
    private val prices: (String) -> Quote?,
    private val contracts: (String) -> ContractSpec?,
    private val nowMs: () -> Long,
    /** The fee of one fill in percent of its value. */
    private val fee: (String) -> Double,
    val currency: String = "USD",
    startMoney: Double = 100_000.0,
) : OrderBroker {
    override val mode get() = TradeMode.PAPER
    override val holdsStops get() = false
    override val rules get() = RULES

    private val store = file?.let { P23JsonStore(it, PaperBook.serializer()) }
    /** Why the saved account can neither be used nor replaced, or null. Then the broker does not answer, so nothing is sent. */
    private var problem: String? = null
    @Volatile var state: PaperBook = when (val got = store?.load()) {
        is StoreLoadResult.Loaded -> if (got.recoveredFromBackup) got.value.copy(note = "The saved account was damaged. An older copy is used, so the last trades can be missing.") else got.value
        is StoreLoadResult.Corrupt -> PaperBook(startMoney, nowMs(), "The saved account was damaged and put aside. A new one began.").also { if (got.newerSchema) problem = "The paper account was saved by a newer version of FOT." }
        else -> PaperBook(startMoney, nowMs())
    }
        private set
    val accountId: String get() = "paper-$currency-${state.sinceMs / 1000}"

    init { saved(state) }

    /** Ends this account and begins one with [money]. Its trades stay in the record of the orders. */
    @Synchronized fun begin(money: Double): Boolean = money.isFinite() && money > 0 && saved(PaperBook(money, nowMs()))

    private fun head(symbol: String, atMs: Long = nowMs()) = EventHead(ID, "FOT", symbol, atMs, atMs, provenance = DataProvenance(ID, ID, symbol, "inside the app", "Made by FOT", atMs))
    private fun saved(next: PaperBook): Boolean {
        val ok = problem == null && (store == null || store.save(next))
        if (ok) state = next
        return ok
    }

    override fun quote(symbol: String): Quote? = prices(symbol)?.takeIf { it.head.usable }
    override fun contract(symbol: String): ContractSpec? = contracts(symbol)

    override fun feePct(symbol: String): Double? = fee(symbol)

    override fun rate(from: String, to: String): Double? {
        if (from == to || from in DOLLARS && to in DOLLARS) return 1.0
        fun mid(q: Quote) = (q.bid.toDouble() + q.ask.toDouble()) / 2
        return quote(from + to)?.let(::mid) ?: quote(to + from)?.let { 1 / mid(it) }
    }

    @Synchronized override fun account(): AccountSnapshot? {
        if (problem != null) return null
        val open = state.positions.map { p -> worth(p) }
        val equity = if (open.any { it == null }) null else state.money + open.sumOf { it!! }
        return AccountSnapshot(head(""), accountId, true, currency, BigDecimal(state.money), equity?.let(::BigDecimal))
    }

    /** A price that can be used now: a recent one, or the last one of a market that is closed. */
    private fun priceOf(symbol: String): Quote? = quote(symbol)?.takeIf { nowMs() - it.head.eventMs <= OLD_MS || contract(symbol)?.sessionId?.let(MarketSessions::byId)?.isClosed(nowMs()) == true }

    /** True while the time since the last look is too long for one price. Then [bars] has to tell first what happened in it. */
    fun behind(symbol: String): Boolean = missedSince(symbol)?.let { nowMs() - it > GAP_MS } == true

    /** What closing [p] now would add to the money. Null without a price, and while nobody knows whether its stop was reached. */
    fun worth(p: BrokerPosition): Double? {
        val q = priceOf(p.symbol)?.takeIf { !behind(p.symbol) } ?: return null
        return gain(p, if (p.side == OrderSide.BUY) q.bid.toDouble() else q.ask.toDouble())
    }

    /** The result at [exit] with the fee of the exit; the fee of the entry was paid then. */
    private fun gain(p: BrokerPosition, exit: Double): Double? {
        val c = contract(p.symbol) ?: return null
        val rate = rate(c.quoteCurrency, currency) ?: return null
        val units = p.lots * c.multiplier
        return ((if (p.side == OrderSide.BUY) exit - p.entry else p.entry - exit) - exit * fee(p.symbol) / 100) * units * rate
    }

    @Synchronized override fun book(): BrokerBook? = if (problem != null) null else BrokerBook(state.orders.map(::update), state.positions, state.closed)
    @Synchronized override fun find(orderId: String): BrokerAnswer = problem?.let { BrokerAnswer.NoAnswer(it) } ?: state.orders.firstOrNull { it.id == orderId }?.let { BrokerAnswer.Known(update(it)) } ?: BrokerAnswer.NotThere
    private fun update(o: PaperOrder) = OrderUpdate(head(o.ask.symbol, o.atMs), o.id, o.id, o.state, BigDecimal(o.filled), o.price?.let(::BigDecimal), o.why)

    @Synchronized override fun send(order: OrderRecord): BrokerAnswer {
        problem?.let { return BrokerAnswer.NoAnswer(it) }
        state.orders.firstOrNull { it.id == order.id }?.let { return BrokerAnswer.Known(update(it)) }
        val q = quote(order.ask.symbol) ?: return BrokerAnswer.Refused("There is no price of ${order.ask.symbol}.")
        val new = PaperOrder(order.id, order.ask, nowMs())
        val next = if (order.ask.kind != OrderKind.MARKET) state.copy(orders = kept() + new)
        else fill(state.copy(orders = kept() + new), new, slip(if (order.ask.side == OrderSide.BUY) q.ask.toDouble() else q.bid.toDouble(), order.ask.side == OrderSide.BUY), nowMs()) ?: return BrokerAnswer.Refused("The contract or the currency of ${order.ask.symbol} is not known.")
        if (!saved(next.seen(order.ask.symbol, nowMs()))) return BrokerAnswer.Refused("The paper account could not be saved.")
        return find(order.id)
    }

    private fun kept() = state.orders.filter { !it.state.final } + state.orders.filter { it.state.final }.takeLast(KEEP)
    private fun PaperBook.seen(symbol: String, atMs: Long) = copy(seenMs = seenMs + (symbol to maxOf(atMs, seenMs[symbol] ?: 0L)))
    private fun slip(price: Double, up: Boolean) = price * (1 + (if (up) 1 else -1) * SLIP_PCT / 100)

    private fun fill(b: PaperBook, o: PaperOrder, price: Double, atMs: Long): PaperBook? {
        val c = contract(o.ask.symbol) ?: return null
        val rate = rate(c.quoteCurrency, currency) ?: return null
        return b.copy(
            money = b.money - price * fee(o.ask.symbol) / 100 * o.ask.lots * c.multiplier * rate,
            orders = b.orders.map { if (it.id == o.id) it.copy(state = BrokerOrderState.FILLED, filled = o.ask.lots, price = price, atMs = atMs) else it },
            positions = b.positions + BrokerPosition("p-${o.id}", o.id, o.ask.symbol, o.ask.side, o.ask.lots, price, o.ask.stop, o.ask.target, atMs),
        )
    }

    private fun end(b: PaperBook, p: BrokerPosition, price: Double, atMs: Long, why: String): PaperBook? {
        val result = gain(p, price) ?: return null
        val c = contract(p.symbol) ?: return null
        val entryFee = p.entry * fee(p.symbol) / 100 * p.lots * c.multiplier * (rate(c.quoteCurrency, currency) ?: return null)
        return b.copy(money = b.money + result, positions = b.positions - p, closed = (b.closed + ClosedPosition(p.id, p.orderId, p.symbol, p.side, p.lots, p.entry, price, atMs, result - entryFee, why)).takeLast(KEEP))
    }

    @Synchronized override fun cancel(orderId: String): BrokerAnswer {
        problem?.let { return BrokerAnswer.NoAnswer(it) }
        val o = state.orders.firstOrNull { it.id == orderId } ?: return BrokerAnswer.NotThere
        if (o.state.final) return BrokerAnswer.Known(update(o))
        if (!saved(state.copy(orders = state.orders.map { if (it.id == orderId) it.copy(state = BrokerOrderState.CANCELLED, atMs = nowMs()) else it }))) return BrokerAnswer.NoAnswer("The paper account could not be saved.")
        return find(orderId)
    }

    @Synchronized override fun close(positionId: String): BrokerAnswer {
        problem?.let { return BrokerAnswer.NoAnswer(it) }
        val p = state.positions.firstOrNull { it.id == positionId } ?: return BrokerAnswer.NotThere
        if (behind(p.symbol)) return BrokerAnswer.Refused("First FOT looks at the prices of ${p.symbol} from the time while it was closed.")
        if (contract(p.symbol)?.sessionId?.let(MarketSessions::byId)?.isClosed(nowMs()) == true) return BrokerAnswer.Refused("The market of ${p.symbol} is closed now.")
        val q = priceOf(p.symbol) ?: return BrokerAnswer.Refused("There is no price of ${p.symbol} now.")
        val long = p.side == OrderSide.BUY
        val next = end(state, p, slip(if (long) q.bid.toDouble() else q.ask.toDouble(), !long), nowMs(), "Closed by the owner") ?: return BrokerAnswer.Refused("The contract or the currency of ${p.symbol} is not known.")
        if (!saved(next)) return BrokerAnswer.NoAnswer("The paper account could not be saved.")
        return p.orderId?.let(::find) ?: BrokerAnswer.NotThere
    }

    /** Fills what the newest price of [symbol] reaches. True when something changed. */
    @Synchronized fun look(symbol: String): Boolean {
        if (behind(symbol)) return false
        val q = quote(symbol) ?: return false
        if (problem != null || state.positions.none { it.symbol == symbol } && state.orders.none { it.ask.symbol == symbol && !it.state.final }) return false
        val bid = q.bid.toDouble(); val ask = q.ask.toDouble(); val at = q.head.eventMs
        // A price from before the last look, or from before the order, decides nothing.
        if (at < (state.seenMs[symbol] ?: 0L)) return false
        var b = state
        for (p in state.positions.filter { it.symbol == symbol }) {
            val long = p.side == OrderSide.BUY
            val price = if (long) bid else ask
            val stop = p.stop?.takeIf { if (long) price <= it else price >= it }
            val target = p.target?.takeIf { if (long) price >= it else price <= it }
            if (stop != null) b = end(b, p, slip(price, !long), at, "Stop") ?: b else if (target != null) b = end(b, p, target, at, "Target") ?: b
        }
        for (o in state.orders.filter { it.ask.symbol == symbol && !it.state.final }) {
            val buy = o.ask.side == OrderSide.BUY; val level = o.ask.price ?: continue
            val price = if (buy) ask else bid
            val reached = if ((o.ask.kind == OrderKind.LIMIT) == buy) price <= level else price >= level
            if (reached) b = fill(b, o, if (o.ask.kind == OrderKind.LIMIT) level else slip(price, buy), at) ?: b
        }
        val changed = b != state
        // Not every look is saved. After a crash the minutes since the last saved one are looked at again.
        if (changed || at - (state.seenMs[symbol] ?: 0L) >= SAVE_MS) saved(b.seen(symbol, at))
        return changed
    }

    /** From when on the minutes of [symbol] were not looked at, or null when nothing of it is open. */
    @Synchronized fun missedSince(symbol: String): Long? = if (state.positions.any { it.symbol == symbol } || state.orders.any { it.ask.symbol == symbol && !it.state.final }) state.seenMs[symbol] else null
    val openSymbols: Set<String> get() = state.let { s -> s.positions.mapTo(HashSet()) { it.symbol } + s.orders.filter { !it.state.final }.map { it.ask.symbol } }

    /**
     * The finished [bars] of [symbol], each [stepMs] long, from the time in which nobody looked. When one bar reached the stop and the
     * target, the stop counts. In the bar in which a position began it can lose but not win, because the order of the prices is not known.
     */
    @Synchronized fun bars(symbol: String, bars: List<Candle>, stepMs: Long, /** Up to here [bars] holds everything there was, also when it is empty. */ untilMs: Long = 0L) {
        var b = state
        val since = state.seenMs[symbol] ?: return
        for (m in bars.sortedBy { it.openTimeEpochMs }) {
            val end = m.openTimeEpochMs + stepMs
            if (end <= since) continue
            fun stopped(p: BrokerPosition): Double? { val long = p.side == OrderSide.BUY; return p.stop?.takeIf { if (long) m.low <= it else m.high >= it }?.let { slip(if (long) minOf(it, m.open) else maxOf(it, m.open), !long) } }
            for (p in b.positions.filter { it.symbol == symbol }) {
                val long = p.side == OrderSide.BUY
                val stop = stopped(p)
                if (stop != null) b = end(b, p, stop, end, "Stop") ?: b
                else if (p.openedMs <= m.openTimeEpochMs) p.target?.takeIf { if (long) m.high >= it else m.low <= it }?.let { t -> b = end(b, p, t, end, "Target") ?: b }
            }
            for (o in b.orders.filter { it.ask.symbol == symbol && !it.state.final && it.atMs <= m.openTimeEpochMs }) {
                val buy = o.ask.side == OrderSide.BUY; val level = o.ask.price ?: continue
                val limit = o.ask.kind == OrderKind.LIMIT
                // A limit order is only sure to be filled when the price went through it.
                if (if (limit) (if (buy) m.low >= level else m.high <= level) else (if (buy) m.high < level else m.low > level)) continue
                val price = if (limit) level else slip(if (buy) maxOf(level, m.open) else minOf(level, m.open), buy)
                b = fill(b, o, price, end) ?: continue
                val p = b.positions.last()
                p.stop?.takeIf { if (buy) m.low <= it else m.high >= it }?.let { b = end(b, p, slip(it, !buy), end, "Stop") ?: b }
            }
            b = b.seen(symbol, end)
        }
        if (untilMs > since) b = b.seen(symbol, untilMs)
        if (b != state) saved(b)
    }

    companion object {
        const val ID = "fot-paper"
        /** Paper only: dollars and the coins that follow the dollar count as the same. */
        private val DOLLARS = setOf("USD", "USDT", "USDC")
        const val SLIP_PCT = 0.01
        private const val OLD_MS = 60_000L
        private const val SAVE_MS = 60_000L
        /** Longer than a minute, because the last finished bar can be that old. */
        const val GAP_MS = 150_000L
        private const val KEEP = 200
        const val RULES = "Market orders are filled at the price of the other side, 0.01 % worse. Limit orders are filled at their own price and never better. " +
            "Stops are filled at the price that was seen when they were reached, 0.01 % worse, so a jump costs more. The size of the market is not looked at. " +
            "The phone watches stops and targets every few seconds while FOT is open. For the time while it was closed the bars of one minute decide, or of one hour after more than a week, and the stop counts first. " +
            "USDT and USDC count as US dollars."
    }
}
