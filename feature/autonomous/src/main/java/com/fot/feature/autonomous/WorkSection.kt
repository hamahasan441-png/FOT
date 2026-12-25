package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotConfirmDialog
import com.fot.core.designsystem.components.FotDisclosure
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotHairline
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.agent.loop.AgentTask
import com.fot.core.p23.omega.director.MasterLayer
import com.fot.core.p23.omega.director.MissionDirector
import com.fot.core.p23.omega.director.WorkItem
import com.fot.core.p23.omega.director.WorkKind
import com.fot.core.p23.omega.director.WorkState
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionTurn
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.feature.workspace.terminal.LocalOpenMasterAi
import java.text.DateFormat
import java.util.Date

/** The saved missions with the newest state of the one that is open. */
internal fun AutonomousController.freshMissions(): List<ResearchMission> = mission.let { open -> if (open == null) missions else missions.filter { it.id != open.id } + open }

/** True while a mission works or waits for the phone, so a new one comes after it. */
internal val AutonomousController.missionBusy: Boolean get() = missionRunning || freshMissions().any { it.state == MissionState.WAITS }

/** Everything of FOT that works, waits or rests now, in the order of the [MissionDirector]. Finished work is not in it. */
internal fun AutonomousController.workItems(): List<WorkItem> {
    val open = mission?.id
    val running = freshMissions().filterNot { it.over }.map { MissionDirector.of(it, running = missionRunning && it.id == open) }
    val asked = chat.tasks.tasks.filterNot { it.state.finished }.map { MissionDirector.of(it, running = chat.tasks.working == it.id) }
    val own = researcher.working?.let { WorkItem("researcher", WorkKind.RESEARCHER, "Research that FOT does by itself", WorkState.RUNS, it, 0L, MasterLayer.REASONING) }
    val download = archiveProgress?.let { p -> WorkItem("download", WorkKind.DOWNLOAD, "Prices from the public archive", WorkState.RUNS, if (p.monthsTotal > 0) "${p.step}, ${p.monthsDone} of ${p.monthsTotal} months" else p.step, 0L, MasterLayer.PERCEPTION) }
        ?: unfinishedArchive?.let { WorkItem("download", WorkKind.DOWNLOAD, "${it.symbol} ${it.timeframe.label} from the public archive", WorkState.RESTS, "Not finished. Its months are kept, and Data goes on with it.", 0L) }
    return MissionDirector.order(running + asked + listOfNotNull(own, download))
}

/**
 * Research › Discovery: all work in one order with its limits and its last saved step. The owner gives missions their turn
 * here, also while another one works.
 */
@Composable
internal fun WorkSection(controller: AutonomousController, onOpenLab: () -> Unit) {
    val t = FotTheme.tokens
    val context = LocalContext.current.applicationContext
    val ask = remember(context) { directConnection(context, controller).mission }
    val items = controller.workItems()
    val missions = controller.freshMissions().associateBy { it.id }
    FotPanelSection(title = "Work in progress", style = FotPanelStyle.CARD, testTag = "work_panel", subtitle = "One mission works at a time. The others keep their place, also when the app was closed.") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space3)) {
            if (items.isEmpty()) Text("Nothing works and nothing waits.", Modifier.testTag("work_empty"), style = t.type.caption, color = t.colors.textMuted)
            if (controller.power.rules.queueHeld && !controller.missionRunning && items.any { it.state == WorkState.QUEUED }) {
                FotNotice("You paused the research, so the queue waits.", tone = t.colors.info, testTag = "work_held")
                FotButton("Go on with the queue", onClick = { controller.goOnWithQueue(ask) }, size = FotButtonSize.SMALL, testTag = "work_go_on")
            }
            items.take(MAX_SHOWN).forEachIndexed { i, item ->
                if (i > 0) FotHairline()
                // The panel of the missions above says the same of the one that it shows.
                Work(item, said = controller.mission?.takeIf { it.id == item.id }?.message.orEmpty()) {
                    when (item.kind) {
                        WorkKind.MISSION -> missions[item.id]?.let { MissionTurns(controller, it, item, ask, onOpenLab) }
                        WorkKind.TASK -> controller.chat.tasks.tasks.firstOrNull { it.id == item.id }?.let { TaskButtons(controller, it, item.state == WorkState.RUNS) }
                        WorkKind.RESEARCHER -> FotButton("Pause", onClick = controller.researcher::pause, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "work_pause_researcher")
                        WorkKind.DOWNLOAD -> if (item.state == WorkState.RUNS) FotButton("Stop", onClick = controller::cancelArchiveDownload, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "work_stop_download")
                    }
                }
            }
            if (items.size > MAX_SHOWN) Text("${items.size - MAX_SHOWN} more rest. Memory shows all missions.", style = t.type.caption, color = t.colors.textMuted)
            Another(controller, ask, onOpenLab)
            FotDisclosure("The seven parts of Master AI", testTag = "work_layers") {
                MasterLayer.entries.forEach { FotKeyValueRow(it.label, it.does, mono = false, modifier = Modifier.testTag("work_layer_${it.name.lowercase()}")) }
            }
        }
    }
}

