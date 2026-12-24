package com.fot.core.autonomous.research

import com.fot.core.autonomous.P22TestFixtures
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.live.LiveScene
import com.fot.core.autonomous.live.ResearchEventKind
import com.fot.core.autonomous.live.ResearchEvents
import com.fot.core.autonomous.live.ResearchProbe
import com.fot.core.model.Candle
import com.fot.core.strategy.catalog.StrategyCatalog
import com.fot.core.strategy.model.StopRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp
import kotlin.random.Random

class EvolvingWalkForwardTest {
    /** Prices by lot: enough losing trades to learn from, and nothing real to find. */
    private fun series(count: Int, seed: Int = 1): MarketSeries {
        val random = Random(seed)
        var price = 100.0
        val bars = (0 until count).map { i ->
            val open = price
            price *= exp((random.nextDouble() - 0.5) * 0.012)
            val high = maxOf(open, price) * (1 + random.nextDouble() * 0.003)
            val low = minOf(open, price) * (1 - random.nextDouble() * 0.003)
            P22TestFixtures.candle(i, open, high, low, price)
        }
        return P22TestFixtures.series().copy(candles = bars)
    }

    private val rules = EvolutionRules(inSampleBars = 500, testBars = 150, minTrades = 2, leastFailures = 2, leastGain = 0.0)
    private val base = ResearchStrategyFactory.baseTrend()
    private fun request(s: MarketSeries, r: EvolutionRules = rules) = EvolutionRequest(base, s, r, P22TestFixtures.realisticCosts(), PositionManagement(maxBarsInTrade = 20))
    private val data = series(5_000)
    private val report by lazy { EvolvingWalkForward.run(request(data)) }

    @Test fun the_strategy_changes_only_between_tests_and_each_test_is_one_frozen_version() {
        assertTrue("versions ${report.versions.size}", report.versions.size > 1)
        assertEquals(1, report.windows.first().version)
        assertEquals(base, report.windows.first().strategy)
        assertTrue(report.windows.first().tried.isEmpty())
        report.windows.zipWithNext().forEach { (a, b) ->
            assertEquals("no gap and no overlap", a.plan.testEnd + 1, b.plan.testStart)
            assertTrue("training and check end before the test", b.plan.trainEnd < b.plan.validationStart && b.plan.validationEnd < b.plan.testStart)
            val taken = b.tried.filter { it.taken }
            assertEquals(if (a.version == b.version) 0 else 1, taken.size)
            assertEquals(a.version == b.version, a.strategy == b.strategy)
            taken.forEach { assertTrue("${it.because} has an answer of the list", it.change in StrategyChange.answers(it.because!!)) }
        }
        // The stored version gives the trades of its window again, so nothing changed inside the test.
        report.windows.forEach { w ->
            val again = BacktestLabEngine.run(BacktestLabRequest(w.strategy, data, costs = P22TestFixtures.realisticCosts(), warmUpBars = rules.warmUpBars, startIndex = w.plan.testStart, endIndex = w.plan.testEnd,
                positionManagement = PositionManagement(maxBarsInTrade = 20)))
            assertEquals(again.trades, w.trades)
        }
    }

    /** What happens later cannot change a choice or a result that was made before. */
    @Test fun later_bars_change_nothing_before_them() {
        val cut = report.windows[report.windows.size / 2]
        val end = cut.plan.testEnd
        val other = series(5_000, seed = 99).candles
        val scale = data.candles[end].close / other[end].close
        val changed = data.copy(candles = data.candles.take(end + 1) + other.drop(end + 1).map { Candle(it.openTimeEpochMs, it.open * scale, it.high * scale, it.low * scale, it.close * scale, it.volume) })
        val again = EvolvingWalkForward.run(request(changed))
        val n = report.windows.indexOf(cut) + 1
        assertEquals(report.windows.take(n), again.windows.take(n))
        assertNotEquals(report.windows.drop(n).map { it.returnPct }, again.windows.drop(n).map { it.returnPct })
        assertEquals(report.windows.take(n), EvolvingWalkForward.run(request(data.copy(candles = data.candles.take(end + 1)))).windows)
    }

