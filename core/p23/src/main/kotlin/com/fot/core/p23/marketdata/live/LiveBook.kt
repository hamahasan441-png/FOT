package com.fot.core.p23.marketdata.live

import com.fot.core.autonomous.event.BookState
import com.fot.core.autonomous.event.InstrumentSpec
import com.fot.core.autonomous.event.OrderBook
import com.fot.core.autonomous.event.Side
import com.fot.core.p23.marketdata.events.DepthSnapshot
import com.fot.core.p23.marketdata.events.DepthUpdate
import com.fot.core.p23.quant.BookLevel
import com.fot.core.p23.quant.BookSnapshot
import com.fot.core.p23.quant.BookSyncState
import com.fot.core.p23.quant.QuantProvenance
import java.math.BigDecimal
import java.math.RoundingMode
import com.fot.core.autonomous.event.DepthSnapshot as TickSnapshot
import com.fot.core.autonomous.event.DepthUpdate as TickUpdate

/**
 * The order book of one market from a snapshot and numbered updates, by the procedure that the exchange documents:
 * updates wait until a snapshot is there, older ones are dropped, and after a hole the book is empty until the
 * next snapshot. It never shows a book that may be wrong. Not thread-safe.
 */
class LiveBook(private val symbol: String, private val venue: String, private val providerId: String, private val tick: BigDecimal, lot: BigDecimal, private val maxWaiting: Int = 2_000) {
    private val lotSize = lot
    private val spec = InstrumentSpec(symbol, tick, lot)
    private var book = OrderBook()
    private val waiting = ArrayDeque<DepthUpdate>()
    private var lastEventMs = 0L

    /** How often updates were missing. */
    var holes = 0; private set
    var updates = 0L; private set

    val ready: Boolean get() = book.ready
    /** True when a new snapshot must be loaded. */
    val needsSnapshot: Boolean get() = !book.ready && waiting.isNotEmpty()

    fun update(e: DepthUpdate) {
        if (!book.ready) {
            if (waiting.size == maxWaiting) waiting.removeFirst()
            waiting.addLast(e)
        } else if (!apply(e)) {
            waiting.clear()
            waiting.addLast(e)
        }
    }

    /** False when the snapshot is older than the first update that waits. Then a newer one is needed. */
    fun snapshot(e: DepthSnapshot): Boolean {
        val number = e.head.sequence ?: return false
        if (waiting.isNotEmpty() && number < waiting.first().firstSequence - 1) return false
        book = OrderBook()
        book.apply(TickSnapshot(e.head.eventMs * 1_000, number, e.bids.map(::whole), e.asks.map(::whole)))
        lastEventMs = maxOf(lastEventMs, e.head.eventMs)
        while (waiting.isNotEmpty()) if (!apply(waiting.removeFirst())) return false
        return book.ready
    }

    /** The connection was lost, so nothing says what changed since. */
    fun lost() { book = OrderBook(); waiting.clear() }

    private fun apply(e: DepthUpdate): Boolean {
        val before = book.holes
        val at = e.head.eventMs * 1_000
        val new = book.apply(TickUpdate(at, e.head.sequence!!, e.firstSequence - 1, e.bids.map(::whole), e.asks.map(::whole)))
        if (book.state == BookState.HOLE) { if (book.holes > before) holes++; return false }
        if (!new) return true
        updates++
        lastEventMs = maxOf(lastEventMs, e.head.eventMs)
        return true
    }

    /** Null while the book is not certain. */
    fun read(levels: Int, provenance: QuantProvenance): BookSnapshot? {
        if (!book.ready) return null
        fun side(taker: Side) = book.against(taker).entries.take(levels).map { (p, q) -> BookLevel(tick.multiply(BigDecimal(p)).clean(), lotSize.multiply(BigDecimal(q)).clean()) }
        return BookSnapshot(symbol, venue, providerId, lastEventMs, side(Side.SELL), side(Side.BUY), null, BookSyncState.SYNCHRONIZED, isCompleteSnapshot = true, provenance = provenance)
    }

    val bestBid: Double? get() = book.bestBid?.let(spec::price)
    val bestAsk: Double? get() = book.bestAsk?.let(spec::price)

    /** A size below one lot is not nothing, so it counts as one. */
    private fun whole(l: BookLevel): Pair<Long, Long> =
        l.price.divide(tick, 0, RoundingMode.HALF_UP).toLong() to l.size.divide(lotSize, 0, RoundingMode.UP).toLong()

    private fun BigDecimal.clean(): BigDecimal = stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }
}
