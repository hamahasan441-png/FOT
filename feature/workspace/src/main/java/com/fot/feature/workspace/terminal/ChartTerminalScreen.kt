package com.fot.feature.workspace.terminal

import com.fot.core.designsystem.components.FotVerticalDivider
import com.fot.core.designsystem.theme.FotWidthClass
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.charts.engine.ChartMode
import com.fot.core.charts.engine.ChartPaneLayout
import com.fot.core.charts.engine.ChartType
import com.fot.core.charts.template.ChartLayers
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.Timeframe

/**
 * Chart-first institutional terminal. Focus Mode and Workspace Mode share the same
 * [TerminalController] and therefore the same chart state (symbol, timeframe, layout, indicators,
 * overlays, replay, drawings, templates). The chart is the primary interaction surface; text
 * panels are optional dockable/collapsible evidence views around it.
 */
@Composable
fun ChartTerminalScreen(
    controller: TerminalController,
    modifier: Modifier = Modifier,
    onOpenTemplates: () -> Unit = {},
    onOpenStrategyBuilder: () -> Unit = {},
    onOpenCanonical: (String) -> Unit = {},
    onOpenQuantOs: (() -> Unit)? = null,
    onOpenInstitutionalTerminal: (() -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    val state = controller.state
    val pane = state.activePane()
    val snapshot = controller.snapshotFor(pane)
    val instrument = controller.instrumentFor(pane)
    var showLayers by remember { mutableStateOf(false) }
    var showDrawingTools by remember { mutableStateOf(false) }
    var focusPanel by remember { mutableStateOf<String?>(null) }
    var immersive by remember { mutableStateOf(false) }
    var compactPanel by remember { mutableStateOf("AI_INTELLIGENCE") }
    var compactPanelOpen by remember { mutableStateOf(true) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("chart_terminal_screen"),
    ) {
        if (!immersive) {
            // ---------------------------------------------------------------- global header
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .testTag("terminal_global_header"),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("FOT", color = colors.accent, style = FotTheme.tokens.type.body, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(6.dp))
                    FotFilterChip(
                        text = "Focus",
                        selected = state.mode == ChartMode.FOCUS,
                        onClick = { controller.setMode(ChartMode.FOCUS) },
                        testTag = "terminal_mode_focus",
                    )
                    Spacer(Modifier.width(3.dp))
                    FotFilterChip(
                        text = "Workspace",
                        selected = state.mode == ChartMode.WORKSPACE,
                        onClick = { controller.setMode(ChartMode.WORKSPACE) },
                        testTag = "terminal_mode_workspace",
                    )
                    Spacer(Modifier.weight(1f))
                    FotButton(
                        text = controller.templateName().take(22),
                        onClick = onOpenTemplates,
                        variant = FotButtonVariant.GHOST,
                        size = FotButtonSize.SMALL,
                        testTag = "terminal_template_button",
                    )
                    FotFilterChip(
                        text = "Immersive",
                        selected = immersive,
                        onClick = { immersive = true },
                        testTag = "terminal_immersive_toggle",
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SyntheticFixtures.instruments.forEach { inst ->
                        FotFilterChip(
                            text = inst.symbol,
                            selected = pane.instrumentId == inst.id.value,
                            onClick = { controller.updateActivePane(instrumentId = inst.id.value) },
                            testTag = "terminal_symbol_${inst.id.value}",
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Timeframe.entries.forEach { tf ->
                        FotFilterChip(
                            text = tf.label,
                            selected = pane.timeframeLabel == tf.label,
                            onClick = { controller.updateActivePane(timeframeLabel = tf.label) },
                            testTag = "terminal_tf_${tf.label}",
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FotBadge(
                        text = snapshot.statusBadge,
                        tone = FotTone.WARNING,
                        modifier = Modifier.testTag("terminal_feed_badge"),
                    )
                    HeaderFact("Asset", "${instrument.assetClass.label} · ${instrument.displayName}")
                    HeaderFact("Connection", snapshot.connectionState.name.lowercase().replace('_', ' '))
                    HeaderFact(
                        "Freshness",
                        "${snapshot.quality?.freshness?.label ?: "UNKNOWN"} · ${snapshot.asOfLabel}",
                        modifier = Modifier.testTag("terminal_freshness"),
                    )
                    val quote = snapshot.quote
                    HeaderFact(
                        "Spread",
                        if (quote != null) String.format(java.util.Locale.US, "%.5f", quote.ask - quote.bid) else "n/a — feed has no bid/ask",
                        modifier = Modifier.testTag("terminal_spread"),
                    )
                    HeaderFact("Session", syntheticSessionLabel(snapshot.asOfLabel), modifier = Modifier.testTag("terminal_session"))
                    HeaderFact("Live data", snapshot.liveStatusLabel, modifier = Modifier.testTag("terminal_live_status"))
                }
                controller.sessionWarning?.let { warning ->
                    Text(warning, color = colors.warning, style = FotTheme.tokens.type.caption, modifier = Modifier.testTag("terminal_session_warning"))
                }
            }

            // ---------------------------------------------------------------- toolbar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.canvas)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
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
                FotVerticalDivider(FotTheme.tokens.space.space5)
                val activeIndex = state.activePaneIndex
                val candlesCount = controller.candlesFor(activeIndex, pane).size
                val visibleCount = controller.viewportFor(activeIndex, pane, candlesCount).visibleCount
                FotButton(
                    text = "−",
                    onClick = { controller.zoomViewport(activeIndex, pane, candlesCount, 1.25) },
                    variant = FotButtonVariant.SECONDARY,
                    size = FotButtonSize.SMALL,
                    testTag = "terminal_zoom_out",
                )
                Text("$visibleCount bars", color = colors.textMuted, style = FotTheme.tokens.type.caption, modifier = Modifier.testTag("terminal_visible_bars"))
                FotButton(
                    text = "+",
                    onClick = { controller.zoomViewport(activeIndex, pane, candlesCount, 0.8) },
                    variant = FotButtonVariant.SECONDARY,
                    size = FotButtonSize.SMALL,
                    testTag = "terminal_zoom_in",
                )
                FotButton(
                    text = "Reset view",
                    onClick = { controller.resetViewport(activeIndex, pane, candlesCount) },
                    variant = FotButtonVariant.GHOST,
                    size = FotButtonSize.SMALL,
                    testTag = "terminal_zoom_reset",
                )
                FotButton(
                    text = "Price −",
                    onClick = { controller.adjustPriceStretch(0.25f) },
                    variant = FotButtonVariant.GHOST,
                    size = FotButtonSize.SMALL,
                    testTag = "terminal_price_zoom_out",
                )
                FotButton(
                    text = "Price +",
                    onClick = { controller.adjustPriceStretch(-0.25f) },
                    variant = FotButtonVariant.GHOST,
                    size = FotButtonSize.SMALL,
                    testTag = "terminal_price_zoom_in",
                )
                FotVerticalDivider(FotTheme.tokens.space.space5)
                FotButton(
                    text = if (state.replayIndex == null) "Replay" else "Exit replay",
                    onClick = { controller.toggleReplay() },
                    variant = if (state.replayIndex == null) FotButtonVariant.SECONDARY else FotButtonVariant.PRIMARY,
                    size = FotButtonSize.SMALL,
                    testTag = "terminal_replay_toggle",
                )
                if (state.replayIndex != null) {
                    FotButton(
                        text = "◀",
                        onClick = { controller.stepReplay(-1) },
                        variant = FotButtonVariant.SECONDARY,
                        size = FotButtonSize.SMALL,
                        testTag = "terminal_replay_back",
                    )
                    FotButton(
                        text = "▶",
                        onClick = { controller.stepReplay(1) },
                        variant = FotButtonVariant.SECONDARY,
                        size = FotButtonSize.SMALL,
                        testTag = "terminal_replay_forward",
                    )
                }
                FotButton(
                    text = if (controller.tableMode) "Show chart" else "Table view",
                    onClick = { controller.toggleTableMode() },
                    variant = FotButtonVariant.SECONDARY,
                    size = FotButtonSize.SMALL,
                    testTag = "terminal_table_toggle",
                )
                FotButton(
                    text = if (showLayers) "Hide layers" else "Layers",
                    onClick = { showLayers = !showLayers },
                    variant = if (showLayers) FotButtonVariant.PRIMARY else FotButtonVariant.SECONDARY,
                    size = FotButtonSize.SMALL,
                    testTag = "terminal_layers_toggle",
                )
                FotButton(
                    text = if (showDrawingTools) "Hide tools" else "Draw",
                    onClick = { showDrawingTools = !showDrawingTools },
                    variant = if (showDrawingTools) FotButtonVariant.PRIMARY else FotButtonVariant.SECONDARY,
                    size = FotButtonSize.SMALL,
                    testTag = "terminal_draw_toggle",
                )
                FotButton(
                    text = "Templates",
                    onClick = onOpenTemplates,
                    variant = FotButtonVariant.SECONDARY,
                    size = FotButtonSize.SMALL,
                    testTag = "terminal_open_templates",
                )
                FotButton(
                    text = "Strategy builder",
                    onClick = onOpenStrategyBuilder,
                    variant = FotButtonVariant.SECONDARY,
                    size = FotButtonSize.SMALL,
                    testTag = "terminal_open_builder_top",
                )
                if (onOpenQuantOs != null) {
                    FotButton(
                        text = "Quant OS",
                        onClick = onOpenQuantOs,
                        variant = FotButtonVariant.PRIMARY,
                        size = FotButtonSize.SMALL,
                        testTag = "terminal_open_quant_os",
                    )
                }
                if (onOpenInstitutionalTerminal != null) {
                    FotButton(
                        text = "Institutional",
                        onClick = onOpenInstitutionalTerminal,
                        variant = FotButtonVariant.PRIMARY,
                        size = FotButtonSize.SMALL,
                        testTag = "terminal_open_institutional",
                    )
                }
            }

            if (state.replayIndex != null) {
                Text(
                    controller.replayLabel(),
                    color = colors.warning,
                    style = FotTheme.tokens.type.caption,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.warning.copy(alpha = 0.10f))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                        .testTag("terminal_replay_banner"),
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().background(colors.surface).padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Immersive chart · ${pane.instrumentId} ${pane.timeframeLabel} · SYNTHETIC DEMO", color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.weight(1f))
                FotButton(
                    text = "Exit immersive",
                    onClick = { immersive = false },
                    variant = FotButtonVariant.SECONDARY,
                    size = FotButtonSize.SMALL,
                    testTag = "terminal_exit_immersive",
                )
            }
        }

        // ---------------------------------------------------------------- chart type chips
        if (!immersive) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Chart", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                ChartType.entries.forEach { type ->
                    FotFilterChip(
                        text = type.label,
                        selected = pane.chartType == type,
                        onClick = { controller.updateActivePane(chartType = type) },
                        testTag = "terminal_chart_type_${type.name}",
                    )
                }
            }
        }

        // ---------------------------------------------------------------- layers & drawing toolbars
        if (!immersive && showLayers) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .testTag("terminal_layers_panel"),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text("Chart layers · toggle visibility and reorder (top → bottom)", color = colors.textSecondary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    controller.layers.order.forEachIndexed { index, layerId ->
                        val visible = controller.isLayerVisible(layerId)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FotFilterChip(
                                text = ChartLayers.labels[layerId] ?: layerId,
                                selected = visible,
                                onClick = { controller.toggleLayer(layerId) },
                                testTag = "terminal_layer_$layerId",
                            )
                            Spacer(Modifier.width(4.dp))
                            FotButton(
                                text = "↑",
                                onClick = { controller.moveLayer(layerId, true) },
                                variant = FotButtonVariant.GHOST,
                                size = FotButtonSize.SMALL,
                                enabled = index > 0,
                                testTag = "terminal_layer_up_$layerId",
                            )
                            FotButton(
                                text = "↓",
                                onClick = { controller.moveLayer(layerId, false) },
                                variant = FotButtonVariant.GHOST,
                                size = FotButtonSize.SMALL,
                                enabled = index < controller.layers.order.lastIndex,
                                testTag = "terminal_layer_down_$layerId",
                            )
                        }
                    }
                }
            }
        }

        if (!immersive && showDrawingTools) {
            DrawingToolbar(controller, onClose = { showDrawingTools = false })
        }

        // ---------------------------------------------------------------- mode body
        if (state.mode == ChartMode.FOCUS || immersive) {
            Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                PaneGrid(controller, modifier = Modifier.weight(1f).fillMaxWidth())
                if (!immersive) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Panels", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                        listOf("WATCHLIST", "INDICATORS", "STRATEGIES", "SMC", "AI_INTELLIGENCE", "ORDER_FLOW", "TRADE_PLANNING", "RISK_MONITOR").forEach { id ->
                            FotFilterChip(
                                text = panelLabel(id),
                                selected = focusPanel == id,
                                onClick = { focusPanel = if (focusPanel == id) null else id },
                                testTag = "terminal_focus_panel_${id}",
                            )
                        }
                    }
                    val panel = focusPanel
                    if (panel != null) {
                        TerminalPanelHost(
                            panelId = panel,
                            controller = controller,
                            modifier = Modifier.fillMaxWidth().height(200.dp).border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp)),
                            onClose = { focusPanel = null },
                            onOpenStrategyBuilder = onOpenStrategyBuilder,
                            onOpenCanonical = onOpenCanonical,
                        )
                    }
                }
            }
        } else {
            WorkspaceBody(
                controller = controller,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                compactPanel = compactPanel,
                compactPanelOpen = compactPanelOpen,
                onCompactPanel = { compactPanel = it },
                onCompactPanelOpen = { compactPanelOpen = it },
                onOpenStrategyBuilder = onOpenStrategyBuilder,
                onOpenCanonical = onOpenCanonical,
            )
        }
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

