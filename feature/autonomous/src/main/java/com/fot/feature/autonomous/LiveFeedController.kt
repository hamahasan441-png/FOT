package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.Candle
import com.fot.core.model.Instrument
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.LiveFeedRunner
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.marketdata.live.LiveFeedStore
import com.fot.core.p23.marketdata.live.LiveMarketFeed
import com.fot.core.p23.marketdata.live.LiveSeriesId
import com.fot.core.p23.marketdata.live.LiveSeriesState
import com.fot.feature.workspace.terminal.TerminalController
import kotlin.concurrent.thread

/**
 * The owner's switches for live market data (Phase 04). The feed runs only while both switches are
 * on and the app is on the screen, and it follows only the instruments the panes show.
 */
class LiveFeedController internal constructor(
    private val terminal: TerminalController,
    transport: () -> DownloadTransport,
    private val publish: (() -> Unit) -> Unit,
    /** Called on the main thread after new states reached the charts. */
    private val onStates: (List<LiveSeriesState>) -> Unit = {},
) {
    internal val provider by lazy { BinanceSpotProvider(transport()) }
    private val runner by lazy {
        val feed = LiveMarketFeed(provider)
        LiveFeedRunner(feed) { states ->
            publish { received(states, feed.clockOffsetMs) }
        }
    }
    /** Hands new states to the charts first and then to everything that follows them. Main thread. */
    fun received(states: List<LiveSeriesState>, clockOffsetMs: Long?) {
        terminal.publishLive(states, clockOffsetMs)
        onStates(states)
    }

    private var visible = false
    private var started = false

    val settings: LiveFeedSettings get() = terminal.liveSettings

    /** True while a new symbol is checked with the exchange. */
    var checking: Boolean by mutableStateOf(false)
        private set
    var message: String? by mutableStateOf(null)
        private set

    fun setTermsAccepted(accepted: Boolean) = change(settings.copy(termsAccepted = accepted))

    fun setEnabled(enabled: Boolean) = change(settings.copy(enabled = enabled))

    fun remove(symbol: String) = change(settings.copy(instruments = settings.instruments.filter { it.symbol != symbol }))

    /** Asks the exchange whether it trades [symbol] and adds it. Needs live data to be on. */
    fun add(symbol: String) {
        val wanted = symbol.trim()
        when {
            checking -> return
            !settings.active -> message = "Accept the terms and switch live data on first."
            settings.instruments.any { it.symbol == wanted } -> message = "$wanted is already in the list."
            terminal.instruments.any { it.id.value == wanted } -> message = "$wanted is the name of a demo instrument."
            settings.instruments.size >= LiveFeedStore.MAX_INSTRUMENTS -> message = "The list is full (${LiveFeedStore.MAX_INSTRUMENTS} symbols). Remove one first."
            else -> {
                checking = true
                message = null
                thread(name = "fot-live-symbol", isDaemon = true) {
                    val got = runCatching { provider.lookup(wanted) }
                        .getOrElse { ProviderResult.Failure("LOOKUP_FAILED", "The symbol could not be checked: ${it.javaClass.simpleName}.") }
                    publish {
                        checking = false
                        when (got) {
                            is ProviderResult.Failure -> message = got.message
                            is ProviderResult.Success -> {
                                change(settings.copy(instruments = settings.instruments + got.value))
                                if (message == null) message = "Added ${got.value.displayName}."
                            }
                        }
                    }
                }
            }
        }
    }

    /** The finished bars of [id] from [sinceMs] on. Waits for the exchange, so never call it on the main thread. */
    internal fun barsSince(id: LiveSeriesId, sinceMs: Long, maxBars: Int): ProviderResult<List<Candle>> =
        if (settings.active) provider.barsSince(id.instrument, id.timeframe, sinceMs, maxBars)
        else ProviderResult.Failure("LIVE_DATA_OFF", "Live data is switched off.")

    /** The last [count] finished bars of [instrument] at [asOfMs], or now. Waits for the exchange, so never call it on the main thread. */
    internal fun lastBars(instrument: Instrument, timeframe: Timeframe, count: Int, asOfMs: Long?): ProviderResult<List<Candle>> =
        if (settings.active) provider.lastBars(instrument, timeframe, count, asOfMs)
        else ProviderResult.Failure("LIVE_DATA_OFF", "Live data is switched off.")

    /** Shows [symbol] in the active chart pane. */
    fun openOnChart(symbol: String) {
        terminal.exitReplay()
        terminal.updateActivePane(instrumentId = symbol)
    }

    fun appVisible(isVisible: Boolean) {
        visible = isVisible
        follow(terminal.liveWanted())
    }

    /** Called whenever the panes or the switches changed. */
    fun follow(wanted: Set<LiveSeriesId>) {
        val run = visible && settings.active
        if (run) {
            runner.watch(wanted)
            runner.start()
        } else if (started) {
            runner.stop()
        }
        started = run
        if (run) renewContracts()
    }

    private var contractsAfterMs = 0L

    /** Reads the contract again of symbols that were added before FOT kept their amounts, or a month ago. */
    private fun renewContracts() {
        val now = provider.exchangeNowMs()
        val old = settings.instruments.filter { (it.lot?.readAtMs ?: 0L) < now - CONTRACT_AGE_MS }
        if (old.isEmpty() || now < contractsAfterMs) return
        contractsAfterMs = now + CONTRACT_PAUSE_MS
        thread(name = "fot-live-contracts", isDaemon = true) {
            val read = old.mapNotNull { i -> (runCatching { provider.lookup(i.symbol) }.getOrNull() as? ProviderResult.Success)?.value?.takeIf { it.lot != null } }.associateBy { it.symbol }
            if (read.isNotEmpty()) publish {
                terminal.updateLiveSettings(settings.copy(instruments = settings.instruments.map { read[it.symbol] ?: it }))
                follow(terminal.liveWanted())
            }
        }
    }

    private fun change(next: LiveFeedSettings) {
        message = if (terminal.updateLiveSettings(next)) null else "The change could not be saved."
        follow(terminal.liveWanted())
    }

    private companion object {
        const val CONTRACT_AGE_MS = 30L * 24 * 60 * 60_000
        const val CONTRACT_PAUSE_MS = 10L * 60_000
    }
}
