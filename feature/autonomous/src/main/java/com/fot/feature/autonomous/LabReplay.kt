package com.fot.feature.autonomous

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.input.pointer.pointerInput
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.designsystem.components.FotDialog
import com.fot.core.designsystem.components.FotKeyValueRow
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import kotlin.math.roundToInt
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotMeter
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.qx.QxReplayResult
import com.fot.core.p23.qx.QxReplayWindow
import com.fot.core.p23.qx.mission.ResearchMission
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext


/** Replay only a completed development window. The live terminal and its clock are never mutated. */
@Composable
internal fun LabReplay(controller: AutonomousController, m: ResearchMission, plan: String, leave: () -> Unit) {
    val t = FotTheme.tokens
    BackHandler(onBack = leave)
    val result by produceState<QxReplayResult?>(null, m.id, plan) {
        value = withContext(Dispatchers.Default) {
            try {
                controller.replayQxPlan(plan, true) { !isActive }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                QxReplayResult.Unavailable("The saved test could not be reconstructed.")
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val short = maxHeight < t.space.touchTarget * (13f * LocalDensity.current.fontScale)
        val frame = if (short) Modifier.fillMaxWidth().verticalScroll(rememberScrollState()) else Modifier.fillMaxSize()
        Column(frame.padding(t.space.space3).testTag("lab_replay"),
            verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
                FotButton("Back to Lab", leave, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.COMPACT, testTag = "lab_replay_close")
                val number = m.candidates.firstOrNull { it.planId == plan }?.number
                FotText("Rule $number · Walk-forward", style = t.type.label)
            }
            val replay = (result as? QxReplayResult.Ready)?.replay
            val data = m.data
            if (replay == null) {
                FotText((result as? QxReplayResult.Unavailable)?.reason ?: "Rebuilding the test from frozen bars…", style = t.type.body)
                return@Column
            }
            if (data == null || replay.planId != plan || replay.datasetId != data.datasetId || replay.sameAsStored != true) {
                FotText("The test could not be matched to the saved run.", style = t.type.body)
                return@Column
            }
            val windows = remember(replay) {
                replay.windows.filter { it.counted && it.replayBars.isNotEmpty() &&
                    it.fromMs >= data.fromMs && it.toMs <= data.developmentToMs && it.toMs < data.holdoutFromMs }
            }
            if (windows.isEmpty()) {
                FotText("This rule has no counted walk-forward window.", style = t.type.body)
                return@Column
            }
            var index by rememberSaveable(plan) { mutableIntStateOf(0) }
            val w = windows[index.coerceIn(windows.indices)]
            val bars = w.replayBars
            var position by rememberSaveable(plan, w.number) { mutableIntStateOf(0) }
            var playing by remember(plan, w.number) { mutableStateOf(false) }
            var speed by rememberSaveable(plan) { mutableStateOf(ReplaySpeed.NORMAL) }
            var inspecting by rememberSaveable(plan, w.number) { mutableStateOf(false) }
            val at = position.coerceIn(bars.indices)
            val trades = remember(w) { w.trades.sortedBy { it.entryTimeMs } }
            val events = remember(w) { eventBars(w.barTimesMs, trades.flatMap { listOf(it.entryTimeMs, it.exitTimeMs) }) }
            val metrics = remember(w) {
                w.initialEquity?.takeIf { it > 0 && it.isFinite() && w.equity.size == bars.size }
                    ?.let { ReplayCapital(it, w.equity) }
            }
            val times = remember(w) {
                ReplayTimes(LongArray(trades.size) { trades[it].entryTimeMs }, LongArray(trades.size) { trades[it].exitTimeMs })
            }
            LifecycleResumeEffect(plan, w.number) { onPauseOrDispose { playing = false } }
            LaunchedEffect(w.number, playing, speed) {
                if (!playing) return@LaunchedEffect
                val rate = speed
                val start = position
                val origin = withFrameNanos { it }
                while (position < bars.lastIndex) {
                    val elapsed = withFrameNanos { it } - origin
                    if (!playing || speed != rate) return@LaunchedEffect
                    position = rate.position(start, elapsed, bars.lastIndex)
                }
                playing = false
            }
            ReplayWindowTabs(windows, w.number) { playing = false; index = it }
            var zoom by rememberSaveable(plan, w.number) { mutableStateOf(56f) }
            var back by remember(plan, w.number, at) { mutableStateOf(0f) }
            var plotWidth by remember { mutableIntStateOf(1) }
            val gestures = rememberTransformableState { scale, pan, _ ->
                playing = false
                zoom = (zoom / scale.coerceAtLeast(0.01f)).coerceIn(12f, 160f)
                back = (back + pan.x * zoom / plotWidth).coerceIn(0f, at.toFloat())
            }
            val plot = if (short) Modifier.height(t.space.touchTarget * 4) else Modifier.weight(1f)
            val edge = at - back.roundToInt().coerceIn(0, at)
            val bar = bars[edge]
            val stamp = bar.openTimeEpochMs
            fun seek(target: Int) {
                playing = false
                back = 0f
                position = target.coerceIn(bars.indices)
            }
            FotText("${replay.instrument} · ${replay.timeframe.label} · ${replayUtc(stamp)}", style = t.type.caption, color = t.colors.textSecondary)
            FotText("O ${bar.open}   H ${bar.high}   L ${bar.low}   C ${bar.close}", style = t.type.caption, modifier = Modifier.testTag("replay_ohlc"))
            ReplayPlot(w, trades, times, edge, zoom.roundToInt(), plot.fillMaxWidth()
                .onSizeChanged { plotWidth = it.width.coerceAtLeast(1) }
                .transformable(gestures)
                .pointerInput(w.number, edge, zoom.roundToInt()) {
                    detectTapGestures { point ->
                        replayHit(replayIndices(edge, zoom.roundToInt()), point.x / size.width)?.let(::seek)
                    }
                })
            if (edge < at || zoom != 56f) {
                FotButton("Reset view · bar ${edge + 1} of ${at + 1}", { back = 0f; zoom = 56f },
                    size = FotButtonSize.COMPACT, variant = FotButtonVariant.GHOST, testTag = "replay_reset")
            }
            if (w.equity.size == bars.size) {
                val curve = remember(w, edge) { equitySlice(w.equity, edge) }
                if (curve.size > 1) {
                    val low = curve.minOrNull()!!
                    val span = (curve.maxOrNull()!! - low).coerceAtLeast(1e-10)
                    Canvas(Modifier.fillMaxWidth().height(t.space.touchTarget).semantics {
                        contentDescription = "Capital through this bar: ${curve.last()}"
                    }.testTag("replay_equity")) {
                        fun point(i: Int) = Offset(size.width * i / curve.lastIndex,
                            size.height * (0.95f - 0.9f * ((curve[i] - low) / span).toFloat()))
                        for (i in 1 until curve.size) drawLine(t.colors.accent, point(i - 1), point(i), t.fx.size.beam.toPx())
                    }
                }
            }
            metrics?.let {
                FotText("Equity ${capital(w.equity[edge])} · ${LabView.signed(it.returnPct(edge))}%  ·  Drawdown ${capital(it.drawdownPct(edge))}% · Max ${capital(it.maxDrawdownPct(edge))}%",
                    style = t.type.caption, modifier = Modifier.testTag("replay_metrics"))
            }
            val latestIndex = times.latest(stamp)
            val latest = trades.getOrNull(latestIndex)
            val status = when {
                latest == null -> "No entry yet"
                latest.exitTimeMs <= stamp -> "Exit ${latest.exitPrice} · ${latest.exitReason}"
                else -> latest.entryAt(stamp)?.let { "${latest.direction} at ${it.price}" } ?: "Awaiting fill"
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                FotText(status, style = t.type.label, modifier = Modifier.weight(1f).testTag("replay_status"))
                FotButton("Inspect", { playing = false; inspecting = true }, enabled = latest != null,
                    variant = FotButtonVariant.SECONDARY, size = FotButtonSize.COMPACT, testTag = "replay_inspect")
            }
            if (inspecting && latest != null) {
                ReplayInspector(trades, latestIndex, stamp) { inspecting = false }
            }
            FotMeter((edge + 1f) / bars.size)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(t.space.space1)) {
                FotButton(if (playing) "Pause" else if (edge == bars.lastIndex) "Restart" else "Play", {
                    if (playing) playing = false else {
                        seek(if (edge == bars.lastIndex) 0 else edge)
                        playing = true
                    }
                }, size = FotButtonSize.SMALL, testTag = "replay_play")
                FotButton(speed.label, { speed = speed.next() }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "replay_speed")
                FotButton("Back", { seek(edge - 1) }, enabled = edge > 0, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "replay_back")
                FotButton("Step", { seek(edge + 1) }, enabled = edge < bars.lastIndex, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "replay_step")
                FotButton("Previous event", { seek(jumpEvent(events, edge, bars.lastIndex, false)) },
                    enabled = edge > 0, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "replay_previous")
                FotButton("Next event", { seek(jumpEvent(events, edge, bars.lastIndex, true)) },
                    enabled = edge < bars.lastIndex, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "replay_next")
            }
            FotText("Bar ${edge + 1} of ${bars.size} · Tap to seek · Entry dot · Exit ring", style = t.type.caption,
                color = t.colors.textSecondary, modifier = Modifier.testTag("replay_position"))
        }
    }
}

