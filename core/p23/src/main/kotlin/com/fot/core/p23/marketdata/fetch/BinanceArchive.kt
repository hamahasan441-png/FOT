package com.fot.core.p23.marketdata.fetch

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetCatalog
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.Writer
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
 * Every monthly ZIP is checked against the SHA-256 file published next to it before it is opened.
 * Verified months stay in [workDir] until the import succeeds, so a cancelled or killed run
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
            months.forEachIndexed { index, month ->
                progress(BinanceArchiveProgress(index, months.size, "Downloading $month"))
                when (val fetched = fetchMonth(request, month, cancelled)) {
                    is Fetched.Bad -> return BinanceArchiveOutcome.Failed(fetched.code, fetched.message, resumable = true)
                    is Fetched.Ok -> checksums += fetched.sha256
                }
            }
            var irregular = 0L
            combined.bufferedWriter(Charsets.UTF_8).use { out ->
                out.write("timestamp,open,high,low,close,volume,turnover,taker_buy_volume\n")
                months.forEachIndexed { index, month ->
                    if (cancelled()) return cancelledOutcome()
                    progress(BinanceArchiveProgress(index, months.size, "Reading $month"))
                    when (val read = appendMonth(request, month, out)) {
                        is Read.Bad -> return BinanceArchiveOutcome.Failed(read.code, "$month: ${read.message}", resumable = false)
                        is Read.Ok -> irregular += read.irregularCloseTimes
                    }
                }
            }
            if (cancelled()) return cancelledOutcome()
            progress(BinanceArchiveProgress(months.size, months.size, "Checking and saving"))
            val result = CsvDatasetImporter(catalog, nowMs).importFile(combined, importRequest(request, checksums))
            val notes = if (irregular > 0) listOf("$irregular candle(s) have a close time that does not match the timeframe; the exchange was interrupted during them.") else emptyList()
            return BinanceArchiveOutcome.Imported(result, months.size, notes)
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
    )

    private sealed interface Plan {
        data class Ok(val months: List<YearMonth>) : Plan
        data class Bad(val code: String, val message: String) : Plan
    }

    private fun plan(request: BinanceArchiveRequest): Plan {
        if (!request.termsAccepted) return Plan.Bad("TERMS_NOT_ACCEPTED", "Accept the Binance Vision dataset terms first.")
        if (!SYMBOL.matches(request.symbol)) return Plan.Bad("INVALID_SYMBOL", "Use the exchange symbol in capital letters without separators, for example BTCUSDT.")
        val from = month(request.fromMonth)
        val to = month(request.toMonth)
        if (from == null || to == null) return Plan.Bad("INVALID_MONTH", "Write months as YYYY-MM, for example 2024-01.")
        if (from > to) return Plan.Bad("INVALID_RANGE", "The first month is after the last month.")
        if (from < FIRST_MONTH) return Plan.Bad("INVALID_RANGE", "The archive starts in $FIRST_MONTH.")
        // A monthly file exists only after the month is over, so it never holds an unfinished candle.
        if (to.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() > nowMs()) return Plan.Bad("MONTH_NOT_COMPLETE", "$to is not over yet. Choose an earlier last month.")
        val months = generateSequence(from) { it.plusMonths(1) }.takeWhile { it <= to }.take(MAX_MONTHS + 1).toList()
        if (months.size > MAX_MONTHS) return Plan.Bad("INVALID_RANGE", "One download covers at most $MAX_MONTHS months.")
        return Plan.Ok(months)
    }

    private fun fetchMonth(request: BinanceArchiveRequest, month: YearMonth, cancelled: () -> Boolean): Fetched {
        val name = fileName(request, month)
        val got = files.fetch("$HOST/data/${request.market.path}/monthly/klines/${request.symbol}/${interval(request.timeframe)}", name, cancelled)
        if (got !is Fetched.Bad) return got
        return when (got.code) {
            "HTTP_404" -> Fetched.Bad("MONTH_NOT_AVAILABLE", "The archive has no ${request.symbol} ${interval(request.timeframe)} file for $month. Choose a range in which the symbol was listed.")
            ResumableDownloader.CANCELLED -> Fetched.Bad(got.code, "Cancelled. Finished months are kept.")
            BinanceFiles.CHECKSUM_FORMAT -> Fetched.Bad(got.code, "The checksum file of $month is not readable.")
            else -> Fetched.Bad(got.code, "$month: ${got.message}")
        }
    }

    private sealed interface Read {
        data class Ok(val irregularCloseTimes: Long) : Read
        data class Bad(val code: String, val message: String) : Read
    }

    private fun appendMonth(request: BinanceArchiveRequest, month: YearMonth, out: Writer): Read {
        val name = fileName(request, month)
        val dir = File(workDir, "extracted")
        try {
            when (val extracted = BoundedZipExtractor.extract(File(workDir, "$name.zip"), dir, ZipLimits(maxEntries = 1, maxEntryBytes = MAX_CSV_BYTES, maxTotalBytes = MAX_CSV_BYTES))) {
                is ZipExtractionOutcome.Rejected -> return Read.Bad(extracted.code, extracted.message)
                is ZipExtractionOutcome.Extracted -> if (extracted.files != listOf("$name.csv")) return Read.Bad(ARCHIVE_FORMAT, "The archive does not hold $name.csv.")
            }
            val barMs = request.timeframe.minutes * 60_000L
            val from = month.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val until = month.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            var rows = 0L
            var irregular = 0L
            File(dir, "$name.csv").bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    if (line.isBlank()) continue
                    val f = line.split(',')
                    if (rows == 0L && f[0].trim().trim('"').equals("open_time", ignoreCase = true)) continue
                    val open = f[0].toLongOrNull()?.let(::toMillis)
                    val close = f.getOrNull(6)?.toLongOrNull()?.let(::toMillis)
                    if (f.size < COLUMNS || open == null || close == null) return Read.Bad(ARCHIVE_FORMAT, "Row ${rows + 1} is not a Binance kline.")
                    if (open < from || open >= until) return Read.Bad(ARCHIVE_FORMAT, "Row ${rows + 1} is outside the month.")
                    if (close != open + barMs - 1) irregular++
                    rows++
                    out.write("$open,${f[1]},${f[2]},${f[3]},${f[4]},${f[5]},${f[7]},${f[9]}\n")
                }
            }
            if (rows == 0L) return Read.Bad(ARCHIVE_FORMAT, "The file has no candles.")
            if (irregular * 2 > rows) return Read.Bad(ARCHIVE_FORMAT, "The candles are not ${request.timeframe.label} candles.")
            return Read.Ok(irregular)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun cancelledOutcome() = BinanceArchiveOutcome.Failed(ResumableDownloader.CANCELLED, "Cancelled. Finished months are kept.", resumable = true)
    private fun storageError() = BinanceArchiveOutcome.Failed(ResumableDownloader.STORAGE_ERROR, "The phone could not store the files. Free some space and continue.", resumable = true)

    companion object {
        const val HOST = "https://data.binance.vision"
        const val TERMS_URL = "https://github.com/binance/binance-public-data/blob/master/TERMS_AND_CONDITIONS.md"
        const val LICENCE_TEXT = "Binance Vision Dataset Terms: CC BY-NC-SA 4.0 with a permission for personal trading. Source: Binance Vision (data.binance.vision). Not for sharing or commercial use."
        const val MAX_MONTHS = 120
        const val ARCHIVE_FORMAT = "ARCHIVE_FORMAT"
        private const val COLUMNS = 11
        private const val MAX_CSV_BYTES = 128L * 1024 * 1024
        private val FIRST_MONTH = YearMonth.of(2017, 8)
        internal val SYMBOL = Regex("^[A-Z0-9]{5,20}$")
        private val MONTH = Regex("^\\d{4}-\\d{2}$")
        private val json = Json { ignoreUnknownKeys = true }

        private fun month(text: String): YearMonth? = text.takeIf { MONTH.matches(it) }?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
        private fun fileName(r: BinanceArchiveRequest, month: YearMonth) = "${r.symbol}-${interval(r.timeframe)}-$month"

        /** Spot archives count microseconds from January 2025; everything else is in milliseconds. */
        internal fun toMillis(value: Long): Long = if (value >= 100_000_000_000_000L) value / 1_000L else value

        internal fun interval(timeframe: Timeframe): String = when (timeframe) {
            Timeframe.M1 -> "1m"; Timeframe.M5 -> "5m"; Timeframe.M15 -> "15m"; Timeframe.M30 -> "30m"
            Timeframe.H1 -> "1h"; Timeframe.H4 -> "4h"; Timeframe.D1 -> "1d"
        }
    }
}
