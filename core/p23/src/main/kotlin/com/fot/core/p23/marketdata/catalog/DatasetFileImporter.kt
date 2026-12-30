package com.fot.core.p23.marketdata.catalog

import com.fot.core.model.AssetClass
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.MarketSessions
import com.fot.core.p23.marketdata.fetch.BoundedZipExtractor
import com.fot.core.p23.marketdata.fetch.ZipExtractionOutcome
import com.fot.core.p23.marketdata.fetch.ZipLimits
import com.fot.core.p23.marketdata.quotes.QuoteArchive
import com.fot.core.p23.marketdata.quotes.QuoteManifest
import com.fot.core.p23.marketdata.quotes.QuoteSave
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.security.DigestInputStream
import java.security.MessageDigest

/**
 * Imports a file that the owner picked. Its first bytes say what it is: a CSV, a Parquet file, or a ZIP with CSV
 * files, Parquet files or Dukascopy BI5 files. [workDir] belongs to this class and is empty between imports.
 * The bid and ask of tick files also go to [quotes], and [savedQuotes] says how that ended.
 */
class DatasetFileImporter(
    private val catalog: DatasetCatalog,
    private val workDir: File,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val quotes: QuoteArchive? = null,
) {
    /** What the last import did with bid and ask; null when the file held none. */
    @Volatile var savedQuotes: QuoteSave? = null
        private set

    @Synchronized
    fun import(input: InputStream, request: CsvImportRequest, sizeHintBytes: Long? = null): ImportResult {
        val stream = PushbackInputStream(input, HEAD)
        val head = ByteArray(HEAD)
        savedQuotes = null
        var n = 0
        while (n < HEAD) { val r = stream.read(head, n, HEAD - n); if (r < 0) break; n += r }
        stream.unread(head, 0, n)
        return when {
            n == HEAD && head.contentEquals(ZIP) -> try {
                workDir.deleteRecursively()
                importZip(stream, request, sizeHintBytes)
            } catch (_: IOException) {
                ImportResult.Rejected("STORAGE_ERROR", "The phone could not unpack the file. Free some space and try again.")
            } finally {
                workDir.deleteRecursively()
            }
            n == HEAD && ParquetFile.isParquet(head) -> try {
                workDir.deleteRecursively()
                workDir.mkdirs()
                importParquet(copy(stream, request, sizeHintBytes) ?: return ImportResult.Rejected("FILE_TOO_LARGE", "File exceeds the ${request.maxFileBytes}-byte limit."), request)
            } catch (_: IOException) {
                ImportResult.Rejected("STORAGE_ERROR", "The phone could not store the file. Free some space and try again.")
            } finally {
                workDir.deleteRecursively()
            }
            n >= 3 && head[0] == LZMA && head[1] == ZERO && head[2] == ZERO -> ImportResult.Rejected("BI5_WITHOUT_DATE",
                "A BI5 file does not state its symbol or its date. Put it into a ZIP with its folders, for example XAUUSD/2024/00/31_ticks.bi5 or XAUUSD/2024/00/31/00h_ticks.bi5.")
            else -> CsvDatasetImporter(catalog, nowMs).import(stream, request, sizeHintBytes)
        }
    }

    private fun importZip(input: InputStream, request: CsvImportRequest, sizeHintBytes: Long?): ImportResult {
        if (sizeHintBytes != null && sizeHintBytes > request.maxFileBytes) return ImportResult.Rejected("FILE_TOO_LARGE", "File exceeds the ${request.maxFileBytes}-byte limit.")
        val digest = MessageDigest.getInstance("SHA-256")
        val counted = object : FilterInputStream(DigestInputStream(input, digest)) {
            override fun close() = Unit // The rest is still needed for the checksum.
        }
        workDir.mkdirs()
        val room = workDir.usableSpace / 2
        val limits = ZipLimits(maxEntries = MAX_FILES, maxEntryBytes = request.maxFileBytes, maxTotalBytes = minOf(request.maxFileBytes, room).coerceAtLeast(1L))
        val names = when (val got = BoundedZipExtractor.extract(counted, workDir, limits)) {
            is ZipExtractionOutcome.Rejected -> return ImportResult.Rejected(got.code, got.message)
            is ZipExtractionOutcome.Extracted -> got.files.filter { name -> name.split('/').none { it.startsWith(".") || it == "__MACOSX" } }.sorted()
        }
        val rest = ByteArray(1 shl 16)
        while (counted.read(rest) >= 0) Unit
        val known = request.copy(sourceChecksumSha256 = Hashing.hex(digest.digest()))
        val bi5 = names.filter { it.endsWith(".bi5", ignoreCase = true) }
        val csv = names.filter { it.endsWith(".csv", ignoreCase = true) || it.endsWith(".txt", ignoreCase = true) }
        val parquet = names.filter { it.endsWith(".parquet", ignoreCase = true) }
        return when {
            bi5.isNotEmpty() -> importBi5(bi5, known)
            csv.isNotEmpty() -> importCsv(csv, known)
            parquet.size == 1 -> importParquet(File(workDir, parquet.single()), known)
            parquet.size > 1 -> ImportResult.Rejected("ZIP_MANY_PARQUET", "The ZIP holds ${parquet.size} Parquet files. Import them one by one.")
            else -> ImportResult.Rejected("ZIP_WITHOUT_DATA", "The ZIP holds no CSV, no Parquet and no BI5 file.")
        }
    }

    private fun importCsv(names: List<String>, request: CsvImportRequest): ImportResult {
        val importer = CsvDatasetImporter(catalog, nowMs)
        names.singleOrNull()?.let { return importer.importFile(File(workDir, it), request) }
        val joined = File(workDir, JOINED)
        var header: String? = null
        joined.bufferedWriter().use { out ->
            for (name in names) File(workDir, name).bufferedReader().use { input ->
                val lines = CsvDatasetImporter.BoundedLineReader(input, request.maxRowChars)
                val first = lines.next()?.text?.removePrefix("\uFEFF") ?: return@use
                if (header == null) { header = first; out.write(first); out.write("\n") }
                if (first != header) return ImportResult.Rejected("ZIP_MIXED_COLUMNS", "$name has other columns than ${names.first()}. Import it on its own.")
                while (true) { val line = lines.next() ?: break; out.write(line.text); if (line.tooLong) out.write("x".repeat(request.maxRowChars)); out.write("\n") }
            }
        }
        return importer.importFile(joined, request.copy(notes = request.notes + "Joined from ${names.size} files in the order of their names."))
    }

    /** Parquet needs its end first, so the file is stored once. Null when it is larger than the limit. */
    private fun copy(input: InputStream, request: CsvImportRequest, sizeHintBytes: Long?): File? {
        if (sizeHintBytes != null && sizeHintBytes > request.maxFileBytes) return null
        val file = File(workDir, PARQUET)
        var total = 0L
        file.outputStream().use { out ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > request.maxFileBytes) return null
                out.write(buffer, 0, n)
            }
        }
        return file
    }

    /** The rows become CSV and go through the same checks as every CSV. The checksum is that of the Parquet file. */
    private fun importParquet(file: File, request: CsvImportRequest): ImportResult {
        val csv = File(workDir, JOINED)
        val converted = try {
            csv.bufferedWriter().use { ParquetFile.toCsv(file, it) }
        } catch (e: ParquetFile.Refused) {
            return ImportResult.Rejected("PARQUET_NOT_READABLE", e.message ?: "The Parquet file cannot be read.")
        }
        val checksum = request.sourceChecksumSha256 ?: file.inputStream().use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(1 shl 16)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
            Hashing.hex(digest.digest())
        }
        val notes = listOfNotNull(
            "Converted from Parquet: ${converted.rows} rows in ${converted.rowGroups} row groups, compression ${converted.codecs.joinToString().ifEmpty { "none" }}.",
            if (converted.subMillisecondCut) "Parts of a millisecond in the times were cut off." else null,
        )
        return CsvDatasetImporter(catalog, nowMs).importFile(csv, request.copy(sourceChecksumSha256 = checksum, notes = request.notes + notes))
    }

    private fun importBi5(names: List<String>, request: CsvImportRequest): ImportResult {
        val timeframe = request.timeframe ?: return ImportResult.Rejected("TIMEFRAME_REQUIRED", "FOT builds bars from BI5 files. Choose a timeframe.")
        val files = names.map { name ->
            Bi5File.of(workDir, name) ?: return ImportResult.Rejected("BI5_WITHOUT_DATE",
                "The folders of $name do not state its symbol and date. Expected for example XAUUSD/2024/00/31_ticks.bi5 or XAUUSD/2024/00/31/00h_ticks.bi5, where 00 is January.")
        }
        val closed = request.sessionCalendar ?: MarketSessions.FX_WEEKEND.takeIf { request.assetClass == AssetClass.FX || request.assetClass == AssetClass.METAL }
        val bars = File(workDir, JOINED)
        var writer: QuoteArchive.Writer? = null
        val open = quotes?.let { archive ->
            { scale: Int -> archive.open(QuoteManifest(request.instrument.uppercase(), request.source, request.venue, scale, request.licence.name, request.isSynthetic, setOfNotNull(request.sourceChecksumSha256))).also { writer = it } }
        }
        val got = try {
            bars.bufferedWriter().use { Bi5Bars.write(files, request.instrument, timeframe, closed, it, open) }.also { if (it is Bi5Bars.Outcome.Written) savedQuotes = writer?.finish() }
        } finally {
            writer?.close()
        }
        return when (got) {
            is Bi5Bars.Outcome.Refused -> ImportResult.Rejected(got.code, got.message)
            is Bi5Bars.Outcome.Written -> CsvDatasetImporter(catalog, nowMs).importFile(bars, request.copy(
                volumeSemantics = if (request.isSynthetic) request.volumeSemantics else got.volume,
                notes = request.notes + got.notes,
                averageSpread = got.averageSpread,
            ))
        }
    }

    private companion object {
        const val HEAD = 4
        const val JOINED = ".joined.csv"
        const val PARQUET = ".import.parquet"
        /** Ten years of hourly tick files. */
        const val MAX_FILES = 100_000
        const val ZERO: Byte = 0
        /** First byte of LZMA data with the usual settings. */
        const val LZMA: Byte = 0x5D
        val ZIP = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4)
    }
}
