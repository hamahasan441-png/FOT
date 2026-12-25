package com.fot.core.autonomous

import com.fot.core.autonomous.execution.BarRules
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.FuturesState
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.TargetRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Prices are whole numbers here, so every comparison is exact. */
class BarRulesTest {
    private val management = PositionManagement(breakevenAtR = 1.0, trailingStopAtrMultiple = 2.0, partialExitAtR = 1.5, partialExitFraction = 0.5)
    private fun rules(range: Double? = 8.0, stop: StopRule = StopRule.AtrMultiple(1.5, 14), target: TargetRule = TargetRule.RiskReward(2.0), costs: ExecutionCosts = ExecutionCosts(), m: PositionManagement = management) =
        BarRules(P22TestFixtures.simpleStrategy(minRiskReward = 0.01).copy(stopRule = stop, targetRule = target), costs, m) { List(3) { range } }

    /** A bar and the steps of one that made it. */
    private fun path(r: Random, from: Int): Pair<Candle, List<Int>> {
        val steps = ArrayList<Int>().apply { add(from) }
        repeat(60) { steps += steps.last() + if (r.nextBoolean()) 1 else -1 }
        return Candle(0L, from.toDouble(), steps.max().toDouble(), steps.min().toDouble(), steps.last().toDouble(), 100.0) to steps
    }

    /** What the bar says is never better than what really happened inside of it, and it is the same when only one price was touched. */
    @Test fun anExitIsNeverBetterThanThePathInsideTheBar() {
        val r = Random(3)
        var both = 0
        var gaps = 0
        repeat(20_000) { case ->
            val long = r.nextBoolean()
            val direction = if (long) Direction.LONG else Direction.SHORT
            val entry = 1_000
            val stop = if (long) entry - 1 - r.nextInt(12) else entry + 1 + r.nextInt(12)
            val target = if (long) entry + 1 + r.nextInt(12) else entry - 1 - r.nextInt(12)
            val (bar, steps) = path(r, entry - 16 + r.nextInt(33))
            val end = steps.firstOrNull { if (long) it <= stop || it >= target else it >= stop || it <= target }
            val said = rules().forced(direction, stop.toDouble(), target.toDouble(), bar)
            if (end == null) return@repeat assertNull("case $case", said)
            val real = BarRules.gain(direction, entry.toDouble(), end.toDouble(), 1.0)
            val gain = BarRules.gain(direction, entry.toDouble(), said!!.price, 1.0)
            if (said.both) { both++; assertTrue("case $case: $gain is better than $real", gain <= real); assertEquals("STOP_LOSS", said.reason) } else assertEquals("case $case", real, gain, 0.0)
            if (steps.first() == end) gaps++
        }
        assertTrue("$both bars touched both prices and $gaps opened beyond one", both > 500 && gaps > 500)
    }

    /** The stop knows the bars up to the signal and no later one, and it is never inside the noise. */
    @Test fun aStopBehindTheStructureReadsOnlyClosedBars() {
        val r = Random(5)
        val bars = List(40) { i -> val p = 1_000 + r.nextInt(60); Candle(i * 60_000L, p.toDouble(), p + 6.0, p - 6.0, p + 1.0, 1.0) }
        val rule = StopRule.Structure(bars = 5, padding = 0.25)
        val strategy = P22TestFixtures.simpleStrategy(minRiskReward = 0.01).copy(stopRule = rule)
        fun at(i: Int, seen: List<Candle>, entry: Double, d: Direction) = BarRules(strategy, ExecutionCosts(), management, { seen }) { List(40) { 8.0 } }.stop(d, entry, i)
        for (i in 4 until 39) {
            val low = bars.subList(i - 4, i + 1).minOf { it.low }
            val high = bars.subList(i - 4, i + 1).maxOf { it.high }
            assertEquals(low - 2.0, at(i, bars, low + 50, Direction.LONG)!!, 1e-9)
            assertEquals(high + 2.0, at(i, bars, high - 50, Direction.SHORT)!!, 1e-9)
            assertEquals("later bars change nothing", at(i, bars.subList(0, i + 1), low + 50, Direction.LONG)!!, at(i, bars, low + 50, Direction.LONG)!!, 0.0)
            assertEquals("half of the range at least", low + 1 - 4.0, at(i, bars, low + 1, Direction.LONG)!!, 1e-9)
            assertEquals("the price is already beyond the bars", low - 3 - 4.0, at(i, bars, low - 3, Direction.LONG)!!, 1e-9)
            assertEquals("the entry does not move the stop", at(i, bars, low + 50, Direction.LONG)!!, at(i, bars, low + 9, Direction.LONG)!!, 0.0)
        }
        assertNull("too few bars", at(3, bars, 2_000.0, Direction.LONG))
    }

