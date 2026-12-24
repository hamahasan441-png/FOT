package com.fot.core.autonomous.research

import com.fot.core.autonomous.P22TestFixtures
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.strategy.dsl.Operand
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.dsl.RuleOperator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp
import kotlin.random.Random

class BinaryContractStudyTest {
    private val base = ResearchStrategyFactory.baseTrend()

    private fun walk(count: Int, seed: Int, up: Double = 0.0): MarketSeries {
        val random = Random(seed)
        var price = 100.0
        return P22TestFixtures.series().copy(candles = (0 until count).map { i ->
            val open = price
            price *= exp(up + (random.nextDouble() - 0.5) * 0.01)
            P22TestFixtures.candle(i, open, maxOf(open, price) * 1.001, minOf(open, price) * 0.999, price)
        })
    }

    @Test fun the_share_that_pays_follows_from_payout_and_refund() {
        assertEquals(1 / 1.8, BinaryTerms(5, 80.0).breakEven, 1e-12)
        assertEquals(0.5, BinaryTerms(5, 100.0).breakEven, 1e-12)
        assertEquals(0.9 / 1.6, BinaryTerms(5, 70.0, 10.0).breakEven, 1e-12)
        listOf({ BinaryTerms(0, 80.0) }, { BinaryTerms(1, 0.0) }, { BinaryTerms(1, 80.0, 100.0) }, { BinaryTerms(1, Double.NaN) }).forEach { assertThrows(IllegalArgumentException::class.java) { it() } }
    }

    @Test fun a_contract_starts_after_the_signal_and_settles_at_its_expiry() {
        val s = walk(3_000, 1)
        val r = BinaryContractStudy.run(base, s, BinaryTerms(4, 80.0))
        assertTrue("${r.contracts.size}", r.contracts.size > 20)
        r.contracts.forEach { c ->
            assertEquals(c.signalIndex + 1, c.entryIndex)
            assertEquals(s.candles[c.entryIndex].open, c.strike, 0.0)
            assertEquals(s.candles[c.signalIndex + 4].close, c.settledAt, 0.0)
            assertEquals(if (c.up) c.settledAt > c.strike else c.settledAt < c.strike, c.won)
        }
        r.contracts.zipWithNext().forEach { (a, b) -> assertTrue("one contract at a time", b.signalIndex >= a.signalIndex + 4) }
        assertEquals(r.wonShare * 80 - (1 - r.wonShare) * 100, r.meanPct, 1e-9)
    }

    @Test fun a_missing_price_is_left_out_and_a_tie_is_lost() {
        val s = walk(3_000, 1)
        val first = BinaryContractStudy.run(base, s, BinaryTerms(4, 80.0)).contracts.first()
        val gap = BinaryContractStudy.run(base, s.copy(candles = s.candles.filterIndexed { i, _ -> i != first.signalIndex + 2 }), BinaryTerms(4, 80.0))
        assertTrue(gap.withoutPrice >= 1)
        assertTrue(gap.contracts.none { it.signalIndex == first.signalIndex })
        val at = first.signalIndex + 4
        val tied = BinaryContractStudy.run(base, s.copy(candles = s.candles.take(at + 1).mapIndexed { i, c ->
            if (i != at) c else c.copy(close = first.strike, high = maxOf(c.high, first.strike), low = minOf(c.low, first.strike)) }), BinaryTerms(4, 80.0))
        assertEquals(1, tied.ties)
        assertEquals(false, tied.contracts.last().won)
    }

    @Test fun later_bars_change_no_settled_contract() {
        val s = walk(3_000, 1)
        val whole = BinaryContractStudy.run(base, s, BinaryTerms(4, 80.0)).contracts
        val part = BinaryContractStudy.run(base, s.copy(candles = s.candles.take(1_500)), BinaryTerms(4, 80.0)).contracts
        assertEquals(whole.filter { it.signalIndex + 4 < 1_500 }, part)
    }

    /** The entry rule of this strategy is true on every bar, so there are many contracts. */
    @Test fun noise_is_not_an_edge_and_a_payout_below_one_costs() {
        val often = base.copy(entryRules = RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(0.0)), regimeFilters = emptyList())
        val runs = (1..20).map { BinaryContractStudy.run(often, walk(3_000, it), BinaryTerms(5, 100.0)) }
        assertTrue(runs.all { it.contracts.size >= BinaryContractStudy.LEAST_CONTRACTS })
        assertTrue("${runs.count { it.verdict == BinaryVerdict.ABOVE }}", runs.count { it.verdict == BinaryVerdict.ABOVE } <= 2)
        assertEquals("a fair coin loses at 70 percent", BinaryVerdict.BELOW, BinaryContractStudy.run(often, walk(3_000, 3), BinaryTerms(5, 70.0)).verdict)
        assertEquals("a strong drift is found", BinaryVerdict.ABOVE, BinaryContractStudy.run(often, walk(3_000, 3, up = 0.003), BinaryTerms(5, 80.0)).verdict)
        assertEquals(BinaryVerdict.TOO_FEW, BinaryContractStudy.run(often, walk(200, 3), BinaryTerms(5, 80.0)).verdict)
    }

    @Test fun the_exact_chance_is_right() {
        assertEquals(0.623046875, BinaryContractStudy.atLeast(5, 10, 0.5), 1e-12)
        assertEquals(1.0, BinaryContractStudy.atLeast(0, 10, 0.5), 0.0)
        assertEquals(0.001, BinaryContractStudy.atLeast(3, 3, 0.1), 1e-12)
    }
}
