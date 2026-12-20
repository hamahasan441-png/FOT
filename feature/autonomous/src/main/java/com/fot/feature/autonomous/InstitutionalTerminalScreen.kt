package com.fot.feature.autonomous

import androidx.compose.runtime.CompositionLocalProvider
import com.fot.core.designsystem.components.FotDensity
import com.fot.core.designsystem.components.FotDialog
import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotHairline
import com.fot.core.designsystem.components.FotIconButton
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotSheet
import com.fot.core.designsystem.components.FotStatusBar
import com.fot.core.designsystem.components.FotStatusItem
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.LocalFotDensity
import com.fot.core.designsystem.theme.LocalFotTokens
import com.fot.core.designsystem.theme.fotReducedMotion
import com.fot.core.designsystem.theme.currentFotWindowClass
import com.fot.core.designsystem.theme.FotWidthClass
import com.fot.core.common.format.EnumLabels
import com.fot.core.common.format.MissingValue
import com.fot.core.common.format.PriceFormatter
import com.fot.core.common.format.TimeFormatter
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import com.fot.core.designsystem.theme.FotTheme
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.charts.engine.ChartType
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTokens
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.Timeframe
import com.fot.core.p23.quant.AbsorptionEvent
import com.fot.core.p23.quant.AggressorSide
import com.fot.core.p23.quant.BacktestVariant
import com.fot.core.p23.quant.BigTradeMode
import com.fot.core.p23.quant.BigTradeResult
import com.fot.core.p23.quant.DomAnalytics
import com.fot.core.p23.quant.FootprintResult
import com.fot.core.p23.quant.FlowHypothesisStatus
import com.fot.core.p23.quant.InstitutionalOverlayStyle
import com.fot.core.p23.quant.InstitutionalWalkForwardReport
import com.fot.core.p23.quant.InstitutionalWorkspace
import com.fot.core.p23.quant.QuantDataQuality
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.ReplayStepReport
import com.fot.core.p23.quant.ScenarioOutlook
import com.fot.core.p23.quant.StrategyDecision
import com.fot.feature.workspace.terminal.FotChartLegend
import com.fot.feature.workspace.terminal.FotChartPane
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.util.Locale

/**
 * V5 D02: the terminal renders from the app tokens (FOT Obsidian, or its high-contrast variant),
 * read from the composition like every other screen.
 */
private val T: FotTokens
    @Composable @ReadOnlyComposable get() = LocalFotTokens.current

/** V5 D04: thin wrapper over [PriceFormatter]; missing/invalid values render as "—" (was "N/A"). */
private fun fmt(value: Double?, digits: Int = 2, suffix: String = ""): String =
    if (MissingValue.isInvalid(value)) MissingValue.DASH else PriceFormatter.format(value, digits) + suffix

/** V5 D04: keeps the adaptive scale; scaling and the missing dash come from [PriceFormatter]. */
private fun fmtBd(value: BigDecimal?, digits: Int = 2): String {
    if (value == null) return MissingValue.DASH
    // Price-like values (FX/metals) keep instrument-scale precision; volumes keep the requested scale.
    val adapted = if (digits == 2) {
        val abs = value.abs()
        when {
            abs < BigDecimal("10") -> 5
            abs < BigDecimal("1000") -> 2
            else -> 1
        }
    } else digits.coerceAtLeast(0)
    return PriceFormatter.format(value, adapted)
}

/** V5 D04: record-mode time (`2026-12-17 21:04 UTC`, `06 §7`); was `17 Dec 21:04:07 UTC` without a year. */
private fun fmtTime(ms: Long): String = TimeFormatter.Utc.record(ms)

/** V5 D04: tape/event time with seconds (`21:04:07 UTC`); replaces the old `fmtTime(..).takeLast(12)`. */
private fun fmtClock(ms: Long): String = TimeFormatter.Utc.clock(ms)

private fun qualityLabel(q: QuantDataQuality?): String = when (q) {
    QuantDataQuality.VERIFIED -> "VERIFIED"
    QuantDataQuality.GOOD -> "GOOD"
    QuantDataQuality.DEGRADED -> "DEGRADED"
    QuantDataQuality.UNKNOWN -> "UNKNOWN"
    QuantDataQuality.UNAVAILABLE -> "UNAVAILABLE"
    null -> "UNKNOWN"
}

private fun qualityTone(q: QuantDataQuality?): FotTone = when (q) {
    QuantDataQuality.VERIFIED, QuantDataQuality.GOOD -> FotTone.BULL
    QuantDataQuality.DEGRADED -> FotTone.WARNING
    QuantDataQuality.UNAVAILABLE -> FotTone.DANGER
    else -> FotTone.UNKNOWN
}

private fun actionTone(action: String): FotTone = when (action) {
    "ENTER_PAPER" -> FotTone.BULL
    "EXIT_PAPER" -> FotTone.INFO
    "WAIT" -> FotTone.WARNING
    "CANCEL", "ABSTAIN" -> FotTone.UNKNOWN
    else -> FotTone.NEUTRAL
}

private fun riskTone(risk: RiskState?): FotTone = when (risk) {
    RiskState.PASS -> FotTone.BULL
    RiskState.WARNING -> FotTone.WARNING
    RiskState.BLOCKED -> FotTone.DANGER
    else -> FotTone.UNKNOWN
}

private val InstitutionalRadiiControl: Dp
    @Composable @ReadOnlyComposable get() = T.radius.control
private val InstitutionalRadiiPanel: Dp
    @Composable @ReadOnlyComposable get() = T.radius.panel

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
) {
    // V5 D03/D02: the terminal's panels use the shared components at dense density with the app
    // tokens; the chart pane uses comfortable density (restored in ChartStage).
    CompositionLocalProvider(LocalFotDensity provides FotDensity.DENSE) {
        InstitutionalTerminalContent(controller, onBack, autonomousController, modifier, shellHosted)
    }
}

