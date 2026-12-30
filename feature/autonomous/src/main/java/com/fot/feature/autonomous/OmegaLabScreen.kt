package com.fot.feature.autonomous

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Mic
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotIconButton
import com.fot.core.designsystem.components.FotTabs
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.fx.fotBar
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.theme.FotWidthClass
import com.fot.core.p23.omega.dna.SavedSearch
import com.fot.core.p23.qx.campaign.Campaign
import com.fot.core.p23.qx.mission.MissionEnding
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStep
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.qx.mission.ofCampaign
import com.fot.feature.workspace.terminal.LocalSpeakToMasterAi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The five parts of the Lab. A mission and a campaign have the same ones. */
internal enum class LabPart(val label: String) { NOW("Now"), HYPOTHESES("Hypotheses"), RESULTS("Results"), ENGINES("Engines"), LOG("Log") }

/** What a part shows. A part with several sections has a row of chips. */
internal enum class LabSection(val label: String, val part: LabPart) {
    NOW("Now", LabPart.NOW),
    CLAIMS("Claims", LabPart.HYPOTHESES), QUEUE("Queue", LabPart.HYPOTHESES),
    STRATEGIES("Strategies", LabPart.RESULTS), WINDOWS("Windows", LabPart.RESULTS), COMPARE("Compare", LabPart.RESULTS), REJECTED("Rejected", LabPart.RESULTS), LIBRARY("Library", LabPart.RESULTS),
    ENGINES("Engines", LabPart.ENGINES),
    EVIDENCE("Evidence", LabPart.LOG), LEARNING("Learning", LabPart.LOG), RESOURCES("Resources", LabPart.LOG);

    companion object { fun of(part: LabPart): List<LabSection> = entries.filter { it.part == part } }
}

/** The badge of a mission. A mission that ended says how, and one that the system stopped says that too. */
internal fun ResearchMission.badge(running: Boolean): Pair<String, FotTone> = when {
    queued && notBeforeMs != null -> "Scheduled" to FotTone.INFO
    waitsForOwner -> "Proposed" to FotTone.WARNING
    state == MissionState.RUNNING && !running -> "Interrupted" to FotTone.INFO
    ending != null -> ending!!.label to when (ending!!) {
        MissionEnding.COMPLETE -> FotTone.BULL
        MissionEnding.INCONCLUSIVE, MissionEnding.BLOCKED -> FotTone.WARNING
        MissionEnding.FAILED -> FotTone.DANGER
        MissionEnding.CANCELLED -> FotTone.NEUTRAL
    }
    state == MissionState.NEEDS_DATA || state == MissionState.NEEDS_ANSWER -> state.label to FotTone.WARNING
    else -> state.label to FotTone.INFO
}

/**
 * One mission on the whole screen: the chart shows what the engines do at this moment, and the sections under it show what
 * the mission has stored. The screen only reads. Leaving it does not stop the work, and nothing here moves by itself.
 */
