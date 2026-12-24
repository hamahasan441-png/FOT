package com.fot.feature.autonomous

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.stats.TrialCount
import com.fot.core.designsystem.chart.FotShapePicture
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.fx.fotArrive
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.marketdata.MarketDataService
import com.fot.core.p23.quant.pattern.KnownPatternResult
import com.fot.core.p23.quant.pattern.PatternCase
import com.fot.core.p23.quant.pattern.PatternEvent
import com.fot.core.p23.qx.QxPatternResearch
import com.fot.core.p23.qx.QxShapeResearch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Asks whether patterns told the next move on imported datasets, those with a name and those without. Research only. [onChart] shows the corners of one case, [onShape] the last places of one shape. */
@Composable
internal fun PatternPanel(patterns: PatternResearch, datasetId: String?, onShape: (QxShapeResearch.Result.Done, Int) -> Unit, onChart: (MarketSeries, PatternEvent) -> Unit) {
    val colors = FotTheme.tokens.colors
    val busy = patterns.working != null
    var size by rememberSaveable { mutableIntStateOf(24) }
    val markets by produceState(0, datasetId, patterns.result) { value = datasetId?.let { withContext(Dispatchers.IO) { runCatching { patterns.markets(it) }.getOrDefault(0) } } ?: 0 }
    QuantActionRow {
        SIZES.forEach { bars -> FotFilterChip("About $bars bars", selected = size == bars, onClick = { if (!busy) size = bars }, testTag = "pattern_size_$bars") }
        FotButton(if (busy) "Stop the test" else "Test patterns that have names", onClick = { if (busy) patterns.stop() else datasetId?.let { patterns.test(it, size) } },
            enabled = busy || datasetId != null, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "pattern_test")
        // More cases find smaller effects.
        if (!busy && markets > 1) FotButton("Test them in $markets markets together", onClick = { datasetId?.let { patterns.test(it, size, all = true) } }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "pattern_test_all")
    }
    if (!busy) QuantActionRow {
        FotButton("Search patterns without a name", onClick = { datasetId?.let { patterns.search(it, size) } }, enabled = datasetId != null, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "pattern_search")
    }
    if (busy) FotNotice("Finding the patterns and what came after them.", tone = colors.info)
    patterns.note?.takeIf { it.first == datasetId }?.let { FotNotice(it.second, tone = colors.info, testTag = "pattern_note") }
    patterns.shapes?.takeIf { it.first == datasetId }?.second?.let { Shapes(it) { i -> onShape(it, i) } }
    val done = patterns.result?.takeIf { it.first == datasetId }?.second ?: return
    val study = done.study
    fun show(case: PatternCase) = onChart(study.markets[case.market], case.event)
    Column(Modifier.fillMaxWidth().testTag("pattern_result"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space1)) {
        Trials(done.trials)
        val held = study.held.toSet()
        if (study.markets.size > 1) FotKeyValueRow("Markets", study.markets.joinToString { it.symbol }, mono = false)
        study.tested.sortedByDescending { it in held }.forEach { r -> Tested(r, r in held) { show(r.last) } }
        val rare = study.results.filterNot { it.enough }
        if (rare.isNotEmpty()) FotNotice("Too rare for a test: ${rare.joinToString { it.kind.label }}.", tone = colors.info)
        FotNotice("A case is right when the price goes two average ranges the way of the pattern before it goes as far against it. It starts at the open after the close that completed the pattern.", tone = colors.info)
        Text("Completed in the last ${study.size} bars", style = FotTheme.tokens.type.body, color = colors.textPrimary)
        if (study.now.isEmpty()) FotNotice("None.", tone = colors.info)
        study.now.takeLast(6).asReversed().forEachIndexed { i, case ->
            val series = study.markets[case.market]
            val e = case.event
            val time = MarketDataService.formatUtc(series.candles[e.knownAt].openTimeEpochMs + series.timeframe.minutes * 60_000L)
            FotKeyValueRow(e.kind.label + if (study.markets.size > 1) " · ${series.symbol}" else "", "claims that the price ${if (e.up) "rises" else "falls"} · $time", mono = false)
            FotButton("Show it on the chart", onClick = { show(case) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "pattern_now_$i")
        }
    }
}

private val SIZES = listOf(16, 24, 48)

@Composable
private fun Trials(count: TrialCount?) {
    if (count == null) return
    FotKeyValueRow("Trials counted on these prices", if (count.verified) count.trials.toString() else "Not saved", mono = false)
    if (!count.verified) FotNotice("The trial count could not be saved. A later test will be inconclusive.", tone = FotTheme.tokens.colors.warning)
}

/** Shapes that came back, each with its form and what was measured after it. */
@Composable
private fun Shapes(done: QxShapeResearch.Result.Done, onPlaces: (Int) -> Unit) {
    val tokens = FotTheme.tokens
    Column(Modifier.fillMaxWidth().testTag("shape_result"), verticalArrangement = Arrangement.spacedBy(tokens.space.space2)) {
        Trials(done.trials)
        done.shapes.forEachIndexed { i, shape ->
            val held = done.holds(shape)
            Column(Modifier.fillMaxWidth().testTag("shape_$i").fotArrive(i), verticalArrangement = Arrangement.spacedBy(tokens.space.space1)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(QxShapeResearch.name(done, i), Modifier.weight(1f), style = tokens.type.body, color = tokens.colors.textPrimary)
                    FotBadge(if (held) "Held" else "No better than chance", if (held) FotTone.INFO else FotTone.NEUTRAL)
                }
                FotShapePicture(shape.shape.toList(), "Form of ${QxShapeResearch.name(done, i)}", Modifier.fillMaxWidth(), if (held) FotTone.INFO else FotTone.NEUTRAL)
                Text(QxShapeResearch.line(shape, held), style = tokens.type.caption, color = tokens.colors.textMuted)
                QuantActionRow { FotButton("Show its last places on the chart", onClick = { onPlaces(i) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "shape_show_$i") }
            }
        }
        FotNotice("The moves are measured against the usual move, in average ranges, without costs. A shape that held is a finding of the past and no rule.", tone = tokens.colors.info)
    }
}

@Composable
private fun Tested(r: KnownPatternResult, held: Boolean, onLast: () -> Unit) {
    val tokens = FotTheme.tokens
    var open by remember(r) { mutableStateOf(held) }
    Column(Modifier.fillMaxWidth().testTag("pattern_${r.kind.name.lowercase()}"), verticalArrangement = Arrangement.spacedBy(tokens.space.space1)) {
        Row(Modifier.fillMaxWidth().testTag("pattern_${r.kind.name.lowercase()}_row").clickable(onClickLabel = if (open) "Close" else "Show what was measured") { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            Text(r.kind.label, Modifier.weight(1f), style = tokens.type.body, color = tokens.colors.textPrimary)
            when {
                !held -> FotBadge("No better than chance", FotTone.NEUTRAL)
                !r.pays || r.explained -> FotBadge("Held, no use alone", FotTone.WARNING)
                else -> FotBadge("Held", FotTone.INFO)
            }
        }
        if (!open) return@Column
        FotNotice(r.kind.rule, tone = tokens.colors.info)
        QxPatternResearch.details(r).forEach { (name, value) -> FotKeyValueRow(name, value, mono = false) }
        if (held) QxPatternResearch.meaning(r).takeIf { it.isNotEmpty() }?.let { FotNotice(it, tone = tokens.colors.warning) }
        FotButton("Show the last one on the chart", onClick = onLast, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "pattern_show_${r.kind.name.lowercase()}")
    }
}
