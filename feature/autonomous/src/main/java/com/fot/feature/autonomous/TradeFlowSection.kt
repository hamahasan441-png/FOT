package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.LifecycleStartEffect
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotInlineLoading
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.Instrument
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.BinanceStream
import com.fot.core.p23.marketdata.live.LiveSeriesId
import com.fot.core.p23.marketdata.live.TradeFlow
import com.fot.core.p23.marketdata.live.TradeTape
import com.fot.core.p23.marketdata.live.depth
import com.fot.core.p23.quant.DomAnalytics
import com.fot.core.p23.quant.ReplayStepReport
import com.fot.feature.workspace.terminal.TradesOnChart
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Single trades and the order book of the live market on the chart (Phase 04). The screen loads them only after
 * the owner asked for them and only while it is visible. Master AI can also read them once for a question.
 */
class TradeFlowController internal constructor(
    /** The live market on the chart, or null when the chart shows something else. */
    val market: () -> LiveSeriesId?,
    private val provider: () -> BinanceSpotProvider,
    private val publish: (() -> Unit) -> Unit,
    private val everyMs: Long = 5_000L,
    /** The stream of the exchange, or null to ask for everything. */
    private val openStream: ((Instrument) -> BinanceStream)? = null,
) : TradesOnChart {
    override var on: Boolean by mutableStateOf(false)
        private set
    var loading: Boolean by mutableStateOf(false)
        private set
    override var message: String? by mutableStateOf(null)
        private set
    override val offered: Boolean get() = market() != null
    private var newest: TradeFlow? by mutableStateOf(null)
    private var newestAt = 0L

    /** The trades of the market on the chart, or null. */
    val flow: TradeFlow? get() = newest?.takeIf { on && market()?.instrument == it.instrument }

    /** One market that is followed. Its thread ends when [over] opens. */
    private class Turn(val id: LiveSeriesId) { val over = CountDownLatch(1) }
    private var turn: Turn? = null
    /** How many screens show the trades now. */
    private var viewers = 0

    private val lock = Any()
    private var tape: TradeTape? = null
    private var last: Pair<TradeFlow, Long>? = null

    override fun switch(wanted: Boolean) { on = wanted; follow() }

    override fun shown(isVisible: Boolean) { viewers = maxOf(0, viewers + if (isVisible) 1 else -1); follow() }

    /** Called on the main thread when the market, the switch or the visibility changed. */
    override fun follow() {
        val id = if (on && viewers > 0) market() else null
        if (turn?.id == id) return
        turn?.over?.countDown()
        message = null
        loading = id != null
        dropOld()
        turn = id?.let(::Turn)?.also { t -> thread(name = "fot-trades", isDaemon = true) { run(t) } }
    }

    private fun run(t: Turn) {
        try { follow(t) } finally { synchronized(lock) { tape?.pause() } }
    }

    private fun follow(t: Turn) {
        do {
            val got = runCatching { read(t.id, listening = true) }.getOrElse { ProviderResult.Failure("TRADES_FAILED", "The trades could not be read: ${it.javaClass.simpleName}.") }
            publish {
                if (turn === t) {
                    loading = false
                    when (got) {
                        is ProviderResult.Success -> { newest = got.value; newestAt = System.nanoTime(); message = null }
                        is ProviderResult.Failure -> { message = got.message; dropOld() }
                    }
                }
            }
            val wait = when (got) {
                is ProviderResult.Success -> if (got.value.streamed) minOf(everyMs, STREAM_MS) else everyMs
                is ProviderResult.Failure -> if (got.isTransient) maxOf(got.retryAfterMs ?: 0L, RETRY_MS) else return
            }
        } while (!t.over.await(wait, TimeUnit.MILLISECONDS))
    }

    /** Trades that nobody renewed are not shown as the present. */
    private fun dropOld() { if (System.nanoTime() - newestAt > OLD_NS) newest = null }

    /** The trades of the market on the chart. It can wait for the network, so never call it on the main thread. */
    fun read(): ProviderResult<TradeFlow> = market()?.let { read(it, listening = false) } ?: NO_MARKET

    private fun read(id: LiveSeriesId, listening: Boolean): ProviderResult<TradeFlow> = synchronized(lock) {
        val t = tape?.takeIf { it.instrument == id.instrument && it.wanted == id.timeframe } ?: TradeTape(provider(), id.instrument, id.timeframe, openStream = openStream).also { tape?.pause(); tape = it; last = null }
        last?.takeIf { System.nanoTime() - it.second < FRESH_NS }?.let { return ProviderResult.Success(it.first) }
        t.step(listening).also { if (it is ProviderResult.Success) last = it.value to System.nanoTime() }
    }

    @Volatile private var book: Triple<Instrument, DomAnalytics, Long>? = null

    /** The order book of the market on the chart now. It waits for the network, so never call it on the main thread. */
    fun book(): ProviderResult<DomAnalytics> {
        val instrument = market()?.instrument ?: return NO_MARKET
        book?.takeIf { it.first == instrument && System.nanoTime() - it.third < FRESH_NS }?.let { return ProviderResult.Success(it.second) }
        return provider().depth(instrument).also { if (it is ProviderResult.Success) book = Triple(instrument, it.value, System.nanoTime()) }
    }

    private companion object {
        const val RETRY_MS = 15_000L
        /** The stream needs no request, so its trades are shown more often. */
        const val STREAM_MS = 2_000L
        const val FRESH_NS = 1_500_000_000L
        const val OLD_NS = 60_000_000_000L
        val NO_MARKET = ProviderResult.Failure("NO_LIVE_MARKET", "Single trades and the order book come only from a live crypto market on the chart, in the present.")
    }
}

