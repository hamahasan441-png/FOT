package com.fot.core.p23.marketdata.live

import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.AssetClass
import com.fot.core.model.DataFreshness
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FeedRateLimiter
import com.fot.core.p23.marketdata.fetch.FetchResponse
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class BankFeedHealthTest {
    private val hour = 3_600_000L
    private var now = 1_797_413_400_000L // Wednesday, 09:30 UTC
    private val running = now / hour * hour
    private val symbol = "DUKASCOPY:XAUUSD"
    private val gold = Instrument(InstrumentId(symbol), symbol, "Gold", AssetClass.METAL, "USD", 3, 0.001, demoOnly = false)
    private val id = LiveSeriesId(gold, Timeframe.H1)
    private var tick: Long? = now
    private var outage = false
    private var history = listOf(3, 2, 1)
    private var repair = listOf(2)
    private val requests = mutableListOf<String>()
    private fun row(hoursAgo: Int) = "[${running - hour * hoursAgo},2400,2402,2399,2401,4]"
    private val source = JForexBridgeSource(DownloadTransport { request ->
        val url = request.url
        requests += url
        if (outage) throw IOException("network unavailable")
        val response = when {
            "/status" in url -> """{"state":"CONNECTED","account":"DEMO","serverTime":$now}"""
            "until=" in url -> """{"serverTime":$now,"closed":${repair.map(::row)},"open":null}"""
            else -> {
                val rows = if ("since=" in url) emptyList() else history.map(::row)
                val offer = tick?.let { ""","bid":2400.1,"ask":2400.3,"quoteTime":$it""" }.orEmpty()
                """{"serverTime":$now,"closed":$rows,"open":${row(0)}$offer}"""
            }
        }
        FetchResponse(200, null, null, null, response.byteInputStream())
    }, { now }) { JForexBridgeSource.IN_APP_CODE }
    private val feed = LiveMarketFeed(source, { now }, FeedRateLimiter(100, 1_000L))
    private fun step() = feed.step(listOf(id)).updates.single()

    @Test fun expiredTickCannotUseFreshHourlyBarsForALiveLabel() {
        tick = now - 31_000
        val stale = step()
        assertFalse(stale.snapshot.isLive)
        assertFalse(stale.snapshot.quality!!.liveLabelAllowed)
        assertNull(stale.bid)
        assertNull(stale.forming)
        assertEquals(3, stale.snapshot.candles.size)
        assertEquals("STALE_OFFER", (source.offer(gold) as ProviderResult.Failure).code)
        now += 2_500
        tick = now
        val recovered = step()
        assertTrue(recovered.snapshot.isLive)
        assertNotNull(recovered.ask)
        assertNull(recovered.problem)
        val health = recovered.bankHealth!!
        assertEquals(tick, health.tickMs)
        assertTrue(health.requestMs >= 0)
        assertNotNull(health.issue(true, 30_001))
        assertNull(health.issue(true, 30_000))
    }

    @Test fun missingOrFutureTimestampHoldsThePrice() {
        tick = null
        assertTrue(step().problem!!.contains("timestamped"))
        now += 3_000
        tick = now + 60_000
        assertTrue(step().problem!!.contains("ahead"))
        assertTrue(source.offer(gold) is ProviderResult.Failure)
    }

    @Test fun repairRequestsOnlyTheHoleAndPreservesTheOriginalTick() {
        history = listOf(3, 1)
        val pending = step()
        assertEquals(DataFreshness.INCOMPLETE, pending.snapshot.quality!!.freshness)
        assertEquals(1, pending.bankHealth!!.pendingBars)
        assertFalse(pending.snapshot.isLive)
        now += 200
        val fixed = step()
        assertTrue(requests.last().contains("limit=1&since=${running - 2*hour}&until=${running - hour}"))
        assertEquals(listOf(3, 2, 1).map { running - it * hour }, fixed.snapshot.candles.map { it.openTimeEpochMs })
        assertEquals(1, fixed.bankHealth!!.repairedBars)
        assertEquals(tick, fixed.bankHealth!!.tickMs)
        assertTrue(fixed.snapshot.isLive)
        step()
        assertEquals(1, requests.count { "until=" in it })
    }

    @Test fun aBreakWithNoBrokerBarsIsNeverFilledOrRepeated() {
        history = listOf(3, 1)
        repair = emptyList()
        step()
        val checked = step()
        assertEquals(1, checked.bankHealth!!.noBarSlots)
        assertEquals(0, checked.bankHealth!!.repairedBars)
        assertEquals(2, checked.snapshot.candles.size)
        step()
        now += 3_000
        step()
        assertEquals(1, requests.count { "until=" in it })
    }

    @Test fun aResponseOutsideTheGapIsRejected() {
        history = listOf(3, 1)
        repair = listOf(4)
        step()
        val rejected = step()
        assertFalse(rejected.snapshot.isLive)
        assertEquals(0, rejected.bankHealth!!.repairedBars)
        assertEquals(2, rejected.snapshot.candles.size)
        assertNotNull(rejected.bankHealth!!.retryAtMs)
    }

    @Test fun networkRecoveryResyncsClockBeforeAcceptingNewPrices() {
        assertTrue(step().snapshot.isLive)
        outage = true
        now += 3_000
        val failed = step()
        assertFalse(failed.snapshot.isLive)
        now = failed.bankHealth!!.retryAtMs!!
        outage = false
        tick = now
        val restored = step()
        assertTrue(restored.snapshot.isLive)
        assertNull(restored.bankHealth!!.retryAtMs)
        assertEquals(2, requests.count { "/status" in it })
    }
}
