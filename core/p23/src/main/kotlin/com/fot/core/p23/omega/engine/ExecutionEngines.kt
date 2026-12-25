package com.fot.core.p23.omega.engine

import com.fot.core.autonomous.ai.RiskEngine
import com.fot.core.model.Direction
import com.fot.core.p23.marketdata.MarketSessions
import com.fot.core.strategy.smc.SmcDetector
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class CheckState { PASS, BLOCK, UNKNOWN }
data class Check(val name: String, val state: CheckState, val text: String)

data class EntryReading(val checks: List<Check>, val rewardToRisk: Double?, val distance: Double) { val valid: Boolean get() = checks.all { it.state == CheckState.PASS } }

/** Whether a planned entry still makes sense at the close of the last bar. */
object EntryEngine : OmegaEngine<EntryReading>(EngineId.ENTRY, 1, setOf(Need.BARS, Need.PLAN), 20) {
    private const val MAX_AWAY = 1.0
    private const val MAX_AGE = 5
    const val MIN_REWARD = 1.5

    override fun compute(x: EngineInput): Computed<EntryReading> {
        val idea = x.idea!!
        val unit = atr(x.bars).last()?.takeIf { it > 0 } ?: throw NotNow("The price does not move.")
        val close = x.bars.last().close
        val long = idea.side == Direction.LONG
        fun check(name: String, ok: Boolean, good: String, bad: String) = Check(name, if (ok) CheckState.PASS else CheckState.BLOCK, if (ok) good else bad)
        val order = idea.side != Direction.NEUTRAL && idea.stop > 0 && if (long) idea.stop < idea.entry else idea.stop > idea.entry
        val target = idea.target
        val ratio = target?.let { abs(it - idea.entry) / abs(idea.entry - idea.stop).coerceAtLeast(1e-12) }
        val right = target == null || if (long) target > idea.entry else target < idea.entry
        val away = (if (long) close - idea.entry else idea.entry - close) / unit
        val age = ((x.closeMs(x.bars.lastIndex) - idea.triggerMs) / x.barMs).toInt()
        val broken = if (long) close <= idea.stop else close >= idea.stop
        val risk = abs(idea.entry - idea.stop) / unit
        val checks = listOf(
            check("Closed bar", idea.triggerMs <= x.closeMs(x.bars.lastIndex), "The trigger is a finished bar.", "The trigger bar is not finished."),
            check("Prices", order && right, "Stop and target are on the right sides.", "Stop or target is on the wrong side."),
            check("Not broken", !broken, "The price has not reached the stop.", "The price is already beyond the stop."),
            check("Not late", away <= MAX_AWAY, "The price is still near the entry.", "The price ran ${"%.1f".format(Locale.ROOT, away)} usual bars away."),
            check("Fresh", age <= MAX_AGE, "The trigger is $age bar(s) old.", "The trigger is $age bars old."),
            check("Stop distance", risk in 0.3..6.0, "The stop is outside of the usual noise.", if (risk < 0.3) "The stop is inside of one usual bar." else "The stop is very far away."),
            if (ratio == null) Check("Reward", CheckState.UNKNOWN, "There is no target.") else check("Reward", ratio >= MIN_REWARD, "The target pays ${"%.1f".format(Locale.ROOT, ratio)} times the risk.", "The target pays only ${"%.1f".format(Locale.ROOT, ratio)} times the risk."),
        )
        return Computed(EntryReading(checks, ratio, away), emptyList(), "The checks look at the form of the plan. They do not say that it will work.")
    }
}

data class SizeReading(
    val quantity: Double?, val riskAmount: Double?, val notional: Double?,
    /** Average loss of the worst 5 % of the days, for this quantity, as a share of the account. Null with fewer than 60 days. */
    val tailLossPct: Double?,
    val limits: List<Check>,
) { val allowed: Boolean get() = quantity != null && quantity > 0 && limits.all { it.state == CheckState.PASS } }

