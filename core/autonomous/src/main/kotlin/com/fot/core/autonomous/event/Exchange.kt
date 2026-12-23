package com.fot.core.autonomous.event

/** Which data decides the fills, and what a result from it can and cannot say. */
enum class Fidelity(val text: String) {
    BARS("Fills come from bars. The order of the prices inside a bar is unknown, so the worse one is taken. Spread and order book are assumptions."),
    TRADES("Fills come from single trades. Spread and order book are unknown: a resting order fills only when a trade goes through its price."),
    QUOTES("Fills come from the best bid and ask. Deeper levels are unknown, and the place in the waiting line is an estimate."),
    DEPTH("Fills come from the levels that the source showed. The place in the waiting line is an estimate, because single orders are not known."),
}

/**
 * What the simulation assumes. [halfSpreadPct] and [slippagePct] worsen every fill that takes a price.
 * [candleRules] follows the candle engine: a limit order fills when its price is touched, gets the open of a bar
 * that opens beyond it, and pays spread and slippage too.
 */
data class Assumptions(
    val fidelity: Fidelity,
    val orderLatencyUs: Long = 0,
    val reportLatencyUs: Long = 0,
    val dataLatencyUs: Long = 0,
    val halfSpreadPct: Double = 0.0,
    val slippagePct: Double = 0.0,
    /** The most of a bar's or a trade's amount that own orders can get; null fills bars without a limit. */
    val volumeShare: Double? = null,
    /** An order that arrives this soon after the open of a bar still gets the open. */
    val openGraceUs: Long = 1_000_000,
    val candleRules: Boolean = false,
) {
    init {
        require(orderLatencyUs >= 0 && reportLatencyUs >= 0 && dataLatencyUs >= 0 && openGraceUs >= 0) { "Delays cannot be negative." }
        require(halfSpreadPct.isFinite() && halfSpreadPct in 0.0..50.0 && slippagePct.isFinite() && slippagePct in 0.0..50.0) { "Costs must be between 0 and 50 percent." }
        require(volumeShare == null || volumeShare > 0.0 && volumeShare <= 1.0) { "The share of the volume must be above 0 and at most 1." }
    }

    internal val costPct: Double get() = ((1.0 + halfSpreadPct / 100.0) * (1.0 + slippagePct / 100.0) - 1.0) * 100.0
}

/** What the exchange tells the device. [opened] is set when the exchange itself placed the order, as an exit of a bracket. */
class Report(val orderId: String, val event: OrderEvent, val opened: OrderRequest? = null)

/**
 * The exchange side of the simulation. It knows orders only after they arrived and never looks at an event
 * before its time. It has no access to a real exchange.
 */
class Exchange(private val spec: InstrumentSpec, private val a: Assumptions, private val funded: (FundingTick, Double) -> Unit = { _, _ -> }, private val report: (Report) -> Unit) {
    private enum class Phase { WAITS_FOR_TRIGGER, TAKES, NEW_LIMIT, RESTS }

    private class Live(val r: OrderRequest, val arrivedUs: Long) {
        var lots = r.lots
        var filled = 0L
        var limit = r.limit
        var trigger = r.trigger
        var phase = when (r.type) {
            OrderType.MARKET -> Phase.TAKES
            OrderType.LIMIT -> Phase.NEW_LIMIT
            else -> Phase.WAITS_FOR_TRIGGER
        }
        /** Lots of others that are filled before this order; null while nobody can know. */
        var ahead: Long? = null
        var open = true
        val left: Long get() = lots - filled
        val side: Side get() = r.side
        /** [ticks] is at the limit or better for this order. */
        fun allows(ticks: Long) = limit!!.let { side.sign * (it - ticks) >= 0 }
        fun through(ticks: Long) = limit!!.let { side.sign * (it - ticks) > 0 }
        fun triggers(ticks: Long) = trigger!!.let { side.sign * (ticks - it) >= 0 }
    }

    private class Shown(var lots: Long, var taken: Long)

    private val orders = LinkedHashMap<String, Live>()
    private val known = HashSet<String>()
    private val taken = HashMap<Pair<Side, Long>, Shown>()
    val position = PositionBook(spec)
    val book = OrderBook()
    var last: Long? = null
        private set
    var unclearBars = 0
        private set
    private val usesBook = a.fidelity == Fidelity.QUOTES || a.fidelity == Fidelity.DEPTH
    private val barShare = a.volumeShare

