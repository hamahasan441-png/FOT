package com.fot.feature.autonomous

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.autonomous.paper.SharedPaperRisk
import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.Instrument
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.events.AccountSnapshot
import com.fot.core.p23.marketdata.events.BrokerOrderState
import com.fot.core.p23.marketdata.events.Quote
import com.fot.core.p23.marketdata.live.LiveSeriesId
import com.fot.core.p23.omega.orders.BrokerPosition
import com.fot.core.p23.omega.orders.ClosedPosition
import com.fot.core.p23.omega.orders.OrderAsk
import com.fot.core.p23.omega.orders.OrderDesk
import com.fot.core.p23.omega.orders.OrderKind
import com.fot.core.p23.omega.orders.OrderLimits
import com.fot.core.p23.omega.orders.OrderLogLine
import com.fot.core.p23.omega.orders.OrderMarkets
import com.fot.core.p23.omega.orders.OrderRecord
import com.fot.core.p23.omega.orders.OrderSide
import com.fot.core.p23.omega.orders.OrderTicket
import com.fot.core.p23.omega.orders.PaperBroker
import com.fot.core.p23.omega.orders.SendResult
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** An open position with what closing it now would give, or null while that is not known. */
class OpenPosition(val position: BrokerPosition, val worth: Double?)

/** Everything that the page of the orders shows, taken at one moment. */
class OrdersView(
    val account: AccountSnapshot?,
    val stopped: String?,
    val limits: OrderLimits,
    val waiting: List<OrderRecord>,
    val positions: List<OpenPosition>,
    val closed: List<ClosedPosition>,
    val differences: List<String>,
    /** What the owner has to know: damaged files, a market that cannot be watched. */
    val notes: List<String>,
    val history: List<OrderLogLine>,
    /** What the account lost today, this week and from its highest value, in percent. */
    val losses: SharedPaperRisk?,
)

/** What the owner has written into the form until now. Every change makes the last check worthless. */
class OrderDraft internal constructor(private val changed: () -> Unit) {
    private var held by mutableStateOf(Fields())
    private data class Fields(val symbol: String = "", val side: OrderSide = OrderSide.BUY, val kind: OrderKind = OrderKind.MARKET, val lots: String = "", val price: String = "", val stop: String = "", val target: String = "")

    private fun change(next: Fields) { if (next != held) { held = next; changed() } }

    var symbol: String get() = held.symbol; set(v) = change(if (v == held.symbol) held else Fields(symbol = v, side = held.side, kind = held.kind))
    var side: OrderSide get() = held.side; set(v) = change(held.copy(side = v))
    var kind: OrderKind get() = held.kind; set(v) = change(held.copy(kind = v, price = if (v == OrderKind.MARKET) "" else held.price))
    var lots: String get() = held.lots; set(v) = change(held.copy(lots = v))
    var price: String get() = held.price; set(v) = change(held.copy(price = v))
    var stop: String get() = held.stop; set(v) = change(held.copy(stop = v))
    var target: String get() = held.target; set(v) = change(held.copy(target = v))

    internal fun fill(symbol: String, side: OrderSide, stop: String, target: String) = change(Fields(symbol, side, stop = stop, target = target))

    /** The order as it is written, or null while a number is missing. [lots] can be left out to ask for the largest size. */
    fun ask(withLots: Boolean = true): OrderAsk? {
        fun number(text: String) = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
        val at = if (kind == OrderKind.MARKET) null else number(price) ?: return null
        val size = if (withLots) number(lots) ?: return null else 1.0
        return OrderAsk(symbol.ifEmpty { return null }, side, kind, size, number(stop) ?: return null, number(target) ?: return null, at)
    }
}

/**
 * The paper orders of the owner. It asks for prices only while the app is open and there is something to watch, or while the page is
 * shown. Only the page calls it; no AI tool, no research and no replay can reach it (`tools/omega/check_orders.py`).
 */
class OrdersController internal constructor(private val folder: File?, private val controller: AutonomousController) {
    var view: OrdersView? by mutableStateOf(null)
        private set
    val draft = OrderDraft { ticket = null; message = null }
    /** The last check of the form, until something in it changes or it is sent. */
    var ticket: OrderTicket? by mutableStateOf(null)
        private set
    var working: Boolean by mutableStateOf(false)
        private set
    var message: String? by mutableStateOf(null)
        private set