object SizingEngine : OmegaEngine<SizeReading>(EngineId.SIZING, 1, setOf(Need.BARS, Need.PLAN, Need.ACCOUNT), 20) {
    override fun compute(x: EngineInput): Computed<SizeReading> {
        val idea = x.idea!!
        val a = x.account!!
        fun limit(name: String, value: Double?, max: Double, what: String) = when {
            value == null || !value.isFinite() -> Check(name, CheckState.UNKNOWN, "$what is not known.")
            value >= max -> Check(name, CheckState.BLOCK, "$what is ${"%.2f".format(Locale.ROOT, value)} %, and the limit is $max %.")
            else -> Check(name, CheckState.PASS, "$what is ${"%.2f".format(Locale.ROOT, value)} % of at most $max %.")
        }
        val equity = a.equity?.takeIf { it.isFinite() && it > 0 }
        val open = a.openExposure?.takeIf { it.isFinite() && it >= 0 }
        val limits = listOf(
            if (equity == null) Check("Account", CheckState.UNKNOWN, "The value of the account is not known.") else Check("Account", CheckState.PASS, "The value of the account is known."),
            limit("Loss today", a.dailyPnlPct?.let { max(0.0, -it) }, a.maxDailyLossPct, "The loss of today"),
            limit("Drawdown", a.drawdownPct, a.maxDrawdownPct, "The drawdown"),
            limit("Exposure", if (equity != null && open != null) 100 * open / equity else null, a.maxExposurePct, "The exposure"),
        )
        val quantity = if (equity != null && open != null) RiskEngine.plannedNewEntryQuantity(idea.entry, idea.stop, equity, a.maxRiskPct, a.maxExposurePct, open) else null
        val days = dayStarts(x.bars).let { s -> s.map { x.bars[it].open } + x.bars.last().close }.zipWithNext { p, q -> q / p - 1 }
        val side = if (idea.side == Direction.LONG) 1 else -1
        val worst = days.map { it * side }.sorted().take(max(1, days.size / 20))
        val tail = if (days.size >= 60 && quantity != null && equity != null) max(0.0, -worst.average()) * quantity * idea.entry / equity * 100 else null
        return Computed(SizeReading(quantity, quantity?.let { it * abs(idea.entry - idea.stop) }, quantity?.let { it * idea.entry }, tail, limits), emptyList(),
            "A stop can be filled at a worse price, so the loss can be larger than planned.")
    }
}

enum class ExitKind(val label: String) { STRUCTURE("Behind the last swing"), VOLATILITY("Two usual bars away"), TIME("After a time") }
data class ExitReading(
    val structureLong: Double?, val structureShort: Double?, val volatilityLong: Double, val volatilityShort: Double,
    /** Nearest levels that could stop the move. */
    val targetLong: Double?, val targetShort: Double?,
    /** Bars in which three of four earlier moves of two usual bars had an end. */
    val timeBars: Int?,
)

object ExitEngine : OmegaEngine<ExitReading>(EngineId.EXITS, 1, setOf(Need.BARS), 60) {
    const val STOP_ATR = 2.0
    private const val SIDE = 3

    override fun compute(x: EngineInput): Computed<ExitReading> {
        val bars = x.bars
        val ranges = atr(bars)
        val unit = ranges.last()?.takeIf { it > 0 } ?: throw NotNow("The price does not move.")
        val close = bars.last().close
        val swings = SmcDetector.findSwings(bars, SIDE)
        val low = swings.lastOrNull { !it.isHigh && it.price < close }?.price?.minus(0.25 * unit)
        val high = swings.lastOrNull { it.isHigh && it.price > close }?.price?.plus(0.25 * unit)
        val zones = LevelEngine.zones(x, unit)
        val waits = ArrayList<Int>()
        // The starts do not overlap, and a start whose end is not known yet is left out with all later ones.
        var i = 20
        while (i < bars.size) {
            val u = ranges[i] ?: break
            var end = -1
            for (j in i + 1..min(bars.lastIndex, i + 500)) if (bars[j].high >= bars[i].close + STOP_ATR * u || bars[j].low <= bars[i].close - STOP_ATR * u) { end = j; break }
            if (end < 0) break
            waits += end - i
            i = end
        }
        val time = waits.takeIf { it.size >= 20 }?.sorted()?.let { it[it.size * 3 / 4] }
        return Computed(ExitReading(low, high, close - STOP_ATR * unit, close + STOP_ATR * unit,
            zones.filter { !it.support && it.low > close + 0.5 * unit }.minOfOrNull { it.low }, zones.filter { it.support && it.high < close - 0.5 * unit }.maxOfOrNull { it.high }, time), emptyList(),
            if (time == null) "Too few earlier moves to say how long one takes." else "Three of four earlier moves of this size had an end within $time bars.")
    }
}

