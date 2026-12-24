package com.fot.core.autonomous.regime

import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionConfig
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.RegimeClassifier
import com.fot.core.autonomous.execution.RegimePerformance
import com.fot.core.autonomous.execution.SharedExecutionEngine
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.autonomous.stats.StatPolicy
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.strategy.builder.BuildResult
import com.fot.core.strategy.builder.StrategyBuilder
import com.fot.core.strategy.catalog.StrategyCatalog
import com.fot.core.strategy.dsl.Operand
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.dsl.RuleOperator
import com.fot.core.strategy.model.RiskRequirements
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyCategory
import com.fot.core.strategy.model.TargetRule
import com.fot.core.model.AssetClass
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.regime.RegimeLabel as L
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** V5 R05: canonical vocabulary, AdxEma parity/causality, transition matrix, minimum-sample rule. */
class RegimeEngineTest {
    private fun synthetic(count: Int = 600): List<Candle> = SyntheticFixtures.candles(SyntheticFixtures.eurusd, Timeframe.H1, count)

    private fun flat(count: Int): List<Candle> = List(count) { Candle(1_797_292_800_000L + it * 3_600_000L, 1.1, 1.1, 1.1, 1.1, 1_000.0) }

    @Test fun vocabulary_maps_every_native_adx_ema_label_and_unknown_ids_never_guess() {
        RegimeClassifier.all.forEach { native -> assertEquals(native, RegimeVocabulary.fromAdxEma(native).name) }
        assertEquals(L.UNKNOWN, RegimeVocabulary.fromAdxEma("SIDEWAYS"))
        assertEquals(L.UNKNOWN, RegimeVocabulary.fromAdxEma(null))
        assertEquals(L.UNKNOWN, L.fromId("nonsense"))
        assertEquals(L.BREAKOUT, L.fromId("BREAKOUT"))
        assertEquals(9, L.entries.size)
    }

    @Test fun adx_ema_classify_all_equals_classify_series_mapped() {
        val candles = synthetic()
        val expected = RegimeClassifier.classifySeries(candles).map(RegimeVocabulary::fromAdxEma)
        assertEquals(expected, AdxEmaRegimeModel.classifyAll(candles))
        assertEquals("fot-adx-ema@1", AdxEmaRegimeModel.tag)
        assertEquals(AdxEmaRegimeModel, RegimeModels.byTag("fot-adx-ema@1"))
        assertEquals(AdxEmaRegimeModel, RegimeModels.DEFAULT)
    }

    @Test fun adx_ema_is_causal_appending_future_bars_never_changes_a_past_label() {
        val candles = synthetic(400)
        val full = AdxEmaRegimeModel.classifyAll(candles)
        for (i in listOf(0, 13, 27, 49, 50, 99, 150, 250, 398)) {
            assertEquals("bar $i via prefix", full[i], AdxEmaRegimeModel.classify(candles, i))
            assertEquals("bar $i via classifyAll(prefix)", full[i], AdxEmaRegimeModel.classifyAll(candles.subList(0, i + 1)).last())
        }
        // Perturb the future: labels up to the cut are unchanged.
        val cut = 200
        val perturbed = candles.take(cut + 1) + candles.drop(cut + 1).map { it.copy(close = it.close * 1.2, high = it.high * 1.2, low = it.low * 1.2, open = it.open * 1.2) }
        assertEquals(full.take(cut + 1), AdxEmaRegimeModel.classifyAll(perturbed).take(cut + 1))
    }

    @Test fun warm_up_and_flat_series_are_unknown_or_range_never_trending() {
        val warm = AdxEmaRegimeModel.classifyAll(synthetic(20))
        assertTrue("warm-up bars carry UNKNOWN", warm.all { it == L.UNKNOWN })
        assertEquals(emptyList<L>(), AdxEmaRegimeModel.classifyAll(emptyList()))
        assertEquals(L.UNKNOWN, AdxEmaRegimeModel.classify(synthetic(10), 99))
        val flatLabels = AdxEmaRegimeModel.classifyAll(flat(120))
        assertTrue("a flat series is never trending: $flatLabels", flatLabels.none { it == L.TRENDING_UP || it == L.TRENDING_DOWN })
    }

