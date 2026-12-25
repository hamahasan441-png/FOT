package com.fot.core.p23.marketdata

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.marketdata.SeriesSnapshot
import com.fot.core.model.Candle
import com.fot.core.model.InstrumentClassifier
import com.fot.core.model.Timeframe
import kotlin.math.abs

/** Validates and normalizes provider events into canonical FOT market data. */
object MarketDataNormalizer {
    private val flagOrder = listOf(
        DataQualityState.NOT_CONFIGURED,
        DataQualityState.INVALID,
        DataQualityState.DISCONNECTED,
        DataQualityState.CLOCK_SKEW,
        DataQualityState.GAP_DETECTED,
        DataQualityState.DUPLICATE,
        DataQualityState.STALE,
        DataQualityState.DELAYED,
        DataQualityState.SYNTHETIC,
        DataQualityState.VALID,
    )

    fun aggregate(flags: Collection<DataQualityState>): DataQualityState =
        flagOrder.firstOrNull { it in flags } ?: DataQualityState.INVALID

    fun normalize(
        raw: CanonicalMarketEvent,
        mapping: InstrumentMapping,
        receiveTimestampMs: Long,
        staleAfterMs: Long = 60_000L,
        clockSkewToleranceMs: Long = 5_000L,
    ): CanonicalMarketEvent {
        val flags = LinkedHashSet<DataQualityState>()
        flags.addAll(raw.qualityFlags)
        if (raw.quality == DataQualityState.INVALID || raw.quality == DataQualityState.NOT_CONFIGURED) flags.add(raw.quality)
        // Unknown quality (missing flags and default invalid) is never treated as valid.
        if (flags.isEmpty()) flags.add(DataQualityState.INVALID)

        if (raw.providerId.isBlank() || raw.feedId.isBlank() || raw.canonicalSymbol.isBlank() || raw.providerSymbol.isBlank()) {
            flags.add(DataQualityState.INVALID)
        }
        if (raw.eventTimestampMs <= 0L) flags.add(DataQualityState.INVALID)
        if (raw.eventTimestampMs - receiveTimestampMs > clockSkewToleranceMs) flags.add(DataQualityState.CLOCK_SKEW)
        if (receiveTimestampMs - raw.eventTimestampMs > staleAfterMs) flags.add(DataQualityState.STALE)

        val sourceRevision = (raw.sourceRevision ?: raw.provenance.sourceRevision)?.trim()?.takeIf { it.isNotEmpty() }
        // Availability time: keep a source-supplied value; otherwise use the receive time (when
        // FOT first had this event). That never looks ahead. Availability before the event time
        // is impossible and is flagged as a clock problem.
        val availableAt = raw.availableAtMs ?: receiveTimestampMs
        if (raw.availableAtMs != null && raw.availableAtMs < raw.eventTimestampMs) flags.add(DataQualityState.CLOCK_SKEW)
        val provenance = if (raw.provenance.sourceRevision == null && sourceRevision != null) raw.provenance.copy(sourceRevision = sourceRevision) else raw.provenance

        val event = raw.copy(
            instrumentId = mapping.canonicalSymbol,
            canonicalSymbol = mapping.canonicalSymbol,
            providerSymbol = mapping.providerSymbol,
            assetClass = mapping.assetClass,
            providerId = mapping.providerId,
            receiveTimestampMs = receiveTimestampMs,
            provenance = provenance,
            availableAtMs = availableAt,
            sourceRevision = sourceRevision,
        )

        when (event.kind) {
            CanonicalEventKind.QUOTE -> {
                val bid = event.bid
                val ask = event.ask
                if (bid == null || ask == null || !bid.isFinite() || !ask.isFinite() || bid <= 0.0 || ask <= 0.0 || ask < bid) {
                    flags.add(DataQualityState.INVALID)
                }
                if ((event.bidVolume ?: 0.0) < 0.0 || (event.askVolume ?: 0.0) < 0.0) flags.add(DataQualityState.INVALID)
            }
            CanonicalEventKind.TRADE -> {
                val p = event.tradePrice
                val s = event.tradeSize
                if (p == null || s == null || !p.isFinite() || !s.isFinite() || p <= 0.0 || s <= 0.0) flags.add(DataQualityState.INVALID)
            }
            CanonicalEventKind.CANDLE -> {
                val o = event.open
                val h = event.high
                val l = event.low
                val c = event.close
                val v = event.volume
                if (o == null || h == null || l == null || c == null || v == null ||
                    listOf(o, h, l, c, v).any { !it.isFinite() } || o <= 0.0 || h <= 0.0 || l <= 0.0 || c <= 0.0 ||
                    h < maxOf(o, c, l) || l > minOf(o, c, h) || v < 0.0
                ) {
                    flags.add(DataQualityState.INVALID)
                }
            }
            CanonicalEventKind.ORDER_BOOK -> {
                if (event.bookBids.isEmpty() && event.bookAsks.isEmpty()) {
                    flags.add(DataQualityState.INVALID)
                } else {
                    val bidsOk = event.bookBids.all { it.price.isFinite() && it.price > 0.0 && it.size.isFinite() && it.size >= 0.0 }
                    val asksOk = event.bookAsks.all { it.price.isFinite() && it.price > 0.0 && it.size.isFinite() && it.size >= 0.0 }
                    if (!bidsOk || !asksOk) flags.add(DataQualityState.INVALID)
                    val bestBid = event.bookBids.maxOfOrNull { it.price }
                    val bestAsk = event.bookAsks.minOfOrNull { it.price }
                    if (bestBid != null && bestAsk != null && bestAsk < bestBid) flags.add(DataQualityState.INVALID)
                    if (!event.bookIsComplete) flags.add(DataQualityState.INVALID)
                }
            }
            CanonicalEventKind.HEARTBEAT -> Unit
        }

        if (event.synthetic) flags.add(DataQualityState.SYNTHETIC)
        val nonSyntheticBad = flags.filter { it != DataQualityState.SYNTHETIC }
        val quality = when {
            nonSyntheticBad.isEmpty() && flags.contains(DataQualityState.SYNTHETIC) -> DataQualityState.SYNTHETIC
            nonSyntheticBad.isEmpty() -> DataQualityState.VALID
            else -> aggregate(nonSyntheticBad)
        }
        return event.copy(quality = quality, qualityFlags = flags.toList())
    }
}

