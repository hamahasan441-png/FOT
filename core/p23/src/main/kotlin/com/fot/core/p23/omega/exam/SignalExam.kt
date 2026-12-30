package com.fot.core.p23.omega.exam

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.p23.quant.factor.eligibleOpen
import com.fot.core.model.Direction
import com.fot.core.p23.omega.engine.SignalEnd
import com.fot.core.p23.omega.engine.SignalLedger
import com.fot.core.p23.omega.engine.SignalRecord
import com.fot.core.p23.omega.engine.Verdict
import com.fot.core.p23.omega.engine.WorldModel
import com.fot.core.p23.omega.engine.WorldState
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.random.Random

/** How the signals of the World Model ended in the past of one market. Results are in units of the risk. */
@Serializable
data class SignalScore(
    val signals: Int, val long: Int, val reachedTarget: Int, val reachedStop: Int,
    /** Mean result before and after costs. Null without signals. */
    val mean: Double? = null, val meanAfterCosts: Double? = null,
    /** The mean of the same trades at random times: same side, same distances, same costs. */
    val atRandom: Double? = null,
    /** Share of the random repeats that did as well or better. */
    val chance: Double? = null,
    /** The same after the correction for the exams of other markets. Null while there is only one. */
    val corrected: Double? = null,
) {
    val enough: Boolean get() = signals >= MIN
    val luck: Double? get() = corrected ?: chance
    val helps: Boolean get() = enough && (luck ?: 1.0) < LIMIT && meanAfterCosts!! > 0
    companion object { const val MIN = 50; const val LIMIT = 0.05 }
}

/**
 * Follows the signals that the World Model would have given, with the rules of the signal record: the entry is the next open,
 * a bar that reached both prices counts as the stop, and a trade without an end closes after [SignalLedger.MAX_BARS] bars.
 * While one runs, the same side gives no second one.
 */
internal class SignalExam(private val series: MarketSeries, private val costPct: Double) {
    private class Trade(val side: Direction, val stop: Double, val target: Double, val end: SignalEnd, val result: Double, val cost: Double)

    private val bars = series.candles
    private val barMs = series.timeframe.minutes * 60_000L
    private val trades = ArrayList<Trade>()
    private val busyUntil = HashMap<Direction, Long>()

    /** [w] is the state at the close of bar [t]. */
    fun offer(w: WorldState, t: Int) {
        val idea = w.idea ?: return
        val target = idea.target ?: return
        if (w.verdict != Verdict.BUY && w.verdict != Verdict.SELL || (busyUntil[idea.side] ?: 0) > w.closedMs + series.publicationLagMs) return
        val close = bars[t].close
        val (end, r) = follow(idea.side, t, idea.stop / close, target / close) ?: return
        busyUntil[idea.side] = end.endedMs!!
        trades += Trade(idea.side, idea.stop / close, target / close, end.end!!, r, cost(idea.stop / close))
    }

    /** The costs in units of the risk. */
    private fun cost(stop: Double): Double = costPct / 100 / abs(1 - stop)

    /** A trade from the bar after [t]. Its stop and target are shares of the close of [t]. Null when the bars end before it does. */
    private fun follow(side: Direction, t: Int, stop: Double, target: Double): Pair<SignalRecord, Double>? {
        val close = bars[t].close
        val open = series.eligibleOpen(t)
        val after = bars.subList(open, minOf(bars.size, open + SignalLedger.MAX_BARS))
        val record = SignalRecord("", series.symbol, series.timeframe.label, series.feedId, series.isSynthetic, WorldModel.VERSION, side, bars[t].openTimeEpochMs + barMs, close, stop * close, target * close, emptyList(), 0L, publicationLagMs = series.publicationLagMs)
        val end = SignalLedger.end(record, after, barMs) ?: return null
        return end to end.result!!
    }

    /** [at] are the bars that a signal could have come from. */
    fun score(at: List<Int>): SignalScore {
        val n = trades.size
        val base = SignalScore(n, trades.count { it.side == Direction.LONG }, trades.count { it.end == SignalEnd.TARGET }, trades.count { it.end == SignalEnd.STOP })
        if (n == 0) return base
        val mean = trades.sumOf { it.result } / n
        val costs = trades.sumOf { it.cost } / n
        val random = Random(SEED)
        // The last bars cannot hold a whole trade, so no random one starts there.
        val from = at.filter { series.eligibleOpen(it) + SignalLedger.MAX_BARS < bars.size }
        if (n < SignalScore.MIN || from.size < SignalScore.MIN) return base.copy(mean = mean, meanAfterCosts = mean - costs)
        var all = 0.0
        var better = 0
        repeat(REPEATS) {
            var sum = 0.0
            for (t in trades) sum += follow(t.side, from[random.nextInt(from.size)], t.stop, t.target)!!.second
            all += sum / n
            if (sum / n >= mean) better++
        }
        return base.copy(mean = mean, meanAfterCosts = mean - costs, atRandom = all / REPEATS, chance = (better + 1.0) / (REPEATS + 1))
    }

    private companion object {
        const val REPEATS = 499
        const val SEED = 20_261_226
    }
}
