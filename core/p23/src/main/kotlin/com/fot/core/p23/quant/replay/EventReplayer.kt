package com.fot.core.p23.quant.replay

import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.marketdata.catalog.RecordTable
import com.fot.core.p23.quant.AggressorSide

/*
 * V5 H03: event-by-event historical replay of imported tick, trade and quote datasets into the
 * order-flow engines. One ordered event stream feeds registered [EngineSink]s. Each engine is
 * gated by what the data can support (see `CapabilityGate`), and every output carries that
 * decision. Replay advances only when the caller asks (play + advance, step, seek): nothing runs in
 * the background, so pausing freezes every output.
 */

/**
 * One historical event. Ordering: timestamp, then [sequence], then [eventId]. [availableAtMs] is the
 * earliest time the event could be known to a decision (Phase 04); null when the source gives none.
 */
sealed interface ReplayEvent {
    val timestampMs: Long
    val sequence: Long
    val eventId: String
    val availableAtMs: Long? get() = null
}

/** A trade print. [side] is null when the dataset has no aggressor side; [size] may be 0 (skipped by sinks). */
data class ReplayTrade(
    override val timestampMs: Long,
    override val sequence: Long,
    override val eventId: String,
    val price: Double,
    val size: Double?,
    val side: AggressorSide?,
    override val availableAtMs: Long? = null,
) : ReplayEvent

data class ReplayQuote(
    override val timestampMs: Long,
    override val sequence: Long,
    override val eventId: String,
    val bid: Double,
    val ask: Double,
    override val availableAtMs: Long? = null,
) : ReplayEvent

/** A complete order-book snapshot (price, size) per side. [bookSequence] going backwards is a sequence reset. */
data class ReplayBook(
    override val timestampMs: Long,
    override val sequence: Long,
    override val eventId: String,
    val bids: List<Pair<Double, Double>>,
    val asks: List<Pair<Double, Double>>,
    val bookSequence: Long? = null,
    override val availableAtMs: Long? = null,
) : ReplayEvent

/** What the stream actually contains; the gate decides engine quality from this alone. */
data class ReplayCapabilities(
    val hasTrades: Boolean,
    val tradesHaveSide: Boolean,
    val tradesHaveSize: Boolean,
    val hasQuotes: Boolean,
    val hasBookDepth: Boolean,
    /** Volume for a profile: bar volume or trade sizes. */
    val hasVolume: Boolean,
)

/** Identity carried into engine outputs. The last two fields were added in Phase 04 with defaults. */
data class ReplayIdentity(
    val instrument: String,
    val venue: String,
    val providerId: String,
    val datasetId: String,
    val isSynthetic: Boolean,
    val licenceLabel: String,
    val instrumentType: InstrumentType = InstrumentType.UNKNOWN,
    val sourceRevision: String? = null,
)

/** Random-access, ordered event source. Implementations must be immutable. */
interface ReplayEventSource {
    val size: Int
    val identity: ReplayIdentity
    val capabilities: ReplayCapabilities
    /** Replay-clock time of the event: its event time, or its delivery time for [AvailabilityOrderedSource]. Never decreases. */
    fun timestampMs(index: Int): Long
    operator fun get(index: Int): ReplayEvent
}

/** In-memory events, sorted by (timestamp, sequence, eventId) at construction. */
class ListEventSource(events: List<ReplayEvent>, override val identity: ReplayIdentity, capabilities: ReplayCapabilities? = null) : ReplayEventSource {
    private val sorted = events.sortedWith(ORDER)
    override val size: Int get() = sorted.size
    override val capabilities: ReplayCapabilities = capabilities ?: capabilitiesOf(sorted)
    override fun timestampMs(index: Int): Long = sorted[index].timestampMs
    override fun get(index: Int): ReplayEvent = sorted[index]