    /** With the shorter bars inside of it a bar says what really happened, except when a shorter one touched both prices too. */
    @Test fun shorterBarsSayWhatCameFirst() {
        val r = Random(8)
        var target = 0
        var stop = 0
        var unknown = 0
        repeat(20_000) { case ->
            val long = r.nextBoolean()
            val direction = if (long) Direction.LONG else Direction.SHORT
            val low = 1_000 - 1 - r.nextInt(6)
            val high = 1_000 + 1 + r.nextInt(6)
            val (bar, steps) = path(r, 1_000)
            val inside = steps.windowed(7, 6).mapIndexed { i, part -> Candle(i * 60_000L, part.first().toDouble(), part.max().toDouble(), part.min().toDouble(), part.last().toDouble(), 1.0) }
            val (s, t) = (if (long) low to high else high to low).let { it.first.toDouble() to it.second.toDouble() }
            val alone = rules().forced(direction, s, t, bar)
            val said = rules().forced(direction, s, t, bar, inside)
            if (alone?.both != true) { assertEquals("case $case", alone?.price, said?.price); return@repeat }
            val first = steps.first { it <= low || it >= high }.toDouble()
            when {
                said!!.both -> { unknown++; assertEquals("STOP_LOSS", said.reason) }
                else -> { assertEquals("case $case", first, said.price, 0.0); if (said.reason == "TAKE_PROFIT") target++ else stop++ }
            }
            assertTrue("bars that do not reach the high or the low say nothing", rules().forced(direction, s, t, bar, inside.drop(1))!!.both || inside.drop(1).isEmpty())
            assertTrue(rules().forced(direction, s, t, bar, emptyList())!!.both && rules().forced(direction, s, t, bar, null)!!.both)
        }
        assertTrue("target $target, stop $stop, unknown $unknown", target > 500 && stop > 500 && unknown in 1 until target)
    }

    /** Long and short are one rule: a market that is turned around gives the same answers. */
    @Test fun aMarketTurnedAroundGivesTheSameAnswers() {
        val r = Random(5)
        fun turned(x: Double) = 4_096.0 - x
        for (rule in listOf(rules(), rules(target = TargetRule.AtrMultiple(2.5, 14)))) repeat(2_000) {
            val entry = 1_000.0 + r.nextInt(3_000)
            val (bar, _) = path(r, entry.toInt() - 30 + r.nextInt(61))
            val other = bar.copy(open = turned(bar.open), high = turned(bar.low), low = turned(bar.high), close = turned(bar.close))
            val stop = rule.stop(Direction.LONG, entry, 1)!!
            val target = rule.target(Direction.LONG, entry, stop, 1)!!
            assertEquals(turned(stop), rule.stop(Direction.SHORT, turned(entry), 1)!!, 0.0)
            assertEquals(turned(target), rule.target(Direction.SHORT, turned(entry), turned(stop), 1)!!, 0.0)
            assertTrue(rule.around(Direction.LONG, entry, stop, target) && rule.around(Direction.SHORT, turned(entry), turned(stop), turned(target)) && !rule.around(Direction.SHORT, entry, stop, target))
            assertEquals(rule.forced(Direction.LONG, stop, target, bar)?.let { Triple(it.reason, it.price, it.both) }, rule.forced(Direction.SHORT, turned(stop), turned(target), other)?.let { Triple(it.reason, turned(it.price), it.both) })
            assertEquals(rule.part(Direction.LONG, entry, 12.0, bar), rule.part(Direction.SHORT, turned(entry), 12.0, other)?.let(::turned))
            assertEquals(rule.breakeven(Direction.LONG, entry, 12.0, stop, bar), rule.breakeven(Direction.SHORT, turned(entry), 12.0, turned(stop), other)?.let(::turned))
            assertEquals(rule.trailing(Direction.LONG, stop, bar, 1), rule.trailing(Direction.SHORT, turned(stop), other, 1)?.let(::turned))
        }
    }