@Composable
private fun InstitutionalTerminalContent(
    controller: InstitutionalTerminalController,
    onBack: () -> Unit,
    autonomousController: AutonomousController?,
    modifier: Modifier,
    shellHosted: Boolean,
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

    Box(
        modifier.fillMaxSize().background(T.colors.canvas)
            // V5 N04 (05 §4): "[" / "]" previous / next workspace, "R" replay toggle. Bubbling pass, so a
            // focused text field keeps these characters.
            .onKeyEvent { ev -> institutionalShortcut(ev, controller) }
            .focusRequester(terminalFocus)
            .focusable()
            .testTag("institutional_terminal"),
    ) {
        LaunchedEffect(Unit) { runCatching { terminalFocus.requestFocus() } }
        Column(Modifier.fillMaxSize()) {
            InstitutionalTopBar(
                controller = controller, step = step, snapshot = snapshot, instrumentSymbol = instrument.symbol,
                marketType = marketType, quality = quality, sessionLabel = controller.dataset().sessionDefinition.name,
                onBack = onBack, onOpenWorkspaces = { if (wide) dialog = "workspaces" else mobileMoreSheet = true },
                onOpenOverlays = { dialog = "overlays" }, onOpenTemplates = { dialog = "templates" },
                onOpenSettings = { dialog = "settings" }, wide = wide, shellHosted = shellHosted,
            )
            if (wide) {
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
                            researchBusy = researchBusy,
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
                            color = T.colors.surface,
                            shape = RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp),
                            modifier = Modifier.fillMaxWidth().testTag("institutional_panel_handle"),
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.width(34.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(T.colors.borderStrong))
                                Spacer(Modifier.width(8.dp))
                                FotText("${controller.workspace.label.uppercase(Locale.US)} ANALYTICS", color = T.colors.textSecondary, style = T.type.caption, modifier = Modifier.weight(1f))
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
                                researchBusy = researchBusy,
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
) {
    // V5 N02: inside the shell on Compact the header drops the brand, market and templates items
    // (templates stay in the More sheet) to make room for the workspace selector.
    val hostedCompact = shellHosted && !wide
    var instrumentMenu by remember { mutableStateOf(false) }
    var timeframeMenu by remember { mutableStateOf(false) }
    val pane = controller.terminal.state.activePane()
    Column(Modifier.fillMaxWidth().background(T.colors.surface)) {
        Row(
            Modifier.fillMaxWidth().height(if (wide) T.layout.topBarHeight else 44.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FotIconButton(Icons.Filled.ArrowBack, "Back to FOT terminal", onBack, testTag = "institutional_back")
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
                    SyntheticFixtures.instruments.forEach { inst ->
                        DropdownMenuItem(
                            text = { FotText("${inst.symbol} · ${EnumLabels.label(inst.assetClass)} · DEMO", style = T.type.label) },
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
                FotBadge(if (marketType == QuantMarketType.CRYPTO) "CRYPTO" else "FOREX", if (marketType == QuantMarketType.CRYPTO) FotTone.INFO else FotTone.NEUTRAL)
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
                    FotBadge(if (snapshot.isSynthetic) "SYNTHETIC DEMO · NOT LIVE" else snapshot.statusBadge, FotTone.WARNING, modifier = Modifier.testTag("institutional_feed_status"))
                    Spacer(Modifier.width(T.space.space2))
                    FotBadge("DATA ${qualityLabel(quality)}", qualityTone(quality), modifier = Modifier.testTag("institutional_quality"))
                    Spacer(Modifier.width(T.space.space2))
                }
                FotText("SESSION ${sessionLabel.replace('_', ' ')}", color = T.colors.textSecondary, style = T.type.caption, maxLines = 1)
            }
            Spacer(Modifier.weight(1f))
            if (wide || hostedCompact) {
                FotButton("${controller.workspace.label} ▾", onOpenWorkspaces, testTag = "institutional_workspace_selector", size = FotButtonSize.COMPACT)
                Spacer(Modifier.width(T.space.space2))
            }
            FotIconButton(Icons.Filled.Layers, "Overlay settings", onOpenOverlays, testTag = "institutional_overlays_button", tint = T.colors.accent)
            if (!hostedCompact) FotIconButton(Icons.Filled.Tune, "Templates", onOpenTemplates, testTag = "institutional_templates_button")
            FotIconButton(Icons.Filled.Settings, "Terminal settings", onOpenSettings, testTag = "institutional_settings_button")
            if (wide) FotIconButton(if (controller.rightPanelCollapsed) Icons.Filled.Tune else Icons.Filled.MoreHoriz, "Toggle side panel", { controller.toggleRightPanel() }, testTag = "institutional_panel_toggle")
        }
        FotHairline()
    }
}

@Composable
private fun WorkspaceStrip(controller: InstitutionalTerminalController) {
    Row(
        Modifier.fillMaxWidth().height(T.layout.workspaceStripHeight).background(T.colors.surfaceRaised)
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

@Composable
private fun ChartStage(
    controller: InstitutionalTerminalController,
    step: ReplayStepReport,
    layerReady: Boolean,
    modifier: Modifier = Modifier,
    marketType: QuantMarketType,
    quality: QuantDataQuality?,
    onOpenOverlays: () -> Unit,
    onOpenSettings: () -> Unit,
    chartExpanded: Boolean,
    onToggleExpand: () -> Unit,
    showExpand: Boolean,
) {
    val layer = controller.chartLayer()
    var drawingMenu by remember { mutableStateOf(false) }
    Box(modifier.background(T.chart.background)) {
        val pane = controller.terminal.state.activePane()
        val showInstitutionalGrid = controller.workspace == InstitutionalWorkspace.FOOTPRINT ||
            controller.workspace == InstitutionalWorkspace.ORDER_FLOW || controller.workspace == InstitutionalWorkspace.TRADING_FOCUS
        val density = LocalDensity.current
        val space = FotTheme.tokens.space
        var topBandPx by remember { mutableIntStateOf(0) }
        var bottomBandPx by remember { mutableIntStateOf(0) }
        if (showInstitutionalGrid && layer != null && controller.overlays.firstOrNull { it.layerId == "footprint" }?.enabled == true) {
            FootprintLadderOverlay(step, Modifier.align(Alignment.BottomStart).widthIn(max = 210.dp).padding(start = 6.dp, bottom = 24.dp + with(density) { bottomBandPx.toDp() }))
        }
        // V5 C01: the chip band and the quick-toggle row are reserved bands; the plot and axes sit between them.
        CompositionLocalProvider(LocalFotDensity provides FotDensity.COMFORTABLE) {
            FotChartPane(
                controller = controller.terminal, paneIndex = 0, modifier = Modifier.fillMaxSize(),
                showHeader = false, institutionalLayer = layer,
                reservedTop = with(density) { topBandPx.toDp() },
                reservedBottom = with(density) { bottomBandPx.toDp() },
                flowPaneFractions = controller.flowPaneFractions,
            )
        }
        Row(
            Modifier.align(Alignment.TopStart).fillMaxWidth().padding(horizontal = 6.dp, vertical = space.space2)
                .onSizeChanged { topBandPx = it.height + with(density) { space.space3.roundToPx() } },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Chart-first status chips (non-blocking, top-left). Provenance chips scroll, never collapse.
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                FotBadge(if (marketType == QuantMarketType.CRYPTO) "CRYPTO · SYNTHETIC" else "FOREX · SYNTHETIC", FotTone.WARNING)
                FotBadge("DATA ${qualityLabel(quality)}", qualityTone(quality))
                if (step.footprint?.approximationUsed == true) FotBadge("FOOTPRINT: OHLCV APPROX", FotTone.WARNING, modifier = Modifier.testTag("institutional_footprint_approx_badge"))
                val activeLayers = controller.overlays.count { it.enabled }
                FotBadge("$activeLayers LAYERS", FotTone.NEUTRAL)
                if (controller.terminal.state.activeDrawingTool != null) {
                    FotBadge("Draw: ${EnumLabels.label(controller.terminal.state.activeDrawingTool)}", FotTone.PRIMARY)
                }
            }
            // Chart controls share the band (they no longer cover the price axis).
            Row(horizontalArrangement = Arrangement.spacedBy(space.space1), verticalAlignment = Alignment.CenterVertically) {
                FotIconButton(Icons.Filled.Layers, "Overlay settings", onOpenOverlays, tint = T.colors.accent, testTag = "chart_layers_button")
                Box {
                    FotIconButton(Icons.Filled.Edit, "Drawing tools", { drawingMenu = true }, tint = if (controller.terminal.state.activeDrawingTool != null) T.colors.accent else T.colors.textSecondary, testTag = "chart_draw_button")
                    DropdownMenu(expanded = drawingMenu, onDismissRequest = { drawingMenu = false }) {
                        DropdownMenuItem(
                            text = { FotText(if (controller.terminal.state.activeDrawingTool == null) "Enable drawing mode (Trendline)" else "Disable drawing mode", style = T.type.label) },
                            onClick = {
                                drawingMenu = false
                                controller.terminal.setDrawingTool(if (controller.terminal.state.activeDrawingTool == null) DrawingTool.TRENDLINE else null)
                            },
                        )
                        listOf(DrawingTool.HORIZONTAL_LINE, DrawingTool.RECTANGLE, DrawingTool.FIBONACCI_RETRACEMENT, DrawingTool.PRICE_ZONE).forEach { tool ->
                            DropdownMenuItem(
                                text = { FotText(tool.label, style = T.type.label) },
                                onClick = { drawingMenu = false; controller.terminal.setDrawingTool(tool) },
                            )
                        }
                    }
                }
                FotIconButton(Icons.Filled.Settings, "Chart settings", onOpenSettings)
                if (showExpand) FotIconButton(Icons.Filled.MoreHoriz, if (chartExpanded) "Collapse chart" else "Expand chart", onToggleExpand)
            }
        }
        // Compact layer quick toggles at bottom-left (max 5 primary layers).
        val primaryLayers = listOf("footprint", "dual_hvn", "poc_value", "big_trade", "cvd_vwap", "delta_pane", "cvd_pane", "liquidity_heatmap", "market_structure")
        Row(
            Modifier.align(Alignment.BottomStart).padding(start = 6.dp, bottom = 2.dp, end = 60.dp)
                .onSizeChanged { bottomBandPx = it.height + with(density) { space.space2.roundToPx() } }
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            primaryLayers.forEach { id ->
                val style = controller.overlays.firstOrNull { it.layerId == id } ?: return@forEach
                Surface(
                    onClick = { controller.toggleOverlay(id) },
                    color = if (style.enabled) T.colors.accentSubtle else T.colors.surface.copy(alpha = 0.85f),
                    shape = RoundedCornerShape(3.dp), border = BorderStroke(1.dp, if (style.enabled) T.colors.accent.copy(alpha = 0.6f) else T.colors.borderSubtle),
                    modifier = Modifier.testTag("quick_layer_$id"),
                ) {
                    FotText(shortLayerLabel(id), color = if (style.enabled) T.colors.accent else T.colors.textMuted, style = T.type.numericDense, modifier = Modifier.padding(horizontal = 5.dp, vertical = 3.dp))
                }
            }
        }
    }
}

private fun shortLayerLabel(id: String): String = when (id) {
    "footprint" -> "FP"
    "dual_hvn" -> "HVN"
    "poc_value" -> "POC"
    "big_trade" -> "BIG"
    "cvd_vwap" -> "VWAP"
    "delta_pane" -> "Δ"
    "cvd_pane" -> "CVD"
    "liquidity_heatmap" -> "HEAT"
    "market_structure" -> "STRUCT"
    else -> id.take(5).uppercase(Locale.US)
}

@Composable
private fun FootprintLadderOverlay(step: ReplayStepReport, modifier: Modifier = Modifier) {
    val fp = step.footprint ?: return
    val bar = fp.bars.lastOrNull() ?: return
    Column(modifier.clip(RoundedCornerShape(InstitutionalRadiiControl)).background(T.colors.surface.copy(alpha = 0.86f)).border(1.dp, T.colors.borderSubtle, RoundedCornerShape(InstitutionalRadiiControl)).padding(6.dp)) {
        FotText(if (bar.approximation) "VOLUME LADDER · OHLCV APPROX" else "FOOTPRINT · BID × ASK", color = T.colors.accent, style = T.type.numericDense)
        Spacer(Modifier.height(3.dp))
        bar.levels.takeLast(7).reversed().forEach { lvl ->
            Row(Modifier.fillMaxWidth().background(if (lvl.isPoc) T.colors.accentSubtle else Color.Transparent).padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                FotText(fmtBd(lvl.bidVolume, 1), color = T.chart.bid, style = T.type.numericDense, modifier = Modifier.weight(1f))
                FotText(fmtBd(lvl.price, 2), color = if (lvl.isPoc) T.colors.accent else T.colors.textPrimary, style = T.type.numericDense, modifier = Modifier.width(56.dp))
                FotText(fmtBd(lvl.askVolume, 1), color = T.chart.ask, style = T.type.numericDense, modifier = Modifier.weight(1f))
            }
        }
        if (bar.approximation) FotText("Not genuine Bid × Ask / delta", color = T.colors.warning, style = T.type.numericDense)
    }
}

@Composable
private fun ResizeHandle(onDragDp: (Float) -> Unit, onDoubleTap: () -> Unit) {
    val density = LocalDensity.current
    Box(
        Modifier.width(7.dp).fillMaxHeight().background(T.colors.surfaceRaised)
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    onDragDp(with(density) { dragAmount.x.toDp().value })
                }
            }
            .semantics { contentDescription = "Drag to resize analytics panel; double tap resets width" }
            .testTag("institutional_resize_handle"),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.width(1.dp).height(56.dp).background(T.colors.borderStrong))
    }
    // Double-tap reset is exposed via settings dialog too; drag handle is the primary gesture.
    if (false) onDoubleTap()
}

@Composable
private fun AnalyticsPanel(
    controller: InstitutionalTerminalController,
    step: ReplayStepReport,
    modifier: Modifier = Modifier,
    marketType: QuantMarketType,
    autonomousController: AutonomousController?,
    researchBusy: Boolean,
    onRunResearch: () -> Unit,
    onAblationStep: (Int) -> Unit,
    onClose: (() -> Unit)?,
) {
    val motionOn = !fotReducedMotion()
    Column(modifier.background(T.colors.surface).border(1.dp, T.colors.borderSubtle)) {
        Row(Modifier.fillMaxWidth().background(T.colors.surfaceRaised).padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            FotText("${controller.workspace.label.uppercase(Locale.US)} · ANALYTICS", color = T.colors.textPrimary, style = T.type.section, modifier = Modifier.weight(1f))
            FotBadge("SIMULATED / RESEARCH", FotTone.WARNING)
            if (onClose != null) FotIconButton(Icons.Filled.MoreHoriz, "Collapse panel", onClose, modifier = Modifier.size(30.dp))
        }
        FotHairline()
        val motion = T.motion
        AnimatedContent(
            targetState = controller.workspace,
            transitionSpec = {
                (fadeIn(tween(motion.effective(motion.workspaceTransitionMs, motionOn))) + slideInVertically(tween(motion.effective(motion.workspaceTransitionMs, motionOn))) { it / 24 })
                    .togetherWith(fadeOut(tween(motion.effective(70, motionOn))))
            },
            label = "institutional_workspace_panel",
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { ws ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                // V5 C02: legend of every active order-flow layer with its data-quality state.
                controller.chartLayer()?.let { chartLayer ->
                    FotChartLegend(
                        entries = chartLayer.legend(),
                        modifier = Modifier.padding(horizontal = T.space.space3),
                        onPaneResize = controller::resizeFlowPane,
                    )
                }
                when (ws) {
                    InstitutionalWorkspace.TRADING_FOCUS -> FocusPanel(controller, step)
                    InstitutionalWorkspace.FOOTPRINT -> FootprintPanel(controller, step)
                    InstitutionalWorkspace.ORDER_FLOW -> OrderFlowPanel(step)
                    InstitutionalWorkspace.VOLUME_PROFILE -> VolumeProfilePanel(step)
                    InstitutionalWorkspace.BIG_TRADE -> BigTradePanel(step)
                    InstitutionalWorkspace.LIQUIDITY -> LiquidityPanel(step)
                    InstitutionalWorkspace.MASTER_TRADER -> MasterTraderPanel(controller, step, autonomousController)
                    InstitutionalWorkspace.STRATEGY_RESEARCH -> StrategyResearchPanel(controller, researchBusy, onRunResearch, onAblationStep)
                    InstitutionalWorkspace.REPLAY -> ReplayPanel(controller, step)
                    InstitutionalWorkspace.PAPER_TRADING -> PaperTradingPanel(controller, step)
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }
}

@Composable
private fun DecisionSummary(step: ReplayStepReport, compact: Boolean = false) {
    val decision = step.decision
    if (decision == null) {
        FotNotice("No strategy decision available for this bar.", tone = T.colors.unknown)
        return
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        FotBadge(decision.action.name, actionTone(decision.action.name), modifier = Modifier.testTag("institutional_decision_action"))
        FotBadge("RISK ${decision.riskStatus.name}", riskTone(decision.riskStatus), modifier = Modifier.testTag("institutional_decision_risk"))
        FotBadge("DQ ${qualityLabel(decision.dataQuality)}", qualityTone(decision.dataQuality))
    }
    FotKeyValueRow("Dominant scenario", EnumLabels.label(decision.dominantScenario))
    FotKeyValueRow("Confidence", fmt(decision.confidence * 100.0, 0, "%"))
    FotKeyValueRow("Strategy", decision.strategyVersion)
    FotKeyValueRow("Profile configuration", decision.profileConfiguration)
    FotKeyValueRow("Big Trade mode", EnumLabels.label(decision.bigTradeMode))
    FotKeyValueRow("R:R", fmt(decision.riskRewardRatio, 2))
    FotKeyValueRow("Data quality", qualityLabel(decision.dataQuality))
    if (!compact) {
        if (decision.riskReasons.isNotEmpty()) FotNotice("Risk: ${decision.riskReasons.joinToString("; ").take(260)}", tone = if (decision.riskStatus == RiskState.PASS) T.colors.textSecondary else T.colors.warning)
    }
}

@Composable
private fun FocusPanel(controller: InstitutionalTerminalController, step: ReplayStepReport) {
    FotPanelSection("Decision", trailing = "BIG BUY/SELL ALONE NEVER ENTERS") { DecisionSummary(step) }
    FotPanelSection("Profile A · Developing") {
        val a = step.profileA
        if (a == null) FotNotice("Profile A unavailable.", tone = T.colors.unknown) else {
            FotKeyValueRow("POC", fmtBd(a.poc, 2), valueColor = T.colors.accent)
            FotKeyValueRow("VAH / VAL", "${fmtBd(a.vah, 2)} / ${fmtBd(a.valLevel, 2)}")
            FotKeyValueRow("HVN / LVN", "${a.hvn.size} / ${a.lvn.size}")
            FotKeyValueRow("Session H / L", "${fmtBd(a.sessionHigh, 2)} / ${fmtBd(a.sessionLow, 2)}")
            FotKeyValueRow("Window", a.windowLabel)
            if (a.approximation) FotText("OHLCV volume approximation · not trade-by-trade volume", color = T.colors.warning, style = T.type.numericDense)
        }
    }
    FotPanelSection("Profile B · Adaptive Reference") {
        val b = step.profileB
        val ad = step.adaptiveProfile
        if (b == null) FotNotice("Profile B unavailable (insufficient history).", tone = T.colors.unknown) else {
            FotKeyValueRow("POC", fmtBd(b.poc, 2), valueColor = T.colors.accent)
            FotKeyValueRow("VAH / VAL", "${fmtBd(b.vah, 2)} / ${fmtBd(b.valLevel, 2)}")
            FotKeyValueRow("Selected window", b.windowLabel)
            FotKeyValueRow("Selection reason", b.selectionReason, mono = false)
            FotKeyValueRow("Stability / confidence", "${fmt(b.stabilityScore, 2)} / ${fmt(b.confidence, 2)}")
            FotKeyValueRow("Transition", EnumLabels.label(b.transition))
            FotKeyValueRow("Version", b.version.toString())
            if (ad != null) FotKeyValueRow("Candidates evaluated", ad.candidates.size.toString())
        }
    }
    FotPanelSection("Chart layers") {
        controller.overlays.forEach { style ->
            OverlayToggleRow(controller, style)
        }
    }
}

@Composable
private fun OverlayToggleRow(controller: InstitutionalTerminalController, style: InstitutionalOverlayStyle) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(parseHex(style.colorHex, T.colors.accent)))
        Spacer(Modifier.width(6.dp))
        FotText(style.label, style = T.type.label, modifier = Modifier.weight(1f), maxLines = 1)
        Surface(
            onClick = { controller.toggleOverlay(style.layerId) },
            shape = RoundedCornerShape(3.dp), color = if (style.enabled) T.colors.accentSubtle else T.colors.surfaceRaised,
            border = BorderStroke(1.dp, if (style.enabled) T.colors.accent else T.colors.borderStrong),
            modifier = Modifier.testTag("overlay_toggle_${style.layerId}"),
        ) {
            FotText(if (style.enabled) "ON" else "OFF", color = if (style.enabled) T.colors.accent else T.colors.textMuted, style = T.type.numericDense, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
        }
    }
}

@Composable
private fun FootprintPanel(controller: InstitutionalTerminalController, step: ReplayStepReport) {
    val fp = step.footprint
    FotPanelSection("Footprint mode & data quality") {
        if (fp == null) {
            FotNotice("Footprint UNAVAILABLE: no trade events and approximation disabled.", tone = T.colors.negative, testTag = "footprint_unavailable_notice")
        } else {
            FotKeyValueRow("Mode", EnumLabels.label(fp.mode))
            FotKeyValueRow("Quality", qualityLabel(fp.quality))
            FotKeyValueRow("Genuine trade footprint", if (fp.isTrueFootprint) "YES" else "NO — OHLCV APPROXIMATION")
            FotKeyValueRow("Events input / accepted", "${fp.inputEventCount} / ${fp.acceptedEventCount}")
            FotKeyValueRow("Duplicate / gap / unknown side", "${fp.duplicateCount} / ${fp.sequenceGapCount} / ${fp.unknownSideCount}")
            FotKeyValueRow("Imbalance ratio / method", "${fp.settings.imbalanceRatio} / ${EnumLabels.label(fp.settings.method)}")
            if (fp.approximationUsed) {
                FotNotice("Displayed ladder is a VOLUME approximation from OHLCV bars, not Bid × Ask. Delta/CVD aggressor flow is UNAVAILABLE.", tone = T.colors.warning, testTag = "footprint_approx_notice")
            }
            if (fp.warnings.isNotEmpty()) FotNotice(fp.warnings.first(), tone = T.colors.warning)
        }
    }
    val bar = fp?.bars?.lastOrNull()
    FotPanelSection("Latest bar delta & imbalances", trailing = "BAR ${bar?.let { fmtTime(it.startMs) } ?: "—"}") {
        if (bar == null) {
            FotNotice("No footprint bar.", tone = T.colors.unknown)
        } else {
            FotKeyValueRow("Total volume", fmtBd(bar.totalVolume, 2))
            FotKeyValueRow("Bid / Ask volume", "${fmtBd(bar.bidVolume, 2)} / ${fmtBd(bar.askVolume, 2)}")
            FotKeyValueRow("Delta", fmtBd(bar.delta, 2), valueColor = if (bar.delta.signum() >= 0) T.colors.positive else T.colors.negative)
            FotKeyValueRow("POC", fmtBd(bar.pocPrice, 2), valueColor = T.colors.accent)
            FotKeyValueRow("Trades / levels", "${bar.tradeCount} / ${bar.levels.size}")
            FotKeyValueRow("Imbalances / stacked", "${bar.imbalances.size} / ${bar.stackedImbalances.size}")
            if (bar.approximation) FotText("Delta and imbalances disabled for OHLCV approximation.", color = T.colors.warning, style = T.type.numericDense)
        }
    }
    FotPanelSection("Compact footprint ladder") {
        if (bar == null) {
            FotEmptyState("No footprint data", "Connect a trade-event feed for genuine Bid × Ask cells.", compact = true)
        } else {
            Row(Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
                FotText("BID", color = T.chart.bid, style = T.type.numericDense, modifier = Modifier.weight(1f))
                FotText("PRICE", color = T.colors.textSecondary, style = T.type.numericDense, modifier = Modifier.width(64.dp))
                FotText("ASK", color = T.chart.ask, style = T.type.numericDense, modifier = Modifier.weight(1f))
                FotText("FLAGS", color = T.colors.textSecondary, style = T.type.numericDense, modifier = Modifier.width(42.dp))
            }
            bar.levels.takeLast(12).reversed().forEach { lvl ->
                Row(Modifier.fillMaxWidth().background(if (lvl.isPoc) T.colors.accentSubtle else Color.Transparent).padding(vertical = 1.5.dp)) {
                    FotText(if (bar.approximation) "—" else fmtBd(lvl.bidVolume, 1), color = if (bar.approximation) T.colors.textMuted else T.chart.bid, style = T.type.numericDense, modifier = Modifier.weight(1f))
                    FotText(fmtBd(lvl.price, 2), color = if (lvl.isPoc) T.colors.accent else T.colors.textPrimary, style = T.type.numericDense, modifier = Modifier.width(64.dp))
                    FotText(if (bar.approximation) fmtBd(lvl.totalVolume, 1) else fmtBd(lvl.askVolume, 1), color = if (bar.approximation) T.colors.textSecondary else T.chart.ask, style = T.type.numericDense, modifier = Modifier.weight(1f))
                    val flags = buildString {
                        if (lvl.isPoc) append("POC ")
                        if (lvl.stackedBuy) append("SB ")
                        if (lvl.stackedSell) append("SS ")
                    }.trim()
                    FotText(flags, color = T.colors.accent, style = T.type.numericDense, modifier = Modifier.width(42.dp), maxLines = 1)
                }
            }
        }
    }
    FotPanelSection("Imbalance controls") {
        val s = fp?.settings
        if (s == null) FotNotice("Settings unavailable.", tone = T.colors.unknown) else {
            FotKeyValueRow("Ratio", s.imbalanceRatio.toPlainString())
            FotKeyValueRow("Min volume / sample", "${s.minImbalanceVolume.toPlainString()} / ${s.minSampleSize}")
            FotKeyValueRow("Stacked levels", s.stackedMinLevels.toString())
            FotKeyValueRow("Method", EnumLabels.label(s.method))
            FotKeyValueRow("Tick size", fp.settings.tickSize.toPlainString())
            FotText("Instrument-aware settings; no universal ratio is hard-coded.", color = T.colors.textMuted, style = T.type.numericDense)
        }
    }
    FotPanelSection("Time & Sales", trailing = "BOUNDED BUFFER") {
        val ts = step.timeSales
        if (ts == null) FotNotice("Time & Sales UNAVAILABLE — no trade-event stream connected. Rows are never fabricated from candles.", tone = T.colors.unknown, testTag = "time_sales_unavailable_notice")
        else {
            FotKeyValueRow("Rows / total seen", "${ts.rows.size} / ${ts.totalTradesSeen}")
            FotNotice(ts.rows.takeLast(6).joinToString("\n") { "${fmtClock(it.timestampMs)} ${fmtBd(it.price, 2)} × ${fmtBd(it.quantity, 2)} ${EnumLabels.label(it.side)}${if (it.isBigTrade) " BIG" else ""}" }, tone = T.colors.textSecondary)
        }
    }
}

@Composable
private fun OrderFlowPanel(step: ReplayStepReport) {
    val of = step.orderFlow
    FotPanelSection("Order Flow") {
        if (of == null) FotNotice("Order Flow UNAVAILABLE.", tone = T.colors.unknown) else {
            FotKeyValueRow("Classification", EnumLabels.label(of.classification), valueColor = if (of.classification.name == "PROVIDER_VERIFIED") T.colors.positive else T.colors.warning)
            FotKeyValueRow("Note", of.classificationNote, mono = false)
            FotKeyValueRow("Proxy", if (of.isProxy) "YES — explicitly labelled" else "NO")
            FotKeyValueRow("Warnings", of.warnings.firstOrNull() ?: "none", mono = false)
        }
    }
    if (of != null) {
        FotPanelSection("Delta & CVD") {
            val cvd = of.cvd
            FotKeyValueRow("Side classification", EnumLabels.label(cvd.classification))
            FotKeyValueRow("Cumulative delta", fmtBd(cvd.cumulativeDelta, 2), valueColor = if (cvd.cumulativeDelta.signum() >= 0) T.colors.positive else T.colors.negative)
            FotKeyValueRow("Session delta", fmtBd(cvd.sessionDelta, 2))
            FotKeyValueRow("Rolling delta", fmtBd(cvd.rollingDelta, 2))
            FotKeyValueRow("CVD slope", fmt(cvd.slope, 4))
            FotKeyValueRow("Divergence", cvd.divergence.label)
            FotKeyValueRow("Price/CVD disagreement", if (cvd.priceCvdDisagreement) "YES" else "NO")
            FotKeyValueRow("Reset mode", EnumLabels.label(cvd.config.resetMode))
            if (cvd.classification.name != "PROVIDER_VERIFIED") FotNotice(cvd.classificationNote, tone = T.colors.warning)
        }
        FotPanelSection("Aggression") {
            val a = of.aggression
            FotKeyValueRow("Buy / sell volume", "${fmtBd(a.buyVolume, 2)} / ${fmtBd(a.sellVolume, 2)}")
            FotKeyValueRow("Unknown volume", fmtBd(a.unknownVolume, 2))
            FotKeyValueRow("Net delta", fmtBd(a.netDelta, 2))
            FotKeyValueRow("Dominant side", EnumLabels.label(a.dominantSide))
            FotKeyValueRow("Buy / sell share", "${fmt(a.buyShare?.times(100.0), 1, "%")} / ${fmt(a.sellShare?.times(100.0), 1, "%")}")
            if (a.unknownVolume.signum() > 0) FotText("Unknown aggressor side excluded from delta; never classified as BUY or SELL.", color = T.colors.textSecondary, style = T.type.numericDense)
        }
        FotPanelSection("Absorption hypotheses", trailing = "NEVER CONFIRMED FROM TRADES ALONE") {
            if (of.absorptionEvents.isEmpty()) FotText("No absorption hypothesis at this bar.", color = T.colors.textMuted, style = T.type.label)
            of.absorptionEvents.takeLast(4).forEach { ev: AbsorptionEvent ->
                Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FotBadge(EnumLabels.label(ev.kind), if (ev.kind == AggressorSide.BUY) FotTone.BULL else if (ev.kind == AggressorSide.SELL) FotTone.BEAR else FotTone.UNKNOWN)
                        FotBadge(EnumLabels.label(ev.status), if (ev.status == FlowHypothesisStatus.CONFIRMED) FotTone.PRIMARY else FotTone.WARNING)
                        FotText("conf ${fmt(ev.confidence, 2)}", color = T.colors.textSecondary, style = T.type.numericDense)
                    }
                    FotText(ev.note, color = T.colors.textSecondary, style = T.type.numericDense)
                }
            }
        }
        FotPanelSection("Exhaustion / failed auction / sweeps") {
            val items = of.exhaustionEvents + of.failedAuctions + of.liquiditySweeps + of.displacementEvents + of.tradeClusteringEvents + of.volumeAccelerationEvents
            if (items.isEmpty()) FotText("No flow hypotheses at this bar.", color = T.colors.textMuted, style = T.type.label)
            items.takeLast(6).forEach { h ->
                FotKeyValueRow(h.kind, "${EnumLabels.label(h.status)} · conf ${fmt(h.confidence, 2)}")
            }
        }
        FotPanelSection("Big Trade clusters") {
            val bt = step.bigTrade
            if (bt == null) FotNotice("Big Trade unavailable.", tone = T.colors.unknown) else {
                FotKeyValueRow("Mode", EnumLabels.label(bt.mode))
                FotKeyValueRow("Events / clusters", "${bt.events.size} / ${bt.clusters.size}")
                if (bt.clusters.isEmpty()) FotText("No above-threshold clusters on this window.", color = T.colors.textMuted, style = T.type.label)
                bt.clusters.takeLast(4).forEach { c ->
                    FotKeyValueRow("${EnumLabels.label(c.side)}${if (c.isProxy) " PROXY" else ""}", "${fmtBd(c.netDelta, 2)} · ${c.interpretation.label} · strength ${fmt(c.strength, 2)}")
                }
            }
        }
    }
    val dom = step.dom
    FotPanelSection("DOM / order book", trailing = "OBSERVED SNAPSHOTS ONLY") {
        if (dom == null || !dom.available) {
            FotNotice(dom?.reason ?: "DOM UNAVAILABLE — no synchronized observed order-book source connected; depth is never fabricated.", tone = T.colors.unknown, testTag = "dom_unavailable_notice")
        } else DomTable(dom)
    }
    FotPanelSection("Liquidity heatmap", trailing = "CAPTURED BOOK EVENTS ONLY") {
        val heat = step.heatmap
        if (heat == null || !heat.historyAvailable) {
            FotNotice(heat?.historyNote ?: "Heatmap UNAVAILABLE — historical liquidity cannot be reconstructed from candles.", tone = T.colors.unknown, testTag = "heatmap_unavailable_notice")
        } else {
            FotKeyValueRow("Frames", heat.frames.size.toString())
            FotKeyValueRow("Wall hypotheses", heat.wallHypotheses.size.toString())
            FotKeyValueRow("Changes / sweeps", "${heat.changes.size} / ${heat.sweeps.size}")
            FotNotice(heat.historyNote, tone = T.colors.textSecondary)
        }
    }
    FotPanelSection("Time & Sales") {
        val ts = step.timeSales
        if (ts == null) FotNotice("UNAVAILABLE — requires trade events.", tone = T.colors.unknown, testTag = "orderflow_time_sales_unavailable")
        else FotKeyValueRow("Rows", ts.rows.size.toString())
    }
}

