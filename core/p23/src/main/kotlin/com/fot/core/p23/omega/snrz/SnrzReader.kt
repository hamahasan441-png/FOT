package com.fot.core.p23.omega.snrz

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.p23.omega.chart.ChartReader
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * What SNRZ has to read: the bars of one market in the sizes that are there. [live] is a real market in the present: only its
 * signals are saved and told. [nowMs] is the time of the reading; no bar that ended later is read.
 */
class SnrzRequest(val symbol: String, val feedId: String, val synthetic: Boolean, val series: List<MarketSeries>, nowMs: Long, val live: Boolean) {
    val asOfMs: Long = if (live) settled(series, nowMs) else nowMs
    /** Sorts and builds the bars, so it is called away from the main thread. */
    fun input(): SnrzInput = SnrzInput.of(symbol, feedId, synthetic, series, asOfMs, MOST)

    companion object {
        /** Of each size. More bars change nothing near the price and cost time. */
        const val MOST = 5_000
        /** So long the reading waits for a large bar that has just ended. */
        internal const val WAIT_MS = 60_000L

        /**
         * The bars of different sizes that end together arrive one after the other. A small bar that is read before the large one
         * beside it would be judged without it, and another look would say something else. So the reading stops before that moment
         * until all of them are there, or until a minute is over because the market is closed.
         */
        fun settled(series: List<MarketSeries>, nowMs: Long): Long = series.fold(nowMs) { now, s ->
            val step = s.timeframe.minutes * 60_000L
            val end = Math.floorDiv(nowMs, step) * step
            val last = s.candles.lastOrNull()?.openTimeEpochMs ?: return@fold now
            if (nowMs - end < WAIT_MS && last + step < end) minOf(now, end - 1) else now
        }
    }
}

/** Reads SNRZ away from the main thread. The newest request counts, and an older one that runs stops when the market changed. */
class SnrzReader(
    /** Reads a file, so it is called on the thread of the reader. */
    openSignals: () -> SnrzLedger,
    /** The report and every saved signal, oldest first. */
    private val publish: (SnrzReport, List<SnrzSignal>) -> Unit,
    /** Called once for each new signal, after it was saved. */
    private val onSignal: (SnrzSignal) -> Unit = {},
    private val onProblem: (String) -> Unit = {},
    private val worker: Executor = ChartReader.oneThread(),
) {
    private val signals by lazy(openSignals)
    private val next = AtomicReference<SnrzRequest?>()
    private val busy = AtomicBoolean()
    @Volatile private var off = false

    fun ask(request: SnrzRequest) {
        off = false
        next.set(request)
        if (busy.compareAndSet(false, true)) worker.execute(::work)
    }

    fun stop() { off = true; next.set(null) }

    /** Reads a market that may not be on the chart, for an alert. [done] is always called. It shares the saved signals with the chart. */
    fun watch(request: SnrzRequest, done: (List<SnrzSignal>) -> Unit) = worker.execute {
        var due = emptyList<SnrzSignal>()
        try { val input = request.input(); SnrzEngine.read(input)?.let { due = save(request.live, input, it) } }
        catch (e: RuntimeException) { onProblem("SNRZ could not read the market: ${e.javaClass.simpleName}.") }
        finally { done(due) }
    }

    /** Takes every saved signal away, soon. */
    fun forget(done: (List<SnrzSignal>) -> Unit) = worker.execute { if (!signals.clear()) onProblem(signals.warning ?: "The signals could not be deleted."); done(signals.all()) }

    private fun save(live: Boolean, input: SnrzInput, report: SnrzReport): List<SnrzSignal> {
        if (!live || input.synthetic) return emptyList()
        signals.settle(input)
        return signals.offer(report).also { signals.warning?.let(onProblem) }
    }

    private fun work() {
        do {
            try { while (true) read(next.getAndSet(null) ?: break) }
            catch (e: RuntimeException) { onProblem("SNRZ could not read the chart: ${e.javaClass.simpleName}.") }
            finally { busy.set(false) }
            // A request that came between the last look and here.
        } while (next.get() != null && busy.compareAndSet(false, true))
    }

    private fun read(r: SnrzRequest) {
        val input = r.input()
        val report = SnrzEngine.read(input) { off || next.get()?.let { it.symbol != r.symbol || it.feedId != r.feedId } == true } ?: return
        save(r.live, input, report).forEach(onSignal)
        val saved = if (r.synthetic) emptyList() else signals.all().filter { it.closedMs <= r.asOfMs }.map { it.asOf(r.asOfMs) }
        publish(report, saved)
    }
}
