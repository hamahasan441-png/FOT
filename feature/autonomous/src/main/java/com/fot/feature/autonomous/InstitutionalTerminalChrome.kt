package com.fot.feature.autonomous

import com.fot.core.designsystem.components.FotDialog
import com.fot.core.designsystem.components.FotHairline
import com.fot.core.designsystem.components.FotIconButton
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotSheet
import com.fot.core.designsystem.components.FotStatusBar
import com.fot.core.designsystem.components.FotStatusItem
import com.fot.core.designsystem.components.FotText
import com.fot.core.common.format.EnumLabels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.key
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fot.core.charts.engine.ChartType
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.fx.fotBar
import com.fot.core.model.Timeframe
import com.fot.core.p23.quant.InstitutionalWorkspace
import com.fot.core.p23.quant.QuantDataQuality
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.ReplayStepReport
import java.util.Locale

@Composable
internal fun MobileBottomNav(controller: InstitutionalTerminalController, onMore: () -> Unit, onToggleChart: () -> Unit, chartExpanded: Boolean) {
    val primary = listOf(
        InstitutionalWorkspace.TRADING_FOCUS to "Focus",
        InstitutionalWorkspace.FOOTPRINT to "Footprint",
        InstitutionalWorkspace.ORDER_FLOW to "Flow",
        InstitutionalWorkspace.VOLUME_PROFILE to "Profile",
        InstitutionalWorkspace.BIG_TRADE to "BigTrade",
    )
    Column(Modifier.fillMaxWidth().fotBar(lineAtBottom = false)) {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            primary.forEach { (ws, label) ->
                val selected = controller.workspace == ws
                Column(
                    Modifier.weight(1f).fillMaxHeight().clickable { controller.selectWorkspace(ws) }.semantics { contentDescription = "${ws.label} workspace" }.testTag("mobile_ws_${ws.tag}"),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Box(Modifier.width(18.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(if (selected) T.colors.accent else Color.Transparent))
                    Spacer(Modifier.height(5.dp))
                    FotText(label, color = if (selected) T.colors.accent else T.colors.textSecondary, style = T.type.caption, maxLines = 1)
                }
            }
            Column(
                Modifier.weight(1f).fillMaxHeight().clickable(onClick = onMore).semantics { contentDescription = "More workspaces and panels" }.testTag("mobile_ws_more"),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Filled.MoreHoriz, null, tint = T.colors.textSecondary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.height(2.dp))
                FotText("More", color = T.colors.textSecondary, style = T.type.caption)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MobileMoreSheet(
    controller: InstitutionalTerminalController,
    onDismiss: () -> Unit,
    onOpenOverlays: () -> Unit,
    onOpenTemplates: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    FotSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth()) {
            FotText("WORKSPACES", color = T.colors.accent, style = T.type.section)
            Spacer(Modifier.height(6.dp))
            InstitutionalWorkspace.entries.toList().chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { ws ->
                        FotButton(ws.label, { controller.selectWorkspace(ws); onDismiss() }, Modifier.weight(1f), selected = controller.workspace == ws, testTag = "mobile_more_ws_${ws.tag}", size = FotButtonSize.COMPACT)
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(10.dp))
            FotHairline()
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FotButton("Overlays", onOpenOverlays, Modifier.weight(1f), size = FotButtonSize.COMPACT)
                FotButton("Templates", onOpenTemplates, Modifier.weight(1f), size = FotButtonSize.COMPACT)
                FotButton("Settings", onOpenSettings, Modifier.weight(1f), size = FotButtonSize.COMPACT)
            }
        }
    }
}

@Composable
internal fun BottomStatusBar(controller: InstitutionalTerminalController, step: ReplayStepReport, snapshot: com.fot.core.marketdata.SeriesSnapshot, quality: QuantDataQuality?) {
    FotStatusBar(
        listOf(
            FotStatusItem("FOT P2.3.1 · ${controller.currentTemplate().name}", FotTone.NEUTRAL, fill = true),
            FotStatusItem("DATA: ${snapshot.feedIdentity.displayName} · ${qualityLabel(quality)}", FotTone.WARNING),
            FotStatusItem("NO LIVE TRADING", FotTone.PRIMARY),
        ),
        testTag = "institutional_status_bar",
    )
}

