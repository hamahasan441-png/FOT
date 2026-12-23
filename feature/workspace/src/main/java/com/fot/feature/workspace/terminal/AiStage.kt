package com.fot.feature.workspace.terminal

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.fot.core.charts.activity.ActivityEnd
import com.fot.core.charts.activity.ActivityKind
import com.fot.core.charts.activity.ActivityStep
import com.fot.core.charts.activity.ChartActivity
import com.fot.core.charts.activity.StepPlayer
import com.fot.core.charts.activity.StepState
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.fx.FotOrb
import com.fot.core.designsystem.fx.FotSigil
import com.fot.core.designsystem.fx.FotSigilIcon
import com.fot.core.designsystem.fx.OrbMood
import com.fot.core.designsystem.fx.drawRipple
import com.fot.core.designsystem.fx.drawSpark
import com.fot.core.designsystem.fx.fotEdgeLight
import com.fot.core.designsystem.fx.fotGlass
import com.fot.core.designsystem.fx.fxMoves
import com.fot.core.designsystem.fx.rememberFxLoop
import com.fot.core.designsystem.fx.rememberFxOnce
import com.fot.core.designsystem.theme.FotTheme
import kotlinx.coroutines.delay

/** Opens Master AI from the chart. Null where there is no way to it. */
val LocalOpenMasterAi = staticCompositionLocalOf<(() -> Unit)?> { null }

/** The step of Master AI that the chart shows now, with the work that it belongs to. */
internal class StageView(val work: ChartActivity, val shown: StepPlayer.Shown) {
    val step: ActivityStep? get() = shown.step
    /** Something runs now: then lights may move. */
    val runs: Boolean get() = work.end == null
}

/** Follows the work and gives each step its time. */
@Composable
internal fun rememberStage(work: ChartActivity?): StageView? {
    val player = remember { StepPlayer() }
    val farewell = FotTheme.tokens.fx.time.farewellMs.toLong()
    val now by rememberUpdatedState(work)
    var view by remember { mutableStateOf<StageView?>(null) }
    LaunchedEffect(work) {
        while (true) {
            val time = withFrameMillis { it }
            val w = now
            val shown = player.show(w, time, farewell)
            view = if (w == null || shown == null) null else StageView(w, shown)
            delay(player.nextIn(w, time, farewell) ?: break)
        }
    }
    return view?.takeIf { it.work.id == work?.id }
}

fun ActivityKind.sigil(): FotSigil = FotSigil.valueOf(name)

/** The sign of a step in a list or in the capsule. A failed step has its own sign, so colour is not the only difference. */
fun ActivityStep.sigil(): FotSigil = if (state == StepState.FAILED) FotSigil.STOPPED else kind.sigil()

/** Lights around and in the chart while Master AI works on it. */
@Composable
internal fun StageLights(stage: StageView, frame: ChartFrame, bull: Color, bear: Color) {
    val fx = FotTheme.tokens.fx
    if (!fx.lit || !fxMoves()) return
    // A step can work for minutes. Its light rests after a while; the capsule goes on saying what runs.
    var rests by remember(stage.step?.id, stage.runs) { mutableStateOf(false) }
    LaunchedEffect(stage.step?.id, stage.runs) { delay(fx.time.lightAtMostMs.toLong()); rests = true }
    val active = stage.runs && !rests
    val edge = rememberFxLoop(active, fx.time.edgeMs)
    val sweep = rememberFxLoop(active, fx.time.sweepMs)
    val come = rememberFxOnce(stage.step?.id, fx.time.pressMs * 3, atStart = true)
    val end = rememberFxOnce(stage.shown.farewell, fx.time.revealMs)
    val step = stage.step
    Spacer(Modifier.fillMaxSize().graphicsLayer().drawBehind {
        val color = step?.kind?.color(fx) ?: fx.violet
        if (active) {
            drawWorkEdge(edge.value, 1f, fx, if (step?.state == StepState.FAILED) fx.ember else color)
            if (step != null && stage.work.onThisChart && step.state != StepState.FAILED) drawStepLight(step.kind, frame, sweep.value, come.value.coerceIn(0f, 1f), fx, bull, bear)
        }
        if (stage.shown.farewell) {
            // The work is over: one ring of gold goes out from the last price.
            val g = frame.geometry ?: return@drawBehind
            if (!stage.work.onThisChart || g.candles.isEmpty()) return@drawBehind
            val at = Offset(g.xForVisible(g.candles.lastIndex), g.yForPrice(g.candles.last().close))
            val tint = if (stage.work.end == ActivityEnd.STOPPED) fx.ember else fx.gold
            val reach = maxOf(g.plot.width, g.plot.height)
            drawRipple(at, end.value, 0f, reach, tint, fx.size.beam.toPx() * 2f)
            drawRipple(at, (end.value * 1.3f - 0.3f).coerceIn(0f, 1f), 0f, reach * 0.8f, fx.violet, fx.size.beam.toPx())
        }
    })
}

/**
 * Says what Master AI does at this moment: its orb, the sign of the step, the step in plain words, and one point for
 * every step so far. A tap opens Master AI.
 */
