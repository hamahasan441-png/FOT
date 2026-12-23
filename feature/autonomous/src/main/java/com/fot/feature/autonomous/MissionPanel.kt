package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.designsystem.chart.FotShapePicture
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotMeter
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.components.color
import com.fot.core.designsystem.fx.fotArrive
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.qx.QxDirectIdea
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.HoldoutOutcome
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.MissionCandidate
import com.fot.core.p23.qx.mission.MissionReport
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStep
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.qx.mission.ResearchMission
import java.math.BigDecimal
import java.util.Locale

/** One AI proposal over the direct connection. [cap] is the limit that the owner accepted for the mission. */
typealias MissionModel = (idea: QxDirectIdea, cap: String) -> QxDiscoveryResult

/**
 * One sentence starts the whole research. The work goes on when the owner leaves this screen, and a
 * mission that the system stopped can be continued. Research only: nothing is traded or approved.
 */
@Composable
internal fun MissionPanel(controller: AutonomousController, onOpenChart: () -> Unit) {
    val space = FotTheme.tokens.space
    val context = LocalContext.current.applicationContext
    val ask = remember(context) { directConnection(context).mission }
    LaunchedEffect(Unit) { controller.loadMissions() }
    FotPanelSection(title = "Research mission", style = FotPanelStyle.CARD, testTag = "mission_panel",
        subtitle = "Write what to find out. FOT looks for the data, studies it, tests rules and keeps the last part of the data for one final test.") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(space.space3)) {
            val shown = controller.mission
            if (shown == null) NewMission(controller, ask) else MissionView(controller, shown, ask, onOpenChart)
            val others = controller.missions.filter { it.id != shown?.id }
            if (others.isNotEmpty()) Text("Earlier missions", style = FotTheme.tokens.type.label, color = FotTheme.tokens.colors.textSecondary)
            others.take(MAX_LISTED).forEach { m ->
                FotButton("${m.state.label}: ${m.goal.text.take(60)}", onClick = { controller.showMission(m.id) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "mission_open_${m.id}")
            }
        }
    }
}

private const val MAX_LISTED = 8

@Composable
private fun NewMission(controller: AutonomousController, ask: MissionModel) {
    val colors = FotTheme.tokens.colors
    val context = LocalContext.current.applicationContext
    var text by remember { mutableStateOf("") }
    var rules by remember { mutableIntStateOf(6) }
    var minutes by remember { mutableIntStateOf(60) }
    var proposals by remember { mutableIntStateOf(0) }
    var model by remember { mutableStateOf(controller.chat.settings.model) }
    var usd by remember { mutableStateOf("") }
    var consent by remember { mutableStateOf(false) }
    var chosenData by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val selected = controller.selectedDataset as? DatasetSource.Catalog
    FotTextField(text, { text = it.take(ResearchGoal.MAX_TEXT); problem = null }, "What should FOT find out?", singleLine = false,
        placeholder = "Research one year of Gold M5 data, discover why support levels break or reverse, and develop a robust strategy.", testTag = "mission_text")
    Choice("Rules to test at most", listOf(1, 3, 6, 12), rules, "mission_rules") { rules = it }
    Choice("Minutes at most", listOf(15, 60, 240), minutes, "mission_minutes") { minutes = it }
    Choice("AI proposals", listOf(0, 1, 2, 3), proposals, "mission_ai") { proposals = it; consent = false }
    if (selected != null) QuantActionRow {
        FotFilterChip("Use the dataset that is selected for research", chosenData, { chosenData = !chosenData }, testTag = "mission_dataset")
    }
    if (proposals > 0) {
        FotTextField(model, { model = it.take(200); consent = false }, "Exact OpenRouter model", testTag = "mission_model")
        FotTextField(usd, { usd = it.take(12); consent = false }, "At most, in USD, for all proposals", testTag = "mission_usd")
        FotNotice("FOT sends up to $proposals prompts to OpenRouter and the provider of the model, with the key from Settings. A prompt holds your instruction, results of the studies and matching knowledge. It holds no prices.", tone = colors.warning)
        QuantActionRow { FotFilterChip("I agree to these requests and their cost", consent, { consent = !consent }, testTag = "mission_consent") }
    }
    FotButton("Start the mission", onClick = {
        // The ledger counts every reservation of this phone, so the limit of a mission starts at the present total.
        val spent = if (proposals > 0) qxBudgetLedger(context).total() else BigDecimal.ZERO
        val limit = usd.trim().toBigDecimalOrNull()
        problem = when {
            proposals > 0 && !consent -> "Agree to the AI requests or set them to 0."
            proposals > 0 && (limit == null || limit.signum() <= 0) -> "Enter the highest cost in USD, for example 0.50."
            spent == null -> "The record of AI costs cannot be read, so no request can be sent. Set the AI proposals to 0."
            else -> controller.createMission(text, MissionBudget(rules, minutes, proposals, if (proposals > 0) (spent + limit!!).toPlainString() else ""), model,
                if (chosenData) selected?.datasetId.orEmpty() else "", ask)
        }
    }, enabled = text.isNotBlank() && !controller.missionRunning, size = FotButtonSize.SMALL, testTag = "mission_start")
    problem?.let { FotNotice(it, tone = colors.warning, testTag = "mission_problem") }
}