/** Indexed, allocation-free view of a candle series for [DataQualityValidator]. */
interface CandleReader {
    val size: Int
    fun timestampAt(i: Int): Long
    fun openAt(i: Int): Double
    fun highAt(i: Int): Double
    fun lowAt(i: Int): Double
    fun closeAt(i: Int): Double
    fun volumeAt(i: Int): Double
}

private class ListCandleReader(private val candles: List<Candle>) : CandleReader {
    override val size: Int get() = candles.size
    override fun timestampAt(i: Int): Long = candles[i].openTimeEpochMs
    override fun openAt(i: Int): Double = candles[i].open
    override fun highAt(i: Int): Double = candles[i].high
    override fun lowAt(i: Int): Double = candles[i].low
    override fun closeAt(i: Int): Double = candles[i].close
    override fun volumeAt(i: Int): Double = candles[i].volume
}

object DataQualityValidator {
    /**
     * Validates a candle series for gap, duplicate, out-of-order, invalid-value, clock-skew and
     * staleness conditions. The returned aggregate quality is conservative.
     */
    fun validateSeries(
        candles: List<Candle>,
        timeframe: Timeframe,
        nowMs: Long? = null,
        staleAfterMs: Long = 10 * timeframe.minutes * 60_000L,
        delayedAfterMs: Long? = staleAfterMs / 2,
        isSynthetic: Boolean = false,
        provenance: DataProvenance? = null,
        firstReceiveTimestampMs: Long? = null,
        expectedClosure: ExpectedClosureRule? = null,
    ): SeriesQualityReport = validateSeries(
        ListCandleReader(candles), timeframe, nowMs, staleAfterMs, delayedAfterMs, isSynthetic, provenance, firstReceiveTimestampMs, expectedClosure,
    )

