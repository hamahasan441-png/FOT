package com.fot.core.p23.marketdata.fetch

import com.fot.core.autonomous.event.Assumptions
import com.fot.core.autonomous.event.Fidelity
import com.fot.core.autonomous.event.InstrumentSpec
import com.fot.core.autonomous.event.Side
import com.fot.core.autonomous.event.TradeTick
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.StrategySignal
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.model.Candle
import com.fot.core.model.FuturesState
import com.fot.core.model.Timeframe
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.quant.replay.TradeExecutionStudy
import com.fot.core.strategy.model.StopRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BinanceTradeArchiveTest {
    @get:Rule val tmp = TemporaryFolder()
    private val spec = InstrumentSpec("COINUSDT", BigDecimal("0.01"), BigDecimal("0.001"), 0.1, 0.1)
    private val day = LocalDate.of(2026, 12, 1)
    private val served = HashMap<String, ByteArray>()
    private val asked = ArrayList<String>()
    private val transport = DownloadTransport { r ->
        asked += r.url
        served[r.url]?.let { FetchResponse(200, null, null, null, ByteArrayInputStream(it), it.size.toLong()) } ?: FetchResponse(404, null, null, null, ByteArrayInputStream(ByteArray(0)))
    }
    private fun archive() = BinanceTradeArchive(tmp.root, transport, nowMs = { 1_797_984_000_000 }, sleep = {})

    private fun serve(date: LocalDate, text: String, checksum: String? = null) {
        val name = "COINUSDT-aggTrades-$date"
        val zip = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { it.putNextEntry(ZipEntry("$name.csv")); it.write(text.toByteArray()); it.closeEntry() } }.toByteArray()
        val url = "https://data.binance.vision/data/spot/daily/aggTrades/COINUSDT/$name.zip"
        served[url] = zip
        served["$url.CHECKSUM"] = "${checksum ?: Hashing.sha256(zip)}  $name.zip\n".toByteArray()
    }

    @Test fun tradesKeepTheirTimeSideAndNumber() {
        serve(day, "7,100.25,0.5,1,2,1796083200000123,True,True\n8,100.30,1.25,3,3,1796083200000999,False,True\n")
        // A file with a header and milliseconds, as the futures archive has it, and three missing trades.
        serve(day.plusDays(1), "agg_trade_id,price,quantity,first_trade_id,last_trade_id,transact_time,is_buyer_maker\n12,99.00,2,9,9,1796169600005,false\n")
        val days = (archive().load("COINUSDT", day, 2, termsAccepted = true) as BinanceTradeArchive.Result.Ready).days
        val check = BinanceTradeArchive.Check()
        assertEquals(listOf(
            TradeTick(1796083200000123, 7, 10025, 500, Side.SELL),
            TradeTick(1796083200000999, 8, 10030, 1250, Side.BUY),
            TradeTick(1796169600005000, 12, 9900, 2000, Side.BUY),
        ), BinanceTradeArchive.read(days, spec, check).toList())
        assertEquals(listOf(3L, 1L, 3L, 0L), listOf(check.trades, check.holes.toLong(), check.missing, check.backwards.toLong()))
        // A second run finds the files on the disk.
        asked.clear()
        archive().load("COINUSDT", day, 2, termsAccepted = true)
        assertTrue("$asked", asked.all { it.endsWith(".CHECKSUM") })
    }

    @Test fun whatCannotBeTrustedIsNotRead() {
        fun code(date: LocalDate = day, days: Int = 1, terms: Boolean = true, symbol: String = "COINUSDT") = (archive().load(symbol, date, days, terms) as BinanceTradeArchive.Result.Failed).code
        assertEquals("TERMS_NOT_ACCEPTED", code(terms = false))
        assertEquals("INVALID_SYMBOL", code(symbol = "../x"))
        assertEquals("INVALID_RANGE", code(days = 32))
        assertEquals("DAY_NOT_COMPLETE", code(LocalDate.of(2026, 12, 23)))
        assertEquals("nothing was loaded", emptyList<String>(), asked)
        assertEquals("DAY_NOT_AVAILABLE", code())
        serve(day, "1,1,1,1,1,1796083200000000,true,true\n", checksum = "0".repeat(64))
        assertTrue(code().isNotBlank())
        serve(day, "1,1,-1,1,1,1796083200000000,true,true\n")
        val ready = (archive().load("COINUSDT", day, 1, true) as BinanceTradeArchive.Result.Ready).days
        assertThrows(IllegalStateException::class.java) { BinanceTradeArchive.read(ready, spec).toList() }
    }

    /** Trades and the bars they make. */
    private fun market(seed: Long): Pair<List<TradeTick>, List<Candle>> {
        val r = Random(seed)
        val start = 1_796_083_200_000_000L
        var price = 10_000L
        val trades = List(60_000) { i -> price = maxOf(5_000, price + r.nextInt(7) - 3); TradeTick(start + i * 1_000_000L, i.toLong(), price, 1L + r.nextInt(5_000_000), if (r.nextBoolean()) Side.BUY else Side.SELL) }
        return trades to trades.groupBy { Math.floorDiv(it.eventUs, 300_000_000L) }.toSortedMap().map { (n, x) ->
            Candle(n * 300_000, spec.price(x.first().ticks), spec.price(x.maxOf { it.ticks }), spec.price(x.minOf { it.ticks }), spec.price(x.last().ticks), 1.0)
        }
    }

    @Test fun realTradesFillTheSameSignals() {
        val strategy = ResearchStrategyFactory.baseTrend().copy(stopRule = StopRule.AtrMultiple(1.5, 14))
        var trips = 0
        for (seed in 1L..6L) {
            val (trades, bars) = market(seed)
            val series = MarketSeries("COINUSDT", Timeframe.M5, bars)
            val r = Random(seed)
            val signals = bars.mapIndexed { i, c -> StrategySignal(i, c.openTimeEpochMs, longEntry = r.nextInt(6) == 0, shortEntry = r.nextInt(6) == 0) }
            val s = TradeExecutionStudy.run(strategy, series, spec, Assumptions(Fidelity.TRADES), ExecutionCosts(slippagePct = 0.0, commissionPct = 0.1), trades.iterator(), from = 20, signals = signals)
            assertEquals(emptyList<String>(), s.run.differences)
            assertEquals(0.0, s.run.position.imbalance(s.run.lastPrice!!), 1e-6)
            // An exit at another trade can make one engine free for a signal that the other one misses.
            assertTrue("${s.candle.size}, ${s.event.size}, same entry ${s.entryGapPct.size}", s.entryGapPct.size >= s.candle.size * 0.6 && s.candle.size > 5)
            // The first trade of a bar is its open. Without a delay both engines enter near it.
            assertTrue("${s.entryGapPct}", s.entryGapPct.all { Math.abs(it) < 0.2 })
            trips += s.event.size
        }
        assertTrue("$trips", trips > 40)
    }

    @Test fun bothEnginesPayTheFundingOfAPerpetual() {
        val bars = market(2).second
        // On a fine grid no stop or target is moved to the next tick, so both engines make the same trades.
        val fine = InstrumentSpec("COINUSDT", BigDecimal("0.000001"), BigDecimal("0.000001"), 0.1, 0.1)
        val r = Random(2)
        val signals = bars.mapIndexed { i, c -> StrategySignal(i, c.openTimeEpochMs, longEntry = r.nextInt(6) == 0) }
        fun study(b: List<Candle>) = TradeExecutionStudy.run(ResearchStrategyFactory.baseTrend().copy(stopRule = StopRule.AtrMultiple(1.5, 14)), MarketSeries("COINUSDT", Timeframe.M5, b), fine,
            Assumptions(Fidelity.BARS, candleRules = true), ExecutionCosts(slippagePct = 0.0, commissionPct = 0.1), from = 20, signals = signals)
        val free = study(bars)
        // A long pays a thousandth of its value at the end of every fourth bar.
        val paid = study(bars.mapIndexed { i, c -> c.copy(futures = FuturesState(0.0, if (i % 4 == 3) 0.001 else 0.0)) })
        val funding = paid.candle.sumOf { it.swapCost }
        assertTrue("$funding", funding > 100.0 && free.event.all { it.funding == 0.0 })
        assertEquals(paid.candle.size, paid.event.size)
        assertEquals(funding, paid.event.sumOf { it.funding }, 0.01)
        assertEquals(free.candleNet - paid.candleNet, free.eventNet - paid.eventNet, 0.1)
    }
}
