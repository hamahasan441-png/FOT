package com.fot.core.p23.qx

import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabReport
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.p23.omega.MadeMarkets
import com.fot.core.strategy.catalog.StrategyCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The prices are made. Every expected number was worked out by hand. */
class RunNumbersTest {
    private val run = BacktestLabEngine.run(BacktestLabRequest(StrategyCatalog.byId("trend.ma_adx_pullback")!!, MadeMarkets.series(MadeMarkets.walk(3_000, seed = 3)))).also { check(it.trades.size >= 5) { "${it.trades.size} trades" } }
    private val halfYear = (365.25 * 86_400_000 / 2).toLong()

    private fun window(equity: List<Double>, results: List<Double>, netPct: Double, turnover: Double, inMarket: Int, simple: Double, hold: Double): TestedWindow {
        val trades = results.mapIndexed { i, r -> run.trades[i % 5].copy(rMultiple = r, netPnl = r * 10, initialRiskAmount = 10.0, commission = 1.0, spreadCost = 0.5, slippageCost = 0.5, swapCost = 0.0) }
        val report: BacktestLabReport = run.copy(equityCurve = equity, trades = trades, metrics = run.metrics!!.copy(netReturnPct = netPct, turnover = turnover), barsEvaluated = equity.size, barsInMarket = inMarket)
        return TestedWindow(report, halfYear, 100.0, simple, hold)
    }

    @Test fun `the windows follow each other and give the numbers of the whole test`() {
        val n = RunNumbers.of(listOf(
            window(listOf(110.0, 99.0), listOf(1.0, -1.0), -1.0, 3.0, 1, 1.0, 10.0),
            window(listOf(100.0, 120.0), listOf(2.0), 20.0, 1.0, 2, 1.0, -10.0)), all = 3, seed = 1).associateBy { it.name }
        fun value(name: String) = n.getValue(name).value
        assertEquals("3 in 2 of 3 test windows", value("Trades"))
        assertEquals("+18.80 %", value("Return"))
        assertTrue(n.getValue("Return").how, "simple trend rule made +2.01 % and the price -1.00 %" in n.getValue("Return").how)
        assertEquals("10.00 %", value("Largest fall"))
        assertEquals("too few trades for a range", "+0.667 R", value("Result of one trade"))
        assertEquals("3.00", value("Won for each one lost"))
        assertEquals("0.200 R", value("Costs of one trade"))
        assertEquals("+0.77 and +2.00", value("Sharpe and Sortino ratio"))
        assertEquals("75.00 %", value("Time in the market"))
        assertEquals("4.00 times the capital a year", value("Turnover"))
        assertEquals("-1.00 % to +20.00 %, middle +20.00 %", value("Spread of the windows"))
        assertTrue(n.getValue("Spread of the windows").how, n.getValue("Spread of the windows").how.startsWith("1 of 2 windows ended above zero, and 1 were better"))
        assertFalse("five in a hundred of three trades is nothing", "The worst trades" in n)
    }

    @Test fun `many trades give a range and a tail`() {
        val results = List(100) { i -> if (i % 20 == 0) -1.5 else if (i % 2 == 0) -1.0 else 1.2 }
        val n = RunNumbers.of(listOf(window(listOf(100.0, 101.0, 102.0), results, 2.0, 9.0, 3, 0.0, 0.0)), 1, 7).associateBy { it.name }
        assertEquals("-1.50 R", n.getValue("The worst trades").value)
        val (low, high) = Regex("between ([+-][0-9.]+) R and ([+-][0-9.]+) R").find(n.getValue("Result of one trade").value)!!.destructured
        assertTrue("$low $high", low.toDouble() < results.average() && high.toDouble() > results.average())
        assertFalse("without one falling bar there is no Sortino ratio", "Sharpe and Sortino ratio" in n)
    }

    @Test fun `a rule without a counted window has no numbers that look like a result`() {
        assertEquals(listOf("0 in 0 of 9 test windows"), RunNumbers.of(emptyList(), 9, 1).map { it.value })
        assertEquals("No window could be tested.", RunNumbers.of(emptyList(), 9, 1, everyWindow = true).single().how)
        val still = RunNumbers.of(listOf(window(listOf(100.0, 100.0), emptyList(), 0.0, 0.0, 0, 0.0, 0.0)), 1, 1).map { it.name }
        assertTrue("$still", still.none { it in setOf("Result of one trade", "Won for each one lost", "Sharpe and Sortino ratio", "Turnover", "The worst trades") })
    }
}
