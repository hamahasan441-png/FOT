package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotCard
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.qx.mission.LibraryStatus
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.qx.mission.SavedStrategy
import com.fot.core.p23.qx.mission.StrategyLibrary
import com.fot.core.p23.qx.mission.StrategyTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val PAGE = 8

/** The library is a view of saved reports. Browsing it never restores a plan or reads market data. */
@Composable
internal fun LabLibrary(controller: AutonomousController, current: ResearchMission?, compare: (() -> Unit)? = null) {
    val t = FotTheme.tokens
    val missions = controller.missions
    val completed = remember(missions, current) {
        missions.filter { it.state == MissionState.COMPLETE && it.id != current?.id } +
            listOfNotNull(current?.takeIf { it.state == MissionState.COMPLETE })
    }
    val library by produceState<List<SavedStrategy>?>(null, completed) {
        value = withContext(Dispatchers.Default) { StrategyLibrary.collect(completed) }
    }
    val all = library ?: return LabReading()
    FotText("Strategy library", style = t.type.section, modifier = Modifier.testTag("lab_library"))
    if (all.isEmpty()) {
        FotText("Tested rules appear here after a mission finishes.", style = t.type.body)
        return
    }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf<LibraryStatus?>(null) }
    var limit by rememberSaveable(query, filter) { mutableIntStateOf(PAGE) }
    val matches = remember(all, query) {
        val words = query.trim().split(Regex("\\s+"))
        all.filter { strategy ->
            val recipe = strategy.tests.first().rule.draft.recipe
            val label = "${strategy.key.instrument} ${strategy.key.timeframe.label} ${recipe.family.name.replace('_', ' ')} ${recipe.summary()}"
            words.all { label.contains(it, ignoreCase = true) }
        }
    }
    val results = remember(matches, filter) { matches.filter { filter == null || it.status == filter } }
    FotTextField(query, { query = it.take(100) }, "Market, interval or rule", testTag = "lab_library_search")
    QuantActionRow {
        FotFilterChip("All (${matches.size})", filter == null, { filter = null }, testTag = "library_all")
        LibraryStatus.entries.forEach { status ->
            val count = matches.count { it.status == status }
            if (count > 0 || filter == status) {
                FotFilterChip("${status.label} ($count)", filter == status, { filter = status }, testTag = "library_${status.name}")
            }
        }
    }
    if (results.isEmpty()) FotText("No strategies match these filters.", style = t.type.body, modifier = Modifier.testTag("library_empty"))
    else FotText("Final test labels describe saved results. Different tests may share bars.", style = t.type.caption, color = t.colors.textSecondary)
    results.take(limit).forEachIndexed { index, item ->
        key(item.key) {
            StrategyCard(item, index, current?.id, controller, compare)
        }
    }
    if (results.size > limit) FotButton("Show more (${results.size - limit} left)", { limit += PAGE },
        size = FotButtonSize.SMALL, variant = FotButtonVariant.SECONDARY, testTag = "library_more")
}

@Composable
private fun StrategyCard(item: SavedStrategy, index: Int, currentId: String?, controller: AutonomousController, compare: (() -> Unit)?) {
    val t = FotTheme.tokens
    val recipe = item.tests.first().rule.draft.recipe
    var expanded by rememberSaveable { mutableStateOf(false) }
    var count by remember { mutableIntStateOf(3) }
    val tone = when (item.status) {
        LibraryStatus.CONFIRMED -> FotTone.BULL
        LibraryStatus.MIXED -> FotTone.WARNING
        LibraryStatus.REFUTED, LibraryStatus.REJECTED -> FotTone.DANGER
        else -> FotTone.INFO
    }
    FotCard(Modifier.fillMaxWidth().testTag("library_card_$index")) {
        Column(verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
            FotText("${item.key.instrument} · ${item.key.timeframe.label} · ${recipe.family.name.replace('_', ' ')}", style = t.type.label)
            FotBadge(item.status.label, tone)
            FotText(recipe.summary(), style = t.type.caption, color = t.colors.textSecondary)
            FotKeyValueRow("Development passes", "${item.accepted} / ${item.developmentTests.size}")
            if (item.confirmations + item.refutations > 0) {
                FotKeyValueRow("Final tests", "${item.confirmations} confirmed · ${item.refutations} failed", mono = false)
            }
            FotButton(if (expanded) "Hide history" else "View history", { expanded = !expanded },
                size = FotButtonSize.COMPACT, variant = FotButtonVariant.SECONDARY, testTag = "library_history_$index")
            if (expanded) {
                item.tests.take(count).forEachIndexed { n, test ->
                    StrategyEvidence(test)
                    if (test.missionId == currentId && compare != null) {
                        FotButton("Compare in this Lab", compare, size = FotButtonSize.COMPACT, testTag = "library_compare_${index}_$n")
                    } else if (test.missionId != currentId) {
                        FotButton("Open source mission", { controller.showMission(test.missionId) },
                            enabled = !controller.missionActive && !controller.missionRunning,
                            size = FotButtonSize.COMPACT, testTag = "library_open_${index}_$n")
                    }
                }
                if (item.tests.size > count) FotButton("Earlier results", { count += PAGE }, size = FotButtonSize.COMPACT)
            }
        }
    }
}

@Composable
private fun StrategyEvidence(test: StrategyTest) {
    val t = FotTheme.tokens
    val c = test.rule
    val data = test.data
    FotText("Rule ${c.number} · ${MissionSource.day(data.fromMs)} – ${MissionSource.day(data.developmentToMs)}", style = t.type.label)
    FotText(c.draft.recipe.hypothesis, style = t.type.body)
    FotKeyValueRow("Development", c.verdict.ifBlank { "Undecided" }, mono = false)
    FotKeyValueRow("Walk-forward", "${c.trades} trades" + (c.expectancyR?.let { " · ${LabView.signed(it, 3)} R per trade" } ?: ""))
    c.critique?.let { FotText(it.text(), style = t.type.caption, color = t.colors.textSecondary) }
    test.finalTest?.let { h ->
        FotKeyValueRow("Final holdout", h.outcome.label, mono = false)
        FotText("${MissionSource.day(h.fromMs)} – ${MissionSource.day(h.toMs)} · ${h.trades} trades", style = t.type.caption)
        h.netReturnPct?.let { FotKeyValueRow("After assumed costs", "${LabView.signed(it)} %") }
        h.baselineReturnPct?.let { FotKeyValueRow("Baseline", "${LabView.signed(it)} %") }
        if (h.reason.isNotBlank()) FotText(h.reason, style = t.type.caption, color = t.colors.textSecondary)
    }
}
