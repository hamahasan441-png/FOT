package com.fot.core.p23.qx.mission.levels

import com.fot.core.model.Candle
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.quotes.QuoteArchive
import com.fot.core.p23.marketdata.quotes.QuoteManifest
import com.fot.core.p23.qx.mission.levels.LevelRequest.Companion.BAR
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.round

internal data class LevelFeedBars(val bars: List<Candle>, val digest: String, val quotes: Long)

/** BI5 stores bid candles. Reconstruct their exact OHLC before substituting the midpoint for prediction.
 * The record supplied by QuoteArchive is reused. No complete quote history or day of ticks is copied. */
internal class LevelFeed(
    private val catalog: FileDatasetCatalog, private val d: DatasetManifest, private val request: LevelRequest,
    private val archive: QuoteArchive?, private val guard: () -> Unit,
) {
    private val manifest: QuoteManifest? = if (request.prices == LevelPrices.QUOTES)
        requireNotNull(archive?.manifest(d.instrument.uppercase(), d.source)) {
            "Missing bid/ask archive for this exact feed. Import BI5 ticks with the M5 bars, or choose bar replay explicitly."
        }.also { q ->
            require(q.instrument == d.instrument.uppercase() && q.source == d.source && q.synthetic == d.isSynthetic &&
                q.venue == d.venue && q.scale > 0 && q.chunks.isNotEmpty() &&
                q.chunks.zipWithNext().all { (a, b) -> a.day < b.day && a.lastMs < b.firstMs }) {
                "Quote provenance, scale or chronology does not match the selected source."
            }
            val ratio = 1.0 / (q.scale * request.costs.tickSize)
            require(ratio >= 1.0 - 1e-8 && abs(ratio - round(ratio)) <= 1e-8) { "Use the feed's price step of 1/${q.scale}, or a whole subdivision." }
        } else null

    /** A later archive append outside the mandate does not change it. Hash metadata only. */
    fun identity(range: UtcRange): String {
        val m = manifest ?: return ""
        val use = m.chunks.filter { it.firstMs < range.until && it.lastMs >= range.from }
        require(use.isNotEmpty()) { "No tick files cover these dates." }
        return Hashing.sha256("${m.instrument}/${m.source}/${m.venue}/${m.scale}/${m.synthetic}/" +
            use.joinToString("/") { "${it.day}-${it.quotes}-${it.sha256}" })
    }

    private inline fun ticks(range: UtcRange, crossinline process: (Long, Double, Double) -> Unit): Long {
        val q = checkNotNull(manifest)
        var count = 0L
        var last = Long.MIN_VALUE
        checkNotNull(archive).read(q, range.from, range.until) { tick ->
            if (count++ % 16_384 == 0L) guard()
            require(tick.atMs >= last && tick.bid > 0 && tick.ask >= tick.bid && tick.ask <= tick.bid * 1.25) {
                "Unordered, crossed or implausible bid/ask quotes."
            }
            last = tick.atMs
            process(last, tick.bid.toDouble() / q.scale, tick.ask.toDouble() / q.scale)
            true
        }
        return count
    }

    fun load(range: UtcRange, count: Int): LevelFeedBars {
        guard()
        val bid = requireNotNull(catalog.readCandles(d.datasetId, range.from, range.until - BAR, guard))
        require(bid.size == count && bid.isNotEmpty()) { "Missing or inconsistent M5 coverage." }
        val reconstructed = ArrayList<Candle>(if (manifest == null) 0 else count)
        val bars = if (manifest == null) bid else reconstructed
        val quotes = if (manifest == null) 0L else {
            var t = -1L
            var bo = 0.0; var bh = 0.0; var bl = 0.0; var bc = 0.0
            var o = 0.0; var h = 0.0; var l = 0.0; var c = 0.0
            var n = 0
            fun flush() {
                if (n == 0) return
                val b = bid.getOrNull(bars.size)
                require(b != null && b.openTimeEpochMs == t && b.open == bo && b.high == bh && b.low == bl && b.close == bc) {
                    "M5 bid reconstruction failed at $t. The archive is incomplete or from a different feed."
                }
                reconstructed.add(Candle(t, o, h, l, c, n.toDouble()))
                n = 0
            }
            val total = ticks(range) { ms, value, ask ->
                val bucket = ms - ms % BAR
                val mid = (value + ask) / 2.0
                if (t != bucket) {
                    flush()
                    t = bucket
                    bo = value; bh = value; bl = value
                    o = mid; h = mid; l = mid
                }
                bh = maxOf(bh, value); bl = minOf(bl, value); bc = value
                h = maxOf(h, mid); l = minOf(l, mid); c = mid
                n++
            }
            flush()
            require(bars.size == bid.size) { "Missing quotes for one or more M5 candles." }
            total
        }
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = ByteBuffer.allocate(40)
        bars.forEach { b ->
            bytes.clear()
            bytes.putLong(b.openTimeEpochMs).putDouble(b.open).putDouble(b.high).putDouble(b.low).putDouble(b.close)
            digest.update(bytes.array())
        }
        return LevelFeedBars(bars, digest.digest().joinToString("") { "%02x".format(it) }, quotes)
    }

    /** All strategies in a window see the very same stream. The next relevant timestamp skips idle work. */
    fun execute(bars: List<Candle>, range: UtcRange, jobs: List<LevelReplay>, watch: LevelWatch? = null): List<ReplayResult> {
        guard()
        if (manifest != null) {
            var needed = jobs.minOf { it.neededAt }
            var bucket = Long.MIN_VALUE
            if (needed < range.until || watch != null) ticks(range) { at, bid, ask ->
                if (watch != null && at / BAR != bucket) {
                    bucket = at / BAR
                    watch.bar(at, (ask + bid) / 2)
                }
                if (at >= needed) {
                    needed = Long.MAX_VALUE
                    for (job in jobs) {
                        if (at >= job.neededAt) job.quote(at, bid, ask)
                        needed = minOf(needed, job.neededAt)
                    }
                }
            }
        } else {
            val first = bars.binarySearchBy(range.from) { it.openTimeEpochMs }.let { if (it >= 0) it else -it - 1 }
            for (i in first..bars.lastIndex) {
                if (i % 1024 == 0) guard()
                val b = bars[i]
                if (b.openTimeEpochMs >= range.until) break
                watch?.bar(b.openTimeEpochMs, b.open)
                for (job in jobs) if (b.openTimeEpochMs >= job.neededAt) job.bar(b)
            }
        }
        return jobs.map { it.finish() }
    }
}
