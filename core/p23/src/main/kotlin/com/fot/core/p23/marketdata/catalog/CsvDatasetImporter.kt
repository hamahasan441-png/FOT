package com.fot.core.p23.marketdata.catalog

import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.CanonicalEventKind
import com.fot.core.p23.marketdata.DataProvenance
import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.p23.marketdata.DataQualityValidator
import com.fot.core.p23.marketdata.ExchangeCalendar
import com.fot.core.p23.marketdata.ExpectedClosureRule
import com.fot.core.p23.marketdata.MarketDataNormalizer
import com.fot.core.p23.marketdata.MarketSessions
import com.fot.core.p23.marketdata.SeriesQualityReport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** Owner-supplied facts about a file. [licence] has no default: the owner must choose one. */
data class CsvImportRequest(
    val instrument: String,
    val assetClass: AssetClass,
    val venue: String,
    val source: String,
    val licence: DatasetLicence,
    val licenceText: String = "",
    /** Bar timeframe; required for OHLC files, null for event-level (quote or trade) files. */
    val timeframe: Timeframe?,
    val volumeSemantics: DatasetVolumeSemantics = DatasetVolumeSemantics.UNKNOWN,
    val timezoneOfSession: String = "UTC",
    val isSynthetic: Boolean,
    val maxFileBytes: Long = DEFAULT_MAX_FILE_BYTES,
    val maxRowChars: Int = DEFAULT_MAX_ROW_CHARS,
    /**
     * SHA-256 of the source file when the bytes were verified outside the importer (for example by
     * the Phase 04 downloader). Used as manifest provenance only when no ingestor sidecar supplies
     * its own checksum; a malformed value is ignored, never stored as a checksum.
     */
    val sourceChecksumSha256: String? = null,
    /** Instrument kind (Phase 04). Futures-exchange venues require [InstrumentType.FUTURES]. */
    val instrumentType: InstrumentType = InstrumentType.UNKNOWN,
    /** Source revision (file revision, upstream commit, export id); stored as provenance when valid. */
    val sourceRevision: String? = null,
    /** Corporate-action treatment (Phase 04). Equity data must state ADJUSTED or UNADJUSTED. */
    val corporateActionAdjustment: CorporateActionAdjustment = CorporateActionAdjustment.UNKNOWN,
    /**
     * Explicit exchange session calendar for gap detection (Phase 04). When set, missing bars in
     * holidays and non-trading hours are expected closures, not gaps. Null keeps the FX-only
     * weekend rule. The calendar time zone must match [timezoneOfSession].
     */
    val sessionCalendar: ExchangeCalendar? = null,
    /**
     * Heap budget for the parsed rows. The rows are held in memory until the atomic commit, so a file
     * that does not fit is refused with a typed error instead of running the app out of memory.
     */
    val maxTableBytes: Long = defaultMaxTableBytes(),
    /** What the reader of another format has to say about these rows. Added to the quality report. */
    val notes: List<String> = emptyList(),
    /** Mean spread that the reader of another format measured before it dropped the quotes. */
    val averageSpread: Double? = null,
    /**
     * The file has [DatasetFuturesDetail.COLUMNS], each as it was known at the close of its bar. Only a reader that knows
     * the publication times of the source can say so. In every other file such a column is left out.
     */
    val statesFutures: Boolean = false,
    /** The file has [DatasetOther.COLUMNS]. Only [SideBySide] writes such a file. */
    val other: DatasetOther? = null,
) {
    companion object {
        const val DEFAULT_MAX_FILE_BYTES: Long = 2L * 1024 * 1024 * 1024
        const val DEFAULT_MAX_ROW_CHARS: Int = 4 * 1024

        /** Half of the largest heap this process may use. */
        fun defaultMaxTableBytes(): Long = Runtime.getRuntime().maxMemory() / 2
    }
}

/**
 * Streaming CSV importer (V5 H01). Pipeline: parse → validate → quality report → fingerprint →
 * manifest → atomic catalog commit. Input is untrusted: size and row-length limits, no full-file
 * read, every rejected row is counted (first [DatasetManifest.MAX_ROW_ERRORS] listed), and any
 * failure returns [ImportResult.Rejected] with nothing written. No network access.
 */
