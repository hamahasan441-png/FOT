package com.fot.feature.workspace.terminal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import com.fot.core.charts.template.ChartLayers
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotIconButton
import com.fot.core.designsystem.fx.fotBar
import com.fot.core.designsystem.fx.fxMoves
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.theme.FotWidthClass
import com.fot.core.marketdata.MarketDataService
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A finished run on the chart and the place where it stands. [before] is the replay time that the chart had before. */
@Stable
class RunPlayer(val run: RunPlayback, internal val before: Long?) {
    var at: Int by mutableIntStateOf(0)
        internal set
    var playing: Boolean by mutableStateOf(false)
    var speed: Int by mutableIntStateOf(4)
        private set

    val frame: PlayFrame get() = run.frame(at)
    val knownMs: Long get() = run.knownMs(at)
    val atEnd: Boolean get() = at == run.size - 1

    fun faster() { speed = SPEEDS[(SPEEDS.indexOf(speed) + 1) % SPEEDS.size] }

    /** How long this place stays, and how many bars may go by at once. The chart is not drawn more often than the eye needs. */
    fun pace(): Pair<Long, Int> {
        val bar = BAR_MS / speed
        if (run.isEvent(at)) return maxOf(EVENT_MS / speed, SHORTEST_EVENT_MS) to 1
        return maxOf(bar, SHORTEST_MS) to (SHORTEST_MS / bar).toInt().coerceAtLeast(1)
    }

    companion object {
        val SPEEDS = listOf(1, 4, 16)
        private const val BAR_MS = 320L
        private const val EVENT_MS = 1_800L
        private const val SHORTEST_MS = 60L
        private const val SHORTEST_EVENT_MS = 260L
    }
}

/** What an owner does most often, one tap away. Everything else stays in the toolbox. */
@Composable
internal fun ChartQuickActions(controller: TerminalController, compact: Boolean) {
    val t = FotTheme.tokens
    val scope = rememberCoroutineScope()
    val moves = fxMoves()
    val busy = controller.testing
    fun test(kind: PlayKind) { scope.launch { controller.testAndPlay(kind, playing = moves) } }
    Column(Modifier.fillMaxWidth().fotBar(lineAtBottom = false)) {
        controller.playNotice?.let { text ->
            Row(Modifier.fillMaxWidth().padding(start = t.space.space3), verticalAlignment = Alignment.CenterVertically) {
                Text(text, color = t.colors.warning, style = t.type.caption, modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }.testTag("chart_play_notice"))
                FotIconButton(Icons.Filled.Close, "Close the message", { controller.playNotice = null }, testTag = "chart_play_notice_close")
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = t.space.space3, vertical = t.space.space1).testTag("chart_quick_actions"),
            horizontalArrangement = Arrangement.spacedBy(t.space.space2), verticalAlignment = Alignment.CenterVertically,
        ) {
            val marks = controller.marksOn()
            if (marks.isNotEmpty()) FotFilterChip("Master AI marks (${marks.size})", controller.marks.shown, { controller.marks.shown = !controller.marks.shown }, testTag = "chart_quick_marks")
            FotFilterChip(if (busy == PlayKind.BACKTEST) "Testing…" else "Backtest", busy == PlayKind.BACKTEST, { test(PlayKind.BACKTEST) }, testTag = "chart_quick_backtest")
            FotFilterChip(if (busy == PlayKind.WALK_FORWARD) "Testing…" else "Walk forward", busy == PlayKind.WALK_FORWARD, { test(PlayKind.WALK_FORWARD) }, testTag = "chart_quick_walkforward")
            FotFilterChip("Plan trade", controller.panelOpen("TRADE_PLANNING", compact), { controller.togglePanel("TRADE_PLANNING", compact) }, testTag = "chart_quick_plan")
            FotFilterChip("Structure", controller.isLayerVisible(ChartLayers.SMC_EVIDENCE), { controller.toggleLayer(ChartLayers.SMC_EVIDENCE) }, testTag = "chart_quick_structure")
            FotFilterChip("Practice", controller.state.replayAsOfMs != null, { controller.toggleReplay() }, testTag = "chart_quick_practice")
            FotFilterChip("Strategy: ${controller.selectedStrategy().name}", controller.panelOpen("STRATEGIES", compact), { controller.togglePanel("STRATEGIES", compact) }, testTag = "chart_quick_strategy")
        }
    }
}

