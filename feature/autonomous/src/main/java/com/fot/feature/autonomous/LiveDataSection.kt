package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotInlineLoading
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.LiveSources
import java.math.BigDecimal
import java.time.Instant
import kotlinx.coroutines.delay

/** Switches live crypto candles on, chooses the symbols and shows what the feed is doing (Phase 04). */
@Composable
internal fun LiveDataSection(controller: AutonomousController) {
    val links = LocalUriHandler.current
    val live = controller.live
    val settings = live.settings
    var symbol by rememberSaveable { mutableStateOf("") }

    FotPanelSection(
        style = FotPanelStyle.CARD,
        title = "Live crypto candles",
        subtitle = "This phone asks Binance directly, without an account or a key. A candle is used only after it has ended. The feed runs while the app is open. Volume is what this exchange executed, not the whole market.",
    ) {
        Column(modifier = Modifier.fillMaxWidth().testTag("live_data"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space3)) {
            QuantActionRow {
                FotFilterChip(text = "I accept the Binance terms", selected = settings.termsAccepted, onClick = { live.setTermsAccepted(!settings.termsAccepted) }, testTag = "live_terms")
                QuantActionButton("Read the terms", "live_terms_link", { it() }) { runCatching { links.openUri(BinanceSpotProvider.TERMS_URL) } }
                if (settings.termsAccepted) FotFilterChip(text = "Live data", selected = settings.enabled, onClick = { live.setEnabled(!settings.enabled) }, testTag = "live_enabled")
            }
            if (settings.active) {
                FotTextField(value = symbol, onValueChange = { symbol = it.uppercase().take(20) }, label = "Symbol, for example BTCUSDT", singleLine = true, modifier = Modifier.fillMaxWidth().testTag("live_symbol"))
                if (live.checking) FotInlineLoading(label = "Asking the exchange", modifier = Modifier.testTag("live_checking"))
                else QuantActionRow {
                    QuantActionButton("Add symbol", "live_add", { it() }) { live.add(symbol) }
                    if (live.exchangeMarkets.isEmpty()) QuantActionButton("Show all pairs", "live_markets", { it() }) { live.loadExchangeMarkets() }
                }
                if (live.exchangeMarkets.isNotEmpty()) Pairs(live, symbol)
            }
            live.message?.let { FotNoticeStrip(text = it, tone = FotTone.INFO, modifier = Modifier.testTag("live_message")) }
            settings.instruments.filterNot(LiveSources::isJForex).forEach { instrument ->
                FotKeyValueRow(instrument.displayName, "price step ${plain(instrument.tickSize)}" + instrument.lot?.let { ", amount step ${plain(it.step)}" }.orEmpty())
                QuantActionRow {
                    QuantActionButton("Show ${instrument.symbol} on the chart", "live_open_${instrument.symbol}", { it() }) { live.openOnChart(instrument.symbol) }
                    QuantActionButton("Remove", "live_remove_${instrument.symbol}", { it() }) { live.remove(instrument.symbol) }
                }
            }
            LivePanes(controller, bridge = false)
        }
    }
}

/** The pairs of the exchange that have [wanted] in their name, the most traded first. */
@Composable
private fun Pairs(live: LiveFeedController, wanted: String) {
    val mine = live.settings.instruments.map { it.symbol }.toSet()
    val found = remember(live.exchangeMarkets, wanted, mine) { live.exchangeMarkets.filter { it.symbol !in mine && wanted.trim() in it.symbol } }
    FotText(
        if (found.isEmpty()) "No pair of the exchange has this name." else "${found.size} pairs" + (if (found.size > SHOWN) ", the $SHOWN most traded are here. Write a part of the name to find another." else "."),
        style = FotTheme.tokens.type.caption, color = FotTheme.tokens.colors.textSecondary, modifier = Modifier.testTag("live_pairs"),
    )
    QuantActionRow { found.take(SHOWN).forEach { pair -> QuantActionButton("Add ${pair.symbol}", "live_add_${pair.symbol}", { it() }) { live.add(pair.symbol) } } }
}

private const val SHOWN = 12

/** What the feed does for each pane that shows one of its markets. */
@Composable
internal fun LivePanes(controller: AutonomousController, bridge: Boolean) {
    val terminal = controller.terminal
    terminal.state.panes.filter { terminal.isLive(it) && LiveSources.isJForex(terminal.instrumentFor(it)) == bridge }.distinctBy { it.instrumentId to it.timeframeLabel }.forEach { pane ->
        val snapshot = terminal.snapshotFor(pane)
        val state = terminal.liveStateFor(pane)
        Text(
            "${pane.instrumentId} ${pane.timeframeLabel}: ${snapshot.connectionState.label}, ${snapshot.candles.size} finished candles, newest from ${snapshot.asOfLabel}." +
                (state?.lastPrice?.let { " Last price ${BigDecimal.valueOf(it).stripTrailingZeros().toPlainString()}." } ?: "") +
                (state?.bid?.let { " Bid ${plain(it)}, ask ${plain(state.ask ?: it)}." } ?: ""),
            color = FotTheme.tokens.colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.testTag("live_status_${pane.instrumentId}"),
        )
        if (bridge && state != null) state.bankHealth?.let { health ->
            val t = FotTheme.tokens
            Column(Modifier.fillMaxWidth().testTag("bank_monitor_${pane.instrumentId}"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
                val paused = terminal.bankAnalysisPaused(pane)
                FotText(when {
                    terminal.state.replayAsOfMs != null -> "Replay · live readings off"
                    paused -> "Live analysis paused"
                    else -> "Live quote verified"
                }, style = t.type.label, color = if (paused) t.colors.warning else t.colors.textPrimary)
                val bid = state.bid
                val ask = state.ask
                if (bid != null && ask != null) {
                    val spread = BigDecimal.valueOf(ask).subtract(BigDecimal.valueOf(bid)).stripTrailingZeros().toPlainString()
                    FotKeyValueRow("Spread", spread, modifier = Modifier.testTag("bank_spread_${pane.instrumentId}"))
                }
                val tick = health.tickMs?.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).toString() } ?: "Unavailable"
                FotKeyValueRow("Last tick (UTC)", tick)
                val age by produceState(health.ageMs(), health) {
                    value = health.ageMs()
                    while (value != null) {
                        delay(1_000)
                        value = health.ageMs()
                    }
                }
                FotKeyValueRow("Tick age", age?.let { "${it.coerceAtLeast(0) / 1000} s" } ?: "Unknown")
                FotKeyValueRow("Price request", "${health.requestMs} ms")
                if (health.pendingBars > 0) FotKeyValueRow("Checking intervals", health.pendingBars.toString())
                if (health.repairedBars > 0) FotKeyValueRow("Candles restored", health.repairedBars.toString())
                if (health.noBarSlots > 0) FotKeyValueRow("Intervals with no bank bar", health.noBarSlots.toString())
                health.retryAtMs?.let { FotKeyValueRow("Next retry (UTC)", Instant.ofEpochMilli(it).toString()) }
            }
        }
        state?.problem?.let { FotNoticeStrip(text = it, tone = FotTone.WARNING, modifier = Modifier.testTag("live_problem")) }
    }
}

internal fun plain(v: Double): String = BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()
