package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotConfirmDialog
import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotHairline
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotMeter
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.qx.campaign.Campaign
import com.fot.core.p23.qx.campaign.CampaignHypothesis
import com.fot.core.p23.qx.campaign.CampaignState
import com.fot.core.p23.qx.campaign.CampaignStep
import com.fot.core.p23.qx.campaign.HypothesisState
import com.fot.core.p23.qx.campaign.IdeaReader
import com.fot.core.p23.qx.mission.CandidateState
import java.math.BigDecimal
import java.util.Locale

/* The parts of one campaign in the Lab. They show what is stored, and only the buttons of the owner change something. */

/** How much of the one permission is used. */
@Composable
internal fun PermissionUse(c: Campaign, tested: Int) {
    val t = FotTheme.tokens
    @Composable fun line(name: String, used: String, part: Float, tag: String) = Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
        FotKeyValueRow(name, used)
        FotMeter(part.coerceIn(0f, 1f))
    }
    line("Nights", "${c.nights.size} of ${c.permission.nights}", c.nights.size / c.permission.nights.toFloat(), "campaign_nights")
    line("Rules", "$tested of ${c.permission.rules}", tested / c.permission.rules.toFloat(), "campaign_rules")
    if (c.permission.cap.signum() > 0) line("AI cost", "${CampaignWords.money(c.spent)} of ${CampaignWords.money(c.permission.cap)}", c.spent.toFloat() / c.permission.cap.toFloat(), "campaign_cost")
    else FotText("No AI is asked, so it costs no money.", style = t.type.caption, color = t.colors.textMuted)
}

/** Pause, go on, one test now and end. Ending asks first, because it cannot be taken back. */
@Composable
internal fun CampaignButtons(control: CampaignController, c: Campaign) {
    if (c.over) return
    var asks by rememberSaveable(c.id) { mutableStateOf(false) }
    QuantActionRow {
        if (c.state == CampaignState.PAUSED) FotButton("Go on", onClick = { control.goOn(c.id) }, size = FotButtonSize.SMALL, testTag = "campaign_go_on")
        else {
            FotButton("Pause", onClick = { control.pause(c.id) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "campaign_pause")
            FotButton("Test one now", onClick = control::testNow, enabled = control.working == null, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "campaign_test")
        }
        FotButton("End campaign", onClick = { asks = true }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "campaign_end")
    }
    if (asks) FotConfirmDialog("End this campaign?", "FOT stops working on this idea and cannot go on with it later. Its results stay, and engines that it found are watched further.", "End it",
        onConfirm = { asks = false; control.end(c.id) }, onDismiss = { asks = false }, destructive = true, testTag = "campaign_end_dialog")
}

@Composable
internal fun CampaignNow(controller: AutonomousController, c: Campaign, view: CampaignView) {
    val t = FotTheme.tokens
    val control = controller.campaigns
    val testing = c.testing
    val h = testing ?: view.next?.takeIf { view.newest?.id == c.id }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
        FotText("Round ${c.round}", style = t.type.section, modifier = Modifier.weight(1f))
        FotBadge(c.state.label, CampaignWords.tone(c.state), Modifier.testTag("campaign_state"))
    }
    if (c.over) FotNotice(c.endedWhy, tone = t.colors.info, testTag = "campaign_ended")
    else {
        StepBar(CampaignStep.entries.size, c.step.ordinal + 1, "Step ${c.step.ordinal + 1} of ${CampaignStep.entries.size}: ${c.step.label}", "campaign_step")
        FotText(CampaignStep.entries.joinToString("  ") { if (it == c.step) "\u25b8 ${it.label}" else it.label }, style = t.type.caption, color = t.colors.textSecondary)
    }
    if (c.needs.isNotEmpty()) FotNotice(c.needs, tone = t.colors.warning, testTag = "campaign_needs")
    control.problem?.let { FotNotice(it, tone = t.colors.warning, testTag = "campaign_problem") }
    if (!c.over) FotText(control.working ?: c.rests.ifEmpty { c.now }, style = t.type.caption, color = t.colors.textSecondary, modifier = Modifier.testTag("campaign_doing"))
    if (h != null) {
        FotText(if (testing != null) "Testing now, ${h.short}, ${h.market.label}" else "Next, ${h.short}, ${h.market.label}", style = t.type.label, color = t.colors.accent)
        FotText(h.claim, style = t.type.body, modifier = Modifier.testTag("campaign_claim"))
        if (h.ifFails.isNotEmpty()) FotText("If it fails: ${h.ifFails}", style = t.type.caption, color = t.colors.textSecondary)
        if (testing != null) FotButton("Look at the test", onClick = control::showMission, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "campaign_mission")
    }
    PermissionUse(c, view.tested(c))
    CampaignButtons(control, c)
}

