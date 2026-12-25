package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotInlineLoading
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.layout.LayoutStore
import com.fot.core.p23.marketdata.catalog.ChartDatasets
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.feature.workspace.terminal.TerminalController

/**
 * What the chart opens with on a new phone. Made-up prices appear only after the owner asked for them. A phone that
 * used an earlier version keeps what it had.
 */
class FirstMarket(private val store: LayoutStore, private val terminal: TerminalController, private val live: LiveFeedController, newInstall: Boolean) {
    private var demoAllowed: Boolean by mutableStateOf(store.section(SECTION)?.get(DEMO)?.toBooleanStrictOrNull() ?: !newInstall)

    /** The market that opens as soon as the exchange confirmed it. */
    private var wanted: String? by mutableStateOf(null)

    init { if (newInstall && store.section(SECTION) == null) save(false) }

    /** True while the active chart would show made-up prices that nobody asked for. */
    val needed: Boolean get() = !demoAllowed && terminal.state.activePane().let { !terminal.isLive(it) && ChartDatasets.datasetId(it.instrumentId) == null }

    val opening: Boolean get() = wanted != null && live.checking
    val problem: String? get() = live.message.takeIf { wanted != null && !live.checking && live.settings.instruments.none { i -> i.symbol == wanted } }

    /** The owner accepted the terms of the exchange with this step. The market is asked for and then shown. */
    fun openLive(symbol: String) {
        live.setTermsAccepted(true)
        live.setEnabled(true)
        wanted = symbol
        if (live.settings.instruments.none { it.symbol == symbol }) live.add(symbol)
        show()
    }

    /** Shows the wanted market once it is in the list. */
    fun show() {
        val symbol = wanted ?: return
        if (live.settings.instruments.any { it.symbol == symbol }) { live.openOnChart(symbol); wanted = null }
    }

    fun useDemo() { demoAllowed = true; save(true) }

    private fun save(demo: Boolean) { store.putSection(SECTION, mapOf(DEMO to demo.toString())) }

    companion object {
        const val SECTION = "first_market"
        private const val DEMO = "demo"
        val SYMBOLS = listOf("BTCUSDT", "ETHUSDT", "PAXGUSDT")
    }
}

/** Shown in place of the chart until it has a market. */
@Composable
fun FirstMarketScreen(first: FirstMarket, live: LiveFeedController, onImport: () -> Unit) {
    val t = FotTheme.tokens
    val links = LocalUriHandler.current
    var symbol by rememberSaveable { mutableStateOf(FirstMarket.SYMBOLS.first()) }
    LaunchedEffect(live.settings.instruments) { first.show() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(t.space.space4).testTag("first_market"), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = t.fx.size.stageMaxWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space3)) {
            FotText("Choose a market", style = t.type.title, modifier = Modifier.semantics { heading() })
            FotText("Live prices come from Binance, without an account or a key. PAXG is a token that follows the price of gold.", style = t.type.body, color = t.colors.textSecondary)
            QuantActionRow { FirstMarket.SYMBOLS.forEach { s -> FotFilterChip(s, symbol == s, { symbol = s }, testTag = "first_market_$s") } }
            if (first.opening) FotInlineLoading(label = "Asking the exchange", modifier = Modifier.testTag("first_market_opening"))
            else FotButton("Accept the Binance terms and open $symbol", onClick = { first.openLive(symbol) }, modifier = Modifier.fillMaxWidth(), testTag = "first_market_live")
            first.problem?.let { FotNotice(it, tone = t.colors.warning, testTag = "first_market_problem") }
            FotButton("Read the terms", onClick = { runCatching { links.openUri(BinanceSpotProvider.TERMS_URL) } }, variant = FotButtonVariant.GHOST, testTag = "first_market_terms")
            FotButton("Import a file with prices", onClick = onImport, variant = FotButtonVariant.SECONDARY, modifier = Modifier.fillMaxWidth(), testTag = "first_market_import")
            FotButton("Look around with made-up prices", onClick = first::useDemo, variant = FotButtonVariant.SECONDARY, modifier = Modifier.fillMaxWidth(), testTag = "first_market_demo")
            FotText("Made-up prices are always marked as synthetic. Nothing that is tested on them says anything about a real market.", style = t.type.caption, color = t.colors.textMuted)
        }
    }
}