    /** The price at which a position is valued: the middle of the book, else the last price. */
    val mark: Long? get() {
        val b = book.bestBid
        val s = book.bestAsk
        return if (usesBook && b != null && s != null) (b + s) / 2 else last
    }

    // ---- What the device asks for ----

    fun submit(now: Long, r: OrderRequest) {
        val wrong = when {
            !known.add(r.id) -> "This order ID was used before."
            r.problem() != null -> r.problem()
            r.expiresUs != null && r.expiresUs <= now -> "The end time has passed."
            r.reduceOnly && !reduces(r.side) -> "There is no position to close."
            r.postOnly && crosses(r) -> "The order would take a price at once."
            else -> null
        }
        if (wrong != null) return tell(r.id, OrderEvent.Rejected(now, wrong))
        val o = Live(r, now)
        orders[r.id] = o
        tell(r.id, OrderEvent.Accepted(now))
        if (o.phase == Phase.WAITS_FOR_TRIGGER) last?.let { if (a.fidelity != Fidelity.BARS && o.triggers(it)) trigger(o, now, it) }
        if (usesBook) meetBook(o, now) else restIfAway(o)
    }

    /** Without a book the last price tells whether a new limit order takes or waits. */
    private fun restIfAway(o: Live) {
        if (o.phase != Phase.NEW_LIMIT || o.r.tif == TimeInForce.IOC || o.r.tif == TimeInForce.FOK) return
        if (last?.let { !o.allows(it) } == true) o.phase = Phase.RESTS
    }

    fun cancel(now: Long, id: String) {
        val o = orders[id] ?: return tell(id, OrderEvent.RequestRefused(now, "The order is not open.", cancel = true))
        cancel(o, now, "You canceled it.")
    }

    fun change(now: Long, id: String, lots: Long, limit: Long?, trigger: Long?) {
        val o = orders[id] ?: return tell(id, OrderEvent.RequestRefused(now, "The order is not open.", cancel = false))
        val wrong = when {
            lots <= o.filled -> "The new amount is already filled."
            (limit == null) != (o.limit == null) || (limit ?: 1) <= 0 -> "The limit price does not fit the order."
            (trigger == null) != (o.trigger == null) || (trigger ?: 1) <= 0 -> "The trigger price does not fit the order."
            trigger != o.trigger && o.phase != Phase.WAITS_FOR_TRIGGER -> "The order is already triggered."
            o.r.postOnly && limit != o.limit && crosses(o.r.copy(limit = limit)) -> "The order would take a price at once."
            else -> null
        }
        if (wrong != null) return tell(id, OrderEvent.RequestRefused(now, wrong, cancel = false))
        // Another price or a larger amount goes to the end of the waiting line.
        if (o.phase == Phase.RESTS && (limit != o.limit || lots > o.lots)) { o.phase = Phase.NEW_LIMIT; o.ahead = null }
        o.lots = lots; o.limit = limit; o.trigger = trigger
        tell(id, OrderEvent.Changed(now, lots, limit, trigger, asked = true))
        if (usesBook) meetBook(o, now) else restIfAway(o)
    }

    // ---- What the market does ----

    fun on(e: MarketEvent) {
        val from = if (e is BarTick) e.openUs else e.eventUs
        for (o in all()) if (o.r.expiresUs != null && o.r.expiresUs <= from) expire(o, o.r.expiresUs)
        when (e) {
            is BarTick -> if (a.fidelity == Fidelity.BARS) bar(e)
            is TradeTick -> if (a.fidelity != Fidelity.BARS) trade(e)
            is QuoteTick -> if (a.fidelity == Fidelity.QUOTES) { book.apply(e); bookChanged(e.eventUs) }
            is DepthSnapshot -> if (a.fidelity == Fidelity.DEPTH) { book.apply(e); bookChanged(e.eventUs) }
            is DepthUpdate -> if (a.fidelity == Fidelity.DEPTH && book.apply(e)) bookChanged(e.eventUs)
            is FundingTick -> if (position.lots != 0L) funded(e, position.fund(e.ratePct, e.mark))
        }
        for (o in all()) if (o.r.expiresUs != null && o.r.expiresUs <= e.eventUs) expire(o, o.r.expiresUs)
    }

