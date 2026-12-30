package com.fot.feature.autonomous

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.fot.core.designsystem.components.FotBulletList
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotHairline
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.omega.found.FoundStage
import com.fot.core.p23.qx.campaign.CampaignState

/** The categories of the Settings panel. A category exists only when every control in it has an effect. */
enum class SettingsCategory(val label: String, val tag: String, val about: String) {
    MASTER_AI("Master AI", "master_ai", "Model, key, permissions, cost limit, voice"),
    MARKET_DATA("Market data", "market_data", "Sources, live prices, positioning reports"),
    CHART("Chart and appearance", "chart", "Contrast, motion, layout, first market"),
    AI_VISUAL("AI visual intelligence", "ai_visual", "What the chart shows while research runs"),
    ALERTS("Notifications", "alerts", "New signals and finished research while FOT is closed"),
    RESEARCH("Research and power", "research", "How much of the phone FOT uses, when long research waits, storage for data"),
    PAPER("Paper trading and risk", "paper", "Limits for your orders, permission, pause and stop of simulated trading"),
    STORAGE("Storage and integrity", "storage", "Backup, what is stored on this phone, whether it is intact, deletion"),
    ABOUT("System status", "about", "Measured frame times, what works, what does not and why"),
}

/** Every setting of the app by category. [chart] holds the preferences that belong to the app. */
@Composable
fun QuantSettingsSections(
    controller: AutonomousController,
    startOpen: Set<SettingsCategory> = SettingsCategory.entries.toSet(),
    reduceMotion: Boolean = false,
    onReduceMotionChange: ((Boolean) -> Unit)? = null,
    chart: (@Composable () -> Unit)? = null,
) {
    val runner = rememberActionRunner(controller)
    val run = runner.run
    controller.message?.let { Text(it, color = FotTheme.tokens.colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.testTag("quant_message")) }
    if (runner.busy) Text("Working…", color = FotTheme.tokens.colors.warning, style = FotTheme.tokens.type.caption, modifier = Modifier.testTag("quant_busy"))
    StopAll(controller)
    SettingsCategory.entries.forEach { category ->
        if (category == SettingsCategory.CHART && chart == null) return@forEach
        Category(category, category in startOpen) {
            when (category) {
                SettingsCategory.MASTER_AI -> { AiModelSection(controller.chat); MasterAiSettingsSection(controller.chat); GatewaySection(controller, run) }
                SettingsCategory.MARKET_DATA -> { SourcesSection(controller); LiveDataSection(controller); DukascopySection(controller, run); RithmicSection(); PositionsSection(controller); CrowdSection(controller); NewsSection(controller) }
                SettingsCategory.CHART -> chart?.invoke()
                SettingsCategory.AI_VISUAL -> AiVisualSection(controller.research, reduceMotion, onReduceMotionChange)
                SettingsCategory.ALERTS -> AlertsSection(controller)
                SettingsCategory.RESEARCH -> PowerSection(controller)
                SettingsCategory.PAPER -> { OrderLimitsSection(controller); PaperEnablementSection(controller, run); PaperSafetySection(controller, run) }
                SettingsCategory.STORAGE -> { controller.backups?.let { BackupSection(it) }; StorageSection(controller); QuotesSection(controller); StoresSection(controller); IntegritySection(controller) }
                SettingsCategory.ABOUT -> { DiagnosticsSection(controller); StatusSection(controller) }
            }
        }
    }
}

/** What works by itself now, and one tap that ends all of it. */
@Composable
private fun StopAll(controller: AutonomousController) {
    val t = FotTheme.tokens
    val campaigns = controller.campaigns
    LaunchedEffect(controller.revision) { campaigns.load(); controller.researcher.load() }
    val view = campaigns.view
    val works = listOfNotNull(
        // A campaign that the owner paused rests until the owner lets it go on.
        view?.active?.takeIf { it.state != CampaignState.PAUSED }?.let { "Autopilot: ${it.state.label.lowercase()}" },
        "Found engines: compared with new prices".takeIf { view?.watching == true && view.engines.any { it.stage == FoundStage.SILENT || it.stage == FoundStage.YOUR_WORD || it.stage == FoundStage.VOICE } },
        "Researcher: on".takeIf { controller.researcher.view?.state?.on == true },
        "Research mission: running".takeIf { controller.missionActive },
        "Paper desk: on".takeIf { controller.desk.runs },
    )
    FotPanelSection(title = if (works.isEmpty()) "Nothing works by itself" else "FOT works by itself", style = FotPanelStyle.CARD, testTag = "stop_all_card") {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space3)) {
            FotText(if (works.isEmpty()) controller.desk.message ?: "Nothing begins before you start it." else "${works.joinToString(". ")}. One tap ends all research and paper trading.",
                Modifier.weight(1f).testTag("stop_all_works"), t.colors.textSecondary, t.type.caption)
            FotButton("Stop all", onClick = controller.desk::stopEverything, variant = FotButtonVariant.DESTRUCTIVE, size = FotButtonSize.SMALL, testTag = "stop_all")
        }
    }
}

