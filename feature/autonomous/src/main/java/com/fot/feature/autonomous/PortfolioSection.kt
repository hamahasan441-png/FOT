package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotInlineLoading
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotMeter
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.Candle
import com.fot.core.model.Instrument
import com.fot.core.p23.risk.Holding
import com.fot.core.p23.risk.PortfolioAnswer
import com.fot.core.p23.risk.PortfolioReading
import com.fot.core.p23.risk.PortfolioRisk
import java.util.Locale
import kotlin.concurrent.thread

/**
 * What the open simulated positions risk together. With fewer than two open positions it reads the live
 * markets of the owner, with the same amount in each. The daily bars come from the exchange, once a day.
 */
class PortfolioController internal constructor(
    private val markets: () -> List<Instrument>,
    /** Signed amount of every open live position as a share of the capital of these sessions. */
    private val positions: () -> Map<String, Double>,
    /** End of the past that the chart shows, or null when it shows the present. */
    private val pastMs: () -> Long?,
    private val dailyBars: (Instrument, Int, Long?) -> ProviderResult<List<Candle>>,
    private val publish: (() -> Unit) -> Unit,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    var loading: Boolean by mutableStateOf(false)
        private set
    var answer: PortfolioAnswer? by mutableStateOf(null)
        private set

    private val lock = Any()
    private val known = HashMap<String, List<Candle>>()
    private var knownDay = -1L

    fun measure() {
        if (loading) return
        loading = true
        thread(name = "fot-portfolio", isDaemon = true) {
            val got = runCatching { read() }.getOrElse { PortfolioAnswer.None("The measurement failed: ${it.javaClass.simpleName}.") }
            publish { loading = false; answer = got }
        }
    }

    /** It can wait for the network, so never call it on the main thread. */
    fun read(): PortfolioAnswer = synchronized(lock) {
        val past = pastMs()
        val all = markets()
        // Positions that are open now do not belong to a past that the chart shows.
        val open = if (past == null) positions().filterKeys { s -> all.any { it.symbol == s } } else emptyMap()
        val held = open.size >= 2
        val chosen = if (held) all.filter { it.symbol in open } else all
        if (chosen.size < 2) return PortfolioAnswer.None("It takes at least two live markets. Add them under Research, Data.")
        val day = (past ?: nowMs()) / DAY_MS
        if (day != knownDay) { known.clear(); knownDay = day }
        val holdings = chosen.map { market ->
            val bars = known[market.symbol] ?: when (val got = dailyBars(market, PortfolioRisk.DAYS + 1, past)) {
                is ProviderResult.Failure -> return PortfolioAnswer.None("${market.symbol}: ${got.message}")
                is ProviderResult.Success -> got.value.also { known[market.symbol] = it }
            }
            Holding(market.symbol, if (held) open.getValue(market.symbol) else 1.0 / chosen.size, bars)
        }
        PortfolioRisk.read(holdings, held)
    }

    private companion object { const val DAY_MS = 86_400_000L }
}

/** Master AI, Risk: what several markets risk together. */
@Composable
internal fun PortfolioSection(portfolio: PortfolioController) {
    val tokens = FotTheme.tokens
    fun percent(x: Double) = String.format(Locale.ROOT, "%.1f %%", 100 * x)
    FotPanelSection(
        style = FotPanelStyle.CARD, title = "Markets together", testTag = "portfolio",
        subtitle = "Markets that move together are one risk. This reads your open simulated positions, or your live markets with the same amount in each.",
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(tokens.space.space3)) {
            if (portfolio.loading) FotInlineLoading(label = "Reading the daily candles", modifier = Modifier.testTag("portfolio_loading"))
            else QuantActionRow { QuantActionButton("Measure", "portfolio_measure", { it() }) { portfolio.measure() } }
            when (val a = portfolio.answer) {
                null -> Unit
                is PortfolioAnswer.None -> FotNoticeStrip(text = a.reason, tone = FotTone.INFO, modifier = Modifier.testTag("portfolio_message"))
                is PortfolioAnswer.Known -> PortfolioBody(a.reading, ::percent)
            }
        }
    }
}

@Composable
private fun PortfolioBody(r: PortfolioReading, percent: (Double) -> String) {
    val tokens = FotTheme.tokens
    FotKeyValueRow("Measured", if (r.held) "Open simulated positions" else "Live markets, the same amount in each")
    FotKeyValueRow("Same risk as", String.format(Locale.ROOT, "%.1f unrelated markets of %d", r.bets, r.holdings.size))
    FotKeyValueRow("Usual move in a day", percent(r.volatility))
    FotKeyValueRow("If they were unrelated", percent(r.unrelated))
    FotKeyValueRow("Worst of ${r.days} days", percent(r.worstDay))
    FotKeyValueRow("Closest pair", String.format(Locale.ROOT, "%s and %s, %.2f", r.closest.first, r.closest.second, r.closest.third))
    r.holdings.forEach { h ->
        Column(Modifier.fillMaxWidth().testTag("portfolio_${h.symbol}"), verticalArrangement = Arrangement.spacedBy(tokens.space.space1)) {
            FotKeyValueRow(h.symbol, if (h.riskShare >= 0) "${percent(h.riskShare)} of the risk" else "Offsets others")
            FotMeter(h.riskShare.coerceIn(0.0, 1.0).toFloat())
            Text("Amount ${percent(h.weight)}. For an even risk ${percent(h.evenWeight)}.", style = tokens.type.caption, color = tokens.colors.textSecondary)
        }
    }
    Text("Past days, no promise. It opens and limits nothing.", style = tokens.type.caption, color = tokens.colors.textSecondary)
}
