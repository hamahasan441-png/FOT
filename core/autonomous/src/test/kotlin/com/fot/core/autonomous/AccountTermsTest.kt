package com.fot.core.autonomous

import com.fot.core.autonomous.ExecutionPropertiesTest.Case
import com.fot.core.autonomous.ExecutionPropertiesTest.Companion.BARS
import com.fot.core.autonomous.ExecutionPropertiesTest.Companion.HOUR
import com.fot.core.autonomous.ExecutionPropertiesTest.Companion.START
import com.fot.core.autonomous.execution.AccountTerms
import com.fot.core.autonomous.execution.ExecutionConfig
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.ExecutionStatus
import com.fot.core.autonomous.execution.MarketConditions
import com.fot.core.autonomous.execution.RateSeries
import com.fot.core.autonomous.execution.SharedExecutionEngine
import com.fot.core.autonomous.execution.StrategySignal
import com.fot.core.autonomous.execution.TradingHours
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.TargetRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToLong

/** The account, the contract, exchange rates and trading hours of the simulator, on the random cases of [ExecutionPropertiesTest]. */
class AccountTermsTest {
    private fun near(message: String, expected: Double, actual: Double, scale: Double = 1.0) = assertEquals(message, expected, actual, 1e-6 * maxOf(1.0, abs(expected), scale))
    private fun flat(rate: Double) = MarketConditions(rate = RateSeries("test", longArrayOf(START), doubleArrayOf(rate), Long.MAX_VALUE))

    /** Closed from the bar [from] of each day of 24 bars on. */
    private class Hours(val from: Int) : TradingHours {
        override val id = "test"
        private fun bar(ms: Long) = Math.floorDiv(ms - START, HOUR)
        override fun closed(ms: Long) = Math.floorMod(bar(ms), 24L) >= from
        override fun nextClose(ms: Long): Long = START + (Math.floorDiv(bar(ms), 24L) * 24 + from) * HOUR
    }

    @Test fun anAccountThatLimitsNothingChangesNothing() {
        for (seed in 1L..CASES) {
            val case = Case(seed)
            val plain = case.run()
            val free = case.run(account = AccountTerms("USD", "USD", marginPct = 0.001))
            assertEquals("case $seed", plain.trades, free.trades)
            assertEquals("case $seed", plain.equityCurve, free.equityCurve)
            assertNull(plain.account)
            assertTrue("case $seed", free.account!!.let { it.opened <= it.asked && it.tooSmall + it.cut + it.noShort + it.noRate + it.atClose + it.stopOuts == 0 })
        }
    }

    /** Every order is on the step, inside its limits and covered by the deposit, and it never risks more than the rule allows. */
    @Test fun ordersFitTheContractAndTheDeposit() {
        var trades = 0; var cut = 0; var small = 0
        val terms = AccountTerms("USD", "USD", unitsPerLot = 10.0, lotStep = 0.5, minLots = 1.0, maxLots = 40.0, marginPct = 20.0)
        for (seed in 1L..CASES) {
            val case = Case(seed)
            val result = case.run(equity = 5_000.0, account = terms)
            var equity = 5_000.0
            for (t in result.trades) {
                val name = "case $seed ${t.id}"
                trades++
                for (f in t.fills) { val steps = f.quantity / 5.0; assertEquals("$name ${f.quantity}", steps.roundToLong().toDouble(), steps, 1e-6) }
                assertTrue("$name ${t.quantity}", t.quantity <= 400.0 + 1e-6)
                assertTrue("$name needs more than the capital", t.quantity * t.fills.first().price * 0.2 <= equity * (1 + 1e-9))
                // Later parts of an order can fill at another price than the first one.
                if (!case.costs.allowPartialFills) assertTrue("$name risks ${t.initialRiskAmount} of $equity", t.quantity >= 10.0 - 1e-9 && t.initialRiskAmount <= equity * 0.01 * (1 + 1e-9))
                near("$name bought and sold", t.fills.filter { it.side == "ENTRY" }.sumOf { it.quantity }, t.fills.filter { it.side == "EXIT" }.sumOf { it.quantity })
                equity += t.netPnl
            }
            near("case $seed capital", equity, result.finalEquity)
            val use = result.account!!
            assertEquals("case $seed", result.trades.size, use.opened)
            assertTrue("case $seed ${use.highestLeverage}", use.highestLeverage <= 5.0 + 1e-9)
            cut += use.cut; small += use.tooSmall
        }
        assertTrue("$trades trades, $cut cut, $small too small", trades > CASES && cut > 20 && small > 20)
    }

