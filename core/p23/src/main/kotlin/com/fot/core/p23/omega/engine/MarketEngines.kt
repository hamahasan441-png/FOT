package com.fot.core.p23.omega.engine

import com.fot.core.autonomous.observer.TimeframeAggregator
import com.fot.core.common.format.PriceFormatter
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.indicators.SwingLevels
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.p23.quant.level.LevelStudy
import com.fot.core.autonomous.regime.AdxEmaRegimeModel
import com.fot.core.autonomous.regime.RegimeLabel
import com.fot.core.strategy.smc.SmcDetector
import com.fot.core.strategy.smc.SmcKind
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

internal fun priceText(x: Double) = PriceFormatter.text(x)
internal fun sideWord(d: Direction) = when (d) { Direction.LONG -> "up"; Direction.SHORT -> "down"; else -> "no side" }
internal fun atr(bars: List<Candle>, period: Int = 14): List<Double?> = IndicatorRegistry.compute("atr", IndicatorInput(bars, mapOf("period" to period.toDouble())))!!.output("atr")!!
internal fun logReturns(bars: List<Candle>) = DoubleArray(max(0, bars.size - 1)) { ln(bars[it + 1].close / bars[it].close) }

/** A break of a swing that was confirmed before the bar closed beyond it. */
data class StructureBreak(val kind: SmcKind, val side: Direction, val atMs: Long, val knownMs: Long, val price: Double, val invalidation: Double?)

data class SwingView(val side: Direction, val lastHigh: Double?, val lastLow: Double?, val breaks: List<StructureBreak>)

/** [internal] looks at small swings, [external] at large ones. */
data class StructureReading(val internal: SwingView, val external: SwingView)

object StructureEngine : OmegaEngine<StructureReading>(EngineId.STRUCTURE, 1, setOf(Need.BARS), 60) {
    const val INTERNAL = 2
    const val EXTERNAL = 7
    private const val SHOWN = 6

    private fun view(x: EngineInput, side: Int): SwingView {
        val bars = x.bars
        val swings = SmcDetector.findSwings(bars, side)
        // A break and a shift at the same bar are one event; the shift says more.
        val events = SmcDetector.detectStructure(bars, side).filter { it.kind == SmcKind.BOS || it.kind == SmcKind.CHOCH || it.kind == SmcKind.MSS }
            .groupBy { it.fromIndex to it.toIndex }.values.map { same -> (same.firstOrNull { it.kind == SmcKind.CHOCH } ?: same.maxBy { it.kind.ordinal }) to same.any { it.kind == SmcKind.MSS } }.sortedBy { it.first.toIndex }
        val breaks = events.takeLast(SHOWN).map { (e, strong) ->
            StructureBreak(if (strong && e.kind == SmcKind.CHOCH) SmcKind.MSS else e.kind, e.direction, bars[e.fromIndex].openTimeEpochMs, x.closeMs(e.toIndex), e.priceLevels.first(), e.invalidationPrice)
        }
        return SwingView(breaks.lastOrNull()?.side ?: Direction.NEUTRAL, swings.lastOrNull { it.isHigh }?.price, swings.lastOrNull { !it.isHigh }?.price, breaks)
    }

    override fun compute(x: EngineInput): Computed<StructureReading> {
        val small = view(x, INTERNAL)
        val large = view(x, EXTERNAL)
        val out = ArrayList<Evidence>()
        fun add(name: String, v: SwingView, base: Double) = v.breaks.lastOrNull()?.let { b ->
            val word = when (b.kind) { SmcKind.CHOCH -> "changed direction"; SmcKind.MSS -> "changed direction with a large bar"; else -> "went on" }
            // The longer ago a break is, the less it says about now.
            val age = (x.asOfMs - b.knownMs).toDouble() / x.barMs
            out += evidence(x, "STRUCTURE_$name", b.side, base * max(0.3, 1 - age / 150), Family.TREND, b.atMs, b.knownMs,
                "The ${if (name == "EXTERNAL") "large" else "small"} swings $word ${sideWord(b.side)} at ${priceText(b.price)}.", b.price, b.invalidation)
        }
        add("EXTERNAL", large, 0.8)
        add("INTERNAL", small, 0.5)
        return Computed(StructureReading(small, large), out, "A swing is known only after $INTERNAL or $EXTERNAL later bars. In the owner's tests a break did not predict the next move by itself.")
    }
}