@Composable
fun OmegaLabScreen(controller: AutonomousController, onClose: () -> Unit, onOpenMasterAi: (() -> Unit)? = null) {
    val t = FotTheme.tokens
    val campaigns = controller.campaigns
    LaunchedEffect(Unit) { controller.loadMissions() }
    LaunchedEffect(controller.revision) { campaigns.load() }
    val m = controller.mission
    val view = campaigns.view
    val campaign = view?.campaigns?.firstOrNull { it.id == campaigns.open } ?: view?.active.takeIf { m == null }
    Column(Modifier.fillMaxSize().testTag("omega_lab")) {
        if (view != null && campaign != null) {
            CampaignLab(controller, campaign, view, onClose, onOpenMasterAi)
            return@Column
        }
        if (m == null) {
            LabBar("OMEGA Lab", null, null, onClose, onOpenMasterAi)
            FotEmptyState("No mission is open", "Start one in Research. This page then shows its chart, its rules and its results while it works.", Modifier.testTag("lab_empty"))
            FotButton("Set up a mission", onClick = onClose, modifier = Modifier.padding(t.space.space4), testTag = "lab_new")
            return@Column
        }
        var replay by rememberSaveable(m.id) { mutableStateOf<String?>(null) }
        var section by rememberSaveable(m.id) { mutableStateOf(LabSection.NOW) }
        val plan = replay
        if (plan != null && m.state == MissionState.COMPLETE && !controller.missionRunning) {
            androidx.compose.runtime.key(m.id, plan) {
                val index = plan.removePrefix("level/").toIntOrNull()?.takeIf { plan.startsWith("level/") && m.levelRun != null }
                if (index != null) LabLevelReplay(controller, m, index) { replay = null }
                else LabReplay(controller, m, plan) { replay = null }
            }
            return@Column
        }
        LabBar("OMEGA Lab", m.goal.text, m.badge(controller.missionRunning), onClose, onOpenMasterAi)
        LabPhases(m)
        if (m.ofCampaign) view?.campaigns?.firstOrNull { c -> c.hypotheses.any { it.missionId == m.id } }?.let { c ->
            FotButton("Back to ${c.name}", onClick = { campaigns.openCampaign(c.id) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.COMPACT, testTag = "lab_campaign")
        }
        LabFrame(m.id, { LabChart(controller, m, it) }) { open, onFold, unfold, modifier ->
            LabPanel(controller, m, { replay = it }, section, { section = it; unfold() }, open, onFold, modifier)
        }
    }
}

/** One idea that FOT works on by itself. The chart shows the test that runs, and never the part that is closed until the end. */
@Composable
private fun ColumnScope.CampaignLab(controller: AutonomousController, c: Campaign, view: CampaignView, onClose: () -> Unit, onOpenMasterAi: (() -> Unit)?) {
    val t = FotTheme.tokens
    var part by rememberSaveable(c.id) { mutableStateOf(LabPart.NOW) }
    LabBar(CampaignWords.title(c), c.name, c.state.label to CampaignWords.tone(c.state), onClose, onOpenMasterAi)
    val shown = c.testing?.missionId ?: c.hypotheses.lastOrNull { it.missionId.isNotEmpty() }?.missionId
    LaunchedEffect(shown, controller.missions.size, controller.missionRunning) { if (shown != null) controller.showMission(shown) }
    val m = controller.mission?.takeIf { x -> c.hypotheses.any { it.missionId == x.id } }
    LabFrame(c.id, { modifier ->
        if (m != null) LabChart(controller, m, modifier)
        else Column(modifier, verticalArrangement = Arrangement.Center) { FotText("The chart shows the prices of a test as soon as one begins.", Modifier.padding(t.space.space3), t.colors.textSecondary, t.type.body) }
    }) { open, onFold, unfold, modifier ->
        Column(modifier.background(t.colors.surface).testTag("lab_panel")) {
            LabTabs(part, { part = it; unfold() }, open, onFold)
            if (!open) return@Column
            LabContent("${c.id} $part", "campaign_${part.name.lowercase()}", { go -> LabPart.entries.getOrNull(part.ordinal + go)?.let { part = it } }) {
                when (part) {
                    LabPart.NOW -> CampaignNow(controller, c, view)
                    LabPart.HYPOTHESES -> CampaignHypotheses(controller.campaigns, c)
                    LabPart.RESULTS -> CampaignResults(controller, c)
                    LabPart.ENGINES -> EnginesPart(controller, c)
                    LabPart.LOG -> CampaignLog(c)
                }
            }
        }
    }
}

/** The chart with a panel beside or below it. The owner moves the border between them, or folds the panel. */
@Composable
private fun ColumnScope.LabFrame(id: String, chart: @Composable (Modifier) -> Unit, panel: @Composable (open: Boolean, onFold: (() -> Unit)?, unfold: () -> Unit, modifier: Modifier) -> Unit) {
    val t = FotTheme.tokens
    var open by rememberSaveable(id) { mutableStateOf(true) }
    var wideChart by rememberSaveable { mutableStateOf(WIDE_CHART) }
    var tallChart by rememberSaveable { mutableStateOf(1f - TALL_PANEL) }
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val wide = FotWidthClass.forWidth(maxWidth) != FotWidthClass.COMPACT && maxWidth > maxHeight
        val grip = with(androidx.compose.ui.platform.LocalDensity.current) { t.space.space5.roundToPx() }
        if (wide) {
            val span = (constraints.maxWidth - grip).coerceAtLeast(1)
            Row(Modifier.fillMaxSize()) {
                chart(Modifier.weight(wideChart).fillMaxHeight().testTag("lab_chart"))
                ChartDivider(true, span, wideChart, 0.35f..0.67f) { wideChart = it }
                panel(true, null, {}, Modifier.weight(1f - wideChart).fillMaxHeight())
            }
        } else {
            val span = (constraints.maxHeight - grip).coerceAtLeast(1)
            Column(Modifier.fillMaxSize()) {
                chart(Modifier.weight(tallChart).fillMaxWidth().testTag("lab_chart"))
                if (open) ChartDivider(false, span, tallChart, 0.25f..0.65f) { tallChart = it }
                panel(open, { open = !open }, { open = true }, if (open) Modifier.fillMaxWidth().weight(1f - tallChart) else Modifier.fillMaxWidth())
            }
        }
    }
}

