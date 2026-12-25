package com.fot.feature.workspace.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Tune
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
import com.fot.core.charts.engine.ChartPaneState
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotIconButton
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.fx.fotBar
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.theme.FotWidthClass

/**
 * The chart, with one bar above it. The bar names the market and the source of its prices; everything else is in the
 * toolbox ([ChartToolbox]), which opens on demand, or in a panel that the owner opened. The full chart
 * ([TerminalController.immersive]) keeps one thin line, and the shell hides its bars.
 *
 * Focus Mode and Workspace Mode share the same [TerminalController] and therefore the same chart state (symbol,
 * timeframe, layout, indicators, overlays, replay, drawings, templates).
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
    /** V5 N03: the workspace selector of the Unified Terminal, or null where a strip shows the workspaces. */
    workspaceSelector: (@Composable () -> Unit)? = null,
) {
    val state = controller.state
    var showDrawingTools by remember { mutableStateOf(false) }
    val immersive = controller.immersive
    BoxWithConstraints(modifier.fillMaxSize().testTag("chart_terminal_screen")) {
        val toolboxHeight = maxHeight * TOOLBOX_PART
        // A low window keeps its height for the chart.
        val compact = FotWidthClass.forWidth(maxWidth) == FotWidthClass.COMPACT
        val quickActions = maxHeight >= FotTheme.tokens.space.touchTarget * QUICK_ACTIONS_FROM
        Column(Modifier.fillMaxSize()) {
            if (immersive) FullChartLine(controller, onOpenQuantOs) else {
                ChartBar(controller, showDrawingTools, { showDrawingTools = !showDrawingTools }, workspaceSelector)
                controller.toolbox?.let { tab ->
                    ChartToolbox(controller, tab, onOpenTemplates, onOpenStrategyBuilder, onOpenQuantOs, onOpenInstitutionalTerminal, Modifier.heightIn(max = toolboxHeight))
                }
                controller.sessionWarning?.let { warning ->
                    Text(warning, color = FotTheme.tokens.colors.warning, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(horizontal = 8.dp).testTag("terminal_session_warning"))
                }
            }
            // A run that plays has its own place, its own steps and its own controls below the chart.
            val player = controller.player
            if (state.replayAsOfMs != null && player == null) ReplayBanner(controller)
            if (player == null) controller.researchRunOn(state.activePane())?.let { ResearchRunStrip(controller, it) }
            if (!immersive && showDrawingTools) DrawingToolbar(controller, onClose = { showDrawingTools = false })

            // ---------------------------------------------------------------- chart and the panels that are open
            if (state.mode == ChartMode.FOCUS || immersive) {
                PaneGrid(controller, modifier = Modifier.weight(1f).fillMaxWidth())
                controller.focusPanel?.takeIf { !immersive }?.let { panel ->
                    TerminalPanelHost(
                        panelId = panel,
                        controller = controller,
                        modifier = Modifier.fillMaxWidth().height(200.dp).border(1.dp, FotTheme.tokens.colors.borderSubtle, RoundedCornerShape(4.dp)),
                        onClose = { controller.focusPanel = null },
                        onOpenStrategyBuilder = onOpenStrategyBuilder,
                        onOpenCanonical = onOpenCanonical,
                    )
                }
            } else {
                WorkspaceBody(
                    controller = controller,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    compactPanel = controller.compactPanel,
                    compactPanelOpen = controller.compactPanelOpen,
                    onCompactPanelOpen = { controller.compactPanelOpen = it },
                    onOpenStrategyBuilder = onOpenStrategyBuilder,
                    onOpenCanonical = onOpenCanonical,
                )
            }
            if (player != null) PlaybackDeck(controller, player)
            else if (!immersive && quickActions) ChartQuickActions(controller, compact)
        }
    }
}