    @Test fun it_gives_the_same_result_again_and_while_it_is_watched() {
        val events = ResearchEvents()
        val watched = ResearchProbe.within(events, "evolve") { EvolvingWalkForward.run(request(data)) }
        assertEquals(report, watched)
        val said = events.since(0)
        val frozen = said.filter { it.kind == ResearchEventKind.WALK_FORWARD_WINDOW_FROZEN }
        assertEquals(report.windows.map { "V${it.version}" }, frozen.map { it.text })
        assertEquals(report.windows.sumOf { it.tried.size }, said.count { it.kind == ResearchEventKind.HYPOTHESIS_CREATED })
        assertEquals(report.windows.sumOf { w -> w.tried.count { it.taken } }, said.count { it.kind == ResearchEventKind.CANDIDATE_VALIDATED })
        assertEquals("only the frozen version is drawn", report.windows.size, said.count { it.kind == ResearchEventKind.BACKTEST_COMPLETED })
        assertTrue(said.any { it.kind == ResearchEventKind.FAILURE_DETECTED && it.price != null })
        assertEquals(report.windows.size, LiveScene.after(null, said)!!.windows.size)
    }

    @Test fun the_unchanged_strategy_runs_through_the_same_windows_and_every_trial_is_counted() {
        val w = report.windows[3]
        val plain = BacktestLabEngine.run(BacktestLabRequest(base, data, costs = P22TestFixtures.realisticCosts(), warmUpBars = rules.warmUpBars, startIndex = w.plan.testStart, endIndex = w.plan.testEnd, positionManagement = PositionManagement(maxBarsInTrade = 20)))
        assertEquals(plain.metrics!!.netReturnPct, w.unchangedPct, 1e-12)
        assertEquals(plain.trades.size, w.unchangedTrades)
        assertTrue(report.tested.containsAll(report.versions))
        assertTrue("refused changes and changes by lot count too", report.tested.size > report.versions.size)
        assertEquals(report.tested.size, report.tested.distinct().size)
        assertTrue(report.purge.holdingPeriodKnown)
    }

    /** Measured on real prices: a filter makes a losing strategy lose less, and that must not read like a success. */
    @Test fun a_smaller_loss_from_fewer_trades_is_called_no_edge() {
        val r = (1..8).map { EvolvingWalkForward.run(request(series(5_000, it))) }.first { r ->
            r.versions.size > 1 && r.compoundedPct <= 0 && r.windows.sumOf { it.trades.size } < r.windows.sumOf { it.unchangedTrades } }
        assertTrue("${r.reasons}", r.reasons.any { "trading less is no edge" in it })
        assertTrue(r.gainOverLotRange?.let { it.first > 0 } == true || r.reasons.any { "not shown that the look at the failures" in it })
    }

    @Test fun few_windows_give_no_answer_and_a_stop_is_said() {
        val short = EvolvingWalkForward.run(request(series(1_500)))
        assertTrue(short.windows.size in 2 until EvolvingWalkForward.LEAST_WINDOWS)
        assertEquals(EvolutionVerdict.TOO_SHORT, short.verdict)
        assertNull(short.gainRange)
        var asked = 0
        val stopped = EvolvingWalkForward.run(request(data).copy(interrupted = { ++asked > 3 }))
        assertTrue(stopped.stopped)
        assertEquals(report.windows.take(3), stopped.windows)
        assertTrue(stopped.reasons.any { it.startsWith("Stopped after 3") })
    }

    /** On prices without any order no change can help, and a test that is fair says so almost always. */
    @Test fun noise_gives_no_help() {
        var changed = 0
        val helped = (1..8).count { seed ->
            val r = EvolvingWalkForward.run(request(series(5_000, seed)))
            assertTrue("${r.windows.size}", r.windows.size >= EvolvingWalkForward.LEAST_WINDOWS)
            changed += r.versions.size - 1
            r.verdict == EvolutionVerdict.HELPED
        }
        assertTrue("$helped of 8", helped <= 1)
        assertTrue("changes were made", changed > 0)
    }

    @Test fun every_change_gives_a_valid_strategy_with_its_parent() {
        (listOf(base) + StrategyCatalog.examples()).forEach { s ->
            StrategyChange.entries.forEach { c ->
                val changed = c.apply(s, 2) ?: return@forEach
                assertEquals(s.id, changed.id)
                assertEquals("${s.id}@${s.version}", changed.parentVersionId)
                assertTrue(changed.version.endsWith("+evolved.2"))
                if (changed.entryRules != s.entryRules) assertNull("the same filter twice changes nothing", c.apply(changed, 3))
            }
        }
        val wide = StrategyChange.WIDER_STOP.apply(base, 2)!!
        assertEquals((base.stopRule as StopRule.AtrMultiple).multiplier * 1.25, (wide.stopRule as StopRule.AtrMultiple).multiplier, 1e-12)
        assertEquals("a version is named once", "1.0.0+evolved.3", StrategyChange.CLOSER_TARGET.apply(wide, 3)!!.version)
    }
}
