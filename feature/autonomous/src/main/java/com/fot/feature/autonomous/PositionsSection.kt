package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotInlineLoading
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.positions.CftcPositions
import com.fot.core.p23.marketdata.positions.PositionAnswer
import com.fot.core.p23.marketdata.positions.PositionReading
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread

/** The owner's switch for the positions report of the CFTC. Nothing is requested while it is off. */
class PositionsController internal constructor(file: File?, transport: () -> DownloadTransport, private val publish: (() -> Unit) -> Unit) {
    private val source = CftcPositions(file, transport)

    var enabled: Boolean by mutableStateOf(source.state.enabled)
        private set
    var loading: Boolean by mutableStateOf(false)
        private set
    var message: String? by mutableStateOf(null)
        private set

    fun switch(on: Boolean) {
        message = if (source.setEnabled(on)) null else "The change could not be saved."
        enabled = on
    }

    /** The stored report of [symbol], without a request. */
    fun stored(symbol: String): PositionReading? = source.stored(symbol)

    /** Loads the report of [symbol] when a new one is due. */
    fun load(symbol: String) {
        if (loading) return
        loading = true
        message = null
        thread(name = "fot-positions", isDaemon = true) {
            val got = runCatching { source.read(symbol) }.getOrElse { PositionAnswer.None("The report could not be loaded: ${it.javaClass.simpleName}.") }
            publish {
                loading = false
                message = (got as? PositionAnswer.None)?.reason
            }
        }
    }

    /** What was public at [asOfMs], or now. It can wait for the network, so never call it on the main thread. */
    fun read(symbol: String, asOfMs: Long?): PositionAnswer = if (asOfMs == null) source.read(symbol) else source.read(symbol, asOfMs)

    /** The report that was public at the end of [series]. Demo bars have no real date and get the newest one. */
    fun read(series: MarketSeries): PositionAnswer =
        read(series.symbol, if (series.isSynthetic) null else series.candles.lastOrNull()?.let { it.openTimeEpochMs + series.timeframe.minutes * 60_000L })
}

/** Switches the positions report on and shows it for the market of the chart. */
@Composable
internal fun PositionsSection(controller: AutonomousController) {
    val positions = controller.positions
    val terminal = controller.terminal
    val symbol = terminal.symbolOf(terminal.state.activePane())
    FotPanelSection(
        style = FotPanelStyle.CARD,
        title = "Positions of large traders",
        subtitle = "The CFTC, a US authority, publishes twice a week who holds futures of gold, currencies, indices, bitcoin and more. This phone asks it directly, without an account. It shows who holds what and gives no signal.",
    ) {
        Column(modifier = Modifier.fillMaxWidth().testTag("positions"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space3)) {
            QuantActionRow {
                FotFilterChip(text = "Positions report", selected = positions.enabled, onClick = { positions.switch(!positions.enabled) }, testTag = "positions_enabled")
                if (positions.enabled && !positions.loading) QuantActionButton("Load for $symbol", "positions_load", { it() }) { positions.load(symbol) }
            }
            if (positions.loading) FotInlineLoading(label = "Asking the CFTC", modifier = Modifier.testTag("positions_loading"))
            positions.message?.let { FotNoticeStrip(text = it, tone = FotTone.INFO, modifier = Modifier.testTag("positions_message")) }
            if (positions.enabled) positions.stored(symbol)?.let { r ->
                fun percent(x: Double) = String.format(Locale.ROOT, "%.1f %%", 100 * x)
                FotKeyValueRow("Market", "${r.market.label}, ${r.market.holders}")
                FotKeyValueRow("Long / short contracts", "${r.report.longs} / ${r.report.shorts}")
                FotKeyValueRow("Net share of open contracts", percent(r.net) + (r.before?.let { ", ${percent(it.net)} a report before" } ?: ""))
                r.rank?.let { FotKeyValueRow("Less long than now", "${percent(it)} of ${r.compared} reports") }
                FotKeyValueRow("Counted on", r.report.day)
                if (r.old) FotNoticeStrip(text = "No newer report is known. This one may be outdated.", tone = FotTone.WARNING, modifier = Modifier.testTag("positions_old"))
            }
        }
    }
}