    /**
     * Same validation over an indexed [CandleReader], so large imports (record tables) are checked
     * without materialising a `List<Candle>` first.
     */
    fun validateSeries(
        candles: CandleReader,
        timeframe: Timeframe,
        nowMs: Long? = null,
        staleAfterMs: Long = 10 * timeframe.minutes * 60_000L,
        delayedAfterMs: Long? = staleAfterMs / 2,
        isSynthetic: Boolean = false,
        provenance: DataProvenance? = null,
        firstReceiveTimestampMs: Long? = null,
        expectedClosure: ExpectedClosureRule? = null,
    ): SeriesQualityReport {
        val flags = LinkedHashSet<DataQualityState>()
        val issues = ArrayList<String>()
        val gaps = ArrayList<SeriesGap>()
        val tfMs = timeframe.minutes * 60_000L
        var duplicates = 0
        var outOfOrder = 0
        var invalidValues = 0
        var clockSkew = 0
        var gapCount = 0
        var expectedClosureBars = 0L
        val count = candles.size

        if (count == 0) {
            flags.add(DataQualityState.INVALID)
            issues.add("No candles supplied.")
        }
        var prevTs = Long.MIN_VALUE
        var hasPrev = false
        for (i in 0 until count) {
            val ts = candles.timestampAt(i)
            val o = candles.openAt(i); val h = candles.highAt(i); val l = candles.lowAt(i); val cl = candles.closeAt(i); val v = candles.volumeAt(i)
            if (!o.isFinite() || !h.isFinite() || !l.isFinite() || !cl.isFinite() || !v.isFinite() || o <= 0.0 || h <= 0.0 || l <= 0.0 || cl <= 0.0 || h < maxOf(o, cl, l) || l > minOf(o, cl, h) || v < 0.0) {
                invalidValues++
            }
            if (ts <= 0L) invalidValues++
            if (hasPrev) {
                when {
                    ts == prevTs -> {
                        duplicates++
                        flags.add(DataQualityState.DUPLICATE)
                    }
                    ts < prevTs -> {
                        outOfOrder++
                        flags.add(DataQualityState.CLOCK_SKEW)
                        if (outOfOrder <= MAX_LISTED_ISSUES) issues.add("Out-of-order candle timestamps: $ts after $prevTs.")
                    }
                    else -> {
                        val delta = ts - prevTs
                        val missing = (delta / tfMs) - 1
                        // Only flag gaps when timestamps are aligned multiples of the timeframe.
                        if (delta > tfMs && (prevTs % tfMs == 0L) && (ts % tfMs == 0L) && missing >= 1) {
                            val closed = expectedClosure?.closedBars(prevTs + tfMs, tfMs, missing) ?: 0L
                            expectedClosureBars += closed
                            val unexpected = missing - closed
                            if (unexpected >= 1) {
                                gapCount++
                                if (gaps.size < MAX_LISTED_GAPS) gaps.add(SeriesGap(prevTs + tfMs, ts, unexpected.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()))
                                flags.add(DataQualityState.GAP_DETECTED)
                            }
                        }
                    }
                }
            }
            prevTs = ts
            hasPrev = true
        }
        val spikes = if (invalidValues == 0 && outOfOrder == 0) spikes(candles) else Spikes(0, emptyList())
        if (spikes.count > 0) issues.add("${spikes.count} bar(s) shoot at least ${SPIKE_RANGES.toInt()} usual ranges away and come straight back, first at ${java.time.Instant.ofEpochMilli(spikes.times.first())}. They can be wrong prices or real flash moves, so nothing was removed.")
        if (invalidValues > 0) {
            flags.add(DataQualityState.INVALID)
            issues.add("$invalidValues invalid OHLCV value row(s).")
        }
        if (duplicates > 0) issues.add("$duplicates duplicate timestamp(s).")
        if (outOfOrder > MAX_LISTED_ISSUES) issues.add("$outOfOrder out-of-order timestamp(s) in total; the first $MAX_LISTED_ISSUES are listed.")
        if (gapCount > 0) issues.add("$gapCount gap segment(s) detected." + if (gapCount > gaps.size) " The first ${gaps.size} are listed." else "")
        if (expectedClosureBars > 0) issues.add("$expectedClosureBars missing bar(s) fall in the expected market closure and are not counted as gaps.")

        val first = if (count > 0) candles.timestampAt(0) else null
        val last = if (count > 0) candles.timestampAt(count - 1) else null
        var stale = false
        var delayed = false
        if (nowMs != null && last != null) {
            val referenceNow = maxOf(nowMs, firstReceiveTimestampMs ?: nowMs)
            val age = referenceNow - last
            if (age > staleAfterMs) {
                stale = true
                flags.add(DataQualityState.STALE)
                issues.add("Series is stale by ${age - staleAfterMs} ms beyond threshold.")
            } else if (delayedAfterMs != null && age > delayedAfterMs) {
                delayed = true
                flags.add(DataQualityState.DELAYED)
            }
        }
        if (firstReceiveTimestampMs != null && last != null && firstReceiveTimestampMs + 5_000L < last) {
            clockSkew++
            flags.add(DataQualityState.CLOCK_SKEW)
            issues.add("Receive timestamp precedes event timestamp by more than tolerance.")
        }
        if (provenance != null && provenance.checksumSha256 == null) {
            issues.add("Provenance has no checksum; reproducibility relies on the local data fingerprint.")
        }
        if (isSynthetic) flags.add(DataQualityState.SYNTHETIC)
        val quality = when {
            flags.filter { it != DataQualityState.SYNTHETIC }.isEmpty() && flags.contains(DataQualityState.SYNTHETIC) -> DataQualityState.SYNTHETIC
            flags.filter { it != DataQualityState.SYNTHETIC }.isEmpty() -> DataQualityState.VALID
            else -> MarketDataNormalizer.aggregate(flags.filter { it != DataQualityState.SYNTHETIC })
        }
        return SeriesQualityReport(
            quality = quality,
            issues = issues,
            flags = flags.toList(),
            candleCount = count,
            firstEventMs = first,
            lastEventMs = last,
            duplicateCount = duplicates,
            outOfOrderCount = outOfOrder,
            gapCount = gapCount,
            gaps = gaps,
            invalidValueCount = invalidValues,
            clockSkewCount = clockSkew,
            stale = stale,
            delayed = delayed,
            provenance = provenance,
            isSynthetic = isSynthetic,
            maxAgeMs = if (nowMs != null && last != null) nowMs - last else null,
            expectedClosureBars = expectedClosureBars.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            spikeCount = spikes.count,
            spikes = spikes.times,
        )
    }

