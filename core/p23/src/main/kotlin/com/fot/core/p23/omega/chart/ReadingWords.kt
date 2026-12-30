package com.fot.core.p23.omega.chart

import com.fot.core.charts.template.ReadingMode
import com.fot.core.model.Direction
import com.fot.core.p23.omega.engine.AuctionEngine
import com.fot.core.p23.omega.engine.DeltaEngine
import com.fot.core.p23.omega.engine.DiscoveryEngine
import com.fot.core.p23.omega.engine.DiscoveryReading
import com.fot.core.p23.omega.engine.EvolutionReading
import com.fot.core.p23.omega.engine.FormulaEngine
import com.fot.core.p23.omega.engine.FormulaReading
import com.fot.core.p23.omega.engine.LearningEngine
import com.fot.core.p23.omega.engine.LearningReading
import com.fot.core.p23.omega.engine.EngineRegistry
import com.fot.core.p23.omega.engine.EngineResult
import com.fot.core.p23.omega.engine.ExpectedSize
import com.fot.core.p23.omega.engine.LevelEngine
import com.fot.core.p23.omega.engine.RegimeEngine
import com.fot.core.p23.omega.engine.ScenarioEngine
import com.fot.core.p23.omega.engine.SentimentEngine
import com.fot.core.p23.omega.engine.ShiftEngine
import com.fot.core.p23.omega.engine.StructureEngine
import com.fot.core.p23.omega.engine.TimeframeEngine
import com.fot.core.p23.omega.engine.BigTradeWatch
import com.fot.core.p23.omega.engine.AbsorptionEngine
import com.fot.core.p23.omega.engine.LiquidityEngine
import com.fot.core.p23.omega.engine.ProbabilityReading
import com.fot.core.p23.omega.engine.ProfileEngine
import com.fot.core.p23.omega.engine.Readings
import com.fot.core.p23.omega.engine.SweepEngine
import com.fot.core.p23.omega.engine.TrapEngine
import com.fot.core.p23.omega.engine.EngineId
import com.fot.core.p23.omega.engine.ValueView
import com.fot.core.p23.omega.engine.TradeIdea
import com.fot.core.p23.omega.engine.Verdict
import com.fot.core.p23.omega.risk.MoveReach
import com.fot.core.p23.omega.risk.RiskPlan
import com.fot.core.p23.quant.VolatilityModel
import java.util.Locale

/** The reading in short words. Every number in them comes from an engine. */
object ReadingWords {
    fun way(d: Direction) = when (d) { Direction.LONG -> "up"; Direction.SHORT -> "down"; else -> "sideways" }
    private fun pct(v: Double, digits: Int = 0) = String.format(Locale.ROOT, "%+.${digits}f %%", v * 100)
    private fun share(v: Double) = String.format(Locale.ROOT, "%.0f %%", v * 100)

    /** What the running bar would change, or null when it changes nothing. */
    fun change(r: ChartReading): String? = r.tentative?.verdict?.takeIf { it != r.world.verdict }?.let { if (it == Verdict.BUY || it == Verdict.SELL) "${it.label}?" else null }

    /** One line under the answer: the most telling fact of the mode. */
    fun line(mode: ReadingMode, r: ChartReading): String? = when (mode) {
        ReadingMode.OFF, ReadingMode.SMART -> null
        ReadingMode.PRO -> listOfNotNull(r.readings.of(ProfileEngine)?.volumeProxy, r.readings.of(AuctionEngine)?.state?.label, r.readings.of(DeltaEngine)?.let { "delta ${pct(it.share)}" }).joinToString(", ").ifEmpty { null }
        ReadingMode.X -> listOfNotNull(r.readings.of(RegimeEngine)?.label?.name?.lowercase()?.replace('_', ' '), r.readings.of(TimeframeEngine)?.let { t ->
            val up = t.views.count { it.side == Direction.LONG }; val down = t.views.count { it.side == Direction.SHORT }
            if (t.views.isEmpty()) null else if (up >= down) "$up of ${t.views.size} up" else "$down of ${t.views.size} down"
        }).joinToString(", ").ifEmpty { null }
    }

