package com.fot.core.p23.marketdata.events

import com.fot.core.model.Candle
import kotlinx.serialization.Serializable
import kotlin.math.abs

@Serializable
enum class InstrumentKind(val label: String) { SPOT("Spot"), CFD("Contract for difference"), PERPETUAL("Perpetual future"), FUTURE("Future with an expiry") }

/** One tradable contract at one venue, as its source states it. Unknown values stay null and are never guessed. */
@Serializable
data class ContractSpec(
    val instrumentId: String,
    /** What it is a contract on: `GC`, `XAUUSD`, `BTC`. Two contracts of one root are still two markets. */
    val root: String,
    val venue: String,
    val kind: InstrumentKind,
    val tickSize: Double,
    /** Units of the underlying in one lot: 1 for spot crypto, 100 for a full gold future. */
    val multiplier: Double,
    val quoteCurrency: String,
    val lotStep: Double? = null,
    val minLots: Double? = null,
    val maxLots: Double? = null,
    /** Part of the value that must be deposited, in percent; null when the source does not say it. */
    val initialMarginPct: Double? = null,
    /** ID of the trading hours in `MarketSessions`, or null. */
    val sessionId: String? = null,
    val expiryMs: Long? = null,
    val source: String,
    val readAtMs: Long,
) {
    /** Money for one tick of one lot, in [quoteCurrency]. */
    val tickValue: Double get() = tickSize * multiplier

    fun problems(): List<String> = buildList {
        if (instrumentId.isBlank() || root.isBlank() || venue.isBlank() || source.isBlank()) add("The contract has no name, venue or source.")
        if (!tickSize.isFinite() || tickSize <= 0.0) add("The price step must be positive.")
        if (!multiplier.isFinite() || multiplier <= 0.0) add("The contract size must be positive.")
        if (quoteCurrency.isBlank()) add("The currency is missing.")
        if (listOfNotNull(lotStep, minLots, maxLots).any { !it.isFinite() || it <= 0.0 }) add("Amounts must be positive.")
        if (minLots != null && maxLots != null && minLots > maxLots) add("The smallest amount is above the largest.")
        if (initialMarginPct != null && (!initialMarginPct.isFinite() || initialMarginPct <= 0.0 || initialMarginPct > 100.0)) add("The margin must be above 0 and at most 100 percent.")
        if (kind == InstrumentKind.FUTURE && expiryMs == null) add("A future needs its expiry.")
    }
}

/** Says when trades, volume or depth of one market may be read as those of another. That is only the case for the same market. */
object FlowScope {
    /** Null when [flow] is the market on the chart. Otherwise why its trades are context and never the chart's own order flow. */
    fun problem(chart: ContractSpec, flow: ContractSpec): String? = when {
        chart.instrumentId == flow.instrumentId && chart.venue == flow.venue -> null
        chart.instrumentId == flow.instrumentId -> "The trades are those of ${flow.venue}, and the chart shows ${chart.venue}. Each venue has its own trades."
        else -> "Trades of ${flow.instrumentId} (${flow.venue}) are not trades of ${chart.instrumentId}. They can be context, never its order flow."
    }
}

/** When a continuous series leaves a contract. */
@Serializable
data class RollRule(
    /** At the latest this many days before the expiry. */
    val daysBeforeExpiry: Int = 5,
    /** Earlier, when the next contract traded more on this many finished days in a row; 0 turns it off. */
    val busierDays: Int = 1,
) {
    init { require(daysBeforeExpiry in 0..60 && busierDays in 0..20) { "Roll 0 to 60 days before the expiry, after 0 to 20 busier days." } }
}

class ContractBars(val contract: ContractSpec, val bars: List<Candle>)

/** [gap] is the price of the new contract minus the old one at the last bar that both had before [atMs]; null when they have none in common. */
data class Roll(val atMs: Long, val from: String, val to: String, val gap: Double?, val reason: String)

/** Bars of one contract after the other, with the prices that were really traded. */
class ContinuousSeries internal constructor(
    val bars: List<Candle>,
    /** The contract of each bar. */
    val contracts: List<String>,
    val rolls: List<Roll>,
    /** What was added to each bar in [joined]. */
    private val shift: List<Double>,
) {
    /**
     * Without the jumps at the rolls. Each new contract is moved onto the old one by the gap that was known at the roll,
     * so no earlier bar ever changes. The newest prices are therefore not the traded ones.
     */
    val joined: List<Candle> get() = bars.mapIndexed { i, b -> val s = shift[i]; if (s == 0.0) b else b.copy(open = b.open + s, high = b.high + s, low = b.low + s, close = b.close + s) }

    /** False when a gap was unknown or a moved price is not positive. Then only [bars] can be used. */
    val canJoin: Boolean get() = rolls.all { it.gap != null } && bars.indices.all { bars[it].low + shift[it] > 0.0 }
}

