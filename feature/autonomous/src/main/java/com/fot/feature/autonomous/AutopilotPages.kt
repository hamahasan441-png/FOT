package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotBulletList
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotIconButton
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.marketdata.fetch.BinanceArchive
import com.fot.core.p23.qx.campaign.IdeaReader
import com.fot.core.p23.qx.campaign.Permission
import com.fot.core.p23.qx.researcher.ResearcherLimits

/* The pages of the autopilot in the sheet of Master AI: an idea, the one permission for it, and the report of the last night. */

/**
 * One line about the autopilot above the conversation, with the next step that makes sense. Without a campaign there is none,
 * and it is no card: on a small phone the button that sends a question has to stay in view.
 */
@Composable
internal fun AutopilotEntry(controller: AutonomousController, onOpenCampaign: () -> Unit) {
    val t = FotTheme.tokens
    val control = controller.campaigns
    LaunchedEffect(controller.revision) { control.load() }
    val view = control.view ?: return
    val report = view.report?.takeIf { view.unread }
    val active = view.active
    if (report == null && active == null) return
    Row(Modifier.fillMaxWidth().testTag("autopilot_entry"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
        FotText(if (report != null) "Morning report: ${report.title}" else CampaignWords.strip(active!!, view.tested(active)), Modifier.weight(1f).testTag("autopilot_news"), style = t.type.body, maxLines = 1)
        if (report != null) FotButton("Read", onClick = control::openReport, size = FotButtonSize.SMALL, testTag = "autopilot_report")
        else FotButton("Open", onClick = { control.openCampaign(active!!.id); onOpenCampaign() }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "autopilot_open")
    }
}

/** The idea, how FOT reads it, and then the permission card. */
@Composable
internal fun IdeaPage(controller: AutonomousController, onStarted: () -> Unit) {
    val t = FotTheme.tokens
    val control = controller.campaigns
    val draft = control.draft
    LaunchedEffect(Unit) { control.load() }
    if (draft.limits) return PermissionCard(controller, onStarted)
    FotPanelSection(title = "Your idea", style = FotPanelStyle.CARD, testTag = "idea_page", subtitle = "Write what you believe about the price, in English or Kurdish. FOT reads it on this phone.") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space3)) {
            FotTextField(draft.text, control::write, "Idea", singleLine = false, testTag = "idea_text", placeholder = "After a fast fall, Bitcoin often turns.")
            val active = control.view?.active
            if (active != null) FotNotice("FOT works on ${active.name} now. It works on one idea at a time.", tone = t.colors.warning, testTag = "idea_busy")
            control.missing?.let { FotNotice(it, tone = t.colors.warning) }
            val u = draft.understood
            val reading = draft.reading
            if (u != null && reading == null) {
                FotText(u.question, style = t.type.body, modifier = Modifier.testTag("idea_question"))
                u.choices.forEachIndexed { i, c -> FotFilterChip(c.label, false, { control.choose(i) }, testTag = "idea_choice_$i") }
            }
            if (reading != null) {
                FotText("I can test that. This is how I read it:", style = t.type.body)
                Part("Claim", reading.claim, "idea_claim")
                Part("It is wrong if", reading.wrongIf, "idea_wrong")
                Part("A simpler reason", reading.simpler, "idea_simpler")
            }
            QuantActionRow {
                FotButton("Back", onClick = { control.page = null }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "idea_back")
                if (reading == null) FotButton("Read my idea", onClick = control::understand, enabled = draft.text.isNotBlank(), size = FotButtonSize.SMALL, testTag = "idea_read")
                else FotButton("Set the limits", onClick = { control.setLimits(true) }, enabled = active == null && control.missing == null, size = FotButtonSize.SMALL, testTag = "idea_limits")
            }
        }
    }
}

@Composable
private fun Part(name: String, text: String, tag: String) = Column(Modifier.fillMaxWidth()) {
    FotText(name, style = FotTheme.tokens.type.label, color = FotTheme.tokens.colors.textSecondary)
    FotText(text, style = FotTheme.tokens.type.body, modifier = Modifier.testTag(tag))
}

