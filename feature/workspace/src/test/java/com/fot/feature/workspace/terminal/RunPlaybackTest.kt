package com.fot.feature.workspace.terminal

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.strategy.catalog.StrategyCatalog
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.TargetRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** A played run shows the numbers of the engine, and at each bar only what was known by then. */
class RunPlaybackTest {
    private val hour = 3_600_000L

    private fun series(count: Int, seed: Long): List<Candle> {
        val random = Random(seed)
        var price = 1_000.0
        return List(count) { i ->
            val open = price
            var high = open
            var low = open
            repeat(8) { price += random.nextGaussian() * 1.5 + 0.4 * kotlin.math.sin(i / 23.0); high = maxOf(high, price); low = minOf(low, price) }
            Candle(1_700_000_000_000L - 1_700_000_000_000L % hour + i * hour, open, high, low, price, 100.0)
        }
    }

    private val costs = ExecutionCosts(commissionPerTrade = 5.0, slippagePct = 0.02)

    private fun backtest(rule: StrategyDefinition, bars: List<Candle>) =
        SharedBacktestAdapter.runBacktest(rule, bars, 100_000.0, costs, Timeframe.H1, 50).let { it to RunPlayback.ofBacktest(rule.name, "X", "1H", hour, bars, it, 100_000.0) }

    /** Rules of the catalog that trade on [bars] with prices alone. */
    private fun trading(bars: List<Candle>) = StrategyCatalog.examples().map { it to backtest(it, bars) }.filter { (_, r) -> r.first.trades.size >= 3 && r.second != null }

    @Test
    fun theLastPlaceHasTheResultOfTheEngine() {
        var checked = 0
        for (seed in 1L..4L) for ((_, r) in trading(series(400, seed))) {
            val (report, run) = r
            val end = run!!.frame(run.size - 1)
            assertEquals(report.metrics!!.totalReturnPct, end.resultPct, 1e-9)
            assertEquals(report.metrics!!.maxDrawdownPct, end.fallPct, 1e-9)
            assertEquals(report.trades.size, end.closed)
            assertEquals(report.trades.count { it.netPnl > 0 }, end.won)
            assertEquals(report.equityCurve.size, run.size)
            checked++
        }
        assertTrue("checked $checked runs", checked >= 8)
    }

    /** The strongest check: the same test on a shorter series, whose later bars do not exist, looks the same until its end. */
    @Test
    fun laterBarsChangeNothingThatIsShownBeforeThem() {
        val bars = series(400, 2)
        var places = 0
        for ((rule, r) in trading(bars)) for (cut in listOf(140, 233, 320)) {
            val long = r.second!!
            val short = backtest(rule, bars.take(cut)).second ?: continue
            // The last bar of the short run closes what is open, so it is not compared.
            for (at in 0 until short.size - 1) {
                val (a, b) = long.frame(at) to short.frame(at)
                assertEquals(b.resultPct, a.resultPct, 1e-9)
                assertEquals(b.fallPct, a.fallPct, 1e-9)
                assertEquals("${rule.id} cut $cut at $at", listOf(b.bar, b.step, b.closed, b.won, b.price), listOf(a.bar, a.step, a.closed, a.won, a.price))
                assertEquals(short.says(b), long.says(a))
                assertEquals(short.overlays(at), long.overlays(at))
                assertEquals(bars[a.bar].openTimeEpochMs + hour, long.knownMs(at))
                places++
            }
        }
        assertTrue("compared $places places", places > 1_000)
    }

    @Test
    fun theFiveStepsComeInOrderAndFastPlayingNeverJumpsOverOne() {
        val run = trading(series(400, 1)).first().second.second!!
        for (trade in run.trades) {
            assertTrue(trade.signalAt < trade.entryAt && trade.entryAt <= trade.exitAt)
            if (run.frame(trade.signalAt).trade === trade) assertEquals(PlayStep.SIGNAL, run.frame(trade.signalAt).step)
            if (trade.entryAt < trade.exitAt) assertEquals(PlayStep.FILL, run.frame(trade.entryAt).step)
            assertEquals(PlayStep.EXIT, run.frame(trade.exitAt).step)
            assertTrue("no trade is shown before its entry", run.overlays(trade.entryAt - 1).none { it.tradeId == trade.overlay.tradeId })
            run.overlays(trade.exitAt - 1).firstOrNull { it.tradeId == trade.overlay.tradeId }?.let { assertNull(it.exit); assertNull(it.rMultiple) }
        }
        val seen = generateSequence(0) { at -> run.next(at, 7).takeIf { it != at } }.toList()
        assertEquals(run.size - 1, seen.last())
        run.trades.forEach { assertTrue(seen.containsAll(listOf(it.signalAt, it.entryAt, it.exitAt))) }
        assertEquals(run.trades[1].signalAt, run.tradeAfter(run.trades[0].signalAt))
        assertEquals(run.trades[0].signalAt, run.tradeBefore(run.trades[1].signalAt))
        assertNull(run.tradeBefore(0))
        assertNull(run.tradeAfter(run.size - 1))
    }

