package com.fot.core.autonomous.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.sqrt

class ErrorBudgetTest {
    @Test fun allTestsTogetherNeverSpendMoreThanThereIs() {
        val alone = (1..100_000).sumOf { ErrorBudget.level(it) }
        assertTrue("$alone", alone > 0.024 && alone <= ErrorBudget.ERROR / 2)
        // After one discovery the budget is the whole error, and each further one earns the same again.
        val one = (6..100_000).sumOf { ErrorBudget.level(it, listOf(5)) } + (1..5).sumOf { ErrorBudget.level(it) }
        assertTrue("$one", one > 0.048 && one <= ErrorBudget.ERROR)
        assertTrue(ErrorBudget.level(20, listOf(18)) > 10 * ErrorBudget.level(20))
        assertTrue(ErrorBudget.level(20, listOf(18, 19)) > ErrorBudget.level(20, listOf(18)))
        assertTrue((1..500).zipWithNext().all { (a, b) -> ErrorBudget.level(b) < ErrorBudget.level(a) })
    }

    @Test fun studentsTailIsTheOneOfTheTables() {
        // Upper 2.5 %, 0.5 % and 0.05 % points of printed tables.
        for ((t, freedom, tail) in listOf(Triple(2.0227, 39.0, 0.025), Triple(12.7062, 1.0, 0.025), Triple(3.2498, 9.0, 0.005), Triple(3.6460, 30.0, 0.0005), Triple(0.0, 7.0, 0.5)))
            assertEquals(tail, StatMath.studentTail(t, freedom), tail * 0.001)
        assertEquals(0.975, StatMath.studentTail(-2.0227, 39.0), 1e-4)
        assertEquals(0.0, StatMath.studentTail(Double.POSITIVE_INFINITY, 5.0), 0.0)
        assertEquals("a large sample is normal", 1 - StatMath.normalCdf(3.0), StatMath.studentTail(3.0, 1e6), 1e-6)
    }

    /** 200 rules without any effect and ten with one, in a mixed order, each measured in 40 windows. */
    @Test fun manyUselessRulesGiveAlmostNoDiscovery() {
        val random = Random(11)
        var wrongAlone = 0
        var wrong = 0
        var right = 0
        val rounds = 20
        repeat(rounds) {
            val works = BooleanArray(210).also { list -> while (list.count { it } < 10) list[random.nextInt(210)] = true }
            val found = ArrayList<Int>()
            works.forEachIndexed { i, real ->
                val x = DoubleArray(40) { random.nextGaussian() + if (real) 0.7 else 0.0 }
                val chance = StatMath.studentTail(x.average() / sqrt(StatMath.variance(x) / 40), 39.0)
                if (!real && chance <= ErrorBudget.ERROR) wrongAlone++
                if (chance <= ErrorBudget.level(i + 1, found)) { found += i + 1; if (real) right++ else wrong++ }
            }
        }
        assertTrue("alone: ${wrongAlone / rounds.toDouble()} of 200", wrongAlone / rounds.toDouble() in 8.0..12.0)
        assertTrue("together: $wrong in $rounds rounds", wrong <= rounds / 2)
        assertTrue("real ones: ${right / rounds.toDouble()} of 10", right / rounds.toDouble() > 3)
    }

    @Test fun theChanceOfAMeanIsRightWithAndWithoutMemory() {
        val random = Random(5)
        for (memory in listOf(0.0, 0.4)) {
            val chances = List(400) { run ->
                var last = 0.0
                BlockBootstrap.meanTest(DoubleArray(60) { last = memory * last + random.nextGaussian(); last }, 0.05, 300, run.toLong())!!.chance
            }
            for (limit in listOf(0.01, 0.05, 0.2)) {
                val share = chances.count { it <= limit } / 400.0
                // Known limit: in 60 values the resamples find only a part of a strong memory, so the chance is then too small.
                assertTrue("memory $memory: $share below $limit", share <= (if (memory == 0.0) 1.3 * limit + 0.01 else 2 * limit + 0.03) && share >= limit / 3)
            }
        }
        val clear = BlockBootstrap.meanTest(DoubleArray(40) { 1 + 0.5 * random.nextGaussian() }, 0.05, 300, 1)!!
        assertTrue("below what the resamples can show: ${clear.chance}", clear.chance < 1e-6 && clear.low > 0)
        assertEquals("the same value every time", 0.0, BlockBootstrap.meanTest(DoubleArray(40) { 1.0 }, 0.05, 300, 1)!!.chance, 0.0)
        assertEquals(1.0, BlockBootstrap.meanTest(DoubleArray(40) { 0.0 }, 0.05, 300, 1)!!.chance, 0.0)
    }
}
