package com.fot.core.p23.omega.orders

import com.fot.core.autonomous.paper.SharedPaperRisk
import com.fot.core.p23.desk.AccountPoint
import com.fot.core.p23.marketdata.events.AccountSnapshot
import com.fot.core.p23.marketdata.events.BrokerOrderState
import com.fot.core.p23.storage.LineFile
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale
import kotlin.math.abs

/** What has to survive a restart. */
@Serializable
data class OrderBookState(
    val records: List<OrderRecord> = emptyList(),
    val limits: OrderLimits = OrderLimits(),
    /** Why no order may be sent, or null. Only the owner takes it away. */
    val stopped: String? = null,
    /** What each account was worth, and how low it had been. The key is the account. */
    val worth: Map<String, AccountPoint> = emptyMap(),
)

/** One line of the record that is never changed: what was asked, checked, sent, answered and decided. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class OrderLogLine(val atMs: Long, val what: String, @EncodeDefault(EncodeDefault.Mode.NEVER) val orderId: String = "", val text: String)

/** The result of a press on "Send". */
sealed interface SendResult {
    /** It left the app. [OrderRecord.state] says what became of it, and that can be "no answer yet". */
    class Sent(val order: OrderRecord) : SendResult
    class Stopped(val reasons: List<String>) : SendResult
}

/**
 * The orders of the owner at one broker. Every order passes [OrderGate], twice: when it is shown and when it is sent. It is saved
 * before it leaves, it is never sent a second time, and an order without an answer stops all others until the broker was asked for it.
 *
 * Nothing here is reachable for the AI, for research or for a replay (`tools/omega/check_orders.py`). Calls wait for the broker, so
 * they do not belong on the main thread.
 */
class OrderDesk(folder: File?, val broker: OrderBroker, private val nowMs: () -> Long, private val newId: () -> String) {
    private val name = "orders-${broker.mode.name.lowercase()}"
    private val store = folder?.let { P23JsonStore(File(it, "$name.json"), OrderBookState.serializer()) }
    private val log = LineFile(folder?.let { File(it, "$name.jsonl") })

    /** The last lines of the record, oldest first. */
    @Volatile var recent: List<OrderLogLine> = history().takeLast(RECENT)
        private set

    /** Why the saved orders could not be used or saved, or null. */
    @Volatile var warning: String? = null
        private set

    @Volatile var state: OrderBookState = OrderBookState()
        private set

    /** Set by the stop button before it waits for anything, so an order that is about to leave stays. */
    @Volatile private var halted: String? = null
    val stopped: String? get() = halted ?: state.stopped

    @Volatile var account: AccountSnapshot? = null
        private set
    @Volatile var positions: List<BrokerPosition>? = null
        private set
    @Volatile var closed: List<ClosedPosition>? = null
        private set
    /** What the broker has and FOT did not send, in words. */
    @Volatile var differences: List<String> = emptyList()
        private set

    /** True when everything at the broker was compared with the own list since the last connection. */
    @Volatile var compared = false
        private set
    private val closing = HashMap<String, Long>()
    private var savedWorth: AccountPoint? = null

    init {
        when (val got = store?.load()) {
            is StoreLoadResult.Loaded -> {
                state = got.value
                // The copy can be older than the last order.
                if (got.recoveredFromBackup) stopAtStart("The saved orders were damaged. An older copy is used. Look at the orders and positions first.")
            }
            is StoreLoadResult.Corrupt -> stopAtStart(if (got.newerSchema) "The orders were saved by a newer version of FOT." else "The saved orders were damaged and put aside. Look at the orders and positions first.")
            else -> Unit
        }
    }

    private fun stopAtStart(why: String) {
        warning = why
        save(state.copy(stopped = why), happened = true)
        write("STOP", "", why)
    }

    /** The orders of the account that is open now. */
    fun orders(): List<OrderRecord> = account?.let { a -> state.records.filter { it.accountId == a.accountId } }.orEmpty()

    // ---- Orders

    /** Checks [ask] and changes nothing. The ticket can be sent for a short time. */
    @Synchronized fun ticket(ask: OrderAsk): OrderTicket {
        refresh()
        return OrderTicket(newId(), ask, gate(ask), nowMs())
    }

