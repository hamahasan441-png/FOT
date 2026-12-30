package com.fot.feature.workspace.terminal

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.fot.core.autonomous.live.LiveScene
import com.fot.core.autonomous.live.LiveTest
import com.fot.core.autonomous.live.ResearchPace
import com.fot.core.autonomous.live.RunState
import com.fot.core.autonomous.live.WindowPhase
import com.fot.core.charts.activity.ActivityEnd
import com.fot.core.charts.activity.ActivityKind
import com.fot.core.charts.activity.ActivityStep
import com.fot.core.charts.activity.ChartActivity
import com.fot.core.charts.activity.StepPlayer
import com.fot.core.charts.activity.StepState
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.fx.AiMood
import com.fot.core.designsystem.fx.FotAiMark
import com.fot.core.designsystem.fx.FotSigil
import com.fot.core.designsystem.fx.FotSigilIcon
import com.fot.core.designsystem.fx.fotSurface
import com.fot.core.designsystem.theme.FotTheme
import java.util.Locale
import kotlinx.coroutines.delay

/** Opens Master AI from the chart. Null where there is no way to it. */
val LocalOpenMasterAi = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Listens to the owner and opens Master AI with the text. Null where nothing can listen. */
val LocalSpeakToMasterAi = staticCompositionLocalOf<(() -> Unit)?> { null }