@Composable
private fun DomTable(dom: DomAnalytics) {
    FotKeyValueRow("Venue / sync", "${dom.venue} · ${EnumLabels.label(dom.syncState)}")
    FotKeyValueRow("Best bid / ask", "${fmtBd(dom.bestBid, 2)} / ${fmtBd(dom.bestAsk, 2)}")
    FotKeyValueRow("Spread / bps", "${fmtBd(dom.spread, 2)} / ${fmt(dom.spreadBps, 2)}")
    FotKeyValueRow("Depth imbalance", fmt(dom.depthImbalance, 2))
    FotKeyValueRow("Staleness ms", dom.stalenessMs?.toString() ?: "—")
    val maxBid = dom.bids.maxOfOrNull { it.size.toDouble() }?.coerceAtLeast(1e-9) ?: 1.0
    val maxAsk = dom.asks.maxOfOrNull { it.size.toDouble() }?.coerceAtLeast(1e-9) ?: 1.0
    Spacer(Modifier.height(3.dp))
    dom.asks.take(5).reversed().forEach { lvl ->
        DepthBar(lvl.price.toPlainString(), lvl.size.toDouble(), maxAsk, T.chart.heatmapAsk, "ASK")
    }
    dom.bids.take(5).forEach { lvl ->
        DepthBar(lvl.price.toPlainString(), lvl.size.toDouble(), maxBid, T.chart.heatmapBid, "BID")
    }
}

