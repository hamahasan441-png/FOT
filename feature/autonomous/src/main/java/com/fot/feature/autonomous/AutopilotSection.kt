package com.fot.feature.autonomous

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotDisclosure
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.omega.found.FoundStage

/** The first page of Research: the idea that FOT works on, what waits for the owner, and the engines. */
@Composable
internal fun AutopilotDestination(controller: AutonomousController, onSection: (QuantDestination) -> Unit, onMasterAi: () -> Unit, onOpenLab: () -> Unit) {
    val t = FotTheme.tokens
    val control = controller.campaigns
    LaunchedEffect(controller.revision) { control.load() }
    val view = control.view
    val c = view?.active
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space3)) {
        val waiting = view?.engines.orEmpty().filter { it.stage == FoundStage.YOUR_WORD }
        if (waiting.isNotEmpty() && control.openEngine == null) FotPanelSection(title = "Your turn", style = FotPanelStyle.CARD, testTag = "autopilot_your_turn", subtitle = "New prices speak for it. Only you can give it a voice.") {
            waiting.forEach { e -> FotButton("${e.short}, ${e.name.take(40)}", onClick = { control.openEngine = e.id }, size = FotButtonSize.SMALL, testTag = "autopilot_turn_${e.short}") }
        }
        FotPanelSection(title = "Autopilot", style = FotPanelStyle.CARD, testTag = "autopilot_card", subtitle = if (c == null) "Give FOT an idea and one permission. It then tests, decides and learns by itself at night." else null) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
                control.missing?.let { FotNotice(it, tone = t.colors.warning, testTag = "autopilot_missing") }
                view?.warning?.let { FotNotice(it, tone = t.colors.warning, testTag = "autopilot_warning") }
                if (c != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
                        FotText(c.name, style = t.type.section, modifier = Modifier.weight(1f).testTag("autopilot_name"))
                        FotBadge(c.state.label, CampaignWords.tone(c.state))
                    }
                    if (c.needs.isNotEmpty()) FotNotice(c.needs, tone = t.colors.warning, testTag = "autopilot_needs")
                    FotText(control.working ?: c.rests.ifEmpty { c.now }, style = t.type.caption, color = t.colors.textSecondary)
                    c.testing?.let { FotText("Testing now: ${it.claim}", style = t.type.body, modifier = Modifier.testTag("autopilot_testing")) }
                    PermissionUse(c, view.tested(c))
                }
                control.problem?.let { FotNotice(it, tone = t.colors.warning) }
                QuantActionRow {
                    if (c != null) FotButton("Open campaign", onClick = { control.openCampaign(c.id); onOpenLab() }, size = FotButtonSize.SMALL, testTag = "autopilot_campaign")
                    else FotButton("New idea", onClick = { control.newIdea(); onMasterAi() }, enabled = control.missing == null, size = FotButtonSize.SMALL, testTag = "autopilot_idea")
                    if (view?.report != null) FotButton("Morning report", onClick = { control.openReport(); onMasterAi() }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "autopilot_morning")
                }
                if (c != null) CampaignButtons(control, c)
                val over = view?.campaigns.orEmpty().filter { it.over }.asReversed()
                if (over.isNotEmpty()) FotDisclosure("Earlier campaigns, ${over.size}", testTag = "autopilot_earlier") {
                    over.forEach { x ->
                        FotText("${x.name}. ${x.endedWhy}", style = t.type.caption, color = t.colors.textSecondary)
                        FotButton("Open it", onClick = { control.openCampaign(x.id); onOpenLab() }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "autopilot_open_${x.short}")
                    }
                }
            }
        }
        FotPanelSection(title = "Engines", style = FotPanelStyle.CARD, testTag = "autopilot_engines") {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space3)) { EnginesPart(controller) }
        }
        FotPanelSection(title = "Your own research", style = FotPanelStyle.CARD, testTag = "autopilot_links") {
            LINKS.forEach { (to, about) ->
                Column(Modifier.fillMaxWidth().heightIn(min = t.space.touchTarget).clickable(role = Role.Button, onClickLabel = "Open ${to.label}") { onSection(to) }.testTag("autopilot_to_${to.tag}"), verticalArrangement = Arrangement.Center) {
                    FotText(to.label, style = t.type.body)
                    FotText(about, style = t.type.caption, color = t.colors.textSecondary)
                }
            }
        }
    }
}

/** What the autopilot does now in one line, or null without a campaign. */
fun autopilotLine(controller: AutonomousController): String? = controller.campaigns.view?.let { v -> v.active?.let { CampaignWords.strip(it, v.tested(it)) } }

/**
 * Keeps that line new, and with [show] writes it below the chart of a phone. It is only text, because every point of height
 * belongs to the chart. A wide screen shows the line in its status bar.
 */
@Composable
fun AutopilotStrip(controller: AutonomousController, show: Boolean) {
    val t = FotTheme.tokens
    LaunchedEffect(controller.revision) { controller.campaigns.load() }
    if (show) autopilotLine(controller)?.let { FotText(it, Modifier.fillMaxWidth().background(t.colors.surface).padding(horizontal = t.space.space3).testTag("autopilot_strip"), t.colors.accent, t.type.caption, 1) }
}

private val LINKS = listOf(
    QuantDestination.DISCOVERY to "One mission that you set up yourself, and the researcher",
    QuantDestination.PAPER_TRADING to "Simulated orders and the paper desk",
    QuantDestination.RESEARCH_DATA to "Prices on this phone, downloads and files",
    QuantDestination.HISTORY_REPORTS to "What was tested, with every report",
    QuantDestination.KNOWLEDGE to "What is known and what was found",
)
