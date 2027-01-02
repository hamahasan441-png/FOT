package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.fot.core.designsystem.components.FotConfirmDialog
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotMeter
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.components.color
import com.fot.core.designsystem.fx.fotArrive
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.qx.QxDirectIdea
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.HoldoutOutcome
import com.fot.core.p23.qx.mission.MissionCandidate
import com.fot.core.p23.qx.mission.MissionReport
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStep
import com.fot.core.p23.qx.mission.ResearchMission
import java.util.Locale

/** One AI proposal over the direct connection. [cap] is the limit that the owner accepted for the mission. */
typealias MissionModel = (idea: QxDirectIdea, cap: String) -> QxDiscoveryResult

/**
 * One sentence starts the whole research. The work goes on when the owner leaves this screen, and a
 * mission that the system stopped can be continued. Research only: nothing is traded or approved.
 */
@Composable
internal fun MissionPanel(controller: AutonomousController, onOpenChart: () -> Unit, onOpenLab: () -> Unit = {}) {
    val space = FotTheme.tokens.space
    val context = LocalContext.current.applicationContext
    val ask = remember(context) { directConnection(context, controller).mission }
    LaunchedEffect(Unit) { controller.loadMissions() }
    FotPanelSection(title = "Research mission", style = FotPanelStyle.CARD, testTag = "mission_panel",
        subtitle = "Choose the bars or write what to find out. FOT studies them, tests rules and keeps the last part of the data for one final test.") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(space.space3)) {
            val shown = controller.mission
            if (shown == null) NewMission(controller, ask) { if (controller.mission?.id == controller.newestMission?.id) onOpenLab() } else MissionView(controller, shown, ask, onOpenChart, onOpenLab)
            val (proposed, others) = controller.missions.filter { it.id != shown?.id }.partition { it.waitsForOwner }
            if (proposed.isNotEmpty()) Text("Proposed, not started", style = FotTheme.tokens.type.label, color = FotTheme.tokens.colors.textSecondary)
            proposed.forEach { m -> FotButton(m.goal.text.take(80), onClick = { controller.showMission(m.id) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "mission_open_${m.id}") }
            if (controller.missions.any { it.state == MissionState.COMPLETE }) {
                var library by rememberSaveable(shown?.id) { mutableStateOf(false) }
                FotButton(if (library) "Hide library" else "Strategy library", { library = !library },
                    variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "mission_library")
                if (library) LabLibrary(controller, shown)
            }
            if (others.isNotEmpty()) EarlierMissions(others, controller)
        }
    }
}

private const val MAX_LISTED = 8

@Composable
private fun EarlierMissions(others: List<ResearchMission>, controller: AutonomousController) {
    val t = FotTheme.tokens
    val confirmed = others.filter { it.confirmedRule != null }
    var onlyConfirmed by rememberSaveable { mutableStateOf(false) }
    val filtered = onlyConfirmed && confirmed.isNotEmpty()
    val list = if (filtered) confirmed else others
    var count by rememberSaveable(filtered) { mutableStateOf(MAX_LISTED) }
    Text("Earlier missions", style = t.type.label, color = t.colors.textSecondary)
    if (confirmed.isNotEmpty()) {
        FotFilterChip("Confirmed on holdout (${confirmed.size})", filtered, { onlyConfirmed = !filtered }, testTag = "mission_confirmed_filter")
    }
    list.take(count).forEach { m ->
        val rule = m.confirmedRule
        val label = if (rule == null) "${m.badge(false).first}: ${m.goal.text.take(60)}" else
            "${m.holdout!!.instrument} ${m.data?.timeframe?.label.orEmpty()} · Confirmed rule ${rule.number}"
        FotButton(label, onClick = { controller.showMission(m.id) }, enabled = !controller.missionRunning,
            variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "mission_open_${m.id}")
        if (rule != null) {
            val result = m.holdout!!
            val returnText = result.netReturnPct?.let { " · ${percent(it)} after costs" }.orEmpty()
            Text("${MissionSource.day(result.fromMs)} – ${MissionSource.day(result.toMs)}$returnText", style = t.type.caption, color = t.colors.textSecondary)
        }
    }
    if (count < list.size) FotButton("Show more (${list.size - count} left)", onClick = { count += MAX_LISTED },
        variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "mission_more")
}