@Composable
private fun DepthBar(price: String, size: Double, max: Double, tint: Color, side: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
        FotText(side, color = tint, style = T.type.numericDense, modifier = Modifier.width(24.dp))
        FotText(price, style = T.type.numericDense, modifier = Modifier.width(62.dp))
        Box(Modifier.weight(1f).height(6.dp).background(T.colors.surfaceRaised)) {
            Box(Modifier.fillMaxWidth((size / max).toFloat().coerceIn(0.03f, 1f)).fillMaxHeight().background(tint.copy(alpha = 0.55f)))
        }
        FotText(String.format(Locale.US, "%.2f", size), style = T.type.numericDense, modifier = Modifier.width(46.dp).padding(start = 4.dp))
    }
}

@Composable
private fun VolumeProfilePanel(step: ReplayStepReport) {
    val a = step.profileA
    val b = step.profileB
    val adaptive = step.adaptiveProfile
    FotPanelSection("Profile A · Active session / developing") {
        if (a == null) FotNotice("Profile A unavailable.", tone = T.colors.unknown) else {
            FotKeyValueRow("Window", a.windowLabel)
            FotKeyValueRow("POC", fmtBd(a.poc, 2), valueColor = T.colors.accent)
            FotKeyValueRow("VAH", fmtBd(a.vah, 2), valueColor = T.colors.info)
            FotKeyValueRow("VAL", fmtBd(a.valLevel, 2), valueColor = T.colors.info)
            FotKeyValueRow("HVN", a.hvn.take(4).joinToString(", ") { fmtBd(it, 2) }.ifBlank { "—" }, valueColor = T.colors.positive)
            FotKeyValueRow("LVN", a.lvn.take(4).joinToString(", ") { fmtBd(it, 2) }.ifBlank { "—" }, valueColor = T.colors.warning)
            FotKeyValueRow("Session high / low", "${fmtBd(a.sessionHigh, 2)} / ${fmtBd(a.sessionLow, 2)}")
            FotKeyValueRow("Developing / approximation", "${a.developing} / ${a.approximation}")
            FotKeyValueRow("Migration", "${a.migration.direction} · POC shift ${fmtBd(a.migration.pocShift, 2)}")
            FotKeyValueRow("Value state", a.migration.valueState.label)
            FotKeyValueRow("Total volume", fmtBd(a.totalVolume, 2))
            FotText(a.approximationNote ?: "Profile computed from trade events or OHLCV with explicit provenance.", color = if (a.approximation) T.colors.warning else T.colors.textSecondary, style = T.type.numericDense)
        }
    }
    FotPanelSection("Profile B · Adaptive composite / reference") {
        if (b == null) FotNotice("Profile B unavailable — needs completed prior session(s) or reference window.", tone = T.colors.unknown) else {
            FotKeyValueRow("Selected window", b.windowLabel)
            FotKeyValueRow("Window start", fmtTime(b.windowStartMs))
            FotKeyValueRow("Window end", fmtTime(b.windowEndMs))
            FotKeyValueRow("Selection reason", b.selectionReason, mono = false)
            FotKeyValueRow("Stability / confidence", "${fmt(b.stabilityScore, 2)} / ${fmt(b.confidence, 2)}")
            FotKeyValueRow("Previous selection", b.previousSelectionId ?: "none")
            FotKeyValueRow("Proposed selection", b.proposedSelectionId ?: "none")
            FotKeyValueRow("Transition / hysteresis", EnumLabels.label(b.transition))
            FotKeyValueRow("Locked / manual", "${b.locked} / ${b.manualOverride}")
            FotKeyValueRow("Version", b.version.toString())
            FotKeyValueRow("POC / VAH / VAL", "${fmtBd(b.poc, 2)} / ${fmtBd(b.vah, 2)} / ${fmtBd(b.valLevel, 2)}")
            FotKeyValueRow("HVN", b.hvn.take(4).joinToString(", ") { fmtBd(it, 2) }.ifBlank { "—" }, valueColor = T.colors.positive)
            FotKeyValueRow("LVN", b.lvn.take(4).joinToString(", ") { fmtBd(it, 2) }.ifBlank { "—" }, valueColor = T.colors.warning)
            if (adaptive != null) {
                FotKeyValueRow("Audit entries", adaptive.state.audit.size.toString())
                FotKeyValueRow("Candidates", adaptive.candidates.joinToString(", ") { "${EnumLabels.label(it.kind)}:${fmt(it.score, 2)}" })
                if (adaptive.warnings.isNotEmpty()) FotNotice(adaptive.warnings.first(), tone = T.colors.warning)
            }
        }
    }
    FotPanelSection("Profile comparison & confluence") {
        val c = step.confluence
        if (c == null) FotNotice("Confluence unavailable until both profiles exist.", tone = T.colors.unknown) else {
            FotKeyValueRow("Has confluence", if (c.hasConfluence) "YES" else "NO", valueColor = if (c.hasConfluence) T.colors.positive else T.colors.textSecondary)
            FotKeyValueRow("Total score", fmt(c.totalScore, 3))
            FotKeyValueRow("POC proximity", "${fmt(c.pocProximityTicks, 1)} ticks · score ${fmt(c.pocProximityScore, 2)}")
            FotKeyValueRow("HVN overlap", fmt(c.hvnOverlapPct, 1, "%"))
            FotKeyValueRow("LVN alignment", fmt(c.lvnAlignmentScore, 2))
            FotKeyValueRow("Value-area overlap", fmt(c.valueAreaOverlapPct, 1, "%"))
            FotKeyValueRow("Profile divergence", fmt(c.divergencePct, 1, "%"))
            FotKeyValueRow("Migration agreement", fmt(c.migrationAgreementScore, 2))
            FotKeyValueRow("Structural confluence", "${c.structuralConfluence} · ${c.structuralBias}")
            FotKeyValueRow("Parameters", c.parameters.entries.joinToString("; ") { "${it.key}=${it.value}" }.take(200), mono = false)
            if (c.notes.isNotEmpty()) FotText(c.notes.joinToString(" "), color = T.colors.textMuted, style = T.type.numericDense)
        }
    }
    if (a != null) {
        FotPanelSection("Profile A histogram", trailing = "TOP BUCKETS") {
            val maxVol = a.buckets.maxOfOrNull { it.volume.toDouble() }?.coerceAtLeast(1e-9) ?: 1.0
            val poc = a.poc
            a.buckets.sortedByDescending { it.mid }.take(16).forEach { bucket ->
                val isPoc = poc != null && bucket.priceLow <= poc && bucket.priceHigh >= poc
                Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                    FotText(fmtBd(bucket.mid, 2), style = T.type.numericDense, modifier = Modifier.width(58.dp), color = if (isPoc) T.colors.accent else T.colors.textPrimary)
                    Box(Modifier.weight(1f).height(5.dp).background(T.colors.surfaceRaised)) {
                        Box(Modifier.fillMaxWidth((bucket.volume.toDouble() / maxVol).toFloat().coerceIn(0.02f, 1f)).fillMaxHeight().background(if (isPoc) T.colors.accent else T.colors.unknown))
                    }
                }
            }
        }
    }
}