    private class Spikes(val count: Int, val times: List<Long>)

    /**
     * Bars whose price left the market and was back at once: a wick, or a close that the next close takes back, of at
     * least [SPIKE_RANGES] times the median range of the [SPIKE_WINDOW] bars before. BTC, ETH, SOL and LTC had
     * none or one in each of 16 series of 2,300 to 5,000 bars at one exchange. Thin markets have more.
     */
    private fun spikes(candles: CandleReader): Spikes {
        val times = ArrayList<Long>()
        var count = 0
        fun range(i: Int) = kotlin.math.ln(candles.highAt(i) / candles.lowAt(i))
        // The last ranges in order, so that their middle needs no sorting.
        val sorted = DoubleArray(SPIKE_WINDOW)
        var filled = 0
        for (i in 0 until candles.size) {
            if (filled == SPIKE_WINDOW) {
                val usual = (sorted[SPIKE_WINDOW / 2 - 1] + sorted[SPIKE_WINDOW / 2]) / 2
                val o = candles.openAt(i)
                val c = candles.closeAt(i)
                val wick = maxOf(kotlin.math.ln(candles.highAt(i) / maxOf(o, c)), kotlin.math.ln(minOf(o, c) / candles.lowAt(i)))
                val before = candles.closeAt(i - 1)
                val jump = abs(kotlin.math.ln(c / before))
                val returned = i + 1 < candles.size && abs(kotlin.math.ln(candles.closeAt(i + 1) / before)) <= jump / 4
                if (usual > 0 && maxOf(wick, if (returned) jump else 0.0) >= SPIKE_RANGES * usual) {
                    count++
                    if (times.size < MAX_LISTED_ISSUES) times += candles.timestampAt(i)
                }
                val out = java.util.Arrays.binarySearch(sorted, range(i - SPIKE_WINDOW)).coerceAtLeast(0)
                System.arraycopy(sorted, out + 1, sorted, out, SPIKE_WINDOW - out - 1)
                filled--
            }
            val new = range(i)
            val at = java.util.Arrays.binarySearch(sorted, 0, filled, new).let { if (it >= 0) it else -it - 1 }
            System.arraycopy(sorted, at, sorted, at + 1, filled - at)
            sorted[at] = new
            filled++
        }
        return Spikes(count, times)
    }

