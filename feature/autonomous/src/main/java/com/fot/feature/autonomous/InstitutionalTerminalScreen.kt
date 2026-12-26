package com.fot.feature.autonomous

import androidx.compose.runtime.CompositionLocalProvider
import com.fot.core.designsystem.components.FotDensity
import com.fot.core.designsystem.components.FotHairline
import com.fot.core.designsystem.components.FotIconButton
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.LocalFotDensity
import com.fot.core.designsystem.theme.fotReducedMotion
import com.fot.core.designsystem.theme.currentFotWindowClass
import com.fot.core.designsystem.theme.FotWidthClass
import com.fot.core.common.format.EnumLabels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.fx.fotBar
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.ChartDatasets
import com.fot.core.p23.marketdata.live.LiveSources
import com.fot.core.p23.quant.InstitutionalWorkspace
import com.fot.core.p23.quant.QuantDataQuality
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.ReplayStepReport
import com.fot.feature.workspace.terminal.FotChartPane
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * FOT P2.3.1 institutional terminal screen. It is chart-first: the existing [FotChartPane]
 * canvas renders all candles, gestures, drawings, indicators, subcharts and institutional layers
 * through the shared chart engine. Workspaces only swap compact analytics panels and overlay
 * state; they never create a second chart or execution engine.
 */
@Composable
fun InstitutionalTerminalScreen(
    controller: InstitutionalTerminalController,
    onBack: () -> Unit,
    autonomousController: AutonomousController? = null,
    modifier: Modifier = Modifier,
    /**
     * V5 N02: true inside the app shell. The shell's top bar carries the one provenance badge and
     * its status bar the data line, so the terminal drops its own feed/quality badges and status
     * bar; on Compact the shell's bottom bar is the only bottom bar, so workspace switching moves
     * to a selector in the terminal header (V-09). False keeps the standalone layout.
     */
    shellHosted: Boolean = false,
    /**
     * V5 N03: true inside [UnifiedTerminalScreen]. The unified terminal owns workspace switching
     * (its strip on Medium+, [workspaceSelector] in this header) and the `[` / `]` / `R` keys, so this
     * surface drops its back button, its own strip and its key handler, and shows the Dual HVN view
     * when that unified workspace is active.
     */
    unified: Boolean = false,
    /** V5 N03: the unified workspace selector shown in this header (Compact); null shows none. */
    workspaceSelector: (@Composable () -> Unit)? = null,
) {
    // V5 D03/D02: the terminal's panels use the shared components at dense density with the app
    // tokens; the chart pane uses comfortable density (restored in ChartStage).
    CompositionLocalProvider(LocalFotDensity provides FotDensity.DENSE) {
        InstitutionalTerminalContent(controller, onBack, autonomousController, modifier, shellHosted, unified, workspaceSelector)
    }
}

