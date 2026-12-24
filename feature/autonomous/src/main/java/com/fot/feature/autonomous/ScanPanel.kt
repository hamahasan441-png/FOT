package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.marketdata.MarketDataService
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.ScanRow
import com.fot.core.p23.agent.loop.FotAgentTools

/** One question about the last closed bar of every market that FOT has. It reads no later bar, so it is no test and promises nothing. */
@Composable
internal fun ScanPanel(controller: AutonomousController, onOpenChart: () -> Unit) {
    val t = FotTheme.tokens
    val scans = controller.scans
    var text by rememberSaveable { mutableStateOf("") }
    var size by rememberSaveable { mutableStateOf(Timeframe.H1) }
    var name by rememberSaveable { mutableStateOf("") }
    var kept by remember { mutableStateOf<String?>(null) }
    var others by remember(scans.result) { mutableStateOf(false) }
    val stored = remember(controller.chat.tasks.artifactsRevision) { scans.stored() }
    FotPanelSection(style = FotPanelStyle.CARD, title = "Scan the markets", testTag = "scan_panel",
        subtitle = "Which markets meet a condition at their last closed bar. A scan says what is, not what comes next.") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
            QuantActionRow {
                READY.forEach { (label, formula) -> FotFilterChip(label, selected = text == formula, onClick = { text = formula }, testTag = "scan_ready_${READY.indexOf(label to formula)}") }
                stored.forEach { a -> FotFilterChip(a.name, selected = text == a.name, onClick = { text = a.name }, testTag = "scan_stored_${a.name}") }
            }
            FotTextField(value = text, onValueChange = { text = it }, label = "Condition", placeholder = READY.first().second, singleLine = false,
                supportingText = "A formula, or a stored name such as my.calm. A market meets it when the value is above 0. ${FotAgentTools.FORMULA}", testTag = "scan_condition")
            QuantActionRow {
                SIZES.forEach { s -> FotFilterChip(s.label, selected = size == s, onClick = { size = s }, testTag = "scan_size_${s.label}") }
                FotButton(if (scans.working) "Stop" else "Scan", onClick = { if (scans.working) scans.stop() else scans.run(text, size) }, enabled = scans.working || text.isNotBlank(), size = FotButtonSize.SMALL, testTag = "scan_run")
            }
            if (scans.working) FotNotice("Reading the last bars of the markets.", tone = t.colors.info)
            scans.note?.let { FotNotice(it, tone = t.colors.info, testTag = "scan_note") }
            val r = scans.result ?: return@Column
            if (r.asOfMs > 0L) FotNotice("The chart shows a replay, so every market was read as it was at ${MarketDataService.formatUtc(r.asOfMs)}.", tone = t.colors.info)
            if (r.left > 0) FotNotice("${r.left} more markets did not fit into one scan.", tone = t.colors.warning)
            val (met, not) = r.rows.partition { it.met }
            met.forEach { ScanLine(it) { scans.open(it.market, r.timeframe); onOpenChart() } }
            if (not.isNotEmpty()) FotButton(if (others) "Hide the other markets" else "Show the ${not.size} other markets", onClick = { others = !others }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "scan_others")
            if (others) not.forEach { ScanLine(it) { scans.open(it.market, r.timeframe); onOpenChart() } }
            if (stored.none { it.name == r.condition }) {
                FotTextField(value = name, onValueChange = { name = it }, label = "Name to keep this condition", placeholder = "new_high", errorText = kept, testTag = "scan_name")
                FotButton("Keep it", onClick = { kept = scans.keep(name, r.condition); if (kept == null) name = "" }, enabled = name.isNotBlank(), variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "scan_keep")
            }
        }
    }
}

@Composable
private fun ScanLine(row: ScanRow, onOpen: () -> Unit) {
    val t = FotTheme.tokens
    Column(Modifier.fillMaxWidth().testTag("scan_row_${row.market.key}"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space3)) {
            Column(Modifier.weight(1f)) {
                Text(row.market.name, style = t.type.body, color = t.colors.textPrimary)
                Text(row.market.source, style = t.type.caption, color = t.colors.textMuted)
            }
            if (row.value == null) FotBadge("No answer", FotTone.NEUTRAL) else if (row.met) FotBadge(if (row.since == 1) "Met now" else "Met for ${row.since}${if (row.since == row.known) "+" else ""} bars", FotTone.PRIMARY) else FotBadge("Not met", FotTone.NEUTRAL)
            FotButton("Open", onClick = onOpen, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "scan_open_${row.market.key}")
        }
        Text(if (row.value == null) row.problem else "Bar ended ${MarketDataService.formatUtc(row.atMs)} · met in ${row.often} of the last ${row.known} bars", style = t.type.caption, color = t.colors.textSecondary)
        if (row.old) Text("This bar is old. It says nothing about now.", style = t.type.caption, color = t.colors.warning)
    }
}

private val SIZES = listOf(Timeframe.M15, Timeframe.H1, Timeframe.H4, Timeframe.D1)

/** Conditions to begin with. They are descriptions, and no study of FOT says that one of them earns money. */
internal val READY = listOf(
    "New high of 20 bars" to "close > delay(ts_max(high, 20), 1)",
    "New low of 20 bars" to "close < delay(ts_min(low, 20), 1)",
    "Far above its average" to "(close - mean(close, 50)) / std(close, 50) > 2",
    "Far below its average" to "(close - mean(close, 50)) / std(close, 50) < -2",
    "Smallest range of 50 bars" to "mean(high - low, 5) <= ts_min(mean(high - low, 5), 50)",
    "Steady rise" to "min(slope(close, 50), rsqr(close, 50) - 0.8) > 0",
)
