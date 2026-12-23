package com.fot.core.p23.quant

import com.fot.core.common.format.PriceFormatter
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.strategy.smc.ConfirmationStatus
import com.fot.core.strategy.smc.SmcDetector
import com.fot.core.strategy.smc.SmcEvidence
import com.fot.core.strategy.smc.SmcKind
import java.math.BigDecimal
import java.math.RoundingMode

// =====================================================================================
// DOM / Order Book
// =====================================================================================

data class DomConfig(
    val maxLevels: Int = 12,
    val aggregationTicks: Int = 1,
    val tickSize: BigDecimal = BigDecimal("0.01"),
    val maxStalenessMs: Long = 5_000L,
) {
    init {
        require(maxLevels >= 1)
        require(aggregationTicks >= 1)
        require(tickSize > BigDecimal.ZERO)
        require(maxStalenessMs >= 0L)
    }
}

data class DomLevel(
    val price: BigDecimal,
    val size: BigDecimal,
    val cumulativeDepth: BigDecimal,
    val depthPct: Double,
    val side: AggressorSide,
)

data class DomAnalytics(
    val symbol: String,
    val venue: String,
    val timestampMs: Long,
    val available: Boolean,
    val reason: String?,
    val isObservedBook: Boolean,
    val bestBid: BigDecimal?,
    val bestAsk: BigDecimal?,
    val midPrice: BigDecimal?,
    val spread: BigDecimal?,
    val spreadBps: Double?,
    val bids: List<DomLevel>,
    val asks: List<DomLevel>,
    val totalBidDepth: BigDecimal,
    val totalAskDepth: BigDecimal,
    val depthImbalance: Double?,
    val syncState: BookSyncState,
    val stalenessMs: Long?,
    val isStale: Boolean,
    val provenance: QuantProvenance?,
    val aggregatedTicks: Int,
    val levelsRequested: Int,
    val recoveryNote: String?,
    val warnings: List<String>,
)

/**
 * DOM analytics from observed order-book snapshots only. Missing, stale, crossed, incomplete or
 * desynchronized books return `available=false`; depth is never reconstructed or invented.
 */
object DomAnalyticsEngine {
    fun analyze(snapshot: BookSnapshot?, config: DomConfig, nowMs: Long, recoveryNote: String? = null): DomAnalytics {
        if (snapshot == null) return unavailable("null", "null", null, null, BookSyncState.UNKNOWN, config, "No order-book snapshot supplied; DOM is unavailable.", recoveryNote)
        val staleness = (nowMs - snapshot.timestampMs).coerceAtLeast(0L)
        val baseReason = when {
            !snapshot.isCompleteSnapshot -> "Snapshot is not a complete book snapshot; depth cannot be trusted."
            snapshot.syncState == BookSyncState.DESYNCHRONIZED -> "Book is desynchronized; waiting for snapshot recovery."
            snapshot.syncState == BookSyncState.RECONNECTING -> "Book stream is reconnecting; DOM unavailable."
            snapshot.syncState == BookSyncState.ERROR -> "Book stream error; DOM unavailable."
            snapshot.syncState == BookSyncState.INITIALIZING -> "Book is initializing; waiting for synchronized snapshot."
            snapshot.syncState == BookSyncState.STALE -> "Provider marked book STALE; DOM unavailable."
            snapshot.syncState != BookSyncState.SYNCHRONIZED -> "Book synchronization state is unknown; DOM unavailable."
            !snapshot.hasBothSides -> "Book snapshot is missing bid or ask depth; DOM unavailable (never fabricated)."
            staleness > config.maxStalenessMs -> "Book snapshot is stale by ${staleness - config.maxStalenessMs}ms (max staleness ${config.maxStalenessMs}ms); DOM unavailable."
            else -> null
        }
        if (baseReason != null) {
            return unavailable(snapshot.symbol, snapshot.venue, snapshot.timestampMs, snapshot.provenance, snapshot.syncState, config, baseReason, recoveryNote, staleness, snapshot)
        }
        val bestBidRaw = snapshot.bids.maxOf { it.price }
        val bestAskRaw = snapshot.asks.minOf { it.price }
        if (bestBidRaw >= bestAskRaw) {
            return unavailable(snapshot.symbol, snapshot.venue, snapshot.timestampMs, snapshot.provenance, snapshot.syncState, config, "Crossed or locked book (best bid $bestBidRaw >= best ask $bestAskRaw); DOM unavailable.", recoveryNote, staleness, snapshot)
        }
        val aggWidth = config.tickSize.multiply(BigDecimal(config.aggregationTicks))
        val bidsAgg = aggregate(snapshot.bids, aggWidth, AggressorSide.BUY)
        val asksAgg = aggregate(snapshot.asks, aggWidth, AggressorSide.SELL)
        val bidsTop = bidsAgg.entries.sortedByDescending { it.key }.take(config.maxLevels)
        val asksTop = asksAgg.entries.sortedBy { it.key }.take(config.maxLevels)
        val totalBid = bidsTop.fold(BigDecimal.ZERO) { a, e -> a.add(e.value) }
        val totalAsk = asksTop.fold(BigDecimal.ZERO) { a, e -> a.add(e.value) }
        val bidLevels = toLevels(bidsTop, totalBid, AggressorSide.BUY)
        val askLevels = toLevels(asksTop, totalAsk, AggressorSide.SELL)
        val bestBid = bidsTop.firstOrNull()?.key
        val bestAsk = asksTop.firstOrNull()?.key
        val spread = if (bestBid != null && bestAsk != null) bestAsk.subtract(bestBid) else null
        val mid = if (bestBid != null && bestAsk != null) bestBid.add(bestAsk).divide(BigDecimal(2), QuantMath.MC) else null
        val spreadBps = if (spread != null && mid != null && mid > BigDecimal.ZERO) spread.divide(mid, QuantMath.MC).multiply(BigDecimal(10000)).toDouble() else null
        val sum = totalBid.add(totalAsk)
        val imbalance = if (sum > BigDecimal.ZERO) totalBid.subtract(totalAsk).divide(sum, QuantMath.MC).toDouble() else null
        return DomAnalytics(
            symbol = snapshot.symbol, venue = snapshot.venue, timestampMs = snapshot.timestampMs, available = true, reason = null,
            isObservedBook = true, bestBid = bestBid, bestAsk = bestAsk, midPrice = mid, spread = spread, spreadBps = spreadBps,
            bids = bidLevels, asks = askLevels, totalBidDepth = totalBid, totalAskDepth = totalAsk, depthImbalance = imbalance,
            syncState = snapshot.syncState, stalenessMs = staleness, isStale = false, provenance = snapshot.provenance,
            aggregatedTicks = config.aggregationTicks, levelsRequested = config.maxLevels, recoveryNote = recoveryNote,
            warnings = buildList {
                if (snapshot.sequence == null) add("Provider snapshot has no sequence number; gap detection is not supported for this snapshot.")
                if (snapshot.provenance.isSynthetic) add("Synthetic book snapshot: DOM mechanics demonstrated on non-market data.")
            },
        )
    }

