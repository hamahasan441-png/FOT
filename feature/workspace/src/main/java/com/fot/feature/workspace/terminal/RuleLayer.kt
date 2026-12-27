package com.fot.feature.workspace.terminal

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.fot.core.charts.ChartViewport
import com.fot.core.charts.overlay.TradeOverlay
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.fx.fotSurface

/**
 * The approved rule of the market of a pane (OMEGA science matrix §18), made by the Quant OS controller from its
 * versions. The chart only draws it. Nothing is drawn for a rule that stopped or cannot run on these bars; [text] says why.
 */
data class RuleLayerView(
    /** Which rule and which version, for example "EURUSD 1H, version 3f2a1c9e04b2". */
    val title: String,
    /** A few words for the chip: what the rule does now, or that it stopped. */
    val state: String,
    /** The whole sentence: what is drawn, or why nothing is. */
    val text: String,
    /** True while the rule speaks on these bars. */
    val drawn: Boolean,
    /** Bars from this time on were never read by the research of the rule; null when nothing is drawn. */
    val fromMs: Long?,
    /** Its trades on those bars, oldest first. The last one can still be open. */
    val trades: List<TradeOverlay>,
)

/** The trades of the approved rule and the line where its new bars begin, above the bars of the chart. */
@Composable
internal fun RuleLayer(view: RuleLayerView, frame: ChartFrame, viewport: ChartViewport, lastTimeMs: Long, textPx: Float) {
    val colors = FotTheme.tokens.legacyColors
    Spacer(Modifier.fillMaxSize().graphicsLayer().testTag("chart_rule_layer").semantics { contentDescription = "Approved rule ${view.title}: ${view.text}" }.drawBehind {
        val g = frame.geometry ?: return@drawBehind
        val mapper = frame.mapper ?: return@drawBehind
        if (g.candles.isEmpty() || viewport.visibleCount <= 0) return@drawBehind
        val plot = g.plot
        clipRect(plot.left, plot.top, plot.right, plot.bottom) {
            view.fromMs?.let { from ->
                val x = mapper.xForTime(from) - g.barWidth / 2f
                if (x in plot.left..plot.right) {
                    drawLine(colors.primary, Offset(x, plot.top), Offset(x, plot.bottom), strokeWidth = 1.2f * density, pathEffect = dashed())
                    drawLabel("Rule: new bars", x + 4f * density, plot.bottom - 6f * density, colors.primary, textPx)
                }
            }
            view.trades.takeLast(MAX_RULE_TRADES).forEach { drawTradeOverlay(mapper, plot, it, selected = false, lastTimeMs = lastTimeMs, colors = colors) }
        }
    })
}

/** The name of the approved rule and what it does now. A tap shows the whole sentence and a switch for its signals. */
@Composable
internal fun RuleChip(view: RuleLayerView, shown: Boolean, onShown: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val t = FotTheme.tokens
    var open by remember(view.title) { mutableStateOf(false) }
    val tone = if (view.drawn) t.colors.accent else t.colors.warning
    Column(
        modifier.widthIn(max = t.fx.size.stageMaxWidth).fotSurface(t.radius.tight).clickable { open = !open }.padding(horizontal = t.space.space3, vertical = t.space.space1)
            .testTag("chart_rule_chip").semantics { contentDescription = "Approved rule ${view.title}. ${view.state}" },
    ) {
        Text("Approved rule · ${view.state}" + if (view.drawn && !shown) " · hidden" else "", color = tone, style = t.type.caption, fontWeight = FontWeight.SemiBold, maxLines = 1)
        if (open) {
            Text(view.title, color = t.colors.textPrimary, style = t.type.caption, modifier = Modifier.testTag("chart_rule_title"))
            Text(view.text, color = t.colors.textSecondary, style = t.type.caption, modifier = Modifier.testTag("chart_rule_text"))
            if (view.drawn) FotButton(if (shown) "Hide its signals" else "Show its signals", onClick = { onShown(!shown) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "chart_rule_toggle")
        }
    }
}

/**
 * What there is of the older bars of a live chart: loading, how many came, the start of the history, or why the last page
 * failed, with a button to try again. Shown once the owner scrolled back to the first bar.
 */
@Composable
internal fun OlderBarsNote(older: TerminalController.OlderBars, paneIndex: Int, retry: () -> Unit) {
    val t = FotTheme.tokens
    val text = when {
        older.loading -> "Loading older bars…"
        older.problem != null -> older.problem
        older.capped -> "${older.bars.size} older bars: as many as one chart keeps. The data center keeps longer history for tests."
        older.ended -> "Start of the history" + if (older.bars.isNotEmpty()) " · ${older.bars.size} older bars loaded" else ""
        older.bars.isNotEmpty() -> "${older.bars.size} older bars loaded"
        else -> return
    }
    Row(
        Modifier.widthIn(max = t.fx.size.stageMaxWidth).fotSurface(t.radius.tight).padding(horizontal = t.space.space3, vertical = t.space.space1)
            .testTag("chart_older_$paneIndex").semantics { contentDescription = text },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = if (older.problem != null) t.colors.warning else t.colors.textSecondary, style = t.type.caption, maxLines = 2, modifier = Modifier.weight(1f, fill = false))
        if (older.problem != null && !older.loading) FotButton("Try again", onClick = retry, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "chart_older_retry_$paneIndex")
    }
}

/** More trades than this are not drawn; the newest stay. */
private const val MAX_RULE_TRADES = 200
