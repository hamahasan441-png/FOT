package com.fot.core.autonomous

import com.fot.core.autonomous.execution.WalkForwardConfig
import com.fot.core.autonomous.execution.WalkForwardOptimizationRequest
import com.fot.core.autonomous.execution.WalkForwardOptimizer
import com.fot.core.autonomous.execution.WalkForwardPlanner
import com.fot.core.autonomous.execution.WalkForwardVariant
import com.fot.core.autonomous.execution.WalkForwardVerdict
import com.fot.core.autonomous.execution.WindowMode
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.floor

class WalkForwardTest {
    private fun config(
        mode: WindowMode = WindowMode.ROLLING,
        inSampleBars: Int = 100,
        testBars: Int = 40,
        stepBars: Int? = null,
        ratios: List<Double> = listOf(0.7),
    ) = WalkForwardConfig(
        mode = mode,
        inSampleBars = inSampleBars,
        testBars = testBars,
        stepBars = stepBars,
        trainValidationRatios = ratios,
        warmUpBars = 50,
        minTrades = 1,
        minEvaluatedWindows = 1,
        maxDrawdownConstraintPct = 30.0,
        monteCarloRuns = 12,
        monteCarloSeed = 20261216L,
    )

    @Test fun rolling_planner_builds_strictly_ordered_non_overlapping_folds() {
        val cfg = config(inSampleBars = 100, testBars = 40)
        val plans = WalkForwardPlanner.plan(totalBars = 320, config = cfg, ratio = 0.7)
        assertEquals(2, plans.size)
        val p0 = plans[0]
        assertEquals(0, p0.trainStart)
        assertEquals(69, p0.trainEnd)
        assertEquals(70, p0.validationStart)
        assertEquals(99, p0.validationEnd)
        assertEquals(100, p0.testStart)
        assertEquals(139, p0.testEnd)
        val p1 = plans[1]
        assertEquals("default rolling step is inSampleBars + testBars (non-overlapping)", 140, p1.trainStart)
        assertEquals(209, p1.trainEnd)
        assertEquals(210, p1.validationStart)
        assertEquals(239, p1.validationEnd)
        assertEquals(240, p1.testStart)
        assertEquals(279, p1.testEnd)
        for (plan in plans) {
            assertEquals(floor(100 * 0.7).toInt(), plan.trainEnd - plan.trainStart + 1)
            assertEquals(100 - 70, plan.validationEnd - plan.validationStart + 1)
            assertEquals(40, plan.testEnd - plan.testStart + 1)
            assertTrue(plan.trainEnd < plan.validationStart)
            assertTrue(plan.validationEnd < plan.testStart)
            assertTrue(plan.testEnd <= 319)
        }
        assertTrue("rolling folds must not overlap", plans.zipWithNext().all { (a, b) -> b.trainStart > a.testEnd })

        // Every ratio is honoured with an exact causal split of each in-sample block.
        for (ratio in listOf(0.6, 0.75, 0.8)) {
            val rPlans = WalkForwardPlanner.plan(totalBars = 300, config = cfg, ratio = ratio)
            assertTrue(rPlans.isNotEmpty())
            rPlans.forEach { p ->
                val trainLen = p.trainEnd - p.trainStart + 1
                val valLen = p.validationEnd - p.validationStart + 1
                assertEquals(floor(100 * ratio).toInt(), trainLen)
                assertEquals(100 - trainLen, valLen)
                assertEquals(p.validationStart, p.trainEnd + 1)
                assertEquals(p.trainStart + 99, p.validationEnd)
            }
        }
    }

    @Test fun anchored_planner_expands_training_history_only_with_past_bars() {
        val cfg = config(mode = WindowMode.ANCHORED, inSampleBars = 100, testBars = 40)
        val plans = WalkForwardPlanner.plan(totalBars = 320, config = cfg, ratio = 0.7)
        assertEquals(5, plans.size)
        plans.forEachIndexed { idx, p ->
            assertEquals(0, p.trainStart)
            if (idx > 0) {
                val prev = plans[idx - 1]
                assertTrue("anchored training end must expand", p.trainEnd > prev.trainEnd)
                assertEquals("anchored test blocks are contiguous and non-overlapping", prev.testEnd + 1, p.testStart)
            }
            assertTrue(p.trainEnd < p.validationStart)
            assertTrue(p.validationEnd < p.testStart)
            assertTrue(p.testEnd <= 319)
        }
        assertEquals(listOf(100, 140, 180, 220, 260), plans.map { it.testStart })
        assertEquals(listOf(139, 179, 219, 259, 299), plans.map { it.testEnd })
    }