    @Test fun transition_matrix_counts_consecutive_pairs_on_a_constructed_series() {
        val labels = listOf(L.UNKNOWN, L.UNKNOWN, L.RANGE, L.RANGE, L.TRENDING_UP, L.TRENDING_UP, L.TRENDING_UP, L.RANGE, L.TRANSITION, L.RANGE)
        val m = RegimeTransitions.matrix(labels, "test@1", "ds-1")
        assertEquals(10, m.bars)
        assertEquals(2, m.unknownBars)
        assertEquals(1, m.count(L.UNKNOWN, L.UNKNOWN))
        assertEquals(1, m.count(L.UNKNOWN, L.RANGE))
        assertEquals(1, m.count(L.RANGE, L.RANGE))
        assertEquals(1, m.count(L.RANGE, L.TRENDING_UP))
        assertEquals(2, m.count(L.TRENDING_UP, L.TRENDING_UP))
        assertEquals(1, m.count(L.TRENDING_UP, L.RANGE))
        assertEquals(1, m.count(L.RANGE, L.TRANSITION))
        assertEquals(1, m.count(L.TRANSITION, L.RANGE))
        assertEquals(labels.size - 1, m.counts.sumOf { it.sum() })
        assertEquals(2.0 / 3.0, m.frequency(L.TRENDING_UP, L.TRENDING_UP)!!, 1e-12)
        assertNull("absent label has no frequency, not zero", m.frequency(L.BREAKOUT, L.RANGE))
        assertTrue(L.BREAKOUT in m.absentLabels && L.TRENDING_DOWN in m.absentLabels)
        assertFalse(L.RANGE in m.absentLabels)
        assertEquals("UNKNOWN→RANGE is warm-up end, not a regime change", 4, m.regimeChanges)
        assertTrue(m.semantics.contains("not a forecast"))
    }

    @Test fun single_regime_series_has_no_changes_and_every_trade_is_stable() {
        val labels = List(50) { L.RANGE }
        val m = RegimeTransitions.matrix(labels, "test@1")
        assertEquals(49, m.count(L.RANGE, L.RANGE))
        assertEquals(0, m.regimeChanges)
        assertTrue(RegimeTransitions.changePoints(labels).isEmpty())
        assertTrue(RegimeTransitions.phases(labels, 5).all { it == RegimePhase.STABLE })
    }

    @Test fun phases_are_causal_and_window_bounded() {
        val labels = listOf(L.UNKNOWN, L.RANGE, L.RANGE, L.TRENDING_UP, L.TRENDING_UP, L.TRENDING_UP, L.TRENDING_UP, L.RANGE)
        assertEquals(listOf(3, 7), RegimeTransitions.changePoints(labels))
        val p = RegimeTransitions.phases(labels, 2)
        assertEquals(
            listOf(
                RegimePhase.UNKNOWN_REGIME, RegimePhase.STABLE, RegimePhase.STABLE,
                RegimePhase.TRANSITIONAL, RegimePhase.TRANSITIONAL, RegimePhase.TRANSITIONAL,
                RegimePhase.STABLE, RegimePhase.TRANSITIONAL,
            ),
            p,
        )
        // Causal: the phase of bar i is a function of labels[0..i] only.
        for (i in labels.indices) assertEquals(p[i], RegimeTransitions.phases(labels.subList(0, i + 1), 2).last())
    }

    @Test fun bucket_below_minimum_shows_insufficient_sample_and_no_metric() {
        val b = RegimeSampleRule.bucket("TRANSITIONAL", List(4) { 10.0 }, List(4) { 1.0 })
        assertFalse(b.sufficient)
        assertNull(b.winRatePct)
        assertNull(b.avgR)
        assertNull(b.netPnl)
        assertEquals("Insufficient sample (n = 4, minimum 30)", b.display)
        val ok = RegimeSampleRule.bucket("STABLE", List(30) { if (it % 3 == 0) -5.0 else 10.0 }, List(30) { if (it % 3 == 0) -0.5 else 1.0 })
        assertTrue(ok.sufficient)
        assertEquals(200.0 / 3.0, ok.winRatePct!!, 1e-9)
        assertEquals(150.0, ok.netPnl!!, 1e-9)
        assertTrue(ok.display.startsWith("n = 30"))
        val loose = RegimeSampleRule.bucket("X", List(4) { 1.0 }, List(4) { 1.0 }, StatPolicy.DEFAULT.copy(minTrades = 3))
        assertTrue(loose.sufficient)
    }

