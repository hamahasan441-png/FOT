package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.qx.mission.MissionMarket
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.feature.workspace.terminal.ResearchChart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import java.time.Instant

internal suspend fun AutonomousController.marketPart(m: ResearchMission, through: Long) =
    withContext(Dispatchers.IO) {
        MissionMarket.read(checkNotNull(datasetCatalog), quoteArchive, m, through, { labDevelopmentLimit(it, checkNotNull(m.data).fromMs) }) { ensureActive() }
    }

/** One read at a time, always using the latest available closed-bar boundary. No subscription,
 * auto-paging or camera changes are sent to the ordinary chart. */
@Composable
internal fun LabChart(controller: AutonomousController, m: ResearchMission, modifier: Modifier) {
    val live = controller.research
    val current by rememberUpdatedState(m)
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(m.id) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    var ready by remember(m.id, m.data?.datasetId) { mutableStateOf(false) }
    var note by remember(m.id) { mutableStateOf("Waiting for a verified development range.") }
    val pane = controller.labTerminal
    LaunchedEffect(controller, m.id, resumed, m.data?.datasetId) {
        if (!resumed) return@LaunchedEffect
        snapshotFlow {
            val mission = current
            val scene = live.scenes.firstOrNull { it.runId == mission.id }
            MissionMarket.through(mission, scene) to mission.state.finished
        }.distinctUntilChanged().conflate().collect { (end, finished) ->
            val mission = current
            if (end == null) {
                ready = false
                note = if (finished) mission.message.ifBlank { "No authorized bars to show." } else "Waiting for a verified development range."
                return@collect
            }
            if (!finished && ready && !live.follows) return@collect
            try {
                val chart = controller.marketPart(mission, end)
                val first = !ready || pane.datasetFor()?.datasetId != chart.datasetId
                pane.publishDataset(chart, open = first)
                if (first) live.followAgain(pane)
                if (finished) {
                    val seen = pane.editor(pane.state.activePaneIndex).state.objects.mapTo(hashSetOf()) { it.id }
                    mission.evidence.flatMap { it.drawings }.filter { it.seenUntilMs <= end + pane.barMs() && seen.add(it.id) }
                        .forEach { pane.addDrawing(pane.state.activePaneIndex, it) }
                }
                ready = true
                // Conflate intermediate bar notices even on a very fast filesystem.
                if (!finished) delay(220L)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                ready = false
                note = e.message?.take(180) ?: "The verified history is unavailable."
            }
        }
    }
    val t = FotTheme.tokens
    Column(modifier, verticalArrangement = Arrangement.Center) {
        val chart = pane.datasetFor()
        if (!ready || chart == null || chart.datasetId != m.data?.datasetId) {
            FotText(note, style = t.type.body, modifier = Modifier.padding(t.space.space3).testTag("lab_waiting_market"))
        } else {
            val last = chart.series.candles.last().openTimeEpochMs + pane.barMs()
            val mode = if (chart.series.isSynthetic) "Synthetic" else "Historical"
            val basis = m.levelRequest?.prices?.label?.let { " · $it" }.orEmpty()
            FotText("$mode$basis · closed through ${Instant.ofEpochMilli(last)}", style = t.type.caption,
                modifier = Modifier.padding(horizontal = t.space.space3).testTag("lab_market_time"))
            // FotApp owns the single research clock shared across destinations.
            ResearchChart(pane, Modifier.weight(1f).fillMaxWidth())
        }
    }
}
