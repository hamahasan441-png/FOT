package com.fot.feature.workspace.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotDialog
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.marketdata.MarketDataService

/** Asks for a time in the past. The chart then shows only what had ended by it. */
@Composable
internal fun ReplayTimeDialog(controller: TerminalController, onClose: () -> Unit) {
    FotDialog("Go to a time", onClose, dismissLabel = "Cancel", testTag = "replay_time_dialog") { ReplayTimeForm(controller, onClose) }
}

@Composable
fun ReplayTimeForm(controller: TerminalController, onDone: () -> Unit) {
    val now = controller.state.replayAsOfMs ?: controller.candlesFor(controller.state.activePaneIndex).lastOrNull()?.openTimeEpochMs
    var text by remember { mutableStateOf(now?.let { MarketDataService.formatUtc(it).removeSuffix(" UTC") }.orEmpty()) }
    var problem by remember { mutableStateOf<String?>(null) }
    FotText("Every chart then shows only the candles that had ended by this time. Later candles stay hidden until you step forward.",
        color = FotTheme.tokens.colors.textSecondary, style = FotTheme.tokens.type.caption)
    FotTextField(text, { text = it; problem = null }, label = "Time in UTC", placeholder = "2026-05-01 12:30", errorText = problem, testTag = "replay_time_text")
    FotButton("Go", { problem = controller.replayAt(text); if (problem == null) onDone() }, testTag = "replay_time_go")
}
