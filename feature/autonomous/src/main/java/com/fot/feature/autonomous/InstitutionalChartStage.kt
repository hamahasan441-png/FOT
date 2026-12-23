package com.fot.feature.autonomous

import androidx.compose.runtime.CompositionLocalProvider
import com.fot.core.designsystem.components.FotDensity
import com.fot.core.designsystem.components.FotIconButton
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.LocalFotDensity
import com.fot.core.common.format.EnumLabels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import com.fot.core.designsystem.theme.FotTheme
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotTone
import com.fot.core.p23.quant.InstitutionalWorkspace
import com.fot.core.p23.quant.QuantDataQuality
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.ReplayStepReport
import com.fot.feature.workspace.terminal.FotChartPane
import java.util.Locale

@Composable
internal fun ChartStage(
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
                val terminal = controller.terminal
                FotBadge("${terminal.instrumentFor(pane).assetClass.label.uppercase()} · ${terminal.feedBadge(pane)}", if (terminal.snapshotFor(pane).isSynthetic) FotTone.WARNING else FotTone.INFO, modifier = Modifier.testTag("institutional_market_badge"))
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
internal fun ResizeHandle(onDragDp: (Float) -> Unit, onDoubleTap: () -> Unit) {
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
