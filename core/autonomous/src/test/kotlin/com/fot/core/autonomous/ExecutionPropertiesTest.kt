package com.fot.core.autonomous

import com.fot.core.autonomous.execution.AccountTerms
import com.fot.core.autonomous.execution.ExecutionConfig
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.ExecutionStatus
import com.fot.core.autonomous.execution.MarketConditions
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.SharedExecutionEngine
import com.fot.core.autonomous.execution.SharedExecutionResult
import com.fot.core.autonomous.execution.StrategySignal
import com.fot.core.autonomous.paper.PaperEngineSnapshot
import com.fot.core.autonomous.paper.PaperRiskPolicy
import com.fot.core.autonomous.paper.PaperTradingEngine
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.FuturesState
import com.fot.core.model.Timeframe
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.TargetRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Rules that every simulated trade must follow, checked on random prices with gaps, random signals, costs, stops
 * and position management. A failure names its case, and [Case] builds the same one again from that number.
 */
class ExecutionPropertiesTest {
    internal class Case(val seed: Long) {
        private val r = Random(seed * 7_919 + 13)
        private fun chance(p: Double) = r.nextDouble() < p
        val candles: List<Candle> = ArrayList<Candle>().also { out ->
            var last = 50.0 + 100 * r.nextDouble()
            val size = 0.001 + 0.01 * r.nextDouble()
            repeat(BARS) { i ->
                val open = if (chance(0.15)) last * exp(4 * size * r.nextGaussian()) else last
                val close = open * exp(size * r.nextGaussian())
                val high = max(open, close) * (1 + size * abs(r.nextGaussian()) * 0.6)
                val low = min(open, close) * (1 - size * abs(r.nextGaussian()) * 0.6)
                out += Candle(START + i * HOUR, open, high, low, close, 100 + 900 * r.nextDouble())
                last = close
            }
        }
        val strategy: StrategyDefinition = P22TestFixtures.simpleStrategy(minRiskReward = 0.01).copy(
            stopRule = if (chance(0.5)) StopRule.AtrMultiple(0.5 + 2 * r.nextDouble(), 14) else StopRule.Percent(0.2 + 2 * r.nextDouble()),
            targetRule = when (r.nextInt(3)) { 0 -> TargetRule.RiskReward(0.5 + 3 * r.nextDouble()); 1 -> TargetRule.AtrMultiple(0.5 + 3 * r.nextDouble(), 14); else -> TargetRule.Percent(0.2 + 3 * r.nextDouble()) },
        )
        val costs = ExecutionCosts(
            spreadTicks = if (chance(0.7)) 5 * r.nextDouble() else 0.0, tickSize = 0.01,
            commissionPerUnit = if (chance(0.3)) 0.01 * r.nextDouble() else 0.0, commissionPerTrade = if (chance(0.3)) 5 * r.nextDouble() else 0.0,
            slippagePct = if (chance(0.7)) 0.05 * r.nextDouble() else 0.0, swapPerBar = if (chance(0.3)) 0.005 * r.nextDouble() else 0.0,
            latencyBars = r.nextInt(3), allowPartialFills = chance(0.4), partialFillVolumeThreshold = 600.0, maxFillFraction = if (chance(0.5)) 1.0 else 0.6,
            commissionPct = if (chance(0.3)) 0.1 * r.nextDouble() else 0.0,
        )
        val management = PositionManagement(
            breakevenAtR = if (chance(0.3)) 0.3 + r.nextDouble() else null, trailingStopAtrMultiple = if (chance(0.3)) 1 + 2 * r.nextDouble() else null,
            partialExitAtR = if (chance(0.4)) 0.2 + r.nextDouble() else null, partialExitFraction = if (chance(0.9)) 0.1 + 0.8 * r.nextDouble() else 1.0,
            maxBarsInTrade = if (chance(0.4)) 1 + r.nextInt(20) else null,
        )
        val signals = candles.mapIndexed { i, c ->
            StrategySignal(i, c.openTimeEpochMs, longEntry = chance(0.12), shortEntry = chance(0.12), exitLong = chance(0.05), exitShort = chance(0.05),
                invalidationLong = chance(0.02), invalidationShort = chance(0.02))
        }

        /** The same bars of a perpetual that pays funding every eight hours, and sometimes at a moment inside a bar. */
        val funded: List<Candle> by lazy {
            val own = Random(seed)
            candles.mapIndexed { i, c -> c.copy(futures = FuturesState(if (own.nextInt(6) == 0) 0.002 * own.nextGaussian() else 0.0, if (i % 8 == 7) 0.002 * own.nextGaussian() else 0.0)) }
        }

