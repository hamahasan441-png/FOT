package com.fot.core.p23.marketdata.live

import com.fot.core.p23.quant.AggressorSide
import com.fot.core.p23.quant.BookSnapshot
import com.fot.core.p23.quant.TradeEvent
import java.math.BigDecimal

/** More was traded at one price than the book ever showed there, and the price held. That can be a hidden order, or many new ones. */
data class HiddenOrderCandidate(val price: Double, /** True when it would be a buyer. */ val bid: Boolean, val fromMs: Long, val toMs: Long, val traded: Double, val shown: Double) { val times: Double get() = traded / shown }

object HiddenOrders {
    const val MIN_TIMES = 3.0
    private const val MIN_TRADES = 5
    /** Books further apart than this say nothing about what stood there in between. */
    private const val MAX_STEP_MS = 5_000L

    /** [books] in the order of time. Only a price that stayed the best one of its side through all books of a stretch counts. */
    fun find(books: List<BookSnapshot>, trades: List<TradeEvent>): List<HiddenOrderCandidate> {
        val good = books.filter { it.isUsable }
        if (good.size < 3) return emptyList()
        return listOf(true, false).flatMap { bid ->
            val out = ArrayList<HiddenOrderCandidate>()
            fun best(b: BookSnapshot) = (if (bid) b.bids else b.asks).first()
            var start = 0
            for (i in 1..good.size) {
                if (i < good.size && best(good[i]).price.compareTo(best(good[start]).price) == 0 && good[i].timestampMs - good[i - 1].timestampMs <= MAX_STEP_MS) continue
                if (i - start >= 3) {
                    val price = best(good[start]).price
                    val from = good[start].timestampMs; val to = good[i - 1].timestampMs
                    // Sellers who take the best bid trade against the buyer that would be hidden there.
                    val hits = trades.filter { it.timestampMs in from..to && it.price.compareTo(price) == 0 && it.aggressorSide == if (bid) AggressorSide.SELL else AggressorSide.BUY }
                    val traded = hits.fold(BigDecimal.ZERO) { a, t -> a + t.quantity }.toDouble()
                    // Everything that was visible at some time: the first size and every size that was added later.
                    var shown = best(good[start]).size.toDouble()
                    for (k in start + 1 until i) shown += (best(good[k]).size - best(good[k - 1]).size).toDouble().coerceAtLeast(0.0)
                    if (hits.size >= MIN_TRADES && shown > 0 && traded >= MIN_TIMES * shown) out += HiddenOrderCandidate(price.toDouble(), bid, from, to, traded, shown)
                }
                start = i
            }
            out
        }.sortedBy { it.toMs }
    }
}
