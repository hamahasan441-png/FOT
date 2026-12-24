package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.fot.core.autonomous.live.AiVisualSettings
import com.fot.core.autonomous.live.CursorColors
import com.fot.core.autonomous.live.CursorCount
import com.fot.core.autonomous.live.ResearchPace
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.theme.FotTheme
import com.fot.feature.workspace.terminal.LiveResearch

/** What the chart shows while research runs. The engines do not know these choices, so no result depends on them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiVisualSection(research: LiveResearch, reduceMotion: Boolean, onReduceMotionChange: ((Boolean) -> Unit)?) {
    val t = FotTheme.tokens
    val s = research.settings
    var saved by remember { mutableStateOf(true) }
    fun change(next: AiVisualSettings) { saved = research.change(next) }

    @Composable fun choice(text: String, on: Boolean, tag: String, click: () -> Unit) = FotFilterChip(text, on, click, testTag = "visual_$tag")
    @Composable fun group(label: String, content: @Composable () -> Unit) {
        Text(label, style = t.type.label, color = t.colors.textSecondary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(t.space.space2), verticalArrangement = Arrangement.spacedBy(t.space.space1)) { content() }
    }

    FotPanelSection(title = "Research on the chart", style = FotPanelStyle.CARD, testTag = "ai_visual_settings",
        subtitle = "Everything on the chart comes from work that really runs. These choices change what you see, never a result.") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
            group("While research runs") {
                choice("Show it on the chart", s.liveView, "live") { change(s.copy(liveView = !s.liveView)) }
                if (!s.liveView) return@group
                choice("Open the chart by itself", s.openChart, "open_chart") { change(s.copy(openChart = !s.openChart)) }
                choice("Move the chart to the tested bars", s.camera, "camera") { change(s.copy(camera = !s.camera)) }
                choice("Clean up when it is over", s.cleanUp, "clean_up") { change(s.copy(cleanUp = !s.cleanUp)) }
            }
            if (s.liveView) {
                group("Show") {
                    choice("Trades", s.trades, "trades") { change(s.copy(trades = !s.trades)) }
                    choice("Walk-forward windows", s.windows, "windows") { change(s.copy(windows = !s.windows)) }
                    choice("Findings", s.findings, "findings") { change(s.copy(findings = !s.findings)) }
                }
                group("Cursors") {
                    choice("Show cursors", s.cursors, "cursors") { change(s.copy(cursors = !s.cursors)) }
                    if (s.cursors) CursorCount.entries.forEach { n -> choice(n.label, s.cursorCount == n, "cursor_count_${n.name}") { change(s.copy(cursorCount = n)) } }
                }
                if (s.cursors) group("Colours of the cursors") {
                    CursorColors.entries.forEach { c -> choice(c.label, s.cursorColors == c, "cursor_colors_${c.name}") { change(s.copy(cursorColors = c)) } }
                }
                group("Speed while you watch") {
                    ResearchPace.entries.forEach { p -> choice(p.label, s.pace == p, "pace_${p.name}") { change(s.copy(pace = p)) } }
                }
                Text("Turbo never waits for the chart. Every speed gives the same result, and research that nobody watches always runs at full speed.", style = t.type.caption, color = t.colors.textMuted)
            }
            if (onReduceMotionChange != null) group("Movement") {
                choice("Reduce motion", reduceMotion, "reduce_motion") { onReduceMotionChange(!reduceMotion) }
            }
            if (!saved) FotNotice("This choice could not be saved. It counts until the app ends.", tone = t.colors.warning)
        }
    }
}
