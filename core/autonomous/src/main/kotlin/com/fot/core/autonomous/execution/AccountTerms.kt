package com.fot.core.autonomous.execution

import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import kotlinx.serialization.Serializable
import kotlin.math.floor

/**
 * The account and the contract of a run. Without them a run buys any amount with money that never runs out. That is right
 * for comparing rules, and wrong for saying what an account would have earned. With them every amount of money in the
 * result is in [currency].
 */
@Serializable
data class AccountTerms(
    val currency: String,
    /** The currency of the prices. */
    val quoteCurrency: String,
    /** Units of the underlying in one lot: 1 for spot crypto, 100 for a full gold future. */
    val unitsPerLot: Double = 1.0,
    /** Null when any amount can be ordered. */
    val lotStep: Double? = null,
    val minLots: Double? = null,
    val maxLots: Double? = null,
    /** The deposit for a position in percent of its value. 100 is an account without borrowed money. */
    val marginPct: Double = 100.0,
    /** With borrowed money the position is closed when the capital falls below this part of its deposit, in percent. */
    val stopOutPct: Double = 50.0,
    /** False on a spot market, where nobody can sell what they do not have. */
    val canShort: Boolean = true,
    /** Every position is closed with the last bar before the market closes, and that bar fills no new order. */
    val flatBeforeClose: Boolean = false,
) {
    init {
        require(currency.isNotBlank() && quoteCurrency.isNotBlank()) { "The account and the prices need a currency." }
        require(unitsPerLot.isFinite() && unitsPerLot > 0.0) { "The size of a lot must be positive." }
        require(listOfNotNull(lotStep, minLots, maxLots).all { it.isFinite() && it > 0.0 }) { "Lots must be positive." }
        require(minLots == null || maxLots == null || minLots <= maxLots) { "The smallest order is above the largest." }
        require(marginPct.isFinite() && marginPct > 0.0 && marginPct <= 100.0) { "The deposit must be above 0 and at most 100 percent." }
        require(stopOutPct.isFinite() && stopOutPct in 0.0..100.0) { "The stop out must be between 0 and 100 percent." }
    }

    val needsRate: Boolean get() = currency != quoteCurrency

    /** [wanted] units on the step between lots, never more than wanted. */
    fun onStep(wanted: Double): Double = if (lotStep == null) wanted else floor(wanted / unitsPerLot / lotStep + 1e-9) * lotStep * unitsPerLot

    /** What can be ordered when [wanted] units are planned. Zero when that is less than the smallest order. */
    fun order(wanted: Double): Double {
        val units = onStep(if (maxLots == null) wanted else minOf(wanted, maxLots * unitsPerLot))
        return if (units <= 0.0 || minLots != null && units < minLots * unitsPerLot * (1 - 1e-9)) 0.0 else units
    }

    /** The part of a position that an order of [wanted] out of [held] units closes. What stays is never too small to be closed later. */
    fun part(wanted: Double, held: Double): Double {
        if (wanted >= held) return held
        val units = order(wanted)
        return if (minLots != null && held - units < minLots * unitsPerLot * (1 - 1e-9)) 0.0 else units
    }

    /** The price at which the broker closes the position, or null without borrowed money. [free] is the capital with everything that is already paid or earned. */
    fun stopOut(direction: Direction, average: Double, units: Double, rate: Double, free: Double): Double? {
        if (marginPct >= 100.0 || units <= 0.0 || rate <= 0.0) return null
        val deposit = average * units * rate * marginPct / 100.0
        val room = (free - deposit * stopOutPct / 100.0) / (units * rate)
        return if (direction == Direction.LONG) average - room else average + room
    }
}

/** When a market trades. The hours are known before, so a run may act on a close that comes later. */
interface TradingHours {
    val id: String
    fun closed(ms: Long): Boolean
    /** The first time after [ms] at which the open market closes, or null when that is not known. */
    fun nextClose(ms: Long): Long?
}

/** What one unit of the currency of the prices was worth in the currency of the account. A rate counts from the close of its bar on. */
class RateSeries(val id: String, private val knownFromMs: LongArray, private val rates: DoubleArray, private val maxAgeMs: Long = 5 * 86_400_000L) {
    init {
        require(knownFromMs.size == rates.size && knownFromMs.indices.all { it == 0 || knownFromMs[it] > knownFromMs[it - 1] }) { "The rates need times in order." }
        require(rates.all { it.isFinite() && it > 0.0 }) { "A rate must be positive." }
    }

    /** The newest rate that was known at [ms]. Null before the first one and when it is too old. */
    fun at(ms: Long): Double? {
        val found = java.util.Arrays.binarySearch(knownFromMs, ms)
        val i = if (found >= 0) found else -found - 2
        return if (i < 0 || ms - knownFromMs[i] > maxAgeMs) null else rates[i]
    }

    companion object {
        /** From the bars of a market. [inverse] is needed when it states the price of the account currency, as USDJPY does for an account in dollars. */
        fun of(name: String, bars: List<Candle>, barMs: Long, inverse: Boolean): RateSeries = RateSeries(
            "$name${if (inverse) " inverse" else ""}#${DatasetFingerprint.v2(bars, (barMs / 60_000L).toInt(), false).take(16)}",
            LongArray(bars.size) { bars[it].openTimeEpochMs + barMs }, DoubleArray(bars.size) { if (inverse) 1.0 / bars[it].close else bars[it].close })
    }
}

/** What a run must know about the world besides the bars. */
class MarketConditions(val hours: TradingHours? = null, val rate: RateSeries? = null) {
    val id: String get() = "hours=${hours?.id ?: "always"};rate=${rate?.id ?: "none"}"
}

/** What the account did to the orders of a rule. */
@Serializable
data class AccountUse(
    /** Entries that the rule asked for while it had no position. */
    val asked: Int,
    val opened: Int,
    /** Refused, because the risk of the rule buys less than the smallest order. */
    val tooSmall: Int,
    /** Opened with less than planned, because the deposit or the largest order allowed no more. */
    val cut: Int,
    /** Refused, because the market cannot be sold short. */
    val noShort: Int,
    /** Refused, because no exchange rate was known. */
    val noRate: Int,
    /** Refused, because the market was about to close. */
    val atClose: Int,
    /** Positions that the broker closed. */
    val stopOuts: Int,
    /** The value of the largest position in multiples of the capital. */
    val highestLeverage: Double,
)
