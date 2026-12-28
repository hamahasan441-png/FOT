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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotDropdown
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotHairline
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.marketdata.fetch.BinanceArchive
import com.fot.core.p23.qx.researcher.QuestionBook
import com.fot.core.p23.qx.researcher.SchoolLibrary
import com.fot.core.p23.qx.researcher.ResearcherLimits
import com.fot.core.p23.qx.researcher.ResearcherNote
import java.text.DateFormat
import java.util.Date

/** The research that FOT does by itself: its switch, the next question with its reason, the limits, what it found and what it thinks of its own work. */
@Composable
internal fun ResearcherSection(controller: AutonomousController) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    val control = controller.researcher
    LaunchedEffect(controller.revision) { control.load() }
    FotPanelSection(title = "Researcher", style = FotPanelStyle.CARD, testTag = "researcher_section",
        subtitle = "At night FOT chooses a question, tests its rules and learns from the answer. It approves no strategy, sends no order and pays no AI.") {
        val view = control.view
        if (view == null) { FotEmptyState(null, control.waiting ?: "Its records are being read.", compact = true); return@FotPanelSection }
        val s = view.state
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(tokens.space.space2)) {
            FotKeyValueRow("Status", control.working ?: if (s.on) "On. ${control.waiting.orEmpty()}".trim() else "Off", mono = false)
            if (s.stoppedWhy.isNotEmpty()) FotNotice("FOT switched it off by itself. ${s.stoppedWhy}", tone = colors.warning, testTag = "researcher_stopped")
            else if (!s.on) control.waiting?.let { FotNotice(it, tone = colors.info, testTag = "researcher_message") }
            view.warning?.let { FotNotice(it, tone = colors.warning, testTag = "researcher_warning") }
            if (s.termsAcceptedAtMs == 0L) Terms(control)
            QuantActionRow {
                if (s.on) FotButton("Switch off", onClick = { control.switch(false) }, variant = FotButtonVariant.DESTRUCTIVE, size = FotButtonSize.SMALL, testTag = "researcher_off")
                else FotButton("Switch on", onClick = { control.switch(true) }, size = FotButtonSize.SMALL, testTag = "researcher_on")
                FotButton("Ask one question now", onClick = control::askNow, enabled = control.working == null && view.next.isNotEmpty(), variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "researcher_ask")
                FotFilterChip("Only while it charges", s.onlyCharging, { control.setOnlyCharging(!s.onlyCharging) }, testTag = "researcher_charging")
            }
            Text("Between ${ResearcherLimits.FROM_HOUR}:00 and ${ResearcherLimits.TO_HOUR}:00. Android decides when an app that is not open gets time, so a night can stay empty.", style = tokens.type.caption, color = colors.textMuted)
            view.use?.let { u ->
                FotKeyValueRow("Questions this night", "${u.missionsTonight} of ${ResearcherLimits.MISSIONS_PER_NIGHT}")
                FotKeyValueRow("Rules tested this month", "${u.rulesThisMonth} of ${ResearcherLimits.RULES_PER_MONTH}")
            }
            FotHairline()
            SchoolOptions(view, control)
            Questions(view)
            if (view.results.isNotEmpty()) { FotHairline(); Results(view) }
            FotHairline()
            Text("What it checks in its own work", style = tokens.type.label, color = colors.textSecondary)
            // The limits stand above. Only a limit that did not hold is said again.
            view.checks.filterNot { it.ok && it.name == "Limits" }.forEach { c -> FotKeyValueRow((if (c.ok) "\u2713 " else "! ") + c.name, c.text, modifier = Modifier.testTag("researcher_check_${c.name.lowercase()}"), mono = false, valueColor = if (c.ok) colors.textPrimary else colors.warning) }
            if (s.notes.isNotEmpty()) { FotHairline(); Diary(s.notes) }
        }
    }
}

/** The archive wants its terms accepted once. After that the researcher fetches the prices that a question needs. */
@Composable
private fun Terms(control: ResearcherController) {
    val tokens = FotTheme.tokens
    val links = LocalUriHandler.current
    Text("It needs years of prices. When you accept the terms, it downloads them from the public Binance archive by itself, only for its questions. $ARCHIVE_LICENCE", style = tokens.type.caption, color = tokens.colors.textSecondary)
    QuantActionRow {
        FotButton("Accept the dataset terms", onClick = { control.acceptTerms(true) }, size = FotButtonSize.SMALL, testTag = "researcher_terms")
        FotButton("Read the terms", onClick = { runCatching { links.openUri(BinanceArchive.TERMS_URL) } }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "researcher_terms_link")
    }
}

