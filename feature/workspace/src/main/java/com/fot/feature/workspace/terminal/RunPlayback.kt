package com.fot.feature.workspace.terminal

import com.fot.core.charts.overlay.TradeOverlay
import com.fot.core.common.format.PriceFormatter
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.strategy.backtest.BacktestReport
import com.fot.core.strategy.backtest.BacktestStatus
import com.fot.core.strategy.backtest.TradeRecord
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.TargetRule
import com.fot.core.strategy.walkforward.WalkForwardReport
import java.util.Locale
import kotlin.math.abs

enum class PlayKind(val label: String) { BACKTEST("Backtest"), WALK_FORWARD("Walk forward") }

/** What the engine does at a bar. */
enum class PlayStep(val label: String) { WATCH("Watch"), SIGNAL("Signal"), FILL("Fill"), MANAGE("Manage"), EXIT("Exit") }

/** One setting of a rule: its stop and its target, as multiples of those that the rule has. */
data class PlaySetting(val stop: Double, val target: Double) {
    val label: String get() = "stop ×${short(stop)}, target ×${short(target)}"

    fun of(rule: StrategyDefinition): StrategyDefinition = rule.copy(
        stopRule = when (val s = rule.stopRule) {
            is StopRule.AtrMultiple -> s.copy(multiplier = s.multiplier * stop)
            is StopRule.Percent -> s.copy(percent = s.percent * stop)
            is StopRule.Structure -> s.copy(scale = s.scale * stop)
        },
        targetRule = when (val t = rule.targetRule) {
            is TargetRule.RiskReward -> t.copy(multiple = t.multiple * target)
            is TargetRule.AtrMultiple -> t.copy(multiplier = t.multiplier * target)
            is TargetRule.Percent -> t.copy(percent = t.percent * target)
        },
    )

    companion object {
        val STOPS = listOf(0.8, 1.0, 1.25)
        /** A nearer target can fall below the least reward that a rule allows. */
        val TARGETS = listOf(1.0, 1.25, 1.5)
        /** The rule as it is comes first, so it wins when another setting is only as good. */
        val ALL: List<PlaySetting> = STOPS.flatMap { s -> TARGETS.map { PlaySetting(s, it) } }.sortedBy { it != PlaySetting(1.0, 1.0) }

        private fun short(x: Double) = String.format(Locale.ROOT, "%.2f", x).trimEnd('0').trimEnd('.')
    }
}

/** What one setting made on the learning bars. [returnPct] is null when it could not run there. */
data class PlayTry(val setting: PlaySetting, val returnPct: Double?, val trades: Int)

/** Bars that the engine tested in one go. A window of a walk-forward has learning bars and [tries] before them. */
class PlayLeg(val report: BacktestReport?, val learnFrom: Int = 0, val learnTo: Int = 0, val tries: List<PlayTry> = emptyList(), val chosen: Int? = null, val learned: BacktestReport? = null) {
    val tested: Boolean get() = report?.status == BacktestStatus.OK && report.equityCurve.isNotEmpty()
    internal val bars: Int get() = if (tested) report!!.equityCurve.size else 0
    internal val size: Int get() = tries.size + bars
}

class PlayTrade(val record: TradeRecord, val overlay: TradeOverlay, val signalAt: Int, val entryAt: Int, val exitAt: Int)

/** What is known at one place of a run. Nothing here comes from a later bar. */
data class PlayFrame(
    val at: Int,
    val leg: Int,
    /** How many settings the learning part has compared here, or 0 while bars are tested. */
    val tried: Int,
    /** The last bar that is known. */
    val bar: Int,
    val step: PlayStep,
    val trade: PlayTrade?,
    val price: Double,
    val resultPct: Double,
    val fallPct: Double,
    val closed: Int,
    val won: Int,
) { val learning: Boolean get() = tried > 0 }