    companion object {
        val ORDER: Comparator<ReplayEvent> = compareBy<ReplayEvent>({ it.timestampMs }, { it.sequence }, { it.eventId })

        fun capabilitiesOf(events: List<ReplayEvent>): ReplayCapabilities {
            val trades = events.filterIsInstance<ReplayTrade>()
            return ReplayCapabilities(
                hasTrades = trades.isNotEmpty(),
                tradesHaveSide = trades.isNotEmpty() && trades.all { it.side == AggressorSide.BUY || it.side == AggressorSide.SELL },
                tradesHaveSize = trades.isNotEmpty() && trades.all { it.size != null },
                hasQuotes = events.any { it is ReplayQuote },
                hasBookDepth = events.any { it is ReplayBook },
                hasVolume = trades.isNotEmpty() && trades.all { it.size != null },
            )
        }
    }
}

/**
 * An event-level catalog dataset (H01) as a replay source, over the columnar [RecordTable].
 * The file order is the sequence (H01 rejects out-of-order rows at import); `eventId = datasetId#row`.
 * A row with price is a trade; a row with bid and ask is a quote. Catalog datasets carry no book depth.
 */
class CatalogEventSource private constructor(private val table: RecordTable, override val identity: ReplayIdentity, override val capabilities: ReplayCapabilities) : ReplayEventSource {
    override val size: Int get() = table.size
    override fun timestampMs(index: Int): Long = table.timestamp(index)

    override fun get(index: Int): ReplayEvent {
        val ts = table.timestamp(index)
        val id = "${identity.datasetId}#$index"
        val price = table.value(index, RecordTable.PRICE)
        if (price != null) {
            val side = when (table.sideAt(index)) { "BUY" -> AggressorSide.BUY; "SELL" -> AggressorSide.SELL; "UNKNOWN" -> AggressorSide.UNKNOWN; else -> null }
            return ReplayTrade(ts, index.toLong(), id, price, table.value(index, RecordTable.SIZE), side, availableAtMs = table.availableAt(index))
        }
        val bid = table.value(index, RecordTable.BID)
        val ask = table.value(index, RecordTable.ASK)
        if (bid != null && ask != null) return ReplayQuote(ts, index.toLong(), id, bid, ask, availableAtMs = table.availableAt(index))
        throw CorruptEventException(index, "Row $index is neither a trade (price) nor a quote (bid and ask).")
    }

    companion object {
        const val NOT_EVENT_LEVEL = "NOT_EVENT_LEVEL"

        /** Null with a reason when the dataset is bar-level; event replay needs tick, trade or quote rows. */
        fun of(manifest: DatasetManifest, table: RecordTable): Result<CatalogEventSource> {
            if (manifest.resolution.timeframe != null) return Result.failure(IllegalArgumentException("$NOT_EVENT_LEVEL: dataset ${manifest.datasetId} holds ${manifest.resolution.label} bars, not events."))
            var trades = 0; var sided = 0; var sized = 0; var quotes = 0
            for (i in 0 until table.size) {
                if (table.value(i, RecordTable.PRICE) != null) {
                    trades++
                    if (table.sideAt(i).let { it == "BUY" || it == "SELL" }) sided++
                    if (table.value(i, RecordTable.SIZE) != null) sized++
                } else if (table.value(i, RecordTable.BID) != null && table.value(i, RecordTable.ASK) != null) quotes++
            }
            val caps = ReplayCapabilities(
                hasTrades = trades > 0,
                tradesHaveSide = trades > 0 && sided == trades,
                tradesHaveSize = trades > 0 && sized == trades,
                hasQuotes = quotes > 0,
                hasBookDepth = false,
                hasVolume = manifest.capabilities.hasVolume || (trades > 0 && sized == trades),
            )
            val identity = ReplayIdentity(
                manifest.instrument, manifest.venue, manifest.sourceManifest?.provider ?: manifest.source, manifest.datasetId, manifest.isSynthetic, manifest.licence.label,
                instrumentType = manifest.instrumentType, sourceRevision = manifest.sourceRevision,
            )
            return Result.success(CatalogEventSource(table, identity, caps))
        }
    }
}

