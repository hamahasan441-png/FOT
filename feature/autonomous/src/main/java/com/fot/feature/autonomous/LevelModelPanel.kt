package com.fot.feature.autonomous

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.agent.knowledge.KnowledgePack
import com.fot.core.p23.quant.MarketChange
import com.fot.core.p23.quant.level.LevelFeature
import com.fot.core.p23.qx.evolution.ForwardOutcome
import com.fot.core.p23.qx.evolution.LevelModelTest
import com.fot.core.p23.qx.evolution.LevelModelVersion
import com.fot.core.p23.qx.evolution.LevelModels
import java.util.Locale
import kotlin.math.abs

/** Every trained level model, how it did on new bars, and which one is in use. */
@Composable
internal fun LevelModelSection(controller: AutonomousController) {
    controller.revision
    val models = controller.models
    LaunchedEffect(models) { models.load() }
    val state = models.state
    FotPanelSection(style = FotPanelStyle.CARD, title = "Prediction models",
        subtitle = "Small models that say how likely a visited support or resistance turns the price. Every study trains a new version. Master AI uses a version only when it did better than chance on new bars and you choose it.") {
        if (models.damaged) FotNotice("A saved model record cannot be read, so no model is tested or used.", tone = FotTheme.tokens.colors.warning, testTag = "models_problem")
        val all = state?.versions.orEmpty()
        if (all.isEmpty()) FotEmptyState(null, "No model yet. Study why levels break or reverse, or start a research mission about levels.", compact = true)
        all.groupBy { "${it.symbol} ${it.timeframe.label}" }.forEach { (market, versions) -> Market(models, state!!, market, versions) }
    }
}

@Composable
private fun Market(models: LevelModelVersions, state: LevelModels.State, market: String, versions: List<LevelModelVersion>) {
    val tokens = FotTheme.tokens
    val inUse = state.inUse(versions.first().symbol, versions.first().timeframe)
    var limit by remember(market) { mutableStateOf(SHOWN) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(tokens.space.space2)) {
        Text(market, style = tokens.type.label, color = tokens.colors.textSecondary)
        // The one in use first, then the newest.
        val shown = versions.sortedWith(compareByDescending<LevelModelVersion> { it.id == inUse?.id }.thenByDescending { it.number })
        shown.take(limit).forEach { Version(models, state, it, it.id == inUse?.id) }
        if (shown.size > limit) FotButton("Show more (${shown.size - limit})", onClick = { limit += SHOWN }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL)
    }
}

private const val SHOWN = 5

