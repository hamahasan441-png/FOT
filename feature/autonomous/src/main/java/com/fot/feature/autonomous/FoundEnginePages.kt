package com.fot.feature.autonomous

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotDisclosure
import com.fot.core.designsystem.components.FotHairline
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.omega.engine.EngineGroup
import com.fot.core.p23.omega.engine.EngineId
import com.fot.core.p23.omega.found.FoundEngine
import com.fot.core.p23.omega.found.FoundStage
import com.fot.core.p23.qx.campaign.Campaign

/** A bar of equal parts, filled up to [done]. [words] say the same for a screen reader. */
@Composable
internal fun StepBar(parts: Int, done: Int, words: String, tag: String) {
    val t = FotTheme.tokens
    Spacer(Modifier.fillMaxWidth().height(t.space.space2).semantics { contentDescription = words }.testTag(tag).drawBehind {
        val gap = t.space.space1.toPx()
        val wide = (size.width - gap * (parts - 1)) / parts
        repeat(parts) { i -> drawRoundRect(if (i < done) t.colors.accent else t.colors.borderControl, Offset(i * (wide + gap), 0f), Size(wide, size.height), CornerRadius(size.height / 2)) }
    })
}

/** The engines that FOT found, first those of [campaign], and the 24 that are built in. A tap on a found one opens its page. */
@Composable
internal fun EnginesPart(controller: AutonomousController, campaign: Campaign? = null) {
    val t = FotTheme.tokens
    val control = controller.campaigns
    val view = control.view
    val open = view?.engines?.firstOrNull { it.id == control.openEngine }
    if (view != null && open != null) return EnginePage(control, view, open)
    val engines = view?.engines.orEmpty().sortedWith(compareBy({ it.stage != FoundStage.YOUR_WORD }, { -it.number }))
    if (campaign != null) {
        FotText("From this campaign", style = t.type.label, color = t.colors.textSecondary)
        val mine = engines.filter { it.campaignId == campaign.id }
        if (mine.isEmpty()) FotText("None yet. FOT builds an engine only from a rule that passed.", style = t.type.caption, color = t.colors.textMuted, modifier = Modifier.testTag("engines_none"))
        mine.forEach { EngineRow(control, it) }
    }
    val others = engines.filter { campaign == null || it.campaignId != campaign.id }
    if (campaign == null || others.isNotEmpty()) FotText(if (campaign == null) "Found by FOT" else "Found before", style = t.type.label, color = t.colors.textSecondary)
    if (campaign == null && others.isEmpty()) FotText("None yet. FOT builds an engine only from a rule that passed every test, and that is rare.", style = t.type.caption, color = t.colors.textMuted, modifier = Modifier.testTag("engines_none"))
    others.forEach { EngineRow(control, it) }
    if (engines.isNotEmpty()) FotText(CampaignWords.ONE_VOICE, style = t.type.caption, color = t.colors.textMuted)
    if (view != null && !view.watching && engines.any { it.stage == FoundStage.SILENT || it.stage == FoundStage.VOICE || it.stage == FoundStage.YOUR_WORD }) {
        FotNotice("You stopped everything, so no engine is compared with new prices.", tone = t.colors.warning, testTag = "engines_rest")
        FotButton("Compare them again", onClick = control::watchAgain, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "engines_watch")
    }
    FotDisclosure("Built in, ${EngineId.entries.size}", testTag = "engines_built_in") {
        EngineGroup.entries.forEach { g ->
            FotText(g.label, style = t.type.label, color = t.colors.accent)
            EngineId.entries.filter { it.group == g }.forEach { FotKeyValueRow(it.number.toString(), it.label, mono = false) }
        }
        FotText("They calculate on this phone. Whether one helps on a market is tested in Research, Discovery.", style = t.type.caption, color = t.colors.textMuted)
    }
}

@Composable
private fun EngineRow(control: CampaignController, e: FoundEngine) {
    val t = FotTheme.tokens
    Column(
        Modifier.fillMaxWidth().heightIn(min = t.space.touchTarget).clickable(role = Role.Button, onClickLabel = "Open the page of this engine") { control.openEngine = e.id }.testTag("engine_${e.short}"),
        verticalArrangement = Arrangement.spacedBy(t.space.space1),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
            FotText("${e.short}  ${e.name}", style = t.type.body, modifier = Modifier.weight(1f))
            FotBadge(e.stage.label, CampaignWords.tone(e.stage))
        }
        FotText("${e.market}. ${e.steps.lastOrNull()?.why ?: e.stage.about}", style = t.type.caption, color = t.colors.textSecondary)
        StepBar(5, e.stage.step, "Step ${e.stage.step} of 5: ${e.stage.label}", "engine_life_${e.short}")
        FotHairline()
    }
}

