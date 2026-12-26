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
import com.fot.core.p23.marketdata.live.LiveSources
import java.util.Locale

/** Live symbols of the owner, imported datasets on the chart, and the demo instruments. A tap opens one in the active pane. */
@Composable
fun WatchlistPanel(controller: TerminalController) {
    DisposableEffect(controller) {
        controller.watchlistShown = true
        onDispose { controller.watchlistShown = false }
    }
    val settings = controller.liveSettings
    val datasets = controller.openedDatasets()
    var filter by rememberSaveable { mutableStateOf("") }
    val long = settings.instruments.size + datasets.size > MANY
    if (long) FotTextField(value = filter, onValueChange = { filter = it.take(24) }, label = "Find in this list", testTag = "watchlist_filter")
    val wanted = if (long) filter.trim() else ""
    fun shown(i: Instrument) = i.symbol.contains(wanted, true) || i.displayName.contains(wanted, true)
    val (bank, exchange) = settings.instruments.filter(::shown).partition(LiveSources::isJForex)
    FotSectionHeader(title = "Live crypto", eyebrow = "BINANCE SPOT")
    if (exchange.isEmpty() || !settings.active) Note(
        if (wanted.isNotEmpty() && settings.active) "No live symbol with this name." else if (exchange.isEmpty()) "No live symbol yet. Add one in Research, under \"Live crypto candles\"." else "Live data is switched off. Switch it on in Research, under \"Live crypto candles\".")
    LiveRows(controller, exchange)
    if (bank.isNotEmpty()) {
        FotSectionHeader(title = "Live currencies and metals", eyebrow = "DUKASCOPY")
        if (!settings.bridgeActive) Note("The JForex bridge is switched off. Switch it on in Settings, under \"Dukascopy\".")
        LiveRows(controller, bank)
    }
    if (datasets.any { shown(it.instrument) }) {
        FotSectionHeader(title = "Imported datasets", eyebrow = "HISTORY")
        datasets.filter { shown(it.instrument) }.forEach { set ->
            val last = set.series.candles.lastOrNull()?.takeIf { controller.state.replayAsOfMs == null }
            PriceRow(controller, set.instrument, last?.close, null, "HISTORY", FotTone.INFO, set.instrument.displayName)
        }
    }
    FotSectionHeader(title = "Demo", eyebrow = "MADE-UP PRICES")
    Note("These prices are made up and never change. They are for trying the app without data.")
    SyntheticFixtures.watchlist().filter { shown(it.instrument) }.forEach { row ->
        PriceRow(controller, row.instrument, row.quote.last, row.quote.changePercent, if (row.quote.freshness == DataFreshness.FRESH) "DEMO" else "DEMO ${row.quote.freshness.name}",
            FotTone.NEUTRAL, "${row.instrument.assetClass.label} · ${row.instrument.displayName}")
    }
}

/** A longer list than this gets a search. */
private const val MANY = 6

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
