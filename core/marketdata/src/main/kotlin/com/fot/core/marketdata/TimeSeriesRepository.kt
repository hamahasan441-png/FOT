package com.fot.core.marketdata

import com.fot.core.model.Candle
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import java.util.TreeMap

/** Series identity includes the feed id so series from different feeds are never merged. */
data class SeriesKey(
    val feedId: String,
    val instrumentId: InstrumentId,
    val timeframe: Timeframe,
)

/**
 * Time-series repository contract. All access is bounded by the stored series; as-of reads
 * never expose future candles (historical replay / no-lookahead support).
 */
interface TimeSeriesRepository {
    /** Adds candles whose open time is not already present with different data. Returns added count. */
    fun upsert(key: SeriesKey, candles: List<Candle>): Int
    fun query(key: SeriesKey, limit: Int? = null): List<Candle>
    fun latest(key: SeriesKey): Candle?
    fun asOf(key: SeriesKey, asOfOpenTimeMs: Long): List<Candle>
    fun asOfIndex(key: SeriesKey, index: Int): List<Candle>
    fun clear(key: SeriesKey)
    fun keys(): List<SeriesKey>
}

/**
 * Insertion-ordered, in-memory repository. Sorted by open time; conflicts keep the existing candle.
 * Each series keeps at most [maxBars] bars; the oldest go first.
 */
class InMemoryTimeSeriesRepository(private val maxBars: Int = Int.MAX_VALUE) : TimeSeriesRepository {
    init { require(maxBars > 0) { "maxBars must be positive" } }


    private val data = LinkedHashMap<SeriesKey, TreeMap<Long, Candle>>()

    @Synchronized
    override fun upsert(key: SeriesKey, candles: List<Candle>): Int {
        val series = data.getOrPut(key) { TreeMap() }
        var added = 0
        for (candle in candles) {
            if (!series.containsKey(candle.openTimeEpochMs)) {
                series[candle.openTimeEpochMs] = candle
                added++
            }
        }
        while (series.size > maxBars) series.pollFirstEntry()
        return added
    }

    @Synchronized
    override fun query(key: SeriesKey, limit: Int?): List<Candle> {
        val series = data[key] ?: return emptyList()
        val all = series.values.toList()
        if (limit == null) return all
        if (limit <= 0) return emptyList()
        return if (all.size > limit) all.takeLast(limit) else all
    }

    @Synchronized
    override fun latest(key: SeriesKey): Candle? = data[key]?.lastEntry()?.value

    @Synchronized
    override fun asOf(key: SeriesKey, asOfOpenTimeMs: Long): List<Candle> {
        val series = data[key] ?: return emptyList()
        return series.headMap(asOfOpenTimeMs, true).values.toList()
    }

    @Synchronized
    override fun asOfIndex(key: SeriesKey, index: Int): List<Candle> {
        if (index < 0) return emptyList()
        val series = data[key] ?: return emptyList()
        return series.values.take(index + 1)
    }

    @Synchronized
    override fun clear(key: SeriesKey) {
        data.remove(key)
    }

    @Synchronized
    override fun keys(): List<SeriesKey> = data.keys.toList()
}

/** Deterministic historical replay over a fixed candle list. Visible data never includes the future. */
enum class ReplayState { NOT_STARTED, PAUSED, PLAYING, AT_END }

class ReplayController(
    private val candles: List<Candle>,
    initialIndex: Int = -1,
) {
    private val sorted: List<Candle> = candles.sortedBy { it.openTimeEpochMs }
    var index: Int = initialIndex.coerceIn(-1, sorted.lastIndex)
        private set
    var state: ReplayState = if (index < 0) ReplayState.NOT_STARTED else if (index >= sorted.lastIndex) ReplayState.AT_END else ReplayState.PAUSED
        private set

    val total: Int get() = sorted.size

    /** Candles known at the replay position (inclusive). No future leakage. */
    fun visible(): List<Candle> = if (index < 0 || sorted.isEmpty()) emptyList() else sorted.subList(0, index + 1).toList()

    /** The latest candle visible at the replay position, or null before the replay starts. */
    fun current(): Candle? = if (index in sorted.indices) sorted[index] else null

    fun stepForward(): Boolean {
        if (index >= sorted.lastIndex) {
            state = ReplayState.AT_END
            return false
        }
        index++
        state = if (index >= sorted.lastIndex) ReplayState.AT_END else ReplayState.PAUSED
        return true
    }

    fun stepBackward(): Boolean {
        if (index <= 0) {
            index = -1
            state = ReplayState.NOT_STARTED
            return false
        }
        index--
        state = ReplayState.PAUSED
        return true
    }

    fun seek(targetIndex: Int) {
        index = targetIndex.coerceIn(-1, sorted.lastIndex)
        state = when {
            index < 0 -> ReplayState.NOT_STARTED
            index >= sorted.lastIndex -> ReplayState.AT_END
            else -> ReplayState.PAUSED
        }
    }

    fun play() {
        if (sorted.isEmpty()) return
        if (index >= sorted.lastIndex) {
            state = ReplayState.AT_END
            return
        }
        state = ReplayState.PLAYING
    }

    fun pause() {
        if (state == ReplayState.PLAYING) state = ReplayState.PAUSED
    }

    fun reset() {
        index = -1
        state = ReplayState.NOT_STARTED
    }

    /** Candle timestamps in the visible set, in ascending order. */
    fun visibleOpenTimes(): List<Long> = visible().map { it.openTimeEpochMs }
}