/** The one permission. Every number on it is a limit that the core checks before each test. */
@Composable
private fun PermissionCard(controller: AutonomousController, onStarted: () -> Unit) {
    val t = FotTheme.tokens
    val control = controller.campaigns
    val links = LocalUriHandler.current
    val named = control.draft.understood?.markets.orEmpty().ifEmpty { IdeaReader.markets }
    var symbols by rememberSaveable { mutableStateOf(named.map { it.symbol }.distinct()) }
    var frames by rememberSaveable { mutableStateOf(named.map { it.timeframe.name }.distinct()) }
    var nights by rememberSaveable { mutableIntStateOf(NIGHTS.indexOf(14)) }
    var rules by rememberSaveable { mutableIntStateOf(RULES.indexOf(40)) }
    val s = controller.chat.settings
    val mayAsk = s.ready && !s.local
    var cost by rememberSaveable { mutableIntStateOf(if (mayAsk) COSTS.indexOf("3") else 0) }
    var charging by rememberSaveable { mutableStateOf(true) }
    var sending by rememberSaveable { mutableStateOf(false) }
    val markets = IdeaReader.markets.filter { it.symbol in symbols && it.timeframe.name in frames }
    val cap = if (mayAsk) COSTS[cost] else "0"
    val permission = Permission(markets, NIGHTS[nights], RULES[rules], cap, if (cap == "0") "" else s.model, charging)
    fun List<String>.flip(x: String) = if (x in this) this - x else this + x

    FotPanelSection(title = "Permission", style = FotPanelStyle.CARD, testTag = "permission_card", subtitle = "You agree once. FOT then works by itself until one of these limits is reached.") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space3)) {
            FotText(control.draft.text, style = t.type.body)
            FotText("Where", style = t.type.label, color = t.colors.textSecondary)
            QuantActionRow {
                IdeaReader.markets.map { it.symbol }.distinct().forEach { m -> FotFilterChip(m, m in symbols, { symbols = symbols.flip(m) }, testTag = "permission_$m") }
                IdeaReader.markets.map { it.timeframe }.distinct().forEach { f -> FotFilterChip(f.label, f.name in frames, { frames = frames.flip(f.name) }, testTag = "permission_${f.name}") }
            }
            val archive = markets.any { it.symbol != GOLD }
            val terms = control.view?.terms == true
            if (archive && !terms) {
                FotText("FOT downloads the prices of BTC and ETH from the public Binance archive. $ARCHIVE_LICENCE", style = t.type.caption, color = t.colors.textSecondary)
                QuantActionRow {
                    FotButton("Accept the dataset terms", onClick = control::acceptTerms, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "permission_terms")
                    FotButton("Read the terms", onClick = { runCatching { links.openUri(BinanceArchive.TERMS_URL) } }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL)
                }
            }
            if (markets.any { it.symbol == GOLD }) control.goldProblem?.let { FotNotice("Gold: $it Without prices FOT tests the other markets only.", tone = t.colors.warning, testTag = "permission_gold") }
            FotText("Limits", style = t.type.label, color = t.colors.textSecondary)
            Stepper("Nights", "${ResearcherLimits.FROM_HOUR}:00 to 0${ResearcherLimits.TO_HOUR}:00, at most ${ResearcherLimits.MISSIONS_PER_NIGHT} tests a night", NIGHTS[nights].toString(), nights, NIGHTS.lastIndex, "nights") { nights = it }
            Stepper("Rules to test", control.view?.rulesLeft?.let { "$it are left this month for all research of this phone" } ?: "All research of this phone shares ${ResearcherLimits.RULES_PER_MONTH} in a month", RULES[rules].toString(), rules, RULES.lastIndex, "rules") { rules = it }
            if (mayAsk) {
                Stepper("AI cost", "The most it can ever spend", "$" + COSTS[cost], cost, COSTS.lastIndex, "cost") { cost = it }
                FotText(if (cap == "0") "No model is asked. FOT writes the next hypotheses with its own rules." else "Your idea, the results and facts about the prices go to ${receivers(s.model)} for each new hypothesis. All AI costs of this phone together also stay visible in Settings, Master AI.", style = t.type.caption, color = t.colors.textMuted)
            } else FotText(if (s.local) "No AI cost. The model on this phone is not asked at night. FOT writes the next hypotheses with its own rules." else "No AI cost. No model is set up, so FOT writes the next hypotheses with its own rules.", style = t.type.caption, color = t.colors.textMuted, modifier = Modifier.testTag("permission_no_ai"))
            FotFilterChip("Only while it charges", charging, { charging = !charging }, testTag = "permission_charging")
            Says("FOT does by itself", listOf("Loads prices, writes hypotheses and tests them", "Builds an engine from a rule that passed and watches it in silence, also after the campaign"))
            Says("FOT always asks you", listOf("Before an engine gets a voice, or a limit is raised"))
            Says("FOT never", listOf("Sends an order with real money"))
            val problem = permission.problem() ?: "Accept the terms of the archive first, or leave out BTC and ETH.".takeIf { archive && !terms }
            (control.problem ?: problem)?.let { FotNotice(it, tone = t.colors.warning, testTag = "permission_problem") }
            QuantActionRow {
                FotButton("Not now", onClick = { control.setLimits(false) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "permission_no")
                FotButton("Allow and start", onClick = { sending = true; control.allow(permission) { ok -> sending = false; if (ok) onStarted() } }, enabled = problem == null && !sending, size = FotButtonSize.SMALL, testTag = "permission_yes")
            }
            FotText("Android decides when an app that is not open gets time, so a night can stay empty. An empty night does not count.", style = t.type.caption, color = t.colors.textMuted)
        }
    }
}

