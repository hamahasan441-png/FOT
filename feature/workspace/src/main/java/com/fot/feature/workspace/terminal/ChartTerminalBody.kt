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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.fot.core.charts.engine.ChartPaneLayout
import com.fot.core.charts.template.ChartLayers
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.theme.FotTheme

/** The chart panes; V5 C03 adds the evidence side panel or sheet and the evidence link prompt around them. */
@Composable
internal fun PaneGrid(controller: TerminalController, modifier: Modifier = Modifier) {
    EvidenceHost(controller, modifier) { inner -> PaneGridCharts(controller, inner) }
}

@Composable
private fun PaneGridCharts(controller: TerminalController, modifier: Modifier = Modifier) {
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
internal fun WorkspaceBody(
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
                // V5 N05: a layout saved on a wider window keeps the chart at least CHART_MIN_DP wide here.
                BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val showLeft = !workspace.leftCollapsed && workspace.leftPanel != "NONE"
                val showRight = !workspace.rightCollapsed && workspace.rightPanel != "NONE"
                val (leftDp, rightDp) = fitSidePanels(
                    availableDp = maxWidth.value.toInt(),
                    leftDp = if (showLeft) workspace.leftWidthDp else 0,
                    rightDp = if (showRight) workspace.rightWidthDp else 0,
                )
                Row(modifier = Modifier.fillMaxSize()) {
                    if (showLeft) {
                        TerminalPanelHost(
                            panelId = workspace.leftPanel,
                            controller = controller,
                            modifier = Modifier.width(leftDp.dp).fillMaxHeight(),
                            onClose = { controller.updateWorkspace { it.copy(leftCollapsed = true) } },
                            onOpenStrategyBuilder = onOpenStrategyBuilder,
                            onOpenCanonical = onOpenCanonical,
                        )
                        Box(Modifier.width(1.dp).fillMaxHeight().background(colors.borderSubtle))
                    }
                    PaneGrid(controller, modifier = Modifier.weight(1f).fillMaxHeight())
                    if (showRight) {
                        Box(Modifier.width(1.dp).fillMaxHeight().background(colors.borderSubtle))
                        TerminalPanelHost(
                            panelId = workspace.rightPanel,
                            controller = controller,
                            modifier = Modifier.width(rightDp.dp).fillMaxHeight(),
                            onClose = { controller.updateWorkspace { it.copy(rightCollapsed = true) } },
                            onOpenStrategyBuilder = onOpenStrategyBuilder,
                            onOpenCanonical = onOpenCanonical,
                        )
                    }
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

/** V5 N05: the minimum chart width kept between side panels when a layout is restored on a narrower window. */
const val CHART_MIN_DP = 320

/**
 * V5 N05: fits the saved side-panel widths into [availableDp], shrinking both in proportion so the
 * chart keeps [CHART_MIN_DP]. Widths that already fit are returned unchanged.
 */
fun fitSidePanels(availableDp: Int, leftDp: Int, rightDp: Int, chartMinDp: Int = CHART_MIN_DP): Pair<Int, Int> {
    val total = leftDp + rightDp
    if (total == 0 || total + chartMinDp <= availableDp) return leftDp to rightDp
    val budget = (availableDp - chartMinDp).coerceAtLeast(0)
    val left = (leftDp.toLong() * budget / total).toInt()
    return left to (budget - left).coerceAtMost(rightDp)
}