@Composable
private fun MissionView(controller: AutonomousController, m: ResearchMission, ask: MissionModel, onOpenChart: () -> Unit, onOpenLab: () -> Unit) {
    val colors = FotTheme.tokens.colors
    val type = FotTheme.tokens.type
    val running = controller.missionRunning
    Text(m.goal.text, style = type.body, color = colors.textPrimary)
    val (label, tone) = m.badge(running)
    FotBadge(label, tone, Modifier.testTag("mission_state"))
    m.budget.timing?.let { Text("Walk-forward · ${it.description}", style = type.caption, color = colors.textSecondary) }
    if (m.waitsForOwner) Proposal(m)
    if (m.levelRequest != null) {
        Text(com.fot.core.p23.qx.mission.levels.LevelReport.snapshot(m), style = type.caption,
            color = colors.textSecondary, modifier = Modifier.testTag("mission_level_summary"))
        m.levelRun?.validation?.let { v ->
            v.failures.take(3).forEach { FotNotice(it, tone = colors.warning) }
            FotKeyValueRow("Forecasts / touched", "${v.forecast.count} / ${v.forecast.touched}")
            FotKeyValueRow("Trades / positive windows", "${v.selected.metrics.trades} / ${v.positiveWindows}")
        }
    }
    FotMeter(m.log.size / MissionStep.entries.size.toFloat())
    if (!m.state.finished) m.nextStep?.let { step ->
        val tested = m.candidates.count { it.state == CandidateState.TESTED || it.state == CandidateState.NOT_VALID }
        FotKeyValueRow(if (running) "Now" else "Next", step.label + if (m.levelRequest == null && (step == MissionStep.TEST || step == MissionStep.REFINE)) " ($tested of at most ${m.budget.maxCandidates})" else "", mono = false)
    }
    QuantActionRow {
        FotButton("Open the Lab", onClick = onOpenLab, size = FotButtonSize.SMALL, testTag = "mission_lab")
        if (!running) FotButton("New mission", onClick = { controller.showMission(null) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "mission_new")
    }
    MissionActions(controller, m, ask, "mission")
    if (m.state == MissionState.COMPLETE) FotNotice(MissionReport.conclusion(m), tone = if (m.holdout?.outcome == HoldoutOutcome.CONFIRMED) FotTone.BULL.color() else colors.info, testTag = "mission_conclusion")
    m.data?.takeIf { it.developmentBars > 0 }?.let { d ->
        FotKeyValueRow("Data", "${d.instrument} ${d.timeframe.label}", mono = false)
        FotKeyValueRow("Development / reserved", "${d.developmentBars} / ${d.holdoutBars} bars")
    }
    m.holdout?.takeIf { it.outcome != HoldoutOutcome.OPENED && m.levelRequest == null }?.let { h ->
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
    if (m.log.isNotEmpty()) SaveMission(controller, m, "mission")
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

/** What somebody else wrote down, so that the owner knows it before the start. */
@Composable
internal fun Proposal(m: ResearchMission) {
    fun day(ms: Long?) = ms?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString() } ?: "all"
    FotNotice("${m.proposedBy} wrote this mission down. Nothing has run, and nothing runs before you start it.", tone = FotTheme.tokens.colors.info, testTag = "mission_proposal")
    FotKeyValueRow("Market", "${m.goal.market.orEmpty()} ${m.goal.timeframe?.label.orEmpty()}", mono = false)
    FotKeyValueRow("Days", "${day(m.goal.fromMs)} to ${day(m.goal.toMs)}")
    FotKeyValueRow("Limits", "${m.budget.maxCandidates} rules, ${m.budget.maxMinutes} minutes, ${m.budget.searchTrials} strategies in the search", mono = false)
}

/** What a mission needs from the owner, and how to stop it and let it go on. Each saved step stays, so a stop loses no result. */
@Composable
internal fun MissionActions(controller: AutonomousController, m: ResearchMission, ask: MissionModel, tag: String) {
    val colors = FotTheme.tokens.colors
    val running = controller.missionRunning
    var asked by remember(m.id) { mutableStateOf(false) }
    if (m.message.isNotEmpty()) FotNotice(m.message, tone = if (m.state == MissionState.PAUSED || m.state == MissionState.WAITS) colors.info else colors.warning, testTag = "${tag}_message")
    if (m.state == MissionState.NEEDS_DATA) AutoHistoryStatus(controller, "${tag}_history")
    if (m.queued) {
        val time = m.notBeforeMs?.let { "Scheduled for ${replayUtc(it)} or later." }
        val held = if (controller.power.rules.queueHeld) " The queue is paused." else ""
        FotNotice((time ?: "It has a place in the queue and starts when its turn comes.") + held, tone = colors.info, testTag = "${tag}_queued")
    }
    if (m.state == MissionState.RUNNING && !running) FotNotice("The app was closed during this mission. Continue goes on where it was.", tone = colors.info)
    if (!running && m.state.finished) return
    QuantActionRow {
        if (running) FotButton("Pause", onClick = controller::pauseMission, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "${tag}_pause")
        else {
            if (m.state == MissionState.WAITS) FotButton("Do not go on by itself", onClick = controller::pauseMission, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "${tag}_pause")
            else FotButton(if (m.queued) "Start now" else if (m.waitsForOwner) "Start" else "Continue", onClick = { controller.continueMission(m.id, ask) }, size = FotButtonSize.SMALL, testTag = "${tag}_continue")
            if (m.asksForShorter) FotButton("Go on with the shorter history", onClick = { controller.continueMission(m.id, ask, acceptShorter = true) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "${tag}_shorter")
            if (m.state == MissionState.NEEDS_ANSWER || m.state == MissionState.NEEDS_DATA) (controller.selectedDataset as? DatasetSource.Catalog)?.let { d ->
                FotButton("Use the selected dataset", onClick = { controller.continueMission(m.id, ask, datasetId = d.datasetId) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "${tag}_use_selected")
            }
            FotButton("Cancel for good", onClick = { asked = true }, variant = FotButtonVariant.DESTRUCTIVE, size = FotButtonSize.SMALL, testTag = "${tag}_cancel")
        }
    }
    if (asked) FotConfirmDialog("Cancel this mission?", "It cannot go on afterwards. Its results, its rejected rules and what it learned stay.", "Cancel the mission", onConfirm = { asked = false; controller.cancelMission(m.id) }, onDismiss = { asked = false }, destructive = true, testTag = "${tag}_cancel_dialog")
}

/** What the studies found in the development data, and where on the chart it is. */
@Composable
internal fun Findings(controller: AutonomousController, m: ResearchMission, onOpenChart: () -> Unit) {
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
        c.sight.takeIf { it.isNotEmpty() }?.let { Text(it, Modifier.testTag("mission_rule_sight"), style = type.caption, color = if (c.couldNotTell) colors.warning else colors.textMuted) }
        c.notes.forEach { Text(it, Modifier.testTag("mission_rule_note"), style = type.caption, color = colors.textMuted) }
        c.planId?.takeIf { c.state == CandidateState.TESTED }?.let { RunReplaySection(controller, it, onOpenChart); CandidateStep(controller, it) }
    }
}