private fun syntheticSessionLabel(asOfLabel: String): String {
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
    return "$session · synthetic 24h"
}

@Composable
private fun PaneGrid(controller: TerminalController, modifier: Modifier = Modifier) {
    val state = controller.state
    when (state.layout) {
        ChartPaneLayout.SINGLE -> FotChartPane(controller, 0, modifier = modifier.testTag("terminal_chart_grid_1"))
        ChartPaneLayout.TWO_VERTICAL -> Row(modifier = modifier.testTag("terminal_chart_grid_2v"), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            FotChartPane(controller, 0, modifier = Modifier.weight(1f).fillMaxHeight())
            FotChartPane(controller, 1, modifier = Modifier.weight(1f).fillMaxHeight())
        }
        ChartPaneLayout.TWO_HORIZONTAL -> Column(modifier = modifier.testTag("terminal_chart_grid_2h"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            FotChartPane(controller, 0, modifier = Modifier.weight(1f).fillMaxWidth())
            FotChartPane(controller, 1, modifier = Modifier.weight(1f).fillMaxWidth())
        }
        ChartPaneLayout.THREE -> Column(modifier = modifier.testTag("terminal_chart_grid_3"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            FotChartPane(controller, 0, modifier = Modifier.weight(1.15f).fillMaxWidth())
            Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                FotChartPane(controller, 1, modifier = Modifier.weight(1f).fillMaxHeight())
                FotChartPane(controller, 2, modifier = Modifier.weight(1f).fillMaxHeight())
            }
        }
        ChartPaneLayout.FOUR -> Column(modifier = modifier.testTag("terminal_chart_grid_4"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                FotChartPane(controller, 0, modifier = Modifier.weight(1f).fillMaxHeight())
                FotChartPane(controller, 1, modifier = Modifier.weight(1f).fillMaxHeight())
            }
            Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                FotChartPane(controller, 2, modifier = Modifier.weight(1f).fillMaxHeight())
                FotChartPane(controller, 3, modifier = Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun WorkspaceBody(
    controller: TerminalController,
    modifier: Modifier = Modifier,
    compactPanel: String,
    compactPanelOpen: Boolean,
    onCompactPanel: (String) -> Unit,
    onCompactPanelOpen: (Boolean) -> Unit,
    onOpenStrategyBuilder: () -> Unit,
    onOpenCanonical: (String) -> Unit,
) {
    val colors = FotTheme.tokens.colors
    val workspace = controller.workspace
    BoxWithConstraints(modifier = modifier) {
        val compact = FotWidthClass.forWidth(maxWidth) == FotWidthClass.COMPACT
        val compactPanelHeight = (maxHeight - 120.dp).coerceIn(0.dp, 210.dp)
        val showCompactPanel = compactPanelOpen && compactPanelHeight >= 48.dp
        if (compact) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChartLayers.panelIds.filter { it != "NONE" }.forEach { id ->
                        FotFilterChip(
                            text = panelLabel(id).take(14),
                            selected = compactPanelOpen && compactPanel == id,
                            onClick = {
                                if (compactPanel == id && compactPanelOpen) onCompactPanelOpen(false) else {
                                    onCompactPanel(id)
                                    onCompactPanelOpen(true)
                                }
                            },
                            testTag = "workspace_panel_tab_$id",
                        )
                    }
                }
                PaneGrid(controller, modifier = Modifier.weight(1f).fillMaxWidth())
                if (showCompactPanel) {
                    TerminalPanelHost(
                        panelId = compactPanel,
                        controller = controller,
                        modifier = Modifier.fillMaxWidth().height(compactPanelHeight).border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp)),
                        onClose = { onCompactPanelOpen(false) },
                        onOpenStrategyBuilder = onOpenStrategyBuilder,
                        onOpenCanonical = onOpenCanonical,
                    )
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Left", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                    listOf("WATCHLIST", "INDICATORS", "STRATEGIES", "SMC").forEach { id ->
                        FotFilterChip(
                            text = panelLabel(id),
                            selected = !workspace.leftCollapsed && workspace.leftPanel == id,
                            onClick = {
                                controller.updateWorkspace {
                                    if (!it.leftCollapsed && it.leftPanel == id) it.copy(leftCollapsed = true) else it.copy(leftPanel = id, leftCollapsed = false)
                                }
                            },
                            testTag = "workspace_left_panel_$id",
                        )
                    }
                    FotVerticalDivider(FotTheme.tokens.space.space5)
                    Text("Right", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                    listOf("AI_INTELLIGENCE", "INDICATORS", "STRATEGIES", "SMC", "ORDER_FLOW", "TRADE_PLANNING", "VIRTUAL_POSITIONS", "RISK_MONITOR", "MARKET_EVENTS").forEach { id ->
                        FotFilterChip(
                            text = panelLabel(id).take(16),
                            selected = !workspace.rightCollapsed && workspace.rightPanel == id,
                            onClick = {
                                controller.updateWorkspace {
                                    if (!it.rightCollapsed && it.rightPanel == id) it.copy(rightCollapsed = true) else it.copy(rightPanel = id, rightCollapsed = false)
                                }
                            },
                            testTag = "workspace_right_panel_$id",
                        )
                    }
                    FotVerticalDivider(FotTheme.tokens.space.space5)
                    Text("Bottom", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                    listOf("NONE", "INDICATORS", "STRATEGIES", "ORDER_FLOW", "SMC").forEach { id ->
                        FotFilterChip(
                            text = panelLabel(id),
                            selected = !workspace.bottomCollapsed && workspace.bottomPanel == id,
                            onClick = {
                                controller.updateWorkspace {
                                    if (it.bottomPanel == id && !it.bottomCollapsed) it.copy(bottomCollapsed = true) else it.copy(bottomPanel = id, bottomCollapsed = id == "NONE")
                                }
                            },
                            testTag = "workspace_bottom_panel_$id",
                        )
                    }
                    FotButton(
                        text = "Links",
                        onClick = {
                            controller.updateWorkspace {
                                it.copy(
                                    leftWidthDp = if (it.leftWidthDp > 220) 200 else 260,
                                    rightWidthDp = if (it.rightWidthDp > 320) 300 else 420,
                                )
                            }
                        },
                        variant = FotButtonVariant.GHOST,
                        size = FotButtonSize.SMALL,
                        testTag = "workspace_panel_width_toggle",
                    )
                }
                Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (!workspace.leftCollapsed && workspace.leftPanel != "NONE") {
                        TerminalPanelHost(
                            panelId = workspace.leftPanel,
                            controller = controller,
                            modifier = Modifier.width(workspace.leftWidthDp.dp).fillMaxHeight(),
                            onClose = { controller.updateWorkspace { it.copy(leftCollapsed = true) } },
                            onOpenStrategyBuilder = onOpenStrategyBuilder,
                            onOpenCanonical = onOpenCanonical,
                        )
                        Box(Modifier.width(1.dp).fillMaxHeight().background(colors.borderSubtle))
                    }
                    PaneGrid(controller, modifier = Modifier.weight(1f).fillMaxHeight())
                    if (!workspace.rightCollapsed && workspace.rightPanel != "NONE") {
                        Box(Modifier.width(1.dp).fillMaxHeight().background(colors.borderSubtle))
                        TerminalPanelHost(
                            panelId = workspace.rightPanel,
                            controller = controller,
                            modifier = Modifier.width(workspace.rightWidthDp.dp).fillMaxHeight(),
                            onClose = { controller.updateWorkspace { it.copy(rightCollapsed = true) } },
                            onOpenStrategyBuilder = onOpenStrategyBuilder,
                            onOpenCanonical = onOpenCanonical,
                        )
                    }
                }
                if (!workspace.bottomCollapsed && workspace.bottomPanel != "NONE") {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.borderSubtle))
                    TerminalPanelHost(
                        panelId = workspace.bottomPanel,
                        controller = controller,
                        modifier = Modifier.fillMaxWidth().height(170.dp),
                        onClose = { controller.updateWorkspace { it.copy(bottomCollapsed = true) } },
                        onOpenStrategyBuilder = onOpenStrategyBuilder,
                        onOpenCanonical = onOpenCanonical,
                    )
                }
            }
        }
    }
}