/** The step of Master AI that the chart shows now, with the work that it belongs to. */
internal class StageView(val work: ChartActivity, val shown: StepPlayer.Shown) {
    val step: ActivityStep? get() = shown.step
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

/** The sign of a step in a list or in the line of the chart. A failed step has its own sign, so colour is not the only difference. */
fun ActivityStep.sigil(): FotSigil = if (state == StepState.FAILED) FotSigil.STOPPED else kind.sigil()

/** The numbers of the test that runs, or null when none does. They come from the engine. */
internal fun LiveScene.testLine(): String? {
    val t = test ?: return null
    fun signed(v: Double, unit: String) = String.format(Locale.ROOT, "%+.1f %s", v, unit)
    return listOf(if (t.done) "${t.bars} bars" else "Bar ${t.bar} of ${t.bars}", if (closed == 1) "1 trade" else "$closed trades", signed(totalR, "R"), if (t.inRisk) "fold fall ${String.format(Locale.ROOT, "%.2f", t.drawdownR)} R"
        else "deepest fall ${String.format(Locale.ROOT, "%.1f", t.drawdownPct)} %").joinToString(" · ")
}

/** Where a walk-forward is now. */
internal fun LiveScene.windowLine(): String? = window?.let { w -> "Window ${w.number} of ${w.count}: ${if (w.phase == WindowPhase.TRAINING) "training, the test bars are not seen" else "${w.version} is frozen and tested"}" }
    ?: windows.takeIf { it.isNotEmpty() }?.let { w -> "${w.size} windows done, ${w.count { it.result?.let { r -> r > 0 } == true }} with a gain" }

/**
 * One line above the time axis: what Master AI does now, in words, and the numbers of the test that runs. A tap opens
 * Master AI. Nothing is shown when nothing runs.
 */
@Composable
internal fun AiCapsule(stage: StageView?, scene: LiveScene?, onOpen: (() -> Unit)?, modifier: Modifier = Modifier, end: @Composable () -> Unit = {}) {
    val t = FotTheme.tokens
    val work = stage?.work
    val farewell = stage?.shown?.farewell == true
    val mood = when {
        stage == null && scene == null -> return
        farewell && work?.end == ActivityEnd.STOPPED -> AiMood.FAILED
        farewell && work?.end == ActivityEnd.ASKS || stage == null && scene?.state == RunState.WAITING -> AiMood.WAITS
        farewell || stage == null && scene?.state == RunState.DONE -> AiMood.DONE
        else -> AiMood.WORKS
    }
    val failed = stage?.step?.state == StepState.FAILED
    val text = when {
        stage == null -> scene!!.message.ifEmpty { scene.stage.ifEmpty { scene.test?.name?.ifEmpty { null } ?: scene.title } }
        farewell -> work!!.ending
        else -> stage.step?.text ?: "Master AI begins"
    }
    val place = if (stage != null && stage.shown.index >= 0) "Step ${stage.shown.index + 1}" + (if (work!!.steps.size > stage.shown.index + 1) " of ${work.steps.size}" else "") else ""
    val where = if (work == null || work.onThisChart || work.market.isEmpty()) "" else work.market
    val small = listOfNotNull(scene?.windowLine(), scene?.testLine()).ifEmpty { listOf(place, where).filter { it.isNotEmpty() } }
    val tint = if (failed && !farewell || mood == AiMood.FAILED) t.colors.warning else t.colors.textPrimary
    Row(
        modifier.widthIn(max = t.fx.size.stageMaxWidth).fillMaxWidth()
            .fotSurface(t.radius.panel, raised = true)
            .then(if (onOpen != null) Modifier.clickable(role = Role.Button, onClickLabel = "Open Master AI", onClick = onOpen) else Modifier)
            .heightIn(min = t.space.touchTarget)
            .padding(horizontal = t.space.space3, vertical = t.space.space1)
            .semantics(mergeDescendants = true) { contentDescription = (listOf("Master AI", text, place, where)).filter { it.isNotEmpty() }.joinToString(". "); liveRegion = LiveRegionMode.Polite }
            .testTag("chart_ai_stage"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.space.space3),
    ) {
        if (stage != null && mood == AiMood.WORKS) FotSigilIcon(stage.step?.sigil() ?: FotSigil.THINK, if (failed) t.colors.warning else t.colors.accent) else FotAiMark(mood)
        Column(Modifier.weight(1f)) {
            FotText(text, color = tint, style = t.type.label, maxLines = 1, modifier = Modifier.testTag("chart_ai_step"))
            small.forEachIndexed { i, line -> FotText(line, color = t.colors.textSecondary, style = t.type.caption, maxLines = 1, modifier = Modifier.testTag("chart_ai_line_$i")) }
        }
        scene?.test?.takeIf { it.curve.size > 1 }?.let { EquitySpark(it, Modifier.width(t.fx.size.toolTile).height(t.fx.size.sparkline)) }
        end()
    }
}

/** The capital of the test that runs, with its start as a line. */
@Composable
private fun EquitySpark(test: LiveTest, modifier: Modifier) {
    val t = FotTheme.tokens
    Spacer(modifier.drawBehind {
        val low = test.curve.min()
        val span = (test.curve.max() - low).takeIf { it > 0.0 } ?: 1.0
        fun y(v: Double) = size.height * (0.92f - 0.84f * ((v - low) / span).toFloat())
        // The curve fills the width with the bars that ran, so its length shows the progress.
        val wide = size.width * if (test.done || test.bars == 0) 1f else (test.bar / test.bars.toFloat()).coerceIn(0f, 1f)
        drawLine(t.colors.borderControl, Offset(0f, y(test.start)), Offset(size.width, y(test.start)), 1f)
        val path = Path()
        test.curve.forEachIndexed { i, v -> val x = wide * i / (test.curve.size - 1); if (i == 0) path.moveTo(x, y(v)) else path.lineTo(x, y(v)) }
        drawPath(path, if (test.curve.last() >= test.start) t.colors.positive else t.colors.negative, style = Stroke(t.fx.size.beam.toPx()))
    })
}

/** The speed of the test that runs, and the way back to it after the owner moved the chart. */
@Composable
internal fun LiveControls(live: LiveResearch, controller: TerminalController) {
    if (live.running == 0 || live.scene?.market?.sameAs(controller.liveMarket()) != true) return
    val paces = ResearchPace.entries
    val pace = live.settings.pace
    if (!live.follows && live.settings.camera) FotButton("Follow", { live.followAgain(controller) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "chart_live_follow")
    FotButton(pace.label, { live.change(live.settings.copy(pace = paces[(pace.ordinal + 1) % paces.size])) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "chart_live_pace")
}