    const val SPIKE_RANGES = 15.0
    private const val SPIKE_WINDOW = 50

    /** Reports are stored in every manifest, so their lists are bounded; the counts stay complete. */
    const val MAX_LISTED_ISSUES = 20
    const val MAX_LISTED_GAPS = 1_000

    fun qualityOf(report: SeriesQualityReport, isSynthetic: Boolean): DataQualityState = report.quality

    /** Immutable report if inputs match, otherwise INVALID. */
    fun validateBook(snapshot: OrderBookSnapshot, nowMs: Long, staleAfterMs: Long = 10_000L): Pair<DataQualityState, List<String>> {
        val flags = ArrayList<DataQualityState>()
        val issues = ArrayList<String>()
        if (!snapshot.isComplete) {
            flags.add(DataQualityState.INVALID)
            issues.add("Partial order-book snapshot is not complete depth.")
        }
        val bestBid = snapshot.bids.maxOfOrNull { it.price }
        val bestAsk = snapshot.asks.minOfOrNull { it.price }
        if (snapshot.bids.any { it.price <= 0.0 || it.size < 0.0 || !it.price.isFinite() || !it.size.isFinite() } ||
            snapshot.asks.any { it.price <= 0.0 || it.size < 0.0 || !it.price.isFinite() || !it.size.isFinite() }
        ) {
            flags.add(DataQualityState.INVALID)
            issues.add("Order-book level has non-positive/non-finite values.")
        }
        if (bestBid != null && bestAsk != null && bestAsk < bestBid) {
            flags.add(DataQualityState.INVALID)
            issues.add("Crossed order book: best ask below best bid.")
        }
        if (nowMs - snapshot.timestampMs > staleAfterMs) {
            flags.add(DataQualityState.STALE)
            issues.add("Order book is stale.")
        }
        if (snapshot.quality == DataQualityState.GAP_DETECTED || snapshot.quality == DataQualityState.DISCONNECTED) {
            flags.add(snapshot.quality)
            issues.add("Order book sequence/connection is degraded.")
        }
        val result = if (flags.isEmpty()) DataQualityState.VALID else MarketDataNormalizer.aggregate(flags)
        return result to issues
    }
}

/**
 * Incremental order-book consistency tracker for exchange sequence numbers. It never presents a
 * partial snapshot as complete depth and flags gaps instead of silently patching them.
 */
class OrderBookSequenceTracker(initialPrecision: Double? = null) {
    private var bestBid: Double? = null
    private var bestAsk: Double? = null
    private var bids = LinkedHashMap<Double, Double>()
    private var asks = LinkedHashMap<Double, Double>()
    private var lastSeq: Long? = null
    private var complete = false
    private var degraded = false

    var lastQuality: DataQualityState = DataQualityState.NOT_CONFIGURED
        private set
    val lastSequence: Long? get() = lastSeq
    val isComplete: Boolean get() = complete
    val qualityFlags: MutableList<DataQualityState> = ArrayList()

    fun reset() {
        bids = LinkedHashMap(); asks = LinkedHashMap(); lastSeq = null; complete = false; degraded = false
        bestBid = null; bestAsk = null; lastQuality = DataQualityState.NOT_CONFIGURED; qualityFlags.clear()
    }

