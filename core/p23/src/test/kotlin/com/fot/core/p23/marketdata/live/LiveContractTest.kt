package com.fot.core.p23.marketdata.live

import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Instrument
import com.fot.core.model.LotSize
import com.fot.core.model.Timeframe
import com.fot.core.p23.P23Facade
import com.fot.core.p23.P23ToolBackend
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchResponse
import com.fot.core.p23.risk.RiskContextEvaluator
import com.fot.core.p23.risk.SimulationRiskContextModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The contract that the exchange states decides whether a risk question about a live market can be answered. */
class LiveContractTest {
    private val now = 1_797_292_800_000L

    private fun lookup(filters: String): Instrument {
        val transport = DownloadTransport { r ->
            val body = if ("exchangeInfo" in r.url) """{"symbols":[{"symbol":"BTCUSDT","status":"TRADING","baseAsset":"BTC","quoteAsset":"USDT","filters":[$filters]}]}""" else """{"serverTime":$now}"""
            FetchResponse(200, null, null, null, body.byteInputStream())
        }
        return (BinanceSpotProvider(transport, { now }).lookup("BTCUSDT") as ProviderResult.Success).value
    }

    private val price = """{"filterType":"PRICE_FILTER","tickSize":"0.01000000"}"""
    private val lot = """{"filterType":"LOT_SIZE","minQty":"0.00001000","maxQty":"9000.00000000","stepSize":"0.00001000"}"""
    private val series = MarketSeries("BTCUSDT", Timeframe.H1, (0 until 60).map { i -> Candle(now - (60 - i) * 3_600_000L, 50_000.0, 50_100.0, 49_900.0, 50_000.0, 10.0) },
        feedId = BinanceSpotProvider.FEED_ID, feedLabel = "Binance spot", isSynthetic = false)

    private fun facade(instrument: Instrument?) = P23Facade(filesDir = null, nowMs = { now }, toolBackend = P23ToolBackend().apply {
        contract = { symbol, _ -> instrument?.let(BinanceSpotProvider::contract) ?: SimulationRiskContextModel.contractFor(symbol) }
    })
    private fun ask(instrument: Instrument?, quantity: Double? = null, stop: Double = 49_000.0, target: Double = 52_000.0) =
        facade(instrument).evaluatePaperRisk("BTCUSDT", Direction.LONG, 50_000.0, stop, target, quantity, series, now)

    @Test
    fun `the amounts of the exchange are read and broken ones stay unknown`() {
        assertEquals(LotSize(0.00001, 0.00001, 9_000.0, now), lookup("$price,$lot").lot)
        assertNull(lookup(price).lot)
        assertNull(lookup("$price," + lot.replace("0.00001000\"}", "0.00000000\"}")).lot)
        assertEquals(0.01, lookup(price).tickSize, 0.0)
    }

    @Test
    fun `a live market with its contract gets an answer and one without stays unknown`() {
        val known = ask(lookup("$price,$lot"))
        assertEquals(known.risk.reasons.toString(), emptyList<String>(), known.missingEvidence)
        assertEquals(RiskState.PASS, known.risk.state)
        assertTrue(known.contextSource, "exchangeInfo" in known.contextSource && "assumed-costs" in known.contextSource)
        val unread = ask(lookup(price))
        assertEquals(RiskState.UNKNOWN, unread.risk.state)
        assertTrue(unread.missingEvidence.toString(), unread.missingEvidence.containsAll(listOf("instrument.quantityStep", "instrument.verifiedAtMs")))
        assertEquals(RiskState.UNKNOWN, ask(null).risk.state)
    }

    @Test
    fun `an amount that the exchange refuses is blocked and a planned one is rounded down`() {
        val i = lookup("$price,$lot")
        assertEquals(RiskState.BLOCKED, ask(i, 0.123456789).risk.state)
        assertEquals(RiskState.BLOCKED, ask(i, 9_001.0).risk.state)
        val spec = BinanceSpotProvider.contract(i).spec
        assertEquals(0.12345, RiskContextEvaluator.orderQuantity(0.123459999, spec)!!, 0.0)
        assertEquals(RiskState.PASS, ask(i, RiskContextEvaluator.orderQuantity(ask(i).risk.recommendedQuantity, spec)).risk.state)
        // Too small for one step: it is not rounded up, and the gate refuses it.
        assertEquals(0.000001, RiskContextEvaluator.orderQuantity(0.000001, spec)!!, 0.0)
        assertEquals(0.5, RiskContextEvaluator.orderQuantity(0.5, null)!!, 0.0)
    }

    @Test
    fun `the risk pays the same costs as paper trading and the demo contracts did not change`() {
        val i = lookup("$price,$lot")
        assertEquals(BinanceSpotProvider.assumedCosts(i), facade(i).riskContextFor("BTCUSDT", series, now)!!.costModel!!.costs)
        val demo = SimulationRiskContextModel.contextFor("EURUSD", series.copy(symbol = "EURUSD"), now)
        assertEquals(SimulationRiskContextModel.specFor("EURUSD"), demo.instrument)
        assertEquals(0.01, demo.costModel!!.costs.slippagePct, 0.0)
        assertEquals("SIMULATION_MODEL:explicit-cost-assumption", demo.costModel!!.source)
        // A target of 0.2 % is less than the fee, the spread and the slippage of both fills.
        val close = ask(i, stop = 49_950.0, target = 50_100.0)
        assertEquals(RiskState.BLOCKED, close.risk.state)
        assertTrue(close.risk.reasons.toString(), close.risk.reasons.single().startsWith("COST_RATIO"))
    }
}