@Composable
private fun DrawingToolbar(controller: TerminalController, onClose: () -> Unit) {
    val colors = FotTheme.tokens.colors
    val paneIndex = controller.state.activePaneIndex
    val selected = controller.drawingById(paneIndex, controller.state.selectedDrawingId)
    var labelDraft by remember(selected?.id) { mutableStateOf(selected?.label ?: "") }
    val activeTool = controller.state.activeDrawingTool?.let { name -> DrawingTool.entries.firstOrNull { it.name == name } }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag("terminal_drawing_toolbar"),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Draw", color = colors.textSecondary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
            DrawingTool.entries.forEach { tool ->
                FotFilterChip(
                    text = tool.label,
                    selected = activeTool == tool,
                    onClick = { controller.setDrawingTool(if (activeTool == tool) null else tool) },
                    testTag = "terminal_drawing_tool_${tool.name}",
                )
            }
            FotVerticalDivider(FotTheme.tokens.space.space5)
            FotButton(text = "Undo", onClick = { controller.undoDrawing(paneIndex) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "terminal_drawing_undo")
            FotButton(text = "Redo", onClick = { controller.redoDrawing(paneIndex) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "terminal_drawing_redo")
            FotButton(text = "Close tools", onClick = onClose, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "terminal_drawing_close")
        }
        val tool = activeTool
        if (tool != null) {
            Text(
                "Tap the chart to place ${tool.requiredAnchors} anchor(s) for ${tool.label}. Anchors are stored as UTC time + price and stay fixed while zooming or scrolling.",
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
                horizontalArrangement = Arrangement.spacedBy(4.dp),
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
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