        fun run(bars: Int = BARS, close: Boolean = true, costs: ExecutionCosts = this.costs, candles: List<Candle> = this.candles, signals: List<StrategySignal> = this.signals,
                equity: Double = 100_000.0, risk: Double = 1.0, account: AccountTerms? = null, conditions: MarketConditions? = null): SharedExecutionResult =
            SharedExecutionEngine(strategy, candles.take(bars), "TEST", "1H", ExecutionConfig(equity, costs, startIndex = 0, warmUpBars = 0, riskPerTradePct = risk, positionManagement = management, forceCloseAtEnd = close, account = account),
                Timeframe.H1, signals.take(bars), conditions = conditions).run().also { assertEquals("case $seed: ${it.errors}", ExecutionStatus.OK, it.status) }
    }

    private fun near(message: String, expected: Double, actual: Double, scale: Double = 1.0) = assertEquals(message, expected, actual, 1e-6 * maxOf(1.0, abs(expected), scale))

    /** What a trade earned follows from its fills alone, and the capital from its trades. */
    @Test fun moneyAndQuantitiesAddUp() {
        var trades = 0
        for (seed in 1L..CASES) {
            val case = Case(seed)
            val result = case.run()
            var equity = result.initialEquity
            for (t in result.trades) {
                val name = "case $seed ${t.id}"
                trades++
                val sign = if (t.direction == Direction.LONG) 1 else -1
                val (entries, exits) = t.fills.partition { it.side == "ENTRY" }
                near("$name bought and sold", entries.sumOf { it.quantity }, exits.sumOf { it.quantity })
                near("$name quantity", t.quantity, entries.sumOf { it.quantity })
                val moved = sign * (exits.sumOf { it.price * it.quantity } - entries.sumOf { it.price * it.quantity })
                val size = entries.sumOf { it.price * it.quantity }
                near("$name net", moved - t.fills.sumOf { it.commission } - t.swapCost, t.netPnl, size)
                near("$name costs", t.grossPnl - t.commission - t.spreadCost - t.slippageCost - t.swapCost, t.netPnl, size)
                assertTrue("$name has a negative cost", listOf(t.commission, t.spreadCost, t.slippageCost, t.swapCost).all { it >= 0 })
                near("$name in risks", t.netPnl / t.initialRiskAmount, t.rMultiple)
                equity += t.netPnl
            }
            near("case $seed capital", equity, result.finalEquity)
            near("case $seed curve", equity, result.equityCurve.last())
            assertEquals("case $seed curve", result.barsEvaluated, result.equityCurve.size)
        }
        assertTrue("only $trades trades", trades > CASES * 5)
    }

    /** Funding moves money and no trade. What it took follows from the fills: at a close it is paid for what is held then. */
    @Test fun fundingIsPaidForWhatIsHeld() {
        var gains = 0
        for (seed in 1L..CASES) {
            val case = Case(seed)
            val costs = case.costs.copy(allowPartialFills = false)
            val plain = case.run(costs = costs, close = false).trades
            val paid = case.run(costs = costs, close = false, candles = case.funded).trades
            assertEquals("case $seed", plain.map { listOf(it.entryIndex, it.exitIndex, it.exitReason) }, paid.map { listOf(it.entryIndex, it.exitIndex, it.exitReason) })
            for (t in paid) {
                val sign = if (t.direction == Direction.LONG) 1 else -1
                var expected = 0.0
                for (i in t.entryIndex..t.exitIndex) {
                    val bar = case.funded[i]
                    val inside = sign * bar.futures!!.fundingInside!! * bar.close
                    val atClose = sign * bar.futures!!.fundingAtClose!! * bar.close
                    val before = t.fills.sumOf { if (it.side == "ENTRY") it.quantity else if (it.index < i || it.index == i && it.reason in AT_OPEN) -it.quantity else 0.0 }
                    val after = t.fills.sumOf { if (it.side == "ENTRY") it.quantity else if (it.index <= i) -it.quantity else 0.0 }
                    expected += (costs.swapPerBar + max(0.0, inside)) * before + (atClose + min(0.0, inside)) * after
                }
                near("case $seed ${t.id} funding", expected, t.swapCost, t.entryPrice * t.quantity)
                near("case $seed ${t.id} net", t.grossPnl - t.commission - t.spreadCost - t.slippageCost - t.swapCost, t.netPnl, t.entryPrice * t.quantity)
                if (t.swapCost < 0) gains++
            }
        }
        assertTrue("only $gains trades received more than they paid", gains > CASES)
    }

