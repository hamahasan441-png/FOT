package com.fot.core.p23

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.quotes.QuoteArchive
import com.fot.core.p23.marketdata.quotes.QuoteManifest
import com.fot.core.p23.marketdata.quotes.RawQuote
import com.fot.core.p23.quant.replay.QuoteFills
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.QxRecipeCompiler
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.QxStrategyRecipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.random.Random

class QuoteFillsTest {
    @get:Rule val temp = TemporaryFolder()
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val start = 19_800 * day
    private val free = ExecutionCosts(slippagePct = 0.0)
    /** Buys when the short average crosses the long one, which happens in every swing of [market]. */
    private val rule = QxRecipeCompiler.compile(QxAiDraft("d", "XAUUSD", Timeframe.H1, "made", "made", QxStrategyRecipe(QxRecipeFamily.EMA_CROSS, 5, 20, 14, 50, 1.5, 2.0,
        "The price goes on for a while in the direction that it has now.", "The move is over when the averages cross.")), AssetClass.METAL, start)

    /** Six quotes in an hour. The bars are made of their bids. */
    private fun market(hours: Int, spread: Int, seed: Int = 7): Pair<List<Candle>, List<RawQuote>> {
        val r = Random(seed)
        val quotes = ArrayList<RawQuote>()
        var mid = 200_000L
        val bars = (0 until hours).map { h ->
            val open = start + h * hour
            // Swings long enough for a trend rule to find entries.
            val drift = if (h / 60 % 2 == 0) 14 else -14
            val bids = (0 until 6).map { q -> mid += drift + r.nextInt(-60, 61); quotes += RawQuote(open + q * hour / 6 + 1, mid, mid + spread); mid / 1_000.0 }
            Candle(open, bids.first(), bids.max(), bids.min(), bids.last(), 6.0)
        }
        return bars to quotes
    }

    private fun archive(quotes: List<RawQuote>, instrument: String = "XAUUSD", synthetic: Boolean = false): QuoteArchive {
        val a = QuoteArchive(temp.newFolder())
        a.open(QuoteManifest(instrument, "file", "Dukascopy", 1_000, "USER", synthetic)).use { w ->
            for ((h, group) in quotes.groupBy { it.atMs / hour * hour }) { w.covers(h); group.forEach { assertTrue(w.add(it)) } }
            w.finish()
        }
        return a
    }

    private fun series(bars: List<Candle>, symbol: String = "XAUUSD") = MarketSeries(symbol, Timeframe.H1, bars, isSynthetic = false, volumeSemantics = "ticks")

    @Test fun `a wider spread costs what the quotes say`() {
        val (bars, tight) = market(2_000, spread = 0)
        val wide = tight.map { RawQuote(it.atMs, it.bid, it.bid + 200) }
        val a = QuoteFills(archive(tight)).run(rule, series(bars), free, delayMs = 0) as QuoteFills.Answer.Ready
        val b = QuoteFills(archive(wide)).run(rule, series(bars), free, delayMs = 0) as QuoteFills.Answer.Ready
        assertTrue("trades ${a.study.event.size}", a.study.event.size >= 10)
        assertEquals(bars.size - 50, a.bars)
        // A long trade buys at the ask and sells at the bid. The first entry has the same time in both.
        val first = a.study.event.first(); val other = b.study.event.first()
        assertEquals(first.entryUs, other.entryUs)
        assertEquals("the ask is 0.2 higher", 200.0, other.entryTicks - first.entryTicks, 1e-9)
        assertTrue("${b.quoteNetPct} < ${a.quoteNetPct}", b.quoteNetPct < a.quoteNetPct)
    }

    @Test fun `fixed commissions are paid on every fill`() {
        val (bars, quotes) = market(1_500, spread = 50)
        val fills = QuoteFills(archive(quotes))
        val a = fills.run(rule, series(bars), free, 0) as QuoteFills.Answer.Ready
        val b = fills.run(rule, series(bars), free.copy(commissionPerTrade = 2.0), 0) as QuoteFills.Answer.Ready
        assertTrue("${a.study.run.fills.size} fills", a.study.run.fills.size >= 10)
        assertEquals(2.0 * a.study.run.fills.size, a.quoteNet - b.quoteNet, 1e-6)
    }

    @Test fun `only the days with quotes are used, and the last long piece wins`() {
        val (bars, quotes) = market(1_600, spread = 50)
        val hole = start + 700 * hour
        val a = QuoteFills(archive(quotes.filter { it.atMs / day != hole / day })).run(rule, series(bars), free) as QuoteFills.Answer.Ready
        assertEquals("after the day without quotes", (hole / day + 1) * day, a.fromMs)
        assertEquals(bars.last().openTimeEpochMs + hour, a.toMs)
        assertTrue(a.study.event.isNotEmpty() && a.study.event.all { it.entryUs / 1_000 >= a.fromMs })
    }

    @Test fun `quotes of another market, of another price or made ones are refused`() {
        val (bars, quotes) = market(600, spread = 50)
        fun reason(a: QuoteArchive, s: MarketSeries = series(bars)) = (QuoteFills(a).run(rule, s, free) as QuoteFills.Answer.Unavailable).reason
        assertTrue("No bid and ask" in reason(archive(quotes, "EURUSD")))
        assertTrue("No bid and ask" in reason(archive(quotes, synthetic = true)))
        assertTrue("another market or source" in reason(archive(quotes.map { RawQuote(it.atMs, it.bid + 5_000, it.ask + 5_000) })))
        assertTrue("too few" in reason(archive(quotes.take(6 * 24 * 5))))
    }
}