    private fun aggregate(levels: List<BookLevel>, width: BigDecimal, side: AggressorSide): Map<BigDecimal, BigDecimal> {
        val map = LinkedHashMap<BigDecimal, BigDecimal>()
        for (l in levels) {
            if (l.size <= BigDecimal.ZERO) continue
            val key = if (side == AggressorSide.BUY) QuantMath.floorToTick(l.price, width) else {
                // Ask levels group upward so the best ask remains the lowest bucket key.
                l.price.divide(width, 0, RoundingMode.CEILING).multiply(width)
            }
            map[key] = (map[key] ?: BigDecimal.ZERO).add(l.size)
        }
        return map
    }

    private fun toLevels(entries: List<Map.Entry<BigDecimal, BigDecimal>>, total: BigDecimal, side: AggressorSide): List<DomLevel> {
        var cumulative = BigDecimal.ZERO
        return entries.map { e ->
            cumulative = cumulative.add(e.value)
            val pct = if (total > BigDecimal.ZERO) cumulative.divide(total, QuantMath.MC).toDouble() else 0.0
            DomLevel(e.key, e.value, cumulative, pct, side)
        }
    }

    private fun unavailable(
        symbol: String, venue: String, timestampMs: Long?, provenance: QuantProvenance?, syncState: BookSyncState,
        config: DomConfig, reason: String, recoveryNote: String?, stalenessMs: Long? = null, snapshot: BookSnapshot? = null,
    ) = DomAnalytics(
        symbol = snapshot?.symbol ?: symbol, venue = snapshot?.venue ?: venue, timestampMs = timestampMs ?: 0L, available = false,
        reason = reason, isObservedBook = snapshot != null, bestBid = null, bestAsk = null, midPrice = null, spread = null,
        spreadBps = null, bids = emptyList(), asks = emptyList(), totalBidDepth = BigDecimal.ZERO, totalAskDepth = BigDecimal.ZERO,
        depthImbalance = null, syncState = syncState, stalenessMs = stalenessMs, isStale = stalenessMs != null && stalenessMs > config.maxStalenessMs,
        provenance = provenance, aggregatedTicks = config.aggregationTicks, levelsRequested = config.maxLevels, recoveryNote = recoveryNote,
        warnings = listOf(reason),
    )
}

/** Tracks snapshot recovery across a book feed; clears displayed depth on desync and waits for a fresh snapshot. */
class DomBookTracker(private val config: DomConfig) {
    var lastAnalytics: DomAnalytics? = null
        private set
    var recoveryCount: Int = 0
        private set
    private var awaitingSnapshot = false
    private var recoveryNote: String? = null