/** Everything that is known about one found engine, and the one decision that only the owner can make. */
@Composable
private fun EnginePage(control: CampaignController, view: CampaignView, e: FoundEngine) {
    val t = FotTheme.tokens
    Column(Modifier.fillMaxWidth().testTag("engine_page"), verticalArrangement = Arrangement.spacedBy(t.space.space3)) {
        FotButton("All engines", onClick = { control.openEngine = null }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "engine_back")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
            Column(Modifier.weight(1f)) {
                FotText("Found engine ${e.short}, version ${e.version}, ${e.market}", style = t.type.caption, color = t.colors.textSecondary)
                FotText(e.name, style = t.type.section)
            }
            FotBadge(e.stage.label, CampaignWords.tone(e.stage))
        }
        StepBar(5, e.stage.step, "Step ${e.stage.step} of 5: ${e.stage.label}", "engine_life")
        FotText("Draft, past, silent watch, your word, voice", style = t.type.caption, color = t.colors.textMuted)
        FotText(e.stage.about, style = t.type.body, modifier = Modifier.testTag("engine_about"))
        control.problem?.let { FotNotice(it, tone = t.colors.warning, testTag = "engine_problem") }
        FotText(e.recipe.hypothesis, style = t.type.body)
        FotText("A simpler reason: ${e.recipe.alternative}", style = t.type.caption, color = t.colors.textSecondary)
        if (e.recipe.formula.isNotBlank()) FotKeyValueRow("Its formula", e.recipe.formula)
        FotKeyValueRow("Its rule", e.recipe.dna?.let { "A strategy with several parts" } ?: e.recipe.family.name.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase), mono = false)

        FotText("Does the price go to its side?", style = t.type.label, color = t.colors.textSecondary)
        val past = e.past
        val looks = view.looks[e.id].orEmpty()
        if (past == null) FotText("Its past is not counted yet.", style = t.type.caption, color = t.colors.textMuted)
        else {
            FotKeyValueRow("Past, earlier", "${CampaignWords.pct(past.firstPct)} in ${past.first} cases")
            FotKeyValueRow("Past, later", "${CampaignWords.pct(past.laterPct)} in ${past.later} cases")
            FotText("These prices chose the rule, so they prove nothing.", style = t.type.caption, color = t.colors.textMuted)
        }
        val last = looks.lastOrNull()
        if (last == null) FotKeyValueRow("New prices", "Not enough yet", mono = false, modifier = Modifier.testTag("engine_new"))
        else {
            FotKeyValueRow("New prices", "${CampaignWords.pct(last.mean)} in ${last.gains.size} cases", modifier = Modifier.testTag("engine_new"))
            FotKeyValueRow("Watched", "${CampaignWords.day(last.fromMs)} to ${CampaignWords.day(last.toMs)}", mono = false)
            FotKeyValueRow("Luck alone gives as much", "${CampaignWords.share(last.chance)}, allowed ${CampaignWords.share(last.allowed)}")
        }
        past?.let { FotKeyValueRow("Costs, in and out", CampaignWords.pct(it.costPct, sign = false)) }
        past?.let { p -> FotKeyValueRow("Most like a built-in engine", p.alike?.let { "${it.label}, ${CampaignWords.share(p.alikeShare)} of its cases" } ?: "None", mono = false) }
        CampaignWords.wait(e, view.progress[e.id])?.let { FotText(it, style = t.type.caption, color = t.colors.textSecondary, modifier = Modifier.testTag("engine_wait")) }

        if (e.mayHaveVoice || e.stage == FoundStage.VOICE) {
            FotText("With a voice it can support a Buy or Sell, but never make one alone. It is muted again if it stops helping.", style = t.type.body)
            QuantActionRow {
                if (e.stage == FoundStage.VOICE) FotButton("Take its voice away", onClick = { control.keepSilent(e.id) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "engine_silent")
                else {
                    if (e.stage == FoundStage.YOUR_WORD) FotButton("Keep silent", onClick = { control.keepSilent(e.id) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "engine_silent")
                    FotButton("Give it a voice", onClick = { control.giveVoice(e.id) }, size = FotButtonSize.SMALL, testTag = "engine_voice")
                }
            }
        }
        FotDisclosure("Its history, ${e.steps.size}", testTag = "engine_history") {
            e.steps.asReversed().forEach { s -> FotText("${CampaignWords.day(s.atMs)}  ${s.stage.label}${if (s.byOwner) ", by you" else ""}. ${s.why}", style = t.type.caption, color = t.colors.textSecondary) }
            FotText("ID ${e.id}", style = t.type.caption, color = t.colors.textMuted)
        }
    }
}
