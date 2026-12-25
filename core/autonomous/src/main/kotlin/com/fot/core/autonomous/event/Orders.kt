package com.fot.core.autonomous.event

enum class OrderType { MARKET, LIMIT, STOP, STOP_LIMIT }

/** How long an order works. IOC takes what is there now, FOK everything or nothing, GTD until a time. */
enum class TimeInForce { GTC, IOC, FOK, GTD }

/**
 * Exits that the exchange places when the entry fills. The stop is a distance in ticks or in percent of the
 * entry price; the target is one of these too, or a multiple of the stop distance.
 */
data class Bracket(val stopTicks: Double? = null, val stopPct: Double? = null, val targetTicks: Double? = null, val targetPct: Double? = null, val targetR: Double? = null,
                   /** A stop at a fixed price, but at least [leastTicks] away from the entry. */
                   val stopAt: Long? = null, val leastTicks: Double? = null) {
    init {
        require(listOfNotNull(stopTicks, stopPct, stopAt).size == 1) { "A bracket needs one stop." }
        require(stopAt == null || stopAt > 0) { "The price of the stop must be positive." }
        require((stopAt == null) == (leastTicks == null)) { "A stop at a price needs its shortest distance, and no other stop has one." }
        require(listOfNotNull(targetTicks, targetPct, targetR).size <= 1) { "A bracket has one target at most." }
        require(listOfNotNull(stopTicks, stopPct, targetTicks, targetPct, targetR, leastTicks).all { it.isFinite() && it > 0.0 }) { "Distances must be positive." }
    }

    internal fun stop(side: Side, entry: Long): Long = Math.round(entry - side.sign * distance(side, entry))

    internal fun target(side: Side, entry: Long): Long? {
        val d = targetTicks ?: targetPct?.let { entry * it / 100.0 } ?: targetR?.let { it * distance(side, entry) } ?: return null
        return Math.round(entry + side.sign * d)
    }

    private fun distance(side: Side, entry: Long): Double = stopAt?.let { maxOf(side.sign * (entry - it).toDouble(), leastTicks!!) } ?: stopTicks ?: (entry * stopPct!! / 100.0)
}

data class OrderRequest(
    val id: String,
    val side: Side,
    val type: OrderType,
    val lots: Long,
    val limit: Long? = null,
    val trigger: Long? = null,
    val tif: TimeInForce = TimeInForce.GTC,
    val postOnly: Boolean = false,
    /** Closes a position and never opens or turns one. */
    val reduceOnly: Boolean = false,
    val expiresUs: Long? = null,
    /** Orders with the same group replace each other: what one fills, the others lose. */
    val group: String? = null,
    val bracket: Bracket? = null,
    val tag: String = "",
) {
    /** Why the order makes no sense, or null. */
    fun problem(): String? = when {
        id.isBlank() -> "An order needs an ID."
        lots <= 0 -> "The amount must be positive."
        (type == OrderType.LIMIT || type == OrderType.STOP_LIMIT) != (limit != null) -> "A limit price belongs to a limit order."
        (type == OrderType.STOP || type == OrderType.STOP_LIMIT) != (trigger != null) -> "A trigger price belongs to a stop order."
        (limit != null && limit <= 0) || (trigger != null && trigger <= 0) -> "Prices must be positive."
        (tif == TimeInForce.GTD) != (expiresUs != null) -> "An end time belongs to GTD."
        postOnly && (type != OrderType.LIMIT || tif == TimeInForce.IOC || tif == TimeInForce.FOK) -> "Only a resting limit order can be post-only."
        type != OrderType.LIMIT && tif == TimeInForce.FOK -> "FOK needs a limit order."
        bracket != null && reduceOnly -> "A closing order has no bracket."
        else -> null
    }
}

enum class OrderStatus(val finished: Boolean = false, internal val working: Boolean = false) {
    CREATED, DENIED(true), SENT, REJECTED(true), WORKING(working = true), TRIGGERED(working = true), PARTLY_FILLED(working = true),
    CANCEL_SENT, CHANGE_SENT, FILLED(true), CANCELED(true), EXPIRED(true)
}

/** What happened to an order. [atUs] is the time at the exchange, or at the device for DENIED and SENT. */
sealed interface OrderEvent {
    val atUs: Long

    /** A risk rule of this device stopped it; it never left. */
    data class Denied(override val atUs: Long, val reason: String) : OrderEvent
    data class Sent(override val atUs: Long) : OrderEvent
    data class Rejected(override val atUs: Long, val reason: String) : OrderEvent
    data class Accepted(override val atUs: Long) : OrderEvent
    data class Triggered(override val atUs: Long, val ticks: Long) : OrderEvent
    data class CancelSent(override val atUs: Long) : OrderEvent
    data class ChangeSent(override val atUs: Long) : OrderEvent
    data class RequestRefused(override val atUs: Long, val reason: String, val cancel: Boolean) : OrderEvent
    /** The order has new values. [asked] is false when the exchange did it, because another order of the group was filled. */
    data class Changed(override val atUs: Long, val lots: Long, val limit: Long?, val trigger: Long?, val asked: Boolean) : OrderEvent
    data class Filled(override val atUs: Long, val ticks: Long, val lots: Long, val maker: Boolean, val fee: Double, val why: String) : OrderEvent
    data class Canceled(override val atUs: Long, val reason: String) : OrderEvent
    data class Expired(override val atUs: Long) : OrderEvent
}