    fun update(snapshot: BookSnapshot?, nowMs: Long): DomAnalytics {
        if (snapshot != null && (snapshot.syncState == BookSyncState.DESYNCHRONIZED || snapshot.syncState == BookSyncState.RECONNECTING || snapshot.syncState == BookSyncState.ERROR)) {
            if (!awaitingSnapshot) { awaitingSnapshot = true; recoveryCount++; recoveryNote = "Book integrity failure at ${snapshot.timestampMs}; depth cleared; awaiting synchronized snapshot recovery #$recoveryCount." }
        }
        val usable = snapshot != null && snapshot.syncState == BookSyncState.SYNCHRONIZED && snapshot.isCompleteSnapshot && snapshot.hasBothSides
        if (usable) recoveryNote = if (awaitingSnapshot) "Snapshot recovery completed at ${snapshot!!.timestampMs}; DOM restored from synchronized snapshot." else null.also { awaitingSnapshot = false }
        if (usable) awaitingSnapshot = false
        val out = DomAnalyticsEngine.analyze(snapshot, config, nowMs, recoveryNote)
        lastAnalytics = out
        return out
    }
}

// =====================================================================================
// Liquidity Heatmap
// =====================================================================================

data class HeatmapConfig(
    val maxLevels: Int = 20,
    val tickSize: BigDecimal = BigDecimal("0.01"),
    val wallPercentile: Double = 95.0,
    val wallMinFrames: Int = 3,
    val maxFrames: Int = 500,
)

data class HeatmapFrame(
    val timestampMs: Long,
    val sequence: Long?,
    val levels: List<HeatmapLevel>,
    val syncState: BookSyncState,
    val isObservedBookEvent: Boolean,
)

data class HeatmapLevel(
    val price: BigDecimal,
    val bidSize: BigDecimal,
    val askSize: BigDecimal,
    val totalSize: BigDecimal,
)

enum class LiquidityChangeKind { ADDITION, CANCELLATION, SIZE_INCREASE, SIZE_DECREASE }

data class LiquidityChange(
    val fromTimestampMs: Long,
    val toTimestampMs: Long,
    val price: BigDecimal,
    val side: AggressorSide,
    val previousSize: BigDecimal,
    val newSize: BigDecimal,
    val delta: BigDecimal,
    val kind: LiquidityChangeKind,
    val observed: Boolean = true,
)

data class LiquidityWallHypothesis(
    val price: BigDecimal,
    val side: AggressorSide,
    val averageSize: BigDecimal,
    val persistenceFrames: Int,
    val status: FlowHypothesisStatus,
    val note: String,
)

data class LiquiditySweepHypothesis(
    val timestampMs: Long,
    val price: BigDecimal,
    val side: AggressorSide,
    val wallPrice: BigDecimal?,
    val status: FlowHypothesisStatus,
    val note: String,
)

data class LiquidityMigration(
    val fromBidCenter: BigDecimal?,
    val toBidCenter: BigDecimal?,
    val fromAskCenter: BigDecimal?,
    val toAskCenter: BigDecimal?,
    val note: String,
)

data class LiquidityHeatmapResult(
    val frames: List<HeatmapFrame>,
    val historyAvailable: Boolean,
    val historyNote: String,
    val wallHypotheses: List<LiquidityWallHypothesis>,
    val changes: List<LiquidityChange>,
    val sweeps: List<LiquiditySweepHypothesis>,
    val migration: LiquidityMigration?,
    val warnings: List<String>,
    val observedBookEventsOnly: Boolean,
)

