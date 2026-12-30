package com.fot.core.p23.omega.chart

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.model.Candle
import com.fot.core.p23.marketdata.events.SentimentSnapshot
import com.fot.core.p23.marketdata.live.TradeFlow
import com.fot.core.p23.marketdata.positions.PositionReading
import com.fot.core.p23.omega.engine.AccountState
import com.fot.core.p23.omega.engine.CrossMarkets
import com.fot.core.p23.omega.engine.EngineId
import com.fot.core.p23.omega.engine.EngineInput
import com.fot.core.p23.omega.engine.EngineRuntime
import com.fot.core.p23.omega.engine.Evidence
import com.fot.core.p23.omega.engine.FoundVoice
import com.fot.core.p23.omega.engine.OmegaBus
import com.fot.core.p23.omega.engine.OmegaEvent
import com.fot.core.p23.omega.engine.Readings
import com.fot.core.p23.omega.engine.ResearchState
import com.fot.core.p23.omega.engine.ScheduledNews
import com.fot.core.p23.omega.engine.SignalLedger
import com.fot.core.p23.omega.engine.SignalRecord
import com.fot.core.p23.omega.engine.SignalTrack
import com.fot.core.p23.omega.engine.WorldModel
import com.fot.core.p23.omega.engine.WorldState
import com.fot.core.p23.omega.exam.Judgement
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** One market with one bar size of one feed. */
data class ReadMarket(val symbol: String, val timeframe: String, val feedId: String)

/** What a chart knows apart from its bars. Everything that is null is unknown and stays unknown. */
class ReadingContext(
    val flow: TradeFlow? = null, val positions: PositionReading? = null, val crowd: List<SentimentSnapshot> = emptyList(),
    val spreadPct: Double? = null, val usualSpreadPct: Double? = null, val quoteAtMs: Long? = null, val news: List<ScheduledNews>? = null,
    val account: AccountState? = null, val research: ResearchState? = null, 
    /** Bars of other markets with the same bar size, to compare them. */
    val others: List<MarketSeries> = emptyList(),
) {
    /** The same with the spread of the offer that is on the chart now. */
    fun with(spreadPct: Double) = ReadingContext(flow, positions, crowd, spreadPct, usualSpreadPct, quoteAtMs, news, account, research, others)

    fun beside(others: List<MarketSeries>) = ReadingContext(flow, positions, crowd, spreadPct, usualSpreadPct, quoteAtMs, news, account, research, others)
}

/** What a chart shows now. It is taken on the main thread, and nothing in it changes later. */
class ReadingRequest(
    /** Finished bars only. */
    val series: MarketSeries,
    val asOfMs: Long,
    /** The running bar, or null. */
    val forming: Candle? = null,
    val context: ReadingContext = ReadingContext(),
    /** A real market in the present. Only here are signals saved and counted. */
    val live: Boolean = false,
) {
    val market get() = ReadMarket(series.symbol, series.timeframe.label, series.feedId)
}

/** The answer of the engines for one chart. */
class ChartReading(
    val market: ReadMarket, val asOfMs: Long,
    /** After the last finished bar. This never changes any more. */
    val world: WorldState, val readings: Readings,
    /** If the running bar ended now. It can change with every price. */
    val tentative: WorldState?,
    /** Saved signals of this market, oldest first, as they were known at [asOfMs]. */
    val signals: List<SignalRecord>,
    /** The close of the last finished bar. */
    val closePrice: Double?,
    /** How all saved signals of this symbol ended. */
    val track: SignalTrack,
    val tookMs: Long,
    /** What the exams say about this market, or null when nobody asked them. */
    val judgement: Judgement? = null,
    /** Research marks are allowed on a replay or a demo only. */
    val replayOrDemo: Boolean = false,
) {
    /** The saved signal that still runs, or null. */
    val running: SignalRecord? get() = signals.lastOrNull { it.end == null }
    val evidence: Map<String, Evidence> by lazy { readings.evidence.associateBy { it.id } }

    internal fun without(track: SignalTrack) = ChartReading(market, asOfMs, world, readings, tentative, emptyList(), closePrice, track, tookMs, judgement, replayOrDemo)
}

/**
 * Reads one chart on a thread of its own. The newest request counts: older ones that did not start are left out, and a
 * reading of a market that is not on the chart any more stops. So a slow phone falls behind in readings, never in prices.
 */
