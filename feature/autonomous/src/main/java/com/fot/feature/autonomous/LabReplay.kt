package com.fot.feature.autonomous

import androidx.activity.compose.BackHandler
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
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

private val utc = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withZone(ZoneOffset.UTC)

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
        val short = maxHeight < t.space.touchTarget * (8f * LocalDensity.current.fontScale)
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
            var speed by rememberSaveable(plan) { mutableIntStateOf(1) }
            val at = position.coerceIn(bars.indices)
            val bar = bars[at]
            val stamp = bar.openTimeEpochMs
            val trades = remember(w) { w.trades.sortedBy { it.entryTimeMs } }
            val events = remember(trades) { trades.flatMap { listOf(it.entryTimeMs, it.exitTimeMs) }.distinct().sorted() }
            val times = remember(trades) {
                ReplayTimes(LongArray(trades.size) { trades[it].entryTimeMs }, LongArray(trades.size) { trades[it].exitTimeMs })
            }
            LifecycleResumeEffect(plan) { onPauseOrDispose { playing = false } }
            LaunchedEffect(w, playing, speed) {
                if (playing) {
                    while (position < bars.lastIndex) {
                        delay(400L / speed)
                        if (!playing) break
                        position++
                    }
                    playing = false
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(t.space.space1)) {
                windows.forEachIndexed { i, fold ->
                    FotButton("W${fold.number}", { playing = false; index = i }, size = FotButtonSize.COMPACT,
                        variant = if (fold == w) FotButtonVariant.SECONDARY else FotButtonVariant.GHOST)
                }
            }
            val label = "${replay.instrument} · ${replay.timeframe.label} · ${utc.format(Instant.ofEpochMilli(stamp))} UTC"
            FotText(label, style = t.type.caption, color = t.colors.textSecondary)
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
            ReplayPlot(w, trades, times, edge, zoom.roundToInt(), plot.fillMaxWidth()
                .onSizeChanged { plotWidth = it.width.coerceAtLeast(1) }
                .transformable(gestures))
            if (edge < at || zoom != 56f) {
                FotButton("Reset view · bar ${edge + 1} of ${at + 1}", { back = 0f; zoom = 56f },
                    size = FotButtonSize.COMPACT, variant = FotButtonVariant.GHOST, testTag = "replay_reset")
            }
            if (w.equity.size == bars.size && at > 0) {
                val curve = remember(w, at) { equitySlice(w.equity, at) }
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
            val latest = trades.getOrNull(times.latest(stamp))
            val status = when {
                latest == null -> "No entry yet"
                latest.exitTimeMs <= stamp -> "Exit ${latest.exitPrice} · ${latest.exitReason}"
                else -> "${latest.direction} at ${latest.entryPrice}"
            }
            FotText("Close ${bar.close} · $status", style = t.type.label, modifier = Modifier.testTag("replay_status"))
            FotMeter((at + 1f) / bars.size)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(t.space.space1)) {
                FotButton(if (playing) "Pause" else if (at == bars.lastIndex) "Restart" else "Play", {
                    if (at == bars.lastIndex) position = 0
                    playing = !playing
                }, size = FotButtonSize.SMALL, testTag = "replay_play")
                FotButton("${speed}×", { speed = if (speed >= 16) 1 else speed * 4 }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
                FotButton("Back", { playing = false; position = at - 1 }, enabled = at > 0, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL)
                FotButton("Step", { playing = false; position = at + 1 }, enabled = at < bars.lastIndex, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "replay_step")
                FotButton("Next event", {
                    playing = false
                    val hit = events.binarySearch(stamp)
                    val next = events.getOrNull(if (hit < 0) hit.inv() else hit + 1)
                    position = if (next == null) bars.lastIndex else {
                        val indexInBars = w.barTimesMs.binarySearch(next)
                        (if (indexInBars < 0) indexInBars.inv() else indexInBars).coerceIn(at, bars.lastIndex)
                    }
                }, enabled = at < bars.lastIndex, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL)
            }
            FotText("Bar ${at + 1} of ${bars.size} · Entry dot · Exit ring", style = t.type.caption, color = t.colors.textSecondary)
        }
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
    trades: List<com.fot.core.autonomous.execution.SimulatedTrade>,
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
            val entry = Offset(x(start), y(trade.entryPrice))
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
