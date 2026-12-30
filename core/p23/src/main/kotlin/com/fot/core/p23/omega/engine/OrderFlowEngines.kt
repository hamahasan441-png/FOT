package com.fot.core.p23.omega.engine

import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.p23.marketdata.live.TradeFlow
import com.fot.core.p23.quant.AggressorSide
import com.fot.core.p23.quant.FlowHypothesisStatus
import com.fot.core.p23.quant.ProfileConfig
import com.fot.core.p23.quant.ProfileWindowSpec
import com.fot.core.p23.quant.VolumeProfile
import com.fot.core.p23.quant.VolumeProfileEngine
import com.fot.core.p23.quant.WindowKind
import com.fot.core.p23.quant.barsFromSeries
import java.math.BigDecimal
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** Days of the bars in UTC. A stub, like the first hours of a week in currencies, joins the next day. */
internal fun dayStarts(bars: List<Candle>): List<Int> {
    val starts = ArrayList<Int>()
    for (i in bars.indices) if (i == 0 || Math.floorDiv(bars[i].openTimeEpochMs, DAY_MS) != Math.floorDiv(bars[i - 1].openTimeEpochMs, DAY_MS)) starts += i
    if (starts.size < 3) return starts
    val sizes = starts.zipWithNext { a, b -> b - a }.sorted()
    val usual = sizes[sizes.size / 2]
    return starts.filterIndexed { k, s -> k == 0 || k == starts.lastIndex || starts[k] - starts[k - 1] >= usual / 4 || s == starts[0] }
}
internal const val DAY_MS = 86_400_000L

/** Where volume was traded in one stretch of time. */
data class ValueView(val fromMs: Long, val toMs: Long, val poc: Double, val high: Double, val low: Double, val hvn: List<Double>, val lvn: List<Double>, val fromTrades: Boolean)

data class ProfileReading(
    /** The running day. It still grows. */
    val developing: ValueView?,
    /** The last finished day. */
    val previous: ValueView?,
    /** Finished days before that, newest first. */
    val earlier: List<ValueView>,
    /** All bars together. */
    val composite: ValueView?,
    /** Offered size or tick counts are proxies. No executions are implied. */
    val volumeProxy: String? = null,
)

object ProfileEngine : OmegaEngine<ProfileReading>(EngineId.PROFILE, 1, setOf(Need.BARS, Need.VOLUME), 60) {
    private const val ROWS = 100
    private const val DAYS = 5

    /** Price step for about [ROWS] rows over [range]: 1, 2 or 5 times a power of ten. */
    internal fun step(range: Double): BigDecimal {
        val raw = range / ROWS
        val power = 10.0.pow(floor(log10(raw)))
        val m = raw / power
        return BigDecimal.valueOf(if (m <= 1) 1L else if (m <= 2) 2L else if (m <= 5) 5L else 10L).movePointRight(floor(log10(raw)).toInt())
    }

    private fun view(p: VolumeProfile, from: Long, to: Long): ValueView? {
        val poc = p.poc ?: return null
        return ValueView(from, to, poc.toDouble(), (p.vah ?: poc).toDouble(), (p.valLevel ?: poc).toDouble(), p.hvn.map { it.toDouble() }, p.lvn.map { it.toDouble() }, !p.approximation)
    }

    private fun profile(x: EngineInput, from: Int, until: Int): ValueView? {
        val part = x.bars.subList(from, until)
        val range = part.maxOf { it.high } - part.minOf { it.low }
        if (part.size < 3 || range <= 0 || part.sumOf { it.volume } <= 0) return null
        val start = part.first().openTimeEpochMs
        val end = x.closeMs(until - 1)
        return view(VolumeProfileEngine.referenceProfileForWindow(barsFromSeries(x.series.copy(candles = part, regimeByIndex = null), x.series.symbol), emptyList(),
            ProfileWindowSpec("day-$start", "Day", WindowKind.PRIOR_SESSION, start, end), x.series.symbol, ProfileConfig(), end, priceIncrement = step(range)), start, end)
    }

    /** The last day of the list is the running one. */
    internal fun days(x: EngineInput): Pair<ValueView?, List<ValueView>> {
        val starts = dayStarts(x.bars)
        val running = profile(x, starts.last(), x.bars.size)
        val done = starts.zipWithNext().takeLast(DAYS).asReversed().mapNotNull { (a, b) -> profile(x, a, b) }
        return running to done
    }

