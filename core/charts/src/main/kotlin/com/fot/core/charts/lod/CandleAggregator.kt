package com.fot.core.charts.lod

import com.fot.core.model.Candle
import java.util.LinkedHashMap

/**
 * One level of a [LodPyramid]. Bar `j` aggregates the raw bars `[j * step, min((j + 1) * step, baseSize))`.
 * Buckets are aligned to raw index 0, so an absolute index maps to a bucket by integer division and
 * every level nests inside the one below it.
 *
 * Columns are primitive arrays: open is the first bar's open, close the last bar's close, high the
 * maximum high, low the minimum low, volume the sum and the timestamp the first bar's open time.
 */
class LodLevel internal constructor(
    val step: Int,
    val size: Int,
    val openTimeMs: LongArray,
    val open: DoubleArray,
    val high: DoubleArray,
    val low: DoubleArray,
    val close: DoubleArray,
    val volume: DoubleArray,
) {
    fun candle(bucket: Int): Candle = Candle(openTimeMs[bucket], open[bucket], high[bucket], low[bucket], close[bucket], volume[bucket])

    fun bucketOf(absoluteIndex: Int): Int = absoluteIndex / step

    fun firstAbsoluteIndex(bucket: Int): Int = bucket * step

    /** Bytes held by the column arrays (object headers excluded). */
    val byteSize: Long get() = size.toLong() * (Long.SIZE_BYTES + 5L * Double.SIZE_BYTES)
}

/**
 * A min/max/first/last level-of-detail pyramid over one dataset, at ×[CandleAggregator.STEP] steps.
 * Level 0 is the raw series itself (not copied); level `k` has step `STEP^k`. Keyed by
 * [datasetFingerprint] in [LodCache], so switching zoom level never builds a new pyramid.
 */
class LodPyramid internal constructor(
    val datasetFingerprint: String,
    val baseSize: Int,
    /** Aggregated levels, step 4, 16, 64, ... (index 0 here is level 1). */
    val levels: List<LodLevel>,
) {
    /** Number of selectable levels including the raw level 0. */
    val levelCount: Int get() = levels.size + 1

    fun stepOf(level: Int): Int = if (level <= 0) 1 else levels[(level - 1).coerceAtMost(levels.lastIndex)].step

    /**
     * The finest level whose drawn bar count for [visibleBars] fits in [pixelWidth] pixels
     * (one drawn bar per pixel at most). Level 0 means exact raw bars.
     */
    fun levelFor(visibleBars: Int, pixelWidth: Int): Int {
        if (visibleBars <= 0 || pixelWidth <= 0) return 0
        for (level in 0 until levelCount) {
            val step = stepOf(level)
            val drawn = (visibleBars + step - 1) / step
            if (drawn <= pixelWidth) return level
        }
        return levels.size
    }

    /**
     * The bars to draw for the raw window `[firstIndex, firstIndex + count)` at [level]. At level 0 the
     * raw candles are returned unchanged, so zooming back in shows the exact bars.
     */
    fun window(raw: List<Candle>, level: Int, firstIndex: Int, count: Int): LodWindow {
        val first = firstIndex.coerceIn(0, (baseSize - 1).coerceAtLeast(0))
        val end = (first + count.coerceAtLeast(0)).coerceAtMost(baseSize)
        if (level <= 0 || levels.isEmpty() || end <= first) {
            return LodWindow(0, 1, first, first, raw.subList(first.coerceAtMost(raw.size), end.coerceAtMost(raw.size)))
        }
        val lvl = levels[(level - 1).coerceAtMost(levels.lastIndex)]
        val firstBucket = lvl.bucketOf(first)
        val lastBucket = lvl.bucketOf(end - 1)
        val bars = ArrayList<Candle>(lastBucket - firstBucket + 1)
        for (b in firstBucket..lastBucket) bars += lvl.candle(b)
        return LodWindow(level.coerceAtMost(levels.size), lvl.step, firstBucket, lvl.firstAbsoluteIndex(firstBucket), bars)
    }

    /** Bytes held by all aggregated levels (raw level excluded, it is the caller's array). */
    val byteSize: Long get() = levels.sumOf { it.byteSize }

    companion object {
        /** Bytes per bar of the raw series held as primitive columns (time + OHLCV): the §11 memory baseline. */
        const val RAW_BYTES_PER_BAR: Long = Long.SIZE_BYTES + 5L * Double.SIZE_BYTES
    }
}

/** The drawn bars for one viewport. [firstBucket] is the bucket index of `bars[0]`; [firstAbsoluteIndex] its first raw index. */
data class LodWindow(
    val level: Int,
    val step: Int,
    val firstBucket: Int,
    val firstAbsoluteIndex: Int,
    val bars: List<Candle>,
) {
    val isAggregated: Boolean get() = step > 1
}