/**
 * A finished backtest or walk-forward as a list of places that can be played, bar by bar. Every number is the one of the
 * engine; this class only decides what was known at each bar.
 */
class RunPlayback(
    val kind: PlayKind,
    val name: String,
    val instrumentId: String,
    val timeframeLabel: String,
    private val barMs: Long,
    private val bars: List<Candle>,
    val legs: List<PlayLeg>,
    private val startEquity: Double,
) {
    private val starts = IntArray(legs.size)
    val size: Int = legs.foldIndexed(0) { i, at, leg -> starts[i] = at; at + leg.size }
    private val legAt = IntArray(size)
    private val result = DoubleArray(size)
    private val fall = DoubleArray(size)
    val trades: List<PlayTrade>
    /** Places where something happens. The player stays there a little longer. */
    private val events = java.util.TreeSet<Int>()

    init {
        val all = ArrayList<PlayTrade>()
        var growth = 1.0
        var peak = 1.0
        var deepest = 0.0
        legs.forEachIndexed { n, leg ->
            val start = starts[n]
            val test = start + leg.tries.size
            if (leg.size > 0) events.add(start)
            if (leg.tries.isNotEmpty()) events.add(test - 1)
            for (i in start until test) { legAt[i] = n; result[i] = (growth - 1) * 100; fall[i] = deepest }
            if (!leg.tested) return@forEachIndexed
            val report = leg.report!!
            report.equityCurve.forEachIndexed { i, equity ->
                val now = growth * equity / startEquity
                peak = maxOf(peak, now)
                deepest = maxOf(deepest, (peak - now) / peak * 100)
                legAt[test + i] = n
                result[test + i] = (now - 1) * 100
                fall[test + i] = deepest
            }
            growth *= report.equityCurve.last() / startEquity
            fun place(bar: Int) = test + (bar - report.startIndex).coerceIn(0, leg.bars - 1)
            report.trades.mapTo(all) { t ->
                val overlay = TradeOverlayAdapters.fromBacktest(t).let { if (kind == PlayKind.BACKTEST) it else it.copy(tradeId = "w${n + 1}-${it.tradeId}") }
                PlayTrade(t, overlay, place(t.entrySignalIndex), place(t.entryIndex), place(t.exitIndex))
            }
        }
        if (size > 0) events.add(size - 1)
        trades = all
        all.forEach { events.add(it.signalAt); events.add(it.entryAt); events.add(it.exitAt) }
    }

    val firstMs: Long get() = bars[barAt(0)].openTimeEpochMs
    val lastMs: Long get() = bars[barAt(size - 1)].openTimeEpochMs

    private fun tested(at: Int, leg: Int) = at - starts[leg] - legs[leg].tries.size

    private fun barAt(at: Int): Int {
        val n = legAt[at]
        val i = tested(at, n)
        return if (i < 0) legs[n].learnTo else legs[n].report!!.startIndex + i
    }

    /** The end of the last bar that is known at [at]. */
    fun knownMs(at: Int): Long = bars[barAt(at)].openTimeEpochMs + barMs

    fun openMs(bar: Int): Long = bars[bar].openTimeEpochMs

    fun resultAt(at: Int): Double = result[at]

    fun isEvent(at: Int): Boolean = at in events

    fun frame(at: Int): PlayFrame {
        val n = legAt[at]
        val learning = tested(at, n) < 0
        val bar = barAt(at)
        // Where one trade ends and the next one is signalled on the same bar, the end comes first.
        val trade = if (learning) null else trades.firstOrNull { at in it.signalAt..it.exitAt }
        val step = when {
            trade == null -> PlayStep.WATCH
            at == trade.exitAt -> PlayStep.EXIT
            at < trade.entryAt -> PlayStep.SIGNAL
            at == trade.entryAt -> PlayStep.FILL
            else -> PlayStep.MANAGE
        }
        val price = when (step) { PlayStep.FILL -> trade!!.record.entryPrice; PlayStep.EXIT -> trade!!.record.exitPrice; else -> bars[bar].close }
        val done = trades.filter { it.exitAt <= at }
        return PlayFrame(at, n, if (learning) at - starts[n] + 1 else 0, bar, step, trade, price, result[at], fall[at], done.size, done.count { it.record.netPnl > 0.0 })
    }

    /** The trades as they were known at [at]: no exit and no result before the exit. */
    fun overlays(at: Int): List<TradeOverlay> {
        val bar = knownMs(at) - barMs
        return trades.filter { it.entryAt <= at }.mapNotNull { it.overlay.asOf(bar) }
    }

    /** Goes at most [most] places on and never jumps over an event. */
    fun next(at: Int, most: Int = 1): Int = minOf(at + most, events.higher(at) ?: (size - 1), size - 1)

    fun tradeAfter(at: Int): Int? = trades.firstOrNull { it.signalAt > at }?.signalAt
    fun tradeBefore(at: Int): Int? = trades.lastOrNull { it.signalAt < at }?.signalAt

    /** The setting that did best among the first [tried] ones, as the engine chooses: a later one must be better. */
    fun best(leg: Int, tried: Int): PlayTry? = legs[leg].tries.take(tried).filter { it.returnPct != null }.let { list -> list.maxOfOrNull { it.returnPct!! }?.let { top -> list.first { it.returnPct == top } } }

    /** The result of a finished window, or null while it is not known at [at]. */
    fun windowResult(leg: Int, at: Int): Double? = legs[leg].takeIf { it.tested && at >= starts[leg] + it.size - 1 }?.report?.metrics?.totalReturnPct

    /** What the learning bars showed and what the unseen bars gave, per 100 bars, over the windows that were tested. */
    val promise: Pair<Double, Double>? by lazy {
        fun per100(r: BacktestReport?) = r?.metrics?.takeIf { it.sampleSize > 0 }?.let { it.totalReturnPct / it.sampleSize * 100 }
        val pairs = legs.filter { it.tested }.mapNotNull { leg -> per100(leg.learned)?.let { a -> per100(leg.report)?.let { a to it } } }
        if (pairs.isEmpty()) null else pairs.map { it.first }.average() to pairs.map { it.second }.average()
    }

    /** One plain sentence about [f]. */
    fun says(f: PlayFrame): String {
        val leg = legs[f.leg]
        if (f.learning) {
            val now = leg.tries[f.tried - 1]
            if (f.tried == leg.tries.size) return best(f.leg, f.tried)?.takeIf { leg.tested }?.let { "Learning is done. It keeps ${it.setting.label}. The next ${leg.bars} bars had no part in this choice." }
                ?: "No setting could be tested here, so this window has no result."
            return "Tries setting ${f.tried} of ${leg.tries.size}: ${now.setting.label}. ${now.returnPct?.let { "On the learning bars it made ${percent(it)}." } ?: "It could not run on these bars."}"
        }
        if (f.at == size - 1) return ending(f)
        val t = f.trade?.record ?: return if (f.closed == 0) "No trade is open. The rule checks every bar when it closes." else "No trade is open. The rule waits for its next entry."
        val side = if (t.direction == Direction.LONG) "Long" else "Short"
        fun p(x: Double) = PriceFormatter.text(x)
        return when (f.step) {
            PlayStep.WATCH -> ""
            PlayStep.SIGNAL -> "The entry rule is met at this close: ${side.lowercase()}. The order waits for the next open."
            PlayStep.FILL -> "$side filled at ${p(t.entryPrice)}, costs included. Stop ${p(t.stopPrice)}, target ${p(t.targetPrice)}."
            PlayStep.MANAGE -> {
                val risk = abs(t.entryPrice - t.stopPrice)
                val r = if (risk > 0) (f.price - t.entryPrice) * (if (t.direction == Direction.LONG) 1 else -1) / risk else null
                "Bar ${t.barsUntil(f.bar)} of the trade." + (r?.let { " It stands at ${times(it)}." } ?: "") + " Stop ${p(t.stopPrice)}, target ${p(t.targetPrice)}."
            }
            PlayStep.EXIT -> (if (t.entryIndex == t.exitIndex) "Opened and closed on one bar. " else "") + "${reason(t.exitReason)} at ${p(t.exitPrice)}. Result ${times(t.rMultiple)} after costs."
        }
    }

    private fun ending(f: PlayFrame): String {
        val count = if (f.closed == 1) "1 trade" else "${f.closed} trades"
        if (kind == PlayKind.BACKTEST) return "Finished: ${percent(f.resultPct)} after costs with $count. This is one run on past bars and no forecast."
        val (promised, delivered) = promise ?: return "Finished: no window could be tested."
        val windows = legs.filter { it.tested }
        val gained = windows.count { it.report!!.metrics!!.totalReturnPct > 0 }
        val verdict = when {
            f.closed == 0 -> "It did not trade on unseen bars, so nothing is shown."
            delivered <= 0 -> "It did not hold on unseen bars."
            promised > 0 && delivered < promised / 2 -> "It kept less than half of what learning showed."
            else -> "It held on unseen bars."
        }
        return "$verdict $gained of ${windows.size} windows gained." + if (windows.size < ENOUGH_WINDOWS) " That is too few windows for a proof." else ""
    }

    companion object {
        /** Below this many windows nothing is claimed (V5-DEC-12). */
        private const val ENOUGH_WINDOWS = 30

        fun percent(x: Double): String = String.format(Locale.ROOT, "%+.2f %%", x)
        private fun times(r: Double) = String.format(Locale.ROOT, "%+.2f R", r)
        private fun TradeRecord.barsUntil(bar: Int) = bar - entryIndex + 1

        private fun reason(code: String) = when (code) {
            "STOP_LOSS" -> "The stop is hit"
            "TAKE_PROFIT" -> "The target is reached"
            "EXIT_SIGNAL" -> "The exit rule is met; closed"
            "INVALIDATION" -> "The setup is no longer valid; closed"
            "TIME_EXIT" -> "The time limit is over; closed"
            "BREAKEVEN" -> "The stop at the entry price is hit"
            "END_OF_DATA" -> "The test ends, so the trade is closed"
            else -> "Closed (${code.lowercase().replace('_', ' ')})"
        }

        /** Null when the run has nothing to play. */
        fun ofBacktest(name: String, instrumentId: String, timeframeLabel: String, barMs: Long, bars: List<Candle>, report: BacktestReport, startEquity: Double): RunPlayback? =
            RunPlayback(PlayKind.BACKTEST, name, instrumentId, timeframeLabel, barMs, bars, listOf(PlayLeg(report)), startEquity).takeIf { it.size > 0 }

        /** [settings] by the labels that the walk-forward has them under, in the order in which it compared them. */
        fun ofWalkForward(name: String, instrumentId: String, timeframeLabel: String, barMs: Long, bars: List<Candle>, report: WalkForwardReport, settings: Map<String, PlaySetting>, startEquity: Double): RunPlayback? {
            val legs = report.windows.map { w ->
                val tries = settings.map { (label, setting) -> w.inSampleReports[label].let { r -> PlayTry(setting, r?.metrics?.takeIf { _ -> r.status == BacktestStatus.OK }?.totalReturnPct, r?.trades?.size ?: 0) } }
                PlayLeg(w.outOfSampleReport, w.window.inSampleStart, w.window.inSampleEnd, tries, settings.keys.indexOf(w.selectedVariant).takeIf { it >= 0 }, w.selectedVariant?.let(w.inSampleReports::get))
            }
            return RunPlayback(PlayKind.WALK_FORWARD, name, instrumentId, timeframeLabel, barMs, bars, legs, startEquity).takeIf { it.size > 0 }
        }
    }
}
