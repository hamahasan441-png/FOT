package com.fot.core.p23.quant.replay

import com.fot.core.p23.quant.AggressorSide
import com.fot.core.p23.quant.BigTradeEngine
import com.fot.core.p23.quant.BigTradeRequest
import com.fot.core.p23.quant.BigTradeResult
import com.fot.core.p23.quant.BookLevel
import com.fot.core.p23.quant.BookSnapshot
import com.fot.core.p23.quant.BookSyncState
import com.fot.core.p23.quant.FootprintEngine
import com.fot.core.p23.quant.FootprintResult
import com.fot.core.p23.quant.FootprintSettings
import com.fot.core.p23.quant.FootprintSettingsLibrary
import com.fot.core.p23.quant.HeatmapConfig
import com.fot.core.p23.quant.IncrementalProfileAccumulator
import com.fot.core.p23.quant.LiquidityHeatmapEngine
import com.fot.core.p23.quant.LiquidityHeatmapResult
import com.fot.core.p23.quant.ProfileConfig
import com.fot.core.p23.quant.QuantBar
import com.fot.core.p23.quant.QuantDataQuality
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.QuantProvenance
import com.fot.core.p23.quant.QuantTimeframe
import com.fot.core.p23.quant.SourceKind
import com.fot.core.p23.quant.TradeClassificationMethod
import com.fot.core.p23.quant.TradeEvent
import com.fot.core.p23.quant.VolumeProfile
import com.fot.core.p23.quant.VolumeSemantics
import java.math.BigDecimal

/*
 * V5 H03 engine sinks. The footprint, big-trade and liquidity engines are batch engines
 * (`compute(list)`), so their sinks keep a compact, append-only buffer of what the engine needs, and
 * `output()` runs the unchanged engine over it; a snapshot is the buffer length plus a little
 * state, and restore truncates. The profile sink is incremental (`IncrementalProfileAccumulator`)
 * and snapshots a bounded deep copy. Batch processing goes through the same conversions
 * (`ReplayConversions`), which is what the parity tests compare against. No engine maths changed.
 */

data class ReplayEngineConfig(
    val tickSize: BigDecimal,
    val timeframe: QuantTimeframe = QuantTimeframe.M1,
    val marketType: QuantMarketType = QuantMarketType.FOREX,
    val profile: ProfileConfig = ProfileConfig(),
    /** Initial buffer capacity (events); buffers grow as needed. */
    val expectedEvents: Int = 1024,
)

/** Shared event → engine-input conversions used by both the sinks and batch processing. */
object ReplayConversions {
    fun provenance(identity: ReplayIdentity, quotesOnly: Boolean = false): QuantProvenance = QuantProvenance(
        providerId = identity.providerId, venue = identity.venue, feedId = "catalog-replay:${identity.datasetId}",
        sourceKind = when {
            identity.isSynthetic -> SourceKind.SYNTHETIC_FIXTURE
            quotesOnly -> SourceKind.BROKER_TICK_STREAM
            else -> SourceKind.EXCHANGE_TRADE_STREAM
        },
        isSynthetic = identity.isSynthetic,
        volumeSemantics = when {
            identity.isSynthetic -> VolumeSemantics.SYNTHETIC_VOLUME
            quotesOnly -> VolumeSemantics.BROKER_TICK_VOLUME
            else -> VolumeSemantics.REAL_TRADE_VOLUME
        },
        capturedAtMs = 0L,
        quality = if (identity.isSynthetic) QuantDataQuality.DEGRADED else QuantDataQuality.GOOD,
        licenseLabel = identity.licenceLabel,
        notes = buildList {
            add("Historical replay of ${identity.datasetId}.")
            identity.sourceRevision?.let { add("Source revision: $it.") }
        },
    )

    /** Tick rule: up-tick BUY, down-tick SELL, zero-tick keeps the previous side; the first trade is UNKNOWN. */
    class TickRule(var lastPrice: Double = Double.NaN, var lastSide: AggressorSide = AggressorSide.UNKNOWN) {
        fun classify(price: Double): AggressorSide {
            val side = when {
                lastPrice.isNaN() -> AggressorSide.UNKNOWN
                price > lastPrice -> AggressorSide.BUY
                price < lastPrice -> AggressorSide.SELL
                else -> lastSide
            }
            lastPrice = price
            lastSide = side
            return side
        }
    }