    private val live get() = controller.live
    /** The markets that can be ordered: live ones of the owner whose source is on. */
    val markets: List<Instrument> get() = live.settings.instruments.filter { live.settings.activeFor(it) && OrderMarkets.contract(it) != null }

    // ------------------------------------------------------------------------------------------------ prices

    private class Seen(val quote: Quote, val askedMs: Long)
    private val prices = ConcurrentHashMap<String, Seen>()
    private fun clockMs() = System.nanoTime() / 1_000_000
    private fun market(symbol: String) = live.settings.instruments.firstOrNull { it.symbol == symbol }

    /** The newest price that is known. It asks the source at most once a second and keeps the old price with its old time when there is no answer. */
    private fun priceOf(symbol: String): Quote? {
        val old = prices[symbol]
        if (old != null && clockMs() - old.askedMs < PRICE_MS) return old.quote
        if (read == null) return null
        val i = market(symbol) ?: return old?.quote
        val got = (live.offer(i) as? ProviderResult.Success)?.value
        val new = if (got == null) old?.quote else OrderMarkets.quote(i, got, now())
        if (new != null) prices[symbol] = Seen(new, clockMs())
        return new
    }

    /** The time of the source and when it was read. The clock of the phone can be wrong and can be changed, so it decides nothing here. */
    private class Read(val sourceMs: Long, val atMs: Long)
    @Volatile private var read: Read? = null
    private fun now() = read?.let { it.sourceMs + SystemClock.elapsedRealtime() - it.atMs } ?: System.currentTimeMillis()

    /** False while the time is not known. Then no price is taken, so no order passes and no stop is concluded. */
    private fun timeKnown(): Boolean {
        val old = read
        if (old != null && SystemClock.elapsedRealtime() - old.atMs < CLOCK_VALID_MS) return true
        markets.firstNotNullOfOrNull(live::askedNow)?.let { read = Read(it, SystemClock.elapsedRealtime()) }
        return read != null
    }

    private val opening = Any()
    @Volatile private var opened: Pair<PaperBroker, OrderDesk>? = null
    private fun open(): Pair<PaperBroker, OrderDesk> = opened ?: synchronized(opening) {
        opened ?: PaperBroker(folder?.let { File(it, "paper.json") }, ::priceOf, { s -> market(s)?.let(OrderMarkets::contract) }, ::now, { s -> market(s)?.let(OrderMarkets::feePct) ?: 0.0 })
            .let { it to OrderDesk(folder, it, ::now) { "fot_" + UUID.randomUUID().toString().replace("-", "") } }.also { opened = it }
    }

    // ------------------------------------------------------------------------------------------------ looks

    private fun pool(name: String) = ScheduledThreadPoolExecutor(1) { Thread(it, name).apply { isDaemon = true } }.apply { removeOnCancelPolicy = true }
    private val work by lazy { pool("fot-orders") }
    /** The stop button never waits behind a question to the network. */
    private val stopWork by lazy { pool("fot-orders-stop") }
    private var timer: ScheduledFuture<*>? = null
    @Volatile private var visible = false
    @Volatile private var shown = 0

    /** Main thread. */
    fun appVisible(on: Boolean) {
        visible = on
        if (on) work.execute { look() }
    }

    /** The page is on the screen. */
    fun pageShown(on: Boolean) {
        shown += if (on) 1 else -1
        if (on) work.execute { look() }
    }

    /** One look at everything that is open. It sends no order. [done] is called in any case. */
    fun look(done: () -> Unit = {}) = work.execute { try { look() } finally { done() } }