object LiquidityHeatmapEngine {
    fun build(
        capturedSnapshots: List<BookSnapshot>,
        trades: List<TradeEvent> = emptyList(),
        config: HeatmapConfig = HeatmapConfig(),
    ): LiquidityHeatmapResult {
        if (capturedSnapshots.isEmpty()) {
            return LiquidityHeatmapResult(
                frames = emptyList(), historyAvailable = false,
                historyNote = "Historical liquidity heatmap requires captured historical order-book events. It is not reconstructed from candles or OHLCV and is UNAVAILABLE.",
                wallHypotheses = emptyList(), changes = emptyList(), sweeps = emptyList(), migration = null,
                warnings = listOf("No captured book snapshots; historical heatmap unavailable."), observedBookEventsOnly = true,
            )
        }
        val warnings = LinkedHashSet<String>()
        val usable = capturedSnapshots.filter {
            it.isUsable && it.bid().let { b -> b } && it.asks.isNotEmpty()
        }.sortedBy { it.timestampMs }
        if (usable.isEmpty()) {
            warnings.add("Captured snapshots exist but none are complete synchronized books; heatmap unavailable.")
            return LiquidityHeatmapResult(
                frames = emptyList(), historyAvailable = false,
                historyNote = "Captured snapshots exist but none are complete synchronized books; no heatmap is reconstructed.",
                wallHypotheses = emptyList(), changes = emptyList(), sweeps = emptyList(), migration = null,
                warnings = warnings.toList(), observedBookEventsOnly = true,
            )
        }
        if (usable.any { it.provenance.isSynthetic }) warnings.add("Synthetic book snapshots included: heatmap mechanics demonstrated on non-market data.")
        val frames = usable.takeLast(config.maxFrames).map { snap ->
            val bids = snap.bids.groupBy { QuantMath.floorToTick(it.price, config.tickSize) }.mapValues { e -> e.value.fold(BigDecimal.ZERO) { a, l -> a.add(l.size) } }
            val asks = snap.asks.groupBy { QuantMath.floorToTick(it.price, config.tickSize) }.mapValues { e -> e.value.fold(BigDecimal.ZERO) { a, l -> a.add(l.size) } }
            val prices = (bids.keys + asks.keys).distinct().sorted()
            val pinned = if (prices.size <= config.maxLevels) prices else {
                val mid = snap.bids.maxOf { it.price }.add(snap.asks.minOf { it.price }).divide(BigDecimal(2), QuantMath.MC)
                prices.sortedBy { it.subtract(mid).abs() }.take(config.maxLevels).sorted()
            }
            val levels = pinned.map { p ->
                val b = bids[p] ?: BigDecimal.ZERO
                val a = asks[p] ?: BigDecimal.ZERO
                HeatmapLevel(p, b, a, b.add(a))
            }
            HeatmapFrame(snap.timestampMs, snap.sequence, levels, snap.syncState, true)
        }
        val changes = ArrayList<LiquidityChange>()
        for (i in 1 until frames.size) {
            val prev = frames[i - 1]; val cur = frames[i]
            val prevBid = prev.levels.associate { it.price to it.bidSize }
            val curBid = cur.levels.associate { it.price to it.bidSize }
            val prevAsk = prev.levels.associate { it.price to it.askSize }
            val curAsk = cur.levels.associate { it.price to it.askSize }
            // A price that only one of the two frames covers says nothing about a change.
            val both = maxOf(prev.levels.first().price, cur.levels.first().price)..minOf(prev.levels.last().price, cur.levels.last().price)
            for (price in (prevBid.keys + curBid.keys).filter { it in both }) {
                val a = prevBid[price] ?: BigDecimal.ZERO; val b = curBid[price] ?: BigDecimal.ZERO
                if (a == b) continue
                val kind = when { a == BigDecimal.ZERO -> LiquidityChangeKind.ADDITION; b == BigDecimal.ZERO -> LiquidityChangeKind.CANCELLATION; b > a -> LiquidityChangeKind.SIZE_INCREASE; else -> LiquidityChangeKind.SIZE_DECREASE }
                changes.add(LiquidityChange(prev.timestampMs, cur.timestampMs, price, AggressorSide.BUY, a, b, b.subtract(a), kind))
            }
            for (price in (prevAsk.keys + curAsk.keys).filter { it in both }) {
                val a = prevAsk[price] ?: BigDecimal.ZERO; val b = curAsk[price] ?: BigDecimal.ZERO
                if (a == b) continue
                val kind = when { a == BigDecimal.ZERO -> LiquidityChangeKind.ADDITION; b == BigDecimal.ZERO -> LiquidityChangeKind.CANCELLATION; b > a -> LiquidityChangeKind.SIZE_INCREASE; else -> LiquidityChangeKind.SIZE_DECREASE }
                changes.add(LiquidityChange(prev.timestampMs, cur.timestampMs, price, AggressorSide.SELL, a, b, b.subtract(a), kind))
            }
        }
        // Wall hypotheses: levels whose size >= high percentile and persists across multiple frames.
        val allSizes = frames.flatMap { f -> f.levels.map { it.totalSize } }.filter { it > BigDecimal.ZERO }
        val pctThreshold = QuantMath.percentile(allSizes, config.wallPercentile) ?: BigDecimal.ZERO
        val persistence = HashMap<Pair<BigDecimal, AggressorSide>, MutableList<BigDecimal>>()
        val firstSeen = HashMap<BigDecimal, Long>()
        for (f in frames) for (l in f.levels) {
            firstSeen.putIfAbsent(l.price, f.timestampMs)
            if (l.bidSize > BigDecimal.ZERO) persistence.getOrPut(l.price to AggressorSide.BUY) { ArrayList() }.add(l.bidSize)
            if (l.askSize > BigDecimal.ZERO) persistence.getOrPut(l.price to AggressorSide.SELL) { ArrayList() }.add(l.askSize)
        }
        val walls = persistence.mapNotNull { (key, sizes) ->
            val last = sizes.takeLast(config.wallMinFrames)
            if (sizes.size >= config.wallMinFrames && last.all { it >= pctThreshold } && pctThreshold > BigDecimal.ZERO) {
                val avg = sizes.fold(BigDecimal.ZERO) { a, s -> a.add(s) }.divide(BigDecimal(sizes.size), QuantMath.MC)
                LiquidityWallHypothesis(key.first, key.second, avg, sizes.size, FlowHypothesisStatus.HYPOTHESIS,
                    "Resting liquidity wall observed across ${sizes.size} frames; wall persistence is descriptive and cancellation/spoofing risk is unknown.")
            } else null
        }.sortedWith(compareByDescending<LiquidityWallHypothesis> { it.averageSize }.thenByDescending { it.persistenceFrames })

        // Sweep hypotheses: observed trade price trades through a wall level while wall size decreases in next frame.
        val sweeps = ArrayList<LiquiditySweepHypothesis>()
        if (trades.isNotEmpty()) {
            for (wall in walls) {
                val since = firstSeen.getValue(wall.price)
                val hit = trades.firstOrNull { t -> t.timestampMs >= since && ((wall.side == AggressorSide.BUY && t.price <= wall.price) || (wall.side == AggressorSide.SELL && t.price >= wall.price)) }
                if (hit != null) {
                    sweeps.add(LiquiditySweepHypothesis(hit.timestampMs, hit.price, wall.side, wall.price, FlowHypothesisStatus.HYPOTHESIS,
                        "Observed trade traded through a resting wall price; whether this was a liquidity sweep is a hypothesis, not confirmed intent."))
                }
            }
        }
        val migration = if (frames.size >= 2) {
            val first = frames.first(); val last = frames.last()
            fun center(frame: HeatmapFrame, side: AggressorSide): BigDecimal? {
                val ls = frame.levels.mapNotNull { if (side == AggressorSide.BUY && it.bidSize > BigDecimal.ZERO) it.price.multiply(it.bidSize) to it.bidSize else if (side == AggressorSide.SELL && it.askSize > BigDecimal.ZERO) it.price.multiply(it.askSize) to it.askSize else null }
                val total = ls.fold(BigDecimal.ZERO) { a, p -> a.add(p.second) }
                return if (total > BigDecimal.ZERO) ls.fold(BigDecimal.ZERO) { a, p -> a.add(p.first) }.divide(total, QuantMath.MC) else null
            }
            val fb = center(first, AggressorSide.BUY); val lb = center(last, AggressorSide.BUY)
            val fa = center(first, AggressorSide.SELL); val la = center(last, AggressorSide.SELL)
            LiquidityMigration(fb, lb, fa, la, "Volume-weighted observed depth center migration across captured frames; derived descriptive metric.")
        } else null
        return LiquidityHeatmapResult(
            frames = frames, historyAvailable = true,
            historyNote = "Heatmap built from ${frames.size} captured historical book snapshot(s); displayed liquidity is observed, walls/sweeps are hypotheses.",
            wallHypotheses = walls, changes = changes, sweeps = sweeps, migration = migration,
            warnings = warnings.toList(), observedBookEventsOnly = true,
        )
    }

