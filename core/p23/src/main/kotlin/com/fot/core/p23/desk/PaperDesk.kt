package com.fot.core.p23.desk

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.paper.PaperBarStore
import com.fot.core.autonomous.paper.PaperClosedTrade
import com.fot.core.autonomous.paper.PaperEngineSnapshot
import com.fot.core.autonomous.paper.PaperRiskPolicy
import com.fot.core.autonomous.paper.PaperSessionRoll
import com.fot.core.autonomous.paper.PaperTradingEngine
import com.fot.core.autonomous.paper.SharedPaperRisk
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.marketdata.ProviderResult
import com.fot.core.marketdata.SeriesKey
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.live.LiveSources
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import com.fot.core.strategy.model.MarketDataNeed
import com.fot.core.strategy.model.StrategyDefinition
import java.io.File

/**
 * Up to ten strategies that trade on paper at the same time, on one account. Every slot has an equal share of the
 * account and its own [PaperTradingEngine]; the limits for the loss of a day, of a week and from the highest value
 * count for all of them together.
 *
 * The bars of all slots are processed in the order in which they ended. An order is judged with what the account had
 * lost by then, so a desk that catches up after a pause makes the trades it would have made without one. No order
 * leaves the phone.
 */
class PaperDesk(
    folder: File?,
    private val engineVersion: Int = PaperTradingEngine.ENGINE_VERSION,
    /** A session holds between [keepBars] and [maxBars] bars. */
    private val keepBars: Int = 2_000,
    private val maxBars: Int = 3_000,
) {
    private val store = folder?.let { P23JsonStore(File(it, "desk.json"), DeskState.serializer()) }
    private val bars = PaperBarStore(folder?.let { File(it, "bars") })
    private val log = DeskTradeLog(folder?.let { File(it, "trades.jsonl") })
    /** What the exchange really asked for an order. Costs that were never measured stay assumed. */
    val spreads = DeskSpreads(folder?.let { File(it, "spreads.json") })
    private val engines = HashMap<String, PaperTradingEngine>()

    /** Why the saved desk could not be used or saved, or null. */
    @Volatile var warning: String? = null
        private set

    @Volatile var state: DeskState = load()
        private set

    /** Why a market gave no new bars in the last round. */
    @Volatile var problems: Map<DeskSeries, String> = emptyMap()
        private set

    /** Why a slot, by its ID, cannot go on from its saved session. It does not trade then. */
    @Volatile var broken: Map<String, String> = emptyMap()
        private set

    private fun load(): DeskState = when (val got = store?.load()) {
        is StoreLoadResult.Loaded -> got.value.also { if (got.recoveredFromBackup) warning = "The desk was restored from its last good copy." }
        is StoreLoadResult.Corrupt -> DeskState().also { warning = "The saved desk could not be read: ${got.message}" }
        else -> DeskState()
    }

    fun trades(): List<DeskTrade> = log.all()

    fun equity(): Double = state.account.lastOrNull()?.equity ?: START

    // ------------------------------------------------------------------------------------------------ the owner

    /** What the trades of each slot prove. */
    @Synchronized fun board(): DeskBoard = DeskBoard(state.slots, trades(), state.nextId - 1)

    /** The number of a free place, or null. */
    fun freeSlot(): Int? = (1..SLOTS).firstOrNull { n -> state.slots.none { it.number == n } }

    /** Why [plan] cannot start now, or null. */
    fun obstacle(plan: SlotPlan): String? = when {
        freeSlot() == null -> "All $SLOTS slots are taken. Remove one first."
        LiveSources.isJForex(plan.series.instrument) -> "The desk follows markets of Binance only."
        plan.series.timeframe !in TIMEFRAMES -> "The desk follows bars of ${TIMEFRAMES.first().label} and longer."
        state.slots.any { it.series == plan.series && it.strategy.id == plan.strategy.id && it.strategy.version == plan.strategy.version } -> "${plan.name} already trades ${plan.series.label}."
        else -> null
    }

    /**
     * Puts [plan] into a free slot. [history] are the newest finished bars of its market. They only warm the
     * indicators up: the first bar that can be traded is the next one. Returns why it did not work, or null.
     */
    @Synchronized fun add(plan: SlotPlan, history: List<Candle>, nowMs: Long): String? {
        obstacle(plan)?.let { return it }
        if (history.size < MIN_HISTORY) return "${plan.series.label} has only ${history.size} finished bars. A strategy needs $MIN_HISTORY to begin."
        val given = FactorPanel.fields(history, tradedVolume = true)
        MarketDataNeed.fields(plan.strategy.requiredMarketData).firstOrNull { it !in given }?.let { return "${plan.name} needs ${it.need}. Live bars of ${plan.series.label} do not have it, so the rule could never trade." }
        val known = bars.bars(key(plan.series))
        val shared = state.slots.any { it.series == plan.series }
        if (shared && known.isEmpty() || shared && history.none { it.openTimeEpochMs <= known.last().openTimeEpochMs + plan.series.stepMs }) return "Bars of ${plan.series.label} are missing. Let the desk catch up first."
        val saved = if (shared) bars.add(key(plan.series), history) else bars.replace(key(plan.series), history)
        if (!saved) return "The bars of ${plan.series.label} could not be saved."
        val number = freeSlot()!!
        val id = "s${state.nextId}"
        val engine = engine(id, plan.kind, plan.strategy, plan.series, plan.costs, plan.maxBarsInTrade, history, startIndex = history.size, restored = null)
        engines[id] = engine
        val slot = DeskSlot(number, id, plan.kind, plan.name, plan.strategy, plan.series, plan.costs, plan.maxBarsInTrade, plan.versionId, nowMs, engine.snapshot(), engineVersion)
        return if (save(state.copy(slots = (state.slots + slot).sortedBy { it.number }, nextId = state.nextId + 1))) null else warning
    }

    /**
     * Ends the slot [id]. An open trade is closed at the next open, with the costs of every other exit, and the slot
     * is free after that. Asked again, or for a market that gives no bars, it ends at once at the last known price.
     */
    @Synchronized fun remove(id: String, why: String = "Ended by the owner") {
        val slot = state.slots.find { it.id == id } ?: return
        val engine = engineOf(slot)
        if (engine == null || engine.openPosition == null || slot.ending != null || engine.requestExit(why) == null) drop(slot)
        else save(state.copy(slots = state.slots.map { if (it.id == id) it.copy(ending = why, session = trimmed(engine)) else it }))
    }

    /** Ends every contender whose version [usable] does not allow any more. */
    @Synchronized fun endContenders(usable: (versionId: String) -> Boolean) {
        state.slots.filter { it.kind == SlotKind.CONTENDER && it.ending == null && it.versionId?.let(usable) != true }.forEach { remove(it.id, "The version is no longer in use") }
    }

    /** No new entries from [nowMs] on. Open trades keep their stop and target. */
    @Synchronized fun stop(nowMs: Long) { if (!state.stopped) save(state.copy(stops = state.stops + DeskStop(nowMs))) }

    @Synchronized fun start(nowMs: Long) {
        if (state.stopped) save(state.copy(stops = state.stops.dropLast(1) + state.stops.last().copy(untilMs = maxOf(nowMs, state.stops.last().fromMs))))
    }

    /** After the largest loss from the highest value only the owner lets the desk trade again. The count then starts from today's value. */
    @Synchronized fun startNewPeak(nowMs: Long) {
        val last = state.account.lastOrNull() ?: return
        save(state.copy(account = state.account.filter { it.timeMs < nowMs } + last.copy(timeMs = maxOf(nowMs, last.timeMs), peak = last.equity, peakLow = last.equity)))
    }

    @Synchronized fun settings(continuous: Boolean = state.continuous, onlyCharging: Boolean = state.onlyCharging) {
        save(state.copy(continuous = continuous, onlyCharging = onlyCharging))
    }

    // ------------------------------------------------------------------------------------------------ the rounds

    /** When the next bar of a slot ends that was not finished at [afterMs], or null when there is nothing to follow. */
    fun nextBarMs(afterMs: Long = 0): Long? = if (state.stopped) null else followed().keys.minOfOrNull { s ->
        val next = missingSince(s) + s.stepMs
        if (next > afterMs) next else next + ((afterMs - next) / s.stepMs + 1) * s.stepMs
    }

    /** True when a bar that has ended by [nowMs] is not here yet. */
    fun behind(nowMs: Long): Boolean = !state.stopped && followed().keys.any { missingSince(it) + it.stepMs <= nowMs }

    private fun followed(): Map<DeskSeries, List<DeskSlot>> = state.slots.groupBy { it.series }

    /** The start of the first bar that is not here. When bars of a session were lost, that is the first bar of the session. */
    private fun missingSince(series: DeskSeries): Long {
        val known = bars.bars(key(series))
        val sessions = state.slots.filter { it.series == series }.map { it.session }
        val lost = known.isEmpty() || sessions.any { s -> known.count { it.openTimeEpochMs >= s.firstBarTimeMs!! } < s.nextBarIndex }
        return if (lost) sessions.minOf { it.firstBarTimeMs!! } else known.last().openTimeEpochMs + series.stepMs
    }

    class Round(val bars: Int, val trades: List<DeskTrade>)

    /** A bar that touched the stop and the target of a trade. */
    private data class Ask(val series: DeskSeries, val bar: Candle)
    private class Part(val bars: Int, val trades: List<DeskTrade>, val ask: Ask? = null)

    /**
     * Gets the bars that ended since the last round and processes them. [nowMs] is the time of the exchange. [fetch]
     * gives every finished bar of a series from a time on. [minutes] gives the bars of one minute inside of a bar, or
     * null when they are not to be had: then the stop counts, which is the worse case. Both wait for the network, so
     * the owner can stop the desk or end a slot meanwhile.
     */
    fun round(nowMs: Long, fetch: (DeskSeries, sinceMs: Long) -> ProviderResult<List<Candle>>, minutes: (DeskSeries, Candle) -> List<Candle>? = { _, _ -> null }): Round {
        val failed = LinkedHashMap<DeskSeries, String>()
        if (!state.stopped) for (series in followed().keys) {
            val next = missingSince(series)
            if (next + series.stepMs > nowMs) continue
            when (val got = runCatching { fetch(series, next) }.getOrElse { ProviderResult.Failure("FAILED", it.message ?: it.javaClass.simpleName) }) {
                is ProviderResult.Success -> when {
                    !got.value.all(::usable) -> failed[series] = "The source sent bars that cannot be right."
                    !bars.add(key(series), got.value.filter { it.openTimeEpochMs >= next }) -> failed[series] = "The new bars could not be saved."
                }
                is ProviderResult.Failure -> failed[series] = if (got.code == LiveSources.TOO_MANY_BARS) "The desk was off for too long. Remove the slot and start it again." else got.message
            }
        }
        problems = failed
        val inside = HashMap<Ask, List<Candle>>()
        val trades = ArrayList<DeskTrade>()
        var processed = 0
        while (true) {
            val part = process(nowMs, inside)
            processed += part.bars
            trades += part.trades
            val ask = part.ask ?: return Round(processed, trades)
            inside[ask] = runCatching { minutes(ask.series, ask.bar) }.getOrNull().orEmpty()
        }
    }

    private fun usable(bar: Candle) = listOf(bar.open, bar.high, bar.low, bar.close).all { it.isFinite() && it > 0 } && bar.high >= bar.low

    /** Goes on until all bars are processed, or until a bar is reached whose minutes are not in [inside] yet. */
    @Synchronized private fun process(nowMs: Long, inside: Map<Ask, List<Candle>>): Part {
        if (state.stopped) return Part(0, emptyList())
        val running = LinkedHashMap<String, DeskSlot>()
        for (slot in state.slots) {
            val engine = engineOf(slot) ?: continue
            engine.append(bars.bars(key(slot.series)).filter { it.openTimeEpochMs > engine.lastBarTimeMs })
        }
        val idle = state.slots.filter { it.id !in engines }
        state.slots.filter { it.id in engines }.associateByTo(running) { it.id }
        val worth = state.slots.associateTo(HashMap()) { it.id to (engines[it.id]?.equity ?: it.session.account.equity) }
        val account = ArrayList(state.account)
        val closed = ArrayList<DeskTrade>()
        var ended = state.endedPnl
        var processed = 0
        var ask: Ask? = null
        history = account
        while (true) {
            val slot = running.values.filter { engines.getValue(it.id).nextBarCloseMs != null }
                .minWithOrNull(compareBy({ engines.getValue(it.id).nextBarCloseMs }, { it.number })) ?: break
            val engine = engines.getValue(slot.id)
            val closeMs = engine.nextBarCloseMs!!
            val undecided = engine.undecidedBar()?.let { Ask(slot.series, it) }
            if (undecided != null && undecided !in inside) { ask = undecided; break }
            val step = engine.stepNext(undecided?.let(inside::getValue)) ?: break
            processed++
            // Kept at the fill, because the usual spread of a market can be another one when the trade ends.
            val opened = closeMs - slot.series.stepMs
            var now = if (engine.openPosition?.entryTimeMs == opened || step.closedTrade?.trade?.entryTimeMs == opened) slot.copy(entrySpreadPct = spreads.at(slot.series.instrument.symbol, opened)) else slot
            step.closedTrade?.let { done ->
                closed += record(now, done, if (done.trade.ambiguousIntrabar) InsideBar.WORST_CASE else if (undecided != null) InsideBar.MINUTES else null)
                now = now.copy(mixed = false)
            }
            if (step.newOrder?.signalBarIndex == step.barIndex) now = now.copy(entryDelayMs = (nowMs - closeMs).coerceAtLeast(0), mixed = false)
            worth[slot.id] = engine.equity
            if (now.ending != null && engine.openPosition == null) {
                running -= slot.id
                engines -= slot.id
                ended += worth.remove(slot.id)!! - SHARE
            } else running[slot.id] = now
            val total = START + ended + worth.values.sumOf { it - SHARE }
            val point = (account.lastOrNull() ?: AccountPoint(closeMs - 1, START)).next(closeMs, total, LIMITS.maxDrawdownPct)
            if (account.lastOrNull()?.timeMs == point.timeMs) account[account.lastIndex] = point else account += point
        }
        history = null
        if (processed == 0) return Part(0, emptyList(), ask)
        // The trades go first: after a crash in between the same bars give them again, with the same IDs.
        val recorded = log.add(closed)
        val before = followed().keys
        val oldest = (account.lastOrNull()?.timeMs ?: 0) - ACCOUNT_DAYS * AccountPoint.DAY_MS
        val slots = running.values.map { slot ->
            var engine = engines.getValue(slot.id)
            if (engine.barCount > maxBars) {
                val session = engine.snapshot()
                val rolled = PaperSessionRoll.roll(session, bars.bars(key(slot.series)).filter { it.openTimeEpochMs >= session.firstBarTimeMs!! }, keepBars, KEEP_RECORDS)
                engine = engine(slot, rolled.bars, rolled.snapshot.copy(closedTrades = emptyList(), journal = emptyList()))
                engines[slot.id] = engine
            }
            slot.copy(session = trimmed(engine))
        } + idle
        if (save(state.copy(slots = slots.sortedBy { it.number }, account = account.filter { it.timeMs >= oldest }, endedPnl = ended, stops = state.stops.filter { it.untilMs == null || it.untilMs >= oldest }))) {
            if (!recorded) warning = "The finished trades could not be saved."
            forgetOldBars(before)
        }
        return Part(processed, closed, ask)
    }

    /** The account while bars are processed, or null outside of it. */
    private var history: List<AccountPoint>? = null

    private fun riskAt(atMs: Long): SharedPaperRisk {
        val points = history ?: state.account
        val risk = points.lastOrNull { it.timeMs <= atMs }?.riskAt(atMs) ?: SharedPaperRisk(0.0, 0.0, 0.0)
        return if (state.stops.any { it.covers(atMs) }) risk.copy(entriesStopped = "The owner had stopped the desk at this time.") else risk
    }

    private fun record(slot: DeskSlot, done: PaperClosedTrade, insideBar: InsideBar?) = done.trade.let { t ->
        DeskTrade(
            "${slot.id}/${t.id}", slot.id, slot.kind, slot.versionId, t.strategyId, t.strategyVersion, slot.name, slot.series.instrument.symbol, slot.series.timeframe,
            t.direction, t.entryTimeMs, t.exitTimeMs, t.entryPrice, t.exitPrice, t.quantity, t.netPnl, t.totalCosts, t.rMultiple, t.exitReason, t.entryRegime,
            engineVersion, slot.mixed, slot.entryDelayMs, insideBar, slot.entrySpreadPct,
        )
    }

    // ------------------------------------------------------------------------------------------------ sessions

    private fun engine(slot: DeskSlot, own: List<Candle>, restored: PaperEngineSnapshot) =
        engine(slot.id, slot.kind, slot.strategy, slot.series, slot.costs, slot.maxBarsInTrade, own, restored.startIndex, restored)

    private fun engine(id: String, kind: SlotKind, strategy: StrategyDefinition, series: DeskSeries, costs: ExecutionCosts, maxBarsInTrade: Int?,
        own: List<Candle>, startIndex: Int, restored: PaperEngineSnapshot?) = PaperTradingEngine(
        strategy = strategy, candles = own, symbol = series.instrument.symbol, timeframeLabel = series.timeframe.label, timeframe = series.timeframe,
        templateId = TEMPLATE, templateVersion = "1", initialEquity = SHARE, costs = costs, positionManagement = PositionManagement(maxBarsInTrade = maxBarsInTrade),
        riskPolicy = LIMITS.copy(maxRiskPerTradePctCap = kind.riskPct), startIndex = startIndex, feedLabel = LiveSources.identity(series.instrument).displayName,
        dataIsSynthetic = false, accountId = "desk/$id", restored = restored, openEnded = true, sharedRisk = ::riskAt,
        spreadPctAt = { spreads.at(series.instrument.symbol, it) },
    )

    /** The running engine of [slot], or null when it cannot go on. After a start it goes on from the saved session. */
    private fun engineOf(slot: DeskSlot): PaperTradingEngine? {
        engines[slot.id]?.let { return it }
        val session = slot.session
        val own = bars.bars(key(slot.series)).filter { it.openTimeEpochMs >= session.firstBarTimeMs!! }
        val engine = if (own.size < session.nextBarIndex) null else engine(slot, own, session)
        if (engine == null || engine.restoreRejected) {
            broken = broken + (slot.id to if (engine == null) "Bars of its session are missing. The desk asks for them again." else "Its saved session does not fit any more. ${engine.warnings.lastOrNull().orEmpty()}")
            return null
        }
        broken = broken - slot.id
        if (slot.engineVersion != engineVersion) {
            val open = session.position != null || session.pendingEntry != null
            state = state.copy(slots = state.slots.map { if (it.id == slot.id) it.copy(engineVersion = engineVersion, mixed = it.mixed || open) else it })
        }
        engines[slot.id] = engine
        return engine
    }

    /** What has to be saved of a session. The finished trades are in the log. */
    private fun trimmed(engine: PaperTradingEngine): PaperEngineSnapshot = engine.snapshot().let { s ->
        val used = setOfNotNull(s.pendingEntry?.decisionId, s.position?.decisionId)
        s.copy(
            decisions = s.decisions.filterIndexed { i, d -> i >= s.decisions.size - KEEP_RECORDS || d.id in used }, orders = s.orders.takeLast(KEEP_RECORDS),
            fills = s.fills.takeLast(KEEP_RECORDS), audit = s.audit.takeLast(KEEP_RECORDS), equityCurve = s.equityCurve.takeLast(KEEP_RECORDS), closedTrades = emptyList(), journal = emptyList(),
        )
    }

    private fun drop(gone: DeskSlot) {
        val worth = engines.remove(gone.id)?.equity ?: gone.session.account.equity
        broken = broken - gone.id
        val before = followed().keys
        if (save(state.copy(slots = state.slots.filter { it.id != gone.id }, endedPnl = state.endedPnl + worth - SHARE))) forgetOldBars(before)
    }

    /** Takes bars out of the files that no session holds any more. A few hundred at a time, because it writes the whole file. */
    private fun forgetOldBars(before: Set<DeskSeries>) {
        (before - followed().keys).forEach { bars.replace(key(it), emptyList()) }
        for ((series, slots) in followed()) {
            val since = slots.minOf { it.session.firstBarTimeMs!! }
            val all = bars.bars(key(series))
            if (all.count { it.openTimeEpochMs < since } >= FORGET_BARS) bars.replace(key(series), all.filter { it.openTimeEpochMs >= since })
        }
    }

    private fun save(next: DeskState): Boolean {
        state = next
        val ok = store == null || store.save(next)
        if (!ok) warning = "The desk could not be saved: ${store?.lastSaveWarning}"
        return ok
    }

    private fun key(series: DeskSeries) = SeriesKey(LiveSources.identity(series.instrument).feedId, series.instrument.id, series.timeframe)

    companion object {
        const val SLOTS = 10
        const val START = 100_000.0
        const val SHARE = START / SLOTS
        const val MIN_HISTORY = 300
        /** Bars that a new slot asks for. */
        const val WARM_UP = 1_000
        /** Most bars that one round may add to a series: seven months of 15 minutes. */
        const val MAX_CATCH_UP = 20_000
        private const val KEEP_RECORDS = 30
        private const val FORGET_BARS = 500
        /** A daily bar is filled a day before it is known, so the account of the last days must stay. */
        private const val ACCOUNT_DAYS = 5
        private const val TEMPLATE = "paper-desk"
        val TIMEFRAMES = listOf(Timeframe.M15, Timeframe.M30, Timeframe.H1, Timeframe.H4, Timeframe.D1)
        /**
         * The loss of a day, of a week and from the highest value that stops new entries of every slot. Warnings do
         * not stop them, so the limits are exactly these, and a rule trades here when it traded in its test.
         */
        val LIMITS = PaperRiskPolicy(allowWarningEntries = true)
    }
}