    @Test fun invalid_inputs_produce_no_folds() {
        val cfg = config()
        assertTrue(WalkForwardPlanner.plan(3, cfg, 0.7).isEmpty())
        assertTrue(WalkForwardPlanner.plan(320, cfg, 0.0).isEmpty())
        assertTrue(WalkForwardPlanner.plan(320, cfg, 1.0).isEmpty())
        assertTrue(WalkForwardPlanner.plan(120, cfg, 0.7).isEmpty())
    }

    @Test fun a_fixed_rule_gets_windows_that_its_trades_need_and_every_bar_once() {
        val cfg = config(inSampleBars = 600, testBars = 200).copy(minEvaluatedWindows = 3, tradesPerTest = 10)
        fun windows(trades: Int, bars: Int = 10_000) = WalkForwardPlanner.fixedRule(bars, cfg, 0.7, gap = 120, trades = trades)
        assertEquals("a fast rule keeps the shortest windows", 47, windows(5_000).size)
        assertEquals("180 trades, of which 169 fall into the windows", 16, windows(180).size)
        assertEquals("a slow rule still gets the windows that a verdict needs", 3, windows(12).size)
        assertEquals("a rule without a trade too", 3, windows(0).size)
        assertTrue("no window fits", windows(180, bars = 700).isEmpty())
        for (plans in listOf(windows(5_000), windows(180), windows(12), windows(180, bars = 1_000))) {
            assertEquals(600, plans.first().testStart)
            plans.zipWithNext().forEach { (a, b) -> assertEquals("no bar is left out or used twice", a.testEnd + 1, b.testStart) }
            val lengths = plans.map { it.testEnd - it.testStart + 1 }
            assertTrue("$lengths", lengths.max() - lengths.min() <= 1 && lengths.min() >= 200)
            plans.forEach { assertTrue("the gap lies before the window", it.trainEnd + 120 + 1 == it.testStart && it.trainStart >= 0) }
        }
        assertEquals(9_999, windows(180).last().testEnd)
    }

    @Test fun a_fixed_rule_is_tested_in_every_window_whatever_came_before() {
        val base = ResearchStrategyFactory.baseTrend()
        val request = WalkForwardOptimizationRequest(variants = listOf(WalkForwardVariant("rule", base)), series = P22TestFixtures.series(Timeframe.H1, 1_400),
            config = config(inSampleBars = 300, testBars = 60).copy(tradesPerTest = 4), initialEquity = 100_000.0,
            costs = P22TestFixtures.realisticCosts().copy(commissionPct = 2.0), generatedAtEpochMs = P22TestFixtures.AS_OF, minValidationShare = 0.5)
        val old = WalkForwardOptimizer.run(request).ratioReports.single()
        assertEquals("the check before a window throws every window away", 0, old.evaluatedTestWindows)
        val now = WalkForwardOptimizer.run(request.copy(fixedRule = true)).ratioReports.single()
        assertEquals(WalkForwardOptimizer.plans(request.copy(fixedRule = true), 0.7).map { it.testStart to it.testEnd }, now.folds.map { it.plan.testStart to it.plan.testEnd })
        assertTrue(now.folds.all { it.testReport != null && it.validationReport == null && it.testEvaluations == 1 })
        assertEquals(now.folds.size, now.evaluatedTestWindows)
        assertEquals("a rule that only pays costs loses in sight", WalkForwardVerdict.REJECTED, now.verdict)
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { request.copy(fixedRule = true, variants = request.variants + WalkForwardVariant("other", base)) }
    }

