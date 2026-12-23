package com.fot.core.p23.marketdata.fetch

import com.fot.core.autonomous.event.InstrumentSpec
import com.fot.core.autonomous.event.Side
import com.fot.core.autonomous.event.TradeTick
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * The single trades of whole UTC days from the public Binance archive (`aggTrades`): trades of one taker order at
 * one price are one row. The archive has no order book and no bid and ask, so a simulation on this data must not
 * claim them. The same terms as for the candles apply, and nothing is loaded before the owner accepted them.
 */
class BinanceTradeArchive(
    private val workDir: File,
    transport: DownloadTransport,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    private val files = BinanceFiles(workDir, transport, nowMs, sleep)

    sealed interface Result {
        class Ready(val days: List<Day>) : Result
        data class Failed(val code: String, val message: String) : Result
    }

    class Day(val date: LocalDate, val sha256: String, internal val csv: File)

    /** What the reader noticed. A hole means that trade numbers are missing. */
    class Check { var trades = 0L; var holes = 0; var missing = 0L; var backwards = 0 }

    fun load(symbol: String, from: LocalDate, days: Int, termsAccepted: Boolean, market: BinanceMarket = BinanceMarket.SPOT, cancelled: () -> Boolean = { false }): Result {
        if (!termsAccepted) return Result.Failed("TERMS_NOT_ACCEPTED", "Accept the Binance Vision dataset terms first.")
        if (!BinanceArchive.SYMBOL.matches(symbol)) return Result.Failed("INVALID_SYMBOL", "Use the exchange symbol in capital letters without separators, for example BTCUSDT.")
        if (days !in 1..MAX_DAYS) return Result.Failed("INVALID_RANGE", "Choose 1 to $MAX_DAYS days.")
        val dates = List(days) { from.plusDays(it.toLong()) }
        if (dates.last().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() > nowMs()) return Result.Failed("DAY_NOT_COMPLETE", "${dates.last()} is not over yet.")
        if (!workDir.isDirectory && !workDir.mkdirs()) return storage()
        return try {
            Result.Ready(dates.map { date ->
                val name = "$symbol-aggTrades-$date"
                val sha = when (val got = files.fetch("${BinanceArchive.HOST}/data/${market.path}/daily/aggTrades/$symbol", name, cancelled)) {
                    is Fetched.Ok -> got.sha256
                    is Fetched.Bad -> return Result.Failed(if (got.code == "HTTP_404") "DAY_NOT_AVAILABLE" else got.code, "$date: ${got.message}")
                }
                val dir = File(workDir, name)
                val csv = File(dir, "$name.csv")
                if (!csv.isFile) when (val x = BoundedZipExtractor.extract(files.zip(name), dir, ZipLimits(maxEntries = 1, maxEntryBytes = MAX_CSV_BYTES, maxTotalBytes = MAX_CSV_BYTES))) {
                    is ZipExtractionOutcome.Rejected -> return Result.Failed(x.code, x.message)
                    is ZipExtractionOutcome.Extracted -> if (x.files != listOf("$name.csv")) return Result.Failed(BinanceArchive.ARCHIVE_FORMAT, "The archive does not hold $name.csv.")
                }
                Day(date, sha, csv)
            })
        } catch (_: java.io.IOException) { storage() }
    }

    private fun storage() = Result.Failed(ResumableDownloader.STORAGE_ERROR, "The phone could not store the files. Free some space and continue.")

    companion object {
        const val MAX_DAYS = 31
        private const val MAX_CSV_BYTES = 1024L * 1024 * 1024

        /** The trades of [days] in the order of the exchange. A row that is damaged ends the reading with an error. */
        fun read(days: List<Day>, spec: InstrumentSpec, check: Check = Check()): Sequence<TradeTick> = sequence {
            var lastId = -1L
            var lastUs = Long.MIN_VALUE
            for (day in days) day.csv.bufferedReader(Charsets.UTF_8).use { reader ->
                var first = true
                while (true) {
                    val line = reader.readLine() ?: break
                    val f = line.split(',')
                    if (first) { first = false; if (f[0].toLongOrNull() == null) continue }
                    val id = f[0].toLongOrNull()
                    val price = f.getOrNull(1)?.toDoubleOrNull()
                    val amount = f.getOrNull(2)?.toDoubleOrNull()
                    val at = f.getOrNull(5)?.toLongOrNull()
                    val buyerWaited = f.getOrNull(6)?.lowercase()?.toBooleanStrictOrNull()
                    if (id == null || price == null || amount == null || at == null || buyerWaited == null || !(price > 0.0) || !(amount > 0.0)) error("${day.date}: '${line.take(80)}' is not a Binance trade.")
                    val us = if (at >= 100_000_000_000_000L) at else at * 1000
                    if (lastId >= 0 && id != lastId + 1) { check.holes++; check.missing += maxOf(0, id - lastId - 1) }
                    if (us < lastUs) check.backwards++
                    lastId = id; lastUs = maxOf(lastUs, us)
                    check.trades++
                    yield(TradeTick(us, id, spec.ticks(price), spec.lots(amount), if (buyerWaited) Side.SELL else Side.BUY))
                }
            }
        }
    }
}
