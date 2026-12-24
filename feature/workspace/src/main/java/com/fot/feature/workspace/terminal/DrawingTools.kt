package com.fot.feature.workspace.terminal

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotToolTile
import com.fot.core.designsystem.components.FotVerticalDivider
import com.fot.core.designsystem.fx.FotSigil
import com.fot.core.designsystem.fx.fotBar
import com.fot.core.designsystem.theme.FotTheme

/** A name that fits on a tile. The full name goes to the screen reader and to the hint. */
internal fun DrawingTool.short(): String = when (this) {
    DrawingTool.HORIZONTAL_LINE -> "Level"
    DrawingTool.VERTICAL_LINE -> "Time"
    DrawingTool.TRENDLINE -> "Trend"
    DrawingTool.EXTENDED_LINE -> "Extended"
    DrawingTool.RAY -> "Ray"
    DrawingTool.PATH -> "Path"
    DrawingTool.PARALLEL_CHANNEL -> "Channel"
    DrawingTool.RECTANGLE -> "Box"
    DrawingTool.PRICE_ZONE -> "Zone"
    DrawingTool.FIBONACCI_RETRACEMENT -> "Fib levels"
    DrawingTool.FIBONACCI_EXTENSION -> "Fib targets"
    DrawingTool.FIBONACCI_FAN -> "Fib fan"
    DrawingTool.TEXT_ANNOTATION -> "Text"
    DrawingTool.LONG_POSITION -> "Long"
    DrawingTool.SHORT_POSITION -> "Short"
    DrawingTool.MEASUREMENT -> "Measure"
}

/** One drawing tool. A second tap puts it away. */
@Composable
private fun DrawingTile(controller: TerminalController, tool: DrawingTool, testTag: String, onPick: () -> Unit = {}) {
    val chosen = controller.state.activeDrawingTool == tool.name
    FotToolTile(FotSigil.of(tool), tool.short(), chosen, onClick = { controller.setDrawingTool(if (chosen) null else tool); onPick() }, description = tool.label, testTag = testTag)
}

