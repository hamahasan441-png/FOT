package com.fot.feature.autonomous

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryEntry
import com.fot.core.p23.agent.knowledge.KnowledgePack
import com.fot.core.p23.agent.knowledge.KnowledgeVault

private enum class Outcome(val label: String) { HELD("Held"), FAILED("Did not hold"), OPEN("Undecided"), OTHER("Notes") }

/** A withdrawn finding is one that did not hold, whatever it was before. */
private fun outcomeOf(e: ResearchMemoryEntry): Outcome = if (e.isInvalidated) Outcome.FAILED else when (e.category) {
    ResearchMemoryCategory.VERIFIED_FINDING, ResearchMemoryCategory.REGIME_SPECIFIC_FINDING -> Outcome.HELD
    ResearchMemoryCategory.REJECTED_HYPOTHESIS, ResearchMemoryCategory.FAILED_EXPERIMENT -> Outcome.FAILED
    ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT, ResearchMemoryCategory.UNTESTED_ASSUMPTION -> Outcome.OPEN
    ResearchMemoryCategory.KNOWN_DATA_LIMITATION, ResearchMemoryCategory.STRATEGY_VERSION_HISTORY -> Outcome.OTHER
}

private const val PAGE = 5

/** What research found on this phone, also what did not hold: a picture first, then the findings themselves. */
@Composable
internal fun FindingsPanel(controller: AutonomousController) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    val revision = controller.revision
    val entries = remember(revision) { controller.p23Facade.researchMemory().reversed().groupBy(::outcomeOf) }
    var chosen by remember { mutableStateOf<Outcome?>(null) }
    var shown by remember(chosen) { mutableIntStateOf(PAGE) }
    fun color(o: Outcome): Color = when (o) { Outcome.HELD -> colors.accentPressed; Outcome.FAILED -> tokens.chart.downCandle; Outcome.OPEN, Outcome.OTHER -> tokens.chart.neutralData }

    FotPanelSection(title = "What research found", style = FotPanelStyle.CARD, testTag = "findings",
        subtitle = "Every result stays here, also what did not hold. Later research reads both and does not repeat it.") {
        if (entries.isEmpty()) { FotEmptyState(null, "No result yet. Studies and missions in Research write them.", compact = true); return@FotPanelSection }
        val counted = listOf(Outcome.HELD, Outcome.FAILED, Outcome.OPEN)
        val bySubject = remember(entries) { counted.flatMap { o -> entries[o].orEmpty().map { KnowledgeVault.subjectOf(it) to o } }.groupBy({ it.first }, { it.second }).toSortedMap() }
        val most = bySubject.values.maxOfOrNull { it.size } ?: 1
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(tokens.space.space2)) {
            bySubject.forEach { (subject, outcomes) ->
                val parts = counted.map { o -> o to outcomes.count { it == o } }.filter { it.second > 0 }
                val words = parts.joinToString { "${it.second} ${it.first.label.lowercase()}" }
                FotKeyValueRow(subject.label, words, mono = false)
                Row(Modifier.fillMaxWidth().height(tokens.space.space3).semantics { contentDescription = "${subject.label}: $words" }, horizontalArrangement = Arrangement.spacedBy(tokens.space.space1 / 2)) {
                    parts.forEach { (o, n) -> Box(Modifier.weight(n.toFloat()).fillMaxWidth().height(tokens.space.space3).background(color(o))) }
                    if (outcomes.size < most) Box(Modifier.weight((most - outcomes.size).toFloat()))
                }
            }
            QuantActionRow {
                Outcome.entries.forEach { o -> entries[o]?.let { FotFilterChip("${o.label} (${it.size})", chosen == o, { chosen = if (chosen == o) null else o }, testTag = "findings_${o.name.lowercase()}") } }
            }
            val list = chosen?.let { entries[it] } ?: entries.values.flatten().sortedByDescending { it.recordedAtMs }
            list.take(shown).forEachIndexed { i, e ->
                Column(Modifier.fillMaxWidth().testTag("finding_$i")) {
                    Text(e.statement, style = tokens.type.body, color = colors.textPrimary)
                    Text(listOf(outcomeOf(e).label, listOf(e.symbol, e.timeframe).filter { it.isNotEmpty() }.joinToString(" "), KnowledgePack.day(e.recordedAtMs)).filter { it.isNotEmpty() }.joinToString(" · "),
                        style = tokens.type.caption, color = colors.textSecondary)
                    e.limitations.firstOrNull()?.let { Text("Limit: $it", style = tokens.type.caption, color = colors.textMuted) }
                }
            }
            if (list.size > shown) FotButton("Show more (${list.size - shown})", onClick = { shown += 4 * PAGE }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "findings_more")
        }
    }
}
