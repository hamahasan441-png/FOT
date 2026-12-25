package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.marketdata.MarketDataService
import com.fot.core.p23.quant.scenario.FiledForecast
import com.fot.core.p23.quant.scenario.ScenarioOutcome
import com.fot.core.p23.quant.scenario.ScenarioWords

/** The chances of three scenarios on the chart, how such chances held before, and the record that later bars judge. */
@Composable
internal fun ScenarioPanel(controller: AutonomousController, onOpenChart: () -> Unit) {
    val t = FotTheme.tokens
    val s = controller.scenarios
    controller.revision
    var ahead by rememberSaveable { mutableStateOf(AHEAD[1]) }
    var refused by remember(s.result) { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { s.refresh() }
    FotPanelSection(style = FotPanelStyle.CARD, title = "What may come next", testTag = "scenario_panel",
        subtitle = "The chances that the price first makes one usual move up, one down, or neither. They are chances and no advice.") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
            QuantActionRow {
                AHEAD.forEach { n -> FotFilterChip("$n bars", selected = ahead == n, onClick = { ahead = n }, testTag = "scenario_ahead_$n") }
                FotButton("Weigh the chart", onClick = { s.run(ahead) }, enabled = !s.working, size = FotButtonSize.SMALL, testTag = "scenario_run")
            }
            if (s.working) FotNotice("Reading the history of this market.", tone = t.colors.info)
            s.note?.let { FotNotice(it, tone = t.colors.info, testTag = "scenario_note") }
            s.result?.let { shown ->
                val r = shown.answer.reading
                val q = r.question
                Text("${shown.symbol} ${shown.timeframe.label}, ${q.ahead} bars after ${MarketDataService.formatUtc(r.lastBarMs + shown.timeframe.minutes * 60_000L)}, from ${ScenarioWords.price(q.from)}", style = t.type.caption, color = t.colors.textMuted)
                Text(ScenarioWords.answer(shown.answer), Modifier.testTag("scenario_answer"), style = t.type.body, color = t.colors.textPrimary)
                val now = r.chances.takeIf { shown.answer.knows }
                Chance("Up to ${ScenarioWords.price(q.up)} first", now?.up, r.usual.up, "Wrong as soon as ${ScenarioWords.price(q.down)} comes first.", "scenario_up")
                Chance("Down to ${ScenarioWords.price(q.down)} first", now?.down, r.usual.down, "Wrong as soon as ${ScenarioWords.price(q.up)} comes first.", "scenario_down")
                Chance("Neither", now?.neither, r.usual.neither, "Both prices stay untouched.", "scenario_neither")
                Text("${ScenarioWords.held(r.check)} ${ScenarioWords.side(r.check)}", style = t.type.caption, color = t.colors.textSecondary, modifier = Modifier.testTag("scenario_test"))
                FotNotice(ScenarioWords.NO_SIDE, tone = t.colors.warning)
                FotButton("Show on chart", onClick = { refused = s.showOnChart(); if (refused == null) onOpenChart() }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "scenario_show")
                refused?.let { FotNotice(it, tone = t.colors.warning) }
            }
            Text("Record of forecasts", style = t.type.body, color = t.colors.textPrimary)
            s.problem?.let { FotNotice(it, tone = t.colors.warning) }
            if (s.tracks.isEmpty()) Text("Nothing is recorded yet. A forecast from the newest bar of a live market is written down here before its bars exist.", style = t.type.caption, color = t.colors.textSecondary)
            s.tracks.forEach { Text(ScenarioWords.track(it), style = t.type.caption, color = t.colors.textSecondary, modifier = Modifier.testTag("scenario_track_${it.author}")) }
            s.recent.forEach { FotKeyValueRow("${it.author}, ${it.symbol} ${it.timeframe}, ${it.ahead} bars", came(it), mono = false) }
            val market = s.market()
            if (market == null) Text("Open a live market on the chart to let FOT forecast it on its own.", style = t.type.caption, color = t.colors.textMuted)
            else {
                val follows = s.followsChart()
                FotFilterChip(if (follows == null) "Follow ${market.instrument.symbol} ${market.timeframe.label}" else "Following ${market.instrument.symbol} ${market.timeframe.label}, ${follows.ahead} bars", selected = follows != null,
                    onClick = { s.follow(if (follows == null) ahead else null) }, testTag = "scenario_follow")
                Text("FOT then files the next forecast as soon as the one before is answered, while the app is open and this market is on a chart.", style = t.type.caption, color = t.colors.textMuted)
            }
        }
    }
}

@Composable
private fun Chance(name: String, now: Double?, usual: Double, limit: String, tag: String) {
    val t = FotTheme.tokens
    Column(Modifier.fillMaxWidth().testTag(tag)) {
        FotKeyValueRow(name, (now?.let { "${ScenarioWords.percent(it)}, " } ?: "") + "usual ${ScenarioWords.percent(usual)}")
        Text(limit, style = t.type.caption, color = t.colors.textMuted)
    }
}

private fun came(f: FiledForecast): String = "said ${ScenarioWords.chances(f.said)}; " + when (f.outcome) {
    ScenarioOutcome.UP -> "went up first"
    ScenarioOutcome.DOWN -> "went down first"
    ScenarioOutcome.NEITHER -> "neither came"
    null -> if (f.open) "open until ${MarketDataService.formatUtc(f.endsAtMs)}" else "the bars do not say what came first"
}

private val AHEAD = listOf(6, 12, 24, 48)
