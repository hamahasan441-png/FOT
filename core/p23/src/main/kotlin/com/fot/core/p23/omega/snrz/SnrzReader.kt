package com.fot.core.p23.omega.snrz

import com.fot.core.p23.omega.chart.ChartReader
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** What SNRZ has to read. [live] is a real market in the present: only its signals are saved and told. */
class SnrzRequest(val input: SnrzInput, val live: Boolean)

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
        try { SnrzEngine.read(request.input)?.let { due = save(request, it) } }
        catch (e: RuntimeException) { onProblem("SNRZ could not read the market: ${e.javaClass.simpleName}.") }
        finally { done(due) }
    }

    /** Takes every saved signal away, soon. */
    fun forget(done: (List<SnrzSignal>) -> Unit) = worker.execute { if (!signals.clear()) onProblem(signals.warning ?: "The signals could not be deleted."); done(signals.all()) }

    private fun save(r: SnrzRequest, report: SnrzReport): List<SnrzSignal> {
        if (!r.live) return emptyList()
        signals.settle(r.input)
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
        val report = SnrzEngine.read(r.input) { off || next.get()?.let { it.input.symbol != r.input.symbol || it.input.feedId != r.input.feedId } == true } ?: return
        save(r, report).forEach(onSignal)
        publish(report, signals.all())
    }
}
