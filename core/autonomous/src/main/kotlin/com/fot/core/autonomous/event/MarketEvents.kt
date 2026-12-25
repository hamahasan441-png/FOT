package com.fot.core.autonomous.event

import java.math.BigDecimal
import java.util.TreeMap
import kotlin.math.ceil
import kotlin.math.floor

/*
 * Event-driven trading core. Prices are whole ticks and amounts whole lots, so the same events give
 * the same result on every device. Times are microseconds since 1970.
 *
 * Reference architectures: NautilusTrader (LGPL-3.0) and HftBacktest (MIT). Nothing is copied from them;
 * FOT_UPSTREAM_AUDIT.json names the commits and what was taken as an idea.
 */

enum class Side { BUY, SELL; val sign: Int get() = if (this == BUY) 1 else -1; val other: Side get() = if (this == BUY) SELL else BUY }

/** The grid of one instrument and what its exchange charges, in percent of the traded value. */
class InstrumentSpec(val symbol: String, val tickSize: BigDecimal, val lotSize: BigDecimal, val makerFeePct: Double = 0.0, val takerFeePct: Double = 0.0) {
    private val tick = tickSize.toDouble()
    private val lot = lotSize.toDouble()
    /** Ticks in one unit of price when that is a whole number. Dividing by it gives the same double as reading the written price. */
    private val ticksPerUnit: Double? = BigDecimal.ONE.divideToIntegralValue(tickSize).takeIf { it.signum() > 0 && it.multiply(tickSize).compareTo(BigDecimal.ONE) == 0 }?.toDouble()

    init {
        require(tickSize.signum() > 0 && lotSize.signum() > 0) { "Tick and lot must be positive." }
        require(makerFeePct.isFinite() && takerFeePct.isFinite() && takerFeePct >= 0.0) { "Fees must be finite." }
    }

    fun ticks(price: Double): Long = Math.round(price / tick)
    fun lots(amount: Double): Long = Math.round(amount / lot)
    /** Lots that fit into [amount]. */
    fun wholeLots(amount: Double): Long = floor(amount / lot + 1e-9).toLong()
    fun price(ticks: Long): Double = ticksPerUnit?.let { ticks / it } ?: (ticks * tick)
    fun amount(lots: Long): Double = lots * lot
    /** Money for one tick times one lot. */
    val unit: Double get() = tick * lot
}

/**
 * Something that happened at the exchange at [eventUs] and that this device knew at [receivedUs].
 * The exchange acts on the first time, a strategy only on the second.
 */
sealed interface MarketEvent {
    val eventUs: Long
    val receivedUs: Long
    val sequence: Long
}

/** One trade. [taker] is the side that took the price, or null when the source does not say it. */
data class TradeTick(override val eventUs: Long, override val sequence: Long, val ticks: Long, val lots: Long, val taker: Side?, override val receivedUs: Long = eventUs) : MarketEvent

/** The best bid and ask. The lots are 0 when the source states prices only. */
data class QuoteTick(override val eventUs: Long, override val sequence: Long, val bid: Long, val bidLots: Long, val ask: Long, val askLots: Long, override val receivedUs: Long = eventUs) : MarketEvent

/** The whole book, or its best levels: ticks and lots, best first. */
class DepthSnapshot(override val eventUs: Long, override val sequence: Long, val bids: List<Pair<Long, Long>>, val asks: List<Pair<Long, Long>>, override val receivedUs: Long = eventUs) : MarketEvent

/** New totals for some prices; 0 lots deletes a price. It follows the update [previousSequence] without a hole. */
class DepthUpdate(override val eventUs: Long, override val sequence: Long, val previousSequence: Long, val bids: List<Pair<Long, Long>>, val asks: List<Pair<Long, Long>>,
                  override val receivedUs: Long = eventUs) : MarketEvent

/** A finished bar from [openUs] to [eventUs]. Nothing says in which order its prices came. */
data class BarTick(val openUs: Long, override val eventUs: Long, override val sequence: Long, val open: Long, val high: Long, val low: Long, val close: Long, val lots: Long,
                   override val receivedUs: Long = eventUs) : MarketEvent

/** Funding of a perpetual: a long position pays [ratePct] percent of its value at [mark]. */
data class FundingTick(override val eventUs: Long, override val sequence: Long, val ratePct: Double, val mark: Long, override val receivedUs: Long = eventUs) : MarketEvent

enum class BookState { EMPTY, IN_SYNC, HOLE }

/** Both sides of the order book of one instrument. After a hole in the updates it shows nothing until the next snapshot. */
class OrderBook {
    private val bids = TreeMap<Long, Long>(Comparator.reverseOrder())
    private val asks = TreeMap<Long, Long>()
    var state = BookState.EMPTY
        private set
    var holes = 0
        private set
    private var last = 0L

    val ready: Boolean get() = state == BookState.IN_SYNC
    val bestBid: Long? get() = if (ready) bids.keys.firstOrNull() else null
    val bestAsk: Long? get() = if (ready) asks.keys.firstOrNull() else null

    /** Prices that a [taker] can take, best first. */
    fun against(taker: Side): Map<Long, Long> = if (!ready) emptyMap() else if (taker == Side.BUY) asks else bids

    /** Lots that wait at [ticks] on the side of a resting [side] order; null when the price is deeper than the levels that are known. */
    fun lotsAt(side: Side, ticks: Long): Long? {
        val levels = if (side == Side.BUY) bids else asks
        if (!ready || levels.isEmpty()) return null
        val deepest = levels.lastKey()
        return if (side.sign * (ticks - deepest) < 0) null else levels[ticks] ?: 0L
    }

    fun apply(e: DepthSnapshot) {
        bids.clear(); asks.clear()
        for ((p, q) in e.bids) if (q > 0) bids[p] = q
        for ((p, q) in e.asks) if (q > 0) asks[p] = q
        last = e.sequence
        state = BookState.IN_SYNC
        settle()
    }

    /** False when the update was old, or when updates before it are missing. */
    fun apply(e: DepthUpdate): Boolean {
        if (state != BookState.IN_SYNC || e.sequence <= last) return false
        if (e.previousSequence > last) {
            state = BookState.HOLE
            holes++
            return false
        }
        for ((p, q) in e.bids) if (q > 0) bids[p] = q else bids.remove(p)
        for ((p, q) in e.asks) if (q > 0) asks[p] = q else asks.remove(p)
        last = e.sequence
        settle()
        return ready
    }

    fun apply(e: QuoteTick) {
        bids.clear(); asks.clear()
        bids[e.bid] = e.bidLots
        asks[e.ask] = e.askLots
        last = e.sequence
        state = BookState.IN_SYNC
        // A dealer can quote one price for both sides.
        if (e.bid > e.ask) damaged()
    }

    /** Orders at one price or beyond it would have traded with each other, so such a book is damaged. */
    private fun settle() {
        val b = bids.keys.firstOrNull()
        val a = asks.keys.firstOrNull()
        if (b != null && a != null && b >= a) damaged()
    }

    private fun damaged() { state = BookState.HOLE; holes++ }
}

/** [ticks] moved by [pct] percent against [side], rounded against it. */
internal fun worse(ticks: Long, side: Side, pct: Double, extraTicks: Double = 0.0): Long {
    if (pct == 0.0 && extraTicks == 0.0) return ticks
    val moved = (ticks + side.sign * extraTicks) * (1.0 + side.sign * pct / 100.0)
    // A value that is a whole tick except for the last digits of a double stays there.
    return if (side == Side.BUY) ceil(moved - 1e-6).toLong() else floor(moved + 1e-6).toLong()
}