    fun tradeEvent(identity: ReplayIdentity, provenance: QuantProvenance, sequence: Long, ts: Long, price: Double, size: Double, providedSide: AggressorSide?, inferred: AggressorSide): TradeEvent {
        val provided = providedSide == AggressorSide.BUY || providedSide == AggressorSide.SELL
        val side = if (provided) providedSide!! else inferred
        return TradeEvent(
            tradeId = "r$sequence", sequence = null, timestampMs = ts, price = BigDecimal.valueOf(price), quantity = BigDecimal.valueOf(size),
            instrument = identity.instrument, venue = identity.venue, providerId = identity.providerId, aggressorSide = side,
            classificationMethod = when {
                provided -> TradeClassificationMethod.PROVIDER_AGGRESSOR_FLAG
                side == AggressorSide.UNKNOWN -> TradeClassificationMethod.UNKNOWN
                else -> TradeClassificationMethod.ESTIMATED_UP_TICK
            },
            estimatedSide = !provided, provenance = provenance,
        )
    }

    /** Batch path: every usable trade (size > 0) of [events], with tick-rule sides where the dataset has none. */
    fun tradeEvents(identity: ReplayIdentity, events: List<ReplayEvent>): List<TradeEvent> {
        val prov = provenance(identity)
        val rule = TickRule()
        val out = ArrayList<TradeEvent>()
        for (e in events) {
            if (e !is ReplayTrade) continue
            val inferred = rule.classify(e.price)
            val size = e.size ?: continue
            if (size <= 0.0) continue
            out += tradeEvent(identity, prov, e.sequence, e.timestampMs, e.price, size, e.side, inferred)
        }
        return out
    }

    fun tradeBar(identity: ReplayIdentity, provenance: QuantProvenance, ts: Long, price: Double, size: Double): QuantBar {
        val p = BigDecimal.valueOf(price)
        return QuantBar(ts, ts, p, p, p, p, BigDecimal.valueOf(size), identity.instrument, provenance)
    }

    fun book(identity: ReplayIdentity, provenance: QuantProvenance, e: ReplayBook): BookSnapshot = BookSnapshot(
        symbol = identity.instrument, venue = identity.venue, providerId = identity.providerId, timestampMs = e.timestampMs,
        bids = e.bids.map { BookLevel(BigDecimal.valueOf(it.first), BigDecimal.valueOf(it.second)) },
        asks = e.asks.map { BookLevel(BigDecimal.valueOf(it.first), BigDecimal.valueOf(it.second)) },
        sequence = e.bookSequence, syncState = BookSyncState.SYNCHRONIZED, isCompleteSnapshot = true, provenance = provenance,
    )

    /** Quote-only footprint input: mid-price bars per timeframe, volume = number of quote updates. */
    fun quoteBars(identity: ReplayIdentity, events: List<ReplayEvent>, timeframe: QuantTimeframe): List<QuantBar> {
        val agg = QuoteBarAggregator(identity, timeframe, 16)
        events.forEach { if (it is ReplayQuote) agg.add(it) }
        return agg.bars()
    }
}

/** Growable primitive columns for trades (bounded memory for million-event replays). */
private class TradeColumns(capacity: Int) {
    var size = 0
        private set
    private var seq = LongArray(capacity)
    private var ts = LongArray(capacity)
    private var price = DoubleArray(capacity)
    private var qty = DoubleArray(capacity)
    private var provided = ByteArray(capacity)
    private var inferred = ByteArray(capacity)

    fun add(s: Long, t: Long, p: Double, q: Double, prov: AggressorSide?, inf: AggressorSide) {
        if (size == ts.size) grow()
        seq[size] = s; ts[size] = t; price[size] = p; qty[size] = q
        provided[size] = code(prov); inferred[size] = code(inf)
        size++
    }

    /**
     * Moves the end to [n], backward or forward. Valid forward only up to a length this buffer once
     * reached: entries are never mutated, and the same index always receives the same trade.
     */
    fun truncate(n: Int) { require(n <= ts.size) { "restore beyond buffer capacity" }; size = n }

    fun toTradeEvents(identity: ReplayIdentity, provenance: QuantProvenance): List<TradeEvent> = List(size) { i ->
        ReplayConversions.tradeEvent(identity, provenance, seq[i], ts[i], price[i], qty[i], side(provided[i]), side(inferred[i]) ?: AggressorSide.UNKNOWN)
    }

    private fun grow() {
        val cap = maxOf(16, ts.size * 2)
        seq = seq.copyOf(cap); ts = ts.copyOf(cap); price = price.copyOf(cap); qty = qty.copyOf(cap)
        provided = provided.copyOf(cap); inferred = inferred.copyOf(cap)
    }