    /** Nobody knows whether a position that ended in the bar was still open when the funding inside of it was paid, so it pays and does not receive. */
    @Test fun oneSidePaysTheFundingOfTheOther() {
        val bar = Candle(0L, 100.0, 120.0, 90.0, 110.0, 5.0, futures = FuturesState(fundingInside = 0.25, fundingAtClose = -0.5))
        assertEquals(27.5, BarRules.fundingInside(Direction.LONG, bar), 0.0)
        assertEquals(-55.0, BarRules.fundingAtClose(Direction.LONG, bar), 0.0)
        assertEquals(0.0, BarRules.fundingInside(Direction.SHORT, bar), 0.0)
        assertEquals("a short that is still open gets it", 55.0 - 27.5, BarRules.fundingAtClose(Direction.SHORT, bar), 0.0)
        for (d in listOf(Direction.LONG, Direction.SHORT)) for (none in listOf(bar.copy(futures = null), bar.copy(futures = FuturesState(fundingRate = 0.1, openInterest = 5.0)))) {
            assertEquals(0.0, BarRules.fundingInside(d, none) + BarRules.fundingAtClose(d, none), 0.0)
        }
    }

    @Test fun aStopNeverMovesAwayFromThePrice() {
        val r = Random(7)
        var moved = 0
        repeat(5_000) {
            val (bar, _) = path(r, 1_000)
            val stop = 960.0 + r.nextInt(40)
            for (next in listOfNotNull(rules().breakeven(Direction.LONG, 990.0, 8.0, stop, bar), rules().trailing(Direction.LONG, stop, bar, 1))) {
                assertTrue("$stop -> $next", next >= stop)
                if (next > stop) moved++
            }
        }
        assertTrue("$moved", moved > 1_000)
    }

    @Test fun whatIsNotPlannedOrNotKnownDoesNothing() {
        val bar = Candle(0L, 100.0, 200.0, 50.0, 150.0, 0.0)
        val none = rules(m = PositionManagement())
        assertNull(none.part(Direction.LONG, 100.0, 10.0, bar)); assertNull(none.breakeven(Direction.LONG, 100.0, 10.0, 90.0, bar)); assertNull(none.trailing(Direction.LONG, 90.0, bar, 1))
        for (unknown in listOf(null, 0.0, Double.NaN)) {
            assertNull(rules(unknown).stop(Direction.LONG, 100.0, 1)); assertNull(rules(unknown, target = TargetRule.AtrMultiple(1.0, 14)).target(Direction.LONG, 100.0, 90.0, 1)); assertNull(rules(unknown).trailing(Direction.LONG, 90.0, bar, 1))
        }
        assertNull("a bar that does not exist has no range", rules().stop(Direction.LONG, 100.0, 9))
        assertEquals("a bar without volume fills a quarter", 0.25, rules(costs = ExecutionCosts(allowPartialFills = true, partialFillVolumeThreshold = 600.0)).share(bar), 0.0)
        assertEquals(1.0, rules().share(bar), 0.0)
    }
}