    /** No order is filled before its signal can be known, and one position ends before the next begins. */
    @Test fun ordersFollowTheirSignals() {
        for (seed in 1L..CASES) {
            val case = Case(seed)
            var free = 0
            for (t in case.run().trades) {
                val name = "case $seed ${t.id}"
                val signal = case.signals[t.entrySignalIndex]
                assertTrue("$name has no signal", if (t.direction == Direction.LONG) signal.longEntry && !signal.shortEntry else signal.shortEntry && !signal.longEntry)
                assertEquals("$name entry", t.entrySignalIndex + 1 + case.costs.latencyBars, t.entryIndex)
                assertTrue("$name overlaps", t.entryIndex >= free && t.exitIndex >= t.entryIndex)
                assertEquals("$name order of the fills", t.fills.map { it.index }.sorted(), t.fills.map { it.index })
                assertTrue("$name fills", t.fills.all { it.index in t.entryIndex..t.exitIndex && it.quantity > 0 })
                free = t.exitIndex + 1
            }
        }
    }

    /** Before the costs every fill has a price that its bar traded at. */
    @Test fun everyFillHasAPriceOfItsBar() {
        for (seed in 1L..CASES) {
            val case = Case(seed)
            for (t in case.run().trades) for (f in t.fills) {
                val bar = case.candles[f.index]
                val low = case.costs.fillPrice(bar.low, t.direction, f.side == "ENTRY")
                val high = case.costs.fillPrice(bar.high, t.direction, f.side == "ENTRY")
                assertTrue("case $seed ${t.id} ${f.reason}: ${f.price} is outside $low to $high", f.price in low * (1 - 1e-12)..high * (1 + 1e-12))
            }
        }
    }

    /** What happened until a bar stays the same when later bars are added. */
    @Test fun laterBarsChangeNothingThatHappenedBefore() {
        for (seed in 1L..CASES) {
            val case = Case(seed)
            val all = case.run(close = false)
            val cut = BARS / 4 + (seed * 37 % (BARS / 2)).toInt()
            val part = case.run(cut, close = false)
            assertEquals("case $seed trades until $cut", all.trades.filter { it.exitIndex < cut }, part.trades)
            assertEquals("case $seed curve until $cut", all.equityCurve.take(cut), part.equityCurve)
        }
    }

    /** Higher fees never improve a trade. They do not move stops or targets, so the trades stay the same ones. */
    @Test fun higherFeesNeverHelp() {
        for (seed in 1L..CASES) {
            val case = Case(seed)
            val cheap = case.run().trades
            val dear = case.run(costs = case.costs.copy(commissionPct = case.costs.commissionPct + 0.05)).trades
            assertEquals("case $seed", cheap.map { it.entryIndex to it.exitIndex }, dear.map { it.entryIndex to it.exitIndex })
            for ((a, b) in cheap.zip(dear)) assertTrue("case $seed ${a.id}: ${b.rMultiple} after higher fees, ${a.rMultiple} before", b.rMultiple < a.rMultiple)
        }
    }

    /** Another unit of the price, such as cents for dollars, changes no result. */
    @Test fun theUnitOfThePriceDoesNotMatter() {
        for (seed in 1L..CASES) {
            val case = Case(seed)
            val costs = case.costs.copy(commissionPerUnit = 0.0, swapPerBar = 0.0)
            val one = case.run(costs = costs)
            val hundred = case.run(costs = costs.copy(tickSize = costs.tickSize * 128), candles = case.candles.map { it.copy(open = it.open * 128, high = it.high * 128, low = it.low * 128, close = it.close * 128) })
            assertEquals("case $seed", one.trades.map { listOf(it.entryIndex, it.exitIndex, it.exitReason) }, hundred.trades.map { listOf(it.entryIndex, it.exitIndex, it.exitReason) })
            near("case $seed capital", one.finalEquity, hundred.finalEquity)
        }
    }