/** Expose the chart share as a slider for keyboard and assistive navigation. */
@Composable
private fun ChartDivider(wide: Boolean, span: Int, share: Float, bounds: ClosedFloatingPointRange<Float>, resize: (Float) -> Unit) {
    val t = FotTheme.tokens
    // Accumulate pointer deltas even when several arrive in one frame.
    var current by remember(share) { mutableStateOf(share) }
    val drag = rememberDraggableState { delta ->
        current = (current + delta / span).coerceIn(bounds)
        resize(current)
    }
    val size = if (wide) Modifier.fillMaxHeight().width(t.space.space5) else Modifier.fillMaxWidth().height(t.space.space5)
    Spacer(size.background(t.colors.surface)
        .draggable(drag, if (wide) Orientation.Horizontal else Orientation.Vertical)
        .semantics {
            contentDescription = "Chart size"
            progressBarRangeInfo = ProgressBarRangeInfo(share, bounds)
            setProgress { resize(it.coerceIn(bounds)); true }
        }.testTag("lab_divider").drawBehind {
            val radius = t.space.space1.toPx() / 2
            val half = t.space.touchTarget.toPx() / 2
            val length = if (wide) Offset(0f, half) else Offset(half, 0f)
            drawLine(t.colors.textMuted, center - length, center + length, radius * 2, androidx.compose.ui.graphics.StrokeCap.Round)
        })
}

@Composable
private fun LabBar(over: String, title: String?, badge: Pair<String, FotTone>?, onClose: () -> Unit, onOpenMasterAi: (() -> Unit)?) {
    val t = FotTheme.tokens
    Row(Modifier.fillMaxWidth().fotBar(lineAtBottom = true).padding(end = t.space.space3), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
        FotIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Leave the Lab. The research goes on.", onClose, testTag = "lab_close")
        Column(Modifier.weight(1f)) {
            FotText(over, style = t.type.label, color = t.colors.textSecondary, maxLines = 1, modifier = Modifier.testTag("lab_over"))
            if (title != null) FotText(title, style = t.type.body, maxLines = 1, modifier = Modifier.testTag("lab_title"))
        }
        badge?.let { (text, tone) -> FotBadge(text, tone, Modifier.testTag("lab_state")) }
        if (onOpenMasterAi != null) FotButton("Master AI", onOpenMasterAi, variant = FotButtonVariant.GHOST, size = FotButtonSize.COMPACT, testTag = "lab_master_ai")
        LocalSpeakToMasterAi.current?.let { FotIconButton(Icons.Filled.Mic, "Speak to Master AI", it, testTag = "lab_speak") }
    }
}