    private fun bar(e: BarTick) {
        var room = barShare?.let { (e.lots * it).toLong() } ?: Long.MAX_VALUE
        fun get(o: Live, at: Long, ticks: Long, maker: Boolean, why: String) {
            val before = o.filled
            fill(o, at, ticks, minOf(o.left, room), maker, why)
            if (room != Long.MAX_VALUE) room -= o.filled - before
        }
        val there = all().filter { it.arrivedUs <= e.openUs + a.openGraceUs }
        last = e.open

        // The open is one certain price.
        for (o in there) {
            if (!o.open) continue
            val at = maxOf(e.openUs, o.arrivedUs)
            if (o.phase == Phase.WAITS_FOR_TRIGGER && o.triggers(e.open)) trigger(o, at, e.open)
            when (o.phase) {
                Phase.WAITS_FOR_TRIGGER -> Unit
                Phase.TAKES -> get(o, at, taking(o, e.open), false, "OPEN")
                Phase.NEW_LIMIT -> {
                    if (o.allows(e.open) && !(o.r.tif == TimeInForce.FOK && o.left > room)) get(o, at, taking(o, e.open), false, "OPEN")
                    settleNew(o, at)
                }
                Phase.RESTS -> if (a.candleRules && o.allows(e.open)) get(o, at, worse(e.open, o.side, a.costPct), true, "OPEN")
                else if (o.through(e.open)) get(o, at, o.limit!!, true, "LIMIT")
            }
        }

        // Inside the bar only the range is known. Stops come first: that is the worse order of the prices.
        fun inside(o: Live) = o.open && (o.r.expiresUs == null || o.r.expiresUs >= e.eventUs)
        fun touched(o: Live) = o.limit != null && (if (a.candleRules) o.allows(e.low) && o.side == Side.BUY || o.allows(e.high) && o.side == Side.SELL
            else o.through(e.low) && o.side == Side.BUY || o.through(e.high) && o.side == Side.SELL)
        val limits = all().filter { it.phase == Phase.RESTS && (it in there || it.arrivedUs == OPENED) }
        fun stops() {
            var again = true
            while (again) {
                again = false
                for (o in all()) {
                    if (!inside(o) || o.phase != Phase.WAITS_FOR_TRIGGER || o !in there && o.arrivedUs != OPENED) continue
                    if (!o.triggers(if (o.side == Side.BUY) e.high else e.low)) continue
                    val unclear = o.r.group != null && limits.any { it.open && it.r.group == o.r.group && touched(it) }
                    if (unclear) unclearBars++
                    val price = o.trigger!!
                    trigger(o, e.eventUs, price)
                    if (o.limit == null || o.allows(price)) get(o, e.eventUs, taking(o, price), false, if (unclear) "TRIGGER, ORDER IN BAR UNKNOWN" else "TRIGGER")
                    if (o.open && o.phase == Phase.NEW_LIMIT) settleNew(o, e.eventUs)
                    again = true
                }
            }
        }
        stops()
        for (o in limits) if (inside(o) && touched(o)) {
            get(o, e.eventUs, if (a.candleRules) worse(o.limit!!, o.side, a.costPct) else o.limit!!, true, "LIMIT")
            stops()
        }
        last = e.close
        for (o in all()) if (o.arrivedUs == OPENED && o.phase == Phase.NEW_LIMIT) o.phase = Phase.RESTS
    }

    private fun trade(e: TradeTick) {
        last = e.ticks
        val lots = (e.lots * (a.volumeShare ?: 1.0)).toLong()
        var own = 0L
        fun get(o: Live, ticks: Long, room: Long, maker: Boolean, why: String) {
            val before = o.filled
            fill(o, e.eventUs, ticks, minOf(o.left, room), maker, why)
            own += o.filled - before
        }
        for (o in all()) {
            if (!o.open) continue
            when (o.phase) {
                Phase.WAITS_FOR_TRIGGER -> if (o.triggers(e.ticks)) {
                    trigger(o, e.eventUs, e.ticks)
                    // This trade is over. The order gets the next one, or the book.
                    if (usesBook) meetBook(o, e.eventUs) else restIfAway(o)
                }
                Phase.TAKES -> if (!usesBook) get(o, taking(o, e.ticks), lots - own, false, "TRADE")
                Phase.NEW_LIMIT -> if (!usesBook) {
                    if (o.allows(e.ticks) && !(o.r.tif == TimeInForce.FOK && o.left > lots - own)) get(o, taking(o, e.ticks), lots - own, false, "TRADE")
                    settleNew(o, e.eventUs)
                }
                Phase.RESTS -> if (o.through(e.ticks)) {
                    o.ahead = 0
                    get(o, o.limit!!, lots - own, true, "TRADED THROUGH")
                } else if (o.limit == e.ticks && e.taker != o.side) {
                    val ahead = o.ahead
                    if (a.candleRules) get(o, o.limit!!, lots - own, true, "LIMIT")
                    else if (ahead != null) {
                        o.ahead = maxOf(0, ahead - e.lots)
                        get(o, o.limit!!, lots - ahead - own, true, "QUEUE")
                    }
                }
            }
        }
    }

