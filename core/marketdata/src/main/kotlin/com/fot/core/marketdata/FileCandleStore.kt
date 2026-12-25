package com.fot.core.marketdata

import com.fot.core.model.Candle
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.TreeMap

/**
 * Plain-file candle persistence. One CSV file per series, truncated-field safe:
 * `feedId|symbol|timeframe|openTimeMs,open,high,low,close,volume`.
 *
 * Corrupt lines are skipped and counted; the store never throws on bad rows. Writes go to a temp
 * file that is synced and then replaces the target in one atomic rename, so the previous file
 * stays intact until the new one is complete. An interrupted write is recovered on the next load
 * (a complete `.csv.bak` is restored, a partial `.csv.tmp` is removed). App files live under the
 * app's private files directory and stay excluded from cloud backup by the existing backup rules.
 */
class FileCandleStore(private val directory: File) : TimeSeriesRepository {
    private val lock = Any()
    private val data = LinkedHashMap<SeriesKey, TreeMap<Long, Candle>>()
    var corruptLineCount: Int = 0
        private set
    var lastLoadError: String? = null
        private set

    /** How many writes failed since the store was opened. The bars of a failed write are in memory only. */
    var writeFailures: Int = 0
        private set

    init {
        recoverInterruptedWrites()
        load()
    }

    /** Restores a backed-up target left by an interrupted swap and discards partial temp files. */
    private fun recoverInterruptedWrites() {
        try {
            if (!directory.exists()) directory.mkdirs()
            directory.listFiles { file -> file.isFile && file.name.endsWith(BAK_SUFFIX) }?.forEach { backup ->
                val target = File(directory, backup.name.removeSuffix(BAK_SUFFIX))
                try {
                    if (!target.exists()) {
                        if (!backup.renameTo(target)) lastLoadError = "BACKUP_RESTORE_FAILED"
                    } else {
                        backup.delete()
                    }
                } catch (e: Exception) {
                    lastLoadError = e.javaClass.simpleName
                }
            }
            directory.listFiles { file -> file.isFile && file.name.endsWith(TMP_SUFFIX) }?.forEach { temp ->
                runCatching { temp.delete() }
            }
        } catch (e: Exception) {
            lastLoadError = e.javaClass.simpleName
        }
    }

    private fun load() {
        try {
            if (!directory.exists()) directory.mkdirs()
            val files = directory.listFiles { file -> file.isFile && file.name.endsWith(".csv") } ?: emptyArray()
            for (file in files) {
                try {
                    file.forEachLine { raw ->
                        val line = raw.trim()
                        if (line.isEmpty() || line.startsWith("#")) return@forEachLine
                        val parsed = parseLine(line)
                        if (parsed == null) {
                            corruptLineCount++
                        } else {
                            val (key, candle) = parsed
                            val series = data.getOrPut(key) { TreeMap() }
                            if (!series.containsKey(candle.openTimeEpochMs)) {
                                series[candle.openTimeEpochMs] = candle
                            }
                        }
                    }
                } catch (e: Exception) {
                    lastLoadError = e.javaClass.simpleName
                }
            }
        } catch (e: Exception) {
            lastLoadError = e.javaClass.simpleName
        }
    }

    private fun parseLine(line: String): Pair<SeriesKey, Candle>? {
        val headerAndValues = line.split("|")
        if (headerAndValues.size != 4) return null
        val feedId = headerAndValues[0]
        val symbol = headerAndValues[1]
        val timeframeName = headerAndValues[2]
        val values = headerAndValues[3].split(",")
        if (feedId.isBlank() || symbol.isBlank() || values.size != PLAIN && values.size != DETAILED) return null
        val timeframe = Timeframe.entries.firstOrNull { it.name == timeframeName } ?: return null
        return try {
            val openTime = values[0].toLong()
            val open = values[1].toDouble()
            val high = values[2].toDouble()
            val low = values[3].toDouble()
            val close = values[4].toDouble()
            val volume = values[5].toDouble()
            if (listOf(open, high, low, close, volume).any { it.isNaN() || it.isInfinite() }) return null
            if (openTime <= 0L || open <= 0.0 || high <= 0.0 || low <= 0.0 || close <= 0.0 || volume < 0.0) return null
            if (high < maxOf(open, close) || low > minOf(open, close) || high < low) return null
            val key = SeriesKey(feedId, InstrumentId(symbol), timeframe)
            fun detail(index: Int) = values.getOrNull(index)?.takeIf { it.isNotEmpty() }?.toDouble()?.takeIf { it.isFinite() && it >= 0.0 }
            key to Candle(openTime, open, high, low, close, volume, detail(PLAIN), detail(PLAIN + 1))
        } catch (e: NumberFormatException) {
            null
        }
    }

    private fun encodeLine(key: SeriesKey, candle: Candle): String =
        "${key.feedId}|${key.instrumentId.value}|${key.timeframe.name}|" +
            "${candle.openTimeEpochMs},${candle.open},${candle.high},${candle.low},${candle.close},${candle.volume}" +
            // Only bars that have a detail get the longer row, so other files stay as they were.
            if (candle.tradedValue == null && candle.boughtVolume == null) "" else ",${candle.tradedValue ?: ""},${candle.boughtVolume ?: ""}"

