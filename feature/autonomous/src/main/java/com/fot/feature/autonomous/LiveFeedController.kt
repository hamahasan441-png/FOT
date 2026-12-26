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
import com.fot.core.p23.marketdata.live.BridgeListing
import com.fot.core.p23.marketdata.live.BridgeStatus
import com.fot.core.p23.marketdata.live.ExchangeListing
import com.fot.core.p23.marketdata.live.JForexBridgeSource
import com.fot.core.p23.marketdata.live.LiveBarSource
import com.fot.core.p23.marketdata.live.LiveFeedRunner
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.marketdata.live.LiveFeedStore
import com.fot.core.p23.marketdata.live.LiveMarketFeed
import com.fot.core.p23.marketdata.live.LiveOffer
import com.fot.core.p23.marketdata.live.LiveSeriesId
import com.fot.core.p23.marketdata.live.LiveSeriesState
import com.fot.core.p23.marketdata.live.LiveSources
import com.fot.core.p23.marketdata.live.LoopbackTransport
import com.fot.feature.workspace.terminal.TerminalController
import kotlin.concurrent.thread

/**
 * The owner's switches for live market data (Phase 04). A feed runs only while its switches are on and the app is on
 * the screen, and it follows only the instruments the panes show. The exchange and the JForex bridge have a feed each,
 * so a fault or a pause of one never holds the other back.
 */
