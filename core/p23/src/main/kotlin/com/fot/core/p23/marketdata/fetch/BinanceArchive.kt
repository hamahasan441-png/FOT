package com.fot.core.p23.marketdata.fetch

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetCatalog
import com.fot.core.p23.marketdata.catalog.DatasetFuturesDetail
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.Writer
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

/** The Binance market a kline archive comes from. Both report volume the venue executed, in the base asset. */
@Serializable
enum class BinanceMarket(val label: String, val path: String, val venue: String, val instrumentType: InstrumentType) {
    SPOT("Spot", "spot", "BINANCE", InstrumentType.SPOT),
    USDM_PERPETUAL("USD-M perpetual", "futures/um", "BINANCE-USDM", InstrumentType.PERPETUAL),
}

/** One owner request: every complete month from [fromMonth] to [toMonth], both `YYYY-MM` and inclusive. */
@Serializable
data class BinanceArchiveRequest(
    val symbol: String,
    val timeframe: Timeframe,
    val fromMonth: String,
    val toMonth: String,
    val market: BinanceMarket = BinanceMarket.SPOT,
    /** The owner accepted [BinanceArchive.TERMS_URL]. Nothing is downloaded without it. */
    val termsAccepted: Boolean = false,
    /** Also the open interest and the ratios of long to short of a perpetual. They come in one small file for every day. */
    val positions: Boolean = false,
)

data class BinanceArchiveProgress(val monthsDone: Int, val monthsTotal: Int, val step: String)

sealed interface BinanceArchiveOutcome {
    /** The importer ran. Its result can still be a rejection. */
    data class Imported(val result: ImportResult, val months: Int, val notes: List<String>) : BinanceArchiveOutcome
    /** Nothing was imported. With [resumable], verified months are kept and the next run continues from them. */
    data class Failed(val code: String, val message: String, val resumable: Boolean) : BinanceArchiveOutcome
}

/**
 * Historical candles from the public Binance archive (Phase 04), downloaded by the owner's phone
 * straight from the publisher into the dataset catalog. No server and no API key.
 *
 * A perpetual always comes with the funding that was paid ([BinancePerpetual]), because it is a cost of every position.
 *
 * Every ZIP is checked against the SHA-256 file published next to it before it is opened.
 * Verified files stay in [workDir] until the import succeeds, so a cancelled or killed run
 * continues where it stopped. The import goes through [CsvDatasetImporter] like any other file.
 *
 * The data is under CC BY-NC-SA 4.0 with a permission for personal trading. It must not be bundled
 * with the app or shared, and the owner accepts the terms for each request.
 *
 * Format reference: github.com/binance/binance-public-data at 65789b9bdaf74e065f9db6540296b148be0eac0a.
 */
