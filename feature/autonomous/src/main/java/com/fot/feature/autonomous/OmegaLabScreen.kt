package com.fot.feature.autonomous

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.width
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotIconButton
import com.fot.core.designsystem.components.FotTabs
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.fx.fotBar
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.theme.FotWidthClass
import com.fot.core.p23.omega.dna.SavedSearch
import com.fot.core.p23.qx.mission.MissionEnding
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStep
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.feature.workspace.terminal.LocalSpeakToMasterAi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal enum class LabSection(val label: String) {
    NOW("Now"), QUEUE("Queue"), CLAIMS("Hypotheses"), STRATEGIES("Strategies"), WINDOWS("Windows"), COMPARE("Compare"), REJECTED("Rejected"), EVIDENCE("Evidence"), RESOURCES("Resources"), LEARNING("Learning"), LIBRARY("Library"),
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
    LaunchedEffect(Unit) { controller.loadMissions() }
    val m = controller.mission
    Column(Modifier.fillMaxSize().testTag("omega_lab")) {
        if (m == null) {
            LabBar(null, false, onClose, onOpenMasterAi)
            FotEmptyState("No mission is open", "Start one in Research. This page then shows its chart, its rules and its results while it works.", Modifier.testTag("lab_empty"))
            FotButton("Set up a mission", onClick = onClose, modifier = Modifier.padding(t.space.space4), testTag = "lab_new")
            return@Column
        }
        var replay by rememberSaveable(m.id) { mutableStateOf<String?>(null) }
        var section by rememberSaveable(m.id) { mutableStateOf(LabSection.NOW) }
        var open by rememberSaveable(m.id) { mutableStateOf(true) }
        var wideChart by rememberSaveable { mutableStateOf(WIDE_CHART) }
        var tallChart by rememberSaveable { mutableStateOf(1f - TALL_PANEL) }
        val plan = replay
        if (plan != null && m.state == MissionState.COMPLETE && !controller.missionRunning) {
            androidx.compose.runtime.key(m.id, plan) {
                val index = plan.removePrefix("level/").toIntOrNull()?.takeIf { plan.startsWith("level/") && m.levelRun != null }
                if (index != null) LabLevelReplay(controller, m, index) { replay = null }
                else LabReplay(controller, m, plan) { replay = null }
            }
            return@Column
        }
        LabBar(m, controller.missionRunning, onClose, onOpenMasterAi)
        LabPhases(m)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = FotWidthClass.forWidth(maxWidth) != FotWidthClass.COMPACT && maxWidth > maxHeight
            val grip = with(androidx.compose.ui.platform.LocalDensity.current) { t.space.space5.roundToPx() }
            if (wide) {
                val span = (constraints.maxWidth - grip).coerceAtLeast(1)
                Row(Modifier.fillMaxSize()) {
                    LabChart(controller, m, Modifier.weight(wideChart).fillMaxHeight().testTag("lab_chart"))
                    ChartDivider(true, span, wideChart, 0.35f..0.67f) { wideChart = it }
                    LabPanel(controller, m, { replay = it }, section, { section = it }, true, null,
                        Modifier.weight(1f - wideChart).fillMaxHeight())
                }
            } else {
                val span = (constraints.maxHeight - grip).coerceAtLeast(1)
                Column(Modifier.fillMaxSize()) {
                    LabChart(controller, m, Modifier.weight(tallChart).fillMaxWidth().testTag("lab_chart"))
                    if (open) ChartDivider(false, span, tallChart, 0.25f..0.65f) { tallChart = it }
                    LabPanel(controller, m, { replay = it }, section, { section = it; open = true }, open, { open = !open },
                        if (open) Modifier.fillMaxWidth().weight(1f - tallChart) else Modifier.fillMaxWidth())
                }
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
private fun LabBar(m: ResearchMission?, running: Boolean, onClose: () -> Unit, onOpenMasterAi: (() -> Unit)?) {
    val t = FotTheme.tokens
    Row(Modifier.fillMaxWidth().fotBar(lineAtBottom = true).padding(end = t.space.space3), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
        FotIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Leave the Lab. The research goes on.", onClose, testTag = "lab_close")
        Column(Modifier.weight(1f)) {
            FotText("OMEGA Lab", style = t.type.label, color = t.colors.textSecondary, maxLines = 1)
            if (m != null) FotText(m.goal.text, style = t.type.body, maxLines = 1, modifier = Modifier.testTag("lab_title"))
        }
        m?.badge(running)?.let { (text, tone) -> FotBadge(text, tone, Modifier.testTag("lab_state")) }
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
        FotTabs(LabSection.entries.map { it.label }, section.ordinal, { choose(LabSection.entries[it]) }, testTagPrefix = "lab_tab")
        val scroll = rememberScrollState()
        LaunchedEffect(section, m.id) { scroll.scrollTo(0) }
        Column(
            Modifier.weight(1f).fillMaxWidth().pointerInput(m.id, section) {
                var distance = 0f
                detectHorizontalDragGestures(
                    onDragStart = { distance = 0f },
                    onDragEnd = {
                        if (kotlin.math.abs(distance) >= 56f * density) {
                            val next = section.ordinal + if (distance < 0f) 1 else -1
                            LabSection.entries.getOrNull(next)?.let(choose)
                        }
                    },
                    onHorizontalDrag = { _, dx -> distance += dx },
                )
            }.verticalScroll(scroll).padding(horizontal = t.space.space3, vertical = t.space.space2).testTag("lab_section_${section.name.lowercase()}"),
            verticalArrangement = Arrangement.spacedBy(t.space.space3),
        ) {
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
            }
        }
    }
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