    @Test fun regime_performance_summary_applies_the_minimum_sample_rule() {
        val small = RegimePerformance(regime = "RANGE", tradeCount = 5, netPnl = 120.0, winRatePct = 80.0, avgR = 0.9, totalR = 4.5)
        assertEquals("Insufficient sample (n = 5, minimum 30)", RegimeSampleRule.summary(small))
        val big = small.copy(tradeCount = 40)
        val text = RegimeSampleRule.summary(big)
        assertTrue(text, text.startsWith("trades 40 · net 120.00 · win rate 80.00%"))
    }

    /** Prices without memory: nothing about the next bar can be known. */
    private fun random(seed: Long, bars: Int): MarketSeries {
        val r = java.util.Random(seed)
        var p = 1_000.0
        return MarketSeries("RANDOM", Timeframe.H1, List(bars) { i ->
            val open = p
            var high = p
            var low = p
            repeat(12) { p *= Math.exp(0.0009 * r.nextGaussian()); high = maxOf(high, p); low = minOf(low, p) }
            Candle(1_600_000_000_000L + i * 3_600_000L, open, high, low, p, 100.0)
        }, isSynthetic = true, volumeAvailable = true)
    }

    @Test fun the_state_of_a_trade_was_known_before_its_fill() {
        val s = random(1, 10_000)
        val report = BacktestLabEngine.run(BacktestLabRequest(StrategyCatalog.byId("trend.ma_adx_pullback")!!, s))
        val later = RegimeClassifier.classifySeries(s.candles)
        assertTrue("${report.trades.size}", report.trades.size > 50)
        for (t in report.trades) {
            assertTrue(t.entryIndex > t.entrySignalIndex)
            assertEquals(t.id, RegimeClassifier.classifySeries(s.candles.take(t.entrySignalIndex + 1)).last(), t.entryRegime)
            assertEquals(t.entryRegime, t.entryContext["regime"])
        }
        // The fill bar closes in another state for some of them, so its close would have told a part of the result.
        assertTrue(report.trades.any { later[it.entryIndex] != it.entryRegime })
    }

    @Test fun no_market_state_looks_good_on_random_prices() {
        val strategy = StrategyCatalog.byId("trend.ma_adx_pullback")!!
        val trades = (1L..24L).toList().parallelStream().map { seed -> BacktestLabEngine.run(BacktestLabRequest(strategy, random(seed, 10_000))).trades }.toList().flatten()
        val up = trades.filter { it.entryRegime == RegimeClassifier.TRENDING_UP }.map { it.rMultiple }
        // With the state of the fill bar this mean was +0.22 R.
        assertTrue("${up.size} trades, mean ${up.average()} R", up.size > 1_500 && kotlin.math.abs(up.average()) < 0.1)
    }

    @Test fun evaluate_buckets_trades_by_the_phase_of_the_signal() {
        val template = oneTrade()
        val labels = List(100) { i -> if (i < 10) L.UNKNOWN else if (i < 50) L.RANGE else L.TRENDING_UP }
        val trades = buildList {
            repeat(3) { add(template.copy(id = "u$it", entrySignalIndex = 4, entryIndex = 5)) }
            repeat(4) { add(template.copy(id = "t$it", entrySignalIndex = 51, entryIndex = 52)) }
            repeat(30) { add(template.copy(id = "s$it", entrySignalIndex = 69, entryIndex = 70, netPnl = 2.0, rMultiple = 0.2)) }
            // Filled on the first bar of the new state, but the signal came before it was known.
            add(template.copy(id = "before", entrySignalIndex = 49, entryIndex = 50, netPnl = 2.0, rMultiple = 0.2))
        }
        val e = RegimeTransitions.evaluate(trades, labels, "test@1", windowBars = 5)
        assertEquals(3, e.unknownRegime.n)
        assertEquals(4, e.transitional.n)
        assertEquals("Insufficient sample (n = 4, minimum 30)", e.transitional.display)
        assertEquals(31, e.stable.n)
        assertEquals(62.0, e.stable.netPnl!!, 1e-9)
        assertEquals(StatPolicy.DEFAULT.version, e.policyVersion)
        assertTrue(e.semantics.contains("not a forecast"))
    }

