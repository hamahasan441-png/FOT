package com.fot.core.p23.marketdata.fetch

import com.fot.core.p23.marketdata.catalog.DatasetFuturesDetail
import java.time.LocalDateTime
import java.time.ZoneOffset

/** One payment of funding. The archive writes its time a few milliseconds late, so [atMs] is the whole minute. */
internal class FundingPayment(val atMs: Long, val rate: Double, val hours: Int)

/** What the exchange published about the open positions at one moment. A value that it did not have is null. */
internal class OpenPositions(val atMs: Long, val openInterest: Double?, val longShort: Double?, val topLongShort: Double?)

/** A file of the archive has another form than the one that is known, or cannot be unpacked. */
internal class ArchiveFormatException(override val message: String, val code: String = BinanceArchive.ARCHIVE_FORMAT) : Exception(message)

/**
 * Funding and open positions of a perpetual future, joined to its bars.
 *
 * A payment at the close of a bar meets who holds a position then, so it belongs to the bar that ends there and not to the
 * next one. Positions are published every five minutes. Measured on real files, the time in a row is the end of its five
 * minutes. A bar uses the newest row that is at least [DELAY_MS] older than its close, because the archive does not say how
 * long the exchange took to publish it, and no row that is older than [MAX_AGE_MS]: a hole stays a hole.
 */
internal class BinancePerpetual(private val payments: List<FundingPayment>, private val barMs: Long) {
    private var next = 0
    private var newest: FundingPayment? = null
    private var lastClose: Long? = null

    /** Payments between two bars of the source. They are in no bar. */
    var outside = 0
        private set

    /** The values of [DatasetFuturesDetail.COLUMNS] for the bar that opens at [openMs]. Bars come in time order. */
    fun columns(openMs: Long, positions: List<OpenPositions>): String {
        val close = openMs + barMs
        var inside = 0.0
        var atClose = 0.0
        while (next < payments.size && payments[next].atMs <= close) {
            val p = payments[next++]
            when {
                p.atMs == close -> atClose += p.rate
                p.atMs > openMs -> inside += p.rate
                lastClose?.let { p.atMs > it } == true -> outside++
            }
            newest = p
        }
        lastClose = close
        // After the last known payment nobody can say whether the next one is already due.
        val known = next < payments.size || payments.lastOrNull()?.let { close < it.atMs + it.hours * HOUR_MS } == true
        val at = positions.binarySearchBy(close - DELAY_MS) { it.atMs }.let { if (it >= 0) it else -it - 2 }
        val open = positions.getOrNull(at)?.takeIf { it.atMs >= close - DELAY_MS - MAX_AGE_MS }
        return listOf(inside.takeIf { known }, atClose.takeIf { known }, newest?.let { it.rate * 8 / it.hours }, open?.openInterest, open?.longShort, open?.topLongShort)
            .joinToString("") { "," + (it?.toString() ?: "") }
    }

    companion object {
        const val DELAY_MS = 5 * 60_000L
        const val MAX_AGE_MS = 15 * 60_000L
        private const val HOUR_MS = 3_600_000L

        fun payments(lines: Sequence<String>): List<FundingPayment> = rows(lines, listOf("calc_time", "funding_interval_hours", "last_funding_rate")) { (time, hours, rate) ->
            val at = time.toLongOrNull()
            val every = hours.toIntOrNull()
            val paid = rate.toDoubleOrNull()
            if (at == null || every == null || every !in 1..24 || paid == null || !DatasetFuturesDetail.fits(0, paid)) null else FundingPayment((at + 30_000) / 60_000 * 60_000, paid, every)
        }.sortedBy { it.atMs }.distinctBy { it.atMs }

        /** The rows of some files are not in time order, and one file has every row twice. */
        fun positions(lines: Sequence<String>, symbol: String): List<OpenPositions> =
            rows(lines, listOf("create_time", "symbol", "sum_open_interest", "count_long_short_ratio", "sum_toptrader_long_short_ratio")) { (time, of, interest, crowd, top) ->
                fun size(text: String) = text.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
                val at = try { LocalDateTime.parse(time.replace(' ', 'T')).toInstant(ZoneOffset.UTC).toEpochMilli() } catch (_: java.time.format.DateTimeParseException) { null }
                if (at == null || of != symbol) null else OpenPositions(at, size(interest), size(crowd), size(top))
            }.sortedBy { it.atMs }.distinctBy { it.atMs }

        /** The columns [names] of every row, found by the header. A row that [read] cannot use ends the reading. */
        private fun <T : Any> rows(lines: Sequence<String>, names: List<String>, read: (List<String>) -> T?): List<T> {
            var at: List<Int>? = null
            val out = ArrayList<T>()
            for (line in lines) {
                if (line.isBlank()) continue
                val f = line.split(',').map { it.trim().trim('"') }
                val columns = at
                if (columns == null) {
                    at = names.map { name -> f.indexOf(name).also { if (it < 0) throw ArchiveFormatException("The file has no column $name.") } }
                    continue
                }
                out += columns.takeIf { c -> c.all { it < f.size } }?.let { c -> read(c.map { f[it] }) } ?: throw ArchiveFormatException("Row ${out.size + 1} is not readable.")
            }
            if (out.isEmpty()) throw ArchiveFormatException("The file has no rows.")
            return out
        }
    }
}