data class RegimeReading(
    val label: RegimeLabel,
    /** The volatility of now against the usual one; 1 is usual. */
    val volatility: Double,
    /** When the volatility last changed its level, or null. */
    val changedAtMs: Long?,
    val changedUp: Boolean?,
    /** The chance of the wild hidden state, only when the hidden states passed their check. */
    val wildChance: Double?,
    val hiddenCheck: HiddenStateCheck?,
)

object RegimeEngine : OmegaEngine<RegimeReading>(EngineId.REGIME, 1, setOf(Need.BARS), 120) {
    /**
     * With these numbers a market of one volatility gives a false change in about 2 % of 900 bars, and a volatility
     * that doubles is found after about 24 bars (made returns, normal distribution).
     */
    private const val DRIFT = 0.4
    private const val ALARM = 12.0
    private const val LEARN = 60

    /** Changes of the size of the moves, found as they come (CUSUM on both sides). Index of the bar and direction. */
    internal fun changes(r: DoubleArray): List<Pair<Int, Boolean>> {
        val out = ArrayList<Pair<Int, Boolean>>()
        var usual = 0.0; var spread = 1.0; var seen = 0
        var up = 0.0; var down = 0.0
        for (i in r.indices) {
            val v = sqrt(abs(r[i]))
            if (seen >= LEARN) {
                val z = ((v - usual) / max(spread, 1e-9)).coerceIn(-3.0, 3.0)
                up = max(0.0, up + z - DRIFT); down = max(0.0, down - z - DRIFT)
                if (up > ALARM || down > ALARM) { out += i + 1 to (up > down); seen = 0; up = 0.0; down = 0.0 }
            }
            seen++
            if (seen == 1) { usual = v; spread = 0.0 }
            else { val a = 1.0 / min(seen, 200); val d = v - usual; usual += a * d; spread = sqrt((1 - a) * (spread * spread + a * d * d)) }
        }
        return out
    }

    override fun compute(x: EngineInput): Computed<RegimeReading> {
        val bars = x.bars
        val label = AdxEmaRegimeModel.classify(bars, bars.lastIndex)
        val r = logReturns(bars)
        fun size(n: Int) = sqrt(r.takeLast(n).sumOf { it * it } / min(n, r.size))
        val ratio = size(20) / size(500).coerceAtLeast(1e-12)
        val change = changes(r).lastOrNull()
        val hidden = HiddenStateCheck.of(r.takeLast(2_000).toDoubleArray())
        val side = when (label) { RegimeLabel.TRENDING_UP -> Direction.LONG; RegimeLabel.TRENDING_DOWN -> Direction.SHORT; else -> Direction.NEUTRAL }
        val now = x.closeMs(bars.lastIndex)
        val out = listOf(evidence(x, "REGIME", side, if (side == Direction.NEUTRAL) 0.3 else 0.5, Family.TREND, bars.last().openTimeEpochMs, now,
            when (label) { RegimeLabel.TRENDING_UP -> "The average prices rise."; RegimeLabel.TRENDING_DOWN -> "The average prices fall."; RegimeLabel.UNKNOWN -> "The regime is not known."; else -> "There is no clear trend." }))
        return Computed(RegimeReading(label, ratio, change?.let { x.closeMs(it.first) }, change?.second, hidden?.takeIf { it.second.helps }?.third, hidden?.second), out,
            when { hidden == null -> "Too few bars to test hidden states."; hidden.second.helps -> "Hidden states described later bars better than a fading volatility."
                else -> "Hidden states did not describe later bars better than a fading volatility, so they are not used." })
    }
}

