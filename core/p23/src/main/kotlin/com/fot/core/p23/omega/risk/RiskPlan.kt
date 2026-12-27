package com.fot.core.p23.omega.risk

import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.omega.chart.ChartReading
import com.fot.core.p23.omega.chart.ReadMarket
import com.fot.core.p23.omega.engine.ExitEngine
import com.fot.core.p23.omega.engine.Readings
import com.fot.core.p23.omega.engine.ScenarioEngine
import com.fot.core.p23.omega.engine.TradeIdea
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * How far a market moves in the next [AHEAD] bars without any opinion about the side. Both distances are in the units of the price.
 * The two constants come from ten markets of Binance spot and were judged on others that they had never seen (docs/RISK_PLAN.md).
 */
class MoveReach(
    /** The forecast of the usual move. */
    val usual: Double,
    /** Two average ranges of 14 bars, the stop that FOT uses for its signals. */
    val ranges: Double,
    /** True for the source and the bar lengths that the constants were judged on. */
    val measured: Boolean,
) {
    init { require(usual.isFinite() && usual > 0 && ranges.isFinite() && ranges > 0) { "Distances must be positive." } }

    /**
     * A stop that ordinary movement reaches about equally often in calm and in wild times. Two average ranges are too near when
     * the market gets wilder, and the forecast alone corrects too much. Their geometric mean did better than either.
     */
    val even: Double get() = sqrt(ranges * EVEN * usual)

    /** How often the price reaches [distance] on one side within [AHEAD] bars, whatever the reason. Never below what was counted for the farthest distance. */
    fun touched(distance: Double): Double {
        val at = (distance / usual / STEP).coerceIn(0.0, (TOUCHED.size - 1).toDouble())
        val i = at.toInt().coerceAtMost(TOUCHED.size - 2)
        return TOUCHED[i] + (TOUCHED[i + 1] - TOUCHED[i]) * (at - i)
    }

    companion object {
        const val AHEAD = ScenarioEngine.HORIZON
        /** Makes the forecast as wide on average as two average ranges. */
        private const val EVEN = 0.6258
        private const val STEP = 0.25
        /** Share of touches at 0, 0.25, 0.5 ... 3 usual moves, from 7,533 cases. */
        private val TOUCHED = doubleArrayOf(1.0, 0.7613, 0.5524, 0.3842, 0.2638, 0.1785, 0.1236, 0.0871, 0.0625, 0.0445, 0.0337, 0.0238, 0.0182)
        private val MEASURED = setOf(Timeframe.H1.label, Timeframe.H4.label)

        /** From what the engines of a reading found already, or null when they had too few bars for a forecast. */
        fun of(market: ReadMarket, r: Readings, close: Double): MoveReach? {
            val size = r.of(ScenarioEngine)?.expected ?: return null
            val exits = r.of(ExitEngine) ?: return null
            return MoveReach(size.share * close, (exits.volatilityShort - exits.volatilityLong) / 2, market.timeframe in MEASURED && market.feedId == BinanceSpotProvider.FEED_ID)
        }
    }
}

/** A planned trade against the reach of its market and against its costs. It judges the stop and the costs, never the side. */
class RiskPlan(val idea: TradeIdea, val reach: MoveReach, /** What it costs to go in and out, in percent of the price, or null. */ val roundTripPct: Double?) {
    private val way = if (idea.side == Direction.LONG) -1 else 1
    val distance: Double get() = abs(idea.entry - idea.stop)
    val evenStop: Double get() = idea.entry + way * reach.even
    /** Chance that ordinary movement alone reaches the stop of the plan, and the even one, within [MoveReach.AHEAD] bars. */
    val touched: Double get() = reach.touched(distance)
    val touchedEven: Double get() = reach.touched(reach.even)
    /** The costs as a share of what is risked. */
    val costOfRisk: Double? get() = costOf(distance)
    val costOfEvenRisk: Double? get() = costOf(reach.even)

    /** What the target pays against the even stop, or null without a target. */
    val rewardOfEven: Double? get() = idea.target?.let { abs(it - idea.entry) / reach.even }

    private fun costOf(risk: Double) = roundTripPct?.takeIf { it > 0 && risk > 0 }?.let { it / 100 * idea.entry / risk }

    companion object {
        fun of(r: ChartReading, roundTripPct: Double?): RiskPlan? {
            val idea = r.world.idea ?: return null
            // A market so wild that the stop would be below zero has no such plan.
            return RiskPlan(idea, MoveReach.of(r.market, r.readings, idea.entry) ?: return null, roundTripPct).takeIf { it.evenStop > 0 }
        }
    }
}
