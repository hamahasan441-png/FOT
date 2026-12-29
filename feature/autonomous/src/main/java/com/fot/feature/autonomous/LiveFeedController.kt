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
import com.fot.core.p23.marketdata.live.Broker
import com.fot.core.p23.marketdata.live.BrokerPair
import com.fot.core.p23.marketdata.live.Brokers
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
import com.fot.core.p23.marketdata.live.checkedBankState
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

    internal val provider by lazy { BinanceSpotProvider(transport(), terminal::phoneNowMs) }
    internal val bridge by lazy {
        JForexBridgeSource(DownloadTransport { (if (settings.inApp) inApp.transport else loopback).execute(it) }) {
            if (settings.inApp) JForexBridgeSource.IN_APP_CODE else settings.pairingCode
        }
    }

    /** One source with its own thread. */
    private inner class Line(val source: () -> LiveBarSource, val on: () -> Boolean, val mine: (Instrument) -> Boolean) {
        private var runner: LiveFeedRunner? = null
        private var generation = 0

        fun reset() {
            generation++
            runner?.stop()
            runner = null
        }

        private fun createRunner(): LiveFeedRunner {
            val current = generation
            val feed = LiveMarketFeed(source())
            return LiveFeedRunner(feed) { states ->
                publish { if (current == generation) received(states, feed.clockOffsetMs) }
            }
        }

        fun follow(wanted: Set<LiveSeriesId>) {
            if (visible && on()) {
                val reader = runner ?: createRunner().also { runner = it }
                reader.watch(wanted.filterTo(LinkedHashSet()) { mine(it.instrument) }, setOfNotNull(terminal.liveOnChart()?.takeIf { mine(it.instrument) }))
                reader.start()
            } else runner?.stop()
        }
    }

    private val bankLine = Line({ bridge }, {
        settings.bridgeActive && (!settings.inApp || inApp.phase == JForexInApp.Phase.LoggedIn)
    }, LiveSources::isJForex)
    private val lines = listOf(Line({ provider }, { settings.active }) { !LiveSources.isJForex(it) }, bankLine)

    /** Hands new states to the charts first and then to everything that follows them. Main thread. */
    fun received(states: List<LiveSeriesState>, clockOffsetMs: Long?) {
        terminal.publishLive(states, clockOffsetMs)
        onStates(states.filter { !LiveSources.isJForex(it.id.instrument) || (it.bankHealth != null && it.checkedBankState().snapshot.isLive) })
    }

    private var visible = false

    val settings: LiveFeedSettings get() = terminal.liveSettings

    /** True while a new symbol is checked with the exchange. */
    var checking: Boolean by mutableStateOf(false)
        private set
    /** The newest word to the owner. The terminal holds it, so the watchlist shows it as well. */
    var message: String?
        get() = terminal.liveMessage
        private set(value) { terminal.liveMessage = value }

    init {
        terminal.openPair = { broker, symbol -> openPair(broker, symbol) }
        terminal.askPairs = { askPairs() }
    }

    private var pairsAfterMs = 0L

    /** Reads the lists of the connected brokers that are not known yet, at most every few minutes. Started by a screen that shows them. */
    private fun askPairs() {
        val now = System.currentTimeMillis()
        if (now < pairsAfterMs) return
        pairsAfterMs = now + PAIRS_PAUSE_MS
        if (settings.active && exchangeMarkets.isEmpty()) loadExchangeMarkets()
        if (settings.bridgeActive && bankInstruments.isEmpty() && (!settings.inApp || inApp.phase == JForexInApp.Phase.LoggedIn)) loadBankInstruments()
    }

    fun setAutoHistory(on: Boolean) = change(settings.copy(autoHistory = on))

    /** Called on the main thread when [Broker] can give past bars: after the login to Dukascopy and after Binance was switched on. */
    internal var onSourceReady: (Broker) -> Unit = {}

    /** True when [broker] can give past bars now. The in-app login is not kept over a restart of the app, so its state counts, not the switch. */
    internal fun historyReady(broker: Broker): Boolean = when (broker) {
        Broker.DUKASCOPY -> settings.bridgeActive && (if (settings.inApp) inApp.phase == JForexInApp.Phase.LoggedIn else (bridgeStatus as? ProviderResult.Success)?.value?.connected == true)
        Broker.BINANCE -> settings.active
        Broker.RITHMIC -> false
    }

    internal fun historySource(broker: Broker): LiveBarSource = if (broker == Broker.DUKASCOPY) bridge else provider

    /** The pairs that each broker said it offers, for [AutoHistory]. Empty before a connection. */
    internal fun offered(): Map<Broker, Collection<String>> = mapOf(Broker.DUKASCOPY to bankInstruments.map { it.symbol }, Broker.BINANCE to exchangeMarkets.map { it.symbol })

    fun setTermsAccepted(accepted: Boolean) = switchExchange(settings.copy(termsAccepted = accepted))

    fun setEnabled(enabled: Boolean) = switchExchange(settings.copy(enabled = enabled))

    /** Right after the exchange was switched on, its pairs are read, and its main ones open when the owner has none. */
    private fun switchExchange(next: LiveFeedSettings) {
        val was = settings.active
        change(next)
        if (!was && settings.active) { loadExchangeMarkets(start = true); onSourceReady(Broker.BINANCE) }
        if (!settings.active) { exchangeMarkets = emptyList(); terminal.publishBrokerPairs(Broker.BINANCE, emptyList()) }
    }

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
        resetBankSession()
        change(settings.copy(bridge = true, pairingCode = given, inApp = false))
        checkBridge()
    }

    /** Logs in to Dukascopy inside FOT, switches its prices on, reads its instruments and opens the main ones. */
    fun loginInApp(user: String, password: String) = inApp.login(user, password) {
        resetBankSession()
        change(settings.copy(bridge = true, inApp = true))
        checkBridge()
        loadBankInstruments(start = true)
        onSourceReady(Broker.DUKASCOPY)
    }

    fun logoutInApp() {
        inApp.logout()
        bankInstruments = emptyList()
        disconnectBridge(forget = false)
    }

    /** Every instrument the bank offers to the account, read once after the login. */
    var bankInstruments: List<BridgeListing> by mutableStateOf(emptyList())
        private set
    private var loadingBank = false
    @Volatile private var bankSession = 0L
    private var checkingBank = false

    /** Late results must not populate a different account, even after a rapid reconnect. */
    private fun resetBankSession() {
        bankSession++
        bankLine.reset()
        terminal.clearBankFeed()
        loadingBank = false
        if (checkingBank) checking = false
        checkingBank = false
        bridgeStatus = null
        bankInstruments = emptyList()
        terminal.publishBrokerPairs(Broker.DUKASCOPY, emptyList())
    }

    /** Reads every instrument of the bank. With [start], the main pairs are added and shown when the owner has none of the bank. */
    fun loadBankInstruments(start: Boolean = false) {
        if (!settings.bridgeActive || loadingBank) return
        val session = bankSession
        loadingBank = true
        thread(name = "fot-bank-instruments", isDaemon = true) {
            fun read() = runCatching { bridge.instruments() }.getOrElse { ProviderResult.Failure("LIST_FAILED", "The instruments of Dukascopy could not be read: ${it.javaClass.simpleName}.") }
            var got = read()
            // The account can come online before its price service. Respect any server backoff.
            fun waiting(result: ProviderResult<List<BridgeListing>>) = when (result) {
                is ProviderResult.Success -> result.value.isEmpty()
                is ProviderResult.Failure -> result.isTransient && result.retryAfterMs == null && result.code in setOf("NOT_CONNECTED", "NO_ANSWER", "SLOW_ANSWER")
            }
            var tries = 1
            while (tries < EMPTY_LIST_TRIES && waiting(got)) {
                Thread.sleep(EMPTY_LIST_PAUSE_MS)
                if (session != bankSession) return@thread
                got = read()
                tries++
            }
            if (got is ProviderResult.Success && got.value.isEmpty()) got = ProviderResult.Failure("NO_INSTRUMENTS", "Dukascopy gave no instrument for this account yet. Tap Check again in a minute.")
            publish {
                if (session != bankSession) return@publish
                loadingBank = false
                when (got) {
                    is ProviderResult.Success -> {
                        bankInstruments = got.value
                        terminal.publishBrokerPairs(Broker.DUKASCOPY, got.value.map { BrokerPair(it.symbol, it.name, it.type) })
                        if (start) startPairs(Broker.DUKASCOPY, got.value.map { it.symbol })
                    }
                    is ProviderResult.Failure -> message = "The instruments of Dukascopy could not be read: ${got.message}"
                }
            }
        }
    }

    /**
     * Right after a connection. When the owner follows no market of [broker] yet, its main pairs among [offered] are added;
     * the first one goes on the chart when the chart shows made-up prices. So live prices are on the screen without a step.
     */
    private fun startPairs(broker: Broker, offered: Collection<String>) {
        if (!connected(broker)) return
        val mine = settings.instruments.filter { Brokers.of(it) == broker }
        if (mine.isNotEmpty()) { showIfDemo(mine.first()); return }
        val wanted = Brokers.starters(broker, offered)
        if (wanted.isEmpty()) return
        val source: LiveBarSource = if (broker == Broker.DUKASCOPY) bridge else provider
        val session = bankSession
        thread(name = "fot-start-pairs", isDaemon = true) {
            val got = wanted.map { runCatching { source.lookup(it) }.getOrElse { e -> ProviderResult.Failure("LOOKUP_FAILED", "$it could not be checked: ${e.javaClass.simpleName}.") } }
            publish {
                if (!connected(broker) || (broker == Broker.DUKASCOPY && session != bankSession)) return@publish
                val found = got.mapNotNull { (it as? ProviderResult.Success)?.value }
                val room = (LiveFeedStore.MAX_INSTRUMENTS - settings.instruments.size).coerceAtLeast(0)
                val added = found.filter { i -> settings.instruments.none { it.id == i.id } }.take(room)
                if (added.isEmpty()) {
                    message = (got.firstOrNull { it is ProviderResult.Failure } as? ProviderResult.Failure)?.let { "The main pairs of ${broker.label} could not be added: ${it.message}" }
                        ?: if (room == 0) "The list is full (${LiveFeedStore.MAX_INSTRUMENTS} symbols), so no pair of ${broker.label} was added." else null
                    return@publish
                }
                change(settings.copy(instruments = settings.instruments + added))
                message = "Added ${added.joinToString { Brokers.symbolAt(it) }} of ${broker.label}. Every other pair is in the watchlist of the chart."
                showIfDemo(added.first())
            }
        }
    }

    private fun connected(broker: Broker): Boolean = when (broker) {
        Broker.DUKASCOPY -> settings.bridgeActive
        Broker.BINANCE -> settings.active
        Broker.RITHMIC -> false
    }

    /** Shows [instrument] when the active pane shows made-up prices. A market, a dataset or a replay that the owner chose stays. */
    private fun showIfDemo(instrument: Instrument) {
        val pane = terminal.state.activePane()
        if (terminal.state.replayAsOfMs == null && !terminal.isDataset(pane) && terminal.instrumentFor(pane).demoOnly) openOnChart(instrument.symbol)
    }

    /**
     * Shows [symbol] of [broker] on the chart, from the full list of the broker. A pair that is not followed yet is checked
     * with the broker and added first; when the list is full, the oldest one that no pane shows and no paper order holds
     * makes room, and the owner is told which one.
     */
    fun openPair(broker: Broker, symbol: String) {
        val id = Brokers.idOf(broker, symbol)
        if (settings.instruments.any { it.id.value == id }) { openOnChart(id); return }
        if (!connected(broker)) { message = "${broker.label} is not connected. Connect it under Settings, Market data."; return }
        if (checking) { message = "FOT is still asking ${broker.label}. Tap $symbol again in a moment."; return }
        val spare = if (settings.instruments.size < LiveFeedStore.MAX_INSTRUMENTS) null else {
            val shown = terminal.state.panes.map { it.instrumentId }.toSet()
            settings.instruments.firstOrNull { it.id.value !in shown && !held(it.symbol) }
                ?: run { message = "The list is full (${LiveFeedStore.MAX_INSTRUMENTS} symbols), and each one is on a chart or held by a paper order. Remove one first."; return }
        }
        val source: LiveBarSource = if (broker == Broker.DUKASCOPY) bridge else provider
        checking = true
        message = null
        val session = bankSession
        checkingBank = broker == Broker.DUKASCOPY
        thread(name = "fot-open-pair", isDaemon = true) {
            val got = runCatching { source.lookup(symbol) }.getOrElse { ProviderResult.Failure("LOOKUP_FAILED", "$symbol could not be checked: ${it.javaClass.simpleName}.") }
            publish {
                if (broker == Broker.DUKASCOPY && session != bankSession) return@publish
                checkingBank = false
                checking = false
                when (got) {
                    is ProviderResult.Failure -> message = got.message
                    is ProviderResult.Success -> if (connected(broker)) {
                        change(settings.copy(instruments = settings.instruments.filter { it.id != spare?.id && it.id != got.value.id } + got.value))
                        openOnChart(got.value.symbol)
                        message = spare?.let { "${Brokers.symbolAt(it)} left the list to make room for $symbol." }
                    }
                }
            }
        }
    }

    /** Every pair that the exchange trades, or empty before the owner asked for them. */
    var exchangeMarkets: List<ExchangeListing> by mutableStateOf(emptyList())
        private set

    /** Reads every pair of the exchange. With [start], the main pairs are added and shown when the owner has none of the exchange. */
    fun loadExchangeMarkets(start: Boolean = false) {
        if (checking || !settings.active) return
        checking = true
        message = null
        thread(name = "fot-exchange-markets", isDaemon = true) {
            val got = runCatching { provider.markets() }.getOrElse { ProviderResult.Failure("LIST_FAILED", "The list could not be read: ${it.javaClass.simpleName}.") }
            publish {
                checking = false
                if (!settings.active) return@publish
                when (got) {
                    is ProviderResult.Success -> {
                        exchangeMarkets = got.value
                        terminal.publishBrokerPairs(Broker.BINANCE, got.value.map { BrokerPair(it.symbol, it.symbol, "Spot") })
                        if (start) startPairs(Broker.BINANCE, got.value.map { it.symbol })
                    }
                    is ProviderResult.Failure -> message = "The pairs of Binance could not be read: ${got.message}"
                }
            }
        }
    }

    fun disconnectBridge(forget: Boolean) {
        resetBankSession()
        change(settings.copy(bridge = false, pairingCode = settings.pairingCode.takeUnless { forget }))
    }

    /** Asks the bridge how it is. Once it is connected, its instruments are read, and the main ones open when the owner has none. */
    fun checkBridge() {
        if (checking || !settings.bridgeActive) return
        checking = true
        bridgeStatus = null
        val session = bankSession
        checkingBank = true
        thread(name = "fot-bridge-status", isDaemon = true) {
            val got = runCatching { bridge.status() }.getOrElse { ProviderResult.Failure("STATUS_FAILED", "The bridge could not be asked: ${it.javaClass.simpleName}.") }
            publish {
                if (session != bankSession) return@publish
                checkingBank = false
                checking = false
                if (!settings.bridgeActive) return@publish
                bridgeStatus = got
                val connected = (got as? ProviderResult.Success)?.value?.connected == true
                if (connected && bankInstruments.isEmpty()) loadBankInstruments(start = true)
                // The login inside FOT says so itself; the Termux bridge is ready once it answers that it is connected.
                if (connected && !settings.inApp) onSourceReady(Broker.DUKASCOPY)
            }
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
                val session = bankSession
                checkingBank = fromBridge
                thread(name = "fot-live-symbol", isDaemon = true) {
                    val got = runCatching { source.lookup(name) }
                        .getOrElse { ProviderResult.Failure("LOOKUP_FAILED", "The symbol could not be checked: ${it.javaClass.simpleName}.") }
                    publish {
                        if (fromBridge && session != bankSession) return@publish
                        checkingBank = false
                        checking = false
                        if (if (fromBridge) !settings.bridgeActive else !settings.active) return@publish
                        when (got) {
                            is ProviderResult.Failure -> message = got.message
                            is ProviderResult.Success -> {
                                if (settings.instruments.any { it.id == got.value.id } || settings.instruments.size >= LiveFeedStore.MAX_INSTRUMENTS) return@publish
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

    /** The source that gives the bars of [instrument]. */
    internal fun sourceFor(instrument: Instrument): LiveBarSource = sourceOf(instrument)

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

    /**
     * One page of the bars before [beforeMs], for a live chart that the owner scrolled back, as FoxTrader does: from the bank
     * after the login, or from Binance. The answer goes to the chart on the main thread.
     */
    internal fun loadOlder(instrument: Instrument, timeframe: Timeframe, beforeMs: Long) {
        thread(name = "fot-older-bars", isDaemon = true) {
            val got = runCatching { lastBars(instrument, timeframe, LiveSources.MAX_LIMIT - 1, beforeMs) }
                .getOrElse { ProviderResult.Failure("OLDER_BARS_FAILED", "Older bars could not be read: ${it.javaClass.simpleName}.") }
            publish {
                when (got) {
                    is ProviderResult.Success -> terminal.receiveOlder(instrument.id.value, timeframe, beforeMs, got.value)
                    is ProviderResult.Failure -> terminal.receiveOlder(instrument.id.value, timeframe, beforeMs, null, got.message)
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
        const val PAIRS_PAUSE_MS = 5L * 60_000
        const val EMPTY_LIST_TRIES = 5
        const val EMPTY_LIST_PAUSE_MS = 3_000L
    }
}
