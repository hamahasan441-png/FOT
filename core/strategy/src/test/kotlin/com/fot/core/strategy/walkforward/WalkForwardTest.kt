@file:Suppress("DEPRECATION")

package com.fot.core.strategy.walkforward

import com.fot.core.strategy.TestFixtures
import com.fot.core.strategy.dsl.Operand
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.dsl.RuleOperator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WalkForwardTest {
    @Test
    fun rollingSplitterProducesNonOverlappingInAndOutOfSampleWindows() {
        val windows = SampleSplitter.rolling(totalBars = 300, inSampleBars = 60, outOfSampleBars = 30, stepBars = 30)
        assertEquals(8, windows.size)
        windows.forEachIndexed { i, w ->
            assertEquals(i, w.index)
            assertEquals(60, w.inSampleEnd - w.inSampleStart + 1)
            assertEquals(30, w.outOfSampleEnd - w.outOfSampleStart + 1)
            assertEquals(w.inSampleEnd + 1, w.outOfSampleStart)
            if (i > 0) assertEquals(windows[i - 1].outOfSampleEnd + 1, w.outOfSampleStart)
        }
        assertEquals(0, windows.first().inSampleStart)
        assertTrue(windows.last().outOfSampleEnd <= 299)
    }

    @Test
    fun rollingSplitterReturnsEmptyWhenNotEnoughBarsAndRejectsInvalidSizes() {
        assertTrue(SampleSplitter.rolling(totalBars = 50, inSampleBars = 40, outOfSampleBars = 20).isEmpty())
        val failures = listOf(
            runCatching { SampleSplitter.rolling(0, 10, 5) }.isFailure,
            runCatching { SampleSplitter.rolling(100, 0, 5) }.isFailure,
            runCatching { SampleSplitter.rolling(100, 10, 0) }.isFailure,
            runCatching { SampleSplitter.rolling(100, 10, 5, 0) }.isFailure,
        )
        assertTrue(failures.all { it })
    }

    @Test
    fun runnerSelectsBestInSampleVariantAndEvaluatesItOutOfSample() {
        val candles = TestFixtures.waveSeries(300)
        val base = TestFixtures.simpleStrategy(
            entry = RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(108.0)),
            exit = RuleExpr.Condition(Operand.Close, RuleOperator.LT, Operand.Constant(103.0)),
        )
        val variantB = base.copy(
            id = "test.variant.b",
            version = "1.0.1",
            entryRules = RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(106.0)),
            exitRules = RuleExpr.Condition(Operand.Close, RuleOperator.LT, Operand.Constant(104.0)),
        )
        val request = WalkForwardRequest(
            variants = listOf(
                WalkForwardVariant("variant-a", base),
                WalkForwardVariant("variant-b", variantB),
            ),
            candles = candles,
            initialEquity = 100_000.0,
            inSampleBars = 60,
            outOfSampleBars = 30,
            warmUpBars = 0,
        )
        val report = WalkForwardRunner.run(request)
        assertEquals(8, report.windows.size)
        assertTrue(report.syntheticResearchOnly)
        assertTrue(report.lookAheadGuard)
        assertEquals(8, report.aggregate.windowCount)
        assertTrue(report.aggregate.evaluatedWindows > 0)
        assertTrue(report.aggregate.variantSelections.isNotEmpty())
        assertEquals(
            report.aggregate.variantSelections.values.sum(),
            report.aggregate.evaluatedWindows,
        )
        report.windows.forEach { window ->
            assertNotNull(window.selectedVariant)
            assertEquals(setOf("variant-a", "variant-b"), window.inSampleReports.keys)
            assertNotNull(window.outOfSampleReport)
            assertEquals(window.window.outOfSampleStart, window.outOfSampleReport!!.startIndex)
            assertEquals(window.window.outOfSampleEnd, window.outOfSampleReport!!.endIndex)
        }
        assertTrue(report.aggregate.totalOutOfSampleTrades > 0)
        assertNotNull(report.aggregate.outOfSampleWinRatePct)
        assertNotNull(report.aggregate.compoundedOutOfSampleReturnPct)
        assertTrue(report.aggregate.note.contains("Synthetic research only"))
    }

    @Test
    fun runnerHandlesNoVariantsAndTooShortDataWithoutFabricatingMetrics() {
        val empty = WalkForwardRunner.run(
            WalkForwardRequest(
                variants = emptyList(),
                candles = TestFixtures.waveSeries(50),
            ),
        )
        assertTrue(empty.windows.isEmpty())
        assertEquals(0, empty.aggregate.evaluatedWindows)
        assertEquals(null, empty.aggregate.outOfSampleWinRatePct)
        assertTrue(empty.aggregate.note.contains("No strategy variants"))

        val tooShort = WalkForwardRunner.run(
            WalkForwardRequest(
                variants = listOf(WalkForwardVariant("only", TestFixtures.simpleStrategy())),
                candles = TestFixtures.waveSeries(50),
                inSampleBars = 40,
                outOfSampleBars = 20,
                warmUpBars = 0,
            ),
        )
        assertTrue(tooShort.windows.isEmpty())
        assertEquals(0, tooShort.aggregate.windowCount)
        assertEquals(null, tooShort.aggregate.averageOutOfSampleReturnPct)
        assertEquals(null, tooShort.aggregate.compoundedOutOfSampleReturnPct)
        assertTrue(tooShort.aggregate.note.contains("Not enough candles"))
    }
}