    private fun BookSnapshot.bid(): Boolean = bids.isNotEmpty()
}

// =====================================================================================
// Time & Sales
// =====================================================================================

data class TimeSalesFilter(
    val minSize: BigDecimal? = null,
    val maxSize: BigDecimal? = null,
    val side: AggressorSide? = null,
    val search: String? = null,
    val fromMs: Long? = null,
    val toMs: Long? = null,
    val bigTradesOnly: Boolean = false,
)

data class TimeSalesRow(
    val timestampMs: Long,
    val price: BigDecimal,
    val quantity: BigDecimal,
    val notional: BigDecimal,
    val side: AggressorSide,
    val venue: String,
    val providerId: String,
    val tradeId: String,
    val sequence: Long?,
    val classificationMethod: TradeClassificationMethod,
    val estimatedSide: Boolean,
    val isBigTrade: Boolean,
    val dataQuality: QuantDataQuality,
    val provenance: QuantProvenance,
)

data class TimeSalesResult(
    val rows: List<TimeSalesRow>,
    val totalBuffered: Int,
    val totalTradesSeen: Long,
    val filteredOut: Int,
    val filter: TimeSalesFilter,
    val autoScroll: Boolean,
    val paused: Boolean,
    val bufferedWhilePaused: Int,
    val lastUpdatedMs: Long,
    val note: String,
)

/**
 * Bounded Time & Sales feed with filtering, search, size thresholds, buy/sell filtering,
 * auto-scroll and pause. Paused mode freezes displayed rows while buffering new events.
 */