    private fun bookChanged(now: Long) {
        if (!book.ready) return
        for (o in all()) {
            if (!o.open) continue
            // A quote triggers a stop too: a stop that waits for a trade could come too late.
            if (o.phase == Phase.WAITS_FOR_TRIGGER) (if (o.side == Side.BUY) book.bestAsk else book.bestBid)?.let { if (o.triggers(it)) trigger(o, now, it) }
            meetBook(o, now)
        }
    }

    // ---- The order book ----

    private fun available(side: Side, ticks: Long, shown: Long): Long {
        if (shown == 0L) return Long.MAX_VALUE // The source names prices only.
        val s = taken.getOrPut(side to ticks) { Shown(shown, 0) }
        if (s.lots != shown) { s.lots = shown; s.taken = 0 }
        return shown - s.taken
    }

    private fun meetBook(o: Live, now: Long) {
        if (!book.ready || !o.open || o.phase == Phase.WAITS_FOR_TRIGGER) return
        val resting = o.phase == Phase.RESTS
        val levels = book.against(o.side)
        if (o.r.tif == TimeInForce.FOK) {
            var sum = 0L
            for ((p, q) in levels) { if (!o.allows(p) || sum >= o.left) break; sum = if (q == 0L) Long.MAX_VALUE else sum + available(o.side, p, q) }
            if (sum < o.left) return cancel(o, now, "The whole amount was not there.")
        }
        for ((p, q) in levels) {
            if (!o.open || o.limit != null && !o.allows(p)) break
            val lots = minOf(o.left, available(o.side, p, q))
            if (lots <= 0) continue
            // Others come to a resting order, so it gets its own price.
            fill(o, now, if (resting) o.limit!! else taking(o, p), lots, resting, if (resting) "CROSSED" else "BOOK")
            taken[o.side to p]?.let { it.taken += lots }
        }
        if (!o.open) return
        if (o.phase == Phase.TAKES) return cancel(o, now, "The visible book was too thin for the rest.")
        settleNew(o, now)
        if (!o.open) return
        // Without amounts in the source nobody knows the waiting line.
        val best = if (o.side == Side.BUY) book.bestBid else book.bestAsk
        if (best != null && book.lotsAt(o.side, best) == 0L) o.ahead = null
        // Others can leave the line in front, but nobody new gets in front.
        else book.lotsAt(o.side, o.limit!!)?.let { o.ahead = minOf(o.ahead ?: it, it) }
    }

    private fun crosses(r: OrderRequest): Boolean {
        val limit = r.limit ?: return false
        if (usesBook) return (if (r.side == Side.BUY) book.bestAsk else book.bestBid)?.let { r.side.sign * (limit - it) >= 0 } == true
        return last?.let { r.side.sign * (limit - it) > 0 } == true
    }

    // ---- Orders ----

    private fun all() = orders.values.toList()

    private fun reduces(side: Side) = position.lots != 0L && (position.lots > 0) == (side == Side.SELL)

    /** The price for an order that takes: with the assumed costs, but never worse than its limit. */
    private fun taking(o: Live, ticks: Long): Long {
        val p = worse(ticks, o.side, a.costPct)
        val l = o.limit ?: return p
        return if (a.candleRules) p else if (o.side == Side.BUY) minOf(p, l) else maxOf(p, l)
    }

