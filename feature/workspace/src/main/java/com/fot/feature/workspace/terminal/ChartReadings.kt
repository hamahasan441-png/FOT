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
import com.fot.core.charts.template.ReadingMode
import com.fot.core.p23.omega.chart.ChartReader
import com.fot.core.p23.omega.chart.ChartReading
import com.fot.core.p23.omega.chart.ReadingContext
import com.fot.core.p23.omega.chart.ReadingRequest
import com.fot.core.p23.omega.engine.SignalLedger
import com.fot.core.p23.omega.engine.SignalRecord
import kotlinx.coroutines.delay
import java.io.File
import java.util.concurrent.Executor

/**
 * The reading of the engines for the chart, and the mode that shows it. Smart, Pro and X show parts of the same reading of
 * the same bars, so a change of the mode calculates nothing.
 */
@Stable
class ChartReadings internal constructor(signals: File?, start: ReadingMode, clockMs: () -> Long, worker: Executor = ChartReader.oneThread(), private val save: () -> Unit = {}) {
    var mode: ReadingMode by mutableStateOf(start)
        private set
    /** The last mode that was not off, for the way back. */
    private var last = start.takeIf { it != ReadingMode.OFF } ?: ReadingMode.SMART

    /** The newest reading, whatever the chart shows now. The chart asks [TerminalController.readingOf]. */
    internal var newest: ChartReading? by mutableStateOf(null)
        private set
    var problem: String? by mutableStateOf(null)
        private set

    /** The page of the reading is open. */
    var open: Boolean by mutableStateOf(false)
        private set
    /** The evidence or the saved signal that the owner looks at, or null. */
    var chosen: String? by mutableStateOf(null)
        private set
    /** A confirmed signal that was found just now. It stays until the owner looks at it. */
    var fresh: SignalRecord? by mutableStateOf(null)
        private set

    /** What is known apart from the bars. Whoever holds the other sources sets it. Main thread. */
    var context: () -> ReadingContext = { ReadingContext() }
    /** What a trade at a price costs, in and out, in percent of the price. Whoever knows the costs of the market sets it. Main thread. */
    var costsPct: (price: Double) -> Double? = { null }
    /** The most that costs may take of the risk, in percent, as the owner set it for orders. Null while it is not known. Main thread. */
    var costLimitPct: () -> Double? = { null }
    /** Takes the levels of an idea into the form for paper orders. The owner checks and sends there. Null when there is no such form. */
    var toOrder: ((symbol: String, up: Boolean, stop: Double, target: Double?) -> Unit)? = null
    /** The single trades of the market on the chart, or null when nobody offers them. */
    var trades: TradesOnChart? = null
    /** Told once for each new confirmed signal, on the thread of the reader. */
    var onSignal: (SignalRecord) -> Unit = {}

    val reader = ChartReader(
        openSignals = { SignalLedger(signals, clockMs) },
        publish = { newest = it; problem = null },
        onSignal = { fresh = it; onSignal(it) },
        onProblem = { problem = it },
        worker = worker,
    )

    fun choose(next: ReadingMode) {
        if (next != ReadingMode.OFF) last = next
        if (next == mode) return
        mode = next
        if (next == ReadingMode.OFF) { reader.stop(); newest = null; close() }
        save()
    }

    /** Counts up when the same bars have to be read again, because other engines may speak now. */
    internal var turn: Int by mutableStateOf(0)
        private set

    /** Reads the chart again although no price changed. Main thread. */
    fun reread() { turn++ }

    fun toggle() = choose(if (mode == ReadingMode.OFF) last else ReadingMode.OFF)

    internal fun restore(saved: ReadingMode?) { choose(saved ?: return) }

    /** Opens the page, at [source] when that is given. */
    fun show(source: String? = null) { chosen = source; open = true; fresh = null }

    fun close() { open = false; chosen = null }

    /** Forgets every saved signal. */
    fun forgetSignals() { fresh = null; chosen = null; reader.forget() }
}

/** The single trades of the market on the chart. They cost data, so they run only while the owner wants them and sees the chart. */
interface TradesOnChart {
    val on: Boolean
    val message: String?
    /** False when the market on the chart has none. */
    val offered: Boolean
    fun switch(wanted: Boolean)
    fun shown(isVisible: Boolean)
    /** The market on the chart changed. */
    fun follow()
}

/** What decides whether the chart must be read again. The time of now is not in it, because it always changes. */
private fun ReadingRequest.key(status: String): List<Any?> = listOf(market, series.candles.size, series.candles.firstOrNull()?.openTimeEpochMs, series.candles.lastOrNull(), forming, live, status, if (live) null else asOfMs,
    context.flow?.asOfMs, context.positions?.report, context.crowd.lastOrNull()?.knownMs, context.spreadPct, context.news, context.account?.copy(asOfMs = 0), context.research, context.others.map { listOf(it.symbol, it.feedId, it.candles.size, it.candles.lastOrNull()) })

/** Asks for a reading whenever the bars, the running bar or the other sources change, while the caller is on the screen. */
@Composable
internal fun ReadingPulse(controller: TerminalController) {
    val readings = controller.readings
    val request = controller.readingRequest()
    val newest = rememberUpdatedState(request)
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(readings, readings.turn, request?.key(controller.feedBadge(controller.state.activePane()))) { request?.let(readings.reader::ask) }
    // A feed that went silent sends nothing, but its last bar gets old. Then the reading has to say so.
    LaunchedEffect(readings, request?.live, owner) {
        if (request?.live == true) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(AGE_MS)
                newest.value?.takeIf { it.live }?.let { controller.readingRequest()?.let(readings.reader::ask) }
            }
        }
    }
    // Nobody sees the chart while the app is away, so nothing is calculated then.
    LifecycleStartEffect(readings) {
        newest.value?.let(readings.reader::ask)
        onStopOrDispose { readings.reader.stop() }
    }
    val flow = readings.trades?.takeIf { readings.mode == ReadingMode.PRO || readings.mode == ReadingMode.X }
    if (flow != null) {
        LifecycleStartEffect(flow) {
            flow.shown(true)
            onStopOrDispose { flow.shown(false) }
        }
        LaunchedEffect(flow, controller.liveOnChart()) { flow.follow() }
    }
}

private const val AGE_MS = 30_000L
/** Live markets that the engines compare with the one on the chart. */
internal const val MAX_COMPARED = 3