    @Test fun backtest_lab_report_records_model_tag_transition_matrix_and_conditioned_evaluation() {
        val series = MarketSeries(
            symbol = "EURUSD", timeframe = Timeframe.H1, candles = synthetic(240), feedId = "synthetic-demo-fixture",
            feedLabel = "Synthetic demo feed (deterministic test fixture)", isSynthetic = true,
            volumeSemantics = "Synthetic fixture volume (not market volume)", dataWarnings = listOf("Synthetic demo fixture; never LIVE."),
        )
        val report = BacktestLabEngine.run(BacktestLabRequest(strategy = ResearchStrategyFactory.baseTrend(), series = series, generatedAtEpochMs = 1L))
        assertEquals("OK", report.status)
        assertEquals("fot-adx-ema@1", report.regimeModel)
        assertNotNull(report.regimeTransitions)
        val m = report.regimeTransitions!!
        assertEquals(240, m.bars)
        assertEquals("fot-adx-ema@1", m.regimeModel)
        assertEquals(AdxEmaRegimeModel.classifyAll(series.candles).count { it == L.UNKNOWN }, m.unknownBars)
        val e = report.transitionConditioned!!
        assertEquals(report.metrics!!.tradeCount, e.transitional.n + e.stable.n + e.unknownRegime.n)

        // Supplied labels without a recorded model are tagged "unrecorded", never attributed to the default.
        val supplied = series.copy(regimeByIndex = List(240) { "RANGE" })
        val r2 = BacktestLabEngine.run(BacktestLabRequest(strategy = ResearchStrategyFactory.baseTrend(), series = supplied, generatedAtEpochMs = 1L))
        assertEquals(BacktestLabEngine.UNRECORDED_REGIME_MODEL, r2.regimeModel)
        assertEquals(0, r2.regimeTransitions!!.regimeChanges)
        val r3 = BacktestLabEngine.run(BacktestLabRequest(strategy = ResearchStrategyFactory.baseTrend(), series = supplied.copy(regimeModel = "custom@2"), generatedAtEpochMs = 1L))
        assertEquals("custom@2", r3.regimeModel)
    }

    private fun oneTrade(): SimulatedTrade {
        val strategy = when (
            val r = StrategyBuilder.create("test.regime", "Regime test", StrategyCategory.TREND_FOLLOWING)
                .description("Regime bucket test.").version("1.0.0").createdAt(1_797_292_800_000L).assetClasses(AssetClass.FX)
                .timeframeFilter(setOf(Timeframe.H1))
                .entry(RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(105.0)))
                .exit(RuleExpr.Condition(Operand.Close, RuleOperator.LT, Operand.Constant(100.0)))
                .stop(StopRule.Percent(5.0)).target(TargetRule.RiskReward(2.0))
                .risk(RiskRequirements(maxRiskPerTradePercent = 1.0, minRiskReward = 1.5))
                .regimeAssumption("Test only.").weakness("Test only.").build(1_797_292_800_000L)
        ) {
            is BuildResult.Success -> r.strategy
            is BuildResult.Invalid -> error(r.errors.joinToString())
        }
        val c = listOf(
            Candle(0L, 100.0, 100.5, 99.5, 100.0, 1_000.0),
            Candle(3_600_000L, 100.0, 106.5, 99.5, 106.0, 1_000.0),
            Candle(7_200_000L, 106.0, 113.0, 105.5, 110.0, 1_000.0),
            Candle(10_800_000L, 110.0, 120.0, 109.0, 118.0, 1_000.0),
        )
        val costs = ExecutionCosts(spreadTicks = 0.0, tickSize = 0.0001, commissionPerUnit = 0.0, commissionPerTrade = 0.0, slippagePct = 0.0, swapPerBar = 0.0, latencyBars = 0)
        return SharedExecutionEngine(
            strategy = strategy, candles = c, symbol = "EURUSD", timeframeLabel = "1H",
            config = ExecutionConfig(initialEquity = 100_000.0, costs = costs, startIndex = 0, endIndex = c.lastIndex, warmUpBars = 0, forceCloseAtEnd = true, strategyId = strategy.id, strategyVersion = strategy.version),
            timeframe = Timeframe.H1,
        ).run().trades.single()
    }
}