@Composable
private fun BigTradePanel(step: ReplayStepReport) {
    val bt: BigTradeResult? = step.bigTrade
    FotPanelSection("Big Trade intelligence", trailing = "ADAPTIVE THRESHOLD MODEL") {
        if (bt == null) {
            FotNotice("Big Trade UNAVAILABLE.", tone = T.colors.unknown)
            return@FotPanelSection
        }
        val modeTone = when (bt.mode) {
            BigTradeMode.VERIFIED_TRADE_MODE -> FotTone.BULL
            BigTradeMode.FOREX_PROXY_MODE -> FotTone.WARNING
            BigTradeMode.UNAVAILABLE_MODE -> FotTone.UNKNOWN
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            FotBadge(bt.mode.name, modeTone, modifier = Modifier.testTag("bigtrade_mode_badge"))
            FotBadge("DQ ${qualityLabel(bt.dataQuality)}", qualityTone(bt.dataQuality))
        }
        Spacer(Modifier.height(3.dp))
        FotKeyValueRow("True trade data", if (bt.isTrueTradeData) "YES" else "NO")
        FotKeyValueRow("Proxy used", if (bt.proxyUsed) "YES — explicitly labelled" else "NO")
        FotKeyValueRow("Confidence", fmt(bt.confidence, 2))
        bt.warnings.take(2).forEach { FotNotice(it, tone = when (bt.mode) { BigTradeMode.VERIFIED_TRADE_MODE -> T.colors.warning; else -> T.colors.warning }) }
        FotText("Mode policy: Verified trade mode needs provider-verified trade events; Forex proxy mode labels uncollapsed bar/tick pressure as proxy; Unavailable mode fabricates nothing.", color = T.colors.textMuted, style = T.type.numericDense)
    }
    if (bt != null) {
        FotPanelSection("Threshold model") {
            val th = bt.threshold
            if (th == null) FotText("No threshold model available (insufficient samples or unavailable mode).", color = T.colors.textMuted, style = T.type.label)
            else {
                FotKeyValueRow("Sample size", th.sampleSize.toString())
                FotKeyValueRow("Median / MAD", "${fmtBd(th.median, 3)} / ${fmtBd(th.mad, 3)}")
                FotKeyValueRow("Percentile", "${fmt(th.percentile, 1)} · ${fmtBd(th.percentileValue, 3)}")
                FotKeyValueRow("Threshold", fmtBd(th.threshold, 3), valueColor = T.colors.accent)
                FotKeyValueRow("Method", "${th.thresholdMethod} · vol ${th.volatilityRegime}", mono = false)
                FotKeyValueRow("Symbol / venue / session", "${th.symbol} / ${th.venue} / ${th.session}", mono = false)
                FotKeyValueRow("Timeframe / market", "${th.timeframe.label} / ${EnumLabels.label(th.marketType)}")
            }
        }
        FotPanelSection("Metrics") {
            val m = bt.metrics
            FotKeyValueRow("Big buy / sell count", "${m.bigBuyCount} / ${m.bigSellCount}")
            FotKeyValueRow("Buy / sell volume", "${fmtBd(m.bigBuyVolume, 2)} / ${fmtBd(m.bigSellVolume, 2)}")
            FotKeyValueRow("Net delta", fmtBd(m.netDelta, 2))
            FotKeyValueRow("Average trade size", fmtBd(m.averageTradeSize, 3))
            FotKeyValueRow("Aggregate notional", fmtBd(m.aggregateNotional, 2))
            FotKeyValueRow("Avg cluster duration", m.averageClusterDurationMs?.let { "${it / 1000} s" } ?: "—")
        }
        FotPanelSection("Clusters & events", trailing = "${bt.events.size} events · ${bt.clusters.size} clusters") {
            if (bt.events.isEmpty() && bt.clusters.isEmpty()) {
                FotEmptyState("No Big Trade clusters", if (bt.mode == BigTradeMode.UNAVAILABLE_MODE) "Provider-verified trade stream is NOT CONFIGURED for this market. Nothing is fabricated from candles." else "No activity crossed the adaptive threshold in this window.", compact = true)
            }
            bt.clusters.takeLast(10).reversed().forEach { c ->
                Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FotBadge(EnumLabels.label(c.side) + if (c.isProxy) " PROXY" else "", if (c.isProxy) FotTone.WARNING else if (c.side == AggressorSide.BUY) FotTone.BULL else FotTone.BEAR)
                        FotText("${fmtTime(c.startMs)} · ${c.tradeCount} trades", color = T.colors.textSecondary, style = T.type.numericDense, modifier = Modifier.weight(1f))
                    }
                    FotText("net ${fmtBd(c.netDelta, 2)} · disp ${fmtBd(c.priceDisplacement, 2)} · impact ${fmt(c.priceImpactBps, 2)} bps", style = T.type.numericDense)
                    FotText("${c.interpretation.label} · strength ${fmt(c.strength, 2)} · conf ${fmt(c.confidence, 2)}", color = if (c.interpretation.name == "NORMAL") T.colors.textSecondary else T.colors.warning, style = T.type.numericDense)
                    FotText(c.interpretationNote, color = T.colors.textMuted, style = T.type.numericDense)
                }
                if (c != bt.clusters.takeLast(10).reversed().last()) FotHairline()
            }
        }
        FotPanelSection("Events feed", trailing = "BOUNDED") {
            if (bt.events.isEmpty()) FotText("No verified individual Big Trade events.", color = T.colors.textMuted, style = T.type.label)
            bt.events.takeLast(10).reversed().forEach { e ->
                FotKeyValueRow("${EnumLabels.label(e.side)}${if (e.sideEstimated) " (EST)" else ""} ${fmtClock(e.timestampMs)}", "${fmtBd(e.price, 2)} × ${fmtBd(e.quantity, 3)} · ${fmtBd(e.thresholdMultiple, 1)}× threshold")
            }
        }
    }
}

