package com.fot.core.autonomous.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FalseDiscoveryTest {
    @Test fun theChancesOfTheFirstPaperGiveItsAnswer() {
        // The 15 chances of the example of Benjamini and Hochberg (1995). At 5 % the first four are findings.
        val p = listOf(0.0001, 0.0004, 0.0019, 0.0095, 0.0201, 0.0278, 0.0298, 0.0344, 0.0459, 0.3240, 0.4262, 0.5719, 0.6528, 0.7590, 1.0)
        val q = FalseDiscovery.adjusted(p)
        assertEquals(4, q.count { it <= FalseDiscovery.LIMIT })
        assertEquals(0.0095 * 15 / 4, q[3], 1e-12)
        assertEquals("the best of all larger ranks counts", 0.0298 * 15 / 7, q[5], 1e-12)
        assertEquals(1.0, q.last(), 0.0)
    }

    @Test fun theOrderDoesNotMatterAndOneTestStaysAsItIs() {
        val p = listOf(0.04, 0.001, 0.9, 0.04, 0.2)
        val q = FalseDiscovery.adjusted(p)
        assertEquals(q.reversed(), FalseDiscovery.adjusted(p.reversed()))
        assertEquals(q[0], q[3], 0.0)
        assertEquals(listOf(0.03), FalseDiscovery.adjusted(listOf(0.03)))
        assertTrue(FalseDiscovery.adjusted(emptyList()).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { FalseDiscovery.adjusted(listOf(Double.NaN)) }
    }

    @Test fun tenUselessThingsRarelyGiveOneFinding() {
        val r = Random(4)
        val runs = 4_000
        val found = (1..runs).count { FalseDiscovery.adjusted(List(10) { r.nextDouble() }).any { it <= FalseDiscovery.LIMIT } }
        assertEquals(0.05, found.toDouble() / runs, 0.015)
        val plain = (1..runs).count { List(10) { r.nextDouble() }.any { it <= 0.05 } }
        assertTrue("without the correction it is about 40 of 100", plain > runs / 3)
    }
}