    private fun gate(ask: OrderAsk): GateResult {
        val now = nowMs()
        return OrderGate.check(GateInput(
            ask, broker.mode, state.limits, now, stopped, compared, account, losses(), quiet { broker.quote(ask.symbol) }, quiet { broker.contract(ask.symbol) },
            { s -> quiet { broker.contract(s) } }, { a, b -> quiet { broker.rate(a, b) } }, quiet { broker.feePct(ask.symbol) }, positions, closed, orders(),
        ))
    }

    /** The largest size of [ask] that the limits allow now, or null when something for it is not known. */
    @Synchronized fun size(ask: OrderAsk): Double? {
        refresh()
        val a = account ?: return null
        val c = quiet { broker.contract(ask.symbol) } ?: return null
        val q = quiet { broker.quote(ask.symbol) } ?: return null
        val money = quiet { broker.rate(c.quoteCurrency, a.currency) } ?: return null
        val entry = ask.price ?: (if (ask.side == OrderSide.BUY) q.ask else q.bid).toDouble()
        val open = OrderGate.exposure(a.currency, positions, orders(), { s -> quiet { broker.contract(s) } }, { x, y -> quiet { broker.rate(x, y) } }) ?: return null
        return OrderGate.size(ask, state.limits, c, a.equity?.toDouble() ?: return null, entry, money, quiet { broker.feePct(ask.symbol) } ?: 0.0, open.values.sum(), open[ask.symbol] ?: 0.0)
    }

    /** Sends the order of [ticket], after the same checks with the prices of now. The owner pressed the button; nothing else calls this. */
    @Synchronized fun send(ticket: OrderTicket): SendResult {
        state.records.firstOrNull { it.id == ticket.id }?.let { return SendResult.Sent(it) }
        if (nowMs() - ticket.madeMs !in 0..TICKET_MS) return refuse(ticket, listOf("The check is older than ${TICKET_MS / 1000} seconds. Look at the order again."))
        refresh()
        val again = gate(ticket.ask)
        val at = account
        if (!again.allowed || at == null) return refuse(ticket, again.stops.map { "${it.name}: ${it.text}" })
        val order = OrderRecord(ticket.id, broker.mode, at.accountId, ticket.ask, nowMs())
        if (!save(state.copy(records = kept(state.records) + order))) return refuse(ticket, listOf("The order could not be saved, so it was not sent."))
        write("SEND", order.id, "${order.mode.label} ${order.accountId}: ${text(order.ask)}. Risk ${"%.2f".format(Locale.ROOT, again.risk ?: 0.0)} ${again.currency}.")
        val why = halted
        val answer = if (why != null) BrokerAnswer.Refused("Stopped before it was sent: $why") else ask { broker.send(order) }
        if (answer is BrokerAnswer.Refused) put(order, order.copy(state = BrokerOrderState.REJECTED, changedMs = nowMs(), note = answer.reason)) else hear(order.id, answer)
        refresh()
        return SendResult.Sent(state.records.first { it.id == order.id })
    }

    private fun refuse(t: OrderTicket, reasons: List<String>): SendResult {
        write("NOT SENT", t.id, "${text(t.ask)}. ${reasons.joinToString(" ")}")
        return SendResult.Stopped(reasons)
    }

    /** Takes in what the broker said about an order that is already saved. */
    private fun hear(id: String, answer: BrokerAnswer) {
        val before = state.records.firstOrNull { it.id == id } ?: return
        val now = nowMs()
        put(before, when (answer) {
            is BrokerAnswer.Known -> if (answer.order.clientOrderId == id) before.after(answer.order, now) else before
            // Right after sending, an order can still be on its way. It counts as not there only when enough time went by.
            BrokerAnswer.NotThere -> when {
                !before.working || now - before.sentMs < ON_ITS_WAY_MS -> before
                before.state == BrokerOrderState.UNCERTAIN -> before.copy(state = BrokerOrderState.REJECTED, changedMs = now, assumed = true, note = "The broker does not have it. It was not sent again.")
                else -> before.copy(state = BrokerOrderState.CANCELLED, changedMs = now, assumed = true, note = "The broker does not have it any more.")
            }
            // Neither says anything about the order itself.
            is BrokerAnswer.Refused -> before.copy(note = answer.reason)
            is BrokerAnswer.NoAnswer -> before.copy(note = answer.reason)
        })
    }

    private fun put(before: OrderRecord, after: OrderRecord) {
        if (after == before) return
        save(state.copy(records = state.records.map { if (it.id == after.id) after else it }), happened = true)
        if (after.state != before.state || after.filledLots != before.filledLots) {
            write(after.state.name, after.id, "${after.filledLots} of ${after.ask.lots} filled${after.averagePrice?.let { " at $it" }.orEmpty()}. ${after.note}".trim())
        }
    }