@Composable
internal fun CampaignHypotheses(control: CampaignController, c: Campaign) {
    val t = FotTheme.tokens
    FotText("Your idea", style = t.type.label, color = t.colors.textSecondary)
    FotText(c.idea, style = t.type.body, modifier = Modifier.testTag("campaign_idea"))
    FotText("${c.reading.claim} It is wrong if: ${c.reading.wrongIf}", style = t.type.caption, color = t.colors.textSecondary)
    if (c.hypotheses.isEmpty()) FotEmptyState(null, "FOT writes the first hypothesis when it begins.", compact = true)
    // Children stand below their parent, so the way from one to the next can be read.
    fun depth(h: CampaignHypothesis): Int { var n = 0; var at: CampaignHypothesis? = h; while (at?.parent != null && n < DEEPEST) { at = c.find(at.parent!!); n++ }; return n }
    fun line(h: CampaignHypothesis): List<CampaignHypothesis> = listOf(h) + c.hypotheses.filter { it.parent == h.number && it.number != h.number }.flatMap(::line)
    c.hypotheses.filter { it.parent == null || c.find(it.parent!!) == null }.flatMap(::line).distinctBy { it.number }.forEach { h ->
        Column(Modifier.fillMaxWidth().padding(start = t.space.space3 * depth(h)).testTag("hypothesis_${h.short}"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
                FotText("${h.short}  ${h.market.label}", style = t.type.label, modifier = Modifier.weight(1f))
                FotBadge(h.state.label, CampaignWords.tone(h.state))
            }
            FotText(h.claim, style = t.type.body)
            FotText(h.origin.label + (h.parent?.let { ", after H$it" } ?: "") + if (h.lesson.isEmpty()) "" else ". ${h.lesson}", style = t.type.caption, color = t.colors.textSecondary)
            FotHairline()
        }
    }
    if (c.over) return
    var text by rememberSaveable(c.id) { mutableStateOf("") }
    FotText("Add a hypothesis", style = t.type.label, color = t.colors.textSecondary)
    FotTextField(text, { text = it.take(IdeaReader.MAX_IDEA) }, "What should be tested next", singleLine = false, testTag = "hypothesis_text", placeholder = "A fast fall with much volume turns")
    control.problem?.let { FotNotice(it, tone = t.colors.warning, testTag = "campaign_problem") }
    FotButton("Add it", onClick = { control.add(c.id, text) { ok -> if (ok) text = "" } }, enabled = text.isNotBlank(), variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "hypothesis_add")
}

@Composable
internal fun CampaignResults(controller: AutonomousController, c: Campaign) {
    val t = FotTheme.tokens
    val done = c.hypotheses.filter { it.over }
    fun count(s: HypothesisState) = done.count { it.state == s }
    val passed = count(HypothesisState.PASSED)
    FotText(if (passed == 0) "No rule has passed yet" else "${CampaignWords.plural(passed, "rule")} passed every test", style = t.type.section, modifier = Modifier.testTag("campaign_result"))
    FotText("$passed passed, ${count(HypothesisState.FAILED)} failed, ${count(HypothesisState.UNCLEAR)} unclear", style = t.type.body)
    done.asReversed().forEach { h ->
        Column(Modifier.fillMaxWidth().testTag("result_${h.short}"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
                FotText("${h.short}  ${h.market.label}", style = t.type.label, modifier = Modifier.weight(1f))
                FotBadge(h.state.label, CampaignWords.tone(h.state))
            }
            val rules = controller.missions.firstOrNull { it.id == h.missionId }?.candidates.orEmpty().filter { it.state == CandidateState.TESTED }
            rules.forEach { r ->
                FotKeyValueRow(r.origin.ifEmpty { "Rule ${r.number}" }, listOfNotNull("${r.trades} trades", r.expectancyR?.let { String.format(Locale.ROOT, "%+.2f R", it) }).joinToString(", "))
            }
            if (h.lesson.isNotEmpty()) FotText(h.lesson, style = t.type.caption, color = t.colors.textSecondary)
            FotHairline()
        }
    }
    if (done.isNotEmpty()) FotText("The mean result of a trade after costs, in R. 1 R is what one trade may lose.", style = t.type.caption, color = t.colors.textMuted)
    FotText(CampaignWords.TO_PASS, style = t.type.caption, color = t.colors.textMuted)
}

@Composable
internal fun CampaignLog(c: Campaign) {
    val t = FotTheme.tokens
    c.log.groupBy { it.night }.entries.sortedByDescending { it.key }.forEach { (night, notes) ->
        val cost = notes.mapNotNull { it.costUsd.toBigDecimalOrNull() }.fold(BigDecimal.ZERO, BigDecimal::add)
        FotKeyValueRow(c.nights.indexOf(night).let { if (it < 0) "Day of $night" else "Night ${it + 1}, $night" }, if (cost.signum() > 0) CampaignWords.money(cost) else "", modifier = Modifier.testTag("log_$night"))
        notes.asReversed().forEach { n -> FotText("${CampaignWords.clock(n.atMs)}  ${n.text}", style = t.type.caption, color = t.colors.textSecondary) }
        FotHairline()
    }
}

private const val DEEPEST = 4