@Composable
private fun ReplayWindowTabs(windows: List<QxReplayWindow>, selected: Int, choose: (Int) -> Unit) {
    val t = FotTheme.tokens
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(t.space.space1)) {
        windows.forEachIndexed { i, fold ->
            FotButton("W${fold.number}", { choose(i) }, size = FotButtonSize.COMPACT,
                variant = if (fold.number == selected) FotButtonVariant.SECONDARY else FotButtonVariant.GHOST)
        }
    }
}

@Composable
private fun ReplayInspector(trades: List<SimulatedTrade>, latest: Int, stamp: Long, dismiss: () -> Unit) {
    var selected by remember(stamp) { mutableIntStateOf(latest) }
    FotDialog("Trade ${selected + 1} of ${latest + 1}", onDismiss = dismiss, testTag = "replay_inspector") {
        QuantActionRow {
            FotButton("Previous", { selected-- }, enabled = selected > 0, size = FotButtonSize.COMPACT)
            FotButton("Next", { selected++ }, enabled = selected < latest, size = FotButtonSize.COMPACT)
        }
        trades[selected].inspection(stamp).forEach { (key, value) -> FotKeyValueRow(key, value, mono = false) }
    }
}

/** Draw at most 181 samples. The right edge is the current bar, including on long windows. */
internal fun equitySlice(curve: List<Double>, at: Int): List<Double> {
    if (at !in curve.indices) return emptyList()
    val intervals = minOf(180, at)
    return List(intervals + 1) { i -> curve[(i.toLong() * at / maxOf(1, intervals)).toInt()] }
}

