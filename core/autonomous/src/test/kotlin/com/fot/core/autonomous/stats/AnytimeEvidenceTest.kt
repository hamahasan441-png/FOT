package com.fot.core.autonomous.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class AnytimeEvidenceTest {
    /** Rules that win [win] times their risk or lose it. Returns after how many trades each one was called good, looked at after every trade. */
    private fun found(win: Double, edge: Double, level: Double, rules: Int, trades: Int, seed: Long): List<Int?> {
        val dice = Random(seed)
        val chance = (1 + edge) / (1 + win)
        return List(rules) {
            val values = List(trades) { if (dice.nextDouble() < chance) win else -1.0 }
            (10..trades step 10).firstOrNull { AnytimeEvidence.above(values.take(it)) >= AnytimeEvidence.limit(level) }
        }
    }

    @Test fun manyLooksAtNothingFindNothing() {
        for (win in listOf(1.0, 3.0)) {
            val wrong = found(win, 0.0, 0.05, 1_000, 600, 4).count { it != null }
            assertTrue("$wrong of 1000 useless rules that win $win", wrong <= 50)
        }
        assertEquals("a rule that loses is never found", 0, found(1.0, -0.1, 0.05, 300, 600, 5).count { it != null })
    }

    @Test fun aRealEdgeIsFoundInTheTimeThatIsForetold() {
        for ((edge, trades) in listOf(0.5 to 200, 0.3 to 400, 0.2 to 900)) {
            val times = found(1.0, edge, 0.0025, 200, trades, 6)
            val middle = times.map { it ?: Int.MAX_VALUE }.sorted()[100]
            val exact = List(1_000) { if (it < 1_000 * (1 + edge) / 2) 1.0 else -1.0 }
            val told = AnytimeEvidence.needed(exact, 0.0025)!!
            assertTrue("edge $edge: $middle, foretold $told", told in middle * 4 / 10..middle * 14 / 10)
        }
    }

    @Test fun oddValuesAreNoEvidence() {
        assertEquals(0.0, AnytimeEvidence.above(emptyList()), 1e-12)
        assertNull(AnytimeEvidence.needed(listOf(1.0), 0.05))
        assertNull(AnytimeEvidence.needed(listOf(1.0, -1.0), 0.05))
        assertNull(AnytimeEvidence.needed(listOf(1.0, 1.0), 0.05))
        // One loss of fifty times the risk ruins all five who bet on the rule, whatever it won before.
        assertEquals(Double.NEGATIVE_INFINITY, AnytimeEvidence.above(List(500) { 1.0 } + -50.0), 0.0)
        assertTrue(AnytimeEvidence.below(List(100) { -0.5 }) > AnytimeEvidence.limit(0.001))
    }
}