    /** The next look comes in any case. If one goes wrong the owner reads it, and the stops are watched again a moment later. */
    private fun look() {
        timer?.cancel(false)
        try {
            val (broker, desk) = open()
            val notes = ArrayList<String>()
            val known = timeKnown()
            if (!known && broker.openSymbols.isNotEmpty()) notes += "There is no answer from ${broker.openSymbols.joinToString()}, so open orders and stops are not watched. What happened is not known yet."
            if (known) for (symbol in broker.openSymbols) runCatching { watch(broker, symbol) }.getOrElse { "The prices of $symbol could not be read: ${it.javaClass.simpleName}." }?.let(notes::add)
            if (known && (broker.openSymbols.isNotEmpty() || shown > 0)) desk.refresh()
            show(broker, desk, notes)
        } catch (e: Exception) {
            controller.publish { message = "The orders could not be looked at (${e.javaClass.simpleName}). FOT tries again." }
        }
        if (visible && (opened?.first?.openSymbols?.isNotEmpty() == true || shown > 0)) timer = work.schedule({ look() }, LOOK_MS, TimeUnit.MILLISECONDS)
    }

    /** Fills what the prices of [symbol] reached. The time while nobody looked comes first. Gives why it cannot be watched, or null. */
    private fun watch(broker: PaperBroker, symbol: String): String? {
        val i = market(symbol) ?: return "$symbol is not in the list of live markets any more, so its stop is not watched."
        if (!live.settings.activeFor(i)) return "Live data is off, so the stop of $symbol is not watched."
        val since = broker.missedSince(symbol)
        if (since != null && now() - since > CATCH_UP_MS) {
            val step = if (now() - since > MINUTES_FOR_MS) Timeframe.H1 else Timeframe.M1
            val ms = step.minutes * 60_000L
            // The bar in which the last look was counts too.
            val end = Math.floorDiv(now() - SETTLE_MS, ms) * ms
            if (end > since) when (val got = live.barsSince(LiveSeriesId(i, step), Math.floorDiv(since, ms) * ms, MAX_BARS)) {
                is ProviderResult.Success -> {
                    // The source can finish a bar a moment later than this clock. Then that bar is still missing and is asked for again.
                    val last = got.value.lastOrNull()?.let { it.openTimeEpochMs + ms } ?: 0L
                    broker.bars(symbol, got.value, ms, if (last >= end) end else end - ms)
                }
                is ProviderResult.Failure -> return "What happened in $symbol since the last look is not known yet: ${got.message}"
            }
            // An hour is too coarse for the end of the gap.
            if (step == Timeframe.H1 && (broker.missedSince(symbol) ?: 0L) > since) return watch(broker, symbol)
        }
        broker.look(symbol)
        return null
    }

    private fun show(broker: PaperBroker, desk: OrderDesk, notes: List<String>) {
        val account = desk.account ?: broker.account()
        val records = desk.state.records.filter { it.accountId == account?.accountId }
        // Without an answer from the market the saved book of the paper account is shown. It is on this phone.
        val next = OrdersView(account, desk.stopped, desk.state.limits, records.filter { it.working }, (desk.positions ?: broker.state.positions).map { OpenPosition(it, broker.worth(it)) }, (desk.closed ?: broker.state.closed).takeLast(LISTED).reversed(),
            desk.differences, listOfNotNull(desk.warning, broker.state.note.ifEmpty { null }) + notes, desk.recent.reversed(), desk.losses())
        controller.publish { view = next }
    }

    // ------------------------------------------------------------------------------------------------ the owner

    private fun act(work: (OrderDesk) -> String?) {
        if (working) return
        working = true
        message = null
        this.work.execute {
            timeKnown()
            val said = runCatching { work(open().second) }.getOrElse { "It did not work: ${it.javaClass.simpleName}." }
            look()
            controller.publish { working = false; message = said }
        }
    }

    /** Puts the levels of a reading into the form, on the steps of the market. The owner still chooses the size, checks and sends. */
    fun propose(symbol: String, up: Boolean, stop: Double, target: Double?) {
        val i = market(symbol) ?: return
        fun onStep(v: Double) = BigDecimal(v).divide(BigDecimal(i.tickSize.toString()), 0, RoundingMode.HALF_UP).multiply(BigDecimal(i.tickSize.toString())).stripTrailingZeros().toPlainString()
        draft.fill(symbol, if (up) OrderSide.BUY else OrderSide.SELL, onStep(stop), target?.let(::onStep).orEmpty())
    }

