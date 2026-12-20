package com.fot.feature.workspace.terminal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.fot.core.charts.legend.LayerQuality
import com.fot.core.charts.legend.LayerStroke
import com.fot.core.charts.legend.LegendEntry
import com.fot.core.charts.legend.LegendSwatchRole
import com.fot.core.charts.orderflow.FlowPaneLayout
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotDisclosure
import com.fot.core.designsystem.components.FotIconButton
import com.fot.core.designsystem.components.FotSheet
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.theme.FotChartTokens
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.theme.FotWidthClass
import com.fot.core.designsystem.theme.currentFotWindowClass

/**
 * V5 C02 chart legend: every active order-flow layer with its swatch (colour role and stroke
 * style), name and data-quality state. Collapsible ([FotDisclosure]) on Medium and wider; on
 * Compact it opens in a bottom sheet ([FotSheet]). The state shown is the model's; the legend
 * never decides a quality itself.
 *
 * @param onPaneResize when set, delta / CVD rows get height controls; the argument is a signed
 *   fraction step (the caller clamps to [FlowPaneLayout.MIN_FRACTION]..[FlowPaneLayout.MAX_FRACTION]).
 */
@Composable
fun FotChartLegend(
    entries: List<LegendEntry>,
    modifier: Modifier = Modifier,
    compact: Boolean = !currentFotWindowClass().width.atLeast(FotWidthClass.MEDIUM),
    onPaneResize: ((layerId: String, step: Float) -> Unit)? = null,
) {
    val title = "Legend · ${entries.size} layer${if (entries.size == 1) "" else "s"}"
    if (compact) {
        var open by rememberSaveable { mutableStateOf(false) }
        FotButton(
            text = title,
            onClick = { open = true },
            modifier = modifier,
            variant = FotButtonVariant.GHOST,
            size = FotButtonSize.SMALL,
            testTag = "chart_legend_open",
        )
        if (open) {
            FotSheet(onDismiss = { open = false }, title = "Chart legend", testTag = "chart_legend_sheet") {
                LegendRows(entries, onPaneResize)
            }
        }
    } else {
        FotDisclosure(title = title, modifier = modifier, initiallyExpanded = true, testTag = "chart_legend") {
            LegendRows(entries, onPaneResize)
        }
    }
}

@Composable
private fun LegendRows(entries: List<LegendEntry>, onPaneResize: ((String, Float) -> Unit)?) {
    if (entries.isEmpty()) {
        FotText("No order-flow layer is on.", color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
        return
    }
    entries.forEach { entry -> LegendRow(entry, onPaneResize) }
}

@Composable
private fun LegendRow(entry: LegendEntry, onPaneResize: ((String, Float) -> Unit)?) {
    val tokens = FotTheme.tokens
    val state = entry.state
    val glyph = state.glyph?.let { " $it" } ?: ""
    val description = "${entry.name}, ${state.quality.label}: ${state.reason}"
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = tokens.space.rowDense)
            .padding(vertical = tokens.space.space1)
            .testTag("legend_row_${entry.key}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(tokens.space.space3),
    ) {
        Row(
            Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = description },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(tokens.space.space3),
        ) {
            LegendSwatch(entry)
            Column(Modifier.weight(1f)) {
                FotText(entry.name, color = tokens.colors.textPrimary, style = tokens.type.label, maxLines = 1)
                FotText(
                    "${state.quality.label}$glyph · ${state.reason}",
                    color = if (state.quality == LayerQuality.GENUINE) tokens.colors.textSecondary else tokens.colors.textMuted,
                    style = tokens.type.caption,
                    maxLines = 2,
                    modifier = Modifier.testTag("legend_quality_${entry.key}"),
                )
            }
        }
        if (onPaneResize != null && (entry.layerId == FlowPaneLayout.DELTA || entry.layerId == FlowPaneLayout.CVD)) {
            FotIconButton(Icons.Filled.Remove, "Shorter ${entry.name} pane", { onPaneResize(entry.layerId, -PANE_STEP) }, testTag = "legend_pane_shorter_${entry.layerId}")
            FotIconButton(Icons.Filled.Add, "Taller ${entry.name} pane", { onPaneResize(entry.layerId, PANE_STEP) }, testTag = "legend_pane_taller_${entry.layerId}")
        }
    }
}

/** Swatch draws the layer's own stroke style, so A (solid) and B (dashed) differ without colour. */
@Composable
private fun LegendSwatch(entry: LegendEntry) {
    val tokens = FotTheme.tokens
    val color = swatchColor(entry.swatch, tokens.chart, tokens.colors.textSecondary, tokens.colors.info, tokens.colors.warning)
    val unavailable = entry.quality == LayerQuality.UNAVAILABLE
    Canvas(
        Modifier
            .size(width = tokens.space.space6, height = tokens.space.space4)
            .clearAndSetSemantics { },
    ) {
        val y = size.height / 2f
        val effect = when (entry.stroke) {
            LayerStroke.SOLID -> null
            LayerStroke.DASHED -> PathEffect.dashPathEffect(floatArrayOf(size.width / 5f, size.width / 8f), 0f)
            LayerStroke.DOTTED -> PathEffect.dashPathEffect(floatArrayOf(size.width / 16f, size.width / 10f), 0f)
        }
        drawLine(
            color = if (unavailable) color.copy(alpha = 0.35f) else color,
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = size.height / 4f,
            pathEffect = effect,
        )
    }
}

private fun swatchColor(role: LegendSwatchRole, chart: FotChartTokens, neutral: Color, info: Color, warning: Color): Color = when (role) {
    LegendSwatchRole.ACCENT -> chart.poc
    LegendSwatchRole.VALUE_AREA -> chart.valueArea
    LegendSwatchRole.BULL -> chart.upCandle
    LegendSwatchRole.BEAR -> chart.downCandle
    LegendSwatchRole.NEUTRAL -> neutral
    LegendSwatchRole.INFO -> info
    LegendSwatchRole.WARNING -> warning
    LegendSwatchRole.APPROXIMATION -> chart.approximation
}

private const val PANE_STEP = 0.03f