sealed interface LodBuildResult {
    data class Ok(val pyramid: LodPyramid) : LodBuildResult
    data class Failed(val reason: String) : LodBuildResult {
        /** Shown when the chart falls back to the fixed visible-bar cap. */
        val notice: String get() = "Level of detail unavailable ($reason); zoom is limited to the exact-bar cap."
    }
}

/** V5 C03: builds [LodPyramid]s. Pure and deterministic; never approximates a high or a low. */
object CandleAggregator {
    const val STEP = 4
    const val MAX_LEVELS = 12

    fun build(candles: List<Candle>, datasetFingerprint: String, maxLevels: Int = MAX_LEVELS): LodBuildResult {
        if (datasetFingerprint.isBlank()) return LodBuildResult.Failed("dataset fingerprint missing")
        val n = candles.size
        for (i in 0 until n) {
            val c = candles[i]
            if (!c.open.isFinite() || !c.high.isFinite() || !c.low.isFinite() || !c.close.isFinite()) {
                return LodBuildResult.Failed("bar $i has a non-finite price")
            }
            if (c.high < c.low) return LodBuildResult.Failed("bar $i has high below low")
        }
        return try {
            val levels = ArrayList<LodLevel>()
            if (n > 0) {
                var current = fromRaw(candles)
                levels += current
                while (current.size > 1 && levels.size < maxLevels) {
                    current = fromLevel(current, baseSize = n)
                    levels += current
                }
            }
            LodBuildResult.Ok(LodPyramid(datasetFingerprint, n, levels))
        } catch (oom: OutOfMemoryError) {
            LodBuildResult.Failed("not enough memory for ${n} bars")
        }
    }

    private fun fromRaw(candles: List<Candle>): LodLevel {
        val n = candles.size
        val size = (n + STEP - 1) / STEP
        val t = LongArray(size); val o = DoubleArray(size); val h = DoubleArray(size); val l = DoubleArray(size); val c = DoubleArray(size); val v = DoubleArray(size)
        var b = 0
        var i = 0
        while (i < n) {
            val end = minOf(i + STEP, n)
            val first = candles[i]
            var hi = first.high
            var lo = first.low
            var vol = 0.0
            for (k in i until end) {
                val x = candles[k]
                if (x.high > hi) hi = x.high
                if (x.low < lo) lo = x.low
                vol += x.volume
            }
            t[b] = first.openTimeEpochMs; o[b] = first.open; h[b] = hi; l[b] = lo; c[b] = candles[end - 1].close; v[b] = vol
            b++
            i = end
        }
        return LodLevel(STEP, size, t, o, h, l, c, v)
    }

    private fun fromLevel(prev: LodLevel, baseSize: Int): LodLevel {
        val step = prev.step * STEP
        val size = (baseSize + step - 1) / step
        val t = LongArray(size); val o = DoubleArray(size); val h = DoubleArray(size); val l = DoubleArray(size); val c = DoubleArray(size); val v = DoubleArray(size)
        for (b in 0 until size) {
            val start = b * STEP
            val end = minOf(start + STEP, prev.size)
            var hi = prev.high[start]
            var lo = prev.low[start]
            var vol = 0.0
            for (k in start until end) {
                if (prev.high[k] > hi) hi = prev.high[k]
                if (prev.low[k] < lo) lo = prev.low[k]
                vol += prev.volume[k]
            }
            t[b] = prev.openTimeMs[start]; o[b] = prev.open[start]; h[b] = hi; l[b] = lo; c[b] = prev.close[end - 1]; v[b] = vol
        }
        return LodLevel(step, size, t, o, h, l, c, v)
    }
}

/**
 * In-memory pyramid cache keyed by dataset fingerprint (least recently used out). Zoom changes read the
 * cached pyramid; a build happens only for a fingerprint not seen yet. A failed build is cached too, so
 * a bad dataset is not rebuilt on every frame.
 */
class LodCache(private val maxEntries: Int = 4) {
    private val entries = object : LinkedHashMap<String, LodBuildResult>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LodBuildResult>?): Boolean = size > maxEntries
    }
    var buildCount: Int = 0
        private set

    @Synchronized
    fun getOrBuild(datasetFingerprint: String, candles: () -> List<Candle>): LodBuildResult =
        entries.getOrPut(datasetFingerprint) {
            buildCount++
            CandleAggregator.build(candles(), datasetFingerprint)
        }

    @Synchronized
    fun clear() = entries.clear()
}
