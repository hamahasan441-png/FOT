package com.fot.core.p23.marketdata.live

import com.fot.core.marketdata.FeedIdentity
import com.fot.core.marketdata.HistoryRequest
import com.fot.core.marketdata.MarketDataEvent
import com.fot.core.marketdata.ProviderCapabilities
import com.fot.core.marketdata.ProviderResult
import com.fot.core.marketdata.VolumeSemantics
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.qx.mission.ResearchGoal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AutoHistoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val day = 86_400_000L
    private val now = 1_797_292_800_000L
    private val eur = Instrument(InstrumentId(JForexBridgeSource.PREFIX + "EURUSD"), JForexBridgeSource.PREFIX + "EURUSD", "EUR/USD, Dukascopy", AssetClass.FX, "USD", 5, 0.00001, demoOnly = false)
    private val all: (Broker) -> Boolean = { true }

    private class Bank : LiveBarSource {
        override val identity: FeedIdentity = JForexBridgeSource.IDENTITY
        override val clockOffsetMs: Long? = 0L
        override fun exchangeNowMs() = 0L
        override fun syncClock(): ProviderResult<Long> = ProviderResult.Success(0L)
        override fun lookup(symbol: String): ProviderResult<Instrument> = ProviderResult.Failure("UNUSED", "")
        override fun capabilities() = ProviderCapabilities(
            historicalOhlc = true, liveOhlc = true, ticks = false, bidAsk = true, spread = true,
            volumeSemantics = VolumeSemantics.QUOTED, marketSessions = false, tradingCalendar = false,
        )
        override fun loadHistory(request: HistoryRequest): ProviderResult<List<Candle>> = ProviderResult.Failure("UNUSED", "")
        override fun poll(request: HistoryRequest): ProviderResult<List<MarketDataEvent>> = ProviderResult.Failure("UNUSED", "")
        override fun bars(request: HistoryRequest): ProviderResult<LiveBars> {
            val step = request.timeframe.minutes * 60_000L
            val bars = generateSequence(request.sinceEpochMs!!) { it + step }.takeWhile { it + step <= request.asOfEpochMs!! }.take(request.limit)
                .map { Candle(it, 1.1, 1.2, 1.0, 1.15, 3.0) }.toList()
            return ProviderResult.Success(LiveBars(bars, null))
        }
    }

    /** Stores [days] of bars that end [endsAgo] before now. */
    private fun stored(catalog: FileDatasetCatalog, days: Int, endsAgo: Long = 0L, timeframe: Timeframe = Timeframe.H1): DatasetManifest {
        val to = now - endsAgo
        val got = BrokerHistory(catalog, tmp.newFolder(), { now }).save(Bank(), eur, timeframe, to - days * day, to) as BrokerHistory.Outcome.Saved
        return (got.result as ImportResult.Success).manifest
    }

    @Test fun `a stored history that is long and fresh enough is used`() {
        val catalog = FileDatasetCatalog(tmp.newFolder("catalog"))
        val kept = stored(catalog, 100)
        val plan = AutoHistory.plan(AutoHistory.Need("EURUSD", Timeframe.H1, 100), catalog.list(), all, now)
        assertEquals(AutoHistory.Plan.Stored(kept.datasetId, 99), plan)
        // Ninety percent is enough.
        assertTrue(AutoHistory.plan(AutoHistory.Need("EURUSD", Timeframe.H1, 110), catalog.list(), all, now) is AutoHistory.Plan.Stored)
    }

    @Test fun aLongStaleOrFutureSeriesDoesNotHideFreshCoverage() {
        val catalog = FileDatasetCatalog(tmp.newFolder())
        val fresh = stored(catalog, 40)
        stored(catalog, 60, endsAgo = 10 * day)
        val need = AutoHistory.Need("EURUSD", Timeframe.H1, 30)
        assertEquals(AutoHistory.Plan.Stored(fresh.datasetId, 39), AutoHistory.plan(need, catalog.list(), all, now))
        assertTrue(AutoHistory.plan(need, listOf(fresh), all, now - day) is AutoHistory.Plan.Fetch)
    }

    @Test fun `a short, an old or another kind of history is fetched again from the bank`() {
        val catalog = FileDatasetCatalog(tmp.newFolder("catalog"))
        stored(catalog, 30)
        val short = AutoHistory.plan(AutoHistory.Need("EURUSD", Timeframe.H1, 365), catalog.list(), all, now) as AutoHistory.Plan.Fetch
        assertEquals(Broker.DUKASCOPY, short.broker)
        assertEquals("EURUSD", short.symbol)
        assertEquals(now - 365 * day, short.fromMs)
        assertEquals(now, short.toMs)
        assertEquals(false, short.shortened)

        val old = FileDatasetCatalog(tmp.newFolder("old"))
        stored(old, 100, endsAgo = 10 * day)
        assertTrue(AutoHistory.plan(AutoHistory.Need("EURUSD", Timeframe.H1, 100), old.list(), all, now) is AutoHistory.Plan.Fetch)

        // Bars of four hours are not bars of one hour.
        val other = FileDatasetCatalog(tmp.newFolder("other"))
        stored(other, 100, timeframe = Timeframe.H4)
        assertTrue(AutoHistory.plan(AutoHistory.Need("EURUSD", Timeframe.H1, 100), other.list(), all, now) is AutoHistory.Plan.Fetch)
    }

    @Test fun `too many bars are shortened to what one dataset holds`() {
        val plan = AutoHistory.plan(AutoHistory.Need("EURUSD", Timeframe.M1, 365), emptyList(), all, now) as AutoHistory.Plan.Fetch
        assertEquals(173, plan.days)
        assertTrue(plan.shortened)
        assertTrue((plan.toMs - plan.fromMs) / 60_000L <= BrokerHistory.MAX_BARS)
        for (t in Timeframe.entries) assertTrue(t.name, AutoHistory.defaultDays(t).toLong() * 1_440 / t.minutes <= BrokerHistory.MAX_BARS)
    }

    @Test fun `each market has its source, and a source that is not connected says what to do`() {
        assertEquals(Broker.DUKASCOPY, AutoHistory.brokerFor("EURUSD"))
        assertEquals(Broker.DUKASCOPY, AutoHistory.brokerFor("XAUUSD"))
        assertEquals(Broker.BINANCE, AutoHistory.brokerFor("BTCUSDT"))
        assertNull(AutoHistory.brokerFor("BRENTCMDUSD"))
        assertEquals(Broker.DUKASCOPY, AutoHistory.brokerFor("BRENTCMDUSD", mapOf(Broker.DUKASCOPY to listOf("BRENTCMDUSD"))))

        val bank = AutoHistory.plan(AutoHistory.Need("XAUUSD", Timeframe.H1, 30), emptyList(), { it == Broker.BINANCE }, now) as AutoHistory.Plan.Blocked
        assertEquals(Broker.DUKASCOPY, bank.broker)
        assertTrue(bank.reason, bank.reason.contains("Log in to the Dukascopy demo"))
        val crypto = AutoHistory.plan(AutoHistory.Need("ETHUSDT", Timeframe.H1, 30), emptyList(), { false }, now) as AutoHistory.Plan.Blocked
        assertEquals(Broker.BINANCE, crypto.broker)
        val unknown = AutoHistory.plan(AutoHistory.Need("ZZZQQQ", Timeframe.H1, 30), emptyList(), all, now) as AutoHistory.Plan.Blocked
        assertNull(unknown.broker)
    }

    @Test fun `the market of an instruction becomes the symbol of its broker`() {
        fun symbol(text: String, offered: Map<Broker, Collection<String>> = emptyMap()): String? {
            val goal = ResearchGoal.parse(text)
            return AutoHistory.symbolFor(goal.symbols, goal::matches, offered)
        }
        assertEquals("XAUUSD", symbol("support and resistance of gold on 1h bars"))
        assertEquals("XAGUSD", symbol("trend of silver"))
        assertEquals("BTCUSDT", symbol("bitcoin trend, 4h"))
        assertEquals("BTCUSD", symbol("Deep research BTC/USD five years", mapOf(Broker.BINANCE to listOf("BTCUSDT", "BTCUSDC"))))
        assertEquals("ETHUSDT", symbol("ethereum levels"))
        assertEquals("EURUSD", symbol("EURUSD reversion"))
        assertEquals("NZDJPY", symbol("NZDJPY patterns over 2 years"))
        assertEquals("SOLUSDT", symbol("SOLUSDT trend"))
        assertNull(symbol("find a good strategy"))
        // An index keeps the spelling of the bank, which the SDK needs.
        assertEquals("USATECH.IDXUSD", symbol("NAS100 1H: find a trend rule"))
        assertEquals("DEU.IDXEUR", symbol("DAX levels over a year"))
        assertEquals("USA30.IDXUSD", symbol("US30 breakouts"))
    }

    @Test fun `the directory of FoxTrader names every instrument of Dukascopy in every spelling`() {
        val known = Brokers.DUKASCOPY_DIRECTORY
        assertEquals(38, known.size)
        assertEquals(mapOf("Forex" to 28, "Metals" to 2, "Indices" to 8), known.groupingBy { it.group }.eachCount())
        assertEquals(known.size, known.map { it.symbol }.toSet().size)
        for ((name, bank) in listOf("US30" to "USA30.IDXUSD", "DOW30" to "USA30.IDXUSD", "USA30.IDX/USD" to "USA30.IDXUSD", "NAS100" to "USATECH.IDXUSD", "US100" to "USATECH.IDXUSD",
                "SP500" to "USA500.IDXUSD", "GER40" to "DEU.IDXEUR", "DAX" to "DEU.IDXEUR", "UK100" to "GBR.IDXGBP", "JP225" to "JPN.IDXJPY", "AUS200" to "AUS.IDXAUD", "HK50" to "HKG.IDXHKD",
                "EUR/USD" to "EURUSD", "eur-usd" to "EURUSD", "gold" to "XAUUSD", "DUKA:XAGUSD" to "XAGUSD"))
            assertEquals(name, bank, Brokers.dukascopy(name)?.symbol)
        assertNull(Brokers.dukascopy("BTCUSDT"))
        assertNull(Brokers.dukascopy("EURSEK"))
        assertEquals("EUR/USD", Brokers.dukascopy("EURUSD")!!.label)
        assertEquals("Gold / US Dollar", Brokers.dukascopy("XAUUSD")!!.label)
        assertEquals("NAS100, US 100 Tech Index", Brokers.dukascopy("USATECH.IDXUSD")!!.label)

        // Every index goes to the bank, even before a login, and the bank is asked with its own name.
        assertEquals(Broker.DUKASCOPY, AutoHistory.brokerFor("GER40"))
        assertEquals(Broker.DUKASCOPY, AutoHistory.brokerFor("JPN.IDXJPY"))
        val fetch = AutoHistory.plan(AutoHistory.Need("NAS100", Timeframe.H1, 30), emptyList(), all, now) as AutoHistory.Plan.Fetch
        assertEquals("USATECH.IDXUSD", fetch.symbol)
        val waits = AutoHistory.plan(AutoHistory.Need("USATECH.IDXUSD", Timeframe.H1, 30), emptyList(), { false }, now) as AutoHistory.Plan.Blocked
        assertTrue(waits.reason, waits.reason.contains("the bars of NAS100 by itself"))

        // A mission about NAS100 takes the bars of USATECH.IDXUSD, and not those of another index.
        val goal = ResearchGoal.parse("NAS100 1H: find a trend rule")
        assertTrue(goal.matches("USATECH.IDXUSD"))
        assertTrue(goal.matches("DUKA:USATECH.IDXUSD"))
        assertTrue(!goal.matches("USA500.IDXUSD"))
        assertTrue(ResearchGoal.parse("GER40 levels").matches("DEU.IDXEUR"))
    }
}
