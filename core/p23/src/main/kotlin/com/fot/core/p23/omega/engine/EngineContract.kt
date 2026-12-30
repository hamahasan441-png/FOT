package com.fot.core.p23.omega.engine

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.marketdata.VolumeSemantics
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.p23.marketdata.events.SentimentSnapshot
import com.fot.core.p23.marketdata.live.TradeFlow
import com.fot.core.p23.marketdata.positions.PositionReading
import com.fot.core.p23.quant.QuantMath

enum class EngineGroup(val label: String) { MARKET("Market"), ORDER_FLOW("Order flow"), LIQUIDITY("Liquidity"), PREDICTIVE("Predictive"), EXECUTION("Execution"), RESEARCH("Research") }

/** The 24 engines. They calculate on the phone; none of them is a language model. */
enum class EngineId(val number: Int, val label: String, val group: EngineGroup) {
    STRUCTURE(1, "Market structure", EngineGroup.MARKET),
    REGIME(2, "Regime", EngineGroup.MARKET),
    LEVELS(3, "Support and resistance", EngineGroup.MARKET),
    TIMEFRAMES(4, "Several timeframes", EngineGroup.MARKET),
    PROFILE(5, "Volume profile", EngineGroup.ORDER_FLOW),
    DELTA(6, "Delta and imbalance", EngineGroup.ORDER_FLOW),
    BIG_TRADES(7, "Big trades", EngineGroup.ORDER_FLOW),
    ABSORPTION(8, "Absorption and exhaustion", EngineGroup.ORDER_FLOW),
    LIQUIDITY(9, "Liquidity", EngineGroup.LIQUIDITY),
    SWEEPS(10, "Sweeps and failed breakouts", EngineGroup.LIQUIDITY),
    AUCTION(11, "Auction", EngineGroup.LIQUIDITY),
    TRAPS(12, "Traps", EngineGroup.LIQUIDITY),
    PROBABILITY(13, "Tested probability", EngineGroup.PREDICTIVE),
    SCENARIO(14, "Scenarios", EngineGroup.PREDICTIVE),
    SENTIMENT(15, "Positions of others", EngineGroup.PREDICTIVE),
    SHIFT(16, "Anomaly and change", EngineGroup.PREDICTIVE),
    ENTRY(17, "Entry check", EngineGroup.EXECUTION),
    SIZING(18, "Size and risk", EngineGroup.EXECUTION),
    EXITS(19, "Exits", EngineGroup.EXECUTION),
    FILTERS(20, "Filters", EngineGroup.EXECUTION),
    DISCOVERY(21, "Discovery", EngineGroup.RESEARCH),
    FORMULAS(22, "Formulas", EngineGroup.RESEARCH),
    EVOLUTION(23, "Evolution", EngineGroup.RESEARCH),
    LEARNING(24, "Learning", EngineGroup.RESEARCH),
}

/** What an engine cannot work without. */
enum class Need(val label: String) {
    BARS("finished bars"), VOLUME("volume of the bars"), SIDES("the side of the trades"), TRADES("single trades"), BOOK("the order book"),
    POSITIONS("positions of others"), PLAN("a planned trade"), ACCOUNT("the state of the account"), RESEARCH("a research mission"),
}

/** A trade that is planned, not placed. */
data class TradeIdea(val side: Direction, val entry: Double, val stop: Double, val target: Double?, val triggerMs: Long)

/** What the owner's account looked like. Null values are unknown, not zero. */
data class AccountState(
    val asOfMs: Long, val equity: Double?, val openExposure: Double?, val dailyPnlPct: Double?, val weeklyPnlPct: Double?, val drawdownPct: Double?,
    val maxRiskPct: Double, val maxExposurePct: Double, val maxDailyLossPct: Double, val maxDrawdownPct: Double, val minRewardToRisk: Double,
)

/** Something that will move or has moved the market, as the owner or a source entered it. */
data class ScheduledNews(val atMs: Long, val title: String, val source: String)

/**
 * All that is known at [asOfMs]. Make it with [at]: that call takes away every bar that was not finished and everything
 * that was not public then, so an engine cannot look ahead even when it is given more.
 */