class ChartReader(
    /** Opens the saved signals. It reads a file, so it is called on the thread of the reader. */
    openSignals: () -> SignalLedger,
    private val publish: (ChartReading) -> Unit,
    /** A new confirmed signal of a bar that ended just now. Called once for each signal, after it was saved. */
    private val onSignal: (SignalRecord) -> Unit = {},
    private val onProblem: (String) -> Unit = {},
    val bus: OmegaBus = OmegaBus(),
    private val worker: Executor = oneThread(),
) {
    private val signals by lazy(openSignals)
    private val closed = EngineRuntime(bus)
    /** The running bar has its own memory, else it would push out the results of the finished ones. */
    private val open = EngineRuntime()
    /** Markets that are not on the chart. */
    private val away = EngineRuntime()
    private val next = AtomicReference<ReadingRequest?>()
    private val busy = AtomicBoolean()
    @Volatile private var off = false
    /** What the exams say about a market. It may read a file, so it is asked on the thread of the reader. */
    @Volatile var judge: (ReadMarket) -> Judgement? = { null }
    /** The found engines that speak on a market. Asked on the thread of the reader. */
    @Volatile var found: (ReadMarket) -> FoundVoice? = { null }
    /** After a reading of the running bar, the next one waits this many times as long as the last one took. */
    @Volatile var rest: () -> Int = { 9 }
    /** The last reading that was published. Only the worker uses it. */
    private var shown: ChartReading? = null

    /** Reads [request] soon. Never waits. */
    fun ask(request: ReadingRequest) {
        off = false
        next.set(request)
        if (busy.compareAndSet(false, true)) worker.execute(::work)
    }

    /** Nobody looks any more. A reading that runs is dropped. */
    fun stop() { off = true; next.set(null) }

    /** Takes every saved signal away, soon. */
    fun forget() = worker.execute {
        if (signals.clear()) shown?.let { r -> r.without(signals.track(r.market.symbol)).let { shown = it; publish(it) } } else onProblem(signals.warning ?: "The signals could not be deleted.")
    }

    /**
     * Looks only for a new confirmed signal, for a market that may not be on the chart. It shares the saved signals with the
     * chart, so one bar gives one alert, whoever reads it first. [done] is always called, with the signal when its alert is due.
     */
    fun watch(request: ReadingRequest, done: (SignalRecord?) -> Unit) = worker.execute {
        var due: SignalRecord? = null
        try {
            val input = inputOf(request)
            due = save(request, input, WorldModel.read(input, away, judge(request.market)?.muted.orEmpty(), CrossMarkets.read(input, request.context.others), found(request.market)) { false }.first)
        } catch (e: RuntimeException) {
            onProblem("The market could not be read: ${e.javaClass.simpleName}.")
        } finally { done(due) }
    }

    private fun inputOf(r: ReadingRequest) = r.context.let { c ->
        EngineInput.at(r.series, r.asOfMs, r.forming, c.flow, c.positions, c.crowd, c.spreadPct, c.usualSpreadPct, c.quoteAtMs, c.news, null, c.account, c.research)
    }

    /** Writes down what is new and how older signals ended. Gives back a new signal whose alert is due now. */
    private fun save(r: ReadingRequest, input: EngineInput, world: WorldState): SignalRecord? {
        // watch() and the chart share this path. A replay or a demo must never settle a real record.
        if (!r.live || r.series.isSynthetic) return null
        signals.settle(r.series.symbol, r.series.timeframe.label, r.series.feedId, input.bars, input.barMs)
        val new = signals.offer(world, input.barMs, r.asOfMs) as? SignalLedger.Offer.New ?: return null
        bus.send(OmegaEvent.Signal(r.asOfMs, new.record, new.alert))
        signals.warning?.let(onProblem)
        return new.record.takeIf { new.alert }
    }

    private fun work() {
        do {
            try {
                while (true) read(next.getAndSet(null) ?: break)
            } catch (e: RuntimeException) {
                onProblem("The chart could not be read: ${e.javaClass.simpleName}.")
            } finally {
                busy.set(false)
            }
            // A request that came between the last look and here.
        } while (next.get() != null && busy.compareAndSet(false, true))
    }

    private fun read(r: ReadingRequest) {
        val start = System.nanoTime()
        fun left() = off || next.get()?.let { it.market != r.market } == true
        val input = inputOf(r)
        val judgement = judge(r.market)
        val muted = judgement?.muted.orEmpty()
        val voice = found(r.market)
        val (world, readings) = WorldModel.read(input, closed, muted, CrossMarkets.read(input, r.context.others), voice, ::left)
        if (left()) return
        if (r.live) save(r, input, world)?.let(onSignal)
        val tentative = running(input, r.market, world, muted, voice)
        if (left()) return
        // The summary must respect the same cutoff as the plotted signals, including other timeframes.
        val history = if (r.series.isSynthetic) emptyList() else asOf(signals.all().filter { !it.synthetic && it.symbol == r.series.symbol }, r.asOfMs)
        val saved = history.filter { it.timeframe == r.series.timeframe.label && it.feedId == r.series.feedId }
        val reading = ChartReading(r.market, r.asOfMs, world, readings, tentative, saved.takeLast(SHOWN), input.last?.close, SignalLedger.trackOf(history), (System.nanoTime() - start) / 1_000_000, judgement, replayOrDemo = !r.live || r.series.isSynthetic)
        shown = reading
        publish(reading)
    }

    private var guess: WorldState? = null
    private var guessOf: Triple<ReadMarket, Long, String>? = null
    private var guessAgainAt = 0L

    /**
     * What the running bar would give. Its prices come every few seconds and each one needs all engines again, so this takes at
     * most one part of the time of the thread and leaves [rest] parts. Between two answers the last one of the same bar stays.
     */
    private fun running(input: EngineInput, market: ReadMarket, world: WorldState, muted: Set<EngineId>, voice: FoundVoice?): WorldState? {
        if (input.forming == null) { guess = null; guessOf = null; return null }
        val of = Triple(market, world.closedMs, world.rules)
        val same = guessOf == of
        val start = System.nanoTime()
        if (same && start - guessAgainAt < 0) return guess
        guess = WorldModel.tentative(input, open, muted, voice)
        guessOf = of
        val end = System.nanoTime()
        guessAgainAt = end + (end - start) * rest()
        return guess
    }

    companion object {
        private const val SHOWN = 50

        /** What was known of [all] at [ms]: a replay shows neither later signals nor how earlier ones will end. */
        fun asOf(all: List<SignalRecord>, ms: Long): List<SignalRecord> =
            all.filter { it.knownMs <= ms }.map { if ((it.endedMs ?: Long.MIN_VALUE) > ms) it.copy(end = null, endedMs = null, result = null) else it }

        /** One thread that ends when nothing was asked for a while. It gives way to the thread that draws. */
        fun oneThread(): Executor = ThreadPoolExecutor(0, 1, 20, TimeUnit.SECONDS, LinkedBlockingQueue()) { job -> Thread(job, "fot-reader").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 } }
    }
}