@Composable
private fun InstitutionalTerminalContent(
    controller: InstitutionalTerminalController,
    onBack: () -> Unit,
    autonomousController: AutonomousController?,
    modifier: Modifier,
    shellHosted: Boolean,
    unified: Boolean,
    workspaceSelector: (@Composable () -> Unit)?,
) {
    val context = LocalContext.current
    // V5 D05: window class from window metrics (was the configuration screen width, 840 dp); Medium and up
    // get the side-panel layout, so a 673 dp foldable no longer uses the phone layout.
    val wide = currentFotWindowClass().width.atLeast(FotWidthClass.MEDIUM)
    // V5 D05: Reduce Motion = app preference OR system animator scale 0 (was the system scale only).
    val motionOn = !fotReducedMotion()
    val scope = rememberCoroutineScope()
    val state = controller.terminal.state
    val pane = state.activePane()
    val snapshot = controller.terminal.snapshotFor(pane)
    val instrument = controller.terminal.instrumentFor(pane)
    val step = controller.replayStep()
    val layer = controller.chartLayer()
    val marketType = if (instrument.assetClass == com.fot.core.model.AssetClass.CRYPTO) QuantMarketType.CRYPTO else QuantMarketType.FOREX
    val tpl = controller.currentTemplate()
    val quality = step.decision?.dataQuality ?: step.footprint?.quality ?: step.bigTrade?.dataQuality
    var dialog by remember { mutableStateOf<String?>(null) }
    var mobileMoreSheet by remember { mutableStateOf(false) }
    var mobilePanelOpen by remember { mutableStateOf(true) }
    var chartExpanded by remember { mutableStateOf(false) }
    var researchBusy by remember { mutableStateOf(false) }
    // V5 N04: the terminal takes focus so its shortcuts work without first tapping the chart.
    val terminalFocus = remember { androidx.compose.ui.focus.FocusRequester() }

    // V5 N03: inside the unified terminal its root handles the shortcuts and holds focus.
    val keys = if (unified) Modifier else Modifier
        // V5 N04 (05 §4): "[" / "]" previous / next workspace, "R" replay toggle. Bubbling pass, so a
        // focused text field keeps these characters.
        .onKeyEvent { ev -> institutionalShortcut(ev, controller) }
        .focusRequester(terminalFocus)
        .focusable()
    val dualHvn = unified && controller.unifiedWorkspace == UnifiedTerminalWorkspace.DUAL_HVN
    val workspaceLabel = if (unified) controller.unifiedWorkspace.label else controller.workspace.label
    Box(
        modifier.fillMaxSize()
            .then(keys)
            .testTag("institutional_terminal"),
    ) {
        if (!unified) LaunchedEffect(Unit) { runCatching { terminalFocus.requestFocus() } }
        Column(Modifier.fillMaxSize()) {
            InstitutionalTopBar(
                controller = controller, step = step, snapshot = snapshot, instrumentSymbol = instrument.symbol,
                marketType = marketType, quality = quality, sessionLabel = controller.dataset().sessionDefinition.name,
                onBack = onBack, onOpenWorkspaces = { if (wide) dialog = "workspaces" else mobileMoreSheet = true },
                onOpenOverlays = { dialog = "overlays" }, onOpenTemplates = { dialog = "templates" },
                onOpenSettings = { dialog = "settings" }, wide = wide, shellHosted = shellHosted,
                unified = unified, workspaceSelector = workspaceSelector,
            )
            if (wide && !unified) {
                WorkspaceStrip(controller = controller)
            }
            val chart: @Composable (Modifier) -> Unit = { m ->
                ChartStage(
                    controller = controller, step = step, layerReady = layer != null, modifier = m,
                    marketType = marketType, quality = quality,
                    onOpenOverlays = { dialog = "overlays" }, onOpenSettings = { dialog = "settings" },
                    chartExpanded = chartExpanded, onToggleExpand = { chartExpanded = !chartExpanded },
                    showExpand = !wide,
                )
            }
            if (wide) {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    chart(Modifier.weight(1f).fillMaxHeight())
                    if (!controller.rightPanelCollapsed) {
                        ResizeHandle(
                            onDragDp = { deltaDp -> controller.updateRightPanelWidthDp(controller.rightPanelWidthDp - deltaDp) },
                            onDoubleTap = { controller.updateRightPanelWidthDp(316f) },
                        )
                        AnalyticsPanel(
                            controller = controller, step = step, modifier = Modifier.width(controller.rightPanelWidthDp.dp).fillMaxHeight(),
                            marketType = marketType, autonomousController = autonomousController,
                            researchBusy = researchBusy, dualHvn = dualHvn,
                            onRunResearch = {
                                if (!researchBusy) {
                                    researchBusy = true
                                    controller.researchStatus = "RUNNING"
                                    scope.launch {
                                        val bundle = runCatching { withContext(Dispatchers.Default) { controller.runResearchBlocking() } }
                                        bundle.onSuccess { controller.publishResearch(it) }
                                            .onFailure { controller.researchStatus = "ERROR: ${it.message ?: it.javaClass.simpleName}" }
                                        researchBusy = false
                                    }
                                }
                            },
                            onAblationStep = { delta ->
                                controller.terminal.stepReplay(delta)
                            },
                            onClose = { controller.toggleRightPanel() },
                        )
                    }
                }
            } else {
                Column(Modifier.weight(1f).fillMaxWidth()) {
                    chart(Modifier.weight(if (chartExpanded) 1f else 1.25f).fillMaxWidth())
                    if (!chartExpanded) {
                        Surface(
                            onClick = { mobilePanelOpen = !mobilePanelOpen },
                            color = Color.Transparent,
                            shape = RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp),
                            modifier = Modifier.fillMaxWidth().fotBar(lineAtBottom = false).testTag("institutional_panel_handle"),
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.width(34.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(T.colors.borderStrong))
                                Spacer(Modifier.width(8.dp))
                                FotText("${workspaceLabel.uppercase(Locale.US)} ANALYTICS", color = T.colors.textSecondary, style = T.type.caption, modifier = Modifier.weight(1f))
                                FotText(if (mobilePanelOpen) "COLLAPSE" else "EXPAND", color = T.colors.accent, style = T.type.caption)
                            }
                        }
                        AnimatedVisibility(
                            visible = mobilePanelOpen,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            enter = slideInVertically(tween(T.motion.effective(T.motion.mediumMs, motionOn))) { it / 3 } + fadeIn(tween(T.motion.effective(T.motion.mediumMs, motionOn))),
                            exit = slideOutVertically(tween(T.motion.effective(T.motion.mediumMs, motionOn))) { it / 3 } + fadeOut(tween(T.motion.effective(80, motionOn))),
                        ) {
                            AnalyticsPanel(
                                controller = controller, step = step, modifier = Modifier.fillMaxSize(),
                                marketType = marketType, autonomousController = autonomousController,
                                researchBusy = researchBusy, dualHvn = dualHvn,
                                onRunResearch = {
                                    if (!researchBusy) {
                                        researchBusy = true
                                        controller.researchStatus = "RUNNING"
                                        scope.launch {
                                            val bundle = runCatching { withContext(Dispatchers.Default) { controller.runResearchBlocking() } }
                                            bundle.onSuccess { controller.publishResearch(it) }
                                                .onFailure { controller.researchStatus = "ERROR: ${it.message ?: it.javaClass.simpleName}" }
                                            researchBusy = false
                                        }
                                    }
                                },
                                onAblationStep = { delta -> controller.terminal.stepReplay(delta) },
                                onClose = null,
                            )
                        }
                    }
                }
                if (!shellHosted) {
                    MobileBottomNav(
                        controller = controller, onMore = { mobileMoreSheet = true },
                        onToggleChart = { chartExpanded = !chartExpanded }, chartExpanded = chartExpanded,
                    )
                }
            }
            if (wide && !shellHosted) BottomStatusBar(controller = controller, step = step, snapshot = snapshot, quality = quality)
        }
    }

    when (dialog) {
        "workspaces" -> WorkspaceDialog(controller = controller, onDismiss = { dialog = null })
        "overlays" -> OverlaySettingsDialog(controller = controller, onDismiss = { dialog = null })
        "templates" -> TemplateDialog(controller = controller, onDismiss = { dialog = null })
        "settings" -> TerminalSettingsDialog(controller = controller, onDismiss = { dialog = null })
    }
    if (mobileMoreSheet) {
        MobileMoreSheet(
            controller = controller, onDismiss = { mobileMoreSheet = false },
            onOpenOverlays = { mobileMoreSheet = false; dialog = "overlays" },
            onOpenTemplates = { mobileMoreSheet = false; dialog = "templates" },
            onOpenSettings = { mobileMoreSheet = false; dialog = "settings" },
        )
    }
}