class TimeSalesFeed(
    private val maxRows: Int = 2_000,
    private val maxPausedBuffer: Int = 5_000,
) {
    private val all = ArrayDeque<TradeEvent>()
    private val pausedBuffer = ArrayDeque<TradeEvent>()
    private var seenIds = LinkedHashSet<String>()
    private var totalSeen = 0L
    var filter: TimeSalesFilter = TimeSalesFilter()
        private set
    var autoScroll: Boolean = true
        private set
    var paused: Boolean = false
        private set
    private var bigTradeIds: Set<String> = emptySet()
    private var lastResult: TimeSalesResult? = null

    fun setFilter(newFilter: TimeSalesFilter) { filter = newFilter; refreshResult() }
    fun setAutoScroll(enabled: Boolean) { autoScroll = enabled; refreshResult() }
    fun pause() { paused = true; refreshResult() }
    fun resume() {
        paused = false
        while (pausedBuffer.isNotEmpty() && all.size < maxRows) all.addLast(pausedBuffer.removeFirst())
        refreshResult()
    }
    fun clear() { all.clear(); pausedBuffer.clear(); seenIds.clear(); totalSeen = 0; lastResult = null }
    fun setBigTradeIds(ids: Set<String>) { bigTradeIds = ids; refreshResult() }

    fun ingest(events: List<TradeEvent>, nowMs: Long): TimeSalesResult {
        for (e in events.sortedWith(compareBy({ it.timestampMs }, { it.sequence ?: Long.MAX_VALUE }))) {
            val key = "${e.providerId}|${e.venue}|${e.tradeId}"
            if (!seenIds.add(key)) continue
            totalSeen++
            if (paused) {
                if (pausedBuffer.size >= maxPausedBuffer) pausedBuffer.removeFirst()
                pausedBuffer.addLast(e)
            } else {
                if (all.size >= maxRows) all.removeFirst()
                all.addLast(e)
            }
        }
        refreshResult(nowMs)
        return lastResult ?: TimeSalesResult(emptyList(), 0, totalSeen, 0, filter, autoScroll, paused, pausedBuffer.size, nowMs, "No events seen.")
    }

    fun snapshot(nowMs: Long): TimeSalesResult { refreshResult(nowMs); return lastResult ?: TimeSalesResult(emptyList(), 0, totalSeen, 0, filter, autoScroll, paused, pausedBuffer.size, nowMs, "No events seen.") }

    private fun refreshResult(nowMs: Long = lastResult?.lastUpdatedMs ?: 0L) {
        val f = filter
        val minSize = f.minSize
        val maxSize = f.maxSize
        val sideFilter = f.side
        val fromMs = f.fromMs
        val toMs = f.toMs
        val bigOnly = f.bigTradesOnly
        val filtered = all.asSequence().mapNotNull { e ->
            if (minSize != null && e.quantity < minSize) return@mapNotNull null
            if (maxSize != null && e.quantity > maxSize) return@mapNotNull null
            if (sideFilter != null && e.aggressorSide != sideFilter) return@mapNotNull null
            if (fromMs != null && e.timestampMs < fromMs) return@mapNotNull null
            if (toMs != null && e.timestampMs > toMs) return@mapNotNull null
            val isBig = "${e.providerId}|${e.venue}|${e.tradeId}" in bigTradeIds
            if (bigOnly && !isBig) return@mapNotNull null
            val q = f.search?.trim()?.lowercase()
            if (!q.isNullOrEmpty()) {
                val hay = "${e.tradeId} ${e.venue} ${e.providerId} ${e.aggressorSide.name} ${e.price.toPlainString()} ${e.quantity.toPlainString()}".lowercase()
                if (!hay.contains(q)) return@mapNotNull null
            }
            TimeSalesRow(
                timestampMs = e.timestampMs, price = e.price, quantity = e.quantity, notional = e.price.multiply(e.quantity),
                side = e.aggressorSide, venue = e.venue, providerId = e.providerId, tradeId = e.tradeId, sequence = e.sequence,
                classificationMethod = e.classificationMethod, estimatedSide = e.estimatedSide, isBigTrade = isBig,
                dataQuality = e.provenance.quality, provenance = e.provenance,
            )
        }.toList()
        val note = when {
            paused -> "Paused: displayed rows frozen; ${pausedBuffer.size} new event(s) buffered (bounded $maxPausedBuffer)."
            filter.minSize != null || filter.side != null || !filter.search.isNullOrBlank() || filter.bigTradesOnly -> "Filter active (${filtered.size} shown of ${all.size} buffered)."
            else -> "Time & Sales from trade events only; side follows provider classification (estimated sides are flagged)."
        }
        lastResult = TimeSalesResult(filtered, all.size, totalSeen, all.size - filtered.size, filter, autoScroll, paused, pausedBuffer.size, nowMs, note)
    }
}

// =====================================================================================
// Market Structure (reuses existing SmcDetector; no repainting)
// =====================================================================================

enum class StructureBias(val label: String) { BULLISH("Bullish"), BEARISH("Bearish"), NEUTRAL("Neutral / range"), UNKNOWN("Unknown") }

data class StructureLevelEvent(
    val index: Int,
    val confirmedAtIndex: Int,
    val kind: String,
    val direction: StructureBias,
    val price: BigDecimal,
    val note: String,
)

data class StructureOverlayMarker(
    val index: Int,
    val confirmedAtIndex: Int,
    val price: BigDecimal,
    val kind: String,
    val label: String,
    val direction: Direction,
)

data class MarketStructureSnapshot(
    val symbol: String,
    val timeframeLabel: String,
    val asOfIndex: Int,
    val asOfMs: Long,
    val barCount: Int,
    val events: List<SmcEvidence>,
    val hh: List<StructureLevelEvent>,
    val hl: List<StructureLevelEvent>,
    val lh: List<StructureLevelEvent>,
    val ll: List<StructureLevelEvent>,
    val bos: List<StructureLevelEvent>,
    val choch: List<StructureLevelEvent>,
    val mss: List<StructureLevelEvent>,
    val swings: List<StructureLevelEvent>,
    val displacement: List<StructureLevelEvent>,
    val liquiditySweeps: List<StructureLevelEvent>,
    val breakouts: List<StructureLevelEvent>,
    val failedBreakouts: List<StructureLevelEvent>,
    val reclaims: List<StructureLevelEvent>,
    val bias: StructureBias,
    val multiTimeframeAlignment: String,
    val higherTimeframeConfirmation: String,
    val overlayMarkers: List<StructureOverlayMarker>,
    val note: String,
)

object MarketStructureAdapter {
    private const val RANGE_LOOKBACK = 20
    private const val SWING_FAILURE_WINDOW = 40

