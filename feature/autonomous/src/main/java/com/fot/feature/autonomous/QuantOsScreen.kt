package com.fot.feature.autonomous

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.fx.fotBar
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.DestinationGroup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/** Runs one bounded action at a time off the main thread. Overlapping taps are ignored while [busy]. */
internal class ActionRunner(val busy: Boolean, val run: (() -> Unit) -> Unit)

@Composable
internal fun rememberActionRunner(controller: AutonomousController): ActionRunner {
    var busy by remember { mutableStateOf(false) }
    val actionInFlight = remember { AtomicBoolean(false) }
    val scope = rememberCoroutineScope()
    // AutonomousController publishes UI state on the main thread. Blocking core loops cannot be
    // cancelled from here; the guard is released when the running action returns.
    return ActionRunner(busy) { action ->
        if (actionInFlight.compareAndSet(false, true)) {
            busy = true
            scope.launch {
                try {
                    withContext(Dispatchers.Default) { action() }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Throwable) {
                    controller.reportActionError(error)
                } finally {
                    actionInFlight.set(false)
                    busy = false
                }
            }
        }
    }
}

/**
 * The Research screen: a list of all sections by area, and the [section] that is open. All sections read the same shared chart state from [TerminalController] and the same
 * stores from [AutonomousController].
 */
@Composable
fun QuantOsScreen(
    controller: AutonomousController,
    modifier: Modifier = Modifier,
    section: QuantDestination = controller.destination,
    onSelectSection: (QuantDestination) -> Unit = controller::selectDestination,
    onOpenChart: () -> Unit = {},
    onOpenTemplates: () -> Unit = {},
    onOpenTerminalWorkspaces: (() -> Unit)? = null,
    /** Opens the mission on the whole screen. */
    onOpenLab: () -> Unit = {},
    /** Opens the conversation with Master AI, where an idea is written and a report is read. */
    onOpenMasterAi: () -> Unit = {},
) {
    val colors = FotTheme.tokens.colors
    val space = FotTheme.tokens.space
    val runner = rememberActionRunner(controller)
    val runAction = runner.run
    var listOpen by rememberSaveable(section) { mutableStateOf(false) }

    Column(modifier.fillMaxSize().testTag("quant_os_screen")) {
        Column(
            Modifier.fillMaxWidth().fotBar(lineAtBottom = true).padding(horizontal = space.space3, vertical = space.space1),
            verticalArrangement = Arrangement.spacedBy(space.space1),
        ) {
            SectionHeader(section, listOpen) { listOpen = !listOpen }
            if (section.hub != DestinationGroup.MEMORY && !listOpen) FotNoticeStrip(
                "Research and simulated trading only. No order can reach a broker.",
                tone = FotTone.INFO,
                modifier = Modifier.testTag("quant_honesty_strip"),
            )
            if (runner.busy) Text("Working…", color = colors.warning, style = FotTheme.tokens.type.caption, modifier = Modifier.testTag("quant_busy"))
            controller.message?.let { msg ->
                Text(msg, color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.testTag("quant_message"))
            }
        }
        if (listOpen) {
            SectionList(section, Modifier.weight(1f)) { next -> listOpen = false; if (next != section) onSelectSection(next) }
            return@Column
        }
        SharedChartStrip(controller, onOpenChart)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = space.space3, vertical = space.space2)
                .testTag("quant_content_${section.tag}"),
        ) {
            when (section) {
                QuantDestination.AI_INTELLIGENCE -> AiIntelligenceDestination(controller, runAction)
                QuantDestination.SPECIALISTS -> SpecialistsDestination(controller)
                QuantDestination.RISK -> RiskDestination(controller)
                QuantDestination.AUTOPILOT -> AutopilotDestination(controller, onSelectSection, onOpenMasterAi, onOpenLab)
                // From here the Lab shows the mission of the owner, not the campaign.
                QuantDestination.DISCOVERY -> DiscoveryDestination(controller, runAction, onOpenChart) { controller.campaigns.showMission(); onOpenLab() }
                QuantDestination.BACKTEST_LAB -> BacktestLabDestination(controller, runAction)
                QuantDestination.STRATEGY_LAB -> {
                    StrategyLabDestination(controller, runAction)
                    V4StrategyEvolutionSection(controller, runAction)
                }
                QuantDestination.TEMPLATE_STUDIO -> TemplateStudioDestination(controller, runAction, onOpenTemplates, onOpenTerminalWorkspaces)
                QuantDestination.PAPER_TRADING -> PaperTradingDestination(controller, runAction)
                QuantDestination.RESEARCH_DATA -> ResearchDataDestination(controller, runAction)
                QuantDestination.KNOWLEDGE -> KnowledgeDestination(controller, runAction)
                QuantDestination.SAVED_RESEARCH -> SavedResearchDestination(controller)
                QuantDestination.HISTORY_REPORTS -> HistoryReportsDestination(controller, runAction)
                QuantDestination.LEARNING_CENTER -> LearningCenterDestination(controller)
            }
        }
    }
}

