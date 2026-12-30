package com.fot.core.p23.marketdata.catalog

import com.fot.core.model.Candle
import com.fot.core.model.FuturesState
import com.fot.core.model.Timeframe
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class DatasetQuery(
    val instrument: String? = null,
    val timeframe: Timeframe? = null,
    val eventLevelOnly: Boolean = false,
    val coversFromMs: Long? = null,
    val coversToMs: Long? = null,
    val requireVolume: Boolean = false,
    val requireBidAsk: Boolean = false,
    val requireAggressorSide: Boolean = false,
)

sealed interface QuarantineResult {
    data class Quarantined(val location: String) : QuarantineResult
    data class Refused(val code: String, val message: String) : QuarantineResult
}

/** Catalog of imported datasets (V5 H01). Datasets are immutable once registered. */
interface DatasetCatalog {
    /** Registers atomically. Returns the existing manifest when the datasetId is already present. */
    fun register(manifest: DatasetManifest, records: RecordTable): RegisterOutcome
    fun get(datasetId: String): DatasetManifest?
    fun list(): List<DatasetManifest>
    fun find(query: DatasetQuery): List<DatasetManifest>
    fun records(datasetId: String): RecordTable?
    fun quarantine(datasetId: String, reason: String): QuarantineResult
    /** Records that the same content was imported again with different provenance. */
    fun recordProvenanceDifferences(datasetId: String, differences: List<ProvenanceDifference>) {}
}

sealed interface RegisterOutcome {
    data class Registered(val manifest: DatasetManifest) : RegisterOutcome
    data class AlreadyPresent(val manifest: DatasetManifest) : RegisterOutcome
    data class Failed(val code: String, val message: String) : RegisterOutcome
}

/**
 * File-backed catalog under `<root>/v1/` (`files/fot/datasets/v1/` on device):
 * `<datasetId>/manifest.json` (P23JsonStore envelope) and `<datasetId>/records.csv`.
 * A dataset becomes visible only through one atomic directory rename from a staging folder, so a
 * crash mid-import never leaves a partial catalog entry; leftover staging folders are removed on
 * start. Deleting moves a dataset to `quarantine/` and is audited; a cited dataset is never moved.
 */
