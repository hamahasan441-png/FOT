package com.fot.core.autonomous.parity

import com.fot.core.autonomous.execution.TrainTestFold
import com.fot.core.autonomous.execution.TrainTestFoldPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V5 R01: fold boundaries of the two train/test walk-forwards now come from
 * [TrainTestFoldPlanner]. Each legacy loop is copied verbatim below (commit b61b08d) and the
 * planner must reproduce its boundaries exactly.
 */
class FoldPlanParityTest {
    private val totals = listOf(0, 1, 5, 30, 79, 80, 81, 82, 150, 300, 1_000)
    private val trains = listOf(1, 10, 40, 60, 120)
    private val tests = listOf(1, 5, 20, 30)
    private val steps = listOf(null, 1, 7, 30)

    @Test
    fun terminalAdapterFoldsMatchLegacySampleSplitter() {
        var cases = 0
        for (n in totals) for (tr in trains) for (te in tests) for (st in steps) {
            val step = st ?: te
            val expected = if (n <= 0) emptyList() else legacySampleSplitterRolling(n, tr, te, step)
            val actual = TrainTestFoldPlanner.rolling(n, tr, te, step)
            assertEquals("n=$n train=$tr test=$te step=$step", expected, actual)
            cases++
        }
        assertTrue(cases > 500)
    }

    @Test
    fun institutionalFoldsMatchLegacyCursorLoop() {
        for (n in totals) for (tr in trains) for (te in tests) {
            val expected = legacyInstitutionalFolds(n, tr, te)
            val actual = TrainTestFoldPlanner.rolling(n, tr, te, stepBars = te, firstBar = 1)
                .map { listOf(it.index, it.trainStart, it.trainEnd + 1, it.testStart, it.testEnd + 1) }
            assertEquals("n=$n train=$tr test=$te", expected, actual)
        }
    }

    @Test
    fun foldsAreOrderedDisjointAndInsideTheSeries() {
        for (f in TrainTestFoldPlanner.rolling(500, 60, 20, 13, firstBar = 3)) {
            assertTrue(f.trainStart <= f.trainEnd && f.trainEnd < f.testStart && f.testStart <= f.testEnd && f.testEnd <= 499)
        }
    }

    /** Verbatim pre-R01 `SampleSplitter.rolling` loop (core:strategy), mapped to [TrainTestFold]. */
    private fun legacySampleSplitterRolling(totalBars: Int, inSampleBars: Int, outOfSampleBars: Int, stepBars: Int): List<TrainTestFold> {
        val windows = ArrayList<TrainTestFold>()
        var inStart = 0
        while (true) {
            val inEnd = inStart + inSampleBars - 1
            val outStart = inEnd + 1
            val outEnd = outStart + outOfSampleBars - 1
            if (outEnd > totalBars - 1) break
            windows.add(TrainTestFold(windows.size, inStart, inEnd, outStart, outEnd))
            inStart += stepBars
        }
        return windows
    }

    /** Verbatim pre-R01 `InstitutionalBacktester.runWalkForward` fold loop: [fold, trainStart, trainEnd(excl), testStart, testEnd(excl)]. */
    private fun legacyInstitutionalFolds(n: Int, trainBars: Int, testBars: Int): List<List<Int>> {
        val out = ArrayList<List<Int>>()
        var fold = 0
        var cursor = 1
        while (cursor + trainBars + testBars <= n) {
            val trainStart = cursor
            val trainEnd = trainStart + trainBars
            val testStart = trainEnd
            val testEnd = minOf(n, testStart + testBars)
            out.add(listOf(fold, trainStart, trainEnd, testStart, testEnd))
            fold++
            cursor += testBars
        }
        return out
    }
}
