package com.fot.feature.workspace.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.fot.core.p23.omega.chart.ChartReader
import com.fot.core.p23.omega.snrz.SnrzLedger
import com.fot.core.p23.omega.snrz.SnrzMarks
import com.fot.core.p23.omega.snrz.SnrzReader
import com.fot.core.p23.omega.snrz.SnrzReport
import com.fot.core.p23.omega.snrz.SnrzRequest
import com.fot.core.p23.omega.snrz.SnrzRoute
import com.fot.core.p23.omega.snrz.SnrzRouteView
import com.fot.core.p23.omega.snrz.SnrzSignal
import kotlinx.coroutines.delay
import java.io.File
import java.util.concurrent.Executor

/** What SNRZ read last, with the saved signals of that market. */
class SnrzShown(val report: SnrzReport, val saved: List<SnrzSignal>) {
    /** The view of a pair, or null when this market has no bars of one of its sizes. */
    fun view(route: SnrzRoute): SnrzRouteView? = report.routes[route]
    /** The signals of a pair, oldest first. */
    fun signals(route: SnrzRoute): List<SnrzSignal> = view(route)?.let { SnrzMarks.signals(it, saved) }.orEmpty()
    fun running(route: SnrzRoute): SnrzSignal? = signals(route).lastOrNull { it.end == null }
    fun find(id: String): SnrzSignal? = saved.firstOrNull { it.id == id } ?: report.signals.firstOrNull { it.id == id }
}

/** SNRZ on the chart: what it read, its page, and the pair of bar sizes that the owner chose. The layer of the chart switches it. */
@Stable
class ChartSnrz internal constructor(signals: File?, start: SnrzRoute?, clockMs: () -> Long, worker: Executor = ChartReader.oneThread(), private val save: () -> Unit = {}) {
    /** The newest report and every saved signal, whatever the chart shows now. The chart asks [TerminalController.snrzOf]. */
    internal var newest: Pair<SnrzReport, List<SnrzSignal>>? by mutableStateOf(null)
        private set
    var problem: String? by mutableStateOf(null)
        private set
    /** The pair that the owner chose, or null when it follows the chart. */
    var route: SnrzRoute? by mutableStateOf(start)
        private set
    var open: Boolean by mutableStateOf(false)
        private set
    /** The signal or the zone that the owner tapped, or null. */
    var chosen: String? by mutableStateOf(null)
        private set
    /** A signal that was found just now. It stays until the owner looks at it. */
    var fresh: SnrzSignal? by mutableStateOf(null)
        private set
    /** Told once for each new signal, on the thread of the reader. */
    var onSignal: (SnrzSignal) -> Unit = {}

    val reader = SnrzReader(
        openSignals = { SnrzLedger(signals, clockMs) },
        publish = { report, saved -> newest = report to saved; problem = null },
        onSignal = { fresh = it; onSignal(it) },
        onProblem = { problem = it },
        worker = worker,
    )

    fun choose(next: SnrzRoute?) { if (next != route) { route = next; save() } }

    internal fun restore(saved: SnrzRoute?) { route = saved }

    /** Opens the page, at [source] when that is given. */
    fun show(source: String? = null) { chosen = source; open = true; fresh = null }

    fun close() { open = false; chosen = null }

    /** Nothing is read any more, because the layer is hidden. */
    internal fun rest() { reader.stop(); newest = null; close() }

    /** Forgets every saved signal of every market. */
    fun forgetSignals() { fresh = null; chosen = null; reader.forget { left -> newest = newest?.let { it.first to left } } }
}

/** What decides whether the bars must be read again. The time of now is not in it, because it always changes. */
private fun SnrzRequest.key(): List<Any?> = listOf(symbol, feedId, live, if (live) null else asOfMs, series.map { listOf(it.timeframe, it.candles.size, it.candles.firstOrNull()?.openTimeEpochMs, it.candles.lastOrNull()) })

/** Asks for a reading whenever a bar of any size ended, while the caller is on the screen. */
@Composable
internal fun SnrzPulse(controller: TerminalController) {
    val snrz = controller.snrz
    val request = controller.snrzRequest()
    val newest = rememberUpdatedState(request)
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(snrz, request?.key()) { if (request != null) snrz.reader.ask(request) else snrz.reader.stop() }
    // A large bar that never came is waited for only a short time. Then the bars that are there are read.
    LaunchedEffect(snrz, request?.live, owner) {
        if (request?.live == true) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var read = 0L
            while (true) {
                delay(AGAIN_MS)
                controller.snrzRequest()?.takeIf { it.live && it.asOfMs - read >= LEAST_MS }?.let { read = it.asOfMs; snrz.reader.ask(it) }
            }
        }
    }
    // Nobody sees the chart while the app is away, so nothing is calculated then.
    LifecycleStartEffect(snrz) {
        newest.value?.let(snrz.reader::ask)
        onStopOrDispose { snrz.reader.stop() }
    }
}

private const val AGAIN_MS = 30_000L
/** The smallest bar has five minutes, and one more look per bar is enough. */
private const val LEAST_MS = 150_000L