    private fun code(s: AggressorSide?): Byte = when (s) { AggressorSide.BUY -> 1; AggressorSide.SELL -> 2; AggressorSide.UNKNOWN -> 3; null -> 0 }
    private fun side(b: Byte): AggressorSide? = when (b.toInt()) { 1 -> AggressorSide.BUY; 2 -> AggressorSide.SELL; 3 -> AggressorSide.UNKNOWN; else -> null }
}

private data class TradeBufferSnapshot(val size: Int, val lastPrice: Double, val lastSide: AggressorSide) : SinkSnapshot

/** Base for sinks that buffer trades (size > 0) with provided and tick-rule sides. */
abstract class TradeBufferSink<T>(protected val identity: ReplayIdentity, expected: Int) : EngineSink<T> {
    private val columns = TradeColumns(expected.coerceAtLeast(16))
    private val rule = ReplayConversions.TickRule()
    protected val provenance: QuantProvenance = ReplayConversions.provenance(identity)
    var zeroOrMissingSizeTrades: Int = 0
        private set

    override fun accept(event: ReplayEvent) {
        if (event !is ReplayTrade) return
        val inferred = rule.classify(event.price)
        val size = event.size
        if (size == null || size <= 0.0) { zeroOrMissingSizeTrades++; return }
        columns.add(event.sequence, event.timestampMs, event.price, size, event.side, inferred)
    }

    override fun snapshot(): SinkSnapshot = TradeBufferSnapshot(columns.size, rule.lastPrice, rule.lastSide)

    override fun restore(snapshot: SinkSnapshot) {
        val s = snapshot as TradeBufferSnapshot
        columns.truncate(s.size)
        rule.lastPrice = s.lastPrice
        rule.lastSide = s.lastSide
    }

    val bufferedTrades: Int get() = columns.size

    protected fun trades(): List<TradeEvent> = columns.toTradeEvents(identity, provenance)
}

/**
 * Quote → mid-price bar aggregation. Completed bars are append-only and never mutated once written,
 * and the open bar lives apart from them, so a checkpoint (completed count plus a copy of the open
 * bar) can be restored backward or forward: re-applying the same events rewrites identical values.
 */
class QuoteBarAggregator(private val identity: ReplayIdentity, private val timeframe: QuantTimeframe, capacity: Int) {
    private val provenance = ReplayConversions.provenance(identity, quotesOnly = true)
    private val barMs = timeframe.minutes * 60_000L
    private var open = DoubleArray(capacity); private var high = DoubleArray(capacity); private var low = DoubleArray(capacity)
    private var close = DoubleArray(capacity); private var count = LongArray(capacity); private var start = LongArray(capacity)
    /** Completed bars. */
    var completed = 0
        private set
    private var cur: DoubleArray? = null // open, high, low, close, count, start

    /** Quotes for a bar that had already closed when they arrived. A closed bar is never rewritten. */
    var lateQuotes = 0
        private set

    fun add(q: ReplayQuote) {
        val mid = (q.bid + q.ask) / 2.0
        val bucket = Math.floorDiv(q.timestampMs, barMs) * barMs
        val c = cur
        if (c != null && bucket < c[5].toLong()) { lateQuotes++; return }
        if (c != null && c[5].toLong() == bucket) {
            if (mid > c[1]) c[1] = mid
            if (mid < c[2]) c[2] = mid
            c[3] = mid; c[4] += 1.0
            return
        }
        if (c != null) {
            if (completed == start.size) grow()
            open[completed] = c[0]; high[completed] = c[1]; low[completed] = c[2]; close[completed] = c[3]; count[completed] = c[4].toLong(); start[completed] = c[5].toLong()
            completed++
        }
        cur = doubleArrayOf(mid, mid, mid, mid, 1.0, bucket.toDouble())
    }

    fun snapshot(): QuoteAggSnapshot = QuoteAggSnapshot(completed, cur?.copyOf(), lateQuotes)

    fun restore(s: QuoteAggSnapshot) {
        completed = s.size
        cur = s.lastBar?.copyOf()
        lateQuotes = s.lateQuotes
    }

    fun bars(): List<QuantBar> {
        val out = ArrayList<QuantBar>(completed + 1)
        for (i in 0 until completed) out += bar(open[i], high[i], low[i], close[i], count[i], start[i])
        cur?.let { c -> out += bar(c[0], c[1], c[2], c[3], c[4].toLong(), c[5].toLong()) }
        return out
    }

