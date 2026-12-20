package com.fot.feature.workspace.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.fot.core.charts.drawing.EvidenceKind
import com.fot.core.charts.drawing.EvidenceResolution
import com.fot.core.charts.overlay.TradeOutcome
import com.fot.core.charts.overlay.TradeOverlay
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotSheet
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.theme.FotWidthClass
import com.fot.core.designsystem.theme.currentFotWindowClass
import java.util.Locale

/** V5 C03: most recent trades listed under the backtest result. */
const val TRADE_LIST_LIMIT = 12

/**
 * V5 C03: trade list. A row and the chart bracket of the same trade highlight each other through
 * [TerminalController.selectedTradeId]; a tap on either side selects the trade.
 */
@Composable
fun TradeOverlayList(controller: TerminalController, trades: List<TradeOverlay>, modifier: Modifier = Modifier) {
    val tokens = FotTheme.tokens
    val colors = tokens.legacyColors
    val selectedId = controller.selectedTradeId
    Column(modifier.testTag("terminal_trade_list"), verticalArrangement = Arrangement.spacedBy(tokens.space.space1)) {
        Text(
            "Trades (last ${minOf(TRADE_LIST_LIMIT, trades.size)} of ${trades.size}) · tap to highlight on the chart",
            color = colors.textPrimary,
            style = tokens.type.caption,
            fontWeight = FontWeight.SemiBold,
        )
        trades.takeLast(TRADE_LIST_LIMIT).forEach { t ->
            val selected = t.tradeId == selectedId
            val outcomeColor = when (t.outcome) {
                TradeOutcome.WIN -> colors.bull
                TradeOutcome.LOSS -> colors.bear
                TradeOutcome.OPEN -> colors.info
                TradeOutcome.BREAKEVEN -> colors.textSecondary
            }
            val r = t.rMultiple?.let { String.format(Locale.US, "%+.2fR", it) } ?: "R n/a"
            val text = "${t.source.label} · ${t.side.name.lowercase()} · ${t.outcome.label} · $r"
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(if (selected) outcomeColor.copy(alpha = 0.18f) else colors.canvas)
                    .border(tokens.space.space1, if (selected) outcomeColor else colors.borderSubtle, RoundedCornerShape(tokens.radius.control))
                    .clickable { controller.selectTrade(if (selected) null else t.tradeId) }
                    .semantics {
                        this.selected = selected
                        contentDescription = "Trade ${t.tradeId}, $text${if (selected) ", highlighted on chart" else ""}"
                    }
                    .testTag("terminal_trade_row_${t.tradeId}")
                    .padding(horizontal = tokens.space.space2, vertical = tokens.space.space1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text, color = if (selected) colors.textPrimary else colors.textSecondary, style = tokens.type.caption, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** V5 C03: the chart panes plus, when open, the evidence side panel (Expanded and wider) or sheet (narrower). */
@Composable
fun EvidenceHost(controller: TerminalController, modifier: Modifier, charts: @Composable (Modifier) -> Unit) {
    val open = controller.evidenceOpen
    val expanded = currentFotWindowClass().width.atLeast(FotWidthClass.EXPANDED)
    Box(modifier) {
        if (open != null && expanded) {
            Row(Modifier.fillMaxSize()) {
                charts(Modifier.weight(1f).fillMaxHeight())
                Column(
                    Modifier
                        .widthIn(max = FotTheme.tokens.layout.panelDefaultWidth)
                        .fillMaxHeight()
                        .background(FotTheme.tokens.colors.surface)
                        .testTag("evidence_side_panel")
                        .verticalScroll(rememberScrollState())
                        .padding(FotTheme.tokens.space.space3),
                ) {
                    EvidenceContent(open, onClose = controller::closeEvidence)
                }
            }
        } else {
            charts(Modifier.fillMaxSize())
        }
        if (controller.evidenceLinkDrawingId != null) {
            EvidenceLinkPrompt(controller, Modifier.align(Alignment.Center))
        }
    }
    if (open != null && !expanded) {
        FotSheet(onDismiss = controller::closeEvidence, title = "Evidence", testTag = "evidence_sheet") {
            EvidenceContent(open, onClose = controller::closeEvidence)
        }
    }
}

/** Read-only evidence detail. A dangling reference shows "Reference not found"; a re-imported dataset shows "dataset changed". */
@Composable
internal fun EvidenceContent(resolution: EvidenceResolution, onClose: () -> Unit) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    Column(Modifier.fillMaxWidth().testTag("evidence_content"), verticalArrangement = Arrangement.spacedBy(tokens.space.space1)) {
        Text("${resolution.ref.kind.label} · ${resolution.ref.id}", color = colors.textPrimary, style = tokens.type.body, fontWeight = FontWeight.SemiBold)
        when (resolution) {
            is EvidenceResolution.NotFound -> FotNotice(
                "${resolution.message}. The note stays on the chart; the referenced item may have been removed or not loaded.",
                testTag = "evidence_not_found",
            )
            is EvidenceResolution.Found -> {
                resolution.notice?.let { FotNotice(it, testTag = "evidence_dataset_changed") }
                Text(resolution.detail.title, color = colors.textPrimary, style = tokens.type.caption, modifier = Modifier.testTag("evidence_title"))
                resolution.detail.rows.forEach { (k, v) ->
                    Text("$k: $v", color = colors.textSecondary, style = tokens.type.caption)
                }
                resolution.ref.datasetId?.let { Text("Drawn on dataset $it", color = colors.textMuted, style = tokens.type.caption) }
                Text("Read-only. Research items are opened here; nothing is changed from the chart.", color = colors.textMuted, style = tokens.type.caption)
            }
        }
        FotButton(text = "Close", onClick = onClose, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "evidence_close")
    }
}

/** In-tree prompt (no dialog) to link the drawing to a research item by kind and ID. */
@Composable
internal fun EvidenceLinkPrompt(controller: TerminalController, modifier: Modifier = Modifier) {
    val tokens = FotTheme.tokens
    val drawingId = controller.evidenceLinkDrawingId ?: return
    var kind by remember(drawingId) { mutableStateOf(EvidenceKind.RUN_CARD) }
    var id by remember(drawingId) { mutableStateOf("") }
    var error by remember(drawingId) { mutableStateOf<String?>(null) }
    Column(
        modifier
            .widthIn(max = tokens.layout.panelMaxWidth)
            .background(tokens.colors.surface, RoundedCornerShape(tokens.radius.control))
            .border(tokens.space.space1, tokens.colors.borderSubtle, RoundedCornerShape(tokens.radius.control))
            .testTag("evidence_link_prompt")
            .padding(tokens.space.space3),
        verticalArrangement = Arrangement.spacedBy(tokens.space.space2),
    ) {
        Text("Link evidence", color = tokens.colors.textPrimary, style = tokens.type.body, fontWeight = FontWeight.SemiBold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(tokens.space.space1)) {
            EvidenceKind.entries.forEach { k ->
                FotFilterChip(text = k.label, selected = kind == k, onClick = { kind = k }, testTag = "evidence_link_kind_${k.name}")
            }
        }
        FotTextField(
            value = id,
            onValueChange = { id = it.take(160); error = null },
            label = "${kind.label} ID",
            errorText = error,
            testTag = "evidence_link_id",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(tokens.space.space2)) {
            FotButton(
                text = "Link",
                onClick = { error = controller.linkEvidence(controller.state.activePaneIndex, drawingId, kind, id) },
                size = FotButtonSize.SMALL,
                testTag = "evidence_link_confirm",
            )
            FotButton(text = "Cancel", onClick = { controller.evidenceLinkDrawingId = null }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "evidence_link_cancel")
        }
    }
}
