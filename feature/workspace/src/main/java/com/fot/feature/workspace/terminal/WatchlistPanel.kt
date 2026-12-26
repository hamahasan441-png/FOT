package com.fot.feature.workspace.terminal

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotCard
import com.fot.core.designsystem.components.FotSectionHeader
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.DataFreshness
import com.fot.core.model.Instrument
import com.fot.core.p23.marketdata.live.Broker
import com.fot.core.p23.marketdata.live.LiveSources
import java.util.Locale

/**
 * The markets of the connected brokers, each with every other pair of that broker, then the imported datasets on the
 * chart. The made-up demo markets are listed only while no broker gives prices. A tap opens a market in the active pane.
 */
@Composable
fun WatchlistPanel(controller: TerminalController) {
    DisposableEffect(controller) {
        controller.watchlistShown = true
        controller.askPairs?.invoke()
        onDispose { controller.watchlistShown = false }
    }
    val settings = controller.liveSettings
    val datasets = controller.openedDatasets()
    val connected = controller.connectedBrokers()
    var filter by rememberSaveable { mutableStateOf("") }
    val lists = connected.any { controller.brokerPairs[it].orEmpty().isNotEmpty() }
    val long = settings.instruments.size + datasets.size > MANY || lists
    if (long) FotTextField(value = filter, onValueChange = { filter = it.take(24) }, label = if (lists) "Find a pair" else "Find in this list", testTag = "watchlist_filter")
    val wanted = if (long) filter.trim() else ""
    fun shown(i: Instrument) = i.symbol.contains(wanted, true) || i.displayName.contains(wanted, true)
    controller.liveMessage?.let { FotText(it, color = FotTheme.tokens.colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.testTag("watchlist_message")) }
    val (bank, exchange) = settings.instruments.filter(::shown).partition(LiveSources::isJForex)
    if (bank.isNotEmpty() || Broker.DUKASCOPY in connected) {
        FotSectionHeader(title = "Live currencies and metals", eyebrow = "DUKASCOPY")
        if (!settings.bridgeActive) Note("Dukascopy is not connected. Log in under Settings, Market data, Dukascopy.")
        else if (bank.isEmpty() && wanted.isEmpty()) Note("No pair of Dukascopy yet. Tap one below.")
        LiveRows(controller, bank)
        AllPairs(controller, Broker.DUKASCOPY, wanted)
    }
    if (exchange.isNotEmpty() || Broker.BINANCE in connected || connected.isEmpty()) {
        FotSectionHeader(title = "Live crypto", eyebrow = "BINANCE SPOT")
        if (exchange.isEmpty() || !settings.active) Note(
            if (wanted.isNotEmpty() && settings.active) "No live symbol with this name." else if (exchange.isEmpty()) "No live symbol yet. Add one in Research, under \"Live crypto candles\"." else "Live data is switched off. Switch it on in Research, under \"Live crypto candles\".")
        LiveRows(controller, exchange)
        AllPairs(controller, Broker.BINANCE, wanted)
    }
    if (datasets.any { shown(it.instrument) }) {
        FotSectionHeader(title = "Imported datasets", eyebrow = "HISTORY")
        datasets.filter { shown(it.instrument) }.forEach { set ->
            val last = set.series.candles.lastOrNull()?.takeIf { controller.state.replayAsOfMs == null }
            PriceRow(controller, set.instrument, last?.close, null, "HISTORY", FotTone.INFO, set.instrument.displayName)
        }
    }
    if (connected.isEmpty()) {
        FotSectionHeader(title = "Demo", eyebrow = "MADE-UP PRICES")
        Note("These prices are made up and never change. They are for trying the app without data. When a broker is connected, only its pairs are listed.")
        SyntheticFixtures.watchlist().filter { shown(it.instrument) }.forEach { row ->
            PriceRow(controller, row.instrument, row.quote.last, row.quote.changePercent, if (row.quote.freshness == DataFreshness.FRESH) "DEMO" else "DEMO ${row.quote.freshness.name}",
                FotTone.NEUTRAL, "${row.instrument.assetClass.label} · ${row.instrument.displayName}")
        }
    }
}