/** Entries are sorted once per window. The running maximum also covers overlapping positions. */
internal class ReplayTimes(private val entries: LongArray, exits: LongArray) {
    private val lastExit = exits.copyOf().apply {
        for (i in 1 until size) this[i] = maxOf(this[i - 1], this[i])
    }

    private fun bound(values: LongArray, stamp: Long, inclusive: Boolean): Int {
        var lo = 0
        var hi = values.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (values[mid] < stamp || inclusive && values[mid] == stamp) lo = mid + 1 else hi = mid
        }
        return lo
    }

    fun latest(stamp: Long): Int = bound(entries, stamp, true) - 1
    fun candidates(first: Long, last: Long): IntRange = bound(lastExit, first, false)..latest(last)
}

/** Window bounds do not depend on prices or trade outcomes after the visible candle. */
internal fun replayIndices(at: Int, visible: Int = 56): IntRange = maxOf(0, at - visible + 1)..at

@Composable
private fun ReplayPlot(
    w: QxReplayWindow,
    trades: List<SimulatedTrade>,
    times: ReplayTimes,
    at: Int,
    count: Int,
    modifier: Modifier,
) {
    val t = FotTheme.tokens
    val bars = w.replayBars
    val visible = replayIndices(at, count)
    val low = visible.minOf { bars[it].low }
    val high = visible.maxOf { bars[it].high }
    val pad = maxOf((high - low) * 0.1, abs(high) * 0.00001, 1e-10)
    val last = bars[at].openTimeEpochMs
    Canvas(modifier.clipToBounds().background(t.colors.canvas).semantics {
        contentDescription = "Bar ${at + 1}, high ${bars[at].high}, low ${bars[at].low}, close ${bars[at].close}"
    }.testTag("replay_candles")) {
        val width = size.width / maxOf(12, at - visible.first + 1)
        fun x(i: Int) = (i - visible.first + 0.5f) * width
        fun y(price: Double) = size.height * ((high + pad - price) / (high - low + 2 * pad)).toFloat()
        for (i in 1..3) {
            val grid = i * size.height / 4
            drawLine(t.colors.borderControl.copy(alpha = 0.45f), Offset(0f, grid), Offset(size.width, grid))
        }
        drawRect(t.colors.accent.copy(alpha = 0.12f), Offset(x(at) - width / 2, 0f), Size(width, size.height))
        drawLine(t.colors.accent.copy(alpha = 0.5f), Offset(x(at), 0f), Offset(x(at), size.height))
        for (i in visible) {
            val bar = bars[i]
            val color = if (bar.close >= bar.open) t.chart.upCandle else t.chart.downCandle
            drawLine(color, Offset(x(i), y(bar.high)), Offset(x(i), y(bar.low)), maxOf(1f, width * 0.09f))
            val top = minOf(y(bar.open), y(bar.close))
            drawRect(color, Offset(x(i) - width * 0.32f, top), Size(width * 0.64f, maxOf(1f, abs(y(bar.open) - y(bar.close)))))
        }
        val close = y(bars[at].close)
        drawLine(t.colors.accent.copy(alpha = 0.55f), Offset(0f, close), Offset(size.width, close))
        for (i in times.candidates(bars[visible.first].openTimeEpochMs, last)) {
            val trade = trades[i]
            if (trade.exitTimeMs < bars[visible.first].openTimeEpochMs) continue
            val start = w.barTimesMs.binarySearch(trade.entryTimeMs)
            if (start !in bars.indices) continue
            val exit = if (trade.exitTimeMs <= last) w.barTimesMs.binarySearch(trade.exitTimeMs) else -1
            val entry = Offset(x(start), y(trade.entryAt(trade.entryTimeMs)?.price ?: continue))
            val end = if (exit in visible) x(exit) else x(at)
            fun level(price: Double?, tint: androidx.compose.ui.graphics.Color) {
                if (price != null && price.isFinite() && price in low..high) {
                    drawLine(tint.copy(alpha = 0.72f), Offset(maxOf(0f, entry.x), y(price)), Offset(end, y(price)), density)
                }
            }
            level(trade.initialStopPrice, t.colors.negative)
            level(trade.targetPrice, t.colors.positive)
            if (start in visible) drawCircle(t.colors.accent, t.space.space1.toPx(), entry)
            if (exit in visible) {
                val point = Offset(x(exit), y(trade.exitPrice))
                val color = if (trade.netPnl >= 0) t.colors.positive else t.colors.negative
                drawLine(color, entry, point, density)
                drawCircle(color, t.space.space1.toPx(), point, style = androidx.compose.ui.graphics.drawscope.Stroke(2f * density))
            }
        }
    }
}