@Composable
private fun LiquidityPanel(step: ReplayStepReport) {
    val dom = step.dom
    FotPanelSection("DOM / order book", trailing = "SYNC STATE & STALENESS") {
        if (dom == null || !dom.available) {
            FotEmptyState("DOM UNAVAILABLE", dom?.reason ?: "No synchronized observed order book. Missing depth is never fabricated or reconstructed from candles.", compact = true)
            if (dom != null) {
                FotKeyValueRow("Sync state", EnumLabels.label(dom.syncState), valueColor = T.colors.warning)
                FotKeyValueRow("Staleness", dom.stalenessMs?.let { "$it ms" } ?: "UNKNOWN")
            }
        } else {
            FotKeyValueRow("Sync state", EnumLabels.label(dom.syncState), valueColor = T.colors.positive)
            FotKeyValueRow("Observed book", if (dom.isObservedBook) "YES" else "NO")
            FotKeyValueRow("Stale", if (dom.isStale) "YES" else "NO")
            DomTable(dom)
        }
    }
    FotPanelSection("Liquidity heatmap", trailing = "HISTORICAL RESTING LIQUIDITY") {
        val heat = step.heatmap
        if (heat == null || !heat.historyAvailable) {
            FotEmptyState("HEATMAP UNAVAILABLE", heat?.historyNote ?: "Requires captured historical book events. Reconstructing depth from candles is prohibited.", compact = true)
        } else {
            FotKeyValueRow("Observed book events only", if (heat.observedBookEventsOnly) "YES" else "NO")
            FotKeyValueRow("Frames", heat.frames.size.toString())
            FotKeyValueRow("Potential walls (hypotheses)", heat.wallHypotheses.size.toString())
            FotKeyValueRow("Additions/cancellations", heat.changes.size.toString())
            FotKeyValueRow("Sweep hypotheses", heat.sweeps.size.toString())
            heat.wallHypotheses.takeLast(6).reversed().forEach { w ->
                FotKeyValueRow("Wall ${fmtBd(w.price, 2)}", "${EnumLabels.label(w.side)} · avg size ${fmtBd(w.averageSize, 2)} · ${w.persistenceFrames} frames · ${EnumLabels.label(w.status)}")
            }
            FotNotice("Wall labels are derived hypotheses from observed book snapshots, not confirmed intent.", tone = T.colors.textSecondary)
        }
    }
    FotPanelSection("Sweeps & liquidity events") {
        val sweeps = step.orderFlow?.liquiditySweeps.orEmpty()
        val structSweeps = step.structure.liquiditySweeps
        if (sweeps.isEmpty() && structSweeps.isEmpty()) FotEmptyState("No sweep events", "Liquidity sweep hypotheses require trade/flow events; no event is fabricated from synthetic OHLCV alone.", compact = true)
        sweeps.takeLast(5).forEach { h -> FotKeyValueRow("Flow sweep", "${EnumLabels.label(h.status)} · conf ${fmt(h.confidence, 2)}") }
        structSweeps.takeLast(5).forEach { s -> FotKeyValueRow("Structure sweep", "${EnumLabels.label(s.kind)} @ ${fmtBd(s.price, 2)} · ${s.note.take(60)}") }
    }
    FotPanelSection("Time & Sales", trailing = "FILTER · SEARCH · PAUSE · AUTO-SCROLL") {
        val ts = step.timeSales
        if (ts == null) FotEmptyState("TIME & SALES UNAVAILABLE", "Requires trade-event stream with timestamp, price, size, side and venue provenance. No rows are created from OHLCV.", compact = true)
        else {
            FotKeyValueRow("Buffered / filtered", "${ts.totalBuffered} / ${ts.filteredOut}")
            FotKeyValueRow("Paused / auto-scroll", "${ts.paused} / ${ts.autoScroll}")
            FotText(ts.note, color = T.colors.textMuted, style = T.type.numericDense)
        }
    }
    FotPanelSection("Market structure", trailing = "REUSES SMC DETECTOR · NO REPAINT") {
        val s = step.structure
        FotKeyValueRow("Bias", EnumLabels.label(s.bias), valueColor = if (s.bias.name.contains("BULL")) T.colors.positive else if (s.bias.name.contains("BEAR")) T.colors.negative else T.colors.unknown)
        FotKeyValueRow("HH / HL / LH / LL", "${s.hh.size} / ${s.hl.size} / ${s.lh.size} / ${s.ll.size}")
        FotKeyValueRow("BOS / CHoCH / MSS", "${s.bos.size} / ${s.choch.size} / ${s.mss.size}")
        FotKeyValueRow("Breakout / failed / reclaim", "${s.breakouts.size} / ${s.failedBreakouts.size} / ${s.reclaims.size}")
        FotKeyValueRow("Displacement / sweeps", "${s.displacement.size} / ${s.liquiditySweeps.size}")
        FotKeyValueRow("Multi-timeframe", s.multiTimeframeAlignment, mono = false)
        FotKeyValueRow("HTF confirmation", s.higherTimeframeConfirmation, mono = false)
        FotText(s.note, color = T.colors.textMuted, style = T.type.numericDense)
    }
}