    /** A limit order that has met its first price either rests or ends. */
    private fun settleNew(o: Live, now: Long) {
        if (!o.open || o.phase != Phase.NEW_LIMIT) return
        if (o.r.tif == TimeInForce.IOC) cancel(o, now, "The rest could not be filled at once.")
        else if (o.r.tif == TimeInForce.FOK) cancel(o, now, "The whole amount was not there.")
        else o.phase = Phase.RESTS
    }

    private fun trigger(o: Live, now: Long, ticks: Long) {
        o.phase = if (o.limit == null) Phase.TAKES else Phase.NEW_LIMIT
        tell(o.r.id, OrderEvent.Triggered(now, ticks))
    }

    private fun fill(o: Live, now: Long, ticks: Long, wanted: Long, maker: Boolean, why: String) {
        val lots = if (o.r.reduceOnly) minOf(wanted, if (reduces(o.side)) Math.abs(position.lots) else 0L) else wanted
        if (lots <= 0 || !o.open) return
        val price = maxOf(1L, ticks)
        val fee = price.toDouble() * lots * spec.unit * (if (maker) spec.makerFeePct else spec.takerFeePct) / 100.0
        o.filled += lots
        position.fill(o.side, price, lots, fee)
        tell(o.r.id, OrderEvent.Filled(now, price, lots, maker, fee, why))
        if (o.left == 0L) { o.open = false; orders.remove(o.r.id) }
        o.r.group?.let { g ->
            for (other in all()) if (other !== o && other.r.group == g) {
                if (other.left <= lots) cancel(other, now, "Another order of the group was filled.")
                else { other.lots -= lots; tell(other.r.id, OrderEvent.Changed(now, other.lots, other.limit, other.trigger, asked = false)) }
            }
        }
        // An exit ends what is left of its entry, else the entry could open the position again.
        if (o.r.reduceOnly && o.r.group != null) all().firstOrNull { it.r.bracket != null && exits(it.r.id) == o.r.group }?.let { cancel(it, now, "Its exit was filled.") }
        if (position.lots == 0L) for (other in all()) if (other.r.reduceOnly) cancel(other, now, "The position is closed.")
        o.r.bracket?.let { protect(o, it, price, lots, now) }
    }

    private fun protect(entry: Live, b: Bracket, price: Long, filled: Long, now: Long) {
        // The part of the entry that only closed an older position needs no exit.
        val lots = if ((position.lots > 0) == (entry.side == Side.BUY)) minOf(filled, Math.abs(position.lots)) else 0L
        if (lots == 0L) return
        val group = exits(entry.r.id)
        val there = all().filter { it.r.group == group }
        if (there.isNotEmpty()) {
            for (o in there) { o.lots += lots; tell(o.r.id, OrderEvent.Changed(now, o.lots, o.limit, o.trigger, asked = false)) }
            return
        }
        val side = entry.side.other
        fun open(r: OrderRequest) {
            known += r.id
            val o = Live(r, OPENED)
            if (r.type == OrderType.LIMIT) o.phase = Phase.RESTS
            orders[r.id] = o
            report(Report(r.id, OrderEvent.Accepted(now), r))
        }
        val stop = maxOf(1L, b.stop(entry.side, price))
        open(OrderRequest(entry.r.id + STOP, side, OrderType.STOP, lots, trigger = stop, reduceOnly = true, group = group, tag = "STOP"))
        b.target(entry.side, price)?.let {
            open(OrderRequest(entry.r.id + TARGET, side, OrderType.LIMIT, lots, limit = maxOf(1L, it), reduceOnly = true, group = group, tag = "TARGET"))
        }
    }

    private fun cancel(o: Live, now: Long, reason: String) { end(o); tell(o.r.id, OrderEvent.Canceled(now, reason)) }
    private fun expire(o: Live, now: Long) { end(o); tell(o.r.id, OrderEvent.Expired(now)) }
    private fun end(o: Live) { o.open = false; orders.remove(o.r.id) }
    private fun tell(id: String, e: OrderEvent) = report(Report(id, e))

    /** Open orders with the lots that are left, to compare with what the device believes. */
    fun open(): Map<String, Long> = orders.mapValues { it.value.left }

    companion object {
        const val STOP = ".stop"
        const val TARGET = ".target"
        /** The group of the exits that belong to an entry. */
        fun exits(entryId: String) = "$entryId.exit"
        /** Exits of a bracket arrive with the fill of their entry. */
        private const val OPENED = -1L
    }
}