    private fun walk(rule: StrategyDefinition, bars: List<Candle>): Pair<com.fot.core.strategy.walkforward.WalkForwardReport, RunPlayback?> {
        val settings = PlaySetting.ALL.associateBy { it.label }
        val report = SharedBacktestAdapter.runWalkForward(settings.map { (l, s) -> l to s.of(rule) }, bars, 100_000.0, costs, 90, 45, null, 50, Timeframe.H1)
        return report to RunPlayback.ofWalkForward(rule.name, "X", "1H", hour, bars, report, settings, 100_000.0)
    }

    @Test
    fun aWalkForwardLearnsFirstAndAddsUpTheUnseenBarsOnly() {
        val bars = series(400, 3)
        val rule = trading(bars).first().first
        val (report, run) = walk(rule, bars).let { it.first to it.second!! }
        assertEquals(report.windows.size, run.legs.size)
        val end = run.frame(run.size - 1)
        assertEquals(report.aggregate.compoundedOutOfSampleReturnPct!!, end.resultPct, 1e-9)
        assertEquals(report.aggregate.totalOutOfSampleTrades, end.closed)
        var known = 0L
        for (at in 0 until run.size) {
            val f = run.frame(at)
            val window = report.windows[f.leg].window
            assertTrue("time never goes back", run.knownMs(at) >= known)
            known = run.knownMs(at)
            if (f.learning) {
                assertEquals("no unseen bar during learning", window.inSampleEnd, f.bar)
                assertEquals(PlayStep.WATCH, f.step)
                assertNull(run.windowResult(f.leg, at))
            } else assertTrue(f.bar in window.outOfSampleStart..window.outOfSampleEnd)
        }
        report.windows.forEachIndexed { n, w ->
            val leg = run.legs[n]
            assertEquals("the map marks the setting that the engine kept", leg.tries[leg.chosen!!], run.best(n, leg.tries.size))
            assertEquals(w.outOfSampleReport!!.metrics!!.totalReturnPct, run.windowResult(n, run.size - 1)!!, 1e-9)
        }
        assertTrue(run.says(end).contains("too few windows"))
        assertTrue(run.promise != null)
    }

    @Test
    fun everySettingStaysAllowedAndTheRuleItselfIsTheFirst() {
        assertEquals(PlaySetting(1.0, 1.0), PlaySetting.ALL.first())
        assertEquals(9, PlaySetting.ALL.map { it.label }.toSet().size)
        for (rule in StrategyCatalog.examples()) {
            assertEquals(rule, PlaySetting(1.0, 1.0).of(rule))
            PlaySetting.ALL.forEach { s ->
                val target = s.of(rule).targetRule
                if (target is TargetRule.RiskReward) assertTrue("${rule.id} ${s.label}", target.multiple + 1e-9 >= rule.riskRequirements.minRiskReward)
            }
        }
    }

    @Test
    fun aRunWithoutBarsOrWindowsHasNothingToPlay() {
        val rule = StrategyCatalog.examples().first()
        assertNull(backtest(rule, series(20, 1)).second)
        val (report, run) = walk(rule, series(100, 1))
        assertTrue(report.windows.isEmpty())
        assertNull(run)
    }

    @Test
    fun aFasterSpeedWaitsLessAndStillStopsAtEvents() {
        val run = trading(series(400, 1)).first().second.second!!
        val player = RunPlayer(run, null)
        val quiet = (0 until run.size).first { !run.isEvent(it) }
        fun perBar(at: Int): Double { player.at = at; return player.pace().let { (ms, bars) -> ms.toDouble() / bars } }
        val waits = RunPlayer.SPEEDS.map { speed -> while (player.speed != speed) player.faster(); Triple(perBar(quiet), perBar(run.trades[0].entryAt), player.pace().second) }
        assertTrue("$waits", waits.zipWithNext().all { (a, b) -> b.first < a.first && b.second < a.second })
        assertTrue(waits.all { it.second > it.first && it.third == 1 })
        assertFalse(run.isEvent(quiet))
    }
}