    /** With a rate that does not move, an account in another currency is the same account in other units. */
    @Test fun aSteadyRateOnlyChangesTheUnit() {
        for (seed in 1L..CASES) {
            val case = Case(seed)
            val quote = case.run(equity = 10_000.0)
            val other = case.run(equity = 15_000.0, account = AccountTerms("EUR", "USD", marginPct = 0.001), conditions = flat(1.5))
            assertEquals("case $seed", quote.trades.map { listOf(it.entryIndex, it.exitIndex, it.exitReason) }, other.trades.map { listOf(it.entryIndex, it.exitIndex, it.exitReason) })
            for ((a, b) in quote.trades.zip(other.trades)) {
                near("case $seed ${a.id} quantity", a.quantity, b.quantity)
                near("case $seed ${a.id} net", a.netPnl * 1.5, b.netPnl, a.quantity * a.entryPrice)
                near("case $seed ${a.id} costs", a.totalCosts * 1.5, b.totalCosts, a.quantity * a.entryPrice)
                near("case $seed ${a.id} in risks", a.rMultiple, b.rMultiple, 1e3)
            }
            near("case $seed", quote.finalEquity * 1.5, other.finalEquity)
        }
    }

    @Test fun laterBarsAndRatesChangeNothingThatHappenedBefore() {
        for (seed in 1L..CASES) {
            val case = Case(seed)
            val rates = MarketConditions(Hours(20), RateSeries.of("EURUSD", Case(seed + 1_000).candles, HOUR, inverse = true))
            val terms = AccountTerms("EUR", "USD", unitsPerLot = 0.1, lotStep = 0.01, minLots = 0.01, marginPct = 10.0, flatBeforeClose = seed % 2 == 0L)
            val cut = BARS / 4 + (seed * 37 % (BARS / 2)).toInt()
            val cutRates = MarketConditions(Hours(20), RateSeries.of("EURUSD", Case(seed + 1_000).candles.take(cut), HOUR, inverse = true))
            val all = case.run(close = false, account = terms, conditions = rates)
            val part = case.run(cut, close = false, account = terms, conditions = cutRates)
            assertEquals("case $seed", all.trades.filter { it.exitIndex < cut }, part.trades)
            assertEquals("case $seed", all.equityCurve.take(cut), part.equityCurve)
        }
    }

    @Test fun aClosedMarketFillsNothing() {
        var ended = 0; var refused = 0
        for (seed in 1L..CASES) {
            val case = Case(seed)
            val hours = MarketConditions(Hours(20))
            val through = case.run(conditions = hours)
            for (f in through.fills.filter { it.index < BARS - 1 }) assertTrue("case $seed fills at ${f.index}", f.index % 24 < 20)
            val flat = case.run(account = AccountTerms("USD", "USD", marginPct = 0.001, flatBeforeClose = true), conditions = hours)
            for (t in flat.trades) {
                assertEquals("case $seed ${t.id} stays open over a close", t.entryIndex / 24, t.exitIndex / 24)
                assertTrue("case $seed ${t.id} opens at a close", t.entryIndex % 24 < 19)
                if (t.exitReason == SharedExecutionEngine.SESSION_END) { ended++; assertEquals(19, t.exitIndex % 24) }
            }
            refused += flat.account!!.atClose
        }
        assertTrue("$ended ended, $refused refused", ended > 50 && refused > 20)
    }

    private val start = START
    private fun bars(vararg close: Double) = close.mapIndexed { i, c -> val o = if (i == 0) c else close[i - 1]; Candle(start + i * HOUR, o, maxOf(o, c), minOf(o, c), c, 1.0) }
    private fun run(bars: List<Candle>, terms: AccountTerms, equity: Double, risk: Double, long: Boolean, stopPct: Double, conditions: MarketConditions? = null) =
        SharedExecutionEngine(P22TestFixtures.simpleStrategy(minRiskReward = 0.01).copy(stopRule = StopRule.Percent(stopPct), targetRule = TargetRule.Percent(40.0)), bars, "TEST", "1H",
            ExecutionConfig(equity, ExecutionCosts(slippagePct = 0.0), warmUpBars = 0, riskPerTradePct = risk, account = terms), Timeframe.H1,
            bars.mapIndexed { i, c -> StrategySignal(i, c.openTimeEpochMs, longEntry = long && i == 0, shortEntry = !long && i == 0, exitLong = false, exitShort = false, invalidationLong = false, invalidationShort = false) },
            conditions = conditions).run()