    /** Long and short are treated alike: on prices turned upside down with swapped signals each trade earns the same. */
    @Test fun longAndShortAreTreatedAlike() {
        var trades = 0
        for (seed in 1L..CASES) {
            val case = Case(seed)
            if (case.strategy.stopRule !is StopRule.AtrMultiple || case.strategy.targetRule is TargetRule.Percent) continue
            val costs = case.costs.copy(slippagePct = 0.0, commissionPct = 0.0)
            val sum = 4 * case.candles.maxOf { it.high }
            val turned = case.run(costs = costs, candles = case.candles.map { it.copy(open = sum - it.open, high = sum - it.low, low = sum - it.high, close = sum - it.close) },
                signals = case.signals.map { it.copy(longEntry = it.shortEntry, shortEntry = it.longEntry, exitLong = it.exitShort, exitShort = it.exitLong, invalidationLong = it.invalidationShort, invalidationShort = it.invalidationLong) }).trades
            val plain = case.run(costs = costs).trades
            assertEquals("case $seed", plain.map { listOf(it.entryIndex, it.exitIndex, it.exitReason) }, turned.map { listOf(it.entryIndex, it.exitIndex, it.exitReason) })
            for ((a, b) in plain.zip(turned)) {
                trades++
                near("case $seed ${a.id}", a.rMultiple, b.rMultiple)
                near("case $seed ${a.id} worst", a.maeR!!, b.maeR!!)
                near("case $seed ${a.id} best", a.mfeR!!, b.mfeR!!)
            }
        }
        assertTrue("only $trades trades", trades > CASES)
    }

    /**
     * Paper trading makes the trades of the backtest, also when the session is saved and opened again on the way. The
     * paper engine can take a smaller size, because it plans it at the signal, so the trades are compared in risks. Orders
     * that fill in parts are left out: the paper engine checks the risk again before each part.
     */
    @Test fun paperTradingMakesTheTradesOfTheBacktest() {
        val open = PaperRiskPolicy(maxRiskPerTradePctCap = 100.0, maxDailyLossPct = 100.0, maxWeeklyLossPct = 100.0, maxDrawdownPct = 100.0, maxExposurePct = 1e9, minRiskReward = 0.01, allowWarningEntries = true)
        var trades = 0
        for (seed in 1L..CASES) {
            val case = Case(seed)
            val costs = case.costs.copy(commissionPerTrade = 0.0, allowPartialFills = false)
            val middle = case.candles.map { it.close }.sorted()[BARS / 2]
            val candles = if (seed % 2 == 0L) case.funded else case.candles
            val rule = P22TestFixtures.simpleStrategy(minRiskReward = 0.01, entryThreshold = middle * 1.002, exitThreshold = middle * 0.998)
            // Both directions: above the band long, below it short.
            val strategy = case.strategy.copy(entryRules = rule.entryRules, exitRules = rule.exitRules, shortEntryRules = rule.exitRules, shortExitRules = rule.entryRules)
            fun paper(restored: PaperEngineSnapshot?) = PaperTradingEngine(strategy, candles, "TEST", "1H", Timeframe.H1, costs = costs, positionManagement = case.management, riskPolicy = open, startIndex = WARM_UP, restored = restored)
            val first = paper(null)
            first.runToEnd(BARS / 3 + (seed % (BARS / 2)).toInt())
            val second = paper(first.snapshot())
            assertTrue("case $seed: ${second.warnings}", !second.restoreRejected)
            second.runToEnd()
            val config = ExecutionConfig(100_000.0, costs, startIndex = WARM_UP, warmUpBars = 0, positionManagement = case.management, forceCloseAtEnd = false)
            val expected = SharedExecutionEngine(strategy, candles, "TEST", "1H", config, Timeframe.H1).run().trades
            val actual = second.closedTradesSnapshot().map { it.trade }
            assertEquals("case $seed", expected.map { listOf(it.direction, it.entryIndex, it.exitIndex, it.exitReason) }, actual.map { listOf(it.direction, it.entryIndex, it.exitIndex, it.exitReason) })
            for ((a, b) in expected.zip(actual)) {
                trades++
                near("case $seed ${a.id} entry", a.entryPrice, b.entryPrice)
                near("case $seed ${a.id} exit", a.exitPrice, b.exitPrice)
                near("case $seed ${a.id} in risks", a.rMultiple, b.rMultiple)
            }
        }
        assertTrue("only $trades trades", trades > CASES)
    }

    internal companion object {
        const val CASES = 400L
        const val BARS = 240
        /** Both engines need the average range of the bar of the signal. */
        const val WARM_UP = 20
        const val HOUR = 3_600_000L
        const val START = 1_700_006_400_000L
        /** Orders that end a trade at an open. All others end it inside a bar. */
        val AT_OPEN = setOf("EXIT_SIGNAL", "INVALIDATION", "TIME_EXIT")
    }
}