    private fun bar(o: Double, h: Double, l: Double, c: Double, n: Long, st: Long) = QuantBar(st, st + barMs - 1, BigDecimal.valueOf(o), BigDecimal.valueOf(h), BigDecimal.valueOf(l), BigDecimal.valueOf(c),
        BigDecimal.valueOf(n), identity.instrument, provenance)

    private fun grow() {
        val cap = maxOf(16, start.size * 2)
        open = open.copyOf(cap); high = high.copyOf(cap); low = low.copyOf(cap); close = close.copyOf(cap); count = count.copyOf(cap); start = start.copyOf(cap)
    }
}

/** [size] = completed bars; [lastBar] = the open bar (open, high, low, close, count, start). */
data class QuoteAggSnapshot(val size: Int, val lastBar: DoubleArray?, val lateQuotes: Int = 0) : SinkSnapshot

private data class FootprintSinkSnapshot(val trades: SinkSnapshot, val quotes: QuoteAggSnapshot) : SinkSnapshot

/** Footprint: trades (GENUINE or tick-rule INFERRED) or, with quotes only, the labelled OHLCV approximation. */
class FootprintSink(identity: ReplayIdentity, capabilities: ReplayCapabilities, private val config: ReplayEngineConfig) : TradeBufferSink<FootprintResult>(identity, config.expectedEvents) {
    override val engine: ReplayEngine = ReplayEngine.FOOTPRINT
    private val decision = CapabilityGate.decide(engine, capabilities)
    private val quotes = QuoteBarAggregator(identity, config.timeframe, 64)
    val settings: FootprintSettings = FootprintSettingsLibrary.forMarket(config.marketType, config.tickSize, identity.venue)
        .let { if (decision.quality == ReplayLayerQuality.APPROXIMATED) it.copy(allowOhlcvApproximation = true) else it }

    override fun accept(event: ReplayEvent) {
        when (decision.quality) {
            ReplayLayerQuality.GENUINE, ReplayLayerQuality.INFERRED -> super.accept(event)
            ReplayLayerQuality.APPROXIMATED -> if (event is ReplayQuote) quotes.add(event)
            ReplayLayerQuality.UNAVAILABLE -> Unit
        }
    }

    override fun snapshot(): SinkSnapshot = FootprintSinkSnapshot(super.snapshot(), quotes.snapshot())

    override fun restore(snapshot: SinkSnapshot) {
        val s = snapshot as FootprintSinkSnapshot
        super.restore(s.trades)
        quotes.restore(s.quotes)
    }

    override fun output(): FootprintResult = when (decision.quality) {
        ReplayLayerQuality.APPROXIMATED -> FootprintEngine.approximateFromOhlcv(quotes.bars(), settings)
        else -> FootprintEngine.compute(trades(), settings, config.timeframe)
    }

    companion object {
        /** The batch path the replay must equal. */
        fun batch(identity: ReplayIdentity, capabilities: ReplayCapabilities, config: ReplayEngineConfig, events: List<ReplayEvent>): FootprintResult {
            val sink = FootprintSink(identity, capabilities, config)
            return if (CapabilityGate.decide(ReplayEngine.FOOTPRINT, capabilities).quality == ReplayLayerQuality.APPROXIMATED) {
                FootprintEngine.approximateFromOhlcv(ReplayConversions.quoteBars(identity, events, config.timeframe), sink.settings)
            } else FootprintEngine.compute(ReplayConversions.tradeEvents(identity, events), sink.settings, config.timeframe)
        }
    }
}

/** Big trades over trade sizes. */
class BigTradeSink(identity: ReplayIdentity, private val config: ReplayEngineConfig) : TradeBufferSink<BigTradeResult>(identity, config.expectedEvents) {
    override val engine: ReplayEngine = ReplayEngine.BIG_TRADE
    override fun output(): BigTradeResult = BigTradeEngine.compute(request(identity, config, trades()))

    companion object {
        fun request(identity: ReplayIdentity, config: ReplayEngineConfig, trades: List<TradeEvent>) =
            BigTradeRequest(symbol = identity.instrument, venue = identity.venue, marketType = config.marketType, session = "REPLAY", timeframe = config.timeframe, trades = trades)

        fun batch(identity: ReplayIdentity, config: ReplayEngineConfig, events: List<ReplayEvent>): BigTradeResult =
            BigTradeEngine.compute(request(identity, config, ReplayConversions.tradeEvents(identity, events)))
    }
}