class BinanceArchive(
    private val workDir: File,
    private val catalog: DatasetCatalog,
    transport: DownloadTransport,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    private val files = BinanceFiles(workDir, transport, nowMs, sleep)
    private val jobFile = File(workDir, "job.json")

    /** The request of a run that did not finish, or null. */
    fun unfinished(): BinanceArchiveRequest? =
        runCatching { json.decodeFromString(BinanceArchiveRequest.serializer(), jobFile.readText(Charsets.UTF_8)) }.getOrNull()

    /** Deletes the kept months of an unfinished run. */
    fun discard() { workDir.deleteRecursively() }

    fun run(
        request: BinanceArchiveRequest,
        cancelled: () -> Boolean = { false },
        progress: (BinanceArchiveProgress) -> Unit = {},
    ): BinanceArchiveOutcome {
        val months = when (val plan = plan(request)) {
            is Plan.Bad -> return BinanceArchiveOutcome.Failed(plan.code, plan.message, resumable = false)
            is Plan.Ok -> plan.months
        }
        val outcome = fetchAndImport(request, months, cancelled, progress)
        val keep = when (outcome) {
            is BinanceArchiveOutcome.Failed -> outcome.resumable
            is BinanceArchiveOutcome.Imported -> (outcome.result as? ImportResult.Rejected)?.code == ResumableDownloader.STORAGE_ERROR
        }
        // Files that led to a final answer are of no further use.
        if (!keep) discard()
        return outcome
    }

    private fun fetchAndImport(
        request: BinanceArchiveRequest,
        months: List<YearMonth>,
        cancelled: () -> Boolean,
        progress: (BinanceArchiveProgress) -> Unit,
    ): BinanceArchiveOutcome {
        // Months of another request are of no use to this one.
        if (unfinished() != request) discard()
        if (!workDir.isDirectory && !workDir.mkdirs()) return storageError()
        val combined = File(workDir, "combined.csv")
        try {
            jobFile.writeText(json.encodeToString(BinanceArchiveRequest.serializer(), request), Charsets.UTF_8)
            val checksums = ArrayList<String>(months.size)
            val perpetual = request.market == BinanceMarket.USDM_PERPETUAL
            // Days without a file of positions.
            val missing = ArrayList<LocalDate>()
            months.forEachIndexed { index, month ->
                progress(BinanceArchiveProgress(index, months.size, "Downloading $month"))
                fetchMonth(request, month, cancelled, checksums)?.let { return failed(it) }
                if (perpetual) fetchFunding(request, month, cancelled, checksums)?.let { return failed(it) }
                if (request.positions) for (day in days(month)) {
                    progress(BinanceArchiveProgress(index, months.size, "Downloading the positions of $day"))
                    if (day < FIRST_POSITIONS) { missing += day; continue }
                    val bad = fetch("daily/metrics/${request.symbol}", request, positionsName(request, day), cancelled, checksums) ?: continue
                    if (bad.code == NOT_FOUND) missing += day else return failed(bad.copy(message = "$day: ${bad.message}"))
                }
            }
            // The last bar ends with the month, and what was paid at that moment is in the file of the next one.
            val fundingMonths = if (!perpetual) emptyList() else months + months.last().plusMonths(1).let { after ->
                val bad = fetch("monthly/fundingRate/${request.symbol}", request, fundingName(request, after), cancelled, checksums)
                if (bad == null) listOf(after) else if (bad.code == NOT_FOUND) emptyList() else return failed(bad)
            }
            val payments = fundingMonths.flatMap { month -> read(fundingName(request, month)) { BinancePerpetual.payments(it) } }
            val state = if (perpetual) BinancePerpetual(payments, request.timeframe.minutes * 60_000L) else null
            var irregular = 0L
            // The first short bars of a month still need the last rows of the month before.
            var positions = emptyList<OpenPositions>()
            combined.bufferedWriter(Charsets.UTF_8).use { out ->
                out.write("timestamp,open,high,low,close,volume,turnover,taker_buy_volume" + (if (perpetual) DatasetFuturesDetail.COLUMNS.joinToString("") { ",$it" } else "") + "\n")
                months.forEachIndexed { index, month ->
                    if (cancelled()) return cancelledOutcome()
                    progress(BinanceArchiveProgress(index, months.size, "Reading $month"))
                    if (request.positions) positions = positions.takeLast(4) + days(month).filter { it !in missing }
                        .flatMap { day -> read(positionsName(request, day)) { BinancePerpetual.positions(it, request.symbol) } }
                    irregular += read(fileName(request, month)) { appendMonth(it, request, month, out) { open -> state?.columns(open, positions).orEmpty() } }
                }
            }
            if (cancelled()) return cancelledOutcome()
            progress(BinanceArchiveProgress(months.size, months.size, "Checking and saving"))
            val result = CsvDatasetImporter(catalog, nowMs).importFile(combined, importRequest(request, checksums))
            val notes = buildList {
                if (irregular > 0) add("$irregular candle(s) have a close time that does not match the timeframe; the exchange was interrupted during them.")
                if (missing.isNotEmpty()) add("The archive has no positions for ${missing.size} of ${months.sumOf { it.lengthOfMonth() }} day(s), the first is ${missing.first()}. Their bars have none.")
                if ((state?.outside ?: 0) > 0) add("${state!!.outside} payment(s) of funding were made while bars are missing. No result contains them.")
            }
            return BinanceArchiveOutcome.Imported(result, months.size, notes)
        } catch (e: ArchiveFormatException) {
            return BinanceArchiveOutcome.Failed(e.code, e.message, resumable = false)
        } catch (_: java.io.IOException) {
            return storageError()
        } finally {
            combined.delete()
        }
    }

    private fun importRequest(request: BinanceArchiveRequest, checksums: List<String>) = CsvImportRequest(
        instrument = request.symbol,
        assetClass = AssetClass.CRYPTO,
        venue = request.market.venue,
        source = "binance-archive:${request.market.path}",
        licence = DatasetLicence.PUBLIC_TERMS,
        licenceText = LICENCE_TEXT,
        timeframe = request.timeframe,
        volumeSemantics = DatasetVolumeSemantics.EXCHANGE,
        isSynthetic = false,
        instrumentType = request.market.instrumentType,
        // The publisher replaces archives when it finds errors; the checksums name the exact files used.
        sourceRevision = "archives:${request.fromMonth}..${request.toMonth}:" + Hashing.sha256(checksums.joinToString("\n")),
        sourceChecksumSha256 = checksums.singleOrNull(),
        statesFutures = request.market == BinanceMarket.USDM_PERPETUAL,
    )

    private sealed interface Plan {
        data class Ok(val months: List<YearMonth>) : Plan
        data class Bad(val code: String, val message: String) : Plan
    }

    private fun plan(request: BinanceArchiveRequest): Plan = if (request.termsAccepted) months(request, nowMs()) else Plan.Bad("TERMS_NOT_ACCEPTED", "Accept the Binance Vision dataset terms first.")

    /** Gets one file of the archive. Returns what went wrong, or null. */
    private fun fetch(folder: String, request: BinanceArchiveRequest, name: String, cancelled: () -> Boolean, checksums: MutableList<String>): Fetched.Bad? =
        when (val got = files.fetch("$HOST/data/${request.market.path}/$folder", name, cancelled)) {
            is Fetched.Ok -> { checksums += got.sha256; null }
            is Fetched.Bad -> when (got.code) {
                ResumableDownloader.CANCELLED -> Fetched.Bad(got.code, "Cancelled. Finished files are kept.")
                BinanceFiles.CHECKSUM_FORMAT -> Fetched.Bad(got.code, "The checksum file of $name is not readable.")
                else -> got
            }
        }

    private fun fetchMonth(request: BinanceArchiveRequest, month: YearMonth, cancelled: () -> Boolean, checksums: MutableList<String>): Fetched.Bad? {
        val bad = fetch("monthly/klines/${request.symbol}/${interval(request.timeframe)}", request, fileName(request, month), cancelled, checksums) ?: return null
        return if (bad.code == NOT_FOUND) Fetched.Bad(MONTH_NOT_AVAILABLE, "The archive has no ${request.symbol} ${interval(request.timeframe)} file for $month. Choose a range in which the symbol was listed.")
        else bad.copy(message = "$month: ${bad.message}")
    }

    /** Without the funding a backtest would hold positions for free, so a month without it is not imported. */
    private fun fetchFunding(request: BinanceArchiveRequest, month: YearMonth, cancelled: () -> Boolean, checksums: MutableList<String>): Fetched.Bad? {
        val bad = fetch("monthly/fundingRate/${request.symbol}", request, fundingName(request, month), cancelled, checksums) ?: return null
        return if (bad.code == NOT_FOUND) Fetched.Bad(MONTH_NOT_AVAILABLE, "The archive does not say which funding ${request.symbol} paid in $month. Choose other months.") else bad.copy(message = "$month: ${bad.message}")
    }

    /** Unpacks one checked file and reads its lines. */
    private fun <T> read(name: String, use: (Sequence<String>) -> T): T {
        val dir = File(workDir, "extracted")
        try {
            when (val extracted = BoundedZipExtractor.extract(files.zip(name), dir, ZipLimits(maxEntries = 1, maxEntryBytes = MAX_CSV_BYTES, maxTotalBytes = MAX_CSV_BYTES))) {
                is ZipExtractionOutcome.Rejected -> throw ArchiveFormatException("$name: ${extracted.message}", extracted.code)
                is ZipExtractionOutcome.Extracted -> if (extracted.files != listOf("$name.csv")) throw ArchiveFormatException("The archive does not hold $name.csv.")
            }
            return try { File(dir, "$name.csv").bufferedReader(Charsets.UTF_8).useLines(use) } catch (e: ArchiveFormatException) { throw ArchiveFormatException("$name: ${e.message}") }
        } finally {
            dir.deleteRecursively()
        }
    }

    /** Returns the number of candles with a close time that does not match. */
    private fun appendMonth(lines: Sequence<String>, request: BinanceArchiveRequest, month: YearMonth, out: Writer, more: (Long) -> String): Long {
        val barMs = request.timeframe.minutes * 60_000L
        val from = month.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val until = month.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        var rows = 0L
        var irregular = 0L
        for (line in lines) {
            if (line.isBlank()) continue
            val f = line.split(',')
            if (rows == 0L && f[0].trim().trim('"').equals("open_time", ignoreCase = true)) continue
            val open = f[0].toLongOrNull()?.let(::toMillis)
            val close = f.getOrNull(6)?.toLongOrNull()?.let(::toMillis)
            if (f.size < COLUMNS || open == null || close == null) throw ArchiveFormatException("Row ${rows + 1} is not a Binance kline.")
            if (open < from || open >= until) throw ArchiveFormatException("Row ${rows + 1} is outside the month.")
            if (close != open + barMs - 1) irregular++
            rows++
            out.write("$open,${f[1]},${f[2]},${f[3]},${f[4]},${f[5]},${f[7]},${f[9]}${more(open)}\n")
        }
        if (rows == 0L) throw ArchiveFormatException("The file has no candles.")
        if (irregular * 2 > rows) throw ArchiveFormatException("The candles are not ${request.timeframe.label} candles.")
        return irregular
    }

    private fun failed(bad: Fetched.Bad) = BinanceArchiveOutcome.Failed(bad.code, bad.message, resumable = true)
    private fun cancelledOutcome() = BinanceArchiveOutcome.Failed(ResumableDownloader.CANCELLED, "Cancelled. Finished months are kept.", resumable = true)
    private fun storageError() = BinanceArchiveOutcome.Failed(ResumableDownloader.STORAGE_ERROR, "The phone could not store the files. Free some space and continue.", resumable = true)

    companion object {
        const val HOST = "https://data.binance.vision"
        const val TERMS_URL = "https://github.com/binance/binance-public-data/blob/master/TERMS_AND_CONDITIONS.md"
        const val LICENCE_TEXT = "Binance Vision Dataset Terms: CC BY-NC-SA 4.0 with a permission for personal trading. Source: Binance Vision (data.binance.vision). Not for sharing or commercial use."
        const val MAX_MONTHS = 120
        const val ARCHIVE_FORMAT = "ARCHIVE_FORMAT"
        private const val MONTH_NOT_AVAILABLE = "MONTH_NOT_AVAILABLE"
        private const val NOT_FOUND = "HTTP_404"
        private const val COLUMNS = 11
        private const val MAX_CSV_BYTES = 128L * 1024 * 1024
        private val FIRST_MONTH = YearMonth.of(2017, 8)
        /** The archive has no positions of any symbol before. Most symbols begin on 2021-12-01. */
        private val FIRST_POSITIONS = LocalDate.of(2020, 9, 1)
        internal val SYMBOL = Regex("^[A-Z0-9]{5,20}$")
        private val MONTH = Regex("^\\d{4}-\\d{2}$")
        private val json = Json { ignoreUnknownKeys = true }

        private fun month(text: String): YearMonth? = text.takeIf { MONTH.matches(it) }?.let { runCatching { YearMonth.parse(it) }.getOrNull() }

        /** Why the archive cannot have [request], or null. The terms are not looked at. */
        fun problem(request: BinanceArchiveRequest, nowMs: Long): String? = (months(request, nowMs) as? Plan.Bad)?.message

        private fun months(request: BinanceArchiveRequest, nowMs: Long): Plan {
            if (!SYMBOL.matches(request.symbol)) return Plan.Bad("INVALID_SYMBOL", "Use the exchange symbol in capital letters without separators, for example BTCUSDT.")
            if (request.positions && request.market != BinanceMarket.USDM_PERPETUAL) return Plan.Bad("NO_POSITIONS", "Only a perpetual has open interest and ratios of long to short.")
            val from = month(request.fromMonth)
            val to = month(request.toMonth)
            if (from == null || to == null) return Plan.Bad("INVALID_MONTH", "Write months as YYYY-MM, for example 2024-01.")
            if (from > to) return Plan.Bad("INVALID_RANGE", "The first month is after the last month.")
            if (from < FIRST_MONTH) return Plan.Bad("INVALID_RANGE", "The archive starts in $FIRST_MONTH.")
            // A monthly file exists only after the month is over, so it never holds an unfinished candle.
            if (to.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() > nowMs) return Plan.Bad("MONTH_NOT_COMPLETE", "$to is not over yet. Choose an earlier last month.")
            val months = generateSequence(from) { it.plusMonths(1) }.takeWhile { it <= to }.take(MAX_MONTHS + 1).toList()
            if (months.size > MAX_MONTHS) return Plan.Bad("INVALID_RANGE", "One download covers at most $MAX_MONTHS months.")
            return Plan.Ok(months)
        }

        private fun fileName(r: BinanceArchiveRequest, month: YearMonth) = "${r.symbol}-${interval(r.timeframe)}-$month"
        private fun fundingName(r: BinanceArchiveRequest, month: YearMonth) = "${r.symbol}-fundingRate-$month"
        private fun positionsName(r: BinanceArchiveRequest, day: LocalDate) = "${r.symbol}-metrics-$day"
        private fun days(month: YearMonth) = List(month.lengthOfMonth()) { month.atDay(it + 1) }

        /** Spot archives count microseconds from January 2025; everything else is in milliseconds. */
        internal fun toMillis(value: Long): Long = if (value >= 100_000_000_000_000L) value / 1_000L else value

        internal fun interval(timeframe: Timeframe): String = when (timeframe) {
            Timeframe.M1 -> "1m"; Timeframe.M5 -> "5m"; Timeframe.M15 -> "15m"; Timeframe.M30 -> "30m"
            Timeframe.H1 -> "1h"; Timeframe.H4 -> "4h"; Timeframe.D1 -> "1d"
        }
    }
}
