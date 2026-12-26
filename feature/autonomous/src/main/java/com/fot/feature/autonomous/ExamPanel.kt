package com.fot.feature.autonomous

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotDisclosure
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.marketdata.MarketDataService
import com.fot.core.p23.omega.exam.ExamLine
import com.fot.core.p23.omega.exam.ExamReport
import com.fot.core.p23.omega.exam.ExamVerdict
import com.fot.core.p23.omega.exam.ExamWords
import com.fot.core.p23.omega.exam.Voters

/** Do the engines of the chart help on this market? The past answers, and the owner chooses who may speak. */
@Composable
internal fun ExamPanel(controller: AutonomousController) {
    val t = FotTheme.tokens
    val x = controller.exams
    controller.revision
    var bars by rememberSaveable { mutableIntStateOf(BARS.first()) }
    LaunchedEffect(Unit) { x.refresh() }
    FotPanelSection(style = FotPanelStyle.CARD, title = "Do the engines help?", testTag = "exam_panel",
        subtitle = "Tests every engine and the signals on the past of the market on the chart.") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
            Text(ExamWords.WHAT_IT_IS, style = t.type.caption, color = t.colors.textSecondary)
            QuantActionRow {
                BARS.forEach { n -> FotFilterChip("$n bars", selected = bars == n, onClick = { if (!x.working) bars = n }, testTag = "exam_bars_$n") }
                FotButton(if (x.working) "Stop" else "Test the engines", onClick = { if (x.working) x.stop() else x.run(bars) }, size = FotButtonSize.SMALL, testTag = "exam_run")
            }
            if (x.working) FotNotice(x.progress?.let { (done, all) -> "Case $done of $all." } ?: "Loading the past of this market.", tone = t.colors.info, testTag = "exam_progress")
            x.note?.let { FotNotice(it, tone = t.colors.info, testTag = "exam_note") }
            x.problem?.let { FotNotice(it, tone = t.colors.warning) }
            val here = x.market()
            val report = x.reports.firstOrNull { it.market == here }
            if (report != null) Report(report)
            else if (!x.working) Text("${here.symbol} ${here.timeframe} was not tested yet.", style = t.type.caption, color = t.colors.textMuted, modifier = Modifier.testTag("exam_none"))
            Text("Who may speak for Buy and Sell", style = t.type.body, color = t.colors.textPrimary)
            QuantActionRow { Voters.entries.forEach { v -> FotFilterChip(v.label, selected = x.voters == v, onClick = { x.choose(v) }, testTag = "exam_voters_${v.name}") } }
            Text(x.voters.about, style = t.type.caption, color = t.colors.textMuted, modifier = Modifier.testTag("exam_voters_about"))
            val others = x.reports.filter { it !== report }
            if (others.isNotEmpty()) FotDisclosure("Other markets, ${others.size}", testTag = "exam_others") {
                others.forEach { r ->
                    val helped = r.lines.count { it.verdict == ExamVerdict.HELPS && it.chance != null }
                    FotKeyValueRow("${r.symbol} ${r.timeframe}${if (r.synthetic) ", demo" else ""}", "${if (helped == 0) "no engine" else "$helped engine${if (helped == 1) "" else "s"}"} with proof. ${ExamWords.conclusion(r.signals)}", mono = false)
                }
            }
        }
    }
}

@Composable
private fun Report(r: ExamReport) {
    val t = FotTheme.tokens
    Column(Modifier.fillMaxWidth().testTag("exam_report"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
        Text("${r.symbol} ${r.timeframe}, ${r.bars} bars from ${MarketDataService.formatUtc(r.fromMs)} to ${MarketDataService.formatUtc(r.toMs)}. The later part starts ${MarketDataService.formatUtc(r.laterMs)}.",
            style = t.type.caption, color = t.colors.textSecondary)
        if (r.synthetic) Text("These are demo bars. The result says nothing about a real market.", style = t.type.caption, color = t.colors.synthetic)
        Text("Buy and Sell", style = t.type.body, color = t.colors.textPrimary)
        FotNotice(ExamWords.conclusion(r.signals), tone = if (r.signals.helps) t.colors.info else t.colors.warning, testTag = "exam_signals")
        Text(ExamWords.signals(r.signals), style = t.type.caption, color = t.colors.textSecondary)
        r.together?.let { Judged(it) }
        val (judged, rest) = r.lines.partition { it.verdict != ExamVerdict.NOT_HERE }
        Text("The engines", style = t.type.body, color = t.colors.textPrimary)
        judged.sortedBy { it.verdict.ordinal }.forEach { Judged(it) }
        if (rest.isNotEmpty()) FotDisclosure("Cannot be tested with bars, ${rest.size}", testTag = "exam_not_here") { rest.forEach { FotKeyValueRow(ExamWords.engine(it.engine), it.why, mono = false) } }
        Text(ExamWords.LIMITS, style = t.type.caption, color = t.colors.textMuted)
    }
}

/** One engine: its verdict, and what was measured after a tap. */
@Composable
private fun Judged(l: ExamLine) {
    val t = FotTheme.tokens
    var open by remember(l) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("exam_line_${l.engine?.name ?: "TOGETHER"}")) {
        Row(Modifier.fillMaxWidth().heightIn(min = t.space.touchTarget).clickable(role = Role.Button, onClickLabel = if (open) "Close" else "Show what was measured") { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            Text(ExamWords.engine(l.engine), Modifier.weight(1f), style = t.type.body, color = t.colors.textPrimary)
            FotBadge(l.verdict.label, when (l.verdict) { ExamVerdict.HELPS -> FotTone.INFO; ExamVerdict.WRONG_WAY, ExamVerdict.MISCOUNTS -> FotTone.WARNING; else -> FotTone.NEUTRAL })
        }
        if (open) Text(listOfNotNull(l.question?.label, l.why.ifEmpty { null }, ExamWords.measured(l)).joinToString(" "), style = t.type.caption, color = t.colors.textSecondary)
    }
}

private val BARS = listOf(10_000, 20_000, 35_000)