/** Market, bar size and the source of the prices, then the pen, the toolbox and the full chart. */
@Composable
private fun ChartBar(controller: TerminalController, drawing: Boolean, onDraw: () -> Unit, workspaceSelector: (@Composable () -> Unit)?) {
    val t = FotTheme.tokens
    val pane = controller.state.activePane()
    val snapshot = controller.snapshotFor(pane)
    Row(
        Modifier.fillMaxWidth().fotBar(lineAtBottom = true).padding(start = t.space.space2).testTag("terminal_global_header"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(t.space.space2), verticalAlignment = Alignment.CenterVertically) {
            FotButton("${controller.symbolOf(pane)} · ${pane.timeframeLabel}", { controller.openToolbox(ChartToolboxTab.MARKET) }, selected = controller.toolbox == ChartToolboxTab.MARKET, size = FotButtonSize.COMPACT, testTag = "terminal_market_button")
            workspaceSelector?.invoke()
            FotBadge(
                text = controller.feedBadge(pane),
                tone = if (snapshot.isSynthetic || snapshot.quality?.liveLabelAllowed != true) FotTone.WARNING else FotTone.NEUTRAL,
                modifier = Modifier.testTag("terminal_feed_badge"),
            )
        }
        fun tint(on: Boolean) = if (on) t.colors.accent else t.colors.textSecondary
        FotIconButton(Icons.Filled.Edit, if (drawing) "Close the drawing tools" else "Drawing tools", onDraw, tint = tint(drawing), testTag = "terminal_draw_toggle")
        FotIconButton(Icons.Filled.Tune, if (controller.toolbox != null) "Close the chart tools" else "Chart tools", { controller.openToolbox(null) }, tint = tint(controller.toolbox != null), testTag = "terminal_tools_toggle")
        FotIconButton(Icons.Filled.Fullscreen, "Full chart", { controller.immersive = true }, tint = tint(false), testTag = "terminal_immersive_toggle")
    }
}

/** What the prices of [pane] are. It stands wherever the bars of the app are hidden, so that nobody takes made prices for real ones. */
@Composable
internal fun PriceSource(controller: TerminalController, pane: ChartPaneState, modifier: Modifier = Modifier) = Text(
    "${controller.symbolOf(pane)} ${pane.timeframeLabel} · ${if (controller.snapshotFor(pane).isSynthetic) "SYNTHETIC DEMO" else controller.feedBadge(pane)}",
    color = FotTheme.tokens.colors.textSecondary, style = FotTheme.tokens.type.caption, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier.testTag("price_source"),
)

/** The only line above a full chart. It still says what the prices are. */
@Composable
private fun FullChartLine(controller: TerminalController, onOpenMasterAi: (() -> Unit)?) {
    val t = FotTheme.tokens
    val pane = controller.state.activePane()
    Row(Modifier.fillMaxWidth().padding(horizontal = t.space.space2).testTag("terminal_full_chart_line"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
        PriceSource(controller, pane, Modifier.weight(1f))
        if (onOpenMasterAi != null) FotButton("Master AI", onOpenMasterAi, variant = FotButtonVariant.GHOST, size = FotButtonSize.COMPACT, testTag = "terminal_full_master_ai")
        LocalSpeakToMasterAi.current?.let { FotButton("Speak", it, variant = FotButtonVariant.GHOST, size = FotButtonSize.COMPACT, testTag = "terminal_full_speak") }
        FotButton("Show controls", { controller.immersive = false }, variant = FotButtonVariant.GHOST, size = FotButtonSize.COMPACT, testTag = "terminal_exit_immersive")
    }
}

/** Where a replay stands and its steps, next to each other. */
@Composable
private fun ReplayBanner(controller: TerminalController) {
    val t = FotTheme.tokens
    Row(
        Modifier.fillMaxWidth().background(t.colors.warningSubtle).padding(horizontal = t.space.space2),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.space.space1),
    ) {
        Text(controller.replayLabel(), color = t.colors.warning, style = t.type.caption, modifier = Modifier.weight(1f).testTag("terminal_replay_banner"))
        FotButton("◀", { controller.stepReplay(-1) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.COMPACT, testTag = "terminal_replay_back")
        FotButton("▶", { controller.stepReplay(1) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.COMPACT, testTag = "terminal_replay_forward")
        FotButton("End", { controller.toggleReplay() }, variant = FotButtonVariant.GHOST, size = FotButtonSize.COMPACT, testTag = "terminal_replay_end")
    }
}

/** The toolbox never takes more of the screen than this. */
private const val TOOLBOX_PART = 0.45f

/** The quick actions need a window that is this many touch targets high. */
private const val QUICK_ACTIONS_FROM = 10
