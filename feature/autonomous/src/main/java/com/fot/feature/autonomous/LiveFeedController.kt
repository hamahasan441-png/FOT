package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.marketdata.ProviderResult
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.LiveFeedRunner
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.marketdata.live.LiveFeedStore
import com.fot.core.p23.marketdata.live.LiveMarketFeed
import com.fot.core.p23.marketdata.live.LiveSeriesId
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
) {
    private val provider by lazy { BinanceSpotProvider(transport()) }
    private val runner by lazy {
        val feed = LiveMarketFeed(provider)
        LiveFeedRunner(feed) { states -> publish { terminal.publishLive(states, feed.clockOffsetMs) } }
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
            terminal.instruments.any { it.symbol == wanted } -> message = "$wanted is the name of a demo instrument."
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
    }

    private fun change(next: LiveFeedSettings) {
        message = if (terminal.updateLiveSettings(next)) null else "The change could not be saved."
        follow(terminal.liveWanted())
    }
}