/**
 * What a point-in-time replay does with an event whose source states no availability time. Unknown
 * is never the same as known: the caller must choose the assumption, and the replay counts it.
 */
enum class UnknownAvailability {
    /** The event is withheld. The strict default: nothing with an unproven availability reaches an engine. */
    EXCLUDE,
    /** The event is treated as known at its event time. An explicit, counted assumption. */
    ASSUME_EVENT_TIME,
}

/** How availability shaped a point-in-time replay, for the events consumed so far. */
data class ReplayAvailabilityReport(
    val applied: Int = 0,
    /** Available only after the as-of time. */
    val withheldNotYetAvailable: Int = 0,
    /** No availability time in the source, withheld under [UnknownAvailability.EXCLUDE]. */
    val withheldUnknown: Int = 0,
    /** No availability time in the source, applied under [UnknownAvailability.ASSUME_EVENT_TIME]. */
    val assumedEventTime: Int = 0,
) {
    val withheld: Int get() = withheldNotYetAvailable + withheldUnknown
}

/**
 * [base] in the order a live consumer would have received it: by availability time, then by the
 * base order. The replay clock is then the knowledge clock, so play, step and seek can never show
 * an event before it was available. Events with unknown availability follow [unknownAvailability];
 * excluded ones are not part of this source and are counted in [excludedUnknown].
 */
class AvailabilityOrderedSource(
    private val base: ReplayEventSource,
    val unknownAvailability: UnknownAvailability = UnknownAvailability.EXCLUDE,
) : ReplayEventSource {
    private val order: IntArray
    private val deliveredAt: LongArray
    /** Events left out because their availability is unknown. */
    val excludedUnknown: Int
    /** Events delivered at their event time by assumption. */
    val assumedEventTime: Int

    init {
        val index = IntArray(base.size)
        val time = LongArray(base.size)
        var n = 0
        var excluded = 0
        var assumed = 0
        var sorted = true
        for (i in 0 until base.size) {
            val ts = base.timestampMs(i)
            val available = base[i].availableAtMs
            if (available == null && unknownAvailability == UnknownAvailability.EXCLUDE) { excluded++; continue }
            if (available == null) assumed++
            if (available != null && available < ts) throw CorruptEventException(i, "Event $i has an availability time ($available ms) before its event time ($ts ms).")
            index[n] = i
            time[n] = available ?: ts
            if (n > 0 && time[n] < time[n - 1]) sorted = false
            n++
        }
        excludedUnknown = excluded
        assumedEventTime = assumed
        if (sorted) {
            order = index.copyOf(n)
            deliveredAt = time.copyOf(n)
        } else {
            // Stable by construction: equal delivery times keep the base order.
            val rank = (0 until n).sortedWith(compareBy({ time[it] }, { it }))
            order = IntArray(n) { index[rank[it]] }
            deliveredAt = LongArray(n) { time[rank[it]] }
        }
    }

    override val size: Int get() = order.size
    override val identity: ReplayIdentity get() = base.identity
    override val capabilities: ReplayCapabilities get() = base.capabilities
    override fun timestampMs(index: Int): Long = deliveredAt[index]
    override fun get(index: Int): ReplayEvent = base[order[index]]
}

class CorruptEventException(val position: Int, message: String) : RuntimeException(message)

/** Why replay stopped on its own. */
sealed interface ReplayError {
    val position: Int
    val message: String

    data class OutOfOrder(override val position: Int, val previousMs: Long, val timestampMs: Long) : ReplayError {
        override val message: String get() = "Event $position at $timestampMs ms is earlier than the previous event ($previousMs ms)."
    }

    data class Corrupt(override val position: Int, override val message: String) : ReplayError
}

enum class ReplayState { READY, PLAYING, PAUSED, ENDED, ERROR }

