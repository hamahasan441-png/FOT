package com.fot.feature.workspace.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.charts.overlay.TradeOverlay
import com.fot.core.charts.overlay.TradeSource
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.marketdata.MarketDataService
import com.fot.core.p23.qx.QxReplayWindow
import com.fot.core.p23.qx.QxRunReplay
import kotlinx.coroutines.delay
import java.util.Locale

/** One test window of a research run on the chart. [openWindow] reads the bars of another window; [close] ends the view. */
class ResearchRunView(val run: QxRunReplay, val window: QxReplayWindow, val openWindow: (Int) -> Unit, val close: () -> Unit) {
    val barMs: Long get() = run.timeframe.minutes * 60_000L

    /** Trades of different windows can have the same ID. */
    val trades: List<TradeOverlay> = window.trades.map { TradeOverlayAdapters.fromSimulated(it, TradeSource.REPLAY).copy(tradeId = "w${window.number}-${it.id}") }
}

private const val BAR_EVERY_MS = 350L

/** Walks through a research run: window by window, trade by trade or bar by bar. */
@Composable
fun ResearchRunStrip(controller: TerminalController, view: ResearchRunView) {
    val tokens = FotTheme.tokens
    val w = view.window
    val replaying = controller.state.replayAsOfMs != null
    var playing by remember(view) { mutableStateOf(false) }
    LaunchedEffect(playing) {
        while (playing && controller.state.replayAsOfMs != null) { delay(BAR_EVERY_MS); if (playing) controller.stepReplay(1) }
        playing = false
    }
    val number = view.trades.indexOfFirst { it.tradeId == controller.selectedTradeId }
    val known = controller.tradeOverlays(controller.state.activePane())
    Column(
        Modifier.fillMaxWidth().background(tokens.colors.surfaceRaised).padding(horizontal = tokens.space.space3, vertical = tokens.space.space1).testTag("research_run_strip"),
        verticalArrangement = Arrangement.spacedBy(tokens.space.space1),
    ) {
        Text("${view.run.name} · test window ${w.number} of ${view.run.windows.size}", color = tokens.colors.textPrimary, style = tokens.type.label)
        // The result of the window would tell what comes next.
        if (!replaying) Text(
            "Rule ${percent(w.returnPct)} · simple rule ${percent(w.baselinePct)} · price ${percent(w.holdPct)}" + if (w.counted) "" else " · not counted: the bars before this window did not support the rule",
            color = tokens.colors.textSecondary, style = tokens.type.caption, modifier = Modifier.testTag("research_run_window"),
        )
        Text(tradeLine(view, number, known), color = tokens.colors.textPrimary, style = tokens.type.caption, modifier = Modifier.testTag("research_run_trade"))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(tokens.space.space2), verticalAlignment = Alignment.CenterVertically) {
            @Composable fun action(text: String, tag: String, enabled: Boolean = true, primary: Boolean = false, onClick: () -> Unit) =
                FotButton(text, onClick = onClick, enabled = enabled, variant = if (primary) FotButtonVariant.PRIMARY else FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "research_run_$tag")
            action("Trade before", "trade_before", number > 0) { playing = false; controller.selectRunTrade(-1) }
            action("Next trade", "trade_next", number < view.trades.lastIndex) { playing = false; controller.selectRunTrade(1) }
            if (replaying) {
                action("Next bar", "bar_next") { playing = false; controller.stepReplay(1) }
                action(if (playing) "Stop" else "Play", "play", primary = true) { playing = !playing }
                action("Show all bars", "bars_all") { playing = false; controller.exitReplay() }
            } else {
                action("Bar by bar", "bars", primary = true) { controller.replayUntil(view.trades.getOrNull(number)?.entry?.timeMs ?: w.fromMs) }
            }
            action("Window before", "window_before", w.number > 1) { playing = false; view.openWindow(w.number - 1) }
            action("Next window", "window_next", w.number < view.run.windows.size) { playing = false; view.openWindow(w.number + 1) }
            action("Close", "close") { playing = false; controller.closeResearchRun() }
        }
    }
}

private fun tradeLine(view: ResearchRunView, number: Int, known: List<TradeOverlay>): String {
    if (view.trades.isEmpty()) return "The rule did not trade in this window."
    if (number < 0) return "${view.trades.size} trades in this window"
    val head = "Trade ${number + 1} of ${view.trades.size}"
    val trade = known.firstOrNull { it.tradeId == view.trades[number].tradeId } ?: return "$head · not open yet"
    val side = trade.side.name.lowercase()
    val exit = trade.exit ?: return "$head · $side since ${MarketDataService.formatUtc(trade.entry.timeMs)} · open"
    val r = trade.rMultiple?.let { String.format(Locale.ROOT, "%+.2f R", it) } ?: "no result"
    return "$head · $side · ${trade.outcome.label} $r · ${view.window.trades[number].exitReason.lowercase().replace('_', ' ')} at ${MarketDataService.formatUtc(exit.timeMs)}"
}

private fun percent(x: Double) = String.format(Locale.ROOT, "%+.2f %%", x)