    fun applySnapshot(snapshot: OrderBookSnapshot, nowMs: Long, staleAfterMs: Long = 10_000L): DataQualityState {
        qualityFlags.clear()
        bids = LinkedHashMap(); asks = LinkedHashMap()
        snapshot.bids.sortedByDescending { it.price }.forEach { bids[it.price] = it.size }
        snapshot.asks.sortedBy { it.price }.forEach { asks[it.price] = it.size }
        lastSeq = snapshot.sequence
        complete = snapshot.isComplete && snapshot.sequence != null
        degraded = false
        if (!snapshot.isComplete) qualityFlags.add(DataQualityState.INVALID)
        if (nowMs - snapshot.timestampMs > staleAfterMs) qualityFlags.add(DataQualityState.STALE)
        lastQuality = if (qualityFlags.isEmpty()) DataQualityState.VALID else MarketDataNormalizer.aggregate(qualityFlags)
        refreshBest()
        return lastQuality
    }

    fun applyUpdate(sequence: Long?, bids: List<OrderBookLevel>, asks: List<OrderBookLevel>, timestampMs: Long, nowMs: Long, staleAfterMs: Long = 10_000L): DataQualityState {
        qualityFlags.clear()
        val prev = lastSeq
        if (sequence == null || prev == null) {
            degraded = true
            qualityFlags.add(DataQualityState.INVALID)
            qualityFlags.add(DataQualityState.NOT_CONFIGURED)
            lastQuality = DataQualityState.INVALID
            return lastQuality
        }
        if (sequence <= prev) {
            qualityFlags.add(DataQualityState.DUPLICATE)
            lastQuality = DataQualityState.DUPLICATE
            return lastQuality
        }
        if (sequence != prev + 1) {
            degraded = true
            complete = false
            qualityFlags.add(DataQualityState.GAP_DETECTED)
        }
        if (!degraded) {
            applyLevels(bids, asks)
            lastSeq = sequence
            val bb = bestBid
            val ba = bestAsk
            if (bb != null && ba != null && ba < bb) qualityFlags.add(DataQualityState.INVALID)
            if (nowMs - timestampMs > staleAfterMs) qualityFlags.add(DataQualityState.STALE)
            lastQuality = when {
                qualityFlags.isNotEmpty() -> MarketDataNormalizer.aggregate(qualityFlags)
                !complete -> DataQualityState.INVALID
                else -> DataQualityState.VALID
            }
        } else {
            lastQuality = MarketDataNormalizer.aggregate(qualityFlags)
        }
        return lastQuality
    }

    fun applyLevels(bidsUpdate: List<OrderBookLevel>, asksUpdate: List<OrderBookLevel>) {
        bidsUpdate.forEach { lvl -> if (lvl.size == 0.0) bids.remove(lvl.price) else bids[lvl.price] = lvl.size }
        asksUpdate.forEach { lvl -> if (lvl.size == 0.0) asks.remove(lvl.price) else asks[lvl.price] = lvl.size }
        refreshBest()
    }

    private fun refreshBest() {
        bestBid = bids.keys.maxOrNull()
        bestAsk = asks.keys.minOrNull()
    }

    fun snapshot(instrumentId: String, providerId: String, timestampMs: Long): OrderBookSnapshot {
        val quality = when {
            !complete || degraded -> DataQualityState.GAP_DETECTED
            lastQuality == DataQualityState.VALID -> DataQualityState.VALID
            else -> lastQuality
        }
        return OrderBookSnapshot(
            instrumentId = instrumentId,
            providerId = providerId,
            bids = bids.entries.sortedByDescending { it.key }.map { OrderBookLevel(it.key, it.value) },
            asks = asks.entries.sortedBy { it.key }.map { OrderBookLevel(it.key, it.value) },
            sequence = lastSeq,
            isComplete = complete && !degraded,
            timestampMs = timestampMs,
            quality = quality,
        )
    }
}