@Composable
private fun Says(title: String, lines: List<String>) = Column(Modifier.fillMaxWidth()) {
    FotText(title, style = FotTheme.tokens.type.label, color = FotTheme.tokens.colors.textSecondary)
    FotBulletList(lines)
}

@Composable
private fun Stepper(name: String, about: String, value: String, at: Int, last: Int, tag: String, go: (Int) -> Unit) {
    val t = FotTheme.tokens
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            FotText(name, style = t.type.body)
            FotText(about, style = t.type.caption, color = t.colors.textMuted)
        }
        FotIconButton(Icons.Filled.Remove, "Less, $name", { go(at - 1) }, enabled = at > 0, testTag = "permission_${tag}_less")
        FotText(value, style = t.type.section, modifier = Modifier.testTag("permission_$tag"))
        FotIconButton(Icons.Filled.Add, "More, $name", { go(at + 1) }, enabled = at < last, testTag = "permission_${tag}_more")
    }
}

/** What the last night brought. Opening it marks it as read. */
@Composable
internal fun ReportPage(controller: AutonomousController, onOpenCampaign: () -> Unit) {
    val t = FotTheme.tokens
    val control = controller.campaigns
    LaunchedEffect(Unit) { control.load() }
    val view = control.view
    val c = view?.newest
    val r = view?.report
    LaunchedEffect(r?.night, r?.complete) { if (r?.complete == true) control.reportRead() }
    FotPanelSection(title = "Morning report", style = FotPanelStyle.CARD, testTag = "report_page", subtitle = if (c == null || r == null) null else "${if (r.complete) "After" else "During"} ${CampaignWords.night(c)}, ${c.name}") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space3)) {
            if (c == null || r == null) FotText("There is no report yet. The first one comes after the first night with a test.", style = t.type.body, modifier = Modifier.testTag("report_none"))
            else {
                FotText(r.title, style = t.type.section, modifier = Modifier.testTag("report_title"))
                FotText("What FOT learned", style = t.type.label, color = t.colors.textSecondary)
                if (r.learned.isEmpty()) FotText("Nothing new in this night.", style = t.type.body) else FotBulletList(r.learned)
                FotText("Tonight", style = t.type.label, color = t.colors.textSecondary)
                FotText(r.tonight, style = t.type.body, modifier = Modifier.testTag("report_tonight"))
                if (r.needs.isNotEmpty()) {
                    FotText("FOT needs this from you", style = t.type.label, color = t.colors.warning)
                    Column(Modifier.testTag("report_needs")) { FotBulletList(r.needs) }
                }
                FotKeyValueRow("This night", "${CampaignWords.plural(r.tests, "test")}, ${CampaignWords.plural(r.rules, "rule")}, ${CampaignWords.money(r.costUsd)}")
                PermissionUse(c, view.tested(c))
            }
            QuantActionRow {
                FotButton("Back to the conversation", onClick = { control.page = null }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "report_back")
                if (c != null) FotButton("Open campaign", onClick = { control.page = null; control.openCampaign(c.id); onOpenCampaign() }, size = FotButtonSize.SMALL, testTag = "report_open")
            }
        }
    }
}

private const val GOLD = "XAUUSD"
private val NIGHTS = listOf(1, 3, 7, 14, 21, 30, 60)
private val RULES = listOf(5, 10, 20, 40, 60, 80, 100)
private val COSTS = listOf("0", "1", "2", "3", "5", "10", "20", "50")