// ------------------------------------------------------------------ dialogs

@Composable
internal fun WorkspaceDialog(controller: InstitutionalTerminalController, onDismiss: () -> Unit) {
    FotDialog("Workspaces", onDismiss) {
        InstitutionalWorkspace.entries.forEach { ws ->
            Surface(
                onClick = { controller.selectWorkspace(ws); onDismiss() },
                color = if (controller.workspace == ws) T.colors.accentSubtle else T.colors.surfaceRaised,
                shape = RoundedCornerShape(InstitutionalRadiiControl), border = BorderStroke(1.dp, T.colors.borderSubtle),
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("dialog_ws_${ws.tag}"),
            ) {
                Row(Modifier.padding(horizontal = 9.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FotText(ws.label, style = T.type.label, color = if (controller.workspace == ws) T.colors.accent else T.colors.textPrimary, modifier = Modifier.weight(1f))
                    FotText(if (controller.workspace == ws) "ACTIVE" else ws.tag.uppercase(Locale.US), style = T.type.numericDense, color = T.colors.textMuted)
                }
            }
        }
    }
}

@Composable
internal fun OverlaySettingsDialog(controller: InstitutionalTerminalController, onDismiss: () -> Unit) {
    var expandedLayer by remember { mutableStateOf<String?>(null) }
    var presetName by remember { mutableStateOf("") }
    FotDialog("Overlays & presets", onDismiss) {
        FotText("Per-layer enable, opacity, colour, thickness, presets, reset and persistence. Saved in the institutional preferences file only; existing chart templates are untouched.", color = T.colors.textSecondary, style = T.type.numericDense)
        Spacer(Modifier.height(6.dp))
        controller.overlays.forEach { style ->
            Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).clip(RoundedCornerShape(2.dp)).background(parseHex(style.colorHex, T.colors.accent)))
                    Spacer(Modifier.width(6.dp))
                    Surface(onClick = { expandedLayer = if (expandedLayer == style.layerId) null else style.layerId }, color = Color.Transparent, modifier = Modifier.weight(1f).testTag("overlay_row_${style.layerId}")) {
                        FotText(style.label, style = T.type.label, modifier = Modifier.padding(vertical = 5.dp))
                    }
                    FotButton(if (style.enabled) "ON" else "OFF", { controller.toggleOverlay(style.layerId) }, selected = style.enabled, testTag = "dialog_toggle_${style.layerId}", size = FotButtonSize.COMPACT)
                    Spacer(Modifier.width(4.dp))
                    FotButton("EDIT", { expandedLayer = if (expandedLayer == style.layerId) null else style.layerId }, selected = expandedLayer == style.layerId, testTag = "dialog_edit_${style.layerId}", size = FotButtonSize.COMPACT)
                }
                if (expandedLayer == style.layerId) {
                    Column(Modifier.fillMaxWidth().padding(start = 15.dp, top = 2.dp, bottom = 4.dp).clip(RoundedCornerShape(InstitutionalRadiiControl)).background(T.colors.surfaceRaised).padding(7.dp)) {
                        FotText("Opacity ${String.format(Locale.US, "%.2f", style.opacity)}", style = T.type.numericDense, color = T.colors.textSecondary)
                        Slider(
                            value = style.opacity, onValueChange = { v -> controller.updateOverlay(style.layerId) { it.copy(opacity = v) } },
                            valueRange = 0.05f..1f, modifier = Modifier.height(28.dp).testTag("overlay_opacity_${style.layerId}"),
                        )
                        FotText("Colour preset", style = T.type.numericDense, color = T.colors.textSecondary)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf("default", "high-contrast", "fot-gold", "emerald", "crimson", "slate").forEach { p ->
                                FotButton(p, { controller.setOverlayPreset(style.layerId, p) }, selected = style.presetId == p, testTag = "overlay_colour_${style.layerId}_$p", size = FotButtonSize.COMPACT)
                            }
                        }
                        FotText("Thickness ${String.format(Locale.US, "%.1f", style.thicknessDp)} dp", style = T.type.numericDense, color = T.colors.textSecondary)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            FotButton("−", { controller.updateOverlay(style.layerId) { it.copy(thicknessDp = it.thicknessDp - 0.5f) } }, testTag = "overlay_thin_${style.layerId}", size = FotButtonSize.COMPACT)
                            FotButton("+", { controller.updateOverlay(style.layerId) { it.copy(thicknessDp = it.thicknessDp + 0.5f) } }, testTag = "overlay_thick_${style.layerId}", size = FotButtonSize.COMPACT)
                            Spacer(Modifier.weight(1f))
                            FotButton("RESET LAYER", { controller.resetOverlay(style.layerId) }, testTag = "overlay_reset_${style.layerId}", size = FotButtonSize.COMPACT)
                        }
                        if (style.settings.isNotEmpty()) {
                            Spacer(Modifier.height(3.dp))
                            FotText(style.settings.entries.joinToString(" · ") { "${it.key}=${it.value}" }.take(220), color = T.colors.textMuted, style = T.type.numericDense)
                        }
                    }
                }
                FotHairline()
            }
        }
        Spacer(Modifier.height(8.dp))
        FotText("USER PRESETS", color = T.colors.accent, style = T.type.caption)
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            androidx.compose.material3.OutlinedTextField(
                value = presetName, onValueChange = { if (it.length <= 28) presetName = it },
                singleLine = true, modifier = Modifier.weight(1f).testTag("overlay_preset_name"),
                textStyle = T.type.label.copy(color = T.colors.textPrimary),
                label = { FotText("Preset name", style = T.type.numericDense, color = T.colors.textSecondary) },
            )
            FotButton("SAVE", {
                if (controller.savePreset(presetName)) presetName = ""
            }, testTag = "overlay_preset_save", size = FotButtonSize.COMPACT)
        }
        controller.presetNames().forEach { name ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                FotText(name, style = T.type.label, modifier = Modifier.weight(1f))
                FotButton("APPLY", { controller.applyPreset(name) }, testTag = "overlay_preset_apply_$name", size = FotButtonSize.COMPACT)
                Spacer(Modifier.width(4.dp))
                FotIconButton(Icons.Filled.Delete, "Delete preset $name", { controller.deletePreset(name) }, modifier = Modifier.size(28.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FotButton("RESET ALL LAYERS", { controller.resetAllOverlays() }, testTag = "overlay_reset_all", size = FotButtonSize.COMPACT)
            FotButton("APPLY TEMPLATE DEFAULTS", { controller.applyTemplateDefaultsReset() }, testTag = "overlay_template_defaults", size = FotButtonSize.COMPACT)
        }
    }
}