class FileDatasetCatalog(
    root: File,
    private val isCited: (String) -> Boolean = { false },
    /** Most bytes that all datasets may take together, with the removed ones. */
    private val limitBytes: () -> Long = { Long.MAX_VALUE },
    /** Storage that must stay free for the phone. */
    private val keepFreeBytes: Long = 0L,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) : DatasetCatalog {
    val baseDir: File = File(root, LAYOUT_VERSION)
    private val quarantineDir = File(baseDir, "quarantine")
    private val auditFile = File(baseDir, "audit.log")
    private val lock = Any()

    init {
        baseDir.mkdirs()
        cleanStaging()
    }

    /** Removes staging folders left by an interrupted import. Returns how many were removed. */
    fun cleanStaging(): Int {
        val leftovers = baseDir.listFiles { f -> f.isDirectory && f.name.startsWith(STAGING_PREFIX) }.orEmpty()
        leftovers.forEach { it.deleteRecursively() }
        return leftovers.size
    }

    override fun register(manifest: DatasetManifest, records: RecordTable): RegisterOutcome = synchronized(lock) {
        if (!DatasetManifest.isValidId(manifest.datasetId)) return RegisterOutcome.Failed("INVALID_ID", "Dataset id ${manifest.datasetId.take(80)} is not valid.")
        get(manifest.datasetId)?.let { return RegisterOutcome.AlreadyPresent(it) }
        val staging = File(baseDir, STAGING_PREFIX + System.nanoTime())
        val limit = limitBytes()
        val used = if (limit == Long.MAX_VALUE) 0L else sizeBytes()
        // Checked before the write too: writing until nothing is left would stop other apps.
        if (used >= limit) return full(used, limit)
        if (baseDir.usableSpace < keepFreeBytes + records.size * ROW_BYTES) return RegisterOutcome.Failed("STORAGE_LOW", "The phone has only ${baseDir.usableSpace / 1_000_000} MB of free storage.")
        try {
            if (!staging.mkdirs()) return RegisterOutcome.Failed("STORAGE_ERROR", "Could not create a staging folder.")
            writeRecords(File(staging, RECORDS_FILE), records)
            val store = P23JsonStore(File(staging, MANIFEST_FILE), DatasetManifest.serializer(), schemaVersion = DatasetManifest.SCHEMA_VERSION)
            if (!store.save(manifest)) return RegisterOutcome.Failed("STORAGE_ERROR", store.lastSaveWarning ?: "Manifest write failed.")
            File(staging, MANIFEST_FILE + ".bak1").delete()
            if (used + bytes(staging) > limit) return full(used, limit)
            val target = File(baseDir, manifest.datasetId)
            try {
                Files.move(staging.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (e: Exception) {
                get(manifest.datasetId)?.let { return RegisterOutcome.AlreadyPresent(it) }
                return RegisterOutcome.Failed("STORAGE_ERROR", "Atomic commit failed: ${e.javaClass.simpleName}.")
            }
            audit("REGISTER", manifest.datasetId, "records=${manifest.recordCount} rejected=${manifest.rejectedRowCount}")
            RegisterOutcome.Registered(manifest)
        } catch (e: Exception) {
            RegisterOutcome.Failed("STORAGE_ERROR", "Import could not be stored: ${e.javaClass.simpleName}.")
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    override fun get(datasetId: String): DatasetManifest? {
        if (!DatasetManifest.isValidId(datasetId)) return null
        return loadManifest(File(File(baseDir, datasetId), MANIFEST_FILE))
    }

    private fun loadManifest(file: File): DatasetManifest? {
        if (!file.isFile) return null
        val store = P23JsonStore(file, DatasetManifest.serializer(), schemaVersion = DatasetManifest.SCHEMA_VERSION)
        return (store.load() as? StoreLoadResult.Loaded)?.value
    }

    /**
     * Manifests that were moved to quarantine (newest copy per dataset), for display only (V5 H02
     * picker). A quarantined dataset never resolves for research.
     */
    fun quarantined(): List<DatasetManifest> =
        quarantineDir.listFiles { f -> f.isDirectory }.orEmpty()
            .sortedByDescending { it.name }
            .mapNotNull { loadManifest(File(it, MANIFEST_FILE)) }
            .distinctBy { it.datasetId }
            .sortedBy { it.datasetId }

    override fun list(): List<DatasetManifest> =
        baseDir.listFiles { f -> f.isDirectory && DatasetManifest.isValidId(f.name) }.orEmpty()
            .sortedBy { it.name }
            .mapNotNull { get(it.name) }

    /** Every dataset that holds bars of [datasetId], with itself. Two markets that [SideBySide] put together share their bars with both datasets. */
    fun sameBars(datasetId: String): Set<String> {
        fun parts(m: DatasetManifest) = m.other?.let { listOf(it.firstDatasetId, it.datasetId) } ?: listOf(m.datasetId)
        val own = get(datasetId)?.let(::parts) ?: listOf(datasetId)
        return list().filter { m -> parts(m).any { it in own } }.mapTo(HashSet(own + datasetId)) { it.datasetId }
    }

    /** Exclusive end of a complete candle archive. Unknown coverage cannot release a reservation. */
    fun coverageEnd(datasetId: String): Long? {
        val manifest = get(datasetId) ?: return null
        val step = (manifest.resolution.timeframe?.minutes ?: return null) * 60_000L
        val last = manifest.timeRangeUtc.lastEventMs
        return if (step > 0 && last in 0..(Long.MAX_VALUE - step)) last + step else null
    }

    /** Reservations are broader than price identity. Imports with matching content or the same
     * underlying instrument share a cutoff across resolutions, venues and filenames. They never share fills. */
    fun researchScope(datasetId: String): Set<String> {
        val own = get(datasetId) ?: return setOf(datasetId)
        val instruments = listOfNotNull(own.instrument, own.other?.instrument).mapTo(HashSet(), ::researchSymbol)
        val linked = sameBars(datasetId).toMutableSet()
        for (m in list()) {
            if (m.fingerprint == own.fingerprint || researchSymbol(m.instrument) in instruments ||
                m.other?.instrument?.let(::researchSymbol) in instruments) linked += m.datasetId
        }
        return linked
    }

    override fun find(query: DatasetQuery): List<DatasetManifest> = list().filter { m ->
        (query.instrument == null || m.instrument.equals(query.instrument, ignoreCase = true)) &&
            (query.timeframe == null || m.resolution.timeframe == query.timeframe) &&
            (!query.eventLevelOnly || m.resolution.timeframe == null) &&
            (query.coversFromMs == null || m.timeRangeUtc.firstEventMs <= query.coversFromMs) &&
            (query.coversToMs == null || m.timeRangeUtc.lastEventMs >= query.coversToMs) &&
            (!query.requireVolume || m.capabilities.hasVolume) &&
            (!query.requireBidAsk || m.capabilities.hasBidAskQuotes) &&
            (!query.requireAggressorSide || m.capabilities.hasAggressorSide)
    }

    override fun records(datasetId: String): RecordTable? = records(datasetId, Long.MIN_VALUE, Long.MAX_VALUE)

    /** Eligibility pass. Parse only the timestamp, even for a reserved or inaccessible interval. */
    fun times(datasetId: String, fromMs: Long, toMs: Long, visit: (Long) -> Unit): Int {
        require(DatasetManifest.isValidId(datasetId) && fromMs <= toMs)
        var count = 0
        File(File(baseDir, datasetId), RECORDS_FILE).bufferedReader(Charsets.UTF_8, 1 shl 16).useLines { lines ->
            for (row in lines.drop(1)) {
                if (row.isEmpty()) continue
                val at = row.substringBefore(',').toLong()
                if (at in fromMs..toMs) {
                    visit(at)
                    count++
                }
            }
        }
        return count
    }

    /** Rows with a timestamp in `[fromMs, toMs]`. Other rows are skipped after reading their timestamp. */
    fun records(datasetId: String, fromMs: Long, toMs: Long): RecordTable? {
        if (!DatasetManifest.isValidId(datasetId)) return null
        val file = File(File(baseDir, datasetId), RECORDS_FILE)
        if (!file.isFile) return null
        val table = RecordTable()
        file.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines.drop(1)) {
                if (line.isEmpty()) continue
                if (line.substring(0, line.indexOf(',')).toLong() in fromMs..toMs) table.add(parseRecord(line))
            }
        }
        return table
    }

    /**
     * Bars of a bar-resolution dataset read straight into candles (V5 H02): one pass, one in-memory
     * copy, no intermediate record table. Rows without OHLC are skipped as in [RecordTable.candles].
     * When [fromMs] and/or [toMs] are set, only rows with `fromMs <= openTime <= toMs` are parsed
     * and turned into candles; out-of-range rows are skipped after reading their timestamp.
     */
    fun candles(datasetId: String, expectedRows: Long = 0L, fromMs: Long? = null, toMs: Long? = null): List<Candle>? =
        readCandles(datasetId, fromMs, toMs, {}, expectedRows)

    internal fun readCandles(datasetId: String, fromMs: Long?, toMs: Long?, guard: () -> Unit, expectedRows: Long = 0L): List<Candle>? {
        if (!DatasetManifest.isValidId(datasetId)) return null
        val file = File(File(baseDir, datasetId), RECORDS_FILE)
        if (!file.isFile) return null
        val ranged = fromMs != null || toMs != null
        // A range usually covers a small part of the dataset: grow on demand instead of trusting recordCount.
        var state: FuturesState? = null
        val out = ArrayList<Candle>(if (ranged) 256 else expectedRows.coerceIn(16L, Int.MAX_VALUE.toLong() - 8).toInt())
        file.bufferedReader(Charsets.UTF_8, 1 shl 16).useLines { lines ->
            val rows = lines.iterator()
            // Files without trade details or without the values of a perpetual end before those columns.
            val columns = if (rows.hasNext()) rows.next().count { it == ',' } + 1 else 0
            val cut = IntArray(maxOf(columns, 6))
            var row = 0
            rows.forEach { line ->
                if (row++ % 4096 == 0) guard()
                if (line.isEmpty()) return@forEach
                val first = line.indexOf(',')
                if (first <= 0) return@forEach
                val ts = line.substring(0, first).toLongOrNull() ?: return@forEach
                if (fromMs != null && ts < fromMs) return@forEach
                if (toMs != null && ts > toMs) return@forEach
                var found = 1
                cut[0] = first
                var from = first + 1
                while (found < cut.size) {
                    val at = line.indexOf(',', from).let { if (it < 0) line.length else it }
                    cut[found++] = at
                    if (at == line.length) break
                    from = at + 1
                }
                if (found < 6) return@forEach
                fun field(k: Int): String = line.substring(cut[k - 1] + 1, cut[k])
                fun value(k: Int): Double? = if (k < found) field(k).takeIf { it.isNotEmpty() }?.toDouble() else null
                if (field(1).isEmpty()) return@forEach
                // Most bars state the same as the one before, so they share it.
                if (columns > FUTURES_AT) DatasetFuturesDetail.state { value(FUTURES_AT + it) }.let { if (it != state) state = it }
                out.add(
                    Candle(
                        ts, field(1).toDouble(), field(2).toDouble(), field(3).toDouble(), field(4).toDouble(),
                        value(5) ?: com.fot.core.p23.marketdata.CandleProjection.VOLUME_ABSENT_PLACEHOLDER,
                        value(TRADE_DETAIL_AT), value(TRADE_DETAIL_AT + 1), state, if (columns > OTHER_AT) DatasetOther.bar { value(OTHER_AT + it) } else null,
                    ),
                )
            }
        }
        return out
    }

    /** True when [datasetId] was moved to quarantine (it then no longer resolves). */
    fun isQuarantined(datasetId: String): Boolean =
        DatasetManifest.isValidId(datasetId) && quarantineDir.listFiles { f -> f.name.startsWith("$datasetId-") }.orEmpty().isNotEmpty()

    override fun quarantine(datasetId: String, reason: String): QuarantineResult = synchronized(lock) {
        if (!DatasetManifest.isValidId(datasetId)) return QuarantineResult.Refused("INVALID_ID", "Dataset id is not valid.")
        val dir = File(baseDir, datasetId)
        if (!dir.isDirectory) return QuarantineResult.Refused("NOT_FOUND", "No dataset $datasetId.")
        if (isCited(datasetId)) return QuarantineResult.Refused("CITED", "Dataset $datasetId is cited by an experiment and cannot be removed.")
        quarantineDir.mkdirs()
        val target = File(quarantineDir, "$datasetId-${nowMs()}")
        return try {
            Files.move(dir.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            audit("QUARANTINE", datasetId, reason.replace('\n', ' ').take(500))
            QuarantineResult.Quarantined(target.name)
        } catch (e: Exception) {
            QuarantineResult.Refused("STORAGE_ERROR", "Quarantine move failed: ${e.javaClass.simpleName}.")
        }
    }

    override fun recordProvenanceDifferences(datasetId: String, differences: List<ProvenanceDifference>) = synchronized(lock) {
        if (!DatasetManifest.isValidId(datasetId) || differences.isEmpty()) return
        audit("REIMPORT_DIFFERS", datasetId, differences.joinToString("; ") { "${it.field}: '${it.stored.take(120)}' vs '${it.offered.take(120)}'" }.replace(Regex("[\\r\\n|]+"), " "))
    }

    private fun full(used: Long, limit: Long) = RegisterOutcome.Failed("STORAGE_LIMIT",
        "Market data may take ${limit / 1_000_000} MB and takes ${used / 1_000_000} MB. Remove a dataset or raise the limit in Settings.")

    private fun bytes(dir: File): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun sizeBytes(): Long = bytes(baseDir)
    /** Storage of the datasets that were removed. They stay on the phone until [deleteRemoved]. */
    fun removedBytes(): Long = bytes(quarantineDir)

    /** Deletes the removed datasets for good. Returns the bytes that became free. */
    fun deleteRemoved(): Long = synchronized(lock) {
        var freed = 0L
        quarantineDir.listFiles { f -> f.isDirectory }.orEmpty().forEach { dir ->
            val size = bytes(dir)
            if (dir.deleteRecursively()) { freed += size; audit("DELETE_REMOVED", dir.name.substringBeforeLast('-'), "bytes=$size") }
        }
        freed
    }

    fun auditLines(): List<String> = if (auditFile.isFile) auditFile.readLines(Charsets.UTF_8) else emptyList()

    private fun audit(action: String, datasetId: String, detail: String) {
        auditFile.appendText("${nowMs()}|$action|$datasetId|$detail\n", Charsets.UTF_8)
    }

    private fun writeRecords(file: File, records: RecordTable) {
        FileOutputStream(file).use { fos ->
            val w = BufferedWriter(OutputStreamWriter(fos, Charsets.UTF_8), 1 shl 16)
            w.write(RECORDS_HEADER)
            // A row holds all columns up to the last kind that the dataset has.
            val futures = records.hasFutures || records.hasOther
            val detailed = records.hasTradeDetail || futures
            if (detailed) w.write(TRADE_DETAIL_HEADER)
            if (futures) w.write(DatasetFuturesDetail.COLUMNS.joinToString("") { ",$it" })
            if (records.hasOther) w.write(DatasetOther.COLUMNS.joinToString("") { ",$it" })
            w.write("\n")
            val sb = StringBuilder(128)
            for (i in 0 until records.size) {
                sb.setLength(0)
                sb.append(records.timestamp(i))
                for (c in 0 until RecordTable.COLUMN_COUNT) {
                    sb.append(',')
                    records.value(i, c)?.let { sb.append(it.toString()) }
                }
                sb.append(',')
                records.sideAt(i)?.let { sb.append(it) }
                sb.append(',')
                records.availableAt(i)?.let { sb.append(it) }
                fun more(column: Int) { sb.append(','); records.value(i, column)?.let { sb.append(it.toString()) } }
                if (detailed) { more(RecordTable.TURNOVER); more(RecordTable.TAKER_BUY_VOLUME) }
                if (futures) RecordTable.FUTURES.forEach(::more)
                if (records.hasOther) RecordTable.OTHERS.forEach(::more)
                sb.append('\n')
                w.write(sb.toString())
            }
            w.flush()
            fos.fd.sync()
        }
    }

    private fun parseRecord(line: String): DatasetRecord {
        val p = line.split(',')
        fun d(i: Int): Double? = p.getOrNull(i)?.takeIf { it.isNotEmpty() }?.toDouble()
        return DatasetRecord(
            timestampMs = p[0].toLong(), open = d(1), high = d(2), low = d(3), close = d(4), volume = d(5),
            bid = d(6), ask = d(7), price = d(8), size = d(9), side = p.getOrNull(10)?.takeIf { it.isNotEmpty() },
            availableAtMs = p.getOrNull(11)?.takeIf { it.isNotEmpty() }?.toLongOrNull(),
            turnover = d(TRADE_DETAIL_AT), takerBuyVolume = d(TRADE_DETAIL_AT + 1),
            futures = if (p.size > FUTURES_AT) DatasetFuturesDetail.state { d(FUTURES_AT + it) } else null,
            other = if (p.size > OTHER_AT) DatasetOther.bar { d(OTHER_AT + it) } else null,
        )
    }

    companion object {
        const val LAYOUT_VERSION = "v1"
        const val MANIFEST_FILE = "manifest.json"
        const val RECORDS_FILE = "records.csv"
        const val RECORDS_HEADER = "t,open,high,low,close,volume,bid,ask,price,size,side,available_at"
        const val TRADE_DETAIL_HEADER = ",turnover,taker_buy_volume"
        private const val TRADE_DETAIL_AT = 12
        private const val FUTURES_AT = 14
        private const val OTHER_AT = 20
        private const val STAGING_PREFIX = ".staging-"
        /** About the length of one saved row. */
        private const val ROW_BYTES = 80L
    }
}

/** Canonical only for exposure accounting. Never used to choose a price source. */
internal fun researchSymbol(text: String): String {
    val symbol = text.substringAfterLast(':').uppercase().filter { it.isLetterOrDigit() }
    return when (symbol) {
        "GOLD", "XAUUSD", "XAUUSDS" -> "XAUUSD"
        "SILVER", "XAGUSD" -> "XAGUSD"
        else -> symbol
    }
}