    override fun compute(x: EngineInput): Computed<ProfileReading> {
        val (running, done) = days(x)
        val flow = x.flow?.profile?.let { view(it, it.windowStartMs, x.asOfMs) }
        val composite = profile(x, 0, x.bars.size)
        if (running == null && done.isEmpty()) throw NotNow("There is no volume to spread over the prices.", setOf(Need.VOLUME))
        val close = x.bars.last().close
        val now = x.closeMs(x.bars.lastIndex)
        val out = ArrayList<Evidence>()
        done.firstOrNull()?.let { d ->
            val width = (d.high - d.low).coerceAtLeast(1e-12)
            val (side, text) = when {
                close > d.high -> Direction.LONG to "The price is above the value area of the last day."
                close < d.low -> Direction.SHORT to "The price is below the value area of the last day."
                else -> Direction.NEUTRAL to "The price is inside the value area of the last day."
            }
            val far = if (side == Direction.LONG) (close - d.high) / width else if (side == Direction.SHORT) (d.low - close) / width else 0.0
            out += evidence(x, "VALUE_AREA", side, if (side == Direction.NEUTRAL) 0.3 else 0.35 + 0.35 * min(1.0, far), Family.VALUE, x.bars.last().openTimeEpochMs, now, text, d.poc, if (side == Direction.LONG) d.high else if (side == Direction.SHORT) d.low else null)
        }
        return Computed(ProfileReading(flow ?: running, done.firstOrNull(), done.drop(1), composite, x.volumeProxy), out,
            (if (flow != null) "The running profile is made of single trades. " else "") + "The volume of a bar is spread evenly over its range, because bars do not say at which price it was traded. " + x.series.volumeSemantics)
    }
}

data class DeltaReading(
    /** Bought minus sold, for each of the last bars. */
    val bars: List<Pair<Long, Double>>,
    val cumulative: List<Double>,
    /** Bought minus sold as a share of all volume, last 20 bars. */
    val share: Double,
    /** How unusual the last bar is against the 100 before it; 0 is usual. */
    val lastZ: Double,
    /** The price made a new extreme that the delta did not follow. */
    val divergence: Direction,
    val stackedBuy: Int, val stackedSell: Int,
    /** True when the exchange stated the side. */
    val stated: Boolean,
)

object DeltaEngine : OmegaEngine<DeltaReading>(EngineId.DELTA, 1, setOf(Need.BARS, Need.SIDES), 60) {
    private const val SHOWN = 200
    override val watches get() = setOf(Need.BARS, Need.TRADES)

    override fun compute(x: EngineInput): Computed<DeltaReading> {
        x.volumeProxy?.let { throw NotNow("$it cannot establish executed trade delta.", setOf(Need.SIDES)) }
        val part = x.bars.takeLast(SHOWN).takeLastWhile { bar ->
            bar.volume.isFinite() && bar.boughtVolume?.let { it in 0.0..bar.volume } == true
        }
        if (part.size < 30) throw NotNow("The bars do not say how much buyers took. Single trades do, but only since the app watches them.", setOf(Need.SIDES))
        val delta = part.map { 2 * it.boughtVolume!! - it.volume }
        val cum = delta.runningReduce(Double::plus)
        val recent = part.takeLast(20)
        val share = delta.takeLast(20).sum() / recent.sumOf { it.volume }.coerceAtLeast(1e-12)
        val before = delta.dropLast(1).takeLast(100)
        val mean = before.average()
        val sd = sqrt(before.sumOf { (it - mean) * (it - mean) } / before.size)
        val z = if (sd > 0) (delta.last() - mean) / sd else 0.0
        // A new extreme of the last 20 closes that the running sum did not make.
        val n = part.size
        val w = min(20, n - 1)
        val closes = part.map { it.close }
        val high = closes.last() >= closes.takeLast(w).max() && cum.last() < cum.takeLast(w).max() - 0.25 * (cum.takeLast(w).max() - cum.takeLast(w).min())
        val low = closes.last() <= closes.takeLast(w).min() && cum.last() > cum.takeLast(w).min() + 0.25 * (cum.takeLast(w).max() - cum.takeLast(w).min())
        val divergence = if (high && !low) Direction.SHORT else if (low && !high) Direction.LONG else Direction.NEUTRAL
        val bar = x.flow?.footprint?.bars?.lastOrNull()
        val now = x.closeMs(x.bars.lastIndex)
        val out = ArrayList<Evidence>()
        val side = if (share > 0.05) Direction.LONG else if (share < -0.05) Direction.SHORT else Direction.NEUTRAL
        out += evidence(x, "DELTA", side, min(0.7, 0.2 + 2 * abs(share)), Family.AGGRESSION, recent.first().openTimeEpochMs, now, "Over 20 bars ${"%.0f".format(java.util.Locale.ROOT, abs(share) * 100)} % more was ${if (share >= 0) "bought" else "sold"} at the market.")
        if (divergence != Direction.NEUTRAL) out += evidence(x, "DELTA_DIVERGENCE", divergence, 0.4, Family.AGGRESSION, part.last().openTimeEpochMs, now, "The price made a new extreme and the delta did not.", part.last().close, if (divergence == Direction.SHORT) part.takeLast(w).maxOf { it.high } else part.takeLast(w).minOf { it.low })
        return Computed(DeltaReading(part.mapIndexed { i, b -> b.openTimeEpochMs to delta[i] }, cum, share, z, divergence,
            bar?.stackedImbalances?.count { it.side == AggressorSide.BUY } ?: 0, bar?.stackedImbalances?.count { it.side == AggressorSide.SELL } ?: 0, true), out,
            "The exchange states the side of each trade. ${TradeFlow.PREDICTION_TEST}")
    }
}

data class BigTradeView(val atMs: Long, val price: Double, val size: Double, val side: Direction, val times: Double)
data class BigTradeReading(val trades: List<BigTradeView>, val clusters: Int, val bought: Double, val sold: Double, val threshold: Double)