    @Test fun a_candidate_that_loses_before_the_test_windows_is_not_told_to_find_more_data() {
        val base = ResearchStrategyFactory.baseTrend()
        fun reason(costs: Double, minTrades: Int) = WalkForwardOptimizer.run(WalkForwardOptimizationRequest(
            variants = listOf(WalkForwardVariant("baseline", base)), series = P22TestFixtures.series(Timeframe.H1, 700), config = config(inSampleBars = 200, testBars = 60).copy(minTrades = minTrades),
            initialEquity = 100_000.0, costs = P22TestFixtures.realisticCosts().copy(commissionPct = costs), generatedAtEpochMs = P22TestFixtures.AS_OF)).let {
            assertEquals(WalkForwardVerdict.INCONCLUSIVE, it.overallVerdict)
            assertTrue(it.ratioReports.all { r -> r.evaluatedTestWindows == 0 })
            it.verdictReasons.first()
        }
        assertTrue(reason(2.0, 1), reason(2.0, 1).startsWith("Losses stopped the candidate before the test windows"))
        assertTrue(reason(0.0, 1_000).startsWith("Not enough folds/trades"))
    }

    @Test fun walk_forward_separates_training_validation_test_and_is_reproducible() {
        val series = P22TestFixtures.series(Timeframe.H1, 360)
        val base = ResearchStrategyFactory.baseTrend()
        val candidate = ResearchStrategyFactory.withFilter(base, "VOLATILITY_FILTER")
        val cfg = WalkForwardConfig(
            mode = WindowMode.ROLLING,
            inSampleBars = 120,
            testBars = 40,
            trainValidationRatios = listOf(0.7, 0.8),
            warmUpBars = 50,
            minTrades = 1,
            minEvaluatedWindows = 1,
            maxDrawdownConstraintPct = 30.0,
            monteCarloRuns = 12,
            monteCarloSeed = 777L,
        )
        val request = WalkForwardOptimizationRequest(
            variants = listOf(
                WalkForwardVariant("baseline", base, parameterValues = mapOf("atrStop" to 1.8)),
                WalkForwardVariant("vol_filter", candidate, parameterValues = mapOf("atrStop" to 1.8)),
            ),
            series = series,
            config = cfg,
            initialEquity = 100_000.0,
            costs = P22TestFixtures.realisticCosts(),
            generatedAtEpochMs = P22TestFixtures.AS_OF,
        )
        val report = WalkForwardOptimizer.run(request)
        val repeat = WalkForwardOptimizer.run(request)

        assertEquals(2, report.ratioReports.size)
        assertEquals(2, report.ratioReports.map { it.ratioLabel }.distinct().size)
        assertTrue(report.testIsolationProof.contains("disjoint"))
        assertTrue(report.testIsolationProof.contains("test is evaluated at most once"))
        assertTrue(report.syntheticResearchOnly)
        assertTrue(report.lookAheadGuard)
        assertEquals("baseline", report.variantLabels.first())
        assertEquals("vol_filter", report.variantLabels.last())

        for (rr in report.ratioReports) {
            assertTrue("expected rolling folds on a 360-bar series", rr.folds.size >= 2)
            rr.folds.forEachIndexed { idx, fold ->
                val p = fold.plan
                assertEquals(idx, p.index)
                assertTrue(p.trainStart <= p.trainEnd)
                assertTrue(p.trainEnd < p.validationStart)
                assertTrue(p.validationEnd < p.testStart)
                assertTrue(p.testEnd <= series.candles.lastIndex)
                assertTrue(p.testEnd - p.testStart + 1 == cfg.testBars)
                assertEquals(setOf("baseline", "vol_filter"), fold.trainReports.keys)
                assertEquals(setOf("baseline", "vol_filter"), fold.trainScores.keys)
                if (fold.selectedVariant == null) {
                    assertNull(fold.validationReport)
                    assertNull(fold.testReport)
                    assertEquals(0, fold.testEvaluations)
                } else {
                    assertNotNull("validation must be evaluated for a selected variant", fold.validationReport)
                    assertEquals("validation uses the selected frozen variant", fold.selectedVariant, fold.validationReport!!.strategyId.let { id ->
                        if (id == base.id) "baseline" else "vol_filter"
                    })
                    if (!fold.validationPassed) {
                        assertNull("test must not run after validation failure", fold.testReport)
                        assertEquals(0, fold.testEvaluations)
                    } else {
                        assertNotNull("test must run exactly once after validation passes", fold.testReport)
                        assertEquals(1, fold.testEvaluations)
                    }
                }
                if (idx > 0) {
                    assertTrue("rolling train windows must not overlap", p.trainStart > rr.folds[idx - 1].plan.testEnd)
                }
            }
            val expectedTestTrades = rr.folds.sumOf { it.testReport?.trades?.size ?: 0 }
            assertEquals(expectedTestTrades, rr.totalTestTrades)
            assertEquals(rr.folds.count { it.testReport != null }, rr.evaluatedTestWindows)
            assertEquals(expectedTestTrades.toDouble(), rr.aggregateTestMetrics?.let { it.tradeCount.toDouble() } ?: 0.0, 1e-9)
            if (expectedTestTrades == 0) assertEquals(0, rr.monteCarlo.runs) else assertEquals(cfg.monteCarloRuns, rr.monteCarlo.runs)
            assertEquals(cfg.monteCarloSeed, rr.monteCarlo.seed)
            assertEquals(expectedTestTrades, rr.monteCarlo.tradeCount)
            if (expectedTestTrades == 0) {
                assertNull(rr.monteCarlo.meanTotalR)
                assertNull(rr.aggregateTestMetrics)
            } else {
                assertNotNull(rr.monteCarlo.meanTotalR)
                assertTrue(rr.aggregateTestScore != null || rr.verdict == WalkForwardVerdict.REJECTED)
            }
            if (rr.evaluatedTestWindows == 0 && rr.totalTestTrades == 0) {
                assertFalse("no OOS evidence must never be declared RESEARCH_SUPPORTED", rr.verdict == WalkForwardVerdict.RESEARCH_SUPPORTED)
            }
            if (rr.verdict == WalkForwardVerdict.RESEARCH_SUPPORTED) {
                assertTrue(rr.evaluatedTestWindows >= cfg.minEvaluatedWindows)
                assertTrue(rr.totalTestTrades > 0)
            }
            val totalSelections = rr.diagnostics.selectionCounts.values.sum()
            if (totalSelections > 0) {
                val stability = rr.diagnostics.selectionStabilityRatio
                assertNotNull(stability)
                assertTrue(stability!! in 0.0..1.0)
                assertTrue(rr.diagnostics.parameterStability.isNotEmpty())
            }
            if (rr.totalTestTrades >= 2) {
                val sumR = rr.folds.flatMap { it.testReport?.trades.orEmpty() }.sumOf { it.rMultiple }
                assertTrue(rr.folds.flatMap { it.testReport?.trades.orEmpty() }.all { it.entryIndex > it.entrySignalIndex })
                if (sumR != 0.0) assertNotNull(rr.aggregateTestMetrics?.expectancyR)
            }
        }
        assertEquals(report.overallVerdict, repeat.overallVerdict)
        assertEquals(report.recommendedRatio, repeat.recommendedRatio)
        report.ratioReports.zip(repeat.ratioReports).forEach { (a, b) ->
            assertEquals(a.verdict, b.verdict)
            assertEquals(a.evaluatedTestWindows, b.evaluatedTestWindows)
            assertEquals(a.totalTestTrades, b.totalTestTrades)
            assertEquals(a.aggregateTestScore, b.aggregateTestScore)
            assertEquals(a.diagnostics.selectionCounts, b.diagnostics.selectionCounts)
            assertEquals(a.monteCarlo.meanTotalR, b.monteCarlo.meanTotalR)
            assertEquals(a.monteCarlo.p05TotalR, b.monteCarlo.p05TotalR)
            assertEquals(a.monteCarlo.probabilityOfLoss, b.monteCarlo.probabilityOfLoss)
        }
    }

    @Test fun empty_variants_are_inconclusive_and_no_test_is_claimed() {
        val series = P22TestFixtures.series(Timeframe.H1, 240)
        val report = WalkForwardOptimizer.run(
            WalkForwardOptimizationRequest(
                variants = emptyList(),
                series = series,
                config = config(inSampleBars = 80, testBars = 30),
            ),
        )
        assertEquals(WalkForwardVerdict.INCONCLUSIVE, report.overallVerdict)
        assertTrue(report.ratioReports.isEmpty())
        assertTrue(report.verdictReasons.first().contains("No strategy variants"))
    }
}