    /** What it costs to go in and out, against the way to the stop. [roundTripPct] is in percent of the price. */
    fun costs(idea: TradeIdea, roundTripPct: Double): String? {
        val risk = 100 * kotlin.math.abs(idea.entry - idea.stop) / idea.entry
        if (!(risk > 0) || !(roundTripPct > 0)) return null
        return String.format(Locale.ROOT, "%.2f %% of the price, %.2f times the risk", roundTripPct, roundTripPct / risk)
    }

    /** Why the order form would stop [idea], or null when its costs are within [limitPct] of the risk, the limit of the owner. */
    fun expensive(idea: TradeIdea, roundTripPct: Double, limitPct: Double): String? {
        val share = roundTripPct * idea.entry / kotlin.math.abs(idea.entry - idea.stop)
        if (!share.isFinite() || share <= limitPct) return null
        return String.format(Locale.ROOT, "Too expensive: the costs take %.0f %% of the risk and you allow %.0f %%. An order with this stop would be stopped.", share, limitPct)
    }

    /** How far this market moves without any opinion, and what that means for the stop of the plan. [price] writes a price. */
    fun risk(plan: RiskPlan, price: (Double) -> String): List<Pair<String, String>> {
        fun often(share: Double) = String.format(Locale.ROOT, "%.0f of 100 times", 100 * share)
        val bars = MoveReach.AHEAD
        return listOfNotNull(
            "Usual move in $bars bars" to "${price(plan.reach.usual)}, ${String.format(Locale.ROOT, "%.2f %%", 100 * plan.reach.usual / plan.idea.entry)} of the price",
            "Reached by ordinary movement" to "The stop ${often(plan.touched)} in $bars bars, whatever the signal says",
            "Even stop" to "${price(plan.evenStop)}, reached ${often(plan.touchedEven)}",
            plan.rewardOfEven?.let { "Target against the even stop" to String.format(Locale.ROOT, "%.2f times the risk", it) },
            plan.costOfEvenRisk?.let { "Costs with the even stop" to String.format(Locale.ROOT, "%.2f times the risk", it) },
        )
    }

    /** What the even stop is, and where its numbers come from. */
    fun riskSource(reach: MoveReach): String = "Ordinary movement reaches the even stop about as often in calm as in wild times. It says nothing about the side and makes no signal better. " +
        if (reach.measured) "Counted on pairs of Binance spot with 1H and 4H bars." else "It was counted on pairs of Binance spot with 1H and 4H bars, so for this chart it is a guess."

    /** One fact of the reading: its name, its value and the engine that it comes from. */
    data class Fact(val engine: EngineId, val name: String, val value: String)

    /** The facts of a mode, or the reason why there are none. [price] writes a price, [time] a time in UTC. */
    fun facts(mode: ReadingMode, r: ChartReading, price: (Double) -> String, time: (Long) -> String): List<Fact> = when (mode) {
        ReadingMode.OFF, ReadingMode.SMART -> emptyList()
        ReadingMode.PRO -> pro(r, price, time)
        ReadingMode.X -> x(r, price, time)
    }

    private fun MutableList<Fact>.missing(r: ChartReading, id: EngineId) {
        val why = when (val got = r.readings.results[id]) {
            is EngineResult.Unavailable -> got.reason
            is EngineResult.WarmingUp -> "It needs ${got.need} bars and has ${got.have}."
            is EngineResult.Failed -> "It failed: ${got.error}"
            null -> "It did not run."
            is EngineResult.Ready<*> -> return
        }
        add(Fact(id, id.label, why))
    }