object BigTradeWatch : OmegaEngine<BigTradeReading>(EngineId.BIG_TRADES, 1, setOf(Need.TRADES, Need.SIDES), 0) {
    private const val SHOWN = 50

    override fun compute(x: EngineInput): Computed<BigTradeReading> {
        val r = x.flow!!.bigTrade
        val limit = r.threshold ?: throw NotNow("Too few trades to say which ones are large.", setOf(Need.TRADES))
        fun side(s: AggressorSide) = when (s) { AggressorSide.BUY -> Direction.LONG; AggressorSide.SELL -> Direction.SHORT; else -> Direction.NEUTRAL }
        val known = r.events.filter { it.timestampMs <= x.asOfMs }
        val bought = r.metrics.bigBuyVolume.toDouble(); val sold = r.metrics.bigSellVolume.toDouble()
        val out = ArrayList<Evidence>()
        if (bought + sold > 0) {
            val lean = (bought - sold) / (bought + sold)
            val last = known.last()
            out += evidence(x, "BIG_TRADES", if (lean > 0.2) Direction.LONG else if (lean < -0.2) Direction.SHORT else Direction.NEUTRAL, min(0.6, 0.2 + 0.4 * abs(lean)), Family.AGGRESSION, last.timestampMs, last.timestampMs,
                "${known.size} large trades, ${"%.0f".format(java.util.Locale.ROOT, 100 * bought / (bought + sold))} % of them bought.", last.price.toDouble(), sources = r.provenance.map { it.feedId })
        }
        return Computed(BigTradeReading(known.takeLast(SHOWN).map { BigTradeView(it.timestampMs, it.price.toDouble(), it.quantity.toDouble(), side(it.side), it.thresholdMultiple.toDouble()) }, r.clusters.size, bought, sold, limit.threshold.toDouble()), out,
            "Large means above ${limit.threshold.stripTrailingZeros().toPlainString()}, from ${limit.sampleSize} trades. Who traded is not known. ${TradeFlow.PREDICTION_TEST}")
    }
}

enum class AbsorptionKind(val label: String) { ABSORPTION("Absorption"), EXHAUSTION("Exhaustion"), ICEBERG("Hidden order") }
/** Always a candidate. [side] is the side that would profit from it. */
data class AbsorptionCandidate(val kind: AbsorptionKind, val side: Direction, val fromMs: Long, val knownMs: Long, val price: Double?, val facts: String)
data class AbsorptionReading(val candidates: List<AbsorptionCandidate>)

object AbsorptionEngine : OmegaEngine<AbsorptionReading>(EngineId.ABSORPTION, 1, setOf(Need.TRADES, Need.SIDES), 0) {
    override fun compute(x: EngineInput): Computed<AbsorptionReading> {
        val flow = x.flow!!
        val report = flow.orderFlow
        val out = ArrayList<AbsorptionCandidate>()
        fun price(at: Long) = flow.footprint.bars.firstOrNull { it.startMs == at }?.lastTradePrice?.toDouble()
        // Many market orders of one side that did not move the price: the other side took them.
        report.absorptionEvents.filter { it.status != FlowHypothesisStatus.UNKNOWN && it.barEndMs <= x.asOfMs }.forEach {
            val side = if (it.kind == AggressorSide.SELL) Direction.LONG else if (it.kind == AggressorSide.BUY) Direction.SHORT else return@forEach
            out += AbsorptionCandidate(AbsorptionKind.ABSORPTION, side, it.barStartMs, it.barEndMs, price(it.barStartMs), "More volume than in ${it.activityPercentile.toInt()} % of the bars, and the price hardly moved.")
        }
        report.exhaustionEvents.filter { it.status != FlowHypothesisStatus.UNKNOWN && it.barEndMs <= x.asOfMs }.forEach {
            val side = if (it.kind == "DOWNSIDE_EXHAUSTION") Direction.LONG else Direction.SHORT
            out += AbsorptionCandidate(AbsorptionKind.EXHAUSTION, side, it.barStartMs, it.barEndMs, price(it.barStartMs), it.evidence.firstOrNull().orEmpty())
        }
        out += flow.hidden.filter { it.toMs <= x.asOfMs }.map { AbsorptionCandidate(AbsorptionKind.ICEBERG, if (it.bid) Direction.LONG else Direction.SHORT, it.fromMs, it.toMs, it.price, "${"%.1f".format(java.util.Locale.ROOT, it.times)} times the size that the book showed was traded here, and the price held.") }
        val ordered = out.sortedBy { it.knownMs }
        val evidence = ordered.takeLast(3).map { c -> evidence(x, c.kind.name, c.side, 0.35, Family.AGGRESSION, c.fromMs, c.knownMs, "${c.kind.label}, a candidate: ${c.facts}", c.price, sources = listOf(flow.instrument.symbol)) }
        return Computed(AbsorptionReading(ordered), evidence, "Nobody can see who absorbs, and a hidden order is only one explanation. ${TradeFlow.PREDICTION_TEST}")
    }
}