/** A new mission while another one works. It gets its place in the queue. */
@Composable
private fun Another(controller: AutonomousController, ask: MissionModel, onOpenLab: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    // Without an open mission the same form stands in the panel of the missions.
    if (controller.mission == null || !controller.missionBusy && !open) return
    QuantActionRow { FotFilterChip("Set up another mission", open, { open = !open }, testTag = "work_another") }
    if (open) NewMission(controller, ask) { open = false; if (controller.mission?.id == controller.newestMission?.id) onOpenLab() }
}

@Composable
private fun Work(item: WorkItem, said: String, buttons: @Composable () -> Unit) {
    val t = FotTheme.tokens
    Column(Modifier.fillMaxWidth().testTag("work_${item.id}"), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
        Text(item.kind.label + (item.layer?.let { ", ${it.label.lowercase()}" } ?: ""), style = t.type.label, color = t.colors.textSecondary)
        Text(item.title, style = t.type.body, color = t.colors.textPrimary)
        FotBadge(item.state.label, when (item.state) {
            WorkState.RUNS -> FotTone.PRIMARY
            WorkState.NEEDS_OWNER -> FotTone.WARNING
            else -> FotTone.NEUTRAL
        }, Modifier.testTag("work_state_${item.id}"))
        if (item.now.isNotBlank() && item.now != said) Text(item.now, style = t.type.caption, color = t.colors.textSecondary)
        val used = item.limits.joinToString(" · ") { "${it.name}: ${it.text}" }
        if (used.isNotEmpty()) Text(used, Modifier.testTag("work_limits_${item.id}"), style = t.type.caption, color = t.colors.textMuted)
        val kept = listOfNotNull(
            item.savedMs?.let { "Last step saved ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it))}" },
            if (item.again > 0) "began this step again ${item.again} of ${item.againMost} times" else null,
        ).joinToString(", ")
        if (kept.isNotEmpty()) Text(kept, style = t.type.caption, color = t.colors.textMuted)
        buttons()
    }
}

@Composable
private fun MissionTurns(controller: AutonomousController, m: ResearchMission, item: WorkItem, ask: MissionModel, onOpenLab: () -> Unit) {
    val busy = controller.missionRunning
    // The panel of the missions above has the proposal, the start and the answers of the mission that it shows.
    val shown = controller.mission?.id == m.id
    val works = busy && shown
    var asked by remember(m.id) { mutableStateOf(false) }
    if (m.queued) QuantActionRow { MissionTurn.entries.forEach { turn -> FotFilterChip(turn.label, m.turn == turn, { controller.queueMission(m.id, turn, ask) }, testTag = "work_turn_${turn.name.lowercase()}_${m.id}") } }
    if (m.waitsForOwner && !shown) Proposal(m)
    QuantActionRow {
        when {
            works -> {
                FotButton("Open the Lab", onClick = onOpenLab, size = FotButtonSize.SMALL, testTag = "work_lab")
                FotButton("Pause", onClick = controller::pauseMission, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "work_pause_${m.id}")
            }
            m.queued -> FotButton("Take it out of the queue", onClick = { controller.queueMission(m.id, null, ask) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "work_out_${m.id}")
            m.state == MissionState.READY || m.state == MissionState.PAUSED ->
                if (busy) FotButton("Start after the running one", onClick = { controller.queueMission(m.id, MissionTurn.NORMAL, ask) }, size = FotButtonSize.SMALL, testTag = "work_queue_${m.id}")
                else if (!shown) FotButton(if (m.log.isEmpty()) "Start" else "Continue", onClick = { controller.continueMission(m.id, ask) }, size = FotButtonSize.SMALL, testTag = "work_start_${m.id}")
            item.state == WorkState.NEEDS_OWNER && !busy && !shown ->
                FotButton("Look at it", onClick = { controller.showMission(m.id) }, size = FotButtonSize.SMALL, testTag = "work_open_${m.id}")
        }
        if (!works) FotButton("Cancel for good", onClick = { asked = true }, variant = FotButtonVariant.DESTRUCTIVE, size = FotButtonSize.SMALL, testTag = "work_cancel_${m.id}")
    }
    if (asked) FotConfirmDialog("Cancel this mission?", "It cannot go on afterwards. Its results, its rejected rules and what it learned stay.", "Cancel the mission",
        onConfirm = { asked = false; controller.cancelMission(m.id) }, onDismiss = { asked = false })
}

@Composable
private fun TaskButtons(controller: AutonomousController, task: AgentTask, works: Boolean) {
    val open = LocalOpenMasterAi.current
    QuantActionRow {
        if (open != null) FotButton("Open Master AI", onClick = open, size = FotButtonSize.SMALL, testTag = "work_chat_${task.id}")
        if (works) FotButton("Pause", onClick = controller.chat.tasks::pause, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "work_pause_${task.id}")
        FotButton("Cancel", onClick = { controller.chat.tasks.cancel(task) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "work_cancel_${task.id}")
    }
}

private const val MAX_SHOWN = 8
