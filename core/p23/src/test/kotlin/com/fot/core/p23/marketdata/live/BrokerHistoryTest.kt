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
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BrokerHistoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val hour = 3_600_000L
    private val now = 1_797_292_800_000L
    private val eur = Instrument(InstrumentId(JForexBridgeSource.PREFIX + "EURUSD"), JForexBridgeSource.PREFIX + "EURUSD", "EUR/USD, Dukascopy", AssetClass.FX, "USD", 5, 0.00001, demoOnly = false)

    /** Hourly bars on weekdays only, at most 1,000 for one request, like the bank. */
    private class Bank(private val now: Long, private val fail: Boolean = false) : LiveBarSource {
        var requests = 0
        override val identity: FeedIdentity = JForexBridgeSource.IDENTITY
        override val clockOffsetMs: Long? = 0L
        override fun exchangeNowMs() = now
        override fun syncClock(): ProviderResult<Long> = ProviderResult.Success(0L)
        override fun lookup(symbol: String): ProviderResult<Instrument> = ProviderResult.Failure("UNUSED", "")
        override fun capabilities() = ProviderCapabilities(
            historicalOhlc = true, liveOhlc = true, ticks = false, bidAsk = true, spread = true,
            volumeSemantics = VolumeSemantics.QUOTED, marketSessions = false, tradingCalendar = false,
        )
        override fun loadHistory(request: HistoryRequest): ProviderResult<List<Candle>> = ProviderResult.Failure("UNUSED", "")
        override fun poll(request: HistoryRequest): ProviderResult<List<MarketDataEvent>> = ProviderResult.Failure("UNUSED", "")
        override fun bars(request: HistoryRequest): ProviderResult<LiveBars> {
            requests++
            if (fail) return ProviderResult.Failure("NOT_CONNECTED", "FOT is not logged in to Dukascopy.", isTransient = true)
            val step = 3_600_000L
            val end = minOf(now, request.asOfEpochMs ?: now) / step * step
            val bars = generateSequence(request.sinceEpochMs!!) { it + step }.takeWhile { it + step <= end }
                .filter { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneOffset.UTC).dayOfWeek.value <= 5 }.take(request.limit)
                .map { Candle(it, 1.1, 1.2, 1.0, 1.15, 3.0) }.toList()
            return ProviderResult.Success(LiveBars(bars, null))
        }
    }

    private fun pages(vararg chunks: List<Candle>) = object : LiveBarSource by Bank(now) {
        private var page = 0
        override fun bars(request: HistoryRequest): ProviderResult<LiveBars> =
            ProviderResult.Success(LiveBars(chunks.getOrNull(page++).orEmpty(), null))
    }

    @Test fun aSlowBankPageRetriesAtTheSameCursorAndStopsAtTheBound() {
        val catalog = FileDatasetCatalog(tmp.newFolder())
        val history = BrokerHistory(catalog, tmp.newFolder(), { now })
        val bank = Bank(now)
        val requests = mutableListOf<HistoryRequest>()
        var stuck = false
        val source = object : LiveBarSource by bank {
            override fun bars(request: HistoryRequest): ProviderResult<LiveBars> {
                requests += request
                if (stuck || requests.size == 2) return ProviderResult.Failure("SLOW_ANSWER", "Still loading.", true)
                return bank.bars(request)
            }
        }
        val from = now - 2_500 * hour
        val saved = history.save(source, eur, Timeframe.H1, from, now) as BrokerHistory.Outcome.Saved
        assertEquals(requests[1].sinceEpochMs, requests[2].sinceEpochMs)
        assertEquals(requests[1].limit / 2, requests[2].limit)
        assertTrue(saved.bars > LiveSources.MAX_LIMIT)
        val control = history.save(bank, eur, Timeframe.H1, from, now) as BrokerHistory.Outcome.Saved
        assertEquals(control.bars, saved.bars)
        assertEquals((control.result as ImportResult.Success).manifest.datasetId, (saved.result as ImportResult.Success).manifest.datasetId)
        stuck = true
        requests.clear()
        assertEquals("SLOW_ANSWER", (history.save(source, eur, Timeframe.H1, from, now) as BrokerHistory.Outcome.Failed).code)
        assertEquals(3, requests.size)
    }

    @Test fun unorderedOverlappingPagesAreWrittenOnceAndPartialBarsStayOut() {
        val catalog = FileDatasetCatalog(tmp.newFolder())
        val data = List(25) { Candle(now + it * hour, 1.1, 1.2, 1.0, 1.15, 3.0) }
        val source = pages(data.take(12).reversed(), data.drop(11) + data[14])
        val got = BrokerHistory(catalog, tmp.newFolder(), { now + 25 * hour })
            .save(source, eur, Timeframe.H1, now, now + 24 * hour + 1) as BrokerHistory.Outcome.Saved
        assertEquals(24, got.bars)
        assertEquals(24L, (got.result as ImportResult.Success).manifest.recordCount.toLong())
    }

    @Test fun conflictsStalledPagesAndFinalCancellationNeverCommit() {
        val catalog = FileDatasetCatalog(tmp.newFolder())
        val dir = tmp.newFolder()
        val history = BrokerHistory(catalog, dir, { now + 24 * hour })
        val data = List(24) { Candle(now + it * hour, 1.1, 1.2, 1.0, 1.15, 3.0) }
        val first = data.take(12)
        val conflict = pages(first, listOf(Candle(now + 11 * hour, 1.1, 1.3, 1.0, 1.15, 3.0)) + data.drop(12))
        fun failure(bank: LiveBarSource) = (history.save(bank, eur, Timeframe.H1, now, now + 24 * hour) as BrokerHistory.Outcome.Failed).code
        assertEquals("CONFLICTING_BAR", failure(conflict))
        assertEquals("NO_PROGRESS", failure(pages(first, first)))
        var stop = false
        val stopped = history.save(pages(data), eur, Timeframe.H1, now, now + 24 * hour, { stop }) { stop = true }
        assertEquals("CANCELLED", (stopped as BrokerHistory.Outcome.Failed).code)
        assertTrue(catalog.list().isEmpty())
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test fun `the bars of ninety days are asked for page by page and saved as a dataset of the bank`() {
        val catalog = FileDatasetCatalog(tmp.newFolder("catalog"))
        val bank = Bank(now)
        val seen = ArrayList<BrokerHistory.Progress>()
        val got = BrokerHistory(catalog, tmp.newFolder("work"), { now }).save(bank, eur, Timeframe.H1, now - 90 * 24 * hour, now) { seen += it }
        val saved = got as BrokerHistory.Outcome.Saved
        val manifest = (saved.result as ImportResult.Success).manifest
        assertTrue("about 64 weekdays of 24 hours", saved.bars in 1_500..1_600)
        assertEquals(manifest.recordCount.toInt(), saved.bars)
        assertTrue("more than one page", bank.requests >= 2)
        assertEquals(saved.bars, seen.last().bars)
        assertEquals("EURUSD", manifest.instrument)
        assertEquals(Timeframe.H1, manifest.resolution.timeframe)
        assertEquals(DatasetVolumeSemantics.QUOTED, manifest.volumeSemantics)
        assertEquals(DatasetLicence.USER_ASSERTED_LICENSED, manifest.licence)
        assertEquals(InstrumentType.SPOT, manifest.instrumentType)
        assertEquals(listOf(manifest.datasetId), catalog.list().map { it.datasetId })
        assertTrue("the work file is gone", tmp.root.resolve("work").listFiles().orEmpty().isEmpty())
    }

    @Test fun `a refusal, an empty time and too many bars say why and save nothing`() {
        val catalog = FileDatasetCatalog(tmp.newFolder("catalog"))
        val history = BrokerHistory(catalog, tmp.newFolder("work"), { now })
        val refused = history.save(Bank(now, fail = true), eur, Timeframe.H1, now - 10 * 24 * hour, now) as BrokerHistory.Outcome.Failed
        assertEquals("NOT_CONNECTED", refused.code)
        assertTrue(refused.message, "not logged in" in refused.message)
        val saturday = 1_797_638_400_000L
        assertEquals("NO_BARS", (history.save(Bank(saturday + 20 * hour), eur, Timeframe.H1, saturday, saturday + 20 * hour) as BrokerHistory.Outcome.Failed).code)
        assertEquals("TOO_MANY_BARS", (history.save(Bank(now), eur, Timeframe.M1, now - 400 * 24 * hour, now) as BrokerHistory.Outcome.Failed).code)
        assertEquals("CANCELLED", (history.save(Bank(now), eur, Timeframe.H1, now - 10 * 24 * hour, now, cancelled = { true }) as BrokerHistory.Outcome.Failed).code)
        assertTrue(catalog.list().isEmpty())
    }
}