    private fun fileName(key: SeriesKey): String =
        "${safe(key.feedId)}__${safe(key.instrumentId.value)}__${key.timeframe.name}.csv"

    private fun safe(value: String): String {
        val cleaned = value.map { ch -> if (ch.isLetterOrDigit() || ch == '.' || ch == '-' || ch == '_') ch else '_' }.joinToString("")
        return if (cleaned.isEmpty()) "x" else cleaned.take(48)
    }

    private fun persist(key: SeriesKey) {
        val series = data[key] ?: return
        val target = File(directory, fileName(key))
        val temp = File(directory, fileName(key) + TMP_SUFFIX)
        try {
            if (!directory.exists()) directory.mkdirs()
            temp.writeText(series.values.joinToString("\n") { encodeLine(key, it) } + "\n")
            syncToDisk(temp)
            if (!atomicReplace(temp, target)) {
                lastLoadError = "ATOMIC_REPLACE_FAILED"
                writeFailures++
                runCatching { temp.delete() }
            }
        } catch (e: Exception) {
            lastLoadError = e.javaClass.simpleName
            writeFailures++
            runCatching { temp.delete() }
        }
    }

    private fun syncToDisk(file: File) {
        try {
            FileOutputStream(file, true).use { it.fd.sync() }
        } catch (_: Exception) {
            // Durability hint only; the atomic rename below still prevents partial files.
        }
    }

    /**
     * Replaces [target] with [temp] without ever leaving [target] half-written. The old target is
     * never deleted first: POSIX rename replaces it in one step. Only if an atomic move is not
     * supported does the fallback move the old target aside and restore it when the swap fails.
     */
    private fun atomicReplace(temp: File, target: File): Boolean {
        try {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return true
        } catch (_: AtomicMoveNotSupportedException) {
            // Fall through to a replace move.
        } catch (_: LinkageError) {
            // Old Android runtime without java.nio.file: use the rename fallback below.
        } catch (_: Exception) {
            // Fall through to the replace move.
        }
        try {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            return true
        } catch (_: LinkageError) {
            // Fall through to the rename fallback below.
        } catch (_: Exception) {
            // Fall through to the rename fallback below.
        }
        val backup = File(directory, target.name + BAK_SUFFIX)
        return try {
            if (backup.exists() && !backup.delete()) return false
            val hadTarget = target.exists()
            if (hadTarget && !target.renameTo(backup)) return false
            if (temp.renameTo(target)) {
                if (hadTarget) backup.delete()
                true
            } else {
                if (hadTarget) backup.renameTo(target)
                false
            }
        } catch (_: Exception) {
            if (!target.exists() && backup.exists()) backup.renameTo(target)
            false
        }
    }

    override fun upsert(key: SeriesKey, candles: List<Candle>): Int {
        synchronized(lock) {
            val series = data.getOrPut(key) { TreeMap() }
            var added = 0
            for (candle in candles) {
                if (!series.containsKey(candle.openTimeEpochMs)) {
                    series[candle.openTimeEpochMs] = candle
                    added++
                }
            }
            if (added > 0) persist(key)
            return added
        }
    }

    override fun query(key: SeriesKey, limit: Int?): List<Candle> = synchronized(lock) {
        val series = data[key] ?: return emptyList()
        when {
            limit == null -> series.values.toList()
            limit <= 0 -> emptyList()
            limit >= series.size -> series.values.toList()
            else -> {
                // Walk the tail in descending order and copy only `limit` entries, never the full series.
                val out = ArrayList<Candle>(limit)
                val iterator = series.descendingMap().values.iterator()
                while (iterator.hasNext() && out.size < limit) out.add(iterator.next())
                out.reverse()
                out
            }
        }
    }

    override fun latest(key: SeriesKey): Candle? = synchronized(lock) { data[key]?.lastEntry()?.value }

    override fun asOf(key: SeriesKey, asOfOpenTimeMs: Long): List<Candle> = synchronized(lock) {
        val series = data[key] ?: return emptyList()
        series.headMap(asOfOpenTimeMs, true).values.toList()
    }

    override fun asOfIndex(key: SeriesKey, index: Int): List<Candle> = synchronized(lock) {
        if (index < 0) return emptyList()
        val series = data[key] ?: return emptyList()
        series.values.take(index + 1)
    }

    /** Exchanges all bars of a series. A crash leaves either the old file or the new one. */
    fun replace(key: SeriesKey, candles: List<Candle>) {
        if (candles.isEmpty()) return clear(key)
        synchronized(lock) {
            data[key] = candles.associateByTo(TreeMap()) { it.openTimeEpochMs }
            persist(key)
        }
    }

    override fun clear(key: SeriesKey) {
        synchronized(lock) {
            data.remove(key)
            val file = File(directory, fileName(key))
            if (file.exists()) file.delete()
        }
    }

    override fun keys(): List<SeriesKey> = synchronized(lock) { data.keys.toList() }

    private companion object {
        /** Values of a row without and with the two trade details of a bar. */
        const val PLAIN = 6
        const val DETAILED = 8
        const val TMP_SUFFIX = ".tmp"
        const val BAK_SUFFIX = ".bak"
    }
}