data class LevelZone(
    val support: Boolean, val low: Double, val high: Double,
    /** Separate visits of all swings in the zone. */
    val touches: Int,
    val swings: Int, val sinceMs: Long, val knownMs: Long,
) { val price: Double get() = (low + high) / 2 }

data class LevelReading(
    /** Nearest first. */
    val supports: List<LevelZone>, val resistances: List<LevelZone>,
    val atr: Double,
    /** Earlier visits in this market with a clear end, how many turned, and how many would turn by luck. */
    val visits: Int, val turned: Double?, val byLuck: Double?, val tValue: Double?,
    /** The chance that the running visit turns. Null when there is none or when visits here turn as often as by luck. */
    val turnChance: Double?,
)

object LevelEngine : OmegaEngine<LevelReading>(EngineId.LEVELS, 1, setOf(Need.BARS), 60) {
    private const val MIN_VISITS = 60

    /** Levels that no close has broken. Close ones become one zone. */
    internal fun zones(x: EngineInput, unit: Double): List<LevelZone> {
        val bars = x.bars
        class Level(val price: Double, val support: Boolean, val formed: Int, val known: Int) { var touches = 0 }
        val active = SwingLevels.pivots(bars, SwingLevels.SIDE_BARS, SwingLevels.SIDE_BARS).filter { bars.lastIndex - it.index <= SwingLevels.MAX_AGE }.mapNotNull { p ->
            val level = Level(p.price, !p.isHigh, p.index, p.confirmedAt)
            var inside = true
            for (t in p.index + 1..bars.lastIndex) {
                val b = bars[t]
                if (if (level.support) b.close < p.price else b.close > p.price) return@mapNotNull null
                val at = if (level.support) b.low <= p.price + 0.1 * unit else b.high >= p.price - 0.1 * unit
                if (at && !inside) level.touches++
                inside = at
            }
            level
        }
        return listOf(true, false).flatMap { support ->
            val out = ArrayList<MutableList<Level>>()
            for (l in active.filter { it.support == support }.sortedBy { it.price }) if (out.isNotEmpty() && l.price - out.last().first().price <= 0.6 * unit) out.last() += l else out += mutableListOf(l)
            out.map { g -> LevelZone(support, g.minOf { it.price }, g.maxOf { it.price }, g.sumOf { it.touches } + g.size - 1, g.size, bars[g.minOf { it.formed }].openTimeEpochMs, x.closeMs(g.minOf { it.known })) }
        }
    }

    override fun compute(x: EngineInput): Computed<LevelReading> {
        val bars = x.bars
        val unit = atr(bars).last()?.takeIf { it > 0 } ?: throw NotNow("The price does not move.")
        val close = bars.last().close
        val zones = zones(x, unit)
        val supports = zones.filter { it.support }.sortedByDescending { it.high }
        val resistances = zones.filterNot { it.support }.sortedBy { it.low }
        val found = LevelStudy.visits(x.series, emptyList())
        val tests = found.tests
        val turned = tests.takeIf { it.isNotEmpty() }?.count { it.reversed }?.div(tests.size.toDouble())
        val luck = tests.takeIf { it.isNotEmpty() }?.map { it.chance }?.average()
        val excess = tests.map { it.excess }
        val mean = if (excess.isEmpty()) 0.0 else excess.average()
        val sd = if (excess.size < 2) 0.0 else sqrt(excess.sumOf { (it - mean) * (it - mean) } / (excess.size - 1))
        val t = if (tests.size >= MIN_VISITS && sd > 0) mean / (sd / sqrt(excess.size.toDouble())) else null
        val special = t != null && abs(t) > 1.96
        val open = found.open
        // Half of the difference only: the same numbers that found it would call it too large.
        val chance = if (open != null && special) (open.chance + mean / 2).coerceIn(0.02, 0.98) else null
        val out = ArrayList<Evidence>()
        fun near(z: LevelZone?, side: Direction) {
            if (z == null) return
            val away = if (z.support) (close - z.high) / unit else (z.low - close) / unit
            if (away > 1.0) return
            out += evidence(x, if (z.support) "AT_SUPPORT" else "AT_RESISTANCE", side, (0.35 + 0.08 * min(z.touches, 4)) * (1 - 0.5 * away.coerceIn(0.0, 1.0)), Family.LEVEL, bars.last().openTimeEpochMs, x.closeMs(bars.lastIndex),
                "The price is at a ${if (z.support) "support" else "resistance"} near ${priceText(z.price)} that held ${z.touches} time(s).", z.price, if (z.support) z.low - 0.25 * unit else z.high + 0.25 * unit)
        }
        near(supports.firstOrNull(), Direction.LONG)
        near(resistances.firstOrNull(), Direction.SHORT)
        return Computed(LevelReading(supports, resistances, unit, tests.size, turned, luck, t, chance), out,
            when { t == null -> "Too few visits to levels here to say how often they hold."; special -> "Levels here ${if (mean > 0) "held more" else "broke more"} often than by luck in ${tests.size} visits."
                else -> "In ${tests.size} visits levels here held about as often as by luck." })
    }
}