@Composable
internal fun AiCapsule(stage: StageView?, onOpen: (() -> Unit)?, modifier: Modifier = Modifier) {
    // The last picture stays while the capsule leaves.
    var last by remember { mutableStateOf(stage) }
    if (stage != null && stage !== last) last = stage
    val t = FotTheme.tokens
    val moves = fxMoves()
    val ms = if (moves) t.fx.time.screenMs else 0
    AnimatedVisibility(
        visible = stage != null, modifier = modifier,
        enter = fadeIn(tween(ms)) + slideInVertically(tween(ms)) { it / 2 }, exit = fadeOut(tween(ms)) + slideOutVertically(tween(ms)) { it / 2 },
    ) {
        val view = last ?: return@AnimatedVisibility
        val work = view.work
        val farewell = view.shown.farewell
        val mood = when {
            farewell && work.end == ActivityEnd.STOPPED -> OrbMood.FAILED
            farewell -> OrbMood.WAITS
            else -> OrbMood.WORKS
        }
        val text = if (farewell) work.ending else view.step?.text ?: "Master AI begins"
        val sigil = when {
            farewell && work.end == ActivityEnd.ASKS -> FotSigil.ASK
            farewell && work.end == ActivityEnd.STOPPED -> FotSigil.STOPPED
            farewell -> FotSigil.DONE
            else -> view.step?.sigil() ?: FotSigil.THINK
        }
        val tint = when {
            view.step?.state == StepState.FAILED && !farewell || farewell && work.end == ActivityEnd.STOPPED -> t.colors.warning
            farewell -> t.colors.accent
            else -> t.colors.textPrimary
        }
        val turn = rememberFxLoop(view.runs, t.fx.time.edgeMs)
        val place = if (view.shown.index >= 0) "Step ${view.shown.index + 1}" + (if (work.steps.size > view.shown.index + 1) " of ${work.steps.size}" else "") else ""
        val where = if (work.onThisChart || work.market.isEmpty()) "" else work.market
        Row(
            Modifier.widthIn(max = t.fx.size.stageMaxWidth).fillMaxWidth()
                .fotGlass(t.radius.sheet, raised = true, edge = t.fx.gold.copy(alpha = 0.5f))
                .fotEdgeLight(turn, { if (view.runs && moves) 1f else 0f }, t.radius.sheet)
                .then(if (onOpen != null) Modifier.clickable(role = Role.Button, onClickLabel = "Open Master AI", onClick = onOpen) else Modifier)
                .heightIn(min = t.space.touchTarget)
                .padding(horizontal = t.space.space3, vertical = t.space.space2)
                .semantics(mergeDescendants = true) { contentDescription = listOf("Master AI", text, place, where).filter { it.isNotEmpty() }.joinToString(". "); liveRegion = LiveRegionMode.Polite }
                .testTag("chart_ai_stage"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(t.space.space3),
        ) {
            FotOrb(mood)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
                AnimatedContent(
                    targetState = Triple(text, sigil, tint), contentKey = { it.first },
                    transitionSpec = { (fadeIn(tween(ms)) + slideInVertically(tween(ms)) { it / 2 }) togetherWith (fadeOut(tween(ms / 2)) + slideOutVertically(tween(ms / 2)) { -it / 2 }) },
                    label = "step",
                ) { (words, sign, color) ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
                        val drawn = rememberFxOnce(words, t.fx.time.revealMs, atStart = true)
                        FotSigilIcon(sign, color, size = t.fx.size.sigilSmall, glow = 1f, run = drawn)
                        FotText(words, color = color, style = t.type.label, maxLines = 1, modifier = Modifier.testTag("chart_ai_step"))
                    }
                }
                StepTrail(work.steps, view.shown.index, Modifier.fillMaxWidth())
                val small = listOf(place, where).filter { it.isNotEmpty() }.joinToString(" · ")
                if (small.isNotEmpty()) FotText(small, color = t.colors.textSecondary, style = t.type.caption, maxLines = 1)
            }
        }
    }
}

/** One point of light for every step, joined by a thread. The step that is shown is bright; a failed one glows red and is hollow. */
@Composable
private fun StepTrail(steps: List<ActivityStep>, at: Int, modifier: Modifier) {
    val t = FotTheme.tokens
    val fx = t.fx
    Spacer(modifier.height(t.space.space3).drawBehind {
        val list = steps.take((at + 1).coerceAtLeast(0))
        val shown = list.takeLast(TRAIL)
        if (shown.isEmpty()) return@drawBehind
        val gap = minOf(size.width / (TRAIL + 1), size.height * 2f)
        val y = size.height / 2f
        val r = size.height * 0.2f
        val beam = fx.size.beam.toPx()
        drawLine(fx.gold.copy(alpha = 0.35f), Offset(r, y), Offset(r + gap * (shown.size - 1), y), beam * 0.7f)
        shown.forEachIndexed { i, s ->
            val p = Offset(r + gap * i, y)
            val color = if (s.state == StepState.FAILED) fx.ember else s.kind.color(fx)
            when {
                i == shown.lastIndex && fx.lit -> drawSpark(p, r, color, fx.star, 1f)
                s.state == StepState.FAILED -> drawCircle(color, r, p, style = androidx.compose.ui.graphics.drawscope.Stroke(beam))
                else -> drawCircle(color, r, p)
            }
        }
    })
}

private const val TRAIL = 16
