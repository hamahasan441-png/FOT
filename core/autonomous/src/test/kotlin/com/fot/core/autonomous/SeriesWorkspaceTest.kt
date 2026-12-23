package com.fot.core.autonomous

import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.MatchedReturns
import com.fot.core.autonomous.execution.RandomEntryTest
import com.fot.core.autonomous.execution.SeriesWorkspace
import com.fot.core.autonomous.execution.SignalModel
import com.fot.core.autonomous.execution.StrategySignal
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.autonomous.stats.StatOutcome
import com.fot.core.autonomous.stats.StatPolicy
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import com.fot.core.autonomous.execution.RegimeClassifier
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.execution.StateTest

class SeriesWorkspaceTest {
    private fun series(bars: Int, seed: Long = 1): MarketSeries {
        val random = Random(seed)
        var price = 1_000.0
        return MarketSeries("T", Timeframe.M5, List(bars) { i ->
            val open = price
            var high = price
            var low = price
            repeat(12) { price += 0.5 * random.nextGaussian(); high = maxOf(high, price); low = minOf(low, price) }
            Candle(1_600_000_000_000L + i * 300_000L, open, high, low, price, 100.0)
        }, volumeAvailable = true)
    }

    @Test fun aSharedWorkspaceChangesNoResult() {
        val s = series(3_000)
        val work = SeriesWorkspace(s)
        for (strategy in listOf(ResearchStrategyFactory.baseTrend(), ResearchStrategyFactory.structureMomentumCandidate()))
            for ((from, to) in listOf(0 to null, 500 to 900, 2_000 to 2_999)) {
                val request = BacktestLabRequest(strategy, s, costs = ExecutionCosts(slippagePct = 0.01), startIndex = from, endIndex = to, generatedAtEpochMs = 5L)
                assertEquals(BacktestLabEngine.run(request), BacktestLabEngine.run(request.copy(workspace = work)))
            }
        assertThrows(IllegalArgumentException::class.java) { BacktestLabRequest(ResearchStrategyFactory.baseTrend(), series(3_000), workspace = work) }
    }

    @Test fun aSharedWorkspaceStillFindsLookAhead() {
        val s = series(1_000)
        val peeks = SignalModel { c -> c.indices.map { i -> StrategySignal(i, c[i].openTimeEpochMs, longEntry = i + 1 < c.size && c[i + 1].close > c[i].close) } }
        val report = BacktestLabEngine.run(BacktestLabRequest(ResearchStrategyFactory.baseTrend(), s, signalModel = peeks, workspace = SeriesWorkspace(s)))
        assertEquals("LOOK_AHEAD_DETECTED", report.status)
    }

    /** Entries that know the next moves are an effect by construction; the model is the test's own oracle. */
    @Test fun randomEntriesSeparateARuleFromChance() {
        val s = series(8_000, seed = 3)
        val c = s.candles
        val policy = StatPolicy.DEFAULT
        fun request(longs: Set<Int>) = BacktestLabRequest(ResearchStrategyFactory.baseTrend(), s, costs = ExecutionCosts(slippagePct = 0.0), warmUpBars = 60,
            signalModel = object : SignalModel { override fun signals(candles: List<Candle>) = candles.indices.map { StrategySignal(it, candles[it].openTimeEpochMs, longEntry = it in longs) } })
        val good = (100 until 7_900 step 40).filter { c[it + 15].close > c[it].close + 3 }.toSet()
        val strong = request(good)
        assertEquals(StatOutcome.PASS, RandomEntryTest.run(strong, BacktestLabEngine.run(strong), 7, policy)!!.outcome)
        val plain = request((100 until 7_900 step 80).toSet())
        assertEquals(StatOutcome.FAIL, RandomEntryTest.run(plain, BacktestLabEngine.run(plain), 7, policy)!!.outcome)
        val few = request(setOf(100, 300))
        assertEquals(StatOutcome.INCONCLUSIVE, RandomEntryTest.run(few, BacktestLabEngine.run(few), 7, policy)!!.outcome)
        assertNull(RandomEntryTest.run(strong, BacktestLabEngine.run(strong), 7, policy) { true })
    }