@Composable
private fun InstitutionalTopBar(
    controller: InstitutionalTerminalController,
    step: ReplayStepReport,
    snapshot: com.fot.core.marketdata.SeriesSnapshot,
    instrumentSymbol: String,
    marketType: QuantMarketType,
    quality: QuantDataQuality?,
    sessionLabel: String,
    onBack: () -> Unit,
    onOpenWorkspaces: () -> Unit,
    onOpenOverlays: () -> Unit,
    onOpenTemplates: () -> Unit,
    onOpenSettings: () -> Unit,
    wide: Boolean,
    shellHosted: Boolean = false,
    unified: Boolean = false,
    workspaceSelector: (@Composable () -> Unit)? = null,
) {
    // V5 N02: inside the shell on Compact the header drops the brand, market and templates items
    // (templates stay in the More sheet) to make room for the workspace selector.
    val hostedCompact = shellHosted && !wide
    var instrumentMenu by remember { mutableStateOf(false) }
    var timeframeMenu by remember { mutableStateOf(false) }
    val pane = controller.terminal.state.activePane()
    Column(Modifier.fillMaxWidth().fotBar(lineAtBottom = true)) {
        Row(
            Modifier.fillMaxWidth().height(if (wide) T.layout.topBarHeight else 44.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // V5 N03: the unified terminal is a top-level route, so it has no back button.
            if (!unified) FotIconButton(Icons.Filled.ArrowBack, "Back to FOT terminal", onBack, testTag = "institutional_back")
            if (!hostedCompact) {
                Column(Modifier.padding(start = 2.dp, end = 4.dp)) {
                    FotText("FOT", color = T.colors.accent, style = T.type.section.copy(fontWeight = FontWeight.Bold))
                    if (wide) FotText("INSTITUTIONAL", color = T.colors.textSecondary, style = T.type.numericDense)
                }
            }
            Box {
                Surface(
                    onClick = { instrumentMenu = true }, color = T.colors.surfaceRaised, shape = RoundedCornerShape(InstitutionalRadiiControl),
                    border = BorderStroke(1.dp, T.colors.borderStrong), modifier = Modifier.testTag("institutional_instrument"),
                ) {
                    Row(Modifier.padding(horizontal = 7.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        FotText(instrumentSymbol, style = T.type.numeric.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
                        Icon(Icons.Filled.ArrowDropDown, null, tint = T.colors.textSecondary, modifier = Modifier.size(16.dp))
                    }
                }
                DropdownMenu(expanded = instrumentMenu, onDismissRequest = { instrumentMenu = false }) {
                    controller.terminal.pickable().forEach { inst ->
                        DropdownMenuItem(
                            text = { FotText("${inst.symbol} · ${EnumLabels.label(inst.assetClass)} · ${if (inst.demoOnly) "DEMO" else if (ChartDatasets.datasetId(inst.id.value) != null) "IMPORTED" else LiveSources.identity(inst).displayName.uppercase()}", style = T.type.label) },
                            onClick = {
                                instrumentMenu = false
                                controller.terminal.updateActivePane(instrumentId = inst.id.value)
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.width(T.space.space2))
            if (!hostedCompact) {
                FotBadge(controller.terminal.instrumentFor(pane).assetClass.label.uppercase(), if (marketType == QuantMarketType.CRYPTO) FotTone.INFO else FotTone.NEUTRAL)
                Spacer(Modifier.width(T.space.space2))
            }
            Box {
                Surface(
                    onClick = { timeframeMenu = true }, color = T.colors.surfaceRaised, shape = RoundedCornerShape(InstitutionalRadiiControl),
                    border = BorderStroke(1.dp, T.colors.borderStrong), modifier = Modifier.testTag("institutional_timeframe"),
                ) {
                    Row(Modifier.padding(horizontal = 6.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        FotText(pane.timeframeLabel, style = T.type.numericDense, maxLines = 1)
                        Icon(Icons.Filled.ArrowDropDown, null, tint = T.colors.textSecondary, modifier = Modifier.size(16.dp))
                    }
                }
                DropdownMenu(expanded = timeframeMenu, onDismissRequest = { timeframeMenu = false }) {
                    Timeframe.entries.forEach { tf ->
                        DropdownMenuItem(
                            text = { FotText(tf.label, style = T.type.label) },
                            onClick = {
                                timeframeMenu = false
                                controller.terminal.updateActivePane(timeframeLabel = tf.label)
                            },
                        )
                    }
                }
            }
            if (wide) {
                Spacer(Modifier.width(T.space.space2))
                if (!shellHosted) {
                    FotBadge(if (snapshot.isSynthetic) "SYNTHETIC DEMO · NOT LIVE" else controller.terminal.feedBadge(controller.terminal.state.activePane()), FotTone.WARNING, modifier = Modifier.testTag("institutional_feed_status"))
                    Spacer(Modifier.width(T.space.space2))
                    FotBadge("DATA ${qualityLabel(quality)}", qualityTone(quality), modifier = Modifier.testTag("institutional_quality"))
                    Spacer(Modifier.width(T.space.space2))
                }
                FotText("SESSION ${sessionLabel.replace('_', ' ')}", color = T.colors.textSecondary, style = T.type.caption, maxLines = 1)
            }
            Spacer(Modifier.weight(1f))
            if (unified) {
                workspaceSelector?.let { it(); Spacer(Modifier.width(T.space.space2)) }
            } else if (wide || hostedCompact) {
                FotButton("${controller.workspace.label} ▾", onOpenWorkspaces, testTag = "institutional_workspace_selector", size = FotButtonSize.COMPACT)
                Spacer(Modifier.width(T.space.space2))
            }
            FotIconButton(Icons.Filled.Layers, "Overlay settings", onOpenOverlays, testTag = "institutional_overlays_button", tint = T.colors.accent)
            // V5 N03: unified Compact has no More sheet, so templates keep their header button there.
            if (!hostedCompact || unified) FotIconButton(Icons.Filled.Tune, "Templates", onOpenTemplates, testTag = "institutional_templates_button")
            FotIconButton(Icons.Filled.Settings, "Terminal settings", onOpenSettings, testTag = "institutional_settings_button")
            if (wide) FotIconButton(if (controller.rightPanelCollapsed) Icons.Filled.Tune else Icons.Filled.MoreHoriz, "Toggle side panel", { controller.toggleRightPanel() }, testTag = "institutional_panel_toggle")
        }
        FotHairline()
    }
}

@Composable
private fun WorkspaceStrip(controller: InstitutionalTerminalController) {
    Row(
        Modifier.fillMaxWidth().height(T.layout.workspaceStripHeight).fotBar(lineAtBottom = false)
            .horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        InstitutionalWorkspace.entries.forEach { ws ->
            FotButton(
                ws.label, onClick = { controller.selectWorkspace(ws) }, selected = controller.workspace == ws,
                testTag = "institutional_ws_${ws.tag}", size = FotButtonSize.COMPACT)
        }
        Spacer(Modifier.width(4.dp))
        FotText("PAPER / RESEARCH ONLY · NO LIVE ORDERS", color = T.colors.textMuted, style = T.type.numericDense, maxLines = 1)
    }
    FotHairline()
}