class IllegalOrderEvent(status: OrderStatus, event: OrderEvent) : IllegalStateException("${event::class.simpleName} cannot follow $status.")

/** An order as the sum of its events. The same events always give the same order. */
class Order(val request: OrderRequest) {
    private val log = ArrayList<OrderEvent>()
    val events: List<OrderEvent> get() = log
    private var state = OrderStatus.CREATED
    // Requests that are on their way. Fills and other news can arrive before their answers.
    private var cancels = 0
    private var changes = 0
    val status: OrderStatus get() = if (state.finished) state else if (cancels > 0) OrderStatus.CANCEL_SENT else if (changes > 0) OrderStatus.CHANGE_SENT else state
    var lots = request.lots
        private set
    var limit = request.limit
        private set
    var trigger = request.trigger
        private set
    var filledLots = 0L
        private set
    /** Ticks times lots of all fills. */
    var value = 0L
        private set
    var fees = 0.0
        private set
    val id: String get() = request.id
    val side: Side get() = request.side
    val openLots: Long get() = lots - filledLots
    val averageTicks: Double? get() = if (filledLots == 0L) null else value.toDouble() / filledLots

    fun apply(e: OrderEvent) {
        fun needs(ok: Boolean) { if (!ok) throw IllegalOrderEvent(status, e) }
        when (e) {
            is OrderEvent.Denied -> { needs(state == OrderStatus.CREATED); state = OrderStatus.DENIED }
            is OrderEvent.Sent -> { needs(state == OrderStatus.CREATED); state = OrderStatus.SENT }
            is OrderEvent.Rejected -> { needs(state == OrderStatus.SENT); state = OrderStatus.REJECTED }
            is OrderEvent.Accepted -> { needs(state == OrderStatus.SENT); state = OrderStatus.WORKING }
            is OrderEvent.Triggered -> { needs(state == OrderStatus.WORKING); state = OrderStatus.TRIGGERED }
            is OrderEvent.CancelSent -> { needs(state == OrderStatus.SENT || state.working); cancels++ }
            is OrderEvent.ChangeSent -> { needs(state == OrderStatus.SENT || state.working); changes++ }
            is OrderEvent.RequestRefused -> if (e.cancel) { needs(cancels > 0); cancels-- } else { needs(changes > 0); changes-- }
            is OrderEvent.Changed -> {
                needs(state.working && (!e.asked || changes > 0) && e.lots > filledLots)
                if (e.asked) changes--
                lots = e.lots; limit = e.limit; trigger = e.trigger
            }
            is OrderEvent.Filled -> {
                needs(state.working && e.lots in 1..openLots)
                filledLots += e.lots
                value = Math.addExact(value, Math.multiplyExact(e.ticks, e.lots))
                fees += e.fee
                state = if (openLots == 0L) OrderStatus.FILLED else OrderStatus.PARTLY_FILLED
            }
            is OrderEvent.Canceled -> { needs(state.working); state = OrderStatus.CANCELED }
            is OrderEvent.Expired -> { needs(state.working); state = OrderStatus.EXPIRED }
        }
        log += e
    }

    companion object {
        fun replay(request: OrderRequest, events: List<OrderEvent>) = Order(request).also { o -> events.forEach(o::apply) }
    }
}

/** One netted position and its money. The cash is exact: ticks times lots of everything bought and sold. */
class PositionBook(private val spec: InstrumentSpec) {
    var lots = 0L
        private set
    /** Money of all fills in ticks times lots: minus for buys, plus for sells. */
    var cash = 0L
        private set
    var averageTicks = 0.0
        private set
    var realized = 0.0
        private set
    var fees = 0.0
        private set
    var funding = 0.0
        private set

    fun fill(side: Side, ticks: Long, filled: Long, fee: Double) {
        val signed = side.sign * filled
        cash = Math.subtractExact(cash, Math.multiplyExact(ticks, signed))
        fees += fee
        val closing = if (lots != 0L && (lots > 0) != (signed > 0)) minOf(filled, Math.abs(lots)) else 0L
        if (closing > 0) realized += (ticks - averageTicks) * closing * java.lang.Long.signum(lots) * spec.unit
        val opening = filled - closing
        val after = lots + signed
        if (opening > 0) {
            val kept = Math.abs(after) - opening
            averageTicks = (averageTicks * kept + ticks.toDouble() * opening) / Math.abs(after)
        }
        lots = after
        if (after == 0L) averageTicks = 0.0
    }

    fun fund(ratePct: Double, mark: Long): Double {
        val paid = lots * mark.toDouble() * spec.unit * ratePct / 100.0
        paid(paid)
        return paid
    }

    /** Funding that the exchange booked; negative when it was received. */
    fun paid(amount: Double) { funding += amount }

    fun unrealized(mark: Long): Double = (mark - averageTicks) * lots * spec.unit

    /** Result after fees and funding with the position valued at [mark]. */
    fun result(mark: Long): Double = (cash + lots.toDouble() * mark) * spec.unit - fees - funding

    /** Realized and open result must equal the money that changed hands. Returns the difference in money. */
    fun imbalance(mark: Long): Double = Math.abs(realized + unrealized(mark) - (cash + lots.toDouble() * mark) * spec.unit)
}