data class TimeframeView(val timeframe: Timeframe, val side: Direction, val bars: Int, val lastClosedMs: Long)
/** [aligned] is from -1, all down, to 1, all up. */
data class TimeframeReading(val views: List<TimeframeView>, val aligned: Double, val tooShort: List<Timeframe>)

object TimeframeEngine : OmegaEngine<TimeframeReading>(EngineId.TIMEFRAMES, 1, setOf(Need.BARS), 60) {
    private const val MIN_BARS = 55

    private fun side(bars: List<Candle>): Direction {
        val input = IndicatorInput(bars, mapOf("period" to 20.0))
        val fast = IndicatorRegistry.compute("ema", input)?.output("ema")?.last() ?: return Direction.NEUTRAL
        val slow = IndicatorRegistry.compute("ema", IndicatorInput(bars, mapOf("period" to 50.0)))?.output("ema")?.last() ?: return Direction.NEUTRAL
        val close = bars.last().close
        return if (fast > slow && close > slow) Direction.LONG else if (fast < slow && close < slow) Direction.SHORT else Direction.NEUTRAL
    }

    override fun compute(x: EngineInput): Computed<TimeframeReading> {
        val own = x.series.timeframe
        val views = ArrayList<TimeframeView>()
        val short = ArrayList<Timeframe>()
        for (tf in Timeframe.entries.filter { it.minutes >= own.minutes }) {
            // Only bars of the longer timeframe that are over. The running one is left out.
            val bars = if (tf == own) x.bars else TimeframeAggregator.aggregate(x.bars, own, tf)
            if (bars.size < MIN_BARS) { short += tf; continue }
            views += TimeframeView(tf, side(bars), bars.size, bars.last().openTimeEpochMs + tf.minutes * 60_000L)
        }
        if (views.size < 2) throw NotNow("The history is too short for a longer timeframe.")
        val aligned = views.sumOf { when (it.side) { Direction.LONG -> 1.0; Direction.SHORT -> -1.0; else -> 0.0 } } / views.size
        val side = if (aligned >= 0.6) Direction.LONG else if (aligned <= -0.6) Direction.SHORT else Direction.NEUTRAL
        val at = views.maxOf { it.lastClosedMs }
        return Computed(TimeframeReading(views, aligned, short), listOf(evidence(x, "TIMEFRAMES", side, if (side == Direction.NEUTRAL) 0.2 else 0.7 * abs(aligned), Family.TREND, at - x.barMs, at,
            if (side == Direction.NEUTRAL) "The timeframes do not agree." else "${views.count { it.side == side }} of ${views.size} timeframes point ${sideWord(side)}.")),
            if (short.isEmpty()) "Every timeframe has enough bars." else "Too few bars for ${short.joinToString { it.label }}.")
    }
}
