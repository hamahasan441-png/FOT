package com.fot.core.marketdata

import com.fot.core.model.Candle
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import java.io.File
import java.util.TreeMap

/**
 * Plain-file candle persistence. One CSV file per series, truncated-field safe:
 * `feedId|symbol|timeframe|openTimeMs,open,high,low,close,volume`.
 *
 * Corrupt lines are skipped and counted; the store never throws on bad rows. Writes use a temp
 * file followed by rename. App files live under the app's private files directory and stay
 * excluded from cloud backup by the existing backup rules.
 */
class FileCandleStore(private val directory: File) : TimeSeriesRepository {
    private val lock = Any()
    private val data = LinkedHashMap<SeriesKey, TreeMap<Long, Candle>>()
    var corruptLineCount: Int = 0
        private set
    var lastLoadError: String? = null
        private set

    init {
        load()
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
        if (feedId.isBlank() || symbol.isBlank() || values.size != 6) return null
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
            key to Candle(openTime, open, high, low, close, volume)
        } catch (e: NumberFormatException) {
            null
        }
    }

    private fun encodeLine(key: SeriesKey, candle: Candle): String =
        "${key.feedId}|${key.instrumentId.value}|${key.timeframe.name}|" +
            "${candle.openTimeEpochMs},${candle.open},${candle.high},${candle.low},${candle.close},${candle.volume}"

    private fun fileName(key: SeriesKey): String =
        "${safe(key.feedId)}__${safe(key.instrumentId.value)}__${key.timeframe.name}.csv"

    private fun safe(value: String): String {
        val cleaned = value.map { ch -> if (ch.isLetterOrDigit() || ch == '.' || ch == '-' || ch == '_') ch else '_' }.joinToString("")
        return if (cleaned.isEmpty()) "x" else cleaned.take(48)
    }

    private fun persist(key: SeriesKey) {
        val series = data[key] ?: return
        try {
            if (!directory.exists()) directory.mkdirs()
            val target = File(directory, fileName(key))
            val temp = File(directory, fileName(key) + ".tmp")
            temp.writeText(series.values.joinToString("\n") { encodeLine(key, it) } + "\n")
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                target.writeText(temp.readText())
                temp.delete()
            }
        } catch (e: Exception) {
            lastLoadError = e.javaClass.simpleName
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
        val all = series.values.toList()
        if (limit == null) all else if (limit <= 0) emptyList() else all.takeLast(limit)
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

    override fun clear(key: SeriesKey) {
        synchronized(lock) {
            data.remove(key)
            val file = File(directory, fileName(key))
            if (file.exists()) file.delete()
        }
    }

    override fun keys(): List<SeriesKey> = synchronized(lock) { data.keys.toList() }
}