@Composable
private fun Choice(label: String, options: List<Int>, chosen: Int, tag: String, choose: (Int) -> Unit) {
    Text(label, style = FotTheme.tokens.type.label, color = FotTheme.tokens.colors.textSecondary)
    QuantActionRow { options.forEach { n -> FotFilterChip(n.toString(), n == chosen, { choose(n) }, testTag = "${tag}_$n") } }
}

@Composable
private fun MissionView(controller: AutonomousController, m: ResearchMission, ask: MissionModel, onOpenChart: () -> Unit) {
    val colors = FotTheme.tokens.colors
    val type = FotTheme.tokens.type
    val running = controller.missionRunning
    // A mission that was running when the system stopped the app.
    val interrupted = m.state == MissionState.RUNNING && !running
    Text(m.goal.text, style = type.body, color = colors.textPrimary)
    val tone = when (m.state) { MissionState.COMPLETE -> FotTone.BULL; MissionState.FAILED -> FotTone.DANGER; MissionState.NEEDS_DATA, MissionState.NEEDS_ANSWER -> FotTone.WARNING; else -> FotTone.INFO }
    FotBadge(if (interrupted) "Interrupted" else m.state.label, tone, Modifier.testTag("mission_state"))
    if (m.message.isNotEmpty()) FotNotice(m.message, tone = if (m.state == MissionState.PAUSED || m.state == MissionState.WAITS) colors.info else colors.warning, testTag = "mission_message")
    if (interrupted) FotNotice("The app was closed during this mission. Continue goes on where it was.", tone = colors.info)
    FotMeter(m.log.size / MissionStep.entries.size.toFloat())
    if (!m.state.finished) m.nextStep?.let { step ->
        val tested = m.candidates.count { it.state == CandidateState.TESTED || it.state == CandidateState.NOT_VALID }
        FotKeyValueRow(if (running) "Now" else "Next", step.label + if (step == MissionStep.TEST || step == MissionStep.REFINE) " ($tested of at most ${m.budget.maxCandidates})" else "", mono = false)
    }
    QuantActionRow {
        if (running) FotButton("Pause", onClick = controller::pauseMission, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "mission_pause")
        else if (!m.state.finished) {
            if (m.state == MissionState.WAITS) FotButton("Do not go on by itself", onClick = controller::pauseMission, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "mission_pause")
            else FotButton("Continue", onClick = { controller.continueMission(m.id, ask) }, size = FotButtonSize.SMALL, testTag = "mission_continue")
            if (m.state == MissionState.NEEDS_ANSWER || m.state == MissionState.NEEDS_DATA) {
                if (m.message.contains(" of ${m.goal.days} days")) FotButton("Go on with the shorter history", onClick = { controller.continueMission(m.id, ask, acceptShorter = true) },
                    variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "mission_shorter")
                (controller.selectedDataset as? DatasetSource.Catalog)?.let { d ->
                    FotButton("Use the selected dataset", onClick = { controller.continueMission(m.id, ask, datasetId = d.datasetId) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "mission_use_selected")
                }
            }
            FotButton("Cancel for good", onClick = { controller.cancelMission(m.id) }, variant = FotButtonVariant.DESTRUCTIVE, size = FotButtonSize.SMALL, testTag = "mission_cancel")
        }
        if (!running) FotButton("New mission", onClick = { controller.showMission(null) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "mission_new")
    }
    if (m.state == MissionState.COMPLETE) FotNotice(MissionReport.conclusion(m), tone = if (m.holdout?.outcome == HoldoutOutcome.CONFIRMED) FotTone.BULL.color() else colors.info, testTag = "mission_conclusion")
    m.data?.takeIf { it.developmentBars > 0 }?.let { d ->
        FotKeyValueRow("Data", "${d.instrument} ${d.timeframe.label}", mono = false)
        FotKeyValueRow("Development / untouched", "${d.developmentBars} / ${d.holdoutBars} bars")
    }
    m.holdout?.takeIf { it.outcome != HoldoutOutcome.OPENED }?.let { h ->
        Text("Rule ${h.candidate} on untouched bars", style = type.label, color = colors.textSecondary)
        ReturnBars(listOf("Rule" to h.netReturnPct, "Simple trend rule" to h.baselineReturnPct, "Holding" to h.holdReturnPct))
    }
    m.candidates.forEach { Rule(controller, it, onOpenChart) }
    Findings(controller, m, onOpenChart)
    var steps by remember(m.id) { mutableStateOf(false) }
    var report by remember(m.id) { mutableStateOf(false) }
    QuantActionRow {
        FotFilterChip("Steps (${m.log.size})", steps, { steps = !steps }, testTag = "mission_steps")
        if (m.report.isNotEmpty()) FotFilterChip("Report", report, { report = !report }, testTag = "mission_report")
    }
    if (steps) m.log.forEach { e ->
        Text(e.step.label, style = type.label, color = colors.textSecondary, modifier = Modifier.testTag("mission_step_${e.step.name.lowercase()}"))
        Text(e.summary, style = type.body, color = colors.textPrimary)
        e.facts.forEach { Text("· $it", style = type.caption, color = colors.textMuted) }
    }
    if (report) {
        FotKeyValueRow("Report hash", m.reportHash.take(16))
        SelectionContainer { Text(m.report, style = type.caption, color = colors.textSecondary, modifier = Modifier.testTag("mission_report_text")) }
    }
}

/** What the studies found in the development data, and where on the chart it is. */
@Composable
private fun Findings(controller: AutonomousController, m: ResearchMission, onOpenChart: () -> Unit) {
    if (m.evidence.isEmpty()) return
    val colors = FotTheme.tokens.colors
    val type = FotTheme.tokens.type
    val busy = controller.missionRunning && controller.mission?.id == m.id
    Text("Evidence", style = type.label, color = colors.textSecondary)
    EvidenceButtons(controller, m, "mission", onOpenChart)
    m.evidence.forEachIndexed { i, e ->
        Column(Modifier.fillMaxWidth().testTag("mission_evidence_$i").fotArrive(i), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space1)) {
            Text(e.title, style = type.body, color = colors.textPrimary)
            FotShapePicture(e.shape, "Form of ${e.title}", Modifier.fillMaxWidth())
            Text(e.text, style = type.caption, color = colors.textMuted)
            if (e.formula.isNotEmpty()) Text(if (e.indicator.isEmpty()) e.formula else "${e.formula}, kept as ${e.indicator}", style = type.caption, color = colors.textSecondary)
            QuantActionRow { FotButton("Show it on the chart", onClick = { controller.showEvidence(m.id, i); onOpenChart() }, enabled = !busy, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "mission_evidence_show_$i") }
        }
    }
}

/** Puts the evidence of a mission on the chart, and brings back what the owner saw before. */
@Composable
internal fun EvidenceButtons(controller: AutonomousController, m: ResearchMission, tag: String, onOpenChart: () -> Unit) {
    val busy = controller.missionRunning && controller.mission?.id == m.id
    if (m.evidence.isNotEmpty()) QuantActionRow {
        FotButton("Show the evidence on the chart", onClick = { controller.showEvidence(m.id); onOpenChart() }, enabled = !busy, size = FotButtonSize.SMALL, testTag = "${tag}_evidence_all")
        if (m.viewBefore.isNotEmpty()) FotButton("Bring back my chart", onClick = { controller.hideEvidence(m.id) }, enabled = !busy, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "${tag}_chart_back")
    }
}

@Composable
private fun Rule(controller: AutonomousController, c: MissionCandidate, onOpenChart: () -> Unit) {
    val colors = FotTheme.tokens.colors
    val type = FotTheme.tokens.type
    Column(Modifier.fillMaxWidth().testTag("mission_rule_${c.number}"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space1)) {
        val (label, tone) = when {
            c.verdict == "ACCEPTED" -> "Passed" to FotTone.BULL
            c.verdict == "REJECTED" -> "Rejected" to FotTone.DANGER
            c.verdict == "INCONCLUSIVE" -> "Undecided" to FotTone.WARNING
            c.state == CandidateState.WAITING -> "Waiting" to FotTone.NEUTRAL
            c.state == CandidateState.NOT_TESTED -> "Not tested" to FotTone.NEUTRAL
            else -> "Not valid" to FotTone.WARNING
        }
        FotBadge("${c.number} · $label", tone)
        Text("${c.origin}: ${c.draft.recipe.summary()}", style = type.body, color = colors.textPrimary)
        if (c.checks.isNotEmpty()) {
            val passed = c.checks.count { it.outcome == "PASS" || it.outcome == "RESEARCH_SUPPORTED" }
            FotKeyValueRow("Checks passed", "$passed of ${c.checks.size} · ${c.trades} trades")
            FotMeter(passed / c.checks.size.toFloat(), tone = tone)
        }
        (if (c.why.isEmpty()) listOf(c.note).filter { it.isNotEmpty() } else c.why.take(3)).forEach { Text(it, style = type.caption, color = colors.textMuted) }
        c.planId?.takeIf { c.state == CandidateState.TESTED }?.let { RunReplaySection(controller, it, onOpenChart); CandidateStep(controller, it) }
    }
}