/** This step with the real trades in place of what the candles tell. The strategy keeps to the candles. */
internal fun ReplayStepReport.with(flow: TradeFlow): ReplayStepReport =
    copy(footprint = flow.footprint, orderFlow = flow.orderFlow, bigTrade = flow.bigTrade, dom = flow.dom, heatmap = flow.heatmap, timeSales = flow.timeSales)

/** The switch for single trades above the panels that can use them. */
@Composable
internal fun TradeFlowStrip(trades: TradeFlowController) {
    val tokens = FotTheme.tokens
    val market = trades.market()
    LifecycleStartEffect(trades) {
        trades.shown(true)
        onStopOrDispose { trades.shown(false) }
    }
    LaunchedEffect(trades, market) { trades.follow() }
    Column(Modifier.fillMaxWidth().padding(tokens.space.space3).testTag("trade_flow"), verticalArrangement = Arrangement.spacedBy(tokens.space.space2)) {
        if (market == null) {
            Text("Single trades and the order book are there for live crypto markets.", style = tokens.type.caption, color = tokens.colors.textSecondary)
            return@Column
        }
        FotFilterChip(text = "Single trades and order book", selected = trades.on, onClick = { trades.switch(!trades.on) }, testTag = "trade_flow_switch")
        if (trades.loading) FotInlineLoading(label = "Loading the trades of ${market.instrument.symbol}", modifier = Modifier.testTag("trade_flow_loading"))
        trades.message?.let { FotNoticeStrip(text = it, tone = FotTone.WARNING, modifier = Modifier.testTag("trade_flow_message")) }
        trades.flow?.let { f ->
            val bars = if (f.timeframe == market.timeframe) "" else " A ${market.timeframe.label} bar holds too many trades, so these are bars of ${f.timeframe.label}."
            Text("${f.trades} trades since ${fmtTime(f.sinceMs)}${if (f.streamed) ", by the live stream" else ""}.$bars ${TradeFlow.PREDICTION_TEST}", Modifier.testTag("trade_flow_state"), style = tokens.type.caption, color = tokens.colors.textSecondary)
        }
    }
}