    /** Takes back an order that is not filled yet. It never closes a position, and until the broker confirms it the order can still be filled. */
    @Synchronized fun cancel(id: String) {
        askToCancel(id)
        refresh()
    }

    private fun askToCancel(id: String) {
        val order = state.records.firstOrNull { it.id == id && it.working } ?: return
        if (order.cancelAskedMs == null) {
            write("CANCEL ASKED", id, text(order.ask))
            put(order, order.copy(cancelAskedMs = nowMs()))
        }
        hear(id, ask { broker.cancel(id) })
    }

    /**
     * Closes one position at the price of now. It is allowed while orders are stopped, because it makes the risk smaller. Null when the
     * broker took it, else why not.
     */
    @Synchronized fun close(positionId: String): String? {
        val now = nowMs()
        val p = positions?.firstOrNull { it.id == positionId } ?: return "This position is not open any more."
        closing[positionId]?.let { if (now - it < ON_ITS_WAY_MS) return "It is being closed already. FOT asks the broker for the result." }
        closing[positionId] = now
        write("CLOSE ASKED", p.orderId.orEmpty(), "${p.side.label} ${p.lots} ${p.symbol}")
        return when (val answer = ask { broker.close(positionId) }) {
            is BrokerAnswer.Refused -> {
                closing -= positionId
                write("NOT CLOSED", p.orderId.orEmpty(), answer.reason)
                answer.reason
            }
            is BrokerAnswer.NoAnswer -> { refresh(); "${answer.reason} The position may still be open." }
            else -> { refresh(); null }
        }
    }

    /**
     * The stop button. First nothing new can be sent, even while another call waits for the broker, then every waiting order is cancelled.
     * Positions stay open with their stop. Gives the orders that the broker did not confirm as cancelled.
     */
    fun stopAll(why: String = "The owner pressed stop."): List<OrderRecord> {
        halted = why
        return synchronized(this) {
            val saved = save(state.copy(stopped = why), happened = true)
            write("STOP", "", why + if (saved) "" else " It could not be saved and counts until the app ends.")
            orders().filter { it.working }.forEach { askToCancel(it.id) }
            refresh()
            orders().filter { it.working }
        }
    }

    /** The owner allows orders again. False when that could not be saved; then they stay stopped. */
    @Synchronized fun allowAgain(): Boolean {
        if (!save(state.copy(stopped = null))) return false
        halted = null
        warning = null
        write("ALLOWED AGAIN", "", "The owner allowed orders again.")
        return true
    }

    /** Null when the new limits are used, else why they are not. */
    @Synchronized fun change(limits: OrderLimits): String? {
        limits.problems().firstOrNull()?.let { return it }
        if (!save(state.copy(limits = limits))) return "The limits could not be saved."
        write("LIMITS", "", limits.toString())
        return null
    }

    /** After a large loss only the owner starts a new count, from what the account is worth now. */
    @Synchronized fun countFromNow(): Boolean {
        val a = account ?: return false
        val worth = a.equity?.toDouble()?.takeIf { it.isFinite() && it > 0 } ?: return false
        if (!save(state.copy(worth = state.worth + (a.accountId to AccountPoint(nowMs(), worth))))) return false
        write("NEW COUNT", "", "The owner counts losses from ${"%.2f".format(Locale.ROOT, worth)} ${a.currency}.")
        return true
    }

    // ---- The broker

    /** The connection was lost. Until everything was compared again, nothing is sent. */
    @Synchronized fun offline() { forget() }

    private fun forget() { compared = false; account = null; positions = null; closed = null }

