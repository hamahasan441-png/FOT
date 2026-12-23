package com.fot.core.indicators

import com.fot.core.model.Candle

/** A local high or low. Nobody knows it before the close of bar [confirmedAt]. */
data class Pivot(val index: Int, val price: Double, val isHigh: Boolean, val confirmedAt: Int)

/** The price of a confirmed swing low (support) or swing high (resistance). */
class PriceLevel internal constructor(val price: Double, val support: Boolean, val formedAt: Int, val knownAt: Int) {
    /** Visits so far. A visit begins with a bar that reaches the level after a bar that did not. */
    var visits: Int = 0
        internal set
}

/** A bar that reached a level known before it and closed on the side it came from. */
class LevelVisit internal constructor(val index: Int, val level: PriceLevel, val visitsBefore: Int)

/**
 * Support and resistance from confirmed swings. A level counts from the bar after its confirmation
 * until a close beyond it or until it is older than a maximum. Bar t uses the bars 0..t only.
 */
object SwingLevels {
    const val SIDE_BARS = 5
    const val MAX_AGE = 500

    /** Swings with [left] bars before that stay strictly inside and [right] bars after that do not go beyond. */
    fun pivots(candles: List<Candle>, left: Int, right: Int): List<Pivot> {
        val out = ArrayList<Pivot>()
        for (i in left until candles.size - right) {
            val bar = candles[i]
            var high = true
            var low = true
            for (j in i - left until i) { if (candles[j].high >= bar.high) high = false; if (candles[j].low <= bar.low) low = false }
            for (j in i + 1..i + right) { if (candles[j].high > bar.high) high = false; if (candles[j].low < bar.low) low = false }
            if (high) out += Pivot(i, bar.high, true, i + right)
            if (low) out += Pivot(i, bar.low, false, i + right)
        }
        return out
    }

    /** The state after the close of one bar. */
    class Bar internal constructor(
        val index: Int,
        /** Nearest level on each side of the close; null when there is none. */
        val support: PriceLevel?, val resistance: PriceLevel?,
        /** A visit that begins with this bar, at the level nearest to the close. */
        val supportVisit: LevelVisit?, val resistanceVisit: LevelVisit?,
    )

    fun walk(candles: List<Candle>, side: Int = SIDE_BARS, maxAge: Int = MAX_AGE, onBar: (Bar) -> Unit) {
        val found = pivots(candles, side, side)
        val active = ArrayList<PriceLevel>()
        var next = 0
        for (t in candles.indices) {
            val bar = candles[t]
            val before = candles.getOrNull(t - 1)
            var supportVisit: LevelVisit? = null
            var resistanceVisit: LevelVisit? = null
            active.removeAll { t - it.formedAt > maxAge }
            for (level in active) {
                val price = level.price
                val holds = if (level.support) bar.close >= price else bar.close <= price
                val starts = if (level.support) bar.low <= price && before!!.low > price else bar.high >= price && before!!.high < price
                if (!starts) continue
                if (holds) {
                    val visit = LevelVisit(t, level, level.visits)
                    if (level.support) { if (supportVisit == null || price > supportVisit.level.price) supportVisit = visit }
                    else if (resistanceVisit == null || price < resistanceVisit.level.price) resistanceVisit = visit
                }
                level.visits++
            }
            active.removeAll { if (it.support) bar.close < it.price else bar.close > it.price }
            while (next < found.size && found[next].confirmedAt <= t) {
                val pivot = found[next++]
                active += PriceLevel(pivot.price, !pivot.isHigh, pivot.index, pivot.confirmedAt)
            }
            onBar(Bar(t, active.filter { it.support }.maxByOrNull { it.price }, active.filterNot { it.support }.minByOrNull { it.price }, supportVisit, resistanceVisit))
        }
    }
}

private val LEVEL_PARAMS = listOf(
    p("side", "Bars on each side of a swing", SwingLevels.SIDE_BARS.toDouble(), 2.0, 50.0),
    p("max_age", "Oldest swing in bars", SwingLevels.MAX_AGE.toDouble(), 20.0, 5000.0),
)

internal object SwingLevelsIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "swing_levels", name = "Support and Resistance", category = IndicatorCategory.TREND,
        description = "The nearest confirmed swing low below the close and swing high above it. A close beyond a level ends it.",
        params = LEVEL_PARAMS,
        outputs = listOf(outSpec("support", "Support"), outSpec("resistance", "Resistance")),
        pane = IndicatorPane.OVERLAY, warmUpBars = 2 * SwingLevels.SIDE_BARS,
        missingDataBehavior = "Null while no confirmed level is on that side of the close. A swing appears only after its confirmation.",
    )
    override fun warmUpFor(params: Map<String, Double>) = 2 * params.getValue("side").toInt()
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val support = Num.arr(input.candles.size)
        val resistance = Num.arr(input.candles.size)
        SwingLevels.walk(input.candles, params.getValue("side").toInt(), params.getValue("max_age").toInt()) { bar ->
            bar.support?.let { support[bar.index] = it.price }
            bar.resistance?.let { resistance[bar.index] = it.price }
        }
        return rawResult(metadata, params, input.candles.size, listOf("support" to support, "resistance" to resistance))
    }
}

internal object LevelVisitIndicator : ParamIndicator() {
    override val metadata = IndicatorMetadata(
        id = "level_visit", name = "Level Visits", category = IndicatorCategory.TREND,
        description = "1 on a bar that begins a visit to a known support or resistance and closes on the side it came from, otherwise 0.",
        params = LEVEL_PARAMS,
        outputs = listOf(outSpec("support", "Visit to support", IndicatorPane.SEPARATE_PANE), outSpec("resistance", "Visit to resistance", IndicatorPane.SEPARATE_PANE)),
        pane = IndicatorPane.SEPARATE_PANE, warmUpBars = 2 * SwingLevels.SIDE_BARS,
        missingDataBehavior = "Null during the first bars, before any swing can be confirmed.",
    )
    override fun warmUpFor(params: Map<String, Double>) = 2 * params.getValue("side").toInt()
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val params = metadata.sanitizedParams(input.params)
        val side = params.getValue("side").toInt()
        val support = Num.arr(input.candles.size)
        val resistance = Num.arr(input.candles.size)
        SwingLevels.walk(input.candles, side, params.getValue("max_age").toInt()) { bar ->
            if (bar.index >= 2 * side) {
                support[bar.index] = if (bar.supportVisit != null) 1.0 else 0.0
                resistance[bar.index] = if (bar.resistanceVisit != null) 1.0 else 0.0
            }
        }
        return rawResult(metadata, params, input.candles.size, listOf("support" to support, "resistance" to resistance))
    }
}