    private fun pro(r: ChartReading, price: (Double) -> String, time: (Long) -> String): List<Fact> = buildList {
        r.readings.of(ProfileEngine)?.let { p ->
            p.volumeProxy?.let { add(Fact(EngineId.PROFILE, "Volume source", "$it. Executed volume is unavailable.")) }
            fun day(name: String, v: ValueView) = add(Fact(EngineId.PROFILE, name, "POC ${price(v.poc)}, value ${price(v.low)} to ${price(v.high)}"))
            p.developing?.let { day("Today so far", it) }
            p.previous?.let { day("Last day", it) }
        } ?: missing(r, EngineId.PROFILE)
        r.readings.of(AuctionEngine)?.let { add(Fact(EngineId.AUCTION, "Auction", it.state.label)) } ?: missing(r, EngineId.AUCTION)
        r.readings.of(DeltaEngine)?.let { d -> add(Fact(EngineId.DELTA, "Delta, 20 bars", pct(d.share) + if (d.divergence != Direction.NEUTRAL) ", against a new extreme" else "")) } ?: missing(r, EngineId.DELTA)
        r.readings.of(BigTradeWatch)?.let { b -> add(Fact(EngineId.BIG_TRADES, "Big trades", if (b.bought + b.sold > 0) "${b.trades.size}, ${share(b.bought / (b.bought + b.sold))} of them bought" else "None yet")) } ?: missing(r, EngineId.BIG_TRADES)
        r.readings.of(AbsorptionEngine)?.let { a -> add(Fact(EngineId.ABSORPTION, "Absorption", a.candidates.lastOrNull()?.let { "${it.kind.label} candidate at ${it.price?.let(price) ?: "no price"}, ${time(it.knownMs)}" } ?: "No candidate")) } ?: missing(r, EngineId.ABSORPTION)
        r.readings.of(SweepEngine)?.let { s -> add(Fact(EngineId.SWEEPS, "Last sweep", s.events.maxByOrNull { it.knownMs }?.let { "${it.kind.label} at ${price(it.level)}, ${time(it.knownMs)}" } ?: "None")) } ?: missing(r, EngineId.SWEEPS)
        if (r.replayOrDemo) r.readings.of(SweepEngine)?.reviews?.takeLast(3)?.forEach { review ->
            val stage = review.stage.label
            val whenKnown = time(review.decidedMs ?: review.watchedMs)
            add(Fact(EngineId.SWEEPS, "Sweep study · ${time(review.key.eventMs)}",
                "$stage at $whenKnown. ${review.reason}. ${review.key.rules}, research only."))
        }
        r.readings.of(TrapEngine)?.candidates?.maxByOrNull { it.knownMs }?.let { add(Fact(EngineId.TRAPS, "Trap candidate", "${if (it.side == Direction.LONG) "Sellers" else "Buyers"} at ${price(it.level)}, ${it.signs.size} signs")) }
        r.readings.of(LiquidityEngine)?.let { l ->
            l.depthHistory?.let { add(Fact(EngineId.LIQUIDITY, "Book history", it)) }
            l.visible?.let { v -> add(Fact(EngineId.LIQUIDITY, "Orders in the book", "${share((1 + v.imbalance) / 2)} on the buy side")) }
                ?: add(Fact(EngineId.LIQUIDITY, "Order book unavailable", l.bookNote))
            listOfNotNull(l.inferred.filter { it.above }.minByOrNull { it.price }?.let { "above ${price(it.price)}" }, l.inferred.filter { !it.above }.maxByOrNull { it.price }?.let { "below ${price(it.price)}" })
                .takeIf { it.isNotEmpty() }?.let { add(Fact(EngineId.LIQUIDITY, "Likely stops", it.joinToString(", "))) }
        } ?: missing(r, EngineId.LIQUIDITY)
        r.readings.of(LevelEngine)?.let { l ->
            l.supports.firstOrNull()?.let { add(Fact(EngineId.LEVELS, "Support", "${price(it.low)} to ${price(it.high)}, ${it.touches} visits")) }
            l.resistances.firstOrNull()?.let { add(Fact(EngineId.LEVELS, "Resistance", "${price(it.low)} to ${price(it.high)}, ${it.touches} visits")) }
            add(Fact(EngineId.LEVELS, "Levels here", l.turned?.let { t -> "${share(t)} of ${l.visits} visits turned; ${l.byLuck?.let(::share) ?: "an unknown part"} would by luck" } ?: "Too few visits to count"))
        } ?: missing(r, EngineId.LEVELS)
    }

