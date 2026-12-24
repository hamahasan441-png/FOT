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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotBulletList
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.qx.QxFactorTest

/* The sections that the four main screens added. Each one only places panels that exist elsewhere. */

/** Research › Discovery: missions, studies of the data, frozen plans and the questions that wait. */
@Composable
internal fun DiscoveryDestination(controller: AutonomousController, runAction: (() -> Unit) -> Unit, onOpenChart: () -> Unit) {
    var factorTest by remember { mutableStateOf<QxFactorTest?>(null) }
    MissionPanel(controller, onOpenChart)
    ScanPanel(controller, onOpenChart)
    QxAnalysisPreviewPanel(controller, { factorTest = it }, onOpenChart)
    QxFrozenResearchPanel(controller, factorTest, onOpenChart)
    HypothesisQueueSection(controller, runAction)
}

/** Memory › Knowledge: the catalogs, the packs, the own findings and the stored research memory. */
@Composable
internal fun KnowledgeDestination(controller: AutonomousController, runAction: (() -> Unit) -> Unit) {
    CatalogPanel(controller)
    KnowledgePanel(controller, runAction)
    ArtifactPanel(controller.chat.tasks, controller.p23Facade.artifacts, controller.terminal::addFormula)
    V4MemorySection(controller, runAction)
}

/** Memory › Saved Research: missions to go on with, run records and the findings they left. */
@Composable
internal fun SavedResearchDestination(controller: AutonomousController) {
    controller.revision
    val colors = FotTheme.tokens.colors
    val type = FotTheme.tokens.type
    LaunchedEffect(Unit) { controller.loadMissions() }
    FotPanelSection(title = "Research missions", style = FotPanelStyle.CARD, testTag = "saved_missions",
        subtitle = "Every mission stays here with its steps and its report. Open one to read it or to go on.") {
        if (controller.missions.isEmpty()) FotEmptyState(null, "No mission yet. Start one in Research, Discovery.", compact = true)
        controller.missions.forEach { m ->
            Column(Modifier.fillMaxWidth().testTag("saved_mission_${m.id}"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space1)) {
                FotBadge(m.state.label, if (m.state.finished) FotTone.NEUTRAL else FotTone.INFO)
                Text(m.goal.text, style = type.body, color = colors.textPrimary)
                FotButton(if (m.state.finished) "Read" else "Open and go on", onClick = {
                    controller.showMission(m.id)
                    controller.selectDestination(QuantDestination.DISCOVERY)
                }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "saved_mission_open_${m.id}")
            }
        }
    }
    FindingsPanel(controller)
    RunCardsSection(controller)
}

/** Master AI › Risk: the last verdicts of the Risk Engine, with what it did not know. */
@Composable
internal fun RiskDestination(controller: AutonomousController) {
    controller.revision
    val colors = FotTheme.tokens.colors
    val type = FotTheme.tokens.type
    val decisions = controller.paperEngine?.snapshot()?.decisions.orEmpty().takeLast(MAX_RISK_ROWS).reversed()
    FotPanelSection(title = "Paper session", style = FotPanelStyle.CARD, testTag = "risk_paper",
        subtitle = "The Risk Engine checks every simulated order. No model can overrule it.") {
        if (decisions.isEmpty()) FotEmptyState(null, "Nothing was checked yet, so the state is unknown.", compact = true)
        decisions.forEach { d ->
            FotBadge("${d.symbol} ${d.timeframeLabel} · ${d.riskStatus.name}", v4RiskTone(d.riskStatus))
            FotBulletList((d.riskReasons + d.riskWarnings).distinct().take(4))
        }
    }
    PortfolioSection(controller.portfolio)
    val audit = controller.latestV4Report?.riskAudit
    FotPanelSection(title = "Last Master AI cycle", style = FotPanelStyle.CARD, testTag = "risk_cycle",
        subtitle = "One missing input is enough to stop an entry.") {
        if (audit == null) {
            FotEmptyState(null, "No cycle has run yet.", compact = true)
        } else {
            FotBadge(audit.finalState.name, v4RiskTone(audit.finalState))
            if (audit.blockers.isNotEmpty()) FotBulletList(audit.blockers, color = colors.negative)
            if (audit.missingInputs.isNotEmpty()) {
                Text("Not known", style = type.label, color = colors.textSecondary)
                FotBulletList(audit.missingInputs, color = colors.warning)
            }
            audit.checks.forEach { FotKeyValueRow(it.name, it.status.name) }
            FotKeyValueRow("Policy", audit.policyVersion)
        }
    }
}

private const val MAX_RISK_ROWS = 6

/** The part of the Settings panel that belongs to AI, paper trading, stores and diagnostics. */
@Composable
fun QuantSettingsSections(controller: AutonomousController) {
    val runner = rememberActionRunner(controller)
    controller.message?.let { Text(it, color = FotTheme.tokens.colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.testTag("quant_message")) }
    if (runner.busy) Text("Working…", color = FotTheme.tokens.colors.warning, style = FotTheme.tokens.type.caption, modifier = Modifier.testTag("quant_busy"))
    SettingsDestination(controller, runner.run)
}