data class FilterReading(val checks: List<Check>) {
    val blocked: List<Check> get() = checks.filter { it.state == CheckState.BLOCK }
    val unknown: List<Check> get() = checks.filter { it.state == CheckState.UNKNOWN }
}

/** Reasons to do nothing. What is not known is named as unknown. */
object FilterEngine : OmegaEngine<FilterReading>(EngineId.FILTERS, 1, setOf(Need.BARS), 20) {
    private const val NEWS_BEFORE_MS = 30 * 60_000L
    private const val NEWS_AFTER_MS = 15 * 60_000L
    private const val WIDE = 2.0
    /** A spread of a tenth of a usual bar is a cost that few ideas can carry. */
    private const val MAX_SPREAD_ATR = 0.10

    override val watches get() = setOf(Need.BARS, Need.BOOK, Need.TRADES)

    override fun compute(x: EngineInput): Computed<FilterReading> {
        val unit = atr(x.bars).last()?.takeIf { it > 0 } ?: throw NotNow("The price does not move.")
        val close = x.bars.last().close
        val age = x.asOfMs - x.closeMs(x.bars.lastIndex)
        val late = age > 2 * x.barMs + 60_000L + x.series.publicationLagMs
        val spread = x.spreadPct ?: x.flow?.dom?.takeIf { it.available }?.let { it.spreadBps?.div(100) }
        // A market with bars on weekends, such as a cryptocurrency, does not rest.
        val restsNow = MarketSessions.isFxWeekendClosure(x.asOfMs) && x.bars.none { MarketSessions.isFxWeekendClosure(it.openTimeEpochMs) }
        val gaps = x.bars.takeLast(50).zipWithNext { a, b -> b.openTimeEpochMs - a.openTimeEpochMs }.count { it > x.barMs && it < 4 * 3_600_000L }
        val checks = listOf(
            if (late) Check("Fresh bars", CheckState.BLOCK, if (restsNow) "The last bar is old. Currency markets are closed now." else "The last finished bar is ${age / 60_000} minutes old.") else Check("Fresh bars", CheckState.PASS, "The last finished bar is new."),
            when {
                spread == null -> Check("Spread", CheckState.UNKNOWN, "The spread is not known.")
                x.usualSpreadPct != null && x.usualSpreadPct > 0 && spread > WIDE * x.usualSpreadPct -> Check("Spread", CheckState.BLOCK, "The spread is more than twice the usual one.")
                spread / 100 * close > MAX_SPREAD_ATR * unit -> Check("Spread", CheckState.BLOCK, "The spread is more than a tenth of a usual bar.")
                else -> Check("Spread", CheckState.PASS, "The spread is ${"%.4f".format(Locale.ROOT, spread)} %.")
            },
            when (val news = x.news) {
                null -> Check("News", CheckState.UNKNOWN, "There is no list of news.")
                else -> news.firstOrNull { x.asOfMs in it.atMs - NEWS_BEFORE_MS..it.atMs + NEWS_AFTER_MS }?.let { Check("News", CheckState.BLOCK, "${it.title} is near.") } ?: Check("News", CheckState.PASS, "No listed news is near.")
            },
            if (gaps > 0) Check("Holes", CheckState.BLOCK, "$gaps hole(s) in the last 50 bars.") else Check("Holes", CheckState.PASS, "The last 50 bars have no hole."),
        )
        return Computed(FilterReading(checks), emptyList(), checks.filter { it.state == CheckState.UNKNOWN }.joinToString(" ") { it.text }.ifEmpty { "Every filter had its data." })
    }
}