    private fun x(r: ChartReading, price: (Double) -> String, time: (Long) -> String): List<Fact> = buildList {
        r.readings.of(RegimeEngine)?.let { g ->
            add(Fact(EngineId.REGIME, "Regime", g.label.name.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase) + String.format(Locale.ROOT, ", volatility %.1f times the usual one", g.volatility)))
            g.changedAtMs?.let { add(Fact(EngineId.REGIME, "Volatility changed", "${if (g.changedUp == true) "Up" else "Down"} at ${time(it)}")) }
        } ?: missing(r, EngineId.REGIME)
        r.readings.of(TimeframeEngine)?.let { t -> add(Fact(EngineId.TIMEFRAMES, "Timeframes", t.views.joinToString(", ") { "${it.timeframe.label} ${way(it.side)}" }.ifEmpty { "Too few bars" })) } ?: missing(r, EngineId.TIMEFRAMES)
        r.readings.of(StructureEngine)?.let { s -> add(Fact(EngineId.STRUCTURE, "Structure", "Large swings ${way(s.external.side)}, small swings ${way(s.internal.side)}")) } ?: missing(r, EngineId.STRUCTURE)
        r.world.chances?.let { c -> add(Fact(EngineId.PROBABILITY, "Tested chances", listOfNotNull(c.up?.let { "${price(c.upPrice)} first ${share(it)}" }, c.down?.let { "${price(c.downPrice)} first ${share(it)}" }, c.neither?.let { "neither ${share(it)}" }).joinToString(", "))) }
            ?: add(Fact(EngineId.PROBABILITY, "Tested chances", (r.readings.ready(EngineId.PROBABILITY)?.output as? ProbabilityReading)?.why ?: "Not known"))
        r.readings.of(ScenarioEngine)?.let { f ->
            f.points.lastOrNull()?.let { add(Fact(EngineId.SCENARIO, "In ${it.bars} bars", "90 % of ${f.paths} paths end between ${price(it.low)} and ${price(it.high)}")) }
            f.expected?.let { v -> add(Fact(EngineId.SCENARIO, "Expected size", expected(v))) }
            add(Fact(EngineId.SCENARIO, "Was the band right?", f.covered?.let { "It held ${share(it)} of ${f.checks} earlier stretches, and should hold 90 %" } ?: "Too few stretches to check"))
        } ?: missing(r, EngineId.SCENARIO)
        r.readings.of(ShiftEngine)?.let { s -> add(Fact(EngineId.SHIFT, "Usual or not", if (s.anomaly) "The last bar is far outside of what is usual" else if (s.shifted) "The market moves in another way than before" else "Nothing unusual")) } ?: missing(r, EngineId.SHIFT)
        r.readings.of(SentimentEngine)?.let { s -> add(Fact(EngineId.SENTIMENT, "Positions of others", listOfNotNull(s.funds?.let { "funds ${pct(it)} net" }, s.crowdLong?.let { "${share(it)} of small traders long" }).joinToString(", ").ifEmpty { "Nothing known" })) } ?: missing(r, EngineId.SENTIMENT)
        if (r.world.cross.isEmpty()) add(Fact(EngineId.TIMEFRAMES, "Other markets", "None is compared here"))
        r.world.cross.forEach { c ->
            val near = c.basis.correlation?.let { String.format(Locale.ROOT, "moves alike by %.2f (1 is the same) over %d bars", it, c.basis.bars) } ?: "too few bars in common to compare"
            val apart = c.split?.let { s -> ". ${if (s.side == Direction.SHORT) "Highs" else "Lows"} disagree since ${time(s.knownAtMs)}: ${if (s.chartWent) "this market went further, ${c.symbol} did not" else "${c.symbol} went further, this market did not"} (SMT divergence)" } ?: ""
            add(Fact(EngineId.TIMEFRAMES, c.symbol, "${c.feed}, until ${time(c.asOfMs)}${if (c.lateMs > 0) ", older than this chart" else ""}, ${share(c.shared)} of the bars in common, $near$apart"))
        }
    }

    /** The three engines that needed the longest, or nothing when no time is known. */
    fun slowest(r: Readings): String = r.nanos.entries.sortedByDescending { it.value }.take(3)
        .joinToString(", ") { (id, ns) -> "${id.label} ${String.format(Locale.ROOT, "%.1f", ns / 1e6)} ms" }.let { if (it.isEmpty()) "" else " The longest took: $it." }

    /** What each of the 24 engines said, in one line. */
    fun engines(r: ChartReading): List<Pair<EngineId, String>> = EngineRegistry.all.map { e ->
        e.id to when (val got = r.readings.results[e.id]) {
            is EngineResult.Ready<*> -> researched(got.output) ?: if (got.evidence.isEmpty()) "Ready" else "Ready, ${got.evidence.size} piece${if (got.evidence.size == 1) "" else "s"} of evidence"
            is EngineResult.WarmingUp -> "${got.have} of ${got.need} bars"
            is EngineResult.Unavailable -> got.reason
            is EngineResult.Failed -> "Failed: ${got.error}"
            null -> if (e.id == EngineId.ENTRY || e.id == EngineId.SIZING) "Runs when there is a side" else "Did not run"
        }
    }

    private fun researched(output: Any?): String? = when (output) {
        is DiscoveryReading -> "${output.trials} tries counted, ${output.decided} questions decided, ${output.next.size} open"
        is FormulaReading -> if (output.tried == 0) "No formula was tried here" else "${output.held.size} of ${output.tried} formulas held"
        is EvolutionReading -> if (output.cells == 0) "No variant was made here" else "${output.front.size} variants that no other one beats"
        is LearningReading -> if (output.lessons.isEmpty()) "No rule failed here yet" else "${output.lessons.size} lesson${if (output.lessons.size == 1) "" else "s"} from rules that failed"
        else -> null
    }

    /** What the research of this phone knows about this market, or empty when no mission looked at it. Nothing in it is a forecast. */
    fun research(r: ChartReading): List<Fact> = buildList {
        r.readings.of(DiscoveryEngine)?.let { d ->
            add(Fact(EngineId.DISCOVERY, "Tried here", "${d.trials} rules and formulas. The more there are, the better the best one looks by luck alone."))
            d.next.firstOrNull()?.let { add(Fact(EngineId.DISCOVERY, "Most worth a test", it.claim)) }
        }
        r.readings.of(FormulaEngine)?.held?.take(SHOWN)?.forEach { add(Fact(EngineId.FORMULAS, "Formula that held", "${it.text}. Correlation with the next move ${number(it.first)}, later ${number(it.later)}")) }
        r.readings.of(LearningEngine)?.lessons?.take(SHOWN)?.forEach { add(Fact(EngineId.LEARNING, "Did not work", "${it.claim}: ${it.reason} Again when ${it.again}.")) }
    }

    /** The forecast of the size, and how it did before. It never says a direction. */
    private fun expected(v: ExpectedSize): String {
        val size = String.format(Locale.ROOT, "A usual move of %.2f %% in %d bars, up or down. ", 100 * v.share, v.bars)
        return size + if (v.model == VolatilityModel.FADING) "The plain average of the last moves, because the better models failed here"
        else "${v.model.label}, ${share(kotlin.math.abs(v.better))} ${if (v.better >= 0) "nearer to" else "further from"} what came than the plain average in ${v.cases} later cases"
    }

    private fun number(v: Double) = String.format(Locale.ROOT, "%+.3f", v)
    private const val SHOWN = 3
}
