package com.fot.feature.autonomous

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.fx.fotBar
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.shell.FotNavGroup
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
 * The Master AI, Research and Memory screens. Each shows the sections of its hub and the [section]
 * that is open. All sections read the same shared chart state from [TerminalController] and the same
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
) {
    val colors = FotTheme.tokens.colors
    val space = FotTheme.tokens.space
    val runner = rememberActionRunner(controller)
    val runAction = runner.run

    Column(modifier.fillMaxSize().testTag("quant_os_screen")) {
        Column(
            Modifier.fillMaxWidth().fotBar(lineAtBottom = true).padding(horizontal = space.space3, vertical = space.space1),
            verticalArrangement = Arrangement.spacedBy(space.space1),
        ) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("quant_sections_${section.hub.key}"),
                horizontalArrangement = Arrangement.spacedBy(space.space1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                QuantDestination.entries.filter { it.hub == section.hub }.forEach { entry ->
                    FotFilterChip(entry.label, entry == section, { onSelectSection(entry) }, testTag = "quant_dest_${entry.tag}")
                }
            }
            if (section.hub != FotNavGroup.MEMORY) FotNoticeStrip(
                "Research and simulated trading only. No order can reach a broker.",
                tone = FotTone.INFO,
                modifier = Modifier.testTag("quant_honesty_strip"),
            )
            if (runner.busy) Text("Working…", color = colors.warning, style = FotTheme.tokens.type.caption, modifier = Modifier.testTag("quant_busy"))
            controller.message?.let { msg ->
                Text(msg, color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.testTag("quant_message"))
            }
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
                QuantDestination.AI_INTELLIGENCE -> {
                    MasterAiPanel(controller, onOpenChart, onSelectSection)
                    AiIntelligenceDestination(controller, runAction)
                }
                QuantDestination.SPECIALISTS -> SpecialistsDestination(controller)
                QuantDestination.RISK -> RiskDestination(controller)
                QuantDestination.DISCOVERY -> DiscoveryDestination(controller, runAction, onOpenChart)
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