/** One bar for each phase, filled by the steps that are done. */
@Composable
private fun LabPhases(m: ResearchMission) {
    val t = FotTheme.tokens
    val phases = LabView.phases(m)
    val next = m.nextStep?.takeIf { !m.state.finished }
    val words = if (next == null) "${m.log.size} of ${MissionStep.entries.size} steps done" else "${next.phase.label}: ${next.label.replaceFirstChar(Char::lowercase)}, step ${next.ordinal + 1} of ${MissionStep.entries.size}"
    Column(Modifier.fillMaxWidth().padding(horizontal = t.space.space3, vertical = t.space.space1).semantics(mergeDescendants = true) { contentDescription = words }.testTag("lab_phases"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
        Spacer(Modifier.fillMaxWidth().height(t.space.space2).drawBehind {
            val gap = t.space.space2.toPx()
            val wide = (size.width - gap * (phases.size - 1)) / phases.size
            val round = CornerRadius(size.height / 2)
            phases.forEachIndexed { i, (_, done) ->
                val left = i * (wide + gap)
                drawRoundRect(t.colors.borderControl, Offset(left, 0f), Size(wide, size.height), round)
                if (done > 0f) drawRoundRect(t.colors.accent, Offset(left, 0f), Size(wide * done, size.height), round)
            }
        })
        FotText(words, style = t.type.caption, color = t.colors.textSecondary, maxLines = 1)
    }
}

/** The controls of the mission, the sections and the one that is open. [onFold] is null where the panel has its own place. */
@Composable
private fun LabPanel(controller: AutonomousController, m: ResearchMission, replay: (String) -> Unit, section: LabSection, choose: (LabSection) -> Unit, open: Boolean, onFold: (() -> Unit)?, modifier: Modifier) {
    val t = FotTheme.tokens
    val context = LocalContext.current.applicationContext
    val ask = remember(context) { directConnection(context, controller).mission }
    val running = controller.missionRunning
    Column(modifier.background(t.colors.surface).testTag("lab_panel")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = t.space.space2), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { MissionActions(controller, m, ask, "lab") }
            if (onFold != null) FotIconButton(if (open) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess, if (open) "Give the chart the whole screen" else "Show the sections", onFold, testTag = "lab_fold")
        }
        if (!open) return@Column
        val levels = m.levelRun
        val searches = if (levels != null) emptyList() else when (section) {
            LabSection.CLAIMS, LabSection.STRATEGIES, LabSection.REJECTED, LabSection.RESOURCES ->
                androidx.compose.runtime.key(m.id) { missionSearches(controller, m, running).value }
            else -> null
        }
        LabTabs(section.part, { choose(LabSection.of(it).first()) }, true, null)
        val beside = LabSection.of(section.part)
        if (beside.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = t.space.space3), horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
            beside.forEach { x -> FotFilterChip(x.label, x == section, { choose(x) }, testTag = "lab_part_${x.name.lowercase()}") }
        }
        LabContent("${m.id} $section", "lab_section_${section.name.lowercase()}", { go -> LabSection.entries.getOrNull(section.ordinal + go)?.let(choose) }) {
            when (section) {
                LabSection.LEARNING -> if (levels != null) LevelFindings(m, levels.validation, false) else LabLearning(m, choose)
                LabSection.LIBRARY -> LabLibrary(controller, m) { choose(LabSection.COMPARE) }
                LabSection.NOW -> LabNow(controller, m, choose)
                LabSection.QUEUE -> LabQueue(controller, m)
                LabSection.CLAIMS -> searches?.let { LabClaims(m, it) } ?: LabReading()
                LabSection.STRATEGIES -> if (levels != null) LevelStrategies(m, levels) else searches?.let { LabStrategies(m, it, LabView.searching(m, controller.research.scene, running)) } ?: LabReading()
                LabSection.WINDOWS -> LabWindows(controller, m, choose)
                LabSection.COMPARE -> if (levels != null) LevelCompare(m, levels, replay.takeIf { m.state == MissionState.COMPLETE && !running })
                    else LabCompare(controller, m, replay)
                LabSection.REJECTED -> if (levels != null) LevelFindings(m, levels.validation, true) else searches?.let { LabRejected(m, it) } ?: LabReading()
                LabSection.EVIDENCE -> LabEvidence(controller, m)
                LabSection.RESOURCES -> searches?.let { LabResources(controller, m, it) } ?: LabReading()
                LabSection.ENGINES -> EnginesPart(controller)
            }
        }
    }
}

/** The five parts, and the button that folds the panel when it lies below the chart. */
@Composable
private fun LabTabs(part: LabPart, choose: (LabPart) -> Unit, open: Boolean, onFold: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        FotTabs(LabPart.entries.map { it.label }, part.ordinal, { choose(LabPart.entries[it]) }, Modifier.weight(1f), testTagPrefix = "lab_tab")
        if (onFold != null) FotIconButton(if (open) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess, if (open) "Give the chart the whole screen" else "Show the parts", onFold, testTag = "lab_fold")
    }
}

/** The part that is open. A swipe to the side goes to the one beside it, and [id] tells one part from another. */
@Composable
private fun ColumnScope.LabContent(id: String, tag: String, turn: (Int) -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val t = FotTheme.tokens
    val scroll = rememberScrollState()
    LaunchedEffect(id) { scroll.scrollTo(0) }
    Column(
        Modifier.weight(1f).fillMaxWidth().pointerInput(id) {
            var distance = 0f
            detectHorizontalDragGestures(
                onDragStart = { distance = 0f },
                onDragEnd = { if (kotlin.math.abs(distance) >= 56f * density) turn(if (distance < 0f) 1 else -1) },
                onHorizontalDrag = { _, dx -> distance += dx },
            )
        }.verticalScroll(scroll).padding(horizontal = t.space.space3, vertical = t.space.space2).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(t.space.space3), content = content,
    )
}

/** The stored tries of the searches, or null before they were read. They are read again while a search runs and once after each step. */
@Composable
private fun missionSearches(controller: AutonomousController, m: ResearchMission, running: Boolean) = produceState<List<SavedSearch>?>(null, m.id, m.log.size, m.searches.size, running) {
    do {
        value = withContext(Dispatchers.IO) { controller.missionSearches(m.id) }
        if (!running || (m.nextStep != MissionStep.SEARCH && m.nextStep != MissionStep.REFINE)) break
        delay(READ_EVERY_MS)
    } while (true)
}

private const val READ_EVERY_MS = 2_000L
/** Part of a wide window that the chart keeps. */
private const val WIDE_CHART = 0.64f
/** Part of a tall window that the open sections take. Folded they take one line. */
private const val TALL_PANEL = 0.44f