private data class ProfileSinkSnapshot(val acc: IncrementalProfileAccumulator) : SinkSnapshot

/** Volume profile at trade prices, incremental (one single-price bar per trade of size > 0). */
class ProfileSink(private val identity: ReplayIdentity, private val config: ReplayEngineConfig) : EngineSink<VolumeProfile> {
    override val engine: ReplayEngine = ReplayEngine.PROFILE
    private val provenance = ReplayConversions.provenance(identity)
    private var acc = IncrementalProfileAccumulator(config.profile, config.tickSize)

    override fun accept(event: ReplayEvent) {
        if (event !is ReplayTrade) return
        val size = event.size ?: return
        if (size <= 0.0) return
        acc.addBar(ReplayConversions.tradeBar(identity, provenance, event.timestampMs, event.price, size))
    }

    override fun snapshot(): SinkSnapshot = ProfileSinkSnapshot(acc.copy())
    override fun restore(snapshot: SinkSnapshot) { acc = (snapshot as ProfileSinkSnapshot).acc.copy() }
    override fun output(): VolumeProfile = label(acc.snapshot())

    companion object {
        private const val NOTE = "Volume at trade prices from historical trade events (each trade is a single-price bar)."

        fun label(p: VolumeProfile): VolumeProfile = p.copy(approximation = false, approximationNote = NOTE, buckets = p.buckets.map { it.copy(approximation = false) })

        fun batch(identity: ReplayIdentity, config: ReplayEngineConfig, events: List<ReplayEvent>): VolumeProfile {
            val prov = ReplayConversions.provenance(identity)
            val acc = IncrementalProfileAccumulator(config.profile, config.tickSize)
            events.forEach { e -> if (e is ReplayTrade && (e.size ?: 0.0) > 0.0) acc.addBar(ReplayConversions.tradeBar(identity, prov, e.timestampMs, e.price, e.size!!)) }
            return label(acc.snapshot())
        }
    }
}

private data class LiquiditySinkSnapshot(val size: Int, val lastBookSequence: Long?, val resets: Int) : SinkSnapshot

/** Liquidity heat over captured book snapshots. Book sequence going backwards counts as a reset. */
class LiquiditySink(private val identity: ReplayIdentity, private val config: ReplayEngineConfig) : EngineSink<LiquidityHeatmapResult> {
    override val engine: ReplayEngine = ReplayEngine.LIQUIDITY_HEAT
    private val provenance = ReplayConversions.provenance(identity)
    // Append-only: restore moves [count]; re-applying the same events rewrites identical entries.
    private val books = ArrayList<ReplayBook>()
    private var count = 0
    private var lastBookSequence: Long? = null
    var sequenceResets: Int = 0
        private set

    override fun accept(event: ReplayEvent) {
        if (event !is ReplayBook) return
        val s = event.bookSequence
        if (s != null && lastBookSequence != null && s <= lastBookSequence!!) sequenceResets++
        if (s != null) lastBookSequence = s
        if (count < books.size) books[count] = event else books += event
        count++
    }

    override fun snapshot(): SinkSnapshot = LiquiditySinkSnapshot(count, lastBookSequence, sequenceResets)

    override fun restore(snapshot: SinkSnapshot) {
        val s = snapshot as LiquiditySinkSnapshot
        count = s.size
        lastBookSequence = s.lastBookSequence
        sequenceResets = s.resets
    }

    override fun output(): LiquidityHeatmapResult = build(identity, config, books.subList(0, count), provenance, sequenceResets)

    companion object {
        private fun build(identity: ReplayIdentity, config: ReplayEngineConfig, books: List<ReplayBook>, provenance: QuantProvenance, resets: Int): LiquidityHeatmapResult {
            val r = LiquidityHeatmapEngine.build(books.map { ReplayConversions.book(identity, provenance, it) }, config = HeatmapConfig(tickSize = config.tickSize))
            return if (resets == 0) r else r.copy(warnings = r.warnings + "$resets book sequence reset(s) in the replayed data; each snapshot is complete, so no level is carried across a reset.")
        }

        fun batch(identity: ReplayIdentity, config: ReplayEngineConfig, events: List<ReplayEvent>): LiquidityHeatmapResult {
            val sink = LiquiditySink(identity, config)
            events.forEach(sink::accept)
            return build(identity, config, events.filterIsInstance<ReplayBook>(), ReplayConversions.provenance(identity), sink.sequenceResets)
        }
    }
}
