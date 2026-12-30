package com.fot.core.autonomous.live

import com.fot.core.model.Candle
import com.fot.core.model.Direction
import java.util.concurrent.atomic.AtomicLong

/** How fast a test runs while the owner looks at it. The engine and its result are the same at every speed. */
enum class ResearchPace(val label: String, val barsPerSecond: Int, val maxHoldMs: Long) {
    TURBO("Turbo", 0, 0L),
    FAST("Fast", 400, 1_500L),
    NORMAL("Normal", 120, 4_000L),
    SLOW("Slow", 40, 12_000L),
}

/** The speed that the owner chose. Research is slowed only while its chart is on the screen. */
class PaceControl {
    @Volatile var pace: ResearchPace = ResearchPace.TURBO
    @Volatile private var until: Long? = null

    /** The screen shows the research now. It says so again and again: a screen that is gone cannot slow anything. */
    fun watch(forMs: Long) { until = System.nanoTime() + forMs * 1_000_000L }
    fun leave() { until = null }
    val watched: Boolean get() = until?.let { it - System.nanoTime() > 0 } ?: false
    val active: ResearchPace get() = if (pace != ResearchPace.TURBO && watched) pace else ResearchPace.TURBO
}

/**
 * Lets the engines that run on this thread say what they do. Without a probe nothing is measured and
 * nothing is said, so research in the background costs nothing extra.
 */