@Composable
internal fun TemplateDialog(controller: InstitutionalTerminalController, onDismiss: () -> Unit) {
    FotDialog("Adaptive Dual-HVN + Big Trade Pro · templates", onDismiss) {
        FotText("Six P2.3.1 templates (Crypto, Forex, Proxy, Conservative, Balanced, Research). Applying preserves your customised overlay styles and never modifies existing FOT chart templates or saved layouts.", color = T.colors.textSecondary, style = T.type.numericDense)
        Spacer(Modifier.height(6.dp))
        controller.templates().forEach { tpl ->
            val selected = tpl.id == controller.templateId
            Surface(
                onClick = { controller.selectTemplate(tpl.id); onDismiss() },
                color = if (selected) T.colors.accentSubtle else T.colors.surfaceRaised,
                shape = RoundedCornerShape(InstitutionalRadiiControl), border = BorderStroke(1.dp, if (selected) T.colors.accent else T.colors.borderSubtle),
                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).testTag("template_${tpl.id}"),
            ) {
                Column(Modifier.padding(9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        FotText(tpl.name, style = T.type.label, color = if (selected) T.colors.accent else T.colors.textPrimary, modifier = Modifier.weight(1f))
                        FotBadge(EnumLabels.label(tpl.market), if (tpl.market == QuantMarketType.CRYPTO) FotTone.INFO else FotTone.NEUTRAL)
                        FotBadge(tpl.profilePreset, FotTone.NEUTRAL)
                    }
                    Spacer(Modifier.height(2.dp))
                    FotText(tpl.description, color = T.colors.textSecondary, style = T.type.numericDense)
                    FotText("Session: ${tpl.sessionDefinition.name} · Expected Big Trade: ${EnumLabels.label(tpl.expectedBigTradeMode)} · ${tpl.executionMode}", color = T.colors.textMuted, style = T.type.numericDense)
                    tpl.notes.take(1).forEach { FotText("• $it", color = T.colors.textMuted, style = T.type.numericDense) }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        FotText("Active template uses the live instrument selected in the top bar for market type/symbol; profile and overlay settings come from the template. User overlay customisations are preserved.", color = T.colors.textMuted, style = T.type.numericDense)
    }
}

@Composable
internal fun TerminalSettingsDialog(controller: InstitutionalTerminalController, onDismiss: () -> Unit) {
    FotDialog("Terminal settings", onDismiss) {
        FotText("PANEL WIDTH ${controller.rightPanelWidthDp.toInt()} dp", color = T.colors.accent, style = T.type.caption)
        Slider(
            value = controller.rightPanelWidthDp, onValueChange = { controller.updateRightPanelWidthDp(it) },
            valueRange = 248f..420f, modifier = Modifier.fillMaxWidth().testTag("settings_panel_width"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FotButton("RESET WIDTH 316", { controller.updateRightPanelWidthDp(316f) }, size = FotButtonSize.COMPACT)
            FotButton(if (controller.rightPanelCollapsed) "SHOW PANEL" else "HIDE PANEL", { controller.toggleRightPanel() }, testTag = "settings_toggle_panel", size = FotButtonSize.COMPACT)
        }
        Spacer(Modifier.height(8.dp))
        FotHairline()
        FotText("CHART TYPE", color = T.colors.accent, style = T.type.caption, modifier = Modifier.padding(top = 6.dp, bottom = 3.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val currentType = controller.terminal.state.activePane().chartType
            ChartType.entries.forEach { type ->
                FotButton(type.label, {
                    controller.terminal.updateActivePane(chartType = type)
                }, selected = currentType == type, testTag = "settings_chart_type_${type.name}", size = FotButtonSize.COMPACT)
            }
        }
        Spacer(Modifier.height(8.dp))
        FotHairline()
        FotText("TIMEFRAMES", color = T.colors.accent, style = T.type.caption, modifier = Modifier.padding(top = 6.dp, bottom = 3.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val currentTf = controller.terminal.state.activePane().timeframeLabel
            Timeframe.entries.forEach { tf ->
                FotButton(tf.label, { controller.terminal.updateActivePane(timeframeLabel = tf.label) }, selected = currentTf == tf.label, size = FotButtonSize.COMPACT)
            }
        }
        Spacer(Modifier.height(8.dp))
        FotHairline()
        FotText("PERSISTENCE & SAFETY", color = T.colors.accent, style = T.type.caption, modifier = Modifier.padding(top = 6.dp, bottom = 3.dp))
        FotKeyValueRow("Workspace persisted", EnumLabels.label(controller.workspace))
        FotKeyValueRow("Template persisted", controller.templateId, mono = false)
        FotKeyValueRow("Custom overlays", if (controller.isUsingSavedOverrides()) "YES — preserved across template switches" else "NO — template defaults", mono = false)
        FotKeyValueRow("Config file", "p2_3_1/institutional_terminal.properties (own file only)", mono = false)
        FotText("Existing chart templates, layouts, signals, and paper history are never overwritten. Reduced-motion is respected through the system animator duration scale.", color = T.colors.textMuted, style = T.type.numericDense)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FotButton("RESET ALL OVERLAYS", { controller.resetAllOverlays() }, testTag = "settings_reset_overlays", size = FotButtonSize.COMPACT)
        }
    }
}
