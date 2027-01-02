package com.fot.core.p23.qx

import com.fot.core.autonomous.execution.BacktestLabReport
import com.fot.core.autonomous.stats.BlockBootstrap
import com.fot.core.autonomous.stats.StatPolicy
import com.fot.core.autonomous.stats.TailMetrics
import java.util.Locale
import kotlin.math.sqrt

/** One number of a tested rule as text. [how] says how it was measured and what it assumes. */
data class RunNumber(val name: String, val value: String, val how: String)

/** The test of the rule in one window, with the result of the simple rule and of holding in the same bars. */
internal class TestedWindow(val report: BacktestLabReport, val spanMs: Long, val initialEquity: Double, val baselinePct: Double, val holdPct: Double)

/**
 * What the counted test windows of one rule say together, after costs. In the test every window starts with the same
 * capital; here the windows follow each other. A number that the trades cannot give is left out and never shown as zero.
 */
internal object RunNumbers {
    private const val YEAR_MS = 365.25 * 86_400_000
    private const val RUNS = 1_000

    /** [everyWindow] is true for a plan whose windows all count, whatever the bars before them brought. */
    fun of(windows: List<TestedWindow>, all: Int, seed: Long, policy: StatPolicy = StatPolicy.DEFAULT, everyWindow: Boolean = false): List<RunNumber> {
        val trades = windows.flatMap { it.report.trades }
        if (windows.isEmpty()) return listOf(RunNumber("Trades", "0 in 0 of $all test windows", if (everyWindow) "No window could be tested." else "No window counts, because the bars before them did not support the rule."))
        val out = ArrayList<RunNumber>()
        out += RunNumber("Trades", "${trades.size} in ${windows.size} of $all test windows", if (everyWindow) "The rule was fixed before the test, so every window counts." else "Only windows whose earlier bars supported the rule count.")
        val years = windows.sumOf { it.spanMs } / YEAR_MS
        // The change of the capital at every bar, also at bars without a position.
        val changes = windows.flatMap { w -> var before = w.initialEquity; w.report.equityCurve.map { now -> (now / before - 1).also { before = now } } }.toDoubleArray()
        val sound = changes.isNotEmpty() && changes.all { it.isFinite() && it > -1 }
        if (sound) {
            var capital = 1.0
            var top = 1.0
            var fall = 0.0
            for (c in changes) { capital *= 1 + c; top = maxOf(top, capital); fall = maxOf(fall, 1 - capital / top) }
            fun chained(of: (TestedWindow) -> Double) = signed((windows.fold(1.0) { a, w -> a * (1 + of(w) / 100) } - 1) * 100, "%")
            out += RunNumber("Return", signed((capital - 1) * 100, "%"), "All windows after each other. In the same bars the simple trend rule made ${chained { it.baselinePct }} and the price ${chained { it.holdPct }}.")
            out += RunNumber("Largest fall", text(fall * 100, "%"), "From the highest capital at a close to the lowest one after it. Inside a bar it can be larger.")
        }
        if (trades.isNotEmpty()) {
            val r = trades.map { it.rMultiple }.toDoubleArray()
            val range = BlockBootstrap.meanRange(r, 0.025, RUNS, seed, policy)
            out += RunNumber("Result of one trade", signed(r.average(), "R", 3) + (range?.let { ", between ${signed(it.first, "R", 3)} and ${signed(it.second, "R", 3)}" } ?: ""),
                if (range == null) "The mean, in units of the first risk. A range needs ${policy.minTrades} trades." else "The mean, in units of the first risk. 95 of 100 samples of these trades, drawn in blocks, have a mean in this range.")
            val won = trades.filter { it.netPnl > 0 }.sumOf { it.netPnl }
            val lost = -trades.filter { it.netPnl < 0 }.sumOf { it.netPnl }
            out += RunNumber("Won for each one lost", if (lost > 0) text(won / lost, "") else "nothing was lost", "The profit factor: all gains divided by all losses. ${trades.count { it.isWin }} of ${trades.size} trades won.")
            trades.filter { it.initialRiskAmount > 0 }.takeIf { it.isNotEmpty() }?.let { known ->
                out += RunNumber("Costs of one trade", text(known.sumOf { it.totalCosts / it.initialRiskAmount } / known.size, "R", 3), "Spread, fees, slippage and overnight costs. They are assumed and are taken off in every number here.")
            }
        }
        if (sound && years > 0) {
            val mean = changes.average()
            val perYear = changes.size / years
            val spread = sqrt(changes.sumOf { (it - mean) * (it - mean) } / (changes.size - 1).coerceAtLeast(1))
            val down = sqrt(changes.sumOf { minOf(it, 0.0).let { d -> d * d } } / changes.size)
            if (spread > 1e-12 && down > 1e-12) out += RunNumber("Sharpe and Sortino ratio", "${signed(mean / spread * sqrt(perYear), "")} and ${signed(mean / down * sqrt(perYear), "")}",
                "For one year, from the capital at each of ${String.format(Locale.ROOT, "%,.0f", perYear)} bars a year, without an interest rate. It assumes that one change does not depend on the last.")
        }
        val bars = windows.sumOf { it.report.barsEvaluated }
        if (bars > 0) out += RunNumber("Time in the market", text(windows.sumOf { it.report.barsInMarket } * 100.0 / bars, "%"), "The share of the bars with an open position.")
        val turned = windows.sumOf { it.report.metrics?.turnover ?: 0.0 }
        if (years > 0 && trades.isNotEmpty()) out += RunNumber("Turnover", text(turned / years, "times the capital a year"), "Everything bought and sold, divided by the capital at the start of a window.")
        TailMetrics.cvar(trades.map { it.rMultiple }.toDoubleArray(), 0.95)?.takeIf { trades.size >= 20 }?.let {
            out += RunNumber("The worst trades", signed(it, "R"), "The mean of the worst 5 % of the trades. A gap over the stop makes it worse than -1 R.")
        }
        val made = windows.map { w -> w.report.metrics!!.netReturnPct }.sorted()
        out += RunNumber("Spread of the windows", "${signed(made.first(), "%")} to ${signed(made.last(), "%")}, middle ${signed(made[made.size / 2], "%")}",
            "${made.count { it > 0 }} of ${made.size} windows ended above zero, and ${windows.count { it.report.metrics!!.netReturnPct > it.baselinePct }} were better than the simple trend rule.")
        return out
    }

    private fun signed(value: Double, unit: String, places: Int = 2) = text(value, unit, places, "+")
    private fun text(value: Double, unit: String, places: Int = 2, sign: String = "") = String.format(Locale.ROOT, "%$sign.${places}f", value) + if (unit.isEmpty()) "" else " $unit"
}
