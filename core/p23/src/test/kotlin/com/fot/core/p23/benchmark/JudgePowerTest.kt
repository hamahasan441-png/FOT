package com.fot.core.p23.benchmark

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The full test must find an effect that is there, also for a rule that trades seldom, and nothing where nothing is. When this
 * fails after a change of a check, the check costs more sight than it gives safety. [JudgePower] measures it with more seeds.
 */
class JudgePowerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val fast = JudgePower.Case(10_500, begins = 0.1, lasts = 4, drift = 0.0075)
    private val slow = JudgePower.Case(10_500, begins = 0.03, lasts = 12, drift = 0.03)

    @Test fun anEffectThatIsThereIsFoundWhateverTheSpeedOfTheRule() {
        val found = JudgePower.run(listOf(fast, slow), 4, tmp.newFolder())
        val lines = found.map { (case, all) -> JudgePower.line(case, all) }.joinToString("\n")
        assertTrue(lines, found.values.flatten().all { it.accepted })
        assertTrue("the slow rule trades seldom\n$lines", found.getValue(slow).all { it.trades in 120..240 })
    }

    @Test fun theOldJudgeNeverSawASlowRule() {
        val old = JudgePower.run(listOf(slow), 2, tmp.newFolder(), design = 3).getValue(slow)
        assertEquals(JudgePower.line(slow, old), 0, old.count { it.accepted })
    }

    @Test fun nothingIsFoundWhereNothingIs() {
        val none = fast.copy(drift = 0.0)
        val rising = slow.copy(drift = 0.0, market = 0.0006)
        val found = JudgePower.run(listOf(none, rising), 4, tmp.newFolder())
        val lines = found.map { (case, all) -> JudgePower.line(case, all) }.joinToString("\n")
        assertTrue(lines, found.values.flatten().none { it.accepted })
        assertTrue("many trades say no, and do not only fail to say yes\n$lines", found.getValue(none).all { it.verdict == "REJECTED" })
    }
}