/** Joins futures contracts. A roll is decided after a finished day with the volumes of that day and earlier ones, and counts from the next day on. */
object FuturesRolls {
    private const val DAY_MS = 86_400_000L

    /** [chain] in any order. Bars of all contracts have the same length [barMs]. */
    fun join(chain: List<ContractBars>, barMs: Long, rule: RollRule = RollRule()): ContinuousSeries {
        require(chain.isNotEmpty() && barMs in 60_000L..DAY_MS) { "Contracts and bars of at most a day are needed." }
        val line = chain.sortedBy { requireNotNull(it.contract.expiryMs) { "${it.contract.instrumentId} has no expiry." } }
        require(line.map { it.contract.root }.distinct().size == 1) { "All contracts must be on the same thing." }
        val volumes = line.map { c -> c.bars.groupingBy { Math.floorDiv(it.openTimeEpochMs, DAY_MS) }.fold(0.0) { sum, b -> sum + b.volume } }
        val bars = ArrayList<Candle>(); val names = ArrayList<String>(); val shifts = ArrayList<Double>(); val rolls = ArrayList<Roll>()
        val end = line.maxOf { c -> c.bars.maxOfOrNull { it.openTimeEpochMs } ?: Long.MIN_VALUE }
        var from = Long.MIN_VALUE
        var shift = 0.0
        for (k in line.indices) {
            val now = line[k]
            val next = line.getOrNull(k + 1)
            // A day that is not over yet decides nothing.
            val leave = next?.let { leave(now, volumes[k], volumes[k + 1], from, rule) }?.takeIf { it.first <= end }
            for (b in now.bars) if (b.openTimeEpochMs >= from && (leave == null || b.openTimeEpochMs < leave.first)) { bars += b; names += now.contract.instrumentId; shifts += shift }
            if (next == null || leave == null) break
            val gap = gap(now.bars, next.bars, leave.first, barMs)
            rolls += Roll(leave.first, now.contract.instrumentId, next.contract.instrumentId, gap, leave.second)
            shift -= gap ?: 0.0
            from = leave.first
        }
        return ContinuousSeries(bars, names, rolls, shifts)
    }

    private fun leave(now: ContractBars, mine: Map<Long, Double>, its: Map<Long, Double>, from: Long, rule: RollRule): Pair<Long, String>? {
        val last = Math.floorDiv(now.contract.expiryMs!!, DAY_MS) - rule.daysBeforeExpiry
        val start = if (from == Long.MIN_VALUE) mine.keys.minOrNull() ?: return null else Math.floorDiv(from, DAY_MS)
        // Only days for which there are bars of either contract can decide anything.
        val days = (mine.keys + its.keys).filter { it >= start }.sorted()
        var busier = 0
        for (d in days) {
            if (d >= last) return last.coerceAtLeast(start) * DAY_MS to "${rule.daysBeforeExpiry} days before the expiry"
            val other = its[d] ?: 0.0
            busier = if (rule.busierDays > 0 && other > (mine[d] ?: 0.0)) busier + 1 else 0
            if (rule.busierDays in 1..busier) return (d + 1) * DAY_MS to "The next contract traded more on ${rule.busierDays} finished day(s)"
        }
        return null
    }

    private fun gap(a: List<Candle>, b: List<Candle>, atMs: Long, barMs: Long): Double? {
        val other = b.asSequence().filter { it.openTimeEpochMs + barMs <= atMs }.associateBy { it.openTimeEpochMs }
        val mine = a.lastOrNull { it.openTimeEpochMs + barMs <= atMs && it.openTimeEpochMs in other } ?: return null
        return other.getValue(mine.openTimeEpochMs).close - mine.close
    }
}

/** How well another market can stand for the one on the chart, from bars that both have. */
class BasisRisk(val bars: Int, val correlation: Double?, val averageGapPct: Double?, val worstGapPct: Double?) {
    companion object {
        const val MIN_BARS = 50

        fun of(chart: List<Candle>, other: List<Candle>): BasisRisk {
            val o = other.associateBy { it.openTimeEpochMs }
            val both = chart.mapNotNull { c -> o[c.openTimeEpochMs]?.let { c.close to it.close } }
            if (both.size < MIN_BARS) return BasisRisk(both.size, null, null, null)
            val x = both.zipWithNext { a, b -> b.first / a.first - 1 }
            val y = both.zipWithNext { a, b -> b.second / a.second - 1 }
            val mx = x.average(); val my = y.average()
            val sxy = x.indices.sumOf { (x[it] - mx) * (y[it] - my) }
            val sx = x.sumOf { (it - mx) * (it - mx) }; val sy = y.sumOf { (it - my) * (it - my) }
            val gaps = both.map { (a, b) -> (b / a - 1) * 100 }
            return BasisRisk(both.size, if (sx > 0 && sy > 0) sxy / Math.sqrt(sx * sy) else null, gaps.average(), gaps.maxByOrNull { abs(it) })
        }
    }
}
