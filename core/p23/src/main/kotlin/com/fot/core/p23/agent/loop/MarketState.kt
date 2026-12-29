package com.fot.core.p23.agent.loop

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.observer.StructureAnalyzer
import com.fot.core.autonomous.observer.SwingPoint
import com.fot.core.autonomous.regime.AdxEmaRegimeModel
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.indicators.VolumeProfileCalculator
import com.fot.core.model.Candle
import com.fot.core.p23.agent.hasTradedVolume
import com.fot.core.p23.marketdata.MarketSessions
import com.fot.core.p23.quant.PriceRange
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.SessionCalendar
import com.fot.core.strategy.smc.ConfirmationStatus
import com.fot.core.strategy.smc.SmcDetector
import com.fot.core.strategy.smc.SmcKind
import java.util.Locale
import kotlin.math.exp

/**
 * What the closed bars of a chart say, one line for each subject, so that a model need not spend calls on it. The
 * engines are those of the tools. What this source cannot show is named as unknown, so that nobody fills the gap.
 */
internal object MarketState {
    private const val BARS = 2_000
    private const val PROFILE_BARS = 120
    private const val DELTA_BARS = 24
    private const val RANGE_BARS = 24
    private const val DAY_MS = 86_400_000L

    fun of(series: MarketSeries, closed: List<Candle>): List<WorldFact> {
        val bars = closed.takeLast(BARS)
        if (bars.isEmpty()) return emptyList()
        val step = series.timeframe.minutes * 60_000L
        val end = bars.last().openTimeEpochMs + step
        val last = bars.last().close
        val source = "calculated from ${bars.size} closed bars"
        fun at(index: Int) = FotAgentTools.date(bars[index].openTimeEpochMs + step)
        fun number(id: String) = IndicatorRegistry.compute(id, IndicatorInput(bars))?.outputs?.firstOrNull()?.values?.lastOrNull()
        return buildList {
            if (step < DAY_MS) {
                val open = SessionCalendar.defaultsFor(QuantMarketType.FOREX).filter { SessionCalendar.windowAt(it, end) != null }.map { it.name.substringBefore(" (") }
                add(WorldFact("Session", if (MarketSessions.isFxWeekendClosure(end)) "weekend, the currency markets are closed" else open.joinToString(" and ").ifEmpty { "none of London, New York, Tokyo and Sydney" }, "office hours of the cities", "Holidays are not known.", end))
            }
            val s = StructureAnalyzer.analyze(bars)
            add(WorldFact("Structure", "${s.bias}" + (s.events.lastOrNull()?.let { ", last event ${it.type} ${it.direction.name} at ${it.level} on ${at(it.index)}" } ?: ", no break"), "$source, swings of the last 120", "A reading of the past, no forecast.", end))
            val atr = number("atr")
            val rank = number("volatility_percentile")
            add(WorldFact("Trend and volatility", AdxEmaRegimeModel.classify(bars, bars.lastIndex).name + (if (atr == null) "" else ", a usual bar moves ${percent(100 * atr / last)} of the price") + (if (rank == null) "" else ", ${if (rank < 50) "calmer than ${percent(100 - rank)}" else "wilder than ${percent(rank)}"} of the last 100 bars"), "$source, ADX, EMA and ATR", "", end))
            val swings = StructureAnalyzer.detectSwings(bars)
            fun swing(p: SwingPoint?) = p?.let { "${it.price} (seen ${at(it.confirmedAtIndex)})" } ?: "none"
            val sweep = SmcDetector.detect(bars.takeLast(PROFILE_BARS), setOf(SmcKind.LIQUIDITY_SWEEP)).lastOrNull { it.status == ConfirmationStatus.CONFIRMED }
            add(WorldFact("Levels", "swing high above ${swing(swings.filter { it.isHigh && it.price > last }.minByOrNull { it.price })}, swing low below ${swing(swings.filter { !it.isHigh && it.price < last }.maxByOrNull { it.price })}, " +
                (sweep?.let { "last sweep ${it.direction.name} at ${it.zone.low} on ${at(bars.size - minOf(bars.size, PROFILE_BARS) + it.toIndex)}" } ?: "no sweep in the last $PROFILE_BARS bars"), source, "Resting orders are not visible in bars.", end))
            val held = bars.takeLast(PROFILE_BARS)
            if (series.hasTradedVolume) {
                val p = VolumeProfileCalculator.compute(held)
                val volume = held.sumOf { it.volume }
                // The exact average when the source says what was paid, else one from the middle of every bar.
                val paid = held.sumOf { it.tradedValue ?: ((it.high + it.low + it.close) / 3 * it.volume) }
                if (p.pointOfControl != null && volume > 0) add(WorldFact("Volume by price", "most at ${price(p.pointOfControl!!)} (POC), ${"%.0f".format(Locale.ROOT, p.valueAreaPercent)} % between ${price(p.valueAreaLow!!)} and ${price(p.valueAreaHigh!!)}, average price ${price(paid / volume)} (VWAP)", "calculated from ${held.size} closed bars", "Spread evenly over every bar, not read from trades.", end))
            }
            val taken = bars.takeLast(DELTA_BARS)
            if (series.hasTradedVolume && taken.all { it.boughtVolume != null } && taken.last().volume > 0) {
                fun bought(x: List<Candle>) = 100 * x.sumOf { it.boughtVolume!! } / x.sumOf { it.volume }
                add(WorldFact("Buyers", "took ${percent(bought(taken))} of the volume in the last ${taken.size} bars, sellers ${percent(100 - bought(taken))}; in the last bar buyers took ${percent(bought(taken.takeLast(1)))}", "taker volume of the exchange", "One exchange only.", end))
            } else add(WorldFact("Buyers and sellers", "unknown", "FOT", "This source does not say who took the price, so there is no delta."))
            bars.last().futures?.let { now ->
                val exchange = "what the exchange of this perpetual published"
                now.fundingRate?.let { rate ->
                    // What the bars do not say is not counted as nothing.
                    val paid = held.map { b -> b.futures?.let { f -> f.fundingInside?.let { a -> f.fundingAtClose?.plus(a) } } }
                    add(WorldFact("Funding", "${if (rate < 0) "a short pays a long" else "a long pays a short"} ${"%.4f %%".format(Locale.ROOT, 100 * kotlin.math.abs(rate))} of the position for 8 hours" +
                        (if (paid.any { it == null }) "" else ", in the last ${paid.size} bars a long paid ${percent(100 * paid.sumOf { it!! })}"), exchange, "Rates that were paid. The next one is not known.", end))
                }
                now.openInterest?.let { open ->
                    val before = taken.first().futures?.openInterest
                    add(WorldFact("Open contracts", "${"%.6g".format(Locale.ROOT, open)}" + (if (before == null) "" else ", changed by ${percent(100 * (open / before - 1))} in the last ${taken.size} bars while the price changed by ${percent(100 * (last / taken.first().close - 1))}"),
                        exchange, "One exchange only, and from five minutes before the close.", end))
                }
                if (now.longShort != null || now.topLongShort != null) add(WorldFact("Long against short", listOfNotNull(now.longShort?.let { "%.2f long accounts for every short one".format(Locale.ROOT, it) },
                    now.topLongShort?.let { "large traders hold %.2f long for every short".format(Locale.ROOT, it) }).joinToString(", "), exchange, "Every contract has a long and a short side. This counts accounts, or large traders only.", end))
            }
            PriceRange.of(closed.map { it.close }, RANGE_BARS)?.let { r ->
                add(WorldFact("Uncertainty", "after $RANGE_BARS bars the close was mostly within ${percent(100 * (exp(r.width) - 1))} of its start; asked for 80 %, that held ${r.held} of ${r.checked} times", "calculated from ${closed.size} closed bars", "Nothing about the direction." + if (r.fits) "" else " It held too rarely: the market moves more than before.", end))
            }
            val holes = bars.zipWithNext().count { (a, b) -> b.openTimeEpochMs - a.openTimeEpochMs > step && !MarketSessions.isFxWeekendClosure(a.openTimeEpochMs + step) }
            add(WorldFact("Data", if (holes == 0) "no missing bars" else "bars are missing at $holes places besides weekends", source, series.dataWarnings.take(2).joinToString(" "), end))
        }
    }

    private fun percent(x: Double) = "%.2f %%".format(Locale.ROOT, x)
    private fun price(x: Double) = "%.6g".format(Locale.ROOT, x)
}