/** A layer's quality as the data supports it. Flows to C02's layer legend. */
enum class ReplayLayerQuality { GENUINE, INFERRED, APPROXIMATED, UNAVAILABLE }

/** One gating result, attached to every output of that engine. */
data class CapabilityDecision(val engine: ReplayEngine, val quality: ReplayLayerQuality, val reason: String)

enum class ReplayEngine { FOOTPRINT, BIG_TRADE, PROFILE, LIQUIDITY_HEAT }

/**
 * The capability gate (prompt §6.2). Global invariant 3: a footprint is GENUINE only when every
 * trade carries an aggressor side.
 */
object CapabilityGate {
    fun decide(engine: ReplayEngine, c: ReplayCapabilities): CapabilityDecision = when (engine) {
        ReplayEngine.FOOTPRINT -> when {
            c.hasTrades && c.tradesHaveSize && c.tradesHaveSide -> CapabilityDecision(engine, ReplayLayerQuality.GENUINE, "Trades with provider aggressor side.")
            c.hasTrades && c.tradesHaveSize -> CapabilityDecision(engine, ReplayLayerQuality.INFERRED, "Trades without aggressor side: side inferred by the tick rule.")
            c.hasQuotes -> CapabilityDecision(engine, ReplayLayerQuality.APPROXIMATED, "Quotes only: mid-price bars with quote-count activity; no bid/ask volume, delta or imbalance.")
            c.hasTrades -> CapabilityDecision(engine, ReplayLayerQuality.UNAVAILABLE, "Trades without sizes and no quotes in this dataset.")
            else -> CapabilityDecision(engine, ReplayLayerQuality.UNAVAILABLE, "No trades or quotes in this dataset.")
        }
        ReplayEngine.BIG_TRADE -> when {
            c.hasTrades && c.tradesHaveSize && c.tradesHaveSide -> CapabilityDecision(engine, ReplayLayerQuality.GENUINE, "Trade sizes with provider aggressor side.")
            c.hasTrades && c.tradesHaveSize -> CapabilityDecision(engine, ReplayLayerQuality.INFERRED, "Trade sizes; side inferred by the tick rule.")
            else -> CapabilityDecision(engine, ReplayLayerQuality.UNAVAILABLE, "No trade sizes in this dataset.")
        }
        ReplayEngine.PROFILE -> when {
            c.hasTrades && c.tradesHaveSize -> CapabilityDecision(engine, ReplayLayerQuality.GENUINE, "Volume at each trade price.")
            else -> CapabilityDecision(engine, ReplayLayerQuality.UNAVAILABLE, "No volume in this dataset.")
        }
        ReplayEngine.LIQUIDITY_HEAT -> when {
            c.hasBookDepth -> CapabilityDecision(engine, ReplayLayerQuality.GENUINE, "Captured order-book snapshots.")
            else -> CapabilityDecision(engine, ReplayLayerQuality.UNAVAILABLE, "No order-book depth in this dataset.")
        }
    }
}

/** A sink's state at one replay position. In memory only; never persisted. */
interface SinkSnapshot

/**
 * One engine fed by the replay. [accept] sees every event in order (a sink ignores kinds it does
 * not use). [snapshot] and [restore] support checkpoints; a restored sink must behave exactly as if
 * it had accepted the same prefix.
 */
interface EngineSink<out T> {
    val engine: ReplayEngine
    fun accept(event: ReplayEvent)
    fun snapshot(): SinkSnapshot
    fun restore(snapshot: SinkSnapshot)
    /** The engine output for the events accepted so far. */
    fun output(): T
}

/** A sink's output with the gate decision (or the failure that disabled it). */
data class GatedOutput<T>(val decision: CapabilityDecision, val value: T?)