/** Bridges the existing P2.1/P2.2 synthetic or historical series into the canonical P2.3 dataset. */
object LegacyMarketDataBridge {
    const val SYNTHETIC_PROVIDER = "synthetic-demo-fixture"

    fun fromSeriesSnapshot(snapshot: SeriesSnapshot, nowMs: Long): CanonicalDataset {
        val provenance = DataProvenance(
            providerId = SYNTHETIC_PROVIDER,
            feedId = snapshot.feedIdentity.feedId,
            providerSymbol = snapshot.instrumentId.value,
            sourceRef = "fot-builtin-synthetic-fixture",
            licenseLabel = "FOT synthetic demo fixture (not market data)",
            fetchedAtEpochMs = nowMs,
            providerVersion = "p2.1-synthetic-v1",
        )
        return build(
            symbol = snapshot.instrumentId.value,
            timeframe = snapshot.timeframe,
            candles = snapshot.candles,
            isSynthetic = snapshot.isSynthetic,
            provenance = provenance,
            nowMs = nowMs,
            sourceRef = snapshot.sourceLabel,
        )
    }

    fun fromMarketSeries(series: MarketSeries, nowMs: Long): CanonicalDataset {
        val provenance = DataProvenance(
            providerId = if (series.isSynthetic) SYNTHETIC_PROVIDER else "caller-supplied-historical",
            feedId = series.feedId,
            providerSymbol = series.symbol,
            sourceRef = "fot-autonomous-market-series",
            licenseLabel = if (series.isSynthetic) "FOT synthetic demo fixture (not market data)" else "Caller-supplied dataset; no licensed provider configured",
            fetchedAtEpochMs = nowMs,
            providerVersion = "p2.2-series-v1",
        )
        return build(series.symbol, series.timeframe, series.candles, series.isSynthetic, provenance, nowMs, series.feedLabel)
    }

    private fun build(
        symbol: String,
        timeframe: Timeframe,
        candles: List<Candle>,
        isSynthetic: Boolean,
        provenance: DataProvenance,
        nowMs: Long,
        sourceRef: String,
    ): CanonicalDataset {
        val report = DataQualityValidator.validateSeries(
            candles = candles,
            timeframe = timeframe,
            nowMs = null,
            isSynthetic = isSynthetic,
            provenance = provenance,
        )
        val assetClass = InstrumentClassifier.classify(symbol)
        val events = candles.mapIndexed { index, c ->
            CanonicalMarketEvent(
                eventId = "evt-${provenance.providerId}-${symbol}-${timeframe.label}-$index-${c.openTimeEpochMs}",
                kind = CanonicalEventKind.CANDLE,
                instrumentId = symbol,
                canonicalSymbol = symbol,
                providerSymbol = provenance.providerSymbol,
                assetClass = assetClass,
                providerId = provenance.providerId,
                feedId = provenance.feedId,
                eventTimestampMs = c.openTimeEpochMs,
                receiveTimestampMs = nowMs,
                timeframe = timeframe,
                open = c.open,
                high = c.high,
                low = c.low,
                close = c.close,
                volume = c.volume,
                quality = if (isSynthetic) DataQualityState.SYNTHETIC else report.quality,
                qualityFlags = listOf(if (isSynthetic) DataQualityState.SYNTHETIC else report.quality),
                synthetic = isSynthetic,
                feedMode = if (isSynthetic) DataFeedMode.SYNTHETIC else DataFeedMode.HISTORICAL,
                provenance = provenance.copy(sourceRef = sourceRef),
            )
        }
        return CanonicalDataset(
            datasetId = "ds-${provenance.providerId}-$symbol-${timeframe.label}-${candles.size}",
            symbol = symbol,
            timeframe = timeframe,
            providerId = provenance.providerId,
            feedId = provenance.feedId,
            isSynthetic = isSynthetic,
            mode = if (isSynthetic) DataFeedMode.SYNTHETIC else DataFeedMode.HISTORICAL,
            candles = candles,
            events = events,
            provenance = provenance,
            quality = if (isSynthetic) DataQualityState.SYNTHETIC else report.quality,
            qualityReport = report,
        )
    }
}