/** The section that is open. A tap opens the list of all sections. */
@Composable
private fun SectionHeader(section: QuantDestination, open: Boolean, onToggle: () -> Unit) {
    val t = FotTheme.tokens
    Row(
        Modifier.fillMaxWidth().heightIn(min = t.space.touchTarget)
            .clickable(role = Role.Button, onClickLabel = if (open) "Close the list of sections" else "Show all sections", onClick = onToggle)
            .semantics { stateDescription = if (open) "List is open" else "List is closed" }
            .testTag("quant_section_menu"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(t.space.space2),
    ) {
        FotText(if (open) "Research" else section.label, style = t.type.title, maxLines = 1, modifier = Modifier.testTag("quant_section_title"))
        FotText(if (open) "" else section.hub.label, style = t.type.caption, color = t.colors.textMuted, maxLines = 1, modifier = Modifier.weight(1f))
        Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = t.colors.textSecondary)
    }
}

/** Every section of Research with what it holds, in three areas. */
@Composable
private fun SectionList(current: QuantDestination, modifier: Modifier, onSelect: (QuantDestination) -> Unit) {
    val t = FotTheme.tokens
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = t.space.space3, vertical = t.space.space2).testTag("quant_section_list")) {
        listOf(DestinationGroup.RESEARCH, DestinationGroup.MASTER_AI, DestinationGroup.MEMORY).forEach { area ->
            FotText(area.label, style = t.type.label, color = t.colors.textMuted, modifier = Modifier.padding(top = t.space.space3, bottom = t.space.space1).semantics { heading() })
            QuantDestination.entries.filter { it.hub == area }.forEach { entry ->
                Column(
                    Modifier.fillMaxWidth().heightIn(min = t.space.touchTarget)
                        .selectable(entry == current, role = Role.Tab) { onSelect(entry) }
                        .padding(vertical = t.space.space2).testTag("quant_dest_${entry.tag}"),
                    verticalArrangement = Arrangement.Center,
                ) {
                    FotText(entry.label, style = t.type.body, color = if (entry == current) t.colors.accent else t.colors.textPrimary)
                    FotText(entry.about, style = t.type.caption, color = t.colors.textSecondary)
                }
            }
        }
    }
}

/**
 * The conversation with Master AI, for the sheet that opens over every screen. The chart behind it stays usable, so the
 * owner sees the work while the task runs.
 */
@Composable
fun MasterAiContent(controller: AutonomousController, onOpenChart: () -> Unit = {}, onShowPlace: () -> Unit = onOpenChart, onSection: (QuantDestination) -> Unit = {}, onOpenLab: () -> Unit = {}) {
    when (controller.campaigns.page) {
        AutopilotPage.IDEA -> IdeaPage(controller, onOpenLab)
        AutopilotPage.REPORT -> ReportPage(controller, onOpenLab)
        null -> {
            AutopilotEntry(controller, onOpenLab)
            MasterAiPanel(controller, onOpenChart, onShowPlace, onSection)
            ExamPanel(controller.chat)
        }
    }
}

/** What the shared chart shows, because every section works on it. */
@Composable
private fun SharedChartStrip(controller: AutonomousController, onOpenChart: () -> Unit) {
    val colors = FotTheme.tokens.colors
    val space = FotTheme.tokens.space
    val state = controller.terminal.state
    val pane = state.activePane()
    Row(
        Modifier.fillMaxWidth().background(colors.surfaceRaised).padding(horizontal = space.space3, vertical = space.space1).testTag("quant_shared_chart_strip"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space.space2),
    ) {
        Text(
            text = "Shared chart: ${controller.terminal.symbolOf(pane)} · ${pane.timeframeLabel} · ${controller.terminal.templateName()} · ${controller.terminal.replayIndex?.let { "REPLAY ${it + 1}" } ?: "LATEST"}",
            color = colors.textSecondary,
            style = FotTheme.tokens.type.caption,
            modifier = Modifier.weight(1f),
        )
        FotButton("Open chart", onClick = onOpenChart, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "quant_open_chart")
    }
}