@Composable
private fun MasterTraderPanel(controller: InstitutionalTerminalController, step: ReplayStepReport, autonomousController: AutonomousController?) {
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    val decision: StrategyDecision? = step.decision
    designDecision(decision)
    FotPanelSection("Master Trader institutional view", trailing = "HYPOTHESIS · EVIDENCE · RISK VETO") {
        FotNotice("Master Trader observes, analyses and proposes. The deterministic Risk Engine has final authority; AI is optional and never bypasses safeguards. No setup is mandatory.", tone = T.colors.info)
    }
    FotPanelSection("Current hypothesis & scenarios") {
        if (decision == null) {
            FotNotice("Strategy ABSTAIN: no decision for this bar.", tone = T.colors.unknown)
        } else {
            FotKeyValueRow("Dominant scenario", EnumLabels.label(decision.dominantScenario))
            FotKeyValueRow("Confidence", fmt(decision.confidence, 2) + " (pattern/setup evidence, not probability)")
            decision.scenarios.forEach { sc ->
                Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        FotBadge(sc.outlook.name, when (sc.outlook) { ScenarioOutlook.BULLISH -> FotTone.BULL; ScenarioOutlook.BEARISH -> FotTone.BEAR; ScenarioOutlook.NEUTRAL -> FotTone.NEUTRAL }, modifier = Modifier.testTag("scenario_${sc.outlook.name.lowercase(Locale.US)}"))
                        if (sc.active) FotBadge("ACTIVE", FotTone.PRIMARY)
                        FotText(sc.title, style = T.type.label, modifier = Modifier.weight(1f), maxLines = 2)
                    }
                    FotText("Conditions: ${sc.conditions.joinToString("; ").take(240)}", color = T.colors.textSecondary, style = T.type.numericDense)
                    FotText("Invalidation: ${sc.invalidation}", color = T.colors.warning, style = T.type.numericDense)
                }
            }
        }
    }
    if (decision != null) {
        FotPanelSection("Evidence") {
            if (decision.evidence.isEmpty()) FotText("No supporting evidence passed all required gates.", color = T.colors.textMuted, style = T.type.label)
            decision.evidence.take(8).forEach { FotText("+ $it", color = T.colors.textPrimary, style = T.type.numericDense, modifier = Modifier.padding(vertical = 1.dp)) }
        }
        FotPanelSection("Counter-evidence & critique") {
            if (decision.counterEvidence.isEmpty()) FotText("No counter-evidence recorded.", color = T.colors.textMuted, style = T.type.label)
            decision.counterEvidence.take(8).forEach { FotText("− $it", color = T.colors.warning, style = T.type.numericDense, modifier = Modifier.padding(vertical = 1.dp)) }
        }
        FotPanelSection("Risk verdict & paper decision") {
            RealRiskDisplay(decision)
            FotKeyValueRow("Action", EnumLabels.label(decision.action), valueColor = if (decision.action.name == "ENTER_PAPER") T.colors.positive else T.colors.textSecondary)
            FotKeyValueRow("Risk status", EnumLabels.label(decision.riskStatus), valueColor = if (decision.riskStatus == RiskState.PASS) T.colors.positive else T.colors.negative)
            if (decision.riskReasons.isNotEmpty()) decision.riskReasons.forEach { FotText("• $it", color = T.colors.textSecondary, style = T.type.numericDense) }
            FotKeyValueRow("Invalidation", decision.invalidation, valueColor = T.colors.warning, mono = false)
            FotKeyValueRow("Strategy status", "${decision.strategyVersionLabel} · ${decision.strategyVersion}")
        }
    }
    FotPanelSection("Master Trader cycle", trailing = "AUTONOMOUS CONTROLLER") {
        if (autonomousController == null) {
            FotNotice("Autonomous controller not attached on this route.", tone = T.colors.unknown)
        } else {
            FotButton(
                text = if (running) "Running analysis..." else "Run Master Trader cycle (paper only)",
                onClick = {
                    if (!running) {
                        running = true
                        scope.launch {
                            runCatching { withContext(Dispatchers.Default) { autonomousController.runMasterCycle() } }
                            running = false
                        }
                    }
                },
                enabled = !running, loading = running, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL,
                modifier = Modifier.fillMaxWidth(), testTag = "institutional_run_master_cycle",
            )
            val report = autonomousController.latestMasterReport
            if (report == null) {
                FotText("No Master Trader cycle run yet in this session.", color = T.colors.textMuted, style = T.type.label)
            } else {
                FotKeyValueRow("Cycle", report.cycleId.take(16))
                FotKeyValueRow("Status", report.status, mono = false)
                FotKeyValueRow("Action", EnumLabels.label(report.action))
                FotKeyValueRow("Risk", "${EnumLabels.label(report.risk.state)} · ${report.risk.reasons.firstOrNull() ?: "deterministic evaluation"}", mono = false)
                FotKeyValueRow("Regime", report.regime)
                FotKeyValueRow("Data quality", "${EnumLabels.label(report.dataQuality)}${if (report.simulatedOnly) " · SIMULATED ONLY" else ""}")
                report.institutionalStrategy?.let { inst ->
                    FotKeyValueRow("Institutional action", "${inst.action} · risk ${inst.riskStatus}", valueColor = if (inst.action == "ENTER_PAPER") T.colors.positive else T.colors.textSecondary)
                    FotKeyValueRow("Institutional scenario", inst.dominantScenario)
                    FotKeyValueRow("Strategy version", inst.strategyVersion)
                    FotKeyValueRow("Big Trade mode", inst.bigTradeMode)
                    FotKeyValueRow("Profile configuration", inst.profileConfiguration, mono = false)
                    FotText("Evidence: ${inst.evidence.take(3).joinToString("; ").take(220).ifBlank { "none" }}", color = T.colors.textSecondary, style = T.type.numericDense)
                    FotText("Counter-evidence: ${inst.counterEvidence.take(3).joinToString("; ").take(220).ifBlank { "none" }}", color = T.colors.warning, style = T.type.numericDense)
                    FotText("Invalidation: ${inst.invalidation}", color = T.colors.warning, style = T.type.numericDense)
                }
                report.warnings.take(3).forEach { FotNotice(it, tone = T.colors.warning) }
            }
        }
    }
    FotPanelSection("Decision history") {
        val history = controller.terminalHistorySnapshot()
        if (history.isEmpty()) FotText("Decision history is recorded per decision ID when the bar changes (replay step or refresh).", color = T.colors.textMuted, style = T.type.label)
        history.take(10).forEach { h -> FotKeyValueRow(h.first, h.second) }
    }
}

@Composable
private fun RealRiskDisplay(decision: StrategyDecision) {
    val p = decision.riskProposal
    if (p == null) {
        FotText("No paper proposal. Checks: ${decision.riskChecks.joinToString("; ").take(220)}", color = T.colors.textSecondary, style = T.type.numericDense)
    } else {
        FotKeyValueRow("Proposal", "${EnumLabels.label(p.direction)} entry ${fmtBd(p.entry, 2)} stop ${fmtBd(p.stopLoss, 2)} target ${fmtBd(p.takeProfit, 2)}")
        FotKeyValueRow("R:R", fmt(decision.riskRewardRatio, 2))
        FotKeyValueRow("Risk checks", decision.riskChecks.joinToString("; ").take(220), mono = false)
    }
}

@Composable
private fun designDecision(decision: StrategyDecision?) {
    // Reserved slot to keep composition stable if decision becomes null; nothing is fabricated.
    if (decision == null) FotText("ABSTAIN — no model guess presented as market fact.", color = T.colors.unknown, style = T.type.numericDense)
}

@Composable
private fun StrategyResearchPanel(
    controller: InstitutionalTerminalController,
    researchBusy: Boolean,
    onRunResearch: () -> Unit,
    onStepReplay: (Int) -> Unit,
) {
    val bundle = controller.researchBundle
    FotPanelSection("Research configuration") {
        val tpl = controller.currentTemplate()
        FotKeyValueRow("Template", tpl.name, mono = false)
        FotKeyValueRow("Profile preset", tpl.profilePreset)
        FotKeyValueRow("Market", EnumLabels.label(controller.currentMarketType()))
        FotKeyValueRow("Execution mode", tpl.executionMode, mono = false)
        FotKeyValueRow("Research status", controller.researchStatus, mono = false)
        FotText("Walk-forward, out-of-sample and A–G ablation use the shared execution engine and point-in-time data. Synthetic fixtures are INCONCLUSIVE for edge claims.", color = T.colors.textSecondary, style = T.type.numericDense)
        Spacer(Modifier.height(6.dp))
        FotButton(
            text = if (researchBusy) "Running ablation + walk-forward..." else "Run A–G ablation + walk-forward",
            onClick = onRunResearch, enabled = !researchBusy, loading = researchBusy,
            modifier = Modifier.fillMaxWidth(), testTag = "institutional_run_research",
        )
    }
    if (bundle == null) {
        FotPanelSection("Results") { FotEmptyState("Research not run", "Run the ablation suite to compute variants A–G, walk-forward folds, metrics and a JVM performance probe.", compact = true) }
        return
    }
    FotPanelSection("A–G ablation", trailing = bundle.ablation.verdict) {
        FotText(bundle.ablation.verdictNote, color = if (bundle.ablation.verdict == "INCONCLUSIVE") T.colors.warning else T.colors.textSecondary, style = T.type.label)
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
            FotText("VAR", style = T.type.numericDense, color = T.colors.textSecondary, modifier = Modifier.width(28.dp))
            FotText("N", style = T.type.numericDense, color = T.colors.textSecondary, modifier = Modifier.width(26.dp))
            FotText("NET %", style = T.type.numericDense, color = T.colors.textSecondary, modifier = Modifier.weight(1f))
            FotText("DD %", style = T.type.numericDense, color = T.colors.textSecondary, modifier = Modifier.width(42.dp))
            FotText("PF", style = T.type.numericDense, color = T.colors.textSecondary, modifier = Modifier.width(38.dp))
        }
        bundle.ablation.rows.forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                FotText(row.variant.code, style = T.type.numericDense, color = T.colors.accent, modifier = Modifier.width(28.dp))
                FotText(row.tradeCount.toString(), style = T.type.numericDense, modifier = Modifier.width(26.dp))
                FotText(fmt(row.netReturnPct, 2), style = T.type.numericDense, modifier = Modifier.weight(1f), color = if ((row.netReturnPct ?: 0.0) >= 0) T.colors.positive else T.colors.negative)
                FotText(fmt(row.maxDrawdownPct, 2), style = T.type.numericDense, modifier = Modifier.width(42.dp))
                FotText(fmt(row.profitFactor, 2), style = T.type.numericDense, modifier = Modifier.width(38.dp))
            }
            FotText("${row.variant.label} · ${EnumLabels.label(row.status)} · ${row.note}", color = T.colors.textMuted, style = T.type.numericDense, modifier = Modifier.padding(bottom = 3.dp))
        }
        bundle.ablation.warnings.forEach { FotNotice(it, tone = T.colors.warning) }
    }
    FotPanelSection("Walk-forward · out-of-sample", trailing = bundle.walkForward.verdict) {
        val wf: InstitutionalWalkForwardReport = bundle.walkForward
        FotKeyValueRow("Variant", wf.variant.label, mono = false)
        FotKeyValueRow("Folds / test trades", "${wf.folds.size} / ${wf.totalTestTrades}")
        FotKeyValueRow("Compounded test return", fmt(wf.compoundedTestReturnPct, 2, "%"))
        FotKeyValueRow("Point-in-time OOS", if (wf.pointInTimeOos) "YES" else "NO")
        FotText(wf.verdictNote, color = if (wf.verdict == "INCONCLUSIVE") T.colors.warning else T.colors.textSecondary, style = T.type.label)
        wf.folds.take(6).forEach { f ->
            FotKeyValueRow("Fold ${f.fold}", "TA ${fmt(f.selectedValueAreaPct, 0, "%")} · train ${f.trainTrades} · test ${f.testTrades} · ret ${fmt(f.testNetReturnPct, 2, "%")} · DD ${fmt(f.testMaxDrawdownPct, 2, "%")}")
        }
        wf.limitations.take(2).forEach { FotText("• $it", color = T.colors.textMuted, style = T.type.numericDense) }
    }
    FotPanelSection("Adaptive full strategy backtest", trailing = bundle.adaptiveBacktest.status) {
        val r = bundle.adaptiveBacktest
        FotKeyValueRow("Data mode", r.dataMode, mono = false)
        FotKeyValueRow("Evaluated bars", r.evaluatedBars.toString())
        FotKeyValueRow("Decisions E/W/A/X", "${r.entryPaperDecisions}/${r.waitDecisions}/${r.abstainDecisions}/${r.exitDecisions}")
        FotKeyValueRow("Look-ahead guard / point-in-time", "${r.lookAheadGuard} / ${r.pointInTimeData}")
        FotKeyValueRow("Synthetic only", r.syntheticOnly.toString())
        FotKeyValueRow("Config hash", r.configHash.take(16))
        FotKeyValueRow("Data fingerprint", r.dataFingerprint.take(16))
        val m = r.metrics
        if (m != null) {
            FotKeyValueRow("Trades / sample", "${m.tradeCount} / ${m.sampleSize}")
            FotKeyValueRow("Net return / DD", "${fmt(m.netReturnPct, 2, "%")} / ${fmt(m.maxDrawdownPct, 2, "%")}")
            FotKeyValueRow("Profit factor / expectancy R", "${fmt(m.profitFactor, 2)} / ${fmt(m.expectancyR, 2)}")
        }
        r.limitations.take(2).forEach { FotText("• $it", color = T.colors.textMuted, style = T.type.numericDense) }
        r.warnings.take(2).forEach { FotNotice(it, tone = T.colors.warning) }
    }
    FotPanelSection("Performance probe", trailing = "JVM SYNTHETIC BENCHMARK") {
        val perf = bundle.performance
        perf.measurements.forEach { m ->
            FotKeyValueRow(m.name, "${m.elapsedMs.let { String.format(Locale.US, "%.2f", it) }} ms · ${String.format(Locale.US, "%.0f", m.operationsPerSecond)} ops/s")
            FotText(m.note, color = T.colors.textMuted, style = T.type.numericDense)
        }
        FotText(perf.disclaimer, color = T.colors.warning, style = T.type.numericDense)
        FotText("Bounded structures: ${perf.boundedStructures.joinToString(", ")}", color = T.colors.textMuted, style = T.type.numericDense)
    }
}

