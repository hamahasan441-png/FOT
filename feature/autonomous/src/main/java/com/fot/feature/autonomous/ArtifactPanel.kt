package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.agent.factory.ArtifactFactory
import com.fot.core.p23.agent.factory.ArtifactKind
import com.fot.core.p23.agent.factory.ArtifactState
import com.fot.core.p23.agent.knowledge.KnowledgePack
import com.fot.core.p23.agent.loop.EvidenceState

/** Formulas, indicators and steps that Master AI or the owner stored. Steps run again here without a model. [draw] says why a formula cannot be drawn, or null. */
@Composable
internal fun ArtifactPanel(tasks: MasterAiTasks, factory: ArtifactFactory, draw: (String) -> String?) {
    val colors = FotTheme.tokens.colors
    val small = FotTheme.tokens.type.caption
    val items = remember(tasks.artifactsRevision) { factory.all() }
    var drawn by remember { mutableStateOf(emptyMap<String, String>()) }
    FotPanelSection(style = FotPanelStyle.CARD, title = "Stored formulas, indicators and steps", subtitle = "Made from the tools of FOT, without code. Being stored says nothing about profit.") {
        Column(Modifier.fillMaxWidth().testTag("artifact_panel"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space2)) {
            factory.problem?.let { Text(it, style = small, color = colors.warning) }
            if (items.isEmpty()) Text("Nothing is stored yet. A task of Master AI can store something, or keep the steps of a finished task.", style = small, color = colors.textSecondary)
            for (a in items) Column(Modifier.fillMaxWidth().testTag("artifact_${a.id}")) {
                Text("${a.name} · version ${a.version}" + if (a.state == ArtifactState.RETIRED) " · retired" else "", style = FotTheme.tokens.type.bodyDense, color = if (a.state == ArtifactState.RETIRED) colors.textMuted else colors.textPrimary)
                Text("${a.kind.label} · ${a.purpose}", style = small, color = colors.textSecondary)
                Text(if (a.kind != ArtifactKind.WORKFLOW) a.formula else a.steps.withIndex().joinToString("\n") { (i, s) -> "${i + 1}. ${s.text}" }, style = small, color = colors.textPrimary)
                Text("Made by ${a.madeBy} on ${KnowledgePack.day(a.createdMs)}. Checked: ${a.checks.joinToString("; ")}.", style = small, color = colors.textMuted)
                QuantActionRow {
                    if (a.kind == ArtifactKind.WORKFLOW && a.state == ArtifactState.READY) FotButton("Run on this chart", onClick = { tasks.repeat(a) }, enabled = tasks.working == null, size = FotButtonSize.SMALL, testTag = "artifact_run_${a.id}")
                    if (a.kind != ArtifactKind.WORKFLOW && a.state == ArtifactState.READY) FotButton(drawn[a.id] ?: "Draw on the chart", onClick = { drawn = drawn + (a.id to (draw(a.formula) ?: "It is on the chart")) }, enabled = a.id !in drawn, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "artifact_draw_${a.id}")
                    if (tasks.working == a.id) FotButton("Stop", onClick = tasks::stopRepeat, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "artifact_stop_${a.id}")
                    FotButton(if (a.state == ArtifactState.READY) "Retire" else "Use again", onClick = { tasks.retire(a) }, enabled = tasks.working == null, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "artifact_retire_${a.id}")
                }
                tasks.repeat?.takeIf { it.of.id == a.id }?.let { r ->
                    Text("${r.market} · ${r.results.count { it.state == EvidenceState.OK }} of ${a.steps.size} steps ran" + if (r.finished) "" else " · running", style = small, color = colors.textSecondary, modifier = Modifier.testTag("artifact_result_${a.id}"))
                    r.results.forEach { e ->
                        Text("${e.id} · ${MasterAiTasks.line(e)} · ${if (e.state == EvidenceState.OK) "ran" else "failed"}", style = small, color = if (e.state == EvidenceState.OK) colors.textPrimary else colors.warning)
                        Text(e.output.take(1_500), style = small, color = colors.textSecondary)
                    }
                }
            }
        }
    }
}
