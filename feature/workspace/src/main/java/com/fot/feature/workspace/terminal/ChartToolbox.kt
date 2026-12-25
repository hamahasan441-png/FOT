package com.fot.feature.workspace.terminal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fot.core.charts.engine.ChartMode
import com.fot.core.charts.engine.ChartPaneLayout
import com.fot.core.charts.engine.ChartType
import com.fot.core.charts.template.ChartLayers
import com.fot.core.charts.template.ReadingMode
import com.fot.core.common.format.PriceFormatter
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotTabs
import com.fot.core.designsystem.fx.fotBar
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.theme.FotWidthClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.ChartDatasets

/** The parts of the toolbox of the chart. */
enum class ChartToolboxTab(val label: String) { MARKET("Market"), VIEW("View"), LAYERS("Layers"), PANELS("Panels"), MORE("More") }

/** Everything that the chart can do and does not need all the time. It opens under the bar of the chart and closes again. */
@Composable
internal fun ChartToolbox(
    controller: TerminalController,
    tab: ChartToolboxTab,
    onOpenTemplates: () -> Unit,
    onOpenStrategyBuilder: () -> Unit,
    onOpenMasterAi: (() -> Unit)?,
    onOpenInstitutionalTerminal: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val t = FotTheme.tokens
    Column(modifier.fillMaxWidth().fotBar(lineAtBottom = true).testTag("terminal_toolbox")) {
        FotTabs(ChartToolboxTab.entries.map { it.label }, tab.ordinal, { controller.toolbox = ChartToolboxTab.entries[it] }, testTagPrefix = "terminal_toolbox_tab")
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = t.space.space2, vertical = t.space.space2),
            verticalArrangement = Arrangement.spacedBy(t.space.space2),
        ) {
            when (tab) {
                ChartToolboxTab.MARKET -> MarketTools(controller)
                ChartToolboxTab.VIEW -> ViewTools(controller)
                ChartToolboxTab.LAYERS -> LayerTools(controller)
                ChartToolboxTab.PANELS -> PanelTools(controller)
                ChartToolboxTab.MORE -> MoreTools(controller, onOpenTemplates, onOpenStrategyBuilder, onOpenMasterAi, onOpenInstitutionalTerminal)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Tools(label: String, content: @Composable () -> Unit) {
    val t = FotTheme.tokens
    Column(verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
        Text(label, color = t.colors.textMuted, style = t.type.caption)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(t.space.space1), verticalArrangement = Arrangement.spacedBy(t.space.space1), itemVerticalAlignment = Alignment.CenterVertically) { content() }
    }
}

@Composable
private fun Act(text: String, tag: String, primary: Boolean = false, onClick: () -> Unit) =
    FotButton(text, onClick, variant = if (primary) FotButtonVariant.PRIMARY else FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = tag)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MarketTools(controller: TerminalController) {
    val pane = controller.state.activePane()
    Tools("Bar size") {
        Timeframe.entries.forEach { tf -> FotFilterChip(tf.label, pane.timeframeLabel == tf.label, { controller.updateActivePane(timeframeLabel = tf.label) }, testTag = "terminal_tf_${tf.label}") }
    }
    Tools("Market") {
        controller.instruments.forEach { inst ->
            FotFilterChip(
                text = if (ChartDatasets.datasetId(inst.id.value) != null) inst.displayName else inst.symbol,
                selected = pane.instrumentId == inst.id.value,
                onClick = { controller.updateActivePane(instrumentId = inst.id.value) },
                testTag = "terminal_symbol_${inst.id.value}",
            )
        }
    }
    val snapshot = controller.snapshotFor(pane)
    val instrument = controller.instrumentFor(pane)
    val quote = snapshot.quote
    Column(Modifier.fillMaxWidth()) {
        HeaderFact("Asset", "${instrument.assetClass.label} · ${instrument.displayName}")
        HeaderFact("Connection", snapshot.connectionState.name.lowercase().replace('_', ' '))
        HeaderFact("Freshness", "${snapshot.quality?.freshness?.label ?: "UNKNOWN"} · ${snapshot.asOfLabel}", Modifier.testTag("terminal_freshness"))
        HeaderFact("Spread", if (quote != null) PriceFormatter.text(quote.ask - quote.bid) else "n/a — feed has no bid/ask", Modifier.testTag("terminal_spread"))
        HeaderFact("Session", sessionLabel(snapshot.asOfLabel, snapshot.isSynthetic), Modifier.testTag("terminal_session"))
        HeaderFact("Live data", snapshot.liveStatusLabel, Modifier.testTag("terminal_live_status"))
    }
}

@Composable
private fun ViewTools(controller: TerminalController) {
    val state = controller.state
    val pane = state.activePane()
    val index = state.activePaneIndex
    val bars = controller.candlesFor(index, pane).size
    Tools("Chart type") {
        ChartType.entries.forEach { type -> FotFilterChip(type.label, pane.chartType == type, { controller.updateActivePane(chartType = type) }, testTag = "terminal_chart_type_${type.name}") }
    }
    Tools("Charts side by side") {
        ChartPaneLayout.entries.forEach { layout ->
            FotFilterChip(
                text = when (layout) {
                    ChartPaneLayout.SINGLE -> "1"
                    ChartPaneLayout.TWO_VERTICAL -> "2V"
                    ChartPaneLayout.TWO_HORIZONTAL -> "2H"
                    ChartPaneLayout.THREE -> "3"
                    ChartPaneLayout.FOUR -> "4"
                },
                selected = state.layout == layout,
                onClick = { controller.setLayout(layout) },
                testTag = "terminal_layout_${layout.name}",
            )
        }
    }
    Tools("Bars and prices in view") {
        Act("−", "terminal_zoom_out") { controller.zoomViewport(index, pane, bars, 1.25) }
        Text("${controller.viewportFor(index, pane, bars).visibleCount} bars", color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption, modifier = Modifier.testTag("terminal_visible_bars"))
        Act("+", "terminal_zoom_in") { controller.zoomViewport(index, pane, bars, 0.8) }
        Act("Reset view", "terminal_zoom_reset") { controller.resetViewport(index, pane, bars) }
        Act("Price −", "terminal_price_zoom_out") { controller.adjustPriceStretch(0.25f) }
        Act("Price +", "terminal_price_zoom_in") { controller.adjustPriceStretch(-0.25f) }
        Act(if (controller.tableMode) "Show chart" else "Table view", "terminal_table_toggle") { controller.toggleTableMode() }
    }
}

/** What the chart shows, from top to bottom. */
@Composable
private fun LayerTools(controller: TerminalController) {
    Tools("Reading of the engines") {
        ReadingMode.entries.forEach { m -> FotFilterChip(m.label, controller.readings.mode == m, { controller.readings.choose(m) }, testTag = "terminal_reading_${m.name}") }
    }
    Column(Modifier.fillMaxWidth().testTag("terminal_layers_panel")) {
        controller.shownLayers.forEachIndexed { index, layerId ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                FotFilterChip(ChartLayers.labels[layerId] ?: layerId, controller.isLayerVisible(layerId), { controller.toggleLayer(layerId) }, testTag = "terminal_layer_$layerId")
                Spacer(Modifier.width(FotTheme.tokens.space.space1))
                FotButton("↑", { controller.moveLayer(layerId, true) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, enabled = index > 0, testTag = "terminal_layer_up_$layerId")
                FotButton("↓", { controller.moveLayer(layerId, false) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, enabled = index < controller.shownLayers.lastIndex, testTag = "terminal_layer_down_$layerId")
            }
        }
    }
}

/** Evidence views beside the chart. In Focus mode one panel stands below the chart, in Workspace mode panels stand around it. */
@Composable
private fun PanelTools(controller: TerminalController) = BoxWithConstraints {
    val compact = FotWidthClass.forWidth(maxWidth) == FotWidthClass.COMPACT
    val workspace = controller.workspace
    Column(verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space2)) {
        Tools("Arrangement") {
            FotFilterChip("Focus", controller.state.mode == ChartMode.FOCUS, { controller.setMode(ChartMode.FOCUS) }, testTag = "terminal_mode_focus")
            FotFilterChip("Workspace", controller.state.mode == ChartMode.WORKSPACE, { controller.setMode(ChartMode.WORKSPACE) }, testTag = "terminal_mode_workspace")
        }
        when {
            controller.state.mode == ChartMode.FOCUS -> Tools("Panel below the chart") {
                listOf("WATCHLIST", "INDICATORS", "STRATEGIES", "SMC", "AI_INTELLIGENCE", "ORDER_FLOW", "TRADE_PLANNING", "RISK_MONITOR").forEach { id ->
                    FotFilterChip(panelLabel(id), controller.focusPanel == id, { controller.focusPanel = if (controller.focusPanel == id) null else id; controller.toolbox = null }, testTag = "terminal_focus_panel_$id")
                }
            }
            compact -> Tools("Panel below the chart") {
                ChartLayers.panelIds.filter { it != "NONE" }.forEach { id ->
                    val open = controller.compactPanelOpen && controller.compactPanel == id
                    FotFilterChip(panelLabel(id).take(14), open, { controller.compactPanel = id; controller.compactPanelOpen = !open; controller.toolbox = null }, testTag = "workspace_panel_tab_$id")
                }
            }
            else -> {
                Tools("Left") {
                    listOf("WATCHLIST", "INDICATORS", "STRATEGIES", "SMC").forEach { id ->
                        FotFilterChip(panelLabel(id), !workspace.leftCollapsed && workspace.leftPanel == id, {
                            controller.updateWorkspace { if (!it.leftCollapsed && it.leftPanel == id) it.copy(leftCollapsed = true) else it.copy(leftPanel = id, leftCollapsed = false) }
                        }, testTag = "workspace_left_panel_$id")
                    }
                }
                Tools("Right") {
                    listOf("AI_INTELLIGENCE", "INDICATORS", "STRATEGIES", "SMC", "ORDER_FLOW", "TRADE_PLANNING", "VIRTUAL_POSITIONS", "RISK_MONITOR", "MARKET_EVENTS").forEach { id ->
                        FotFilterChip(panelLabel(id).take(16), !workspace.rightCollapsed && workspace.rightPanel == id, {
                            controller.updateWorkspace { if (!it.rightCollapsed && it.rightPanel == id) it.copy(rightCollapsed = true) else it.copy(rightPanel = id, rightCollapsed = false) }
                        }, testTag = "workspace_right_panel_$id")
                    }
                }
                Tools("Below") {
                    listOf("NONE", "INDICATORS", "STRATEGIES", "ORDER_FLOW", "SMC").forEach { id ->
                        FotFilterChip(panelLabel(id), !workspace.bottomCollapsed && workspace.bottomPanel == id, {
                            controller.updateWorkspace { if (it.bottomPanel == id && !it.bottomCollapsed) it.copy(bottomCollapsed = true) else it.copy(bottomPanel = id, bottomCollapsed = id == "NONE") }
                        }, testTag = "workspace_bottom_panel_$id")
                    }
                    Act("Wider or narrower panels", "workspace_panel_width_toggle") {
                        controller.updateWorkspace { it.copy(leftWidthDp = if (it.leftWidthDp > 220) 200 else 260, rightWidthDp = if (it.rightWidthDp > 320) 300 else 420) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MoreTools(controller: TerminalController, onOpenTemplates: () -> Unit, onOpenStrategyBuilder: () -> Unit, onOpenMasterAi: (() -> Unit)?, onOpenInstitutionalTerminal: (() -> Unit)?) {
    var choosingTime by remember { mutableStateOf(false) }
    val replays = controller.state.replayAsOfMs != null
    if (choosingTime) ReplayTimeDialog(controller) { choosingTime = false }
    Tools("Replay") {
        Act(if (replays) "End replay" else "Start replay", "terminal_replay_toggle", primary = replays) { controller.toggleReplay() }
        Act("Go to time", "terminal_replay_at") { choosingTime = true }
    }
    Tools("Template: ${controller.templateName()}") {
        Act("Templates", "terminal_open_templates") { controller.toolbox = null; onOpenTemplates() }
        Act("Strategy builder", "terminal_open_builder_top") { controller.toolbox = null; onOpenStrategyBuilder() }
    }
    if (onOpenMasterAi != null || onOpenInstitutionalTerminal != null) Tools("Open") {
        if (onOpenMasterAi != null) Act("Master AI", "terminal_open_quant_os") { controller.toolbox = null; onOpenMasterAi() }
        if (onOpenInstitutionalTerminal != null) Act("Order flow terminal", "terminal_open_institutional") { controller.toolbox = null; onOpenInstitutionalTerminal() }
    }
}

@Composable
private fun HeaderFact(label: String, value: String, modifier: Modifier = Modifier) {
    val colors = FotTheme.tokens.colors
    Text(
        "$label: $value",
        color = colors.textSecondary,
        style = FotTheme.tokens.type.caption,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

private fun sessionLabel(asOfLabel: String, synthetic: Boolean): String {
    // Fixture timestamp "15 Dec 2026 · 00:00 UTC" → 00:00 UTC falls in the Asia session window.
    val hour = runCatching {
        val regex = Regex("(\\d{2}):(\\d{2}) UTC")
        regex.find(asOfLabel)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    }.getOrDefault(0)
    val session = when (hour) {
        in 0..6 -> "Asia"
        in 7..11 -> "London"
        in 12..20 -> "New York"
        else -> "Off-hours"
    }
    return if (synthetic) "$session · synthetic 24h" else session
}
