package com.fot.feature.workspace.terminal

import com.fot.core.common.format.PriceFormatter
import com.fot.core.designsystem.components.FotVerticalDivider
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import com.fot.core.charts.engine.ChartMode
import com.fot.core.charts.engine.ChartPaneLayout
import com.fot.core.charts.engine.ChartType
import com.fot.core.charts.template.ChartLayers
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.ChartDatasets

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
    /** V5 N03: inside the Unified Terminal on Compact, its workspace selector replaces the "FOT" label. */
    workspaceSelector: (@Composable () -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    val state = controller.state
    val pane = state.activePane()
    val snapshot = controller.snapshotFor(pane)
    val instrument = controller.instrumentFor(pane)
    var showLayers by remember { mutableStateOf(false) }
    var choosingTime by remember { mutableStateOf(false) }
    var showDrawingTools by remember { mutableStateOf(false) }
    var focusPanel by remember { mutableStateOf<String?>(null) }
    var immersive by remember { mutableStateOf(false) }
    // V5 N03: the Compact panel lives in the controller so Market Watch can open the watchlist.
    val compactPanel = controller.compactPanel
    val compactPanelOpen = controller.compactPanelOpen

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
                    if (workspaceSelector != null) workspaceSelector() else Text("FOT", color = colors.accent, style = FotTheme.tokens.type.body, fontWeight = FontWeight.Bold)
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
                    controller.instruments.forEach { inst ->
                        FotFilterChip(
                            text = if (ChartDatasets.datasetId(inst.id.value) != null) inst.displayName else inst.symbol,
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
                        text = controller.feedBadge(pane),
                        tone = if (snapshot.isSynthetic || snapshot.quality?.liveLabelAllowed != true) FotTone.WARNING else FotTone.NEUTRAL,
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
                        if (quote != null) PriceFormatter.text(quote.ask - quote.bid) else "n/a — feed has no bid/ask",
                        modifier = Modifier.testTag("terminal_spread"),
                    )
                    HeaderFact("Session", sessionLabel(snapshot.asOfLabel, snapshot.isSynthetic), modifier = Modifier.testTag("terminal_session"))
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
                    text = if (state.replayAsOfMs == null) "Replay" else "Exit replay",
                    onClick = { controller.toggleReplay() },
                    variant = if (state.replayAsOfMs == null) FotButtonVariant.SECONDARY else FotButtonVariant.PRIMARY,
                    size = FotButtonSize.SMALL,
                    testTag = "terminal_replay_toggle",
                )
                FotButton(
                    text = "Go to time",
                    onClick = { choosingTime = true },
                    variant = FotButtonVariant.SECONDARY,
                    size = FotButtonSize.SMALL,
                    testTag = "terminal_replay_at",
                )
                if (state.replayAsOfMs != null) {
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

            if (choosingTime) ReplayTimeDialog(controller) { choosingTime = false }
            if (state.replayAsOfMs != null) {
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
                Text("Immersive chart · ${controller.symbolOf(pane)} ${pane.timeframeLabel} · ${if (snapshot.isSynthetic) "SYNTHETIC DEMO" else controller.feedBadge(pane)}", color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.weight(1f))
                FotButton(
                    text = "Exit immersive",
                    onClick = { immersive = false },
                    variant = FotButtonVariant.SECONDARY,
                    size = FotButtonSize.SMALL,
                    testTag = "terminal_exit_immersive",
                )
            }
        }

        controller.researchRunOn(pane)?.let { ResearchRunStrip(controller, it) }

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
                onCompactPanel = { controller.compactPanel = it },
                onCompactPanelOpen = { controller.compactPanelOpen = it },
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