/** All drawing tools in one menu, for a chart without the tool bar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DrawingToolMenu(controller: TerminalController, expanded: Boolean, onClose: () -> Unit) {
    val t = FotTheme.tokens
    val pane = controller.state.activePaneIndex
    val selected = controller.drawingById(pane, controller.state.selectedDrawingId)
    DropdownMenu(expanded = expanded, onDismissRequest = onClose, containerColor = t.colors.surfaceRaised, modifier = Modifier.testTag("chart_draw_menu")) {
        Column(Modifier.widthIn(max = t.fx.size.stageMaxWidth).padding(horizontal = t.space.space4), verticalArrangement = Arrangement.spacedBy(t.space.space3)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(t.space.space2), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
                DrawingTool.entries.forEach { DrawingTile(controller, it, "chart_draw_${it.name}", onClose) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
                FotButton("Undo", onClick = { controller.undoDrawing(pane) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "chart_draw_undo")
                FotButton("Redo", onClick = { controller.redoDrawing(pane) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "chart_draw_redo")
                if (selected != null) FotButton("Delete ${selected.tool.short().lowercase()}", onClick = { controller.deleteSelectedDrawing(pane); onClose() }, enabled = !selected.locked, variant = FotButtonVariant.DESTRUCTIVE, size = FotButtonSize.SMALL, testTag = "chart_draw_delete")
            }
        }
    }
}

@Composable
internal fun DrawingToolbar(controller: TerminalController, onClose: () -> Unit) {
    val colors = FotTheme.tokens.colors
    val space = FotTheme.tokens.space
    val paneIndex = controller.state.activePaneIndex
    val selected = controller.drawingById(paneIndex, controller.state.selectedDrawingId)
    var labelDraft by remember(selected?.id) { mutableStateOf(selected?.label ?: "") }
    val activeTool = controller.state.activeDrawingTool?.let { name -> DrawingTool.entries.firstOrNull { it.name == name } }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fotBar(lineAtBottom = true)
            .padding(horizontal = space.space3, vertical = space.space2)
            .testTag("terminal_drawing_toolbar"),
        verticalArrangement = Arrangement.spacedBy(space.space2),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(space.space2),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DrawingTool.entries.groupBy { it.category }.values.forEachIndexed { i, family ->
                if (i > 0) FotVerticalDivider(space.space6)
                family.forEach { DrawingTile(controller, it, "terminal_drawing_tool_${it.name}") }
            }
            FotVerticalDivider(space.space6)
            FotButton(text = "Undo", onClick = { controller.undoDrawing(paneIndex) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "terminal_drawing_undo")
            FotButton(text = "Redo", onClick = { controller.redoDrawing(paneIndex) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "terminal_drawing_redo")
            FotButton(text = "Close tools", onClick = onClose, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "terminal_drawing_close")
        }
        val tool = activeTool
        if (tool != null) {
            Text(
                (if (tool.maxAnchors > tool.requiredAnchors) "Tap the chart for every corner of the ${tool.label.lowercase()}, up to ${tool.maxAnchors}. Tap the last corner again to end it."
                else "Tap the chart to place ${tool.requiredAnchors} anchor(s) for ${tool.label}.") + " Anchors are stored as UTC time + price and stay fixed while zooming or scrolling.",
                color = colors.warning,
                style = FotTheme.tokens.type.caption,
                modifier = Modifier.testTag("terminal_drawing_hint"),
            )
        }
        if (selected != null) {
            Text(
                "Selected: ${selected.tool.label} · anchors ${selected.anchors.size} · ${if (selected.locked) "LOCKED" else "editable"}${if (selected.hidden) " · hidden" else ""}",
                color = colors.textPrimary,
                style = FotTheme.tokens.type.caption,
                modifier = Modifier.testTag("terminal_drawing_selected"),
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(space.space2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FotButton(text = "← bar", onClick = { controller.nudgeSelectedDrawing(paneIndex, -1, 0) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "drawing_move_left", enabled = !selected.locked)
                FotButton(text = "bar →", onClick = { controller.nudgeSelectedDrawing(paneIndex, 1, 0) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "drawing_move_right", enabled = !selected.locked)
                FotButton(text = "price ↑", onClick = { controller.nudgeSelectedDrawing(paneIndex, 0, 1) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "drawing_move_up", enabled = !selected.locked)
                FotButton(text = "price ↓", onClick = { controller.nudgeSelectedDrawing(paneIndex, 0, -1) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "drawing_move_down", enabled = !selected.locked)
                if (selected.anchors.size > 1) {
                    Text("Resize anchor 2:", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                    FotButton(text = "−time", onClick = { controller.nudgeSelectedAnchor(paneIndex, 1, -1, 0) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "drawing_resize_time_dec", enabled = !selected.locked)
                    FotButton(text = "+time", onClick = { controller.nudgeSelectedAnchor(paneIndex, 1, 1, 0) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "drawing_resize_time_inc", enabled = !selected.locked)
                    FotButton(text = "−price", onClick = { controller.nudgeSelectedAnchor(paneIndex, 1, 0, -1) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "drawing_resize_price_dec", enabled = !selected.locked)
                    FotButton(text = "+price", onClick = { controller.nudgeSelectedAnchor(paneIndex, 1, 0, 1) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "drawing_resize_price_inc", enabled = !selected.locked)
                }
                FotButton(text = if (selected.locked) "Unlock" else "Lock", onClick = { controller.toggleSelectedLock(paneIndex) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "drawing_toggle_lock")
                FotButton(text = if (selected.hidden) "Show" else "Hide", onClick = { controller.toggleSelectedHidden(paneIndex) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "drawing_toggle_hidden")
                FotButton(text = "Colour", onClick = { controller.cycleSelectedDrawingColor(paneIndex) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "drawing_cycle_colour", enabled = !selected.locked)
                FotButton(text = "Duplicate", onClick = { controller.duplicateSelectedDrawing(paneIndex) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "drawing_duplicate")
                FotButton(text = "Delete", onClick = { controller.deleteSelectedDrawing(paneIndex) }, variant = FotButtonVariant.DESTRUCTIVE, size = FotButtonSize.SMALL, testTag = "drawing_delete", enabled = !selected.locked)
                // V5 C03: research evidence on an annotation (Run Card, experiment, hypothesis or ledger claim).
                if (selected.evidenceRef != null) {
                    FotButton(text = "Open evidence", onClick = { controller.openEvidence(paneIndex, selected.id) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "drawing_open_evidence")
                    FotButton(text = "Unlink", onClick = { controller.unlinkEvidence(paneIndex, selected.id) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "drawing_unlink_evidence", enabled = !selected.locked)
                } else {
                    FotButton(text = "Link evidence", onClick = { controller.evidenceLinkDrawingId = selected.id }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "drawing_link_evidence", enabled = !selected.locked)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space.space2)) {
                FotTextField(
                    value = labelDraft,
                    onValueChange = { labelDraft = it.take(64) },
                    label = "Drawing label",
                    modifier = Modifier.weight(1f),
                    enabled = !selected.locked,
                    testTag = "drawing_label_input",
                )
                FotButton(
                    text = "Set label",
                    onClick = { controller.setSelectedDrawingLabel(paneIndex, labelDraft) },
                    variant = FotButtonVariant.SECONDARY,
                    size = FotButtonSize.SMALL,
                    enabled = !selected.locked,
                    testTag = "drawing_label_apply",
                )
            }
        } else {
            Text("Tap a drawing on the chart to select, move, resize, style, lock, hide, duplicate or delete it. Drawings are saved per group and restored on restart.", color = colors.textMuted, style = FotTheme.tokens.type.caption)
        }
    }
}