@Composable
private fun Category(category: SettingsCategory, startOpen: Boolean, content: @Composable () -> Unit) {
    val t = FotTheme.tokens
    var open by rememberSaveable(category.tag) { mutableStateOf(startOpen) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = FotSpacing.touchTarget)
                .clickable(role = Role.Button, onClickLabel = if (open) "Close" else "Open") { open = !open }
                .semantics { stateDescription = if (open) "Open" else "Closed" }
                .padding(vertical = t.space.space2).testTag("settings_category_${category.tag}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                FotText(category.label, style = t.type.label)
                FotText(category.about, style = t.type.caption, color = t.colors.textSecondary)
            }
            Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = t.colors.textSecondary)
        }
        if (open) Column(Modifier.fillMaxWidth().padding(bottom = t.space.space3).testTag("settings_open_${category.tag}"), verticalArrangement = Arrangement.spacedBy(t.space.space3)) { content() }
        FotHairline()
    }
}

@Composable
private fun PaperSafetySection(controller: AutonomousController, run: (() -> Unit) -> Unit) {
    controller.revision
    val engine = controller.paperEngine
    FotPanelSection(style = FotPanelStyle.CARD, title = "Paper Trading Safety",
        subtitle = "Autonomous paper trading can be paused at any time. No real-money execution or brokerage order submission exists.") {
        FotKeyValueRow("Session loaded", (engine != null).toString())
        FotKeyValueRow("Paused by user", (engine?.summary()?.paused ?: false).toString())
        QuantActionRow {
            QuantActionButton("Pause paper trading", "quant_settings_pause", run, FotButtonVariant.DESTRUCTIVE) { controller.paperPause() }
            QuantActionButton("Resume paper trading", "quant_settings_resume", run) { controller.paperResume() }
        }
    }
}

@Composable
private fun StoresSection(controller: AutonomousController) {
    controller.revision
    val engine = controller.paperEngine
    val warning = FotTheme.tokens.colors.warning
    FotPanelSection(style = FotPanelStyle.CARD, title = "Persisted Stores",
        subtitle = "All stores persist under files/fot/p2.2/ with schema checks and safe fallback on corrupt or newer schemas.") {
        FotKeyValueRow("Experiments", controller.experimentStore.all().size.toString())
        FotKeyValueRow("Experiment hash integrity issues", controller.experimentStore.hashIntegrityIssues.toString())
        FotKeyValueRow("Learning records", controller.learningStore.allRecords().size.toString())
        FotKeyValueRow("Strategy versions", controller.versionStore.all().size.toString())
        FotKeyValueRow("Template OS drafts / history", "${controller.templateOs.aiDrafts().size} / ${controller.templateOs.allTemplates().size} templates")
        FotKeyValueRow("Paper session", if (engine == null) "not loaded" else "bar ${engine.summary().nextBarIndex}/${engine.summary().totalBars}")
        val warnings = controller.loadWarnings()
        if (warnings.isNotEmpty()) {
            Text("Load warnings", color = warning, style = FotTheme.tokens.type.label)
            FotBulletList(warnings, color = warning)
        }
    }
}

@Composable
private fun StatusSection(controller: AutonomousController) {
    controller.revision
    val snapshot = controller.commandCenter()
    FotPanelSection(style = FotPanelStyle.CARD, title = "System Status & Honesty",
        subtitle = "Capabilities are reported exactly as configured. Direct AI requires separate confirmation in QX research. No brokerage or real-money execution.") {
        snapshot.systemStatus.forEach { (key, value) -> FotKeyValueRow(key, value) }
        FotKeyValueRow("Feed status", "${snapshot.feedStatus.name} · ${snapshot.feedLabel}")
        FotKeyValueRow("Data is synthetic", snapshot.dataIsSynthetic.toString())
        FotKeyValueRow("D13 decisions", "All 20 decisions remain UNDECIDED")
    }
    BrokerSection(controller)
    FotPanelSection(style = FotPanelStyle.CARD, title = "Known Limitations", subtitle = "Stated plainly so no capability is overstated.") {
        FotBulletList(snapshot.limitations, color = FotTheme.tokens.colors.warning)
    }
}

/** What each broker can do for the app, and what is missing. */
@Composable
private fun BrokerSection(controller: AutonomousController) {
    FotPanelSection(style = FotPanelStyle.CARD, title = "Brokers", subtitle = "The app cannot send an order with real money.") {
        controller.p23Facade.brokers.forEach { b ->
            Column(Modifier.fillMaxWidth().testTag("broker_${b.id}"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space1)) {
                FotText(b.label, style = FotTheme.tokens.type.label)
                b.functions.groupBy { it.state to it.reason }.forEach { (why, all) ->
                    FotText("${why.first.label}: ${all.joinToString { it.function.label.replaceFirstChar(Char::lowercase) }}", style = FotTheme.tokens.type.caption)
                    FotText(why.second, style = FotTheme.tokens.type.caption, color = FotTheme.tokens.colors.textSecondary)
                }
                FotText("What is needed", style = FotTheme.tokens.type.caption)
                FotBulletList(b.needs)
            }
        }
    }
}