/**
 * The replayer. Checkpoints are taken every [checkpointEvery] applied events while moving forward;
 * when more than [maxCheckpoints] exist, every second one is dropped and the interval doubles, so
 * memory stays bounded and coverage stays even. Seek restores the nearest checkpoint at or before
 * the target and applies forward, so it never replays from the start once a checkpoint covers it.
 *
 * Phase 04: when [asOfMs] is set, the replay is a point-in-time view: an event is applied only when
 * its `availableAtMs` is at or before [asOfMs]. An event that became available later is withheld and
 * the replay goes on, because a later event can have been available earlier. An event whose source
 * states no availability follows [unknownAvailability]; the strict default withholds it. The replay
 * stops at the first event dated after [asOfMs], since nothing from there on can be available.
 * [availability] reports what was applied, withheld and assumed.
 *
 * With `asOfMs = null` events apply at their event time. That is a review of what happened, not of
 * what was known; use [pointInTime] when the replay clock must be the knowledge clock.
 */
class EventReplayer(
    val source: ReplayEventSource,
    sinks: List<EngineSink<*>>,
    checkpointEvery: Int = 10_000,
    private val maxCheckpoints: Int = 256,
    val asOfMs: Long? = null,
    val unknownAvailability: UnknownAvailability = UnknownAvailability.EXCLUDE,
) {
    private class Checkpoint(val position: Int, val lastTs: Long, val snapshots: List<SinkSnapshot?>, val availability: ReplayAvailabilityReport)

    private val sinks: List<EngineSink<*>> = sinks.toList()
    private val gated: List<CapabilityDecision> = this.sinks.map { CapabilityGate.decide(it.engine, source.capabilities) }
    private val failures = arrayOfNulls<CapabilityDecision>(this.sinks.size)
    private var interval = checkpointEvery.coerceAtLeast(1)
    private val checkpoints = ArrayList<Checkpoint>()
    private var lastTs = Long.MIN_VALUE

    private var appliedCount = 0
    private var notYetAvailable = 0
    private var unknownWithheld = 0
    private var assumedKnown = 0

    /** Number of events consumed (applied, or withheld by the as-of view); the next event is `source[position]`. */
    var position: Int = 0
        private set
    /** Applied, withheld and assumed events among the first [position] events. */
    val availability: ReplayAvailabilityReport get() = ReplayAvailabilityReport(appliedCount, notYetAvailable, unknownWithheld, assumedKnown)
    var state: ReplayState = if (source.size == 0) ReplayState.ENDED else ReplayState.READY
        private set
    var error: ReplayError? = null
        private set
    var speed: Double = 1.0
        private set
    /** Replay clock: the time of the last applied event, or the clock reached by [advance]. */
    var clockMs: Long = if (source.size == 0) 0L else source.timestampMs(0) - 1
        private set

    init {
        require(maxCheckpoints >= 2) { "maxCheckpoints must be >= 2" }
        checkpoints += Checkpoint(0, Long.MIN_VALUE, snapshotAll(), ReplayAvailabilityReport())
    }

    val checkpointCount: Int get() = checkpoints.size
    val checkpointInterval: Int get() = interval

    /** Gate decision per sink, replaced by a failure decision when that sink threw. */
    fun decisions(): List<CapabilityDecision> = sinks.indices.map { failures[it] ?: gated[it] }

    /** Output of the sink for [engine], with its decision; null value when gated UNAVAILABLE or failed. */
    fun <T> output(sink: EngineSink<T>): GatedOutput<T> {
        val i = sinks.indexOf(sink)
        require(i >= 0) { "sink is not registered" }
        val decision = failures[i] ?: gated[i]
        if (decision.quality == ReplayLayerQuality.UNAVAILABLE) return GatedOutput(decision, null)
        return try {
            GatedOutput(decision, sink.output())
        } catch (e: RuntimeException) {
            val failed = fail(i, e)
            GatedOutput(failed, null)
        }
    }

    fun play() { if (state == ReplayState.READY || state == ReplayState.PAUSED) state = ReplayState.PLAYING }
    fun pause() { if (state == ReplayState.PLAYING) state = ReplayState.PAUSED }

    fun setSpeed(multiplier: Double) {
        require(multiplier.isFinite() && multiplier > 0.0) { "speed must be positive" }
        speed = multiplier
    }

    /**
     * Moves the replay clock by [elapsedWallMs] × speed and applies every event up to it. Does
     * nothing unless PLAYING. Returns the number of events applied.
     */
    fun advance(elapsedWallMs: Long): Int {
        if (state != ReplayState.PLAYING || elapsedWallMs <= 0L) return 0
        val target = clockMs + (elapsedWallMs * speed).toLong().coerceAtLeast(1L)
        val applied = applyWhile { source.timestampMs(it) <= target }
        if (state == ReplayState.PLAYING || state == ReplayState.ENDED) clockMs = maxOf(clockMs, target)
        return applied
    }

    /** Applies the next [n] events (works while paused). */
    fun step(n: Int = 1): Int {
        if (state == ReplayState.ERROR || n <= 0) return 0
        val applied = applyWhile(limit = n) { true }
        if (state == ReplayState.READY && applied > 0) state = ReplayState.PAUSED
        return applied
    }

    /** State equals playing from the start through every event with timestamp ≤ [timeMs]. */
    fun seek(timeMs: Long) = seekToPosition(upperBound(timeMs)).also { if (state != ReplayState.ERROR) clockMs = timeMs }

    /** State equals having consumed exactly the first [target] events (clamped to the stream and to the as-of horizon). */
    fun seekToPosition(target: Int) {
        val t = target.coerceIn(0, source.size)
        if (error != null && t > error!!.position) {
            // Cannot pass a corrupt event; stop at it.
            seekToPosition(error!!.position)
            return
        }
        if (t < position || (t - position) > interval) {
            val cp = checkpoints.lastOrNull { it.position <= t } ?: checkpoints.first()
            if (cp.position > position || t < position) restore(cp)
        }
        val wasError = state == ReplayState.ERROR
        if (wasError) { state = ReplayState.PAUSED; error = null }
        applyWhile { it < t }
        if (state != ReplayState.ERROR) {
            state = when {
                position >= source.size -> ReplayState.ENDED
                state == ReplayState.PLAYING -> ReplayState.PLAYING
                else -> ReplayState.PAUSED
            }
            if (position > 0) clockMs = source.timestampMs(position - 1)
        }
    }

    /** Applies the whole stream once to lay down checkpoints (an indexing pass), then returns to [position]. */
    fun buildCheckpoints() {
        val back = position
        seekToPosition(source.size)
        seekToPosition(back)
    }

    private fun upperBound(timeMs: Long): Int {
        var lo = 0; var hi = source.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (source.timestampMs(mid) <= timeMs) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** Consumes events while [cond] holds, at most [limit] of them applied. Returns the number applied. */
    private inline fun applyWhile(limit: Int = Int.MAX_VALUE, cond: (Int) -> Boolean): Int {
        var applied = 0
        while (position < source.size && applied < limit && cond(position)) {
            val ts = source.timestampMs(position)
            if (ts < lastTs) { stopWith(ReplayError.OutOfOrder(position, lastTs, ts)); return applied }
            // Events are in time order and none is available before its own time: this is the knowledge horizon.
            if (asOfMs != null && ts > asOfMs) return applied
            val event = try {
                source[position]
            } catch (e: CorruptEventException) {
                stopWith(ReplayError.Corrupt(position, e.message ?: "corrupt event")); return applied
            }
            val availableAt = event.availableAtMs
            if (availableAt != null && availableAt < event.timestampMs) {
                stopWith(ReplayError.Corrupt(position, "Event ${event.eventId} has an availability time ($availableAt ms) before its event time (${event.timestampMs} ms).")); return applied
            }
            val withheld = when {
                asOfMs == null -> false
                availableAt != null -> (availableAt > asOfMs).also { if (it) notYetAvailable++ }
                unknownAvailability == UnknownAvailability.EXCLUDE -> { unknownWithheld++; true }
                else -> false
            }
            if (!withheld) {
                if (!valid(event)) { stopWith(ReplayError.Corrupt(position, "Event ${event.eventId} has a non-finite or non-positive price.")); return applied }
                for (i in sinks.indices) {
                    if (failures[i] != null || gated[i].quality == ReplayLayerQuality.UNAVAILABLE) continue
                    try { sinks[i].accept(event) } catch (e: RuntimeException) { fail(i, e) }
                }
                if (asOfMs != null && availableAt == null) assumedKnown++
                appliedCount++
                applied++
            }
            lastTs = ts
            position++
            if (position % interval == 0 && (checkpoints.last().position < position)) addCheckpoint()
        }
        if (position >= source.size && state != ReplayState.ERROR) state = ReplayState.ENDED
        return applied
    }

    private fun valid(e: ReplayEvent): Boolean = when (e) {
        is ReplayTrade -> e.price.isFinite() && e.price > 0.0 && (e.size == null || (e.size.isFinite() && e.size >= 0.0))
        is ReplayQuote -> e.bid.isFinite() && e.ask.isFinite() && e.bid > 0.0 && e.ask > 0.0
        is ReplayBook -> (e.bids + e.asks).all { it.first.isFinite() && it.first > 0.0 && it.second.isFinite() && it.second >= 0.0 }
    }

    private fun stopWith(e: ReplayError) { error = e; state = ReplayState.ERROR }

    private fun fail(i: Int, e: RuntimeException): CapabilityDecision {
        val d = CapabilityDecision(sinks[i].engine, ReplayLayerQuality.UNAVAILABLE, "Engine stopped at event $position: ${e::class.simpleName}: ${e.message ?: "no message"}")
        failures[i] = d
        return d
    }

    private fun snapshotAll(): List<SinkSnapshot?> = sinks.indices.map { i -> if (failures[i] != null || gated[i].quality == ReplayLayerQuality.UNAVAILABLE) null else sinks[i].snapshot() }

    private fun addCheckpoint() {
        // Keep checkpoints sorted by position (forward application after a backward seek may fill gaps).
        val idx = checkpoints.indexOfFirst { it.position > position }.let { if (it < 0) checkpoints.size else it }
        if (idx > 0 && checkpoints[idx - 1].position == position) return
        checkpoints.add(idx, Checkpoint(position, lastTs, snapshotAll(), availability))
        if (checkpoints.size > maxCheckpoints) {
            interval *= 2
            val keep = checkpoints.filter { it.position % interval == 0 }
            checkpoints.clear()
            checkpoints.addAll(keep)
        }
    }

    private fun restore(cp: Checkpoint) {
        for (i in sinks.indices) cp.snapshots[i]?.let { sinks[i].restore(it) }
        position = cp.position
        lastTs = cp.lastTs
        appliedCount = cp.availability.applied
        notYetAvailable = cp.availability.withheldNotYetAvailable
        unknownWithheld = cp.availability.withheldUnknown
        assumedKnown = cp.availability.assumedEventTime
    }

    companion object {
        /**
         * A replay whose clock is the knowledge clock: every event arrives at its availability time,
         * so no play, step or seek can show an engine an event it could not have known yet. Fails
         * when the source holds a corrupt event (see [CorruptEventException]).
         */
        fun pointInTime(
            source: ReplayEventSource,
            sinks: List<EngineSink<*>>,
            unknownAvailability: UnknownAvailability = UnknownAvailability.EXCLUDE,
            checkpointEvery: Int = 10_000,
        ): Result<EventReplayer> = runCatching { EventReplayer(AvailabilityOrderedSource(source, unknownAvailability), sinks, checkpointEvery) }
    }
}
