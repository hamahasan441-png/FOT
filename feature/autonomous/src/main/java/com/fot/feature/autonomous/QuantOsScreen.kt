package com.fot.feature.autonomous

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.feature.workspace.terminal.ChartTerminalScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Quant OS shell: ten main destinations and four coordinated modes (Focus, Workspace, Research,
 * AI Command Center). Every destination reads the same shared chart state from [TerminalController]
 * and the same persisted autonomous stores from [AutonomousController].
 */
@Composable
fun QuantOsScreen(
    controller: AutonomousController,
    onBack: () -> Unit,
    onOpenTemplates: () -> Unit = {},
    onOpenStrategyBuilder: () -> Unit = {},
    onOpenInstitutionalTerminal: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    /**
     * V5 N02: true inside the app shell, whose top bar carries the one provenance badge and whose
     * status bar carries the data line. The header then keeps only the local exceptions the
     * shell does not show: external AI and the no-brokerage boundary.
     */
    shellHosted: Boolean = false,
) {
    val colors = FotTheme.tokens.colors
    var busy by remember { mutableStateOf(false) }
    val actionInFlight = remember { AtomicBoolean(false) }
    val scope = rememberCoroutineScope()
    // Bounded research actions execute off the main thread so the chart-first UI can render the
    // busy indicator and stay responsive. AutonomousController publishes UI state on the main
    // thread. Blocking core loops are not cooperatively cancellable; the atomic busy guard
    // rejects overlapping actions and resets when the running action returns.
    val runAction: (() -> Unit) -> Unit = { action ->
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("quant_os_screen"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FotButton(
                    text = "← Chart",
                    onClick = onBack,
                    variant = FotButtonVariant.GHOST,
                    size = FotButtonSize.SMALL,
                    testTag = "quant_back",
                )
                Spacer(Modifier.width(6.dp))
                Text("FOT QUANT OS", color = colors.accent, style = FotTheme.tokens.type.body, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                if (onOpenInstitutionalTerminal != null) {
                    FotButton(
                        text = "Institutional",
                        onClick = onOpenInstitutionalTerminal,
                        variant = FotButtonVariant.PRIMARY,
                        size = FotButtonSize.SMALL,
                        testTag = "quant_open_institutional",
                    )
                    Spacer(Modifier.width(4.dp))
                }
                if (busy) {
                    Text("Working…", color = colors.warning, style = FotTheme.tokens.type.caption, modifier = Modifier.testTag("quant_busy"))
                }
            }
            if (!shellHosted) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FotBadge(
                        text = "SYNTHETIC DEMO · NO REAL-MONEY TRADING",
                        tone = FotTone.INFO,
                        modifier = Modifier.testTag("quant_synthetic_badge"),
                    )
                    Text("External AI: NOT CONFIGURED · Live data: NOT CONFIGURED", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                QuantDestination.entries.forEach { destination ->
                    FotFilterChip(
                        text = destination.label,
                        selected = controller.destination == destination,
                        onClick = { controller.selectDestination(destination) },
                        testTag = "quant_dest_${destination.tag}",
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Mode", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                QuantMode.entries.forEach { mode ->
                    FotFilterChip(
                        text = mode.label,
                        selected = controller.mode == mode,
                        onClick = { controller.selectMode(mode) },
                        testTag = "quant_mode_${mode.tag}",
                    )
                }
            }
            FotNoticeStrip(
                text = if (shellHosted) {
                    "External AI provider NOT CONFIGURED. No brokerage or real-money execution."
                } else {
                    "Research and simulated paper trading only. External AI provider NOT CONFIGURED. Live market data NOT CONFIGURED. No brokerage or real-money execution."
                },
                tone = FotTone.INFO,
                modifier = Modifier.testTag("quant_honesty_strip"),
            )
            controller.message?.let { msg ->
                Text(
                    text = msg,
                    color = colors.textSecondary,
                    style = FotTheme.tokens.type.caption,
                    modifier = Modifier.testTag("quant_message"),
                )
            }
        }

        if (controller.destination == QuantDestination.LIVE_CHART) {
            ChartTerminalScreen(
                controller = controller.terminal,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onOpenTemplates = onOpenTemplates,
                onOpenStrategyBuilder = onOpenStrategyBuilder,
                onOpenQuantOs = null,
            )
        } else {
            SharedChartStrip(controller)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .testTag("quant_content_${controller.destination.tag}"),
            ) {
                when (controller.destination) {
                    QuantDestination.AI_INTELLIGENCE -> AiIntelligenceDestination(controller, runAction)
                    QuantDestination.BACKTEST_LAB -> BacktestLabDestination(controller, runAction)
                    QuantDestination.STRATEGY_LAB -> StrategyLabDestination(controller, runAction)
                    QuantDestination.TEMPLATE_STUDIO -> TemplateStudioDestination(controller, runAction, onOpenTemplates, onOpenInstitutionalTerminal)
                    QuantDestination.LEARNING_CENTER -> LearningCenterDestination(controller)
                    QuantDestination.PAPER_TRADING -> PaperTradingDestination(controller, runAction)
                    QuantDestination.HISTORY_REPORTS -> HistoryReportsDestination(controller, runAction)
                    QuantDestination.RESEARCH_DATA -> ResearchDataDestination(controller, runAction)
                    QuantDestination.SETTINGS -> SettingsDestination(controller, runAction)
                    QuantDestination.LIVE_CHART -> Unit
                }
            }
        }
    }
}

/** Compact strip that proves every destination shares the same chart state. */
@Composable
private fun SharedChartStrip(controller: AutonomousController) {
    val colors = FotTheme.tokens.colors
    val state = controller.terminal.state
    val pane = state.activePane()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceRaised)
            .padding(horizontal = 8.dp, vertical = 3.dp)
            .testTag("quant_shared_chart_strip"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "Shared chart: ${controller.terminal.symbolOf(pane)} · ${pane.timeframeLabel} · ${controller.terminal.templateName()} · ${state.replayIndex?.let { "REPLAY ${it + 1}" } ?: "LATEST"} · ${controller.mode.label}",
            color = colors.textSecondary,
            style = FotTheme.tokens.type.caption,
            modifier = Modifier.weight(1f),
        )
        FotButton(
            text = "Open Live Chart",
            onClick = { controller.selectDestination(QuantDestination.LIVE_CHART) },
            variant = FotButtonVariant.SECONDARY,
            size = FotButtonSize.SMALL,
            testTag = "quant_open_live_chart",
        )
    }
}
