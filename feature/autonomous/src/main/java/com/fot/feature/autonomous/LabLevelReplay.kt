package com.fot.feature.autonomous

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotMeter
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.qx.mission.levels.LevelPlayback
import com.fot.core.p23.qx.mission.levels.LevelRule
import com.fot.feature.workspace.terminal.LocalLiveResearch
import com.fot.feature.workspace.terminal.ResearchChart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant

/** Local playback of committed outer events only. Does not publish to the live journal. */
@Composable
internal fun LabLevelReplay(controller: AutonomousController, m: ResearchMission, index: Int, leave: () -> Unit) {
    val t = FotTheme.tokens
    BackHandler(onBack = leave)
    val run = m.levelRun ?: return
    val receipt = run.receipts.getOrNull(index) ?: return
    var rule by rememberSaveable(receipt.sha256) { mutableStateOf(receipt.rule) }
    Column(Modifier.fillMaxSize().padding(t.space.space3).testTag("level_replay"), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
        QuantActionRow {
            FotButton(m.words("Back to Lab", "گەڕانەوە بۆ تاقیگە"), leave, size = FotButtonSize.COMPACT,
                variant = FotButtonVariant.SECONDARY, testTag = "level_replay_close")
            if (receipt.rule != LevelRule.RECLAIM) FotButton(
                if (rule == receipt.rule) "View baseline" else "View selected rule",
                { rule = if (rule == receipt.rule) LevelRule.RECLAIM else receipt.rule },
                size = FotButtonSize.COMPACT, variant = FotButtonVariant.SECONDARY, testTag = "level_replay_switch")
        }
        val mode = if (run.plan.synthetic) m.words("Synthetic replay", "دووبارەبینینەوەی داتای دەستکرد") else m.words("Historical replay", "دووبارەبینینەوەی مێژوویی")
        FotText("$mode · ${index + 1} · ${rule.title}", style = t.type.label)
        key(m.id, receipt.sha256, rule) {
            var playback by remember { mutableStateOf<LevelPlayback?>(null) }
            var unavailable by remember { mutableStateOf("") }
            val terminal = remember { controller.newPlaybackPane() }
            LaunchedEffect(Unit) {
                try {
                    playback = withContext(Dispatchers.IO) {
                        val record = controller.labRecord(m.id, index)
                        check(record.receipt() == receipt) { "Saved evidence changed." }
                        LevelPlayback(record, rule, checkNotNull(m.data).instrument)
                    }
                } catch (cancel: CancellationException) { throw cancel }
                catch (e: Exception) { unavailable = e.message?.take(160) ?: "Evidence unavailable." }
            }
            val view = playback
            if (view == null || view.count == 0) {
                LevelNote(unavailable.ifBlank { if (view == null) "Reading verified evidence…" else "No events in this window." })
            } else {
                var indexOfFrame by rememberSaveable { mutableIntStateOf(0) }
                var playing by remember { mutableStateOf(false) }
                var speed by rememberSaveable { mutableIntStateOf(1) }
                var displayed by remember { mutableIntStateOf(-1) }
                val position = indexOfFrame.coerceIn(0, view.count - 1)
                val frame = view[position]
                LifecycleResumeEffect(Unit) { onPauseOrDispose { playing = false } }
                LaunchedEffect(position) {
                    unavailable = ""
                    try {
                        val chart = controller.marketPart(m, frame.lastClosedOpen)
                        val pane = terminal.state.activePaneIndex
                        terminal.editor(pane).state.objects.map { it.id }.forEach { terminal.deleteDrawing(pane, it) }
                        terminal.publishDataset(chart, open = terminal.datasetFor() == null)
                        frame.drawings.forEach { terminal.addDrawing(pane, it) }
                        terminal.bringIntoView(frame.lastClosedOpen - 55 * terminal.barMs(), frame.lastClosedOpen)
                        displayed = position
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (e: Exception) {
                        playing = false
                        unavailable = e.message?.take(160) ?: "Market data unavailable."
                    }
                }
                LaunchedEffect(playing, speed, displayed, position) {
                    if (!playing || displayed != position) return@LaunchedEffect
                    if (position == view.count - 1) { playing = false; return@LaunchedEffect }
                    delay(1_200L / speed)
                    indexOfFrame++
                }
                if (displayed == position && unavailable.isEmpty()) {
                    CompositionLocalProvider(LocalLiveResearch provides null) {
                        ResearchChart(terminal, Modifier.fillMaxWidth().weight(1.2f).testTag("level_replay_chart"))
                    }
                } else Column(Modifier.weight(1.2f)) { LevelNote(unavailable.ifEmpty { "Reading closed bars…" }) }
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
                    FotMeter((position + 1f) / view.count)
                    QuantActionRow {
                        FotButton("Previous", { playing = false; indexOfFrame-- }, enabled = position > 0, size = FotButtonSize.COMPACT,
                            variant = FotButtonVariant.SECONDARY, testTag = "level_previous")
                        FotButton(if (playing) "Pause" else "Play", {
                            if (position == view.count - 1) indexOfFrame = 0
                            playing = !playing
                        }, size = FotButtonSize.COMPACT, enabled = unavailable.isEmpty(), testTag = "level_play")
                        FotButton("Next", { playing = false; indexOfFrame++ }, enabled = position < view.count - 1, size = FotButtonSize.COMPACT,
                            variant = FotButtonVariant.SECONDARY, testTag = "level_next")
                        FotButton("$speed×", { speed = if (speed >= 4) 1 else 2 * speed }, variant = FotButtonVariant.GHOST,
                            size = FotButtonSize.COMPACT, testTag = "level_speed")
                    }
                    FotText("${position + 1} / ${view.count} · ${frame.kind} · ${Instant.ofEpochMilli(frame.marketMs)}",
                        style = t.type.label, modifier = Modifier.testTag("level_replay_time"))
                    LevelNote(frame.text)
                    val equity = view.equity(position)
                    LevelNote("Net ${amount(equity.last())} R · ${frame.id}")
                    RiskCurve(equity)
                }
            }
        }
    }
}