class EngineInput private constructor(
    val series: MarketSeries,
    val asOfMs: Long,
    /** The running bar. Only tentative evidence may use it. */
    val forming: Candle?,
    /** Single trades and book of the same market, or null. */
    val flow: TradeFlow?,
    val positions: PositionReading?,
    val crowd: List<SentimentSnapshot>,
    val spreadPct: Double?,
    val usualSpreadPct: Double?,
    val quoteAtMs: Long?,
    val news: List<ScheduledNews>?,
    val idea: TradeIdea?,
    val account: AccountState?,
    val research: ResearchState?,
) {
    val bars: List<Candle> get() = series.candles
    val barMs: Long get() = series.timeframe.minutes * 60_000L
    val last: Candle? get() = bars.lastOrNull()
    fun closeMs(index: Int): Long = bars[index].openTimeEpochMs + barMs

    /** The same with a planned trade. */
    fun with(idea: TradeIdea?): EngineInput = EngineInput(series, asOfMs, forming, flow, positions, crowd, spreadPct, usualSpreadPct, quoteAtMs, news, idea, account, research)

    val volumeProxy: String? get() = when (series.volumeSemantics) {
        VolumeSemantics.QUOTED.label -> "Quoted volume proxy"
        VolumeSemantics.BROKER_TICK.label -> "Tick volume proxy"
        else -> null
    }

    val available: Set<Need> by lazy {
        buildSet {
            if (bars.isNotEmpty()) add(Need.BARS)
            if (series.volumeAvailable && bars.isNotEmpty()) add(Need.VOLUME)
            if (flow != null) { add(Need.TRADES); add(Need.SIDES); if (flow.dom.available) add(Need.BOOK) } else if (series.volumeAvailable && volumeProxy == null && bars.takeLast(50).let { b -> b.isNotEmpty() && b.all { it.boughtVolume != null } }) add(Need.SIDES)
            if (positions != null || crowd.isNotEmpty()) add(Need.POSITIONS)
            if (idea != null) add(Need.PLAN)
            if (account != null) add(Need.ACCOUNT)
            if (research != null) add(Need.RESEARCH)
        }
    }

    companion object {
        /** Bars that the engines look at. Older ones change nothing that is shown. */
        const val MAX_BARS = 5_000
        /** Trades and books older than this say nothing about now. */
        const val FLOW_FRESH_MS = 30_000L

        fun at(
            series: MarketSeries, asOfMs: Long, forming: Candle? = null, flow: TradeFlow? = null, positions: PositionReading? = null, crowd: List<SentimentSnapshot> = emptyList(),
            spreadPct: Double? = null, usualSpreadPct: Double? = null, quoteAtMs: Long? = null, news: List<ScheduledNews>? = null, idea: TradeIdea? = null,
            account: AccountState? = null, research: ResearchState? = null,
        ): EngineInput {
            val barMs = series.timeframe.minutes * 60_000L
            require(series.publicationLagMs >= 0L) { "A market cannot publish a finished bar before its close." }
            val known = Math.subtractExact(asOfMs, series.publicationLagMs)
            var end = series.candles.size
            while (end > 0 && series.candles[end - 1].openTimeEpochMs + barMs > known) end--
            val from = maxOf(0, end - MAX_BARS)
            val cut = if (from == 0 && end == series.candles.size) series else series.copy(candles = series.candles.subList(from, end), regimeByIndex = series.regimeByIndex?.subList(from, end))
            return EngineInput(cut, asOfMs, forming?.takeIf { it.openTimeEpochMs <= asOfMs && it.openTimeEpochMs + barMs > known },
                flow?.takeIf { it.asOfMs <= asOfMs && asOfMs - it.asOfMs <= FLOW_FRESH_MS && it.instrument.symbol == series.symbol },
                positions?.takeIf { it.report.publishedAtMs <= asOfMs }, crowd.filter { it.knownMs <= asOfMs && it.head.usable }.sortedBy { it.knownMs },
                spreadPct.takeIf { quoteAtMs == null || quoteAtMs <= asOfMs }, usualSpreadPct, quoteAtMs?.takeIf { it <= asOfMs }, news, idea, account?.takeIf { it.asOfMs <= asOfMs }, research?.takeIf { it.asOfMs <= asOfMs })
        }
    }
}

/** A running bar can take evidence back. A finished one cannot. */
enum class Certainty(val label: String) { TENTATIVE("May still change"), CONFIRMED("Confirmed") }