@Composable
private fun SchoolOptions(view: ResearcherView, control: ResearcherController) {
    val selected = view.state.school
    val tokens = FotTheme.tokens
    val schools = SchoolLibrary.schools
    val options = listOf("Standard questions", SchoolLibrary.ALL) + schools.keys
    FotDropdown("School studies", selected.ifEmpty { options.first() }, options,
        onSelect = { control.setSchool(if (it == 0) "" else options[it]) }, testTag = "researcher_schools")
    if (selected.isEmpty()) return
    val status = when {
        view.schoolQuestions == 0 -> "No eligible school questions right now. Studies need local data and skip previously tested rules."
        selected == SchoolLibrary.ALL -> "${view.schoolQuestions} school questions available. They alternate with standard questions."
        else -> "${view.schoolQuestions} available for $selected. Transfers to other markets come first."
    }
    Text("$status Compare long and simulated short entries with and without a filter.",
        style = tokens.type.caption, color = tokens.colors.textSecondary)
    val choices = schools[selected].orEmpty()
    if (selected == SchoolLibrary.ALL) Text("${schools.size} schools · ${SchoolLibrary.studies.size} measurements · four variants each",
        style = tokens.type.caption, color = tokens.colors.textSecondary)
    choices.forEach { study ->
        Text(study.measure.replaceFirstChar(Char::uppercase), style = tokens.type.label, color = tokens.colors.textPrimary)
        Text("${study.trigger.text()} · Optional filter: ${study.filter.label}\nUse ${study.factorId} in a strategy search to explore variations.",
            style = tokens.type.caption, color = tokens.colors.textSecondary)
    }
}

@Composable
private fun Questions(view: ResearcherView) {
    val tokens = FotTheme.tokens
    val first = view.next.firstOrNull()
    Text("Next question", style = tokens.type.label, color = tokens.colors.textSecondary)
    if (first == null) return Text("None can be asked now. It needs prices, or every question is answered with the prices so far.", style = tokens.type.caption, color = tokens.colors.textMuted)
    Text(first.text, Modifier.testTag("researcher_next"), style = tokens.type.body, color = tokens.colors.textPrimary)
    Text("Why: ${first.why}", Modifier.testTag("researcher_why"), style = tokens.type.caption, color = tokens.colors.textSecondary)
    if (first.group in SchoolLibrary.byGroup) {
        first.rules.forEach { rule -> Text(rule.name, style = tokens.type.caption, color = tokens.colors.textSecondary) }
    }
    var all by remember { mutableStateOf(false) }
    val rest = view.next.drop(1)
    if (rest.isNotEmpty()) FotButton(if (all) "Hide the list" else "Show what comes after it", onClick = { all = !all }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "researcher_more")
    if (all) {
        rest.forEachIndexed { i, q ->
            Column(Modifier.fillMaxWidth().testTag("researcher_question_${i + 2}")) {
                Text("${i + 2}. ${q.text}", style = tokens.type.body, color = tokens.colors.textPrimary)
                Text(q.why, style = tokens.type.caption, color = tokens.colors.textMuted)
            }
        }
        Text("${view.open} questions are open. Every answer can change their order.", style = tokens.type.caption, color = tokens.colors.textMuted)
    }
}

/** Where its rules did better than chance. That alone earns nothing: a rule must pass all other tests too. */
@Composable
private fun Results(view: ResearcherView) {
    val tokens = FotTheme.tokens
    Text("What it found so far", style = tokens.type.label, color = tokens.colors.textSecondary)
    view.results.sortedWith(compareByDescending<Pair<String, com.fot.core.p23.qx.researcher.Tally>> { it.second.timed }.thenByDescending { it.second.tested }).take(MAX_RESULTS).forEach { (group, t) ->
        FotKeyValueRow(QuestionBook.name(group).replaceFirstChar(Char::uppercase), if (t.tested == 0) "No answer" else "${t.timed} of ${t.tested} rules better than chance", mono = false)
    }
    Text("Better than chance is only the first test. A rule that passes all of them gets a place on the paper desk.", style = tokens.type.caption, color = tokens.colors.textMuted)
}

@Composable
private fun Diary(notes: List<ResearcherNote>) {
    val tokens = FotTheme.tokens
    var all by remember { mutableStateOf(false) }
    Text("Diary", style = tokens.type.label, color = tokens.colors.textSecondary)
    Column(Modifier.fillMaxWidth().testTag("researcher_diary"), verticalArrangement = Arrangement.spacedBy(tokens.space.space1)) {
        notes.takeLast(if (all) LONG_DIARY else SHORT_DIARY).reversed().forEach { n ->
            Text("${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(n.atMs))}  ${n.text}", style = tokens.type.caption, color = tokens.colors.textPrimary)
        }
    }
    if (notes.size > SHORT_DIARY) FotButton(if (all) "Show less" else "Show more", onClick = { all = !all }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "researcher_diary_more")
}

private const val MAX_RESULTS = 6
private const val SHORT_DIARY = 5
private const val LONG_DIARY = 60