    /** Trades whose states come in runs, and whose results follow each other and spread more in some states. [loss] is lost in a range. */
    private fun trades(random: Random, n: Int, loss: Double): List<SimulatedTrade> {
        val states = listOf(RegimeClassifier.TRENDING_UP, RegimeClassifier.TRENDING_DOWN, RegimeClassifier.RANGE, RegimeClassifier.TRANSITION)
        var state = 0
        var before = 0.0
        return List(n) {
            if (random.nextInt(8) == 0) state = random.nextInt(4)
            before = 0.3 * before + random.nextGaussian()
            template.copy(entryRegime = states[state], rMultiple = before * (1 + 0.3 * state) - if (state == 2) loss else 0.0)
        }
    }
    private val template by lazy { series(1_000).let { BacktestLabEngine.run(BacktestLabRequest(ResearchStrategyFactory.baseTrend(), it)).trades.first() } }

    @Test fun aStateThatDoesNotMatterIsRarelyNamed() {
        val p = (1L..400L).map { StateTest.run(trades(Random(it), 300, 0.0))!!.p }
        val share = p.count { it <= 0.05 } / 400.0
        assertTrue("$share", share in 0.02..0.085)
        assertTrue("${p.average()}", p.average() in 0.45..0.55)
    }

    @Test fun theStateInWhichARuleLosesIsNamed() {
        val found = (1L..40L).map { StateTest.run(trades(Random(it), 400, 1.2))!! }
        assertTrue("${found.count { it.p <= 0.05 && it.state == RegimeClassifier.RANGE }}", found.count { it.p <= 0.05 && it.state == RegimeClassifier.RANGE } >= 34)
        val one = found.first()
        assertEquals(4, one.compared.size)
        assertEquals(400, one.trades + one.otherTrades)
        assertTrue(one.meanR < one.otherMeanR)
        assertTrue(one.text(), one.matters && one.text().startsWith("Trades in the state range did worst: -") && one.text().endsWith(" % of cases."))
        val chance = (1L..40L).map { StateTest.run(trades(Random(it), 300, 0.0))!! }.first { !it.matters }
        assertTrue(chance.text(), chance.text().endsWith(" % of cases, so it says nothing about the rule."))
        assertNull("too few trades outside of the state", StateTest.run(List(50) { template.copy(entryRegime = if (it < 40) "RANGE" else "TRANSITION") }))
        assertNull("the start of a history has no state", StateTest.run(List(100) { template.copy(entryRegime = if (it < 50) "UNKNOWN" else "RANGE") }.filter { it.entryRegime == "UNKNOWN" }))
    }

    @Test fun matchedReturnsNeedACertainAdvantage() {
        val random = Random(1)
        val draws = DoubleArray(47) { random.nextGaussian() }
        val noise = DoubleArray(47) { draws[it] - draws.average() }
        fun outcome(own: Double, other: Double) = MatchedReturns(DoubleArray(47) { noise[it] + own }, DoubleArray(47) { other }).verdict(StatPolicy.DEFAULT, 3).outcome
        assertEquals(StatOutcome.PASS, outcome(1.0, 0.0))
        assertEquals("better than the baseline but not than doing nothing", StatOutcome.INCONCLUSIVE, outcome(0.0, -3.0))
        assertEquals("profitable but worse than the baseline", StatOutcome.FAIL, outcome(1.0, 3.0))
        assertEquals(StatOutcome.INCONCLUSIVE, MatchedReturns(DoubleArray(5) { 1.0 }, DoubleArray(5)).verdict(StatPolicy.DEFAULT, 3).outcome)
    }

    @Test fun theWindowsAddUpToTheWholeRun() {
        val s = series(3_000)
        val b = BacktestLabRequest(ResearchStrategyFactory.baseTrend(), s, workspace = SeriesWorkspace(s))
        val a = b.copy(costs = ExecutionCosts(slippagePct = 0.0))
        val m = MatchedReturns.measure(a, b, 300, 2_699, 24)!!
        val whole = BacktestLabEngine.run(b.copy(startIndex = 300, endIndex = 2_699)).metrics!!.netReturnPct
        assertEquals(24, m.baseline.size)
        assertEquals(whole, (m.baseline.fold(1.0) { x, r -> x * (1 + r / 100) } - 1) * 100, 1e-6)
        assertTrue("without costs it does better", m.candidate.sum() > m.baseline.sum())
    }
}