    @Test fun theBrokerClosesWhatTheCapitalNoLongerCovers() {
        // 1,000 of capital buy 100 units at 100 with a deposit of 10 %. At 95 half of the deposit is left.
        val terms = AccountTerms("USD", "USD", marginPct = 10.0, stopOutPct = 50.0)
        val falling = bars(100.0, 100.0, 97.0, 94.0, 90.0)
        val t = run(falling, terms, 1_000.0, 90.0, long = true, stopPct = 9.0).trades.single()
        assertEquals(SharedExecutionEngine.MARGIN_CALL to 95.0, t.exitReason to t.exitPrice)
        assertEquals(100.0, t.quantity, 1e-9)
        assertEquals(-500.0, t.netPnl, 1e-9)
        val short = run(bars(100.0, 100.0, 103.0, 106.0), terms, 1_000.0, 90.0, long = false, stopPct = 9.0).trades.single()
        assertEquals(SharedExecutionEngine.MARGIN_CALL to 105.0, short.exitReason to short.exitPrice)
        assertEquals("a gap is filled where the market opens", 93.0, run(bars(100.0, 100.0, 97.0).let { it + Candle(start + 3 * HOUR, 93.0, 93.0, 92.0, 92.0, 1.0) }, terms, 1_000.0, 90.0, true, 9.0).trades.single().exitPrice, 1e-9)
        // The stop of the rule comes first when it is nearer, and nobody closes a position that was paid in full.
        assertEquals("STOP_LOSS", run(falling, terms, 1_000.0, 90.0, long = true, stopPct = 4.0).trades.single().exitReason)
        assertEquals("STOP_LOSS", run(falling, terms.copy(marginPct = 100.0), 1_000.0, 90.0, long = true, stopPct = 9.0).trades.single().exitReason)
    }

    @Test fun whatTheAccountRefusesIsCounted() {
        val rising = bars(100.0, 100.0, 101.0, 102.0)
        val usd = AccountTerms("USD", "USD", lotStep = 1.0, minLots = 1.0)
        // A risk of 1 % of 1,000 with a stop of 5 % buys 2 units.
        assertEquals(2.0, run(rising, usd, 1_000.0, 1.0, true, 5.0).trades.single().quantity, 1e-9)
        val small = run(rising, usd, 400.0, 1.0, true, 5.0)
        assertTrue(small.trades.isEmpty() && small.account!!.let { it.asked == 1 && it.tooSmall == 1 && it.opened == 0 })
        assertEquals(1, run(rising, usd.copy(canShort = false), 1_000.0, 1.0, false, 5.0).account!!.noShort)
        val cut = run(rising, usd, 1_000.0, 90.0, true, 5.0)
        assertEquals("the money buys 10 units", 10.0, cut.trades.single().quantity, 1e-9)
        assertEquals(1 to 1.0, cut.account!!.cut to cut.account!!.highestLeverage)
        val eur = usd.copy(currency = "EUR")
        assertEquals(ExecutionStatus.INSUFFICIENT_DATA, run(rising, eur, 1_000.0, 1.0, true, 5.0).status)
        val late = MarketConditions(rate = RateSeries("x", longArrayOf(start + 2 * HOUR), doubleArrayOf(1.0)))
        assertEquals(1, run(rising, eur, 1_000.0, 1.0, true, 5.0, late).account!!.noRate)
        assertEquals(ExecutionStatus.INSUFFICIENT_DATA, run(rising, usd.copy(flatBeforeClose = true), 1_000.0, 1.0, true, 5.0).status)
    }

    @Test fun aRateCountsFromTheCloseOfItsBar() {
        val r = RateSeries.of("USDJPY", bars(100.0, 125.0), HOUR, inverse = true)
        assertNull(r.at(start))
        assertNull(r.at(start + HOUR - 1))
        assertEquals(0.01, r.at(start + HOUR)!!, 1e-12)
        assertEquals(0.01, r.at(start + 2 * HOUR - 1)!!, 1e-12)
        assertEquals(0.008, r.at(start + 2 * HOUR)!!, 1e-12)
        assertNull("an old rate is no rate", r.at(start + 10 * 86_400_000L))
        assertTrue(r.id, r.id.startsWith("USDJPY inverse#"))
        // The result of a trade is changed at the rate of its end, and the size at the rate of its start.
        val yen = run(bars(100.0, 100.0, 110.0, 110.0), AccountTerms("USD", "JPY"), 1_000.0, 1.0, true, 10.0,
            MarketConditions(rate = RateSeries("x", longArrayOf(start, start + 3 * HOUR), doubleArrayOf(0.01, 0.02)))).trades.single()
        assertEquals("10 dollars are 1,000 yen, and the stop is 10 yen away", 100.0, yen.quantity, 1e-9)
        assertEquals(100.0 * 10.0 * 0.02, yen.netPnl, 1e-9)
        assertEquals(2.0, yen.rMultiple, 1e-9)
        assertEquals(Direction.LONG, yen.direction)
    }

    private companion object { const val CASES = 200L }
}
