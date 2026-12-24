package com.fot.core.p23.agent

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.indicators.factor.FactorEngine
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import java.util.Locale

/** What one market says to the condition of a scan. [value] is null when it has no answer, and [problem] says why. */
class ScanRow(
    val market: ChartMarket,
    val value: Double? = null,
    /** The end of the bar that was read. */ val atMs: Long = 0L,
    /** For how many bars in a row the condition is met, of the [known] ones. 1 means that the last bar brought it. */ val since: Int = 0,
    /** In how many of the last [known] bars it was met. */ val often: Int = 0,
    val known: Int = 0,
    val synthetic: Boolean = false,
    /** The bar is older than a scan of this moment needs. */ val old: Boolean = false,
    val problem: String = "",
) {
    val met: Boolean get() = value != null && value > 0.0
    val share: Double get() = if (known == 0) 0.0 else often.toDouble() / known
}

/**
 * One condition on the last closed bar of several markets. A scan reads no later price, so it is no study and counts no
 * trial, and it says nothing about what comes next.
 */
class MarketScan(
    private val control: ChartControl,
    private val timeframe: Timeframe,
    /** The time of a replay, or 0 for now. Bars that end later stay hidden in every market. */
    private val asOfMs: Long,
    private val nowMs: Long,
) {
    /** [next] is called before each market and ends the scan by throwing. */
    fun run(condition: FactorExpression, markets: List<ChartMarket>, next: () -> Unit = {}): List<ScanRow> {
        fault(condition)?.let { error(it) }
        return markets.map { next(); row(it, condition) }.sortedWith(compareBy({ if (it.value == null) 2 else if (it.met) 0 else 1 }, { it.since }, { it.share }))
    }

    private fun row(market: ChartMarket, condition: FactorExpression): ScanRow {
        val series = try { control.bars(market, timeframe, condition.lookback + COMPARED, asOfMs) } catch (e: ToolCancelledException) { throw e } catch (e: IllegalStateException) { return ScanRow(market, problem = e.message.orEmpty()) }
        val step = series.timeframe.minutes * 60_000L
        val until = if (asOfMs > 0L) asOfMs else if (series.isSynthetic) Long.MAX_VALUE else nowMs
        val bars: List<Candle> = series.candles.dropLastWhile { it.openTimeEpochMs + step > until }.takeLast(condition.lookback + COMPARED)
        if (bars.isEmpty()) return ScanRow(market, problem = if (asOfMs > 0L) "No bar had ended by then." else "There are no bars.")
        val panel = FactorPanel.of(series.symbol, bars, tradedVolume = series.hasTradedVolume)
        condition.missing(panel.fields)?.let { return ScanRow(market, problem = "The condition needs $it, which this market does not give.") }
        val values = FactorEngine.evaluate(condition, panel).single().takeLast(COMPARED)
        val at = bars.last().openTimeEpochMs + step
        if (!values.last().isFinite()) return ScanRow(market, atMs = at, problem = "The condition has no value at the last bar. It needs ${condition.lookback} bars and there are ${bars.size}.")
        val known = values.filter { it.isFinite() }
        val now = if (asOfMs > 0L) asOfMs else nowMs
        return ScanRow(market, values.last(), at, values.reversed().takeWhile { it > 0.0 }.size, known.count { it > 0.0 }, known.size, series.isSynthetic, old = (asOfMs > 0L || !series.isSynthetic) && now - at > OLD_BARS * step)
    }

    companion object {
        /** How many earlier bars say how often the condition is met anyway. */
        const val COMPARED = 250
        const val MAX_MARKETS = 40
        private const val OLD_BARS = 3

        /** Why a formula is no condition for one market at a time, or null. */
        fun fault(e: FactorExpression): String? = when {
            e.crossSectional -> "The condition compares several instruments, and a scan reads one market after the other."
            e.lookback > MAX_LOOKBACK -> "The condition reaches back ${e.lookback} bars. A scan reads $MAX_LOOKBACK at most."
            else -> null
        }

        /** The bars of a live market come in one request of at most 1,000. */
        private const val MAX_LOOKBACK = 700

        /** The result of the tool. [left] names markets that the scan did not read, and why. */
        internal fun report(rows: List<ScanRow>, condition: FactorExpression, timeframe: Timeframe, asOfMs: Long, left: String): Map<String, String> {
            val read = rows.filter { it.value != null }
            fun line(r: ScanRow) = "${ChartControlTools.line(r.market)}: value ${number(r.value!!)}, bar ended ${r.atMs}${if (r.old) " (old, no reading of ${if (asOfMs > 0L) "that time" else "now"})" else ""}, " +
                (if (r.met) "met for ${if (r.since == r.known) "at least " else ""}${r.since} bars in a row, " else "") + "met in ${r.often} of the last ${r.known} bars"
            return buildMap {
                put("status", if (read.isEmpty()) "NO_ANSWER" else "OK")
                put("condition", condition.text)
                put("barSize", timeframe.label)
                put("asOf", if (asOfMs > 0L) asOfMs.toString() else "the last closed bar of each market")
                put("met", read.filter { it.met }.joinToString("\n", transform = ::line).ifEmpty { "none" })
                put("notMet", read.filterNot { it.met }.joinToString("\n", transform = ::line).ifEmpty { "none" })
                rows.filter { it.value == null }.takeIf { it.isNotEmpty() }?.let { none -> put("noAnswer", none.joinToString("\n") { "${ChartControlTools.line(it.market)}: ${it.problem}" }) }
                if (left.isNotEmpty()) put("leftOut", left)
                if (read.isNotEmpty()) put("expected", String.format(Locale.ROOT, "by how often it was met before, %.1f of %d markets meet it at any time; now %d do", read.sumOf { it.share }, read.size, read.count { it.met }))
                put("note", "Met means that the value is above 0. A scan says what is, not what comes next. StudyFormula measures whether a formula goes with the next move." + if (read.any { it.synthetic }) " Built-in markets have invented prices." else "")
            }
        }

        private fun number(x: Double) = "%.6g".format(Locale.ROOT, x)
    }
}