@Composable
private fun ReplayPanel(controller: InstitutionalTerminalController, step: ReplayStepReport) {
    val state = controller.terminal.state
    FotPanelSection("Replay controls", trailing = "FUTURE BARS HIDDEN") {
        FotKeyValueRow("Replay state", controller.terminal.replayLabel(), mono = false)
        FotKeyValueRow("Point-in-time as-of", fmtTime(step.asOfMs))
        FotKeyValueRow("Bar index", "${step.index} · ${step.quantTimeframe.label}")
        Spacer(Modifier.height(5.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            FotButton(if (state.replayIndex == null) "Enter replay" else "Exit replay", { controller.terminal.toggleReplay() }, testTag = "replay_toggle", size = FotButtonSize.COMPACT)
            FotIconButton(Icons.Filled.SkipPrevious, "Step back one bar", { controller.terminal.stepReplay(-1) }, testTag = "replay_step_back")
            FotIconButton(Icons.Filled.PlayArrow, "Step forward one bar", { controller.terminal.stepReplay(1) }, tint = T.colors.accent, testTag = "replay_step_forward")
            FotIconButton(Icons.Filled.SkipNext, "Step forward five bars", { controller.terminal.stepReplay(5) }, testTag = "replay_step_forward_5")
        }
        FotText("Replay uses the shared TerminalController viewport and hides future bars. Every engine call receives only data at or before the replay bar.", color = T.colors.textSecondary, style = T.type.numericDense)
    }
    FotPanelSection("Look-ahead & repaint guards") {
        FotKeyValueRow("Look-ahead guard", if (step.lookAheadGuard) "ENFORCED" else "CHECK FAILED", valueColor = if (step.lookAheadGuard) T.colors.positive else T.colors.negative)
        FotKeyValueRow("Profile B history", step.profileB?.windowLabel ?: "unavailable")
        FotKeyValueRow("Profile B audit version", step.profileB?.version?.toString() ?: "—")
        FotKeyValueRow("Adaptive selection", step.adaptiveProfile?.profile?.windowLabel ?: "unavailable")
        FotKeyValueRow("Structure as-of index", step.structure.asOfIndex.toString())
        FotKeyValueRow("Market structure bars", step.structure.barCount.toString())
        FotText("No future-data leakage: Profile B uses only completed prior windows before ${fmtTime(step.asOfMs)}; structure annotations use confirmed-at indices only.", color = T.colors.textMuted, style = T.type.numericDense)
    }
    FotPanelSection("Data modes & provenance") {
        step.dataModeNotes.forEach { note -> FotText("• $note", color = T.colors.textSecondary, style = T.type.numericDense, modifier = Modifier.padding(vertical = 1.dp)) }
    }
    FotPanelSection("Replay reconstruction") {
        FotKeyValueRow("Profile A POC", fmtBd(step.profileA?.poc, 2))
        FotKeyValueRow("Profile B POC", fmtBd(step.profileB?.poc, 2))
        val fpForMode = step.footprint
        FotKeyValueRow("Footprint", when { fpForMode == null -> "Unavailable"; fpForMode.approximationUsed -> "OHLCV APPROX (labelled)"; else -> "GENUINE TRADE EVENTS" })
        FotKeyValueRow("Big Trade", (step.bigTrade?.mode?.let { EnumLabels.label(it) } ?: "Unavailable"))
        FotKeyValueRow("Order flow classification", (step.orderFlow?.classification?.let { EnumLabels.label(it) } ?: "Unavailable"))
        FotKeyValueRow("DOM / Heatmap", "${if (step.dom?.available == true) "OBSERVED" else "UNAVAILABLE"} / ${if (step.heatmap?.historyAvailable == true) "CAPTURED" else "UNAVAILABLE"}")
        FotKeyValueRow("Decision", "${(step.decision?.action?.let { EnumLabels.label(it) } ?: "Abstain")} · risk ${(step.decision?.riskStatus?.let { EnumLabels.label(it) } ?: "Unknown")}")
    }
}

@Composable
private fun PaperTradingPanel(controller: InstitutionalTerminalController, step: ReplayStepReport) {
    val decision = step.decision
    val canRequest = decision != null && decision.action.name == "ENTER_PAPER" && decision.riskStatus == RiskState.PASS && decision.riskProposal != null
    FotPanelSection("Paper trading", trailing = "RESEARCH & PAPER ONLY · NO LIVE BROKER") {
        FotNotice("No live-money trading exists in FOT. Paper entry requests require the strategy action Enter paper and a deterministic Risk Engine Pass. Existing paper-trading engine remains the execution source of truth.", tone = T.colors.info)
        DecisionSummary(step, compact = true)
        Spacer(Modifier.height(6.dp))
        FotButton(
            text = if (canRequest) "Request simulated paper entry" else "Paper entry unavailable (${(decision?.action?.let { EnumLabels.label(it) } ?: "Abstain")} / risk ${(decision?.riskStatus?.let { EnumLabels.label(it) } ?: "Unknown")})",
            onClick = { controller.requestPaperTicket(decision) },
            enabled = canRequest, modifier = Modifier.fillMaxWidth(), testTag = "institutional_request_paper_ticket",
        )
        if (controller.lastActionMessage.isNotBlank()) {
            FotNotice(controller.lastActionMessage, tone = if (canRequest) T.colors.positive else T.colors.warning, testTag = "institutional_action_message")
        }
    }
    FotPanelSection("Risk engine checks") {
        if (decision == null) FotText("No decision.", color = T.colors.textMuted, style = T.type.label)
        else {
            FotKeyValueRow("Risk verdict", EnumLabels.label(decision.riskStatus), valueColor = if (decision.riskStatus == RiskState.PASS) T.colors.positive else T.colors.negative)
            decision.riskChecks.take(10).forEach { FotText("• $it", color = T.colors.textSecondary, style = T.type.numericDense) }
            decision.riskReasons.take(5).forEach { FotText("! $it", color = T.colors.warning, style = T.type.numericDense) }
            RealRiskDisplay(decision)
        }
    }
    FotPanelSection("Simulated paper tickets", trailing = "${controller.paperTickets.size} logged") {
        if (controller.paperTickets.isEmpty()) FotEmptyState("No paper tickets", "Only Enter paper + Risk Pass decisions can log a simulated ticket; nothing is sent to a broker.", compact = true)
        controller.paperTickets.forEach { t ->
            Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    FotBadge(t.side, if (t.side == "LONG") FotTone.BULL else FotTone.BEAR)
                    FotText("${t.id} · ${t.symbol}", style = T.type.label, modifier = Modifier.weight(1f))
                    FotText("NO BROKER ORDER", color = T.colors.warning, style = T.type.numericDense)
                }
                FotText("entry ${t.entryPrice} · stop ${t.stopPrice} · target ${t.targetPrice} · qty ${t.quantity} · ${fmtTime(t.openedAtMs)}", color = T.colors.textSecondary, style = T.type.numericDense)
                FotText(t.status, color = T.colors.textMuted, style = T.type.numericDense)
            }
            FotHairline()
        }
    }
}

@Composable
private fun MobileBottomNav(controller: InstitutionalTerminalController, onMore: () -> Unit, onToggleChart: () -> Unit, chartExpanded: Boolean) {
    val primary = listOf(
        InstitutionalWorkspace.TRADING_FOCUS to "Focus",
        InstitutionalWorkspace.FOOTPRINT to "Footprint",
        InstitutionalWorkspace.ORDER_FLOW to "Flow",
        InstitutionalWorkspace.VOLUME_PROFILE to "Profile",
        InstitutionalWorkspace.BIG_TRADE to "BigTrade",
    )
    Column(Modifier.fillMaxWidth().background(T.colors.surface)) {
        FotHairline()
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
private fun MobileMoreSheet(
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
private fun BottomStatusBar(controller: InstitutionalTerminalController, step: ReplayStepReport, snapshot: com.fot.core.marketdata.SeriesSnapshot, quality: QuantDataQuality?) {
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
private fun WorkspaceDialog(controller: InstitutionalTerminalController, onDismiss: () -> Unit) {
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
private fun OverlaySettingsDialog(controller: InstitutionalTerminalController, onDismiss: () -> Unit) {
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
private fun TemplateDialog(controller: InstitutionalTerminalController, onDismiss: () -> Unit) {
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
private fun TerminalSettingsDialog(controller: InstitutionalTerminalController, onDismiss: () -> Unit) {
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

private fun parseHex(hex: String, fallback: Color): Color = runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)

/** V5 N04 terminal shortcuts; returns true when [ev] was one. */
internal fun institutionalShortcut(ev: androidx.compose.ui.input.key.KeyEvent, controller: InstitutionalTerminalController): Boolean {
    if (ev.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return false
    if (ev.isCtrlPressed || ev.isMetaPressed || ev.isAltPressed) return false
    val all = InstitutionalWorkspace.entries
    val i = all.indexOf(controller.workspace).coerceAtLeast(0)
    when (ev.key) {
        androidx.compose.ui.input.key.Key.LeftBracket -> controller.selectWorkspace(all[(i - 1).mod(all.size)])
        androidx.compose.ui.input.key.Key.RightBracket -> controller.selectWorkspace(all[(i + 1).mod(all.size)])
        androidx.compose.ui.input.key.Key.R -> controller.terminal.toggleReplay()
        else -> return false
    }
    return true
}
