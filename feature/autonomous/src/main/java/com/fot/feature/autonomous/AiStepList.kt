package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.fot.core.charts.activity.ActivityEnd
import com.fot.core.charts.activity.ActivityStep
import com.fot.core.charts.activity.StepState
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.fx.FotOrb
import com.fot.core.designsystem.fx.FotSigilIcon
import com.fot.core.designsystem.fx.OrbMood
import com.fot.core.designsystem.fx.fotEdgeLight
import com.fot.core.designsystem.fx.fotGlass
import com.fot.core.designsystem.fx.fotMetal
import com.fot.core.designsystem.fx.rememberFxLoop
import com.fot.core.designsystem.fx.rememberFxOnce
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.agent.loop.AgentTask
import com.fot.core.p23.agent.loop.AgentTaskState
import com.fot.core.p23.agent.loop.EvidenceState
import com.fot.feature.workspace.terminal.color
import com.fot.feature.workspace.terminal.sigil

internal fun AgentTaskState.mood(running: Boolean): OrbMood = when (this) {
    AgentTaskState.READY, AgentTaskState.RUNNING -> if (running) OrbMood.WORKS else OrbMood.REST
    AgentTaskState.PAUSED, AgentTaskState.CANCELLED -> OrbMood.REST
    AgentTaskState.ASKS, AgentTaskState.DONE -> OrbMood.WAITS
    AgentTaskState.STOPPED -> OrbMood.FAILED
}

/** Master AI at the top of its screen: its ball of light, and what it does now in words. */
@Composable
internal fun AiHero(controller: AutonomousController, chat: MasterAiChat) {
    val t = FotTheme.tokens
    val work = controller.terminal.activity()
    val runs = work != null && work.end == null
    val waits = chat.offer != null || chat.tasks.offer != null || work?.end == ActivityEnd.ASKS
    val text = when {
        runs -> work!!.steps.lastOrNull { it.state == StepState.RUNS }?.text ?: "Master AI works"
        chat.offer != null || chat.tasks.offer != null -> "Waits for your consent"
        work != null -> work.ending
        else -> "Ready for your question"
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space5)) {
        FotOrb(if (runs) OrbMood.WORKS else if (waits) OrbMood.WAITS else if (work?.end == ActivityEnd.STOPPED) OrbMood.FAILED else OrbMood.REST, size = t.fx.size.orbLarge)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
            FotText("Master AI", style = t.type.title.fotMetal())
            FotText(text, color = t.colors.textSecondary, style = t.type.label, modifier = Modifier.testTag("master_ai_state").semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
}

/** The calls of a task under each other, joined by a thread. Every row is a call that FOT ran, not one that the model talks about. */
@Composable
internal fun TaskSteps(task: AgentTask, running: Boolean) {
    val now = if (running) AiSteps.of(task).lastOrNull()?.takeIf { it.state == StepState.RUNS && it.id.startsWith("R") } else null
    Column(Modifier.fillMaxWidth()) {
        task.evidence.forEachIndexed { i, e ->
            val state = when (e.state) { EvidenceState.OK -> "ran"; EvidenceState.STARTED -> "runs"; EvidenceState.FAILED -> "failed"; EvidenceState.INTERRUPTED -> "interrupted" }
            StepRow(AiSteps.step(e), "${e.id} · ${MasterAiTasks.line(e)} · $state", i == 0, i == task.evidence.lastIndex && now == null, running, "chat_task_call_${e.id}")
        }
        if (now != null) StepRow(now, "The model works on request ${task.requests.size} of ${task.limits.requests}", task.evidence.isEmpty(), true, true, "chat_task_now")
    }
}

@Composable
private fun StepRow(step: ActivityStep, detail: String, first: Boolean, last: Boolean, arrives: Boolean, testTag: String) {
    val t = FotTheme.tokens
    val fx = t.fx
    val color = if (step.state == StepState.FAILED) fx.ember else step.kind.color(fx)
    val drawn = rememberFxOnce(step.id, fx.time.revealMs, atStart = arrives)
    val turn = rememberFxLoop(step.state == StepState.RUNS, fx.time.orbitMs)
    val node = t.space.space7
    Row(
        Modifier.fillMaxWidth().drawBehind {
            // The thread goes from sign to sign and ends at the first and at the last one.
            val x = node.toPx() / 2f
            val middle = size.height / 2f
            drawLine(fx.gold.copy(alpha = 0.45f), Offset(x, if (first) middle else 0f), Offset(x, if (last) middle else size.height), fx.size.beam.toPx())
        }.padding(vertical = t.space.space2),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space3),
    ) {
        Box(
            Modifier.size(node).fotGlass(fx.size.pill, raised = true, edge = color.copy(alpha = 0.7f)).fotEdgeLight(turn, { if (step.state == StepState.RUNS) 1f else 0f }, node / 2, first = color),
            contentAlignment = Alignment.Center,
        ) { FotSigilIcon(step.sigil(), color, size = fx.size.sigilSmall, glow = 0.6f, run = drawn) }
        Column(Modifier.weight(1f)) {
            FotText(step.text, color = if (step.state == StepState.FAILED) t.colors.warning else t.colors.textPrimary, style = t.type.label)
            FotText(detail, color = t.colors.textMuted, style = t.type.caption, modifier = Modifier.testTag(testTag))
        }
    }
}