    /** Asks the broker for its account, orders and positions, and compares them with the own list. */
    @Synchronized fun refresh() {
        val a = quiet { broker.account() }?.takeIf { it.head.usable && it.accountId.isNotBlank() }
        val book = if (a == null) null else quiet { broker.book() }
        if (a == null || book == null) return forget()
        account = a; positions = book.positions; closed = book.closed
        count(a)
        val mine = orders().associateBy { it.id }
        book.orders.forEach { u -> if (u.clientOrderId in mine) hear(u.clientOrderId, BrokerAnswer.Known(u)) }
        val listed = book.orders.mapTo(HashSet()) { it.clientOrderId }
        orders().filter { it.working && it.id !in listed }.forEach { hear(it.id, ask { broker.find(it.id) }) }
        // An order that the owner wants gone, or that turned up after the stop, is cancelled as often as needed.
        orders().filter { it.working && (it.cancelAskedMs != null || stopped != null) }.forEach { askToCancel(it.id) }
        closing.keys.retainAll(book.positions.mapTo(HashSet()) { it.id })
        val was = differences.toSet()
        differences = book.positions.filter { it.orderId !in mine }.map { "${it.side.label} ${it.lots} ${it.symbol} was not opened by FOT on this phone." } +
            book.orders.filter { it.clientOrderId !in mine && !it.state.final }.map { "An order that FOT on this phone did not send waits at the broker." }
        differences.filter { it !in was }.forEach { write("DIFFERENCE", "", it) }
        compared = true
    }

    /** Follows what the account is worth. Saved only when a number that a limit needs moved enough; a value changes all the time. */
    private fun count(a: AccountSnapshot) {
        val worth = a.equity?.toDouble()?.takeIf { it.isFinite() && it > 0 } ?: return
        val before = state.worth[a.accountId]
        val next = before?.next(maxOf(nowMs(), before.timeMs), worth, state.limits.drawdownPct) ?: AccountPoint(nowMs(), worth)
        val all = state.copy(worth = state.worth + (a.accountId to next))
        val old = savedWorth ?: before
        fun numbers(p: AccountPoint) = listOf(p.dayStart, p.dayLow, p.weekStart, p.weekLow, p.peak, p.peakLow)
        if (old == null || AccountPoint.dayOf(next.timeMs) != AccountPoint.dayOf(old.timeMs) || numbers(next).zip(numbers(old)).any { (x, y) -> abs(x - y) > worth * WORTH_STEP }) {
            save(all, happened = true)
            savedWorth = next
        } else state = all
    }

    /** The record of everything, oldest first, read from the storage. */
    fun history(): List<OrderLogLine> = log.lines().mapNotNull { runCatching { JSON.decodeFromString(OrderLogLine.serializer(), it) }.getOrNull() }

    /** What the account lost today, this week and from its highest value, or null while it is not known. */
    fun losses(): SharedPaperRisk? = account?.let { state.worth[it.accountId] }?.riskAt(nowMs())

    // ---- Helpers

    private fun ask(question: () -> BrokerAnswer): BrokerAnswer = try { question() } catch (e: Exception) { BrokerAnswer.NoAnswer("The broker did not answer (${e.javaClass.simpleName}).") }

    /** What cannot be read is not known, and what is not known stops an order. */
    private fun <T> quiet(question: () -> T?): T? = try { question() } catch (_: Exception) { null }

    /** What [happened] counts even when it cannot be saved. What is only planned does not. */
    private fun save(next: OrderBookState, happened: Boolean = false): Boolean {
        val ok = store == null || store.save(next)
        if (ok || happened) state = next
        if (!ok) warning = "The orders could not be saved: ${store?.lastSaveWarning}"
        return ok
    }

    private fun write(what: String, id: String, text: String) {
        val line = OrderLogLine(nowMs(), what, id, text)
        if (!log.add(listOf(JSON.encodeToString(OrderLogLine.serializer(), line)))) warning = "The record of the orders could not be written."
        recent = (recent + line).takeLast(RECENT)
    }

    /** Room for one more. An order that is not over is never dropped. */
    private fun kept(all: List<OrderRecord>): List<OrderRecord> {
        if (all.size < KEEP) return all
        val old = all.filterNot { it.working }.sortedBy { it.sentMs }.take(all.size - KEEP + 1).mapTo(HashSet()) { it.id }
        return all.filterNot { it.id in old }
    }

    companion object {
        /** After this time the prices of a ticket are too old to decide with. */
        const val TICKET_MS = 30_000L
        /** So long an order can be on its way to the broker without being in its list. */
        const val ON_ITS_WAY_MS = 60_000L
        private const val WORTH_STEP = 0.0005
        private const val KEEP = 500
        private const val RECENT = 100
        private val JSON = Json { ignoreUnknownKeys = true }

        fun text(a: OrderAsk) = "${a.kind.label} ${a.side.label.lowercase()} ${a.lots} ${a.symbol}${a.price?.let { " at $it" }.orEmpty()}, stop ${a.stop}, target ${a.target}"
    }
}