/** The controls of a run that plays on the chart: where it stands, what happens there and what is known by then. */
@Composable
internal fun PlaybackDeck(controller: TerminalController, player: RunPlayer) {
    val t = FotTheme.tokens
    val f = player.frame
    LaunchedEffect(player, player.playing, player.speed) {
        while (player.playing) {
            val (wait, most) = player.pace()
            delay(wait)
            if (!player.playing) break
            if (player.atEnd) player.playing = false else controller.playAt(player.run.next(player.at, most))
        }
    }
    // Whoever moves the chart by hand wants to look at something.
    val hand = remember(player) { controller.movesByHand }
    LaunchedEffect(controller.movesByHand) { if (controller.movesByHand != hand) player.playing = false }
    fun go(at: Int?) { if (at != null) { player.playing = false; controller.playAt(at) } }

    BoxWithConstraints(Modifier.fillMaxWidth().fotBar(lineAtBottom = false).padding(horizontal = t.space.space3).testTag("playback_deck")) {
        val story: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${player.run.kind.label} · ${player.run.name}", color = t.colors.textPrimary, style = t.type.label, maxLines = 2)
                    Text(place(player.run, f), color = t.colors.textSecondary, style = t.type.caption, maxLines = 2, modifier = Modifier.testTag("playback_place"))
                }
                FotIconButton(Icons.Filled.Close, "Close the run", { controller.closePlayback() }, testTag = "playback_close")
            }
            if (f.learning) SettingMap(player.run, f) else Steps(f.step)
            Text(player.run.says(f), color = t.colors.textPrimary, style = t.type.caption, minLines = 2, maxLines = 3, modifier = Modifier.fillMaxWidth().padding(vertical = t.space.space2).testTag("playback_says"))
            // Above all: this result could not be counted as a trial.
            controller.strategyError?.let { Text(it, color = t.colors.warning, style = t.type.caption, modifier = Modifier.testTag("playback_warning")) }
        }
        val numbers: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space.space3)) {
                Fact("Result", RunPlayback.percent(f.resultPct), Modifier.weight(1f))
                Fact("Closed", "${f.closed}", Modifier.weight(1f))
                Fact("Won", if (f.closed == 0) "–" else "${f.won} of ${f.closed}", Modifier.weight(1f))
                Fact("Deepest fall", if (f.fallPct < 0.005) "0.00 %" else RunPlayback.percent(-f.fallPct), Modifier.weight(1f))
            }
            if (player.atEnd) player.run.promise?.let { (promised, delivered) ->
                Text("Per 100 bars: learning showed ${RunPlayback.percent(promised)}, unseen bars gave ${RunPlayback.percent(delivered)}", color = t.colors.textSecondary, style = t.type.caption, modifier = Modifier.testTag("playback_promise"))
            }
            Tape(player) { go(it) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                val (before, after) = player.run.tradeBefore(player.at) to player.run.tradeAfter(player.at)
                FotIconButton(Icons.Filled.SkipPrevious, "Trade before", { go(before) }, enabled = before != null, testTag = "playback_trade_before")
                FotIconButton(Icons.Filled.ChevronLeft, "One bar back", { go(player.at - 1) }, enabled = player.at > 0, testTag = "playback_bar_before")
                FotIconButton(
                    if (player.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (player.playing) "Pause" else if (player.atEnd) "Play again" else "Play",
                    { if (!player.playing && player.atEnd) controller.playAt(0); player.playing = !player.playing }, tint = t.colors.accent, testTag = "playback_play",
                )
                FotIconButton(Icons.Filled.ChevronRight, "One bar on", { go(player.at + 1) }, enabled = !player.atEnd, testTag = "playback_bar_next")
                FotIconButton(Icons.Filled.SkipNext, "Next trade", { go(after) }, enabled = after != null, testTag = "playback_trade_next")
                FotButton("${player.speed}×", { player.faster() }, Modifier.semantics { contentDescription = "Speed ${player.speed} times" }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "playback_speed")
            }
        }
        if (FotWidthClass.forWidth(maxWidth) == FotWidthClass.COMPACT) Column { story(); numbers() }
        else Row(horizontalArrangement = Arrangement.spacedBy(t.space.space5)) { Column(Modifier.weight(1f)) { story() }; Column(Modifier.weight(1f).padding(top = t.space.space3)) { numbers() } }
    }
}

private fun place(run: RunPlayback, f: PlayFrame): String {
    val where = if (run.kind == PlayKind.BACKTEST) "Bar ${f.at + 1} of ${run.size}" else "Window ${f.leg + 1} of ${run.legs.size}, ${if (f.learning) "learning" else "unseen bars"}"
    return "$where · ${MarketDataService.formatUtc(run.openMs(f.bar))}"
}

/** The five things that the engine does; the one of this bar is filled. */
@Composable
private fun Steps(now: PlayStep) {
    val t = FotTheme.tokens
    val shape = RoundedCornerShape(t.fx.size.pill)
    Row(Modifier.fillMaxWidth().testTag("playback_steps").semantics(mergeDescendants = true) { stateDescription = now.label }, horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
        PlayStep.entries.forEach { step ->
            val on = step == now
            Text(
                step.label, color = if (on) t.colors.onAccent else t.colors.textMuted, style = t.type.caption, maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.weight(1f).background(if (on) t.colors.accent else t.colors.surfaceRaised, shape).padding(vertical = t.space.space2),
            )
        }
    }
}