    /**
     * Builds a point-in-time snapshot. When [asOfIndex] is supplied, only candles up to that
     * index are read and only events confirmed at or before that index are returned. Calling
     * this for every historical index therefore never changes a past annotation (no repainting).
     */
    fun snapshot(
        candles: List<Candle>,
        symbol: String,
        timeframeLabel: String,
        asOfIndex: Int? = null,
        higherTimeframeSnapshots: List<MarketStructureSnapshot> = emptyList(),
        timeFrameMinutes: Int? = null,
    ): MarketStructureSnapshot {
        val idx = (asOfIndex ?: candles.lastIndex).coerceIn(if (candles.isEmpty()) 0 else 0, candles.lastIndex.coerceAtLeast(0))
        if (candles.isEmpty()) {
            return emptySnapshot(symbol, timeframeLabel, -1, 0L)
        }
        val prefix = candles.take(idx + 1)
        val detected = SmcDetector.detectAll(prefix).filter { it.toIndex <= idx }
        val swings = mutableListOf<StructureLevelEvent>()
        val hh = mutableListOf<StructureLevelEvent>(); val hl = mutableListOf<StructureLevelEvent>()
        val lh = mutableListOf<StructureLevelEvent>(); val ll = mutableListOf<StructureLevelEvent>()
        val bos = mutableListOf<StructureLevelEvent>(); val choch = mutableListOf<StructureLevelEvent>(); val mss = mutableListOf<StructureLevelEvent>()
        val displacement = mutableListOf<StructureLevelEvent>()
        val sweeps = mutableListOf<StructureLevelEvent>()
        for (e in detected) {
            val level = BigDecimal.valueOf(e.priceLevels.lastOrNull() ?: e.zone.high)
            val bias = if (e.direction == Direction.LONG) StructureBias.BULLISH else StructureBias.BEARISH
            when (e.kind) {
                SmcKind.SWING_STRUCTURE -> {
                    val text = e.label
                    val kind = when {
                        text.contains("Higher high") -> "HH"; text.contains("Lower high") -> "LH"
                        text.contains("Higher low") -> "HL"; text.contains("Lower low") -> "LL"; else -> "SWING"
                    }
                    val ev = StructureLevelEvent(e.toIndex, e.toIndex, kind, bias, level, e.evidence.joinToString("; "))
                    swings.add(ev)
                    when (kind) { "HH" -> hh.add(ev); "HL" -> hl.add(ev); "LH" -> lh.add(ev); "LL" -> ll.add(ev) }
                }
                SmcKind.BOS -> bos.add(StructureLevelEvent(e.toIndex, e.toIndex, "BOS", bias, level, e.evidence.joinToString("; ")))
                SmcKind.CHOCH -> choch.add(StructureLevelEvent(e.toIndex, e.toIndex, "CHoCH", bias, level, e.evidence.joinToString("; ")))
                SmcKind.MSS -> mss.add(StructureLevelEvent(e.toIndex, e.toIndex, "MSS", bias, level, e.evidence.joinToString("; ")))
                SmcKind.DISPLACEMENT -> displacement.add(StructureLevelEvent(e.toIndex, e.toIndex, "DISPLACEMENT", bias, level, e.evidence.joinToString("; ")))
                SmcKind.LIQUIDITY_SWEEP -> sweeps.add(StructureLevelEvent(e.toIndex, e.toIndex, "LIQUIDITY_SWEEP", bias, level, e.evidence.joinToString("; ")))
                else -> Unit
            }
        }
        // Deterministic breakout / failed breakout / reclaim scan using only prior bars.
        val breakouts = ArrayList<StructureLevelEvent>()
        val failed = ArrayList<StructureLevelEvent>()
        val reclaims = ArrayList<StructureLevelEvent>()
        for (i in 1..idx) {
            if (i < RANGE_LOOKBACK) continue
            val prior = prefix.subList(i - RANGE_LOOKBACK, i)
            val rangeHigh = prior.maxOf { it.high }
            val rangeLow = prior.minOf { it.low }
            val bar = prefix[i]
            if (bar.close > rangeHigh) {
                breakouts.add(StructureLevelEvent(i, i, "BREAKOUT_UP", StructureBias.BULLISH, BigDecimal.valueOf(bar.close), "Close ${bar.close} broke prior $RANGE_LOOKBACK-bar high $rangeHigh."))
            } else if (bar.high > rangeHigh) {
                val ev = StructureLevelEvent(i, i, "FAILED_BREAKOUT_UP", StructureBias.BEARISH, BigDecimal.valueOf(bar.high), "High ${bar.high} exceeded prior high $rangeHigh but close ${bar.close} returned below (failed breakout hypothesis).")
                failed.add(ev)
                // Reclaim within the following SWING_FAILURE_WINDOW bars: close above the failed level, using only bars up to idx.
                val limit = minOf(idx, i + SWING_FAILURE_WINDOW)
                for (j in i + 1..limit) {
                    if (prefix[j].close > rangeHigh) {
                        reclaims.add(StructureLevelEvent(j, j, "RECLAIM_UP", StructureBias.BULLISH, BigDecimal.valueOf(prefix[j].close), "Close ${prefix[j].close} reclaimed failed breakout level $rangeHigh from bar $i."))
                        break
                    }
                }
            }
            if (bar.close < rangeLow) {
                breakouts.add(StructureLevelEvent(i, i, "BREAKOUT_DOWN", StructureBias.BEARISH, BigDecimal.valueOf(bar.close), "Close ${bar.close} broke prior $RANGE_LOOKBACK-bar low $rangeLow."))
            } else if (bar.low < rangeLow) {
                val ev = StructureLevelEvent(i, i, "FAILED_BREAKOUT_DOWN", StructureBias.BULLISH, BigDecimal.valueOf(bar.low), "Low ${bar.low} broke prior low $rangeLow but close ${bar.close} returned above (failed breakout hypothesis).")
                failed.add(ev)
                val limit = minOf(idx, i + SWING_FAILURE_WINDOW)
                for (j in i + 1..limit) {
                    if (prefix[j].close < rangeLow) {
                        reclaims.add(StructureLevelEvent(j, j, "RECLAIM_DOWN", StructureBias.BEARISH, BigDecimal.valueOf(prefix[j].close), "Close ${prefix[j].close} reclaimed failed breakout level $rangeLow from bar $i."))
                        break
                    }
                }
            }
        }
        val bias = trendFromStructure(detected)
        val markers = detected.filter { it.kind == SmcKind.BOS || it.kind == SmcKind.CHOCH || it.kind == SmcKind.MSS || it.kind == SmcKind.LIQUIDITY_SWEEP || it.kind == SmcKind.DISPLACEMENT }.map { e ->
            StructureOverlayMarker(
                index = e.toIndex, confirmedAtIndex = e.toIndex,
                price = BigDecimal.valueOf(e.priceLevels.lastOrNull() ?: e.zone.high), kind = e.kind.name,
                label = "${e.kind.name} ${if (e.direction == Direction.LONG) "bull" else "bear"} @ ${PriceFormatter.text(e.priceLevels.lastOrNull() ?: e.zone.high)}",
                direction = e.direction,
            )
        }
        val htfBias = higherTimeframeSnapshots.map { it.bias }.filter { it != StructureBias.UNKNOWN }
        val alignment = when {
            bias == StructureBias.UNKNOWN || bias == StructureBias.NEUTRAL || htfBias.isEmpty() -> "INSUFFICIENT"
            htfBias.all { it == bias } -> "ALIGNED_${bias.name}"
            htfBias.any { it == bias } -> "PARTIAL_${bias.name}"
            else -> "CONFLICTING"
        }
        val htfConfirm = when {
            higherTimeframeSnapshots.isEmpty() -> "NOT_AVAILABLE"
            htfBias.isEmpty() -> "UNKNOWN"
            htfBias.all { it == bias && bias != StructureBias.NEUTRAL } -> "CONFIRMED_${bias.name}"
            else -> "NOT_CONFIRMED"
        }
        val note = "Deterministic SMC/price-structure heuristics on closed candles up to index $idx. Confirmation is only at the event's confirmed bar index; no future data is used. Structural events are descriptive, not proof of institutional intent."
        return MarketStructureSnapshot(
            symbol = symbol, timeframeLabel = timeframeLabel, asOfIndex = idx, asOfMs = prefix.last().openTimeEpochMs, barCount = prefix.size,
            events = detected, hh = hh, hl = hl, lh = lh, ll = ll, bos = bos, choch = choch, mss = mss, swings = swings,
            displacement = displacement, liquiditySweeps = sweeps, breakouts = breakouts, failedBreakouts = failed,
            reclaims = reclaims, bias = bias, multiTimeframeAlignment = alignment, higherTimeframeConfirmation = htfConfirm,
            overlayMarkers = markers, note = note,
        )
    }