/** A longer list than this gets a search. */
private const val MANY = 6

/** At most this many pairs of the full list of a broker are listed at once. */
private const val SHOWN_PAIRS = 30

/** Every pair of [broker] that the owner does not follow yet. A tap adds one and shows it. */
@Composable
private fun AllPairs(controller: TerminalController, broker: Broker, wanted: String) {
    val all = controller.brokerPairs[broker] ?: return
    val open = controller.openPair ?: return
    val rest = controller.unfollowedPairs(broker).filter { wanted.isEmpty() || it.symbol.contains(wanted, true) || it.name.contains(wanted, true) || it.type.contains(wanted, true) }
    Note("All ${all.size} pairs of ${broker.label}. A tap adds one and shows it." + if (rest.size > SHOWN_PAIRS) " The first $SHOWN_PAIRS are here; search to find the other ${rest.size - SHOWN_PAIRS}." else "")
    val colors = FotTheme.tokens.colors
    rest.take(SHOWN_PAIRS).forEach { pair ->
        FotCard(
            modifier = Modifier.fillMaxWidth().testTag("watchlist_pair_${broker.name}_${pair.symbol}"),
            padding = FotTheme.tokens.space.space3,
            onClick = { open(broker, pair.symbol) },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    FotText(pair.symbol, color = colors.textPrimary, style = FotTheme.tokens.type.label)
                    FotText(listOf(pair.name, pair.type.lowercase().replaceFirstChar(Char::uppercase)).filter { it.isNotBlank() && it != pair.symbol }.joinToString(" · "), color = colors.textMuted, style = FotTheme.tokens.type.caption)
                }
                FotBadge(text = "OPEN", tone = FotTone.NEUTRAL)
            }
        }
    }
}

@Composable
private fun LiveRows(controller: TerminalController, instruments: List<Instrument>) = instruments.forEach { instrument ->
    val seen = controller.watchedPrice(instrument)
    PriceRow(controller, instrument, seen?.price, seen?.dayChangePct, if (controller.liveSettings.activeFor(instrument)) seen?.status ?: "WAITING" else "OFF",
        if (seen?.live == true) FotTone.PRIMARY else FotTone.NEUTRAL, seen?.problem ?: "Change over the last 24 finished hours")
}

@Composable
private fun Note(text: String) = FotText(text, color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)

@Composable
private fun PriceRow(controller: TerminalController, instrument: Instrument, price: Double?, changePct: Double?, status: String, tone: FotTone, detail: String) {
    val colors = FotTheme.tokens.colors
    val type = FotTheme.tokens.type
    val id = instrument.id.value
    FotCard(
        modifier = Modifier.fillMaxWidth().testTag("terminal_watchlist_row_$id"),
        padding = FotTheme.tokens.space.space3,
        borderColor = if (controller.state.activePane().instrumentId == id) colors.accent.copy(alpha = 0.6f) else null,
        onClick = { controller.updateActivePane(instrumentId = id) },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                FotText(instrument.symbol, color = colors.textPrimary, style = type.label)
                FotText(detail, color = colors.textMuted, style = type.caption)
            }
            Column(horizontalAlignment = Alignment.End) {
                FotText(price?.let { String.format(Locale.US, "%.${instrument.pricePrecision}f", it) } ?: "–", color = colors.textPrimary, style = type.label)
                if (changePct != null) FotText(String.format(Locale.US, "%+.2f%%", changePct),
                    color = if (changePct >= 0) FotTheme.tokens.chart.upCandle else FotTheme.tokens.chart.downCandle, style = type.caption)
            }
            Spacer(Modifier.width(FotTheme.tokens.space.space2))
            FotBadge(text = status, tone = tone)
        }
    }
}