@Composable
private fun Version(models: LevelModelVersions, state: LevelModels.State, v: LevelModelVersion, inUse: Boolean) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    val test = state.test(v.id)
    var open by remember(v.id) { mutableStateOf(false) }
    val (word, tone) = when {
        inUse && !state.usable(v.id) -> "Stopped: failed" to FotTone.DANGER
        inUse -> "In use" to FotTone.BULL
        test?.outcome == ForwardOutcome.WORSE -> "Failed on new bars" to FotTone.DANGER
        state.usable(v.id) -> "Passed on new bars" to FotTone.INFO
        test != null -> "Undecided" to FotTone.WARNING
        v.better -> "Not tested on new bars" to FotTone.NEUTRAL
        else -> "No better than chance" to FotTone.NEUTRAL
    }
    Column(Modifier.fillMaxWidth().testTag("level_model_${v.number}"), verticalArrangement = Arrangement.spacedBy(tokens.space.space1)) {
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Close" else "Show what it learned") { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            Text("Model ${v.number}, ${v.visits} visits, ${KnowledgePack.day(v.trainedFromMs)} to ${KnowledgePack.day(v.trainedToMs)}", Modifier.weight(1f), style = tokens.type.body, color = colors.textPrimary)
            FotBadge(word, tone)
        }
        if (test != null) {
            Text("Test ${test.look} on ${test.visits} visits, ${KnowledgePack.day(test.fromMs)} to ${KnowledgePack.day(test.toMs)}", style = tokens.type.caption, color = colors.textSecondary)
            Losses(test.lossModel, test.lossChance, test.lossAverage, test.lossOpponent)
            Text("Improvement over the strongest of them. Right of the line is better.", style = tokens.type.caption, color = colors.textMuted)
            RangeBar(test.gain, test.low, test.high, maxOf(abs(test.low), abs(test.high), 1e-9), "Improvement ${loss(test.gain)}, range ${loss(test.low)} to ${loss(test.high)}")
            Calibration(test)
            MarketChangeRows(test.market)
        }
        if (open) {
            if (test == null) Losses(v.lossModel, v.lossChance, v.lossAverage, null)
            Weights(v)
            FotKeyValueRow("Dataset", v.datasetId)
            if (v.parentId.isNotEmpty()) state.versions.firstOrNull { it.id == v.parentId }?.let { FotKeyValueRow("Version before it", "Model ${it.number}", mono = false) }
            FotKeyValueRow("Record", v.id.take(16))
        }
        if (models.working == v.id) FotNotice("The model is tested on new bars.", tone = colors.info)
        models.note?.takeIf { it.first == v.id }?.let { FotNotice(it.second, tone = colors.info, testTag = "model_note") }
        if (v.better) QuantActionRow {
            FotButton("Test on new bars", onClick = { models.test(v.id) }, enabled = models.working == null, size = FotButtonSize.SMALL, testTag = "model_test_${v.number}")
            if (inUse) FotButton("Stop using it", onClick = { models.stopUsing(v.id, v.symbol, v.timeframe) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "model_stop_${v.number}")
            if (inUse) state.before(v.symbol, v.timeframe)?.let { FotButton("Go back to model ${it.number}", onClick = { models.goBack(v.id, v.symbol, v.timeframe) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "model_back_${v.number}") }
            else if (state.usable(v.id)) FotButton("Use this model", onClick = { models.use(v.id) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "model_use_${v.number}")
        }
    }
}

private fun loss(x: Double) = String.format(Locale.ROOT, "%.4f", x)

/** Prediction errors next to the baselines that never change. */
@Composable
private fun Losses(model: Double, chance: Double, average: Double, inUse: Double?) {
    FotKeyValueRow("Error of the model", loss(model))
    FotKeyValueRow("Error of the chance alone", loss(chance))
    FotKeyValueRow("Error of the average", loss(average))
    if (inUse != null) FotKeyValueRow("Error of the model in use", loss(inUse))
}

/** What the model said against what came. A model can be better than chance and still say too much or too little. */
@Composable
private fun Calibration(test: LevelModelTest) {
    val error = test.calibrationError ?: return
    val tokens = FotTheme.tokens
    fun percent(x: Double) = String.format(Locale.ROOT, "%.0f %%", x * 100)
    Text("When it said how often a level turns the price, and how often it did", Modifier.testTag("model_calibration"), style = tokens.type.caption, color = tokens.colors.textMuted)
    test.calibration.forEach { g -> FotKeyValueRow("Said ${percent(g.predicted)}", "came true ${percent(g.happened)} of ${g.visits}") }
    FotKeyValueRow("Mean distance", percent(error))
}

/** What the model learned: right of the line a high value goes with more reversals. */
@Composable
private fun Weights(v: LevelModelVersion) {
    val tokens = FotTheme.tokens
    val named = v.model.features.zip(v.model.weights).sortedByDescending { abs(it.second) }
    val widest = named.maxOfOrNull { abs(it.second) }?.coerceAtLeast(1e-9) ?: return
    Text("What it learned. Right of the line: high values come before more reversals.", style = tokens.type.caption, color = tokens.colors.textMuted)
    named.forEach { (name, weight) ->
        val label = LevelFeature.entries.firstOrNull { it.name == name }?.label ?: name
        FotKeyValueRow(label, String.format(Locale.ROOT, "%+.2f", weight))
        RangeBar(weight, minOf(0.0, weight), maxOf(0.0, weight), widest, "$label ${String.format(Locale.ROOT, "%+.2f", weight)}")
    }
}

/** The new bars against every earlier period of the same length. The line is the middle of those periods, the band their range. */
@Composable
internal fun MarketChangeRows(changes: List<MarketChange>) {
    if (changes.isEmpty()) return
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    val unusual = changes.filter { it.unusual }
    var open by remember(changes) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("market_change"), verticalArrangement = Arrangement.spacedBy(tokens.space.space1)) {
        val periods = changes.first().periods
        Text(if (unusual.isEmpty()) "The market looks like one of the $periods earlier periods." else "The market changed. No one of $periods earlier periods was so far from the usual: ${unusual.joinToString { it.measure.lowercase() }}.",
            style = tokens.type.caption, color = if (unusual.isEmpty()) colors.textMuted else colors.warning)
        FotButton(if (open) "Hide the comparison" else "Compare the market", onClick = { open = !open }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "market_change_open")
        if (open) changes.forEach { c ->
            fun text(x: Double) = String.format(Locale.ROOT, "%.3f", x)
            FotKeyValueRow(c.measure, "${text(c.now)} · before ${text(c.low)} to ${text(c.high)}")
            RangeBar(c.now - c.middle, c.low - c.middle, c.high - c.middle, listOf(c.now, c.low, c.high).maxOf { abs(it - c.middle) }.coerceAtLeast(1e-12), "${c.measure}: ${text(c.now)}, earlier ${text(c.low)} to ${text(c.high)}")
        }
    }
}