class LiveFeedController internal constructor(
    private val terminal: TerminalController,
    transport: () -> DownloadTransport,
    private val publish: (() -> Unit) -> Unit,
    /** Called on the main thread after new states reached the charts. */
    private val onStates: (List<LiveSeriesState>) -> Unit = {},
    bridgeTransport: () -> DownloadTransport = { LoopbackTransport() },
    /** Where the SDK of the bank is kept inside FOT, or null when nothing is stored. */
    jforexDir: java.io.File? = null,
    sdkTransport: () -> DownloadTransport = transport,
    jforexHooks: JForexInApp.Hooks = JForexInApp.Hooks(),
) {
    val inApp = JForexInApp(jforexDir, sdkTransport, publish, jforexHooks)
    private val loopback by lazy(bridgeTransport)

    internal val provider by lazy { BinanceSpotProvider(transport()) }
    internal val bridge by lazy {
        JForexBridgeSource(DownloadTransport { (if (settings.inApp) inApp.transport else loopback).execute(it) }) {
            if (settings.inApp) JForexBridgeSource.IN_APP_CODE else settings.pairingCode
        }
    }

    /** One source with its own thread. */
    private inner class Line(val source: () -> LiveBarSource, val on: () -> Boolean, val mine: (Instrument) -> Boolean) {
        private val runner by lazy {
            val feed = LiveMarketFeed(source())
            LiveFeedRunner(feed) { states -> publish { received(states, feed.clockOffsetMs) } }
        }
        private var started = false

        fun follow(wanted: Set<LiveSeriesId>) {
            val run = visible && on()
            if (run) {
                runner.watch(wanted.filterTo(LinkedHashSet()) { mine(it.instrument) }, setOfNotNull(terminal.liveOnChart()?.takeIf { mine(it.instrument) }))
                runner.start()
            } else if (started) {
                runner.stop()
            }
            started = run
        }
    }
    private val lines = listOf(
        Line({ provider }, { settings.active }) { !LiveSources.isJForex(it) },
        Line({ bridge }, { settings.bridgeActive }, LiveSources::isJForex),
    )

    /** Hands new states to the charts first and then to everything that follows them. Main thread. */
    fun received(states: List<LiveSeriesState>, clockOffsetMs: Long?) {
        terminal.publishLive(states, clockOffsetMs)
        onStates(states)
    }

    private var visible = false

    val settings: LiveFeedSettings get() = terminal.liveSettings

    /** True while a new symbol is checked with the exchange. */
    var checking: Boolean by mutableStateOf(false)
        private set
    var message: String? by mutableStateOf(null)
        private set

    fun setTermsAccepted(accepted: Boolean) = change(settings.copy(termsAccepted = accepted))

    fun setEnabled(enabled: Boolean) = change(settings.copy(enabled = enabled))

    /** Says whether a paper order or position still needs the prices of a market. */
    internal var held: (String) -> Boolean = { false }

    fun remove(symbol: String) {
        if (held(symbol)) message = "$symbol has an open paper order or position. Close it first."
        else change(settings.copy(instruments = settings.instruments.filter { it.symbol != symbol }))
    }

    /** What the bridge said last, or null when nobody asked since the last change. */
    var bridgeStatus: ProviderResult<BridgeStatus>? by mutableStateOf(null)
        private set

    /** Pairs with the bridge and switches it on. An empty [code] keeps the known one. */
    fun connectBridge(code: String) {
        val given = code.trim().lowercase().ifEmpty { settings.pairingCode.orEmpty() }
        if (!JForexBridgeSource.CODE.matches(given)) { message = "The pairing code has 32 letters and digits. The bridge shows it when it starts."; return }
        change(settings.copy(bridge = true, pairingCode = given, inApp = false))
        checkBridge()
    }

    /** Logs in to Dukascopy inside FOT and switches its prices on. */
    fun loginInApp(user: String, password: String) = inApp.login(user, password) {
        bridgeStatus = null
        change(settings.copy(bridge = true, inApp = true))
        checkBridge()
        loadBankInstruments()
    }

    fun logoutInApp() {
        inApp.logout()
        bankInstruments = emptyList()
        disconnectBridge(forget = false)
    }

    /** Every instrument the bank offers to the account, read once after the login. */
    var bankInstruments: List<BridgeListing> by mutableStateOf(emptyList())
        private set

    fun loadBankInstruments() {
        if (!settings.bridgeActive) return
        thread(name = "fot-bank-instruments", isDaemon = true) {
            val got = runCatching { bridge.instruments() }.getOrNull()
            publish {
                when (got) {
                    is ProviderResult.Success -> bankInstruments = got.value
                    is ProviderResult.Failure -> message = got.message
                    null -> {}
                }
            }
        }
    }

    /** Every pair that the exchange trades, or empty before the owner asked for them. */
    var exchangeMarkets: List<ExchangeListing> by mutableStateOf(emptyList())
        private set

    fun loadExchangeMarkets() {
        if (checking || !settings.active) return
        checking = true
        message = null
        thread(name = "fot-exchange-markets", isDaemon = true) {
            val got = runCatching { provider.markets() }.getOrElse { ProviderResult.Failure("LIST_FAILED", "The list could not be read: ${it.javaClass.simpleName}.") }
            publish {
                checking = false
                when (got) {
                    is ProviderResult.Success -> exchangeMarkets = got.value
                    is ProviderResult.Failure -> message = got.message
                }
            }
        }
    }

    fun disconnectBridge(forget: Boolean) {
        bridgeStatus = null
        change(settings.copy(bridge = false, pairingCode = settings.pairingCode.takeUnless { forget }))
    }

    /** Asks the bridge how it is. */
    fun checkBridge() {
        if (checking || !settings.bridgeActive) return
        checking = true
        bridgeStatus = null
        thread(name = "fot-bridge-status", isDaemon = true) {
            val got = runCatching { bridge.status() }.getOrElse { ProviderResult.Failure("STATUS_FAILED", "The bridge could not be asked: ${it.javaClass.simpleName}.") }
            publish { checking = false; if (settings.bridgeActive) bridgeStatus = got }
        }
    }

    /** Asks the source whether it offers [symbol] and adds it. Needs the source to be on. */
    fun add(symbol: String, fromBridge: Boolean = false) {
        val name = symbol.trim()
        val wanted = if (fromBridge) JForexBridgeSource.PREFIX + name else name
        val source = if (fromBridge) bridge else provider
        when {
            checking -> return
            fromBridge && !settings.bridgeActive -> message = "Connect the bridge first."
            !fromBridge && !settings.active -> message = "Accept the terms and switch live data on first."
            settings.instruments.any { it.symbol == wanted } -> message = "$wanted is already in the list."
            terminal.instruments.any { it.id.value == wanted } -> message = "$wanted is the name of a demo instrument."
            settings.instruments.size >= LiveFeedStore.MAX_INSTRUMENTS -> message = "The list is full (${LiveFeedStore.MAX_INSTRUMENTS} symbols). Remove one first."
            else -> {
                checking = true
                message = null
                thread(name = "fot-live-symbol", isDaemon = true) {
                    val got = runCatching { source.lookup(name) }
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

    private fun sourceOf(instrument: Instrument): LiveBarSource = if (LiveSources.isJForex(instrument)) bridge else provider

    /** Asks the source of [instrument] for its time. Null while live data is off and without an answer. Not for the main thread. */
    internal fun askedNow(instrument: Instrument): Long? = if (!settings.activeFor(instrument)) null else sourceOf(instrument).let { s ->
        if (s.syncClock() is ProviderResult.Success) s.exchangeNowMs() else null
    }

    /** The best prices of [instrument] now. Not for the main thread. */
    internal fun offer(instrument: Instrument): ProviderResult<LiveOffer> =
        if (settings.activeFor(instrument)) sourceOf(instrument).offer(instrument) else ProviderResult.Failure("LIVE_DATA_OFF", "Live data is switched off.")

    /** The finished bars of [id] from [sinceMs] on. Waits for the exchange, so never call it on the main thread. */
    internal fun barsSince(id: LiveSeriesId, sinceMs: Long, maxBars: Int): ProviderResult<List<Candle>> =
        if (settings.activeFor(id.instrument)) sourceOf(id.instrument).barsSince(id.instrument, id.timeframe, sinceMs, maxBars)
        else ProviderResult.Failure("LIVE_DATA_OFF", "Live data is switched off.")

    /** The last [count] finished bars of [instrument] at [asOfMs], or now. Waits for the exchange, so never call it on the main thread. */
    internal fun lastBars(instrument: Instrument, timeframe: Timeframe, count: Int, asOfMs: Long?): ProviderResult<List<Candle>> =
        if (settings.activeFor(instrument)) sourceOf(instrument).lastBars(instrument, timeframe, count, asOfMs)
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
        lines.forEach { it.follow(wanted) }
        if (visible && settings.active) renewContracts()
    }

    private var contractsAfterMs = 0L

    /** Reads the contract again of symbols that were added before FOT kept their amounts, or a month ago. */
    private fun renewContracts() {
        val now = provider.exchangeNowMs()
        val old = settings.instruments.filter { !LiveSources.isJForex(it) && (it.lot?.readAtMs ?: 0L) < now - CONTRACT_AGE_MS }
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