/** Evidence of one family comes from the same facts, so it has one voice together. */
enum class Family(val label: String) {
    TREND("Direction of the price"), LEVEL("Reaction at a price"), VALUE("Where volume was traded"), AGGRESSION("Who takes the price"), BOOK("Orders in the book"),
    POSITIONS("Positions of others"), STATISTICS("Tested chances"),
    /** All engines that FOT found by itself. Ten that are alike are still one voice. */
    FOUND("Found engines"),
}

data class Evidence(
    /** The same facts always give the same ID. */
    val id: String,
    val engine: EngineId,
    val kind: String,
    /** LONG, SHORT, or NEUTRAL when it has no side. */
    val side: Direction,
    /** 0 to 1: how clear it is by the rule of the engine. It is not a chance. */
    val clarity: Double,
    val family: Family,
    /** When it happened, and when a trader could know it at the earliest. */
    val eventMs: Long, val knownMs: Long,
    val certainty: Certainty,
    val text: String,
    val price: Double? = null,
    /** Beyond this price it is no longer true. */
    val invalidation: Double? = null,
    /** The feeds that it was read from. */
    val sources: List<String> = emptyList(),
    /** Evidence that it was made from. */
    val parents: List<String> = emptyList(),
) {
    /** Who said it, for the owner. */
    val speaker: String get() = if (family == Family.FOUND) "Found by FOT" else "${engine.number}, ${engine.label}"

    init { require(clarity in 0.0..1.0 && knownMs >= eventMs) { "Evidence $kind of $engine has impossible values." } }

    companion object {
        fun idOf(engine: EngineId, kind: String, market: String, eventMs: Long, price: Double?): String = QuantMath.stableId("e${engine.number}", kind, market, eventMs, price)
    }
}

sealed interface EngineResult<out O> {
    val engine: EngineId

    /** [uncertainty] says in words what the output does not know. */
    data class Ready<O>(override val engine: EngineId, val version: Int, val asOfMs: Long, val output: O, val evidence: List<Evidence>, val uncertainty: String) : EngineResult<O>
    data class WarmingUp(override val engine: EngineId, val have: Int, val need: Int) : EngineResult<Nothing>
    data class Unavailable(override val engine: EngineId, val reason: String, val missing: Set<Need> = emptySet()) : EngineResult<Nothing>
    /** A defect. It is shown as one and not as missing data. */
    data class Failed(override val engine: EngineId, val error: String) : EngineResult<Nothing>
}

/** One engine. It reads its input and keeps nothing, so the same input always gives the same result. */
abstract class OmegaEngine<O : Any>(val id: EngineId, val version: Int, val needs: Set<Need>, /** Finished bars that it needs. */ val warmUp: Int) {
    /** What decides the result. When it stays the same, the last result is used again. */
    open val watches: Set<Need> get() = needs

    protected abstract fun compute(x: EngineInput): Computed<O>

    protected class Computed<O>(val output: O, val evidence: List<Evidence>, val uncertainty: String)

    protected class NotNow(override val message: String, val missing: Set<Need> = emptySet()) : Exception(message, null, false, false)

    fun read(x: EngineInput): EngineResult<O> {
        val missing = needs - x.available
        if (missing.isNotEmpty()) return EngineResult.Unavailable(id, "It needs " + missing.joinToString(" and ") { it.label } + ".", missing)
        if (x.bars.size < warmUp) return EngineResult.WarmingUp(id, x.bars.size, warmUp)
        return try {
            val c = compute(x)
            EngineResult.Ready(id, version, x.asOfMs, c.output, c.evidence, c.uncertainty)
        } catch (e: NotNow) {
            EngineResult.Unavailable(id, e.message, e.missing)
        } catch (e: RuntimeException) {
            EngineResult.Failed(id, "${e.javaClass.simpleName}: ${e.message.orEmpty().take(200)}")
        }
    }

    protected fun evidence(x: EngineInput, kind: String, side: Direction, clarity: Double, family: Family, eventMs: Long, knownMs: Long, text: String, price: Double? = null, invalidation: Double? = null,
        certainty: Certainty = Certainty.CONFIRMED, sources: List<String> = listOf(x.series.feedId), parents: List<String> = emptyList()) =
        Evidence(Evidence.idOf(id, kind, "${x.series.feedId}|${x.series.symbol}|${x.series.timeframe.label}", eventMs, price), id, kind, side, clarity.coerceIn(0.0, 1.0), family, eventMs, knownMs, certainty, text, price, invalidation, sources, parents)
}
