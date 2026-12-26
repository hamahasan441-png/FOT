package com.fot.core.p23.benchmark

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The measurement must find a rule that is there and must not find one that is not. All signals are made. */
class SignalTrustTest {
    private fun cases(n: Int, seed: Int, edge: Double): List<SignalTrust.Case> {
        val random = Random(seed)
        return List(n) { i ->
            val facts = DoubleArray(SignalTrust.FACTS.size) { random.nextDouble(-1.0, 1.0) }
            val r = if (random.nextDouble() < 0.4 + edge * facts[3]) 1.5 else -1.0
            SignalTrust.Case("MADE", i * 100L, i * 100L + 250, r, r - 0.1, facts)
        }
    }

    @Test fun aRuleThatIsThereIsFound() {
        val a = SignalTrust.judge(cases(1_500, 1, 0.3))!!
        assertTrue("${a.rank}", a.rank > 0.6)
        assertTrue("${a.chance}", a.chance < 0.01 && a.meanTrusted > a.meanAll && a.meanAll > a.meanOther)
        assertEquals("the later three fifths are judged, each once", 900, a.judged)
    }

    @Test fun luckIsNotCalledARule() {
        val found = (1..20).count { SignalTrust.judge(cases(600, 100 + it, 0.0))!!.chance < 0.05 }
        assertTrue("$found of 20", found <= 4)
    }

    @Test fun nothingIsLearnedFromASignalThatStillRan() {
        // Each made signal runs over the start of the next two, so those before a stretch are left out.
        val a = SignalTrust.judge(cases(600, 7, 0.0))!!
        a.folds.forEachIndexed { i, f -> assertEquals(240 + 60 * i - 2, f.learned) }
        assertNull("too few", SignalTrust.judge(cases(200, 7, 0.3)))
    }
}