class CsvDatasetImporter(
    private val catalog: DatasetCatalog,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    /** Imports [file]; reads a Dukascopy `IngestManifest` sidecar (`<name>.manifest.json` or `manifest.json`) if present. */
    fun importFile(file: File, request: CsvImportRequest): ImportResult {
        if (!file.isFile) return ImportResult.Rejected("NOT_FOUND", "File not found.")
        if (file.length() > request.maxFileBytes) return tooLarge(request)
        val sidecar = listOf(File(file.parentFile, file.nameWithoutExtension + ".manifest.json"), File(file.parentFile, "manifest.json"))
            .firstOrNull { it.isFile && it.length() < 16L * 1024 * 1024 }?.readText(Charsets.UTF_8)
        return file.inputStream().use { import(it, request, file.length(), sidecar) }
    }

    fun import(input: InputStream, request: CsvImportRequest, sizeHintBytes: Long? = null, ingestManifestJson: String? = null): ImportResult {
        if (sizeHintBytes != null && sizeHintBytes > request.maxFileBytes) return tooLarge(request)
        when (val check = DatasetSemanticsGuard.validateRequest(request)) {
            is DatasetSemanticsGuard.Check.Rejected -> return ImportResult.Rejected(check.code, check.message)
            DatasetSemanticsGuard.Check.Ok -> Unit
        }
        val sourceInfo = ingestManifestJson?.let { json ->
            when (val parsed = parseSourceManifest(json)) {
                is SidecarParse.Ok -> parsed.info
                is SidecarParse.Bad -> return ImportResult.Rejected(parsed.code, parsed.message)
            }
        }
        val counting = CountingInputStream(input, request.maxFileBytes)
        return try {
            parseAndRegister(InputStreamReader(counting, Charsets.UTF_8), request, sourceInfo)
        } catch (e: FileTooLargeException) {
            tooLarge(request)
        }
    }

    private fun parseAndRegister(reader: Reader, request: CsvImportRequest, sourceInfo: SourceManifestInfo?): ImportResult {
        val lines = BoundedLineReader(reader, request.maxRowChars)
        val headerLine = lines.next() ?: return ImportResult.Rejected("EMPTY_FILE", "The file is empty.")
        if (headerLine.tooLong) return ImportResult.Rejected("HEADER_TOO_LONG", "Header exceeds ${request.maxRowChars} characters.")
        val header = headerLine.text.removePrefix("\uFEFF")
        val delimiter = detectDelimiter(header)
        val names = splitRow(header, delimiter).map { it.trim().lowercase() }
        val index = HashMap<String, Int>()
        val ignored = ArrayList<String>()
        names.forEachIndexed { i, n ->
            val key = ALIASES[n] ?: n.takeIf { request.statesFutures && it in DatasetFuturesDetail.COLUMNS || request.other != null && it in DatasetOther.COLUMNS }
            if (key == null || index.containsKey(key)) ignored.add(n.ifBlank { "<blank $i>" }) else index[key] = i
        }
        // An export that writes no offset beside each time can state UTC in the name of the column.
        val utcStated = index["timestamp"]?.let { names[it] in UTC_COLUMNS } == true
        val tsCol = index["timestamp"] ?: return ImportResult.Rejected("MISSING_COLUMNS", "A timestamp column is required.")
        val ohlcCols = listOf("open", "high", "low", "close").map { index[it] }
        val hasOhlc = ohlcCols.all { it != null }
        if (!hasOhlc && ohlcCols.any { it != null }) return ImportResult.Rejected("MISSING_COLUMNS", "Open, high, low and close must all be present or all absent.")
        val bidCol = index["bid"]
        val askCol = index["ask"]
        val hasQuotes = bidCol != null && askCol != null
        val priceCol = index["price"]
        val sizeCol = index["size"]
        val hasTrades = priceCol != null && sizeCol != null
        if (!hasOhlc && !hasQuotes && !hasTrades) return ImportResult.Rejected("MISSING_COLUMNS", "Need open/high/low/close, bid/ask or price/size columns.")
        if (hasOhlc && request.timeframe == null) return ImportResult.Rejected("TIMEFRAME_REQUIRED", "A bar timeframe is required for OHLC files.")
        val volCol = index["volume"]
        val sideCol = index["side"]
        val availCol = index["available"]
        val turnoverCol = index["turnover"]
        val takerBuyCol = index["taker_buy_volume"]
        val futuresCols = DatasetFuturesDetail.COLUMNS.map { index[it] }
        val hasFutures = hasOhlc && futuresCols.any { it != null }
        val otherCols = DatasetOther.COLUMNS.map { index[it] }
        var droppedDetail = 0L
        var droppedFutures = 0L
        var still = 0L
        var quotes = 0L
        var spreads = 0.0
        var cutShort = 0L

        val table = RecordTable()
        val rowErrors = ArrayList<RowError>()
        var rejected = 0L
        var fileFormat: TsFormat? = null
        val now = nowMs()
        val maxTs = now + DAY_MS
        val barMs = if (hasOhlc) request.timeframe!!.minutes * 60_000L else 0L
        var lineNo = 1L
        var dataRows = 0L
        var allVolume = true
        var allQuotes = true
        var allSides = true

        fun reject(code: String, message: String) {
            rejected++
            if (rowErrors.size < DatasetManifest.MAX_ROW_ERRORS) rowErrors.add(RowError(lineNo, code, message))
        }

        while (true) {
            val line = lines.next() ?: break
            lineNo++
            if (line.tooLong) { dataRows++; reject("ROW_TOO_LONG", "Row exceeds ${request.maxRowChars} characters."); continue }
            if (line.text.isBlank()) continue
            dataRows++
            val f = splitRow(line.text, delimiter)
            if (f.size < names.size) { reject("FIELD_COUNT", "Expected ${names.size} fields, found ${f.size}."); continue }
            val ts = parseTimestamp(f[tsCol].trim(), utcStated)
            when (ts) {
                is TsParse.Bad -> { reject(ts.code, ts.message); continue }
                is TsParse.Ok -> {
                    if (fileFormat == null) fileFormat = ts.format
                    else if (fileFormat != ts.format) {
                        return ImportResult.Rejected("MIXED_TIMESTAMP_FORMATS", "Line $lineNo uses ${ts.format.label}; earlier rows use ${fileFormat.label}. One format per file.", rowErrors.toList())
                    }
                    if (ts.epochMs < MIN_TS_MS || ts.epochMs > maxTs) { reject("TIMESTAMP_OUT_OF_RANGE", "Timestamp must be between 1990-01-01 and now + 1 day."); continue }
                }
            }
            val epochMs = (ts as TsParse.Ok).epochMs
            fun num(col: Int?): NumParse = if (col == null) NumParse.Absent else parseNumber(f[col])

            var o: Double? = null; var h: Double? = null; var l: Double? = null; var c: Double? = null
            if (hasOhlc) {
                val vals = ohlcCols.map { num(it) }
                if (vals.any { it is NumParse.Bad || it is NumParse.Absent }) { reject("INVALID_PRICE", "Open, high, low and close must be finite numbers."); continue }
                val (vo, vh, vl, vc) = vals.map { (it as NumParse.Ok).value }
                if (vo <= 0.0 || vh <= 0.0 || vl <= 0.0 || vc <= 0.0) { reject("NON_POSITIVE_PRICE", "Prices must be positive."); continue }
                if (vh < vl) { reject("HIGH_BELOW_LOW", "High is below low."); continue }
                if (vo > vh || vo < vl || vc > vh || vc < vl) { reject("OHLC_OUT_OF_RANGE", "Open and close must lie within [low, high]."); continue }
                o = vo; h = vh; l = vl; c = vc
            }
            var vol: Double? = null
            when (val v = num(volCol)) {
                is NumParse.Bad -> { reject("INVALID_VOLUME", "Volume must be a finite number."); continue }
                is NumParse.Ok -> { if (v.value < 0.0) { reject("NEGATIVE_VOLUME", "Volume is negative."); continue }; vol = v.value }
                NumParse.Absent -> Unit
            }
            var bid: Double? = null; var ask: Double? = null
            if (hasQuotes) {
                val b = num(bidCol); val a = num(askCol)
                if (b is NumParse.Bad || a is NumParse.Bad) { reject("INVALID_QUOTE", "Bid and ask must be finite numbers."); continue }
                if (b is NumParse.Ok && a is NumParse.Ok) {
                    if (b.value <= 0.0 || a.value <= 0.0) { reject("NON_POSITIVE_PRICE", "Bid and ask must be positive."); continue }
                    if (a.value < b.value) { reject("CROSSED_QUOTE", "Ask is below bid."); continue }
                    bid = b.value; ask = a.value
                } else if (!hasOhlc && !hasTrades) { reject("INVALID_QUOTE", "Bid and ask are required in a quote file."); continue }
            }
            var price: Double? = null; var size: Double? = null
            if (hasTrades) {
                val p = num(priceCol); val s = num(sizeCol)
                if (p is NumParse.Bad || s is NumParse.Bad) { reject("INVALID_TRADE", "Price and size must be finite numbers."); continue }
                if (p is NumParse.Ok && s is NumParse.Ok) {
                    if (p.value <= 0.0) { reject("NON_POSITIVE_PRICE", "Trade price must be positive."); continue }
                    if (s.value < 0.0) { reject("NEGATIVE_VOLUME", "Trade size is negative."); continue }
                    price = p.value; size = s.value
                } else if (!hasOhlc && !hasQuotes) { reject("INVALID_TRADE", "Price and size are required in a trade file."); continue }
            }
            var side: String? = null
            if (sideCol != null) {
                val raw = f[sideCol].trim().trim('"').lowercase()
                side = when (raw) {
                    "" -> null
                    "buy", "b" -> "BUY"
                    "sell", "s" -> "SELL"
                    "unknown", "u" -> "UNKNOWN"
                    else -> { reject("INVALID_SIDE", "Side must be buy, sell or unknown."); continue }
                }
            }
            var availableAt: Long? = null
            if (availCol != null) {
                val rawAvail = f[availCol].trim().trim('"')
                if (rawAvail.isNotEmpty()) {
                    when (val parsed = parseTimestamp(rawAvail)) {
                        is TsParse.Bad -> { reject("INVALID_AVAILABILITY", "Availability time is not epoch ms, epoch s or ISO-8601 with offset."); continue }
                        is TsParse.Ok -> {
                            if (parsed.epochMs < epochMs) { reject("AVAILABILITY_BEFORE_EVENT", "Availability time is earlier than the event time."); continue }
                            // Timestamps are bar opens. The final values of a bar cannot be known before it closes.
                            if (parsed.epochMs < epochMs + barMs - BAR_CLOSE_TOLERANCE_MS) { reject("AVAILABILITY_BEFORE_BAR_CLOSE", "Availability time is earlier than the close of the bar (open time plus timeframe)."); continue }
                            availableAt = parsed.epochMs
                        }
                    }
                }
            }
            var turnover: Double? = null
            var takerBuy: Double? = null
            if (hasOhlc && vol != null) {
                // A value that contradicts its bar is left out and counted; the bar itself stays.
                fun detail(col: Int?, fits: (Double) -> Boolean): Double? {
                    val parsed = num(col)
                    if (parsed is NumParse.Absent) return null
                    val value = (parsed as? NumParse.Ok)?.value
                    if (value != null && value >= 0.0 && fits(value)) return value
                    droppedDetail++
                    return null
                }
                turnover = detail(turnoverCol) { DatasetTradeDetail.turnoverFits(it, vol, l!!, h!!) }
                takerBuy = detail(takerBuyCol) { DatasetTradeDetail.boughtFits(it, vol) }
            }
            val futures = if (!hasFutures) null else DatasetFuturesDetail.state { k ->
                when (val parsed = num(futuresCols[k])) {
                    NumParse.Absent -> null
                    is NumParse.Bad -> { droppedFutures++; null }
                    is NumParse.Ok -> parsed.value.takeIf { DatasetFuturesDetail.fits(k, it) } ?: run { droppedFutures++; null }
                }
            }
            if (hasOhlc && vol == null) allVolume = false
            if (vol == 0.0 && h != null && h == l) still++
            if (bid != null && ask != null) { quotes++; spreads += ask - bid }
            if (bid == null || ask == null) allQuotes = false
            if (side != "BUY" && side != "SELL") allSides = false
            // A bar that ends after the next one starts would let a decision at its close trade at an earlier price.
            if (hasOhlc && table.size > 0 && epochMs - table.timestamp(table.size - 1) in 1 until barMs) {
                table.removeLast()
                cutShort++
                reject("BAR_CUT_SHORT", "This bar starts before the bar above it is complete. The bar above was left out.")
            }
            if (table.bytesForNextRow() > request.maxTableBytes) {
                return ImportResult.Rejected("TOO_LARGE_FOR_MEMORY", "The file needs more than ${request.maxTableBytes / (1024 * 1024)} MB of memory after ${table.size} rows. Split it into shorter date ranges and import each one.", rowErrors.toList())
            }
            table.add(DatasetRecord(epochMs, o, h, l, c, vol, bid, ask, price, size, side, availableAt, turnover, takerBuy, futures,
                if (request.other == null) null else DatasetOther.bar { k -> (num(otherCols[k]) as? NumParse.Ok)?.value }))
        }
        if (dataRows == 0L) return ImportResult.Rejected("NO_DATA_ROWS", "The file has a header but no data rows.")
        if (table.size == 0) return ImportResult.Rejected("NO_VALID_ROWS", "No row passed validation ($rejected rejected).", rowErrors.toList())

        if (cutShort * 2 > dataRows) return ImportResult.Rejected("WRONG_TIMEFRAME", "The bars follow each other in less than ${request.timeframe!!.label}. Choose the timeframe of the file.", rowErrors.toList())

        val hasVolume = hasOhlc && volCol != null && allVolume && request.volumeSemantics != DatasetVolumeSemantics.ABSENT
        val capabilities = DatasetCapabilities(
            hasVolume = hasVolume,
            hasAggressorSide = sideCol != null && allSides,
            hasBookDepth = false,
            hasTradeIds = false,
            hasBidAskQuotes = hasQuotes && allQuotes,
        )
        val eventKinds = buildSet {
            if (hasOhlc) add(CanonicalEventKind.CANDLE)
            if (hasQuotes) add(CanonicalEventKind.QUOTE)
            if (hasTrades) add(CanonicalEventKind.TRADE)
        }
        val timeframe = if (hasOhlc) request.timeframe else null
        val sourceRevision = request.sourceRevision?.trim()
        val provenance = DataProvenance(
            providerId = sourceInfo?.provider ?: request.source,
            feedId = "file-import",
            providerSymbol = request.instrument,
            sourceRef = request.source,
            licenseLabel = request.licence.label + (if (request.licenceText.isBlank()) "" else ": " + request.licenceText.take(200)),
            fetchedAtEpochMs = now,
            checksumSha256 = sourceInfo?.checksumSha256 ?: request.sourceChecksumSha256?.trim()?.lowercase()?.takeIf { SHA256_HEX.matches(it) },
            providerVersion = DatasetManifest.INGESTOR_VERSION,
            sourceRevision = sourceRevision,
        )
        val quality = runCatching { qualityReport(table, timeframe, request, provenance) }.getOrElse {
            return ImportResult.Rejected("QUALITY_REPORT_FAILED", "The quality report could not be computed; nothing was imported.")
        }
        val availability = DatasetAvailability.of(table, barMs)
        val tradeDetail = if (hasVolume) DatasetTradeDetail.of(table, droppedDetail) else null
        val futuresDetail = DatasetFuturesDetail.of(table, droppedFutures)
        val withImportIssues = quality.copy(
            issues = quality.issues + buildList {
                if (rejected > 0) add("$rejected row(s) rejected during import (first ${rowErrors.size} listed in the manifest).")
                if (cutShort > 0) add("$cutShort bar(s) were cut short by the next bar, as after an outage of an exchange. They were left out.")
                addAll(request.notes)
                if (still > 0 && !request.isSynthetic) add("$still bar(s) have no volume and one price: the source filled a time without trading.")
                if (ignored.isNotEmpty()) add("Ignored column(s): ${ignored.joinToString()}.")
                if (hasOhlc && !hasVolume) add("Source has no usable volume: volume-based engines report UNAVAILABLE.")
                if (sourceInfo?.status == "PARTIAL") add("Ingestor manifest status is PARTIAL: the source export was incomplete.")
                if (!request.isSynthetic && (request.assetClass == AssetClass.EQUITY || request.instrumentType == InstrumentType.EQUITY) && request.corporateActionAdjustment == CorporateActionAdjustment.UNADJUSTED) {
                    add("Prices are unadjusted for corporate actions: a split or dividend can look like a price jump.")
                }
                if (availability != null) {
                    if (availability.rowsUnknown > 0) add("${availability.rowsUnknown} of ${table.size} row(s) state no availability time: a point-in-time replay withholds them unless told to assume their event time.")
                    if (hasOhlc && availability.maxLagMs > 0) add("Bars became available up to ${availability.maxLagMs} ms after their close: engines delay every decision on this dataset by that long.")
                }
                if (droppedDetail > 0) add("$droppedDetail turnover or taker buy value(s) contradict their bar and were left out.")
                if (droppedFutures > 0) add("$droppedFutures funding or position value(s) cannot be true and were left out.")
                if (!request.statesFutures && ignored.any { it.filter(Char::isLetter) in OPEN_INTEREST_NAMES }) add("The open interest was left out: the file does not say when it was published.")
                val calendar = request.sessionCalendar
                if (calendar != null && timeframe != null && !request.isSynthetic) {
                    add("Session calendar '${calendar.id.take(60)}' applied: missing bars in holidays and non-trading hours are expected closures, not gaps (holiday source: ${calendar.holidaySource.take(60)}).")
                }
            },
        )

        val fingerprint = fingerprint(table, timeframe, hasOhlc, hasQuotes, hasTrades, hasVolume, sideCol != null)
        val resolution = DatasetResolution(timeframe)
        // Instrument identity is part of the ID, so identical candles for spot gold and COMEX gold
        // futures (or two venues) never collapse into one deduplicated dataset.
        val identity = "${idPart(request.instrument)}|${request.assetClass.name}|${idPart(request.venue)}|${request.instrumentType.name}|${resolution.label}"
        // The same prices known at other times are other point-in-time data. Only datasets that state
        // availability or trade detail get an extra part, so every earlier dataset ID stays the same.
        val extras = listOfNotNull(availability?.fingerprint, tradeDetail?.fingerprint, request.other?.let { "other|${idPart(it.instrument)}|${idPart(it.venue)}" }).joinToString("") { "|$it" }
        val datasetId = "ds-" + Hashing.sha256("$fingerprint|$identity$extras").take(32)

        var first = Long.MAX_VALUE
        var last = Long.MIN_VALUE
        for (i in 0 until table.size) { val t = table.timestamp(i); if (t < first) first = t; if (t > last) last = t }
        val manifest = DatasetManifest(
            datasetId = datasetId,
            fingerprint = fingerprint,
            source = request.source,
            licence = request.licence,
            licenceText = request.licenceText,
            instrument = request.instrument,
            assetClass = request.assetClass,
            venue = request.venue,
            eventKinds = eventKinds,
            resolution = resolution,
            timeRangeUtc = TimeRangeUtc(first, last),
            timezoneOfSession = request.timezoneOfSession,
            volumeSemantics = if (hasVolume) request.volumeSemantics else DatasetVolumeSemantics.ABSENT,
            capabilities = capabilities,
            qualityReport = withImportIssues,
            recordCount = table.size.toLong(),
            rejectedRowCount = rejected,
            rowErrorsSample = rowErrors.toList(),
            ignoredColumns = ignored.toList(),
            sourceManifest = sourceInfo,
            ingestorVersion = DatasetManifest.INGESTOR_VERSION,
            importedAtUtc = now,
            isSynthetic = request.isSynthetic,
            instrumentType = request.instrumentType,
            sourceRevision = sourceRevision,
            corporateActionAdjustment = request.corporateActionAdjustment,
            sessionCalendar = request.sessionCalendar?.info(),
            availability = availability,
            tradeDetail = tradeDetail,
            averageSpread = if (quotes > 0) spreads / quotes else request.averageSpread,
            futuresDetail = futuresDetail,
            other = request.other,
        )
        return when (val outcome = catalog.get(datasetId)?.let { RegisterOutcome.AlreadyPresent(it) } ?: catalog.register(manifest, table)) {
            is RegisterOutcome.Registered -> ImportResult.Success(outcome.manifest, deduplicated = false)
            is RegisterOutcome.AlreadyPresent -> alreadyPresent(outcome.manifest, manifest)
            is RegisterOutcome.Failed -> ImportResult.Rejected(outcome.code, outcome.message)
        }
    }

    /**
     * The content is already in the catalog. The stored manifest stays as it is; what the new import
     * states differently is reported and audited. Real and synthetic claims about the same records
     * cannot both be true, so that conflict is refused.
     */
    private fun alreadyPresent(stored: DatasetManifest, offered: DatasetManifest): ImportResult {
        if (stored.isSynthetic != offered.isSynthetic) {
            return ImportResult.Rejected(
                "SYNTHETIC_STATUS_CONFLICT",
                "The same records are already in the catalog as ${if (stored.isSynthetic) "synthetic" else "historical market"} data (${stored.datasetId}). Quarantine that dataset first if it was declared wrongly.",
            )
        }
        val differences = provenanceDifferences(stored, offered)
        catalog.recordProvenanceDifferences(stored.datasetId, differences)
        return ImportResult.Success(stored, deduplicated = true, provenanceDifferences = differences)
    }

    private fun provenanceDifferences(stored: DatasetManifest, offered: DatasetManifest): List<ProvenanceDifference> = buildList {
        fun compare(field: String, a: Any?, b: Any?) { if (a != b) add(ProvenanceDifference(field, a?.toString() ?: "not stated", b?.toString() ?: "not stated")) }
        compare("source", stored.source, offered.source)
        compare("source revision", stored.sourceRevision, offered.sourceRevision)
        compare("licence", stored.licence, offered.licence)
        compare("licence text", stored.licenceText, offered.licenceText)
        compare("volume meaning", stored.volumeSemantics, offered.volumeSemantics)
        compare("corporate actions", stored.corporateActionAdjustment, offered.corporateActionAdjustment)
        compare("session timezone", stored.timezoneOfSession, offered.timezoneOfSession)
        compare("session calendar", stored.sessionCalendar, offered.sessionCalendar)
        compare("source checksum", stored.qualityReport.provenance?.checksumSha256, offered.qualityReport.provenance?.checksumSha256)
    }

    /** One part of the identity string. The separator is escaped so two different names cannot read the same. */
    private fun idPart(text: String): String = text.trim().uppercase().replace("%", "%25").replace("|", "%7C")

    private fun fingerprint(table: RecordTable, timeframe: Timeframe?, hasOhlc: Boolean, hasQuotes: Boolean, hasTrades: Boolean, hasVolume: Boolean, hasSide: Boolean): String {
        // OHLC-only files hash exactly like DatasetFingerprint.v2 over their candles, so a series
        // loaded from the catalog reproduces the manifest fingerprint.
        if (hasOhlc && !hasQuotes && !hasTrades && !hasSide) {
            val h = DatasetFingerprint.hasher(timeframe?.minutes)
            val row = arrayOfNulls<Double>(5)
            for (i in 0 until table.size) {
                row[0] = table.value(i, RecordTable.OPEN); row[1] = table.value(i, RecordTable.HIGH)
                row[2] = table.value(i, RecordTable.LOW); row[3] = table.value(i, RecordTable.CLOSE)
                row[4] = if (hasVolume) table.value(i, RecordTable.VOLUME) else null
                h.add(table.timestamp(i), row, table.futuresAt(i), table.otherAt(i))
            }
            return h.finish()
        }
        val cols = listOf("open", "high", "low", "close", "volume", "bid", "ask", "price", "size", "side")
        val h = DatasetFingerprint.hasher(timeframe?.minutes, cols)
        val row = arrayOfNulls<Double>(cols.size)
        for (i in 0 until table.size) {
            for (c in 0 until RecordTable.COLUMN_COUNT) row[c] = table.value(i, c)
            if (!hasVolume) row[RecordTable.VOLUME] = null
            row[9] = when (table.sideAt(i)) { "BUY" -> 1.0; "SELL" -> 2.0; "UNKNOWN" -> 3.0; else -> null }
            h.add(table.timestamp(i), row, table.futuresAt(i))
        }
        return h.finish()
    }

    private fun qualityReport(table: RecordTable, timeframe: Timeframe?, request: CsvImportRequest, provenance: DataProvenance): SeriesQualityReport {
        val isSynthetic = request.isSynthetic
        if (timeframe != null) {
            // An explicit exchange calendar (sessions, holidays, early closes) defines expected
            // closures. Without one, spot FX and spot metals trade 24x5: missing bars inside the Friday-17:00 to
            // Sunday-17:00 New York closure are reported as expected closures, not as data gaps.
            // Futures and synthetic series keep the plain gap rule when no calendar is given.
            val calendar = request.sessionCalendar
            val expectedClosure: ExpectedClosureRule? = when {
                isSynthetic -> null
                calendar != null -> calendar
                // Spot metals trade the same 24x5 week as spot FX.
                (request.assetClass == AssetClass.FX || request.assetClass == AssetClass.METAL) && request.instrumentType != InstrumentType.FUTURES -> MarketSessions.FX_WEEKEND
                else -> null
            }
            // Validate through the indexed reader: no List<Candle> is materialised for large imports.
            val report = DataQualityValidator.validateSeries(table.candleReader(), timeframe, nowMs = null, isSynthetic = isSynthetic, provenance = provenance, expectedClosure = expectedClosure)
            val conflicts = conflictingDuplicates(table)
            return if (conflicts > 0) report.copy(issues = report.issues + "$conflicts duplicate timestamp(s) carry conflicting values (DuplicateClassification.CONFLICT).") else report
        }
        // Event-level data: ordering and duplicate checks; bar gap detection does not apply.
        val flags = LinkedHashSet<DataQualityState>()
        val issues = ArrayList<String>()
        var duplicates = 0
        var outOfOrder = 0
        for (i in 1 until table.size) {
            val prev = table.timestamp(i - 1)
            val cur = table.timestamp(i)
            if (cur == prev && table[i] == table[i - 1]) { duplicates++; flags.add(DataQualityState.DUPLICATE) }
            if (cur < prev) { outOfOrder++; flags.add(DataQualityState.CLOCK_SKEW) }
        }
        if (duplicates > 0) issues.add("$duplicates exact duplicate event(s).")
        if (outOfOrder > 0) issues.add("$outOfOrder out-of-order event timestamp(s).")
        issues.add("Event-level data: bar gap detection is not applicable.")
        if (isSynthetic) flags.add(DataQualityState.SYNTHETIC)
        val nonSynthetic = flags.filter { it != DataQualityState.SYNTHETIC }
        val quality = when {
            nonSynthetic.isEmpty() && isSynthetic -> DataQualityState.SYNTHETIC
            nonSynthetic.isEmpty() -> DataQualityState.VALID
            else -> MarketDataNormalizer.aggregate(nonSynthetic)
        }
        return SeriesQualityReport(
            quality = quality, issues = issues, flags = flags.toList(), candleCount = 0,
            firstEventMs = if (table.size > 0) table.timestamp(0) else null,
            lastEventMs = if (table.size > 0) table.timestamp(table.size - 1) else null,
            duplicateCount = duplicates, outOfOrderCount = outOfOrder, gapCount = 0, gaps = emptyList(),
            invalidValueCount = 0, clockSkewCount = 0, stale = false, delayed = false, provenance = provenance, isSynthetic = isSynthetic,
        )
    }

    /**
     * Count of timestamps that appear more than once with different values. Uses a primitive
     * index merge sort and column-wise comparison: no boxed index list, selector keys or
     * per-row record objects (a 1M-row import needs two IntArrays instead of tens of MB of boxes).
     */
    private fun conflictingDuplicates(table: RecordTable): Int {
        val n = table.size
        if (n < 2) return 0
        // Fast path: time-ordered input (the normal export) needs no index sort and no extra arrays.
        var ordered = true
        var previous = table.timestamp(0)
        for (i in 1 until n) {
            val ts = table.timestamp(i)
            if (ts < previous) { ordered = false; break }
            previous = ts
        }
        if (ordered) return countConflicts(table, null)
        val order = IntArray(n) { it }
        val buffer = IntArray(n)
        mergeSortByTimestamp(table, order, buffer, 0, n)
        return countConflicts(table, order)
    }

    private fun countConflicts(table: RecordTable, order: IntArray?): Int {
        val n = table.size
        var conflicts = 0
        var i = 0
        while (i < n) {
            var j = i + 1
            var conflict = false
            val rowI = order?.get(i) ?: i
            val ts = table.timestamp(rowI)
            while (j < n) {
                val rowJ = order?.get(j) ?: j
                if (table.timestamp(rowJ) != ts) break
                if (!table.sameValues(rowJ, rowI)) conflict = true
                j++
            }
            if (conflict) conflicts++
            i = j
        }
        return conflicts
    }

    private fun mergeSortByTimestamp(table: RecordTable, order: IntArray, buffer: IntArray, lo: Int, hi: Int) {
        if (hi - lo < 2) return
        val mid = (lo + hi) ushr 1
        mergeSortByTimestamp(table, order, buffer, lo, mid)
        mergeSortByTimestamp(table, order, buffer, mid, hi)
        if (table.timestamp(order[mid - 1]) <= table.timestamp(order[mid])) return
        var i = lo
        var j = mid
        var k = lo
        while (i < mid && j < hi) {
            if (table.timestamp(order[i]) <= table.timestamp(order[j])) buffer[k++] = order[i++] else buffer[k++] = order[j++]
        }
        while (i < mid) buffer[k++] = order[i++]
        while (j < hi) buffer[k++] = order[j++]
        System.arraycopy(buffer, lo, order, lo, hi - lo)
    }

    private fun tooLarge(request: CsvImportRequest) = ImportResult.Rejected("FILE_TOO_LARGE", "File exceeds the ${request.maxFileBytes}-byte limit.")

    private sealed interface SidecarParse {
        data class Ok(val info: SourceManifestInfo) : SidecarParse
        data class Bad(val code: String, val message: String) : SidecarParse
    }

    private fun parseSourceManifest(json: String): SidecarParse {
        val obj: JsonObject = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrElse {
            return SidecarParse.Bad("SOURCE_MANIFEST_INVALID", "The ingestor manifest is not valid JSON.")
        }
        fun str(k: String): String? = (obj[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val status = str("status") ?: "UNKNOWN"
        val licence = str("license_status") ?: "UNKNOWN"
        if (status == "FAILED" || status == "BLOCKED") return SidecarParse.Bad("SOURCE_MANIFEST_NOT_COMPLETED", "The ingestor manifest reports status $status.")
        if (licence == "BLOCKED") return SidecarParse.Bad("LICENCE_BLOCKED", "The ingestor manifest reports licence status BLOCKED.")
        val rows = (obj["rows"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
        return SidecarParse.Ok(SourceManifestInfo(provider = str("provider") ?: "unknown", licenseStatus = licence, status = status, checksumSha256 = str("checksum_sha256"), rows = rows))
    }

    internal enum class TsFormat(val label: String) { EPOCH_MS("epoch milliseconds"), EPOCH_S("epoch seconds"), ISO_8601("ISO-8601 with offset"), DAY_FIRST("day.month.year") }

    private sealed interface TsParse {
        data class Ok(val epochMs: Long, val format: TsFormat) : TsParse
        data class Bad(val code: String, val message: String) : TsParse
    }

    private sealed interface NumParse {
        data class Ok(val value: Double) : NumParse
        data object Absent : NumParse
        data object Bad : NumParse
    }

    private fun parseNumber(raw: String): NumParse {
        val s = raw.trim().trim('"')
        if (s.isEmpty()) return NumParse.Absent
        val d = s.toDoubleOrNull() ?: return NumParse.Bad
        return if (d.isFinite()) NumParse.Ok(d) else NumParse.Bad
    }

    private fun parseTimestamp(raw: String, utcStated: Boolean = false): TsParse {
        val s = raw.trim('"')
        if (s.isEmpty()) return TsParse.Bad("TIMESTAMP_MISSING", "Timestamp is empty.")
        if (INTEGER.matches(s)) {
            val v = s.toLongOrNull() ?: return TsParse.Bad("TIMESTAMP_INVALID", "Timestamp is out of range.")
            return if (kotlin.math.abs(v) >= EPOCH_MS_THRESHOLD) TsParse.Ok(v, TsFormat.EPOCH_MS)
            else if (kotlin.math.abs(v) > Long.MAX_VALUE / 1000) TsParse.Bad("TIMESTAMP_INVALID", "Timestamp is out of range.")
            else TsParse.Ok(v * 1000L, TsFormat.EPOCH_S)
        }
        DAY_FIRST.matchEntire(s)?.let { match ->
            val (day, month, year, hour, minute, second, fraction, offset) = match.destructured
            if (offset.isEmpty() && !utcStated) return TsParse.Bad("TIMESTAMP_NO_OFFSET", "The time has no UTC offset, and the column is not named as UTC or GMT.")
            return runCatching {
                val local = LocalDateTime.of(year.toInt(), month.toInt(), day.toInt(), hour.toInt(), minute.toInt(), second.toInt())
                TsParse.Ok(local.toEpochSecond(if (offset.isEmpty()) ZoneOffset.UTC else ZoneOffset.of(offset)) * 1_000L + fraction.padEnd(3, '0').toInt(), TsFormat.DAY_FIRST)
            }.getOrElse { TsParse.Bad("TIMESTAMP_INVALID", "The date or the time does not exist.") }
        }
        return try {
            TsParse.Ok(OffsetDateTime.parse(s).toInstant().toEpochMilli(), TsFormat.ISO_8601)
        } catch (_: Exception) {
            val local = runCatching { LocalDateTime.parse(s) }.isSuccess
            if (local) TsParse.Bad("TIMESTAMP_NO_OFFSET", "ISO-8601 timestamp has no UTC offset; the time zone would be a guess.")
            else TsParse.Bad("TIMESTAMP_INVALID", "Timestamp is not epoch ms, epoch s or ISO-8601 with offset.")
        }
    }

    private fun detectDelimiter(header: String): Char {
        val counts = listOf(',', ';', '\t').associateWith { d -> header.count { it == d } }
        return counts.maxByOrNull { it.value }?.takeIf { it.value > 0 }?.key ?: ','
    }

    private fun splitRow(line: String, delimiter: Char): List<String> = line.split(delimiter).map { it.trim().trim('"') }

    private class FileTooLargeException : RuntimeException()

    private class CountingInputStream(input: InputStream, private val limit: Long) : FilterInputStream(input) {
        private var count = 0L
        override fun read(): Int {
            val b = super.read()
            if (b >= 0) bump(1)
            return b
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) bump(n.toLong())
            return n
        }
        private fun bump(n: Long) {
            count += n
            if (count > limit) throw FileTooLargeException()
        }
    }

    internal class Line(val text: String, val tooLong: Boolean)

    /** Reads lines (LF, CRLF or CR) without ever holding more than [maxChars] of one line. */
    internal class BoundedLineReader(private val reader: Reader, private val maxChars: Int) {
        private val buf = CharArray(1 shl 16)
        private var pos = 0
        private var len = 0
        private var eof = false
        private val sb = StringBuilder()

        private fun fill(): Boolean {
            if (eof) return false
            len = reader.read(buf)
            pos = 0
            if (len <= 0) { eof = true; len = 0; return false }
            return true
        }

        fun next(): Line? {
            sb.setLength(0)
            var tooLong = false
            var sawAny = false
            while (true) {
                if (pos >= len && !fill()) return if (sawAny) Line(sb.toString(), tooLong) else null
                val ch = buf[pos++]
                sawAny = true
                if (ch == '\n') return Line(sb.toString(), tooLong)
                if (ch == '\r') {
                    if (pos >= len) fill()
                    if (pos < len && buf[pos] == '\n') pos++
                    return Line(sb.toString(), tooLong)
                }
                if (sb.length < maxChars) sb.append(ch) else tooLong = true
            }
        }
    }

    companion object {
        private const val DAY_MS = 86_400_000L
        /** Some exports write the close as the last instant inside the bar (for example 09:59:59.999). */
        private const val BAR_CLOSE_TOLERANCE_MS = 1_000L
        /** 1990-01-01T00:00:00Z. */
        const val MIN_TS_MS = 631_152_000_000L
        /** Integers at or above this magnitude are epoch milliseconds (~1973 in ms, ~5138 in s). */
        private const val EPOCH_MS_THRESHOLD = 100_000_000_000L
        /** `31.01.2024 13:00:00.000`, or with ` GMT+0200` behind it, as Dukascopy exports write it. */
        private val DAY_FIRST = Regex("^(\\d{2})\\.(\\d{2})\\.(\\d{4}) (\\d{2}):(\\d{2}):(\\d{2})(?:\\.(\\d{1,3}))?(?: GMT([+-]\\d{4}))?$")
        private val UTC_COLUMNS = setOf("gmt time", "utc time", "time (utc)", "time (gmt)")
        private val INTEGER = Regex("^-?\\d{1,19}$")
        private val SHA256_HEX = Regex("^[0-9a-f]{64}$")
        private val OPEN_INTEREST_NAMES = setOf("openinterest", "openint", "oi")
        private val ALIASES = mapOf(
            "timestamp" to "timestamp", "time" to "timestamp", "datetime" to "timestamp", "date" to "timestamp", "ts" to "timestamp",
            "gmt time" to "timestamp", "utc time" to "timestamp", "time (utc)" to "timestamp", "time (gmt)" to "timestamp", "local time" to "timestamp",
            "open" to "open", "o" to "open", "high" to "high", "h" to "high", "low" to "low", "l" to "low", "close" to "close", "c" to "close",
            "volume" to "volume", "vol" to "volume", "v" to "volume",
            "bid" to "bid", "ask" to "ask",
            "price" to "price", "size" to "size", "qty" to "size", "quantity" to "size",
            "side" to "side", "aggressor" to "side", "aggressor_side" to "side",
            "turnover" to "turnover", "quote_volume" to "turnover", "quote_asset_volume" to "turnover",
            "taker_buy_volume" to "taker_buy_volume", "taker_buy_base_asset_volume" to "taker_buy_volume",
            "available_at" to "available", "availableat" to "available", "availability" to "available",
        )
    }
}
