package com.fot.core.p23.desk

import com.fot.core.p23.quant.BookLevel
import com.fot.core.p23.quant.BookSnapshot
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import java.io.File
import kotlin.math.abs

/** The [pct] between buying and selling at one moment, in percent of the price. */
@Serializable
data class MeasuredSpread(val atMs: Long, val pct: Double)

@Serializable
private data class SpreadRecord(val markets: Map<String, List<MeasuredSpread>> = emptyMap())

/**
 * What the order book of each market really asked for an order as large as the share of a slot. The desk measures it
 * when a candle has ended, which is the moment at which its orders are filled.
 */
class DeskSpreads(file: File?) {
    private val store = file?.let { P23JsonStore(it, SpreadRecord.serializer()) }
    @Volatile private var record = (store?.load() as? StoreLoadResult.Loaded)?.value ?: SpreadRecord()

    /** The newest values of [symbol], oldest first. */
    fun of(symbol: String): List<MeasuredSpread> = record.markets[symbol].orEmpty()

    @Synchronized fun add(new: Map<String, MeasuredSpread>) {
        val good = new.filterValues { it.pct.isFinite() && it.pct >= 0 }
        if (good.isEmpty()) return
        record = SpreadRecord(record.markets + good.mapValues { (symbol, s) -> (of(symbol) + s).sortedBy { it.atMs }.takeLast(KEEP) })
        store?.save(record)
    }

    /** The middle of the kept values, or null while there are fewer than [ENOUGH]. */
    fun typical(symbol: String): Double? = of(symbol).takeIf { it.size >= ENOUGH }?.map { it.pct }?.sorted()?.let { it[it.size / 2] }

    /** The value that was measured at [atMs]. When the app was closed then, the typical one. Null while neither is known. */
    fun at(symbol: String, atMs: Long): Double? =
        of(symbol).minByOrNull { abs(it.atMs - atMs) }?.takeIf { abs(it.atMs - atMs) <= NEAR_MS }?.pct ?: typical(symbol)

    companion object {
        const val ENOUGH = 20
        private const val KEEP = 500
        private const val NEAR_MS = 2 * 60_000L

        /** What buying and selling for [cash] at the prices of [book] costs, in percent of the middle price. Null when the book is too thin or not in order. */
        fun measure(book: BookSnapshot, cash: Double): Double? {
            if (!book.isUsable) return null
            fun average(levels: List<BookLevel>): Double? {
                var left = cash
                var units = 0.0
                for (level in levels) {
                    val price = level.price.toDouble()
                    val taken = minOf(left, price * level.size.toDouble())
                    units += taken / price
                    left -= taken
                    if (left <= 0.0) return cash / units
                }
                return null
            }
            val middle = (book.bids.first().price.toDouble() + book.asks.first().price.toDouble()) / 2
            val buy = average(book.asks) ?: return null
            val sell = average(book.bids) ?: return null
            return ((buy - sell) / middle * 100).takeIf { it.isFinite() && it >= 0 }
        }
    }
}