    /** Writes the largest size that the limits allow into the form. */
    fun largest() {
        val ask = draft.ask(withLots = false) ?: return say("Write the stop and the target first.")
        act { desk ->
            val size = desk.size(ask)
            if (size != null && size > 0) controller.publish { draft.lots = BigDecimal(size.toString()).stripTrailingZeros().toPlainString() }
            when { size == null -> "The size cannot be counted now, because a price or a rate is not known."; size == 0.0 -> "Even the smallest amount is above your limits."; else -> null }
        }
    }

    /** Runs every check with the prices of now and shows the result. Nothing is sent. */
    fun check() {
        if (!controller.p23Facade.config.paperTradingEnabled) return say(OFF)
        val ask = draft.ask() ?: return say("Write the size, the stop and the target as numbers.")
        act { desk -> desk.ticket(ask).let { t -> controller.publish { if (draft.ask() == ask) ticket = t } }; null }
    }

    /** The owner confirmed the order that is shown. */
    fun send() {
        if (!controller.p23Facade.config.paperTradingEnabled) return say(OFF)
        val t = ticket?.takeIf { it.result.allowed } ?: return
        ticket = null
        act { desk ->
            when (val r = desk.send(t)) {
                is SendResult.Stopped -> "Not sent. ${r.reasons.joinToString(" ")}"
                is SendResult.Sent -> when (r.order.state) {
                    BrokerOrderState.FILLED, BrokerOrderState.PARTLY_FILLED -> "Filled: ${r.order.filledLots} ${r.order.ask.symbol} at ${r.order.averagePrice}."
                    BrokerOrderState.ACCEPTED -> "The order waits for its price."
                    BrokerOrderState.UNCERTAIN -> "There is no answer yet. FOT asks for the order and does not send it again."
                    BrokerOrderState.REJECTED, BrokerOrderState.CANCELLED -> "The order was not taken. ${r.order.note}"
                }
            }
        }
    }

    fun cancel(orderId: String) = act { it.cancel(orderId); null }
    fun close(positionId: String) = act { it.close(positionId) }

    /** Works while everything else waits. */
    fun stopAll() = stopWork.execute {
        val (broker, desk) = open()
        val left = desk.stopAll()
        show(broker, desk, emptyList())
        controller.publish { ticket = null; message = if (left.isEmpty()) "Orders are stopped and no order waits. Open positions stay open." else "Orders are stopped. ${left.size} order(s) are not confirmed as cancelled yet." }
    }

    fun allowAgain() = act { if (it.allowAgain()) null else "It could not be saved, so orders stay stopped." }
    fun countFromNow() = act { if (it.countFromNow()) null else "The value of the account is not known now." }

    /** Takes [limits] over, or says why not. */
    fun change(limits: OrderLimits) = act { it.change(limits) ?: "Your limits are saved." }

    fun newAccount(money: Double) = act { if (open().first.begin(money)) "A new paper account began." else "The new account could not be saved." }

    /** True when the market has a waiting order or a position, so the owner cannot take it out of the live list by mistake. */
    internal fun holds(symbol: String): Boolean = opened?.first?.openSymbols?.contains(symbol) == true

    private fun say(text: String) { message = text }

    /** What the shell says all the time. */
    val badge: String get() = view.let { v -> when { v?.stopped != null -> "PAPER · orders stopped"; v == null || v.positions.isEmpty() && v.waiting.isEmpty() -> "PAPER"; else -> "PAPER · ${v.positions.size} open, ${v.waiting.size} waiting" } }

    companion object {
        /** How often open orders and positions are looked at while the app is open. */
        const val LOOK_MS = 3_000L
        private const val PRICE_MS = 1_000L
        private const val CLOCK_VALID_MS = 10 * 60_000L
        private const val CATCH_UP_MS = 90_000L
        private const val SETTLE_MS = 2_000L
        private const val MINUTES_FOR_MS = 7L * 24 * 60 * 60_000
        private const val MAX_BARS = 12_000
        private const val LISTED = 50
        private const val OFF = "Paper trading is switched off in Settings, Paper trading and risk."
    }
}