    private fun trendFromStructure(events: List<SmcEvidence>): StructureBias {
        val directional = events.filter { it.kind == SmcKind.BOS || it.kind == SmcKind.CHOCH || it.kind == SmcKind.MSS }
        directional.maxWithOrNull(compareBy<SmcEvidence> { it.toIndex }.thenBy { it.kind.ordinal })?.let { last ->
            return if (last.direction == Direction.LONG) StructureBias.BULLISH else StructureBias.BEARISH
        }
        val swings = events.filter { it.kind == SmcKind.SWING_STRUCTURE }
        val lastHigh = swings.lastOrNull { it.label.contains("high") }
        val lastLow = swings.lastOrNull { it.label.contains("low") }
        val bull = lastHigh?.label?.contains("Higher high") == true && lastLow?.label?.contains("Higher low") == true
        val bear = lastHigh?.label?.contains("Lower high") == true && lastLow?.label?.contains("Lower low") == true
        return when { bull -> StructureBias.BULLISH; bear -> StructureBias.BEARISH; swings.isNotEmpty() -> StructureBias.NEUTRAL; else -> StructureBias.UNKNOWN }
    }

    private fun emptySnapshot(symbol: String, timeframeLabel: String, idx: Int, asOfMs: Long) = MarketStructureSnapshot(
        symbol, timeframeLabel, idx, asOfMs, 0, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
        emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
        StructureBias.UNKNOWN, "INSUFFICIENT", "NOT_AVAILABLE", emptyList(), "No closed candles supplied.",
    )
}