class ResearchProbe private constructor(
    private val events: ResearchEvents,
    val runId: String,
    val role: ResearchRole,
    val market: LiveMarket?,
    private val quiet: Boolean,
    private val pace: PaceControl?,
    private val running: () -> Boolean,
    private val shared: Shared,
    /** The pauses of the whole run may not go beyond this. */
    private val holdLimitMs: Long,
    /** Takes the places that are found, for the evidence of one call. */
    private val places: MutableList<FoundPlace>? = null,
) {
    private class Shared {
        val heldNanos = AtomicLong()
        val tests = AtomicLong()
        val names = AtomicLong()
    }

    /** Tests of this run so far, also the ones that were not shown. */
    val tests: Long get() = shared.tests.get()

    private fun copy(role: ResearchRole = this.role, market: LiveMarket? = this.market, quiet: Boolean = this.quiet, running: () -> Boolean = this.running, holdLimitMs: Long = this.holdLimitMs,
                     places: MutableList<FoundPlace>? = this.places) =
        ResearchProbe(events, runId, role, market, quiet, pace, running, shared, holdLimitMs, places)

    fun emit(kind: ResearchEventKind, subject: String = "", fromMs: Long? = null, toMs: Long? = null, price: Double? = null, toPrice: Double? = null,
             text: String = "", values: Map<String, Double> = emptyMap(), source: String = "") {
        events.publish { seq, at ->
            ResearchEvent(seq, runId, kind, role, at, market, subject, fromMs, toMs, price?.takeIf(Double::isFinite), toPrice?.takeIf(Double::isFinite),
                text.take(MAX_TEXT), values.filterValues(Double::isFinite), source)
        }
    }

    /** Keeps the bar and the price of a finding for the evidence. [seenUntilMs] is the end of the last bar that was read for it. */
    fun place(text: String, timeMs: Long, price: Double, seenUntilMs: Long, drawing: String = "") {
        if (places == null || market == null || !price.isFinite() || places.size >= MAX_PLACES) return
        places += FoundPlace(market, role, text.take(MAX_NAME), timeMs, price, seenUntilMs, drawing)
    }

    /** Counts one test and gives a watch for its bars, or null when this part of the work is not shown. */
    internal fun test(name: String, candles: List<Candle>, first: Int, last: Int, equity: Double): TestWatch? {
        shared.tests.incrementAndGet()
        if (quiet) return null
        return TestWatch("test-${shared.names.incrementAndGet()}", name, candles, first, last, equity)
    }

    /** Follows one test bar by bar. */
    internal inner class TestWatch(private val id: String, name: String, private val candles: List<Candle>, private val first: Int, private val last: Int, private val startEquity: Double) {
        private val bars = last - first + 1
        private var peak = startEquity
        private var drawdown = 0.0
        private var said = 0L
        private val hold = barPacer(bars)

        init {
            emit(ResearchEventKind.BACKTEST_STARTED, id, candles[first].openTimeEpochMs, candles[last].openTimeEpochMs, text = name,
                values = mapOf("bars" to bars.toDouble(), "equity" to startEquity))
        }

        fun opened(trade: String, index: Int, direction: Direction, price: Double, stop: Double, target: Double) =
            emit(ResearchEventKind.TRADE_OPENED, "$id/$trade", candles[index].openTimeEpochMs, price = price,
                values = mapOf("side" to if (direction == Direction.LONG) 1.0 else -1.0, "stop" to stop, "target" to target))

        fun closed(trade: String, entry: Int, exit: Int, direction: Direction, entryPrice: Double, exitPrice: Double, r: Double, reason: String) =
            emit(ResearchEventKind.TRADE_CLOSED, "$id/$trade", candles[entry].openTimeEpochMs, candles[exit].openTimeEpochMs, entryPrice, exitPrice, reason,
                mapOf("side" to if (direction == Direction.LONG) 1.0 else -1.0, "r" to r))

        fun bar(index: Int, equity: Double) {
            peak = maxOf(peak, equity)
            if (peak > 0) drawdown = maxOf(drawdown, (peak - equity) / peak * 100)
            val now = System.nanoTime()
            if (index == last || now - said >= SAY_NANOS) {
                said = now
                emit(ResearchEventKind.BARS_TESTED, id, candles[index].openTimeEpochMs, price = candles[index].close,
                    values = mapOf("bar" to (index - first + 1).toDouble(), "bars" to bars.toDouble(), "equity" to equity, "drawdownPct" to drawdown))
            }
            hold()
        }

        fun done(status: String, trades: Int, equity: Double) = emit(ResearchEventKind.BACKTEST_COMPLETED, id, candles[first].openTimeEpochMs, candles[last].openTimeEpochMs, text = status,
            values = mapOf("trades" to trades.toDouble(), "equity" to equity, "returnPct" to (equity / startEquity - 1) * 100, "drawdownPct" to drawdown, "tests" to tests.toDouble()))

    }

    /** The same frame budget applies to bar and quote replay. Call once per observed bar,
     * never once per tick. The engine's clock excludes time spent waiting for the viewer. */
    fun barPacer(bars: Int): () -> Unit {
        require(bars > 0)
        var owed = 0L
        var heldHere = 0L
        return fun() {
            val speed = pace?.active ?: return
            if (speed == ResearchPace.TURBO || heldHere >= speed.maxHoldMs * MS || shared.heldNanos.get() >= holdLimitMs * MS || !running()) return
            owed += minOf(1_000L * MS / speed.barsPerSecond, speed.maxHoldMs * MS / bars)
            if (owed < HOLD_NANOS) return
            val before = System.nanoTime()
            try { Thread.sleep(owed / MS, (owed % MS).toInt()) } catch (e: InterruptedException) { Thread.currentThread().interrupt() }
            val held = System.nanoTime() - before
            owed = (owed - held).coerceAtLeast(-HOLD_NANOS)
            heldHere += held
            shared.heldNanos.addAndGet(held)
        }
    }

    companion object {
        private const val MAX_TEXT = 400
        private const val MAX_NAME = 80
        private const val MAX_PLACES = 12
        private const val MS = 1_000_000L
        /** About 30 messages in a second are enough for a smooth picture. */
        private const val SAY_NANOS = 33 * MS
        private const val HOLD_NANOS = 8 * MS
        private val local = ThreadLocal<ResearchProbe?>()

        fun current(): ResearchProbe? = local.get()

        /** Time that this run waited for the eye of the owner. Limits of time must not count it. */
        fun heldMs(): Long = (local.get()?.shared?.heldNanos?.get() ?: 0L) / MS

        private fun <T> with(probe: ResearchProbe, block: () -> T): T {
            val previous = local.get()
            local.set(probe)
            try { return block() } finally { if (previous == null) local.remove() else local.set(previous) }
        }

        /** Runs [block] as the visible run [runId]. [holdLimitMs] is the longest time that [pace] may add to it. */
        fun <T> within(events: ResearchEvents, runId: String, role: ResearchRole = ResearchRole.MASTER_AI, market: LiveMarket? = null, pace: PaceControl? = null,
                       holdLimitMs: Long = Long.MAX_VALUE / MS, running: () -> Boolean = { true }, block: () -> T): T =
            with(ResearchProbe(events, runId, role, market, false, pace, running, Shared(), holdLimitMs), block)

        /** Runs [block] and gives the places that it found. Without a run that is watched there are none. */
        fun <T> places(block: () -> T): Pair<T, List<FoundPlace>> {
            val probe = local.get() ?: return block() to emptyList()
            val found = java.util.concurrent.CopyOnWriteArrayList<FoundPlace>()
            return with(probe.copy(places = found), block) to found.toList()
        }

        /** Takes [probe] to the thread of a tool that has a time limit, so the pauses may use only [holdMs] more. */
        fun <T> carry(probe: ResearchProbe?, holdMs: Long, running: () -> Boolean, block: () -> T): T =
            if (probe == null) block() else with(probe.copy(running = running, holdLimitMs = minOf(probe.holdLimitMs, probe.shared.heldNanos.get() / MS + holdMs)), block)

        fun <T> role(role: ResearchRole, block: () -> T): T = local.get()?.let { with(it.copy(role = role), block) } ?: block()
        fun <T> market(market: LiveMarket, block: () -> T): T = local.get()?.let { with(it.copy(market = market), block) } ?: block()

        /** For the many repeats of a statistical check, and for bars that the owner must not see yet. */
        fun <T> quietly(block: () -> T): T = local.get()?.let { with(it.copy(quiet = true), block) } ?: block()
    }
}