/** The settings that learning has compared so far, stops from top to bottom and targets from left to right. */
@Composable
private fun SettingMap(run: RunPlayback, f: PlayFrame) {
    val t = FotTheme.tokens
    val tries = run.legs[f.leg].tries
    val best = run.best(f.leg, f.tried)
    Column(Modifier.fillMaxWidth().testTag("playback_settings"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
        PlaySetting.STOPS.forEach { stop ->
            Row(horizontalArrangement = Arrangement.spacedBy(t.space.space1)) {
                PlaySetting.TARGETS.forEach { target ->
                    val i = tries.indexOfFirst { it.setting.stop == stop && it.setting.target == target }
                    val cell = tries.getOrNull(i)?.takeIf { i < f.tried }
                    val top = cell != null && cell == best
                    Text(
                        when { cell == null -> "·"; cell.returnPct == null -> "no test"; else -> (if (top) "★ " else "") + RunPlayback.percent(cell.returnPct) },
                        color = if (top) t.colors.onAccent else if (cell?.returnPct == null) t.colors.textMuted else if (cell.returnPct > 0) t.colors.positive else if (cell.returnPct < 0) t.colors.negative else t.colors.textSecondary,
                        style = t.type.caption, maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.weight(1f).background(if (top) t.colors.accent else t.colors.surfaceRaised, RoundedCornerShape(t.radius.tight)).padding(vertical = t.space.space1)
                            .semantics { if (cell != null) contentDescription = "${cell.setting.label}: ${cell.returnPct?.let(RunPlayback::percent) ?: "no test"}${if (top) ", best so far" else ""}" },
                    )
                }
            }
        }
    }
}

@Composable
private fun Fact(name: String, value: String, modifier: Modifier) {
    val t = FotTheme.tokens
    Column(modifier.semantics(mergeDescendants = true) {}.testTag("playback_fact_${name.lowercase().replace(' ', '_')}")) {
        Text(name, color = t.colors.textMuted, style = t.type.caption, maxLines = 1)
        Text(value, color = t.colors.textPrimary, style = t.type.label, maxLines = 1)
    }
}

/** The whole run as a line that can be dragged. Results and trades appear only up to the bar that is known. */
@Composable
private fun Tape(player: RunPlayer, onGo: (Int) -> Unit) {
    val t = FotTheme.tokens
    val run = player.run
    val last = (run.size - 1).coerceAtLeast(1)
    Canvas(
        Modifier.fillMaxWidth().height(t.space.touchTarget).testTag("playback_tape")
            .semantics {
                contentDescription = "Place in the run"
                stateDescription = "${player.at + 1} of ${run.size}"
                progressBarRangeInfo = ProgressBarRangeInfo(player.at.toFloat(), 0f..last.toFloat())
                setProgress { onGo(it.roundToInt().coerceIn(0, run.size - 1)); true }
            }
            .pointerInput(run) { detectTapGestures { onGo((it.x / size.width * last).roundToInt().coerceIn(0, run.size - 1)) } }
            .pointerInput(run) { detectHorizontalDragGestures { change, _ -> change.consume(); onGo((change.position.x / size.width * last).roundToInt().coerceIn(0, run.size - 1)) } },
    ) {
        val at = player.at
        fun x(place: Int) = size.width * place / last
        val low = size.height * 0.84f
        val high = size.height * 0.16f
        drawRect(t.colors.borderSubtle, Offset(0f, low), Size(size.width, 2 * density))
        // Learning places are blue and unseen ones gold; between them stands the start of each window.
        if (run.kind == PlayKind.WALK_FORWARD) {
            var start = 0
            run.legs.forEach { leg ->
                val test = start + leg.tries.size
                drawRect(t.colors.info, Offset(x(start), low), Size(x(test) - x(start), 2 * density))
                drawRect(t.colors.accent, Offset(x(test), low), Size(x((start + leg.size).coerceAtMost(last)) - x(test), 2 * density))
                drawRect(t.colors.borderStrong, Offset(x(start), high), Size(density, low - high))
                start += leg.size
            }
        }
        // The scale uses only the results so far, so the height says nothing about what comes.
        val places = (0..at step (at / MOST_POINTS + 1)).toList().let { if (it.last() == at) it else it + at }
        val values = places.map(run::resultAt)
        val span = maxOf(values.maxOf(::abs), LEAST_SPAN_PCT)
        fun y(v: Double) = ((low + high) / 2 - (low - high) / 2 * v / span).toFloat()
        drawRect(t.colors.borderSubtle, Offset(0f, y(0.0)), Size(size.width, density))
        val line = Path()
        places.forEachIndexed { i, place -> if (i == 0) line.moveTo(x(place), y(values[i])) else line.lineTo(x(place), y(values[i])) }
        drawPath(line, t.colors.textSecondary, style = Stroke(t.fx.size.beam.toPx()))
        // A won trade stands above the line and a lost one hangs below it.
        run.trades.forEach { trade ->
            if (trade.exitAt > at) return@forEach
            val won = trade.record.netPnl > 0.0
            val long = 6 * density
            drawRect(if (won) t.colors.positive else t.colors.negative, Offset(x(trade.exitAt) - density, if (won) low - long else low + 2 * density), Size(2 * density, long))
        }
        drawRect(t.colors.textPrimary, Offset(x(at) - density, 0f), Size(2 * density, size.height))
    }
}

private const val MOST_POINTS = 300
/** A smaller result than this is drawn flat: it is no more than noise. */
private const val LEAST_SPAN_PCT = 0.5
