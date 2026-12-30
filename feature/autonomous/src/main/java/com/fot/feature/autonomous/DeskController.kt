package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.autonomous.evolution.StrategyVersionRecord
import com.fot.core.common.noted
import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.Candle
import com.fot.core.model.Instrument
import com.fot.core.model.Timeframe
import com.fot.core.p23.desk.DeskEvidence
import com.fot.core.p23.desk.DeskObservers
import com.fot.core.p23.desk.DeskSeries
import com.fot.core.p23.desk.DeskSlot
import com.fot.core.p23.desk.DeskSpreads
import com.fot.core.p23.desk.DeskVerdict
import com.fot.core.p23.desk.MeasuredSpread
import com.fot.core.p23.desk.PaperDesk
import com.fot.core.p23.desk.SlotKind
import com.fot.core.p23.desk.SlotPlan
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.LiveSeriesId
import com.fot.core.p23.marketdata.live.LiveSources
import com.fot.core.p23.qx.evolution.StrategyEvolution
import java.io.File
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Runs the [PaperDesk]: it asks for new candles only when one has ended, while the app is open or, when the owner
 * switched it on, while [keepRunning] holds the app in the background. The desk goes on with every candle that it
 * missed, so a pause of the phone changes no trade.
 */
class DeskController internal constructor(private val folder: File?, private val controller: AutonomousController) {
    /** The desk, or null until it is read from the storage. */
    var desk: PaperDesk? by mutableStateOf(null)
        private set
    /** Counts the changes of the desk, so that the screen follows them. */
    var revision by mutableIntStateOf(0)
        private set
    /** What the owner asked for and is not done yet, or null. */
    var working: String? by mutableStateOf(null)
        private set
    var message: String? by mutableStateOf(null)
        private set
    /** Why no candles are asked for now, or null. */
    var waiting: String? by mutableStateOf(null)
        private set
    /** Phone time of the last and of the next look at the market. */
    var lastLookMs: Long? by mutableStateOf(null)
        private set
    var nextLookMs: Long? by mutableStateOf(null)
        private set

    /** Asks Android to keep the app running, or ends that. Set by the app. False when Android did not allow it. Main thread. */
    @Volatile var keepRunning: (on: Boolean) -> Boolean = { true }

    /** True while candles are taken in. */
    @Volatile internal var busy = false
        private set
    private var visible = false
    /** Hears after every look when the app must be awake again. Null while nothing keeps the app running. */
    @Volatile private var alarm: ((atMs: Long?) -> Unit)? = null
    /** True while the app is kept running without being open. */
    val followed: Boolean get() = alarm != null
    @Volatile private var pausedUntilMs = 0L
    private var failures = 0
    private var timer: ScheduledFuture<*>? = null

    private fun pool(name: String) = ScheduledThreadPoolExecutor(1) { Thread(it, name).apply { isDaemon = true } }.apply { removeOnCancelPolicy = true }
    private val looks by lazy { pool("fot-paper-desk") }
    /** What the owner asks for never waits for the network of a look. */
    private val orders by lazy { pool("fot-paper-desk-owner") }
    private val opening = Any()
    @Volatile private var opened: PaperDesk? = null

    private fun open(): PaperDesk = opened ?: synchronized(opening) {
        opened ?: PaperDesk(folder).also { d -> opened = d; controller.publish { desk = d; revision++ } }
    }

    private val provider get() = controller.live.provider
    private fun now() = provider.exchangeNowMs()
    private fun phoneTime(exchangeMs: Long) = exchangeMs - (provider.clockOffsetMs ?: 0)

    /** What Android was asked for last, or null when it did not allow it. Main thread. */
    private var asked: Boolean? = null

    private fun changed(again: Boolean = false) = controller.publish {
        revision++
        val want = wantsBackground
        if (again || want != asked) asked = want.takeIf { runCatching { keepRunning(want) }.noted("Paper trading in the background").getOrDefault(false) }
    }

    /** True when the owner wants the desk to go on without the app and there is something to follow. */
    /** It trades by itself on paper. */
    val runs: Boolean get() = opened?.state?.let { !it.stopped && it.slots.isNotEmpty() } == true
    val wantsBackground: Boolean get() = opened?.state?.let { it.continuous && !it.stopped && it.slots.isNotEmpty() } == true

    // ------------------------------------------------------------------------------------------------ looks

    /** Main thread. */
    fun appVisible(on: Boolean) {
        visible = on
        looks.execute { open(); changed(again = on); look() }
    }

    /** Called by what keeps the app running. [alarm] hears on the main thread when to wake the phone; null ends it. */
    fun follow(alarm: ((atMs: Long?) -> Unit)?) {
        this.alarm = alarm
        if (alarm != null) wake()
    }

    /** Reads the desk and tells on the main thread whether it wants to run in the background. For the start of the phone. */
    fun whenOpen(then: (Boolean) -> Unit) = looks.execute { open(); controller.publish { then(wantsBackground) } }

    /** Looks for new candles when one has ended. [done] is called in any case. */
    fun wake(done: () -> Unit = {}) = looks.execute { try { look() } finally { done() } }

    /** Why the desk must not look now, or null. Also says when to look again, if time alone can change it. */
    private fun hold(d: PaperDesk): Pair<String?, Long?>? = when {
        d.state.slots.isEmpty() || d.state.stopped -> null to null
        !controller.live.settings.active -> LIVE_OFF to null
        controller.backups?.working != null -> "A backup is being saved or restored." to now() + RETRY_MS / 5
        !visible && d.state.onlyCharging && !controller.power.phone().charging -> "It goes on when the phone charges. This is your setting." to null
        now() < pausedUntilMs -> "The exchange asked for a pause." to pausedUntilMs
        else -> null
    }

    private fun look() {
        timer?.cancel(false)
        val d = open()
        val held = hold(d)
        var next = held?.second
        if (held == null) {
            // Nothing else may ask for the time while the app is closed, and the clock of the phone can be changed.
            provider.syncClock()
            if (d.behind(now())) round(d)
            val at = now()
            next = d.nextBarMs(at)?.plus(SETTLE_MS)
            if (d.behind(at)) {
                // A market that gives nothing is asked again soon and then less often. The others keep their time.
                next = minOf(next ?: Long.MAX_VALUE, maxOf(pausedUntilMs, at + (RETRY_MS shl failures.coerceAtMost(3))))
                failures++
            } else failures = 0
        }
        val nextPhone = next?.let(::phoneTime)
        val keeps = alarm
        controller.publish { waiting = held?.first; nextLookMs = nextPhone; revision++; keeps?.invoke(nextPhone) }
        if (next != null && (visible || keeps != null)) timer = looks.schedule({ look() }, (next - now()).coerceAtLeast(1_000), TimeUnit.MILLISECONDS)
    }

    private fun round(d: PaperDesk) {
        busy = true
        try {
            d.endContenders(::usable)
            // Now, because the orders of this moment pay what the book asks now.
            measure(d)
            d.round(now(), ::fetch, ::minutes)
            val at = phoneTime(now())
            controller.publish { lastLookMs = at }
        } catch (e: Exception) {
            controller.publish { message = "The desk could not take the new candles in: ${e.message ?: e.javaClass.simpleName}" }
        } finally { busy = false }
        changed()
    }

    private fun usable(versionId: String) = controller.versionStore.find(versionId)?.let(StrategyEvolution::testable) == true

    /** Asks the exchange, but not while it wants a pause. */
    private fun <T> ask(work: () -> ProviderResult<T>): ProviderResult<T> {
        if (now() < pausedUntilMs) return ProviderResult.Failure(BinanceSpotProvider.RATE_LIMITED, "The exchange asked for a pause.")
        val got = work()
        if (got is ProviderResult.Failure && got.code == BinanceSpotProvider.RATE_LIMITED) pausedUntilMs = now() + (got.retryAfterMs ?: RETRY_MS)
        return got
    }

    private fun fetch(series: DeskSeries, sinceMs: Long) = ask { controller.live.barsSince(LiveSeriesId(series.instrument, series.timeframe), sinceMs, PaperDesk.MAX_CATCH_UP) }

    private fun minutes(series: DeskSeries, bar: Candle): List<Candle>? = (ask { provider.inside(series.instrument, series.timeframe, bar) } as? ProviderResult.Success)?.value

    /** What an order as large as a slot pays now in every market of the desk. A market that does not answer is left out. */
    private fun measure(d: PaperDesk) = d.spreads.add(d.state.slots.map { it.series.instrument }.distinctBy { it.symbol }.mapNotNull { market ->
        val book = (ask { provider.book(market) } as? ProviderResult.Success)?.value ?: return@mapNotNull null
        DeskSpreads.measure(book, PaperDesk.SHARE)?.let { market.symbol to MeasuredSpread(book.timestampMs, it) }
    }.toMap())

    // ------------------------------------------------------------------------------------------------ the owner

    private fun order(what: String, work: (PaperDesk) -> String?) {
        if (working != null) return
        working = what
        message = null
        orders.execute {
            val said = runCatching { work(open()) }.getOrElse { "It did not work: ${it.message ?: it.javaClass.simpleName}" }
            controller.publish { working = null; message = said }
            changed()
            wake()
        }
    }

    /** Puts the simple rules into the free slots. */
    fun fillWithObservers() = order("Observers are being added.") { d ->
        val problems = LinkedHashSet<String>()
        var added = 0
        for (o in DeskObservers.missing(d.state.slots)) {
            if (d.freeSlot() == null) break
            val problem = put(d, SlotKind.OBSERVER, o.rule, o.rule.name, o.symbol, o.timeframe, null, null)
            if (problem == null) added++ else problems += problem
        }
        (listOf("$added ${if (added == 1) "observer" else "observers"} added.") + problems).joinToString(" ")
    }

    /** The versions that can take a slot as a contender. */
    fun contenders(): List<StrategyVersionRecord> {
        val taken = desk?.state?.slots.orEmpty().mapNotNull { it.versionId }.toSet()
        return controller.versionStore.all().filter { StrategyEvolution.isRule(it) && StrategyEvolution.testable(it) && it.versionId !in taken }
    }

    fun addContender(version: StrategyVersionRecord) = order("${version.name} is being added.") { d ->
        val market = StrategyEvolution.market(version)
        when {
            market == null -> "The market of this rule is not known."
            !usable(version.versionId) -> "This version is not in use and not a candidate."
            else -> put(d, SlotKind.CONTENDER, version.definition, version.name, market.first, market.second, version.versionId, StrategyEvolution.management(version).maxBarsInTrade)
                ?: "${version.name} trades on paper from the next candle on."
        }
    }

    /** Network. */
    private fun put(d: PaperDesk, kind: SlotKind, rule: com.fot.core.strategy.model.StrategyDefinition, name: String, symbol: String, timeframe: Timeframe, versionId: String?, maxBars: Int?): String? {
        if (!controller.live.settings.active) return LIVE_OFF
        val instrument: Instrument = when (val got = provider.lookup(symbol)) {
            is ProviderResult.Success -> got.value
            is ProviderResult.Failure -> return "$symbol: ${got.message}"
        }
        val series = DeskSeries(instrument, timeframe)
        val plan = SlotPlan(kind, name, rule, series, LiveSources.assumedCosts(instrument), maxBars, versionId)
        d.obstacle(plan)?.let { return it }
        return when (val got = controller.live.lastBars(instrument, timeframe, PaperDesk.WARM_UP - 1, null)) {
            is ProviderResult.Success -> d.add(plan, got.value, now())
            is ProviderResult.Failure -> "${series.label}: ${got.message}"
        }
    }

    /** Waits for what the owner asked for before. Not for the main thread. */
    private fun <T> after(work: (PaperDesk) -> T): T = orders.submit(java.util.concurrent.Callable { work(open()) }).get()

    /** The researcher gives [version] a slot, and an observer makes room when none is free. Returns why it must wait, or null. Network. */
    fun place(version: StrategyVersionRecord): String? = after { d ->
        val market = StrategyEvolution.market(version)
        when {
            d.state.slots.any { it.versionId == version.versionId } -> null
            d.state.stopped -> "The paper desk is stopped."
            !controller.live.settings.active -> LIVE_OFF
            market == null -> "The market of this rule is not known."
            else -> room(d, market.first) ?: put(d, SlotKind.CONTENDER, version.definition, version.name, market.first, market.second, version.versionId, StrategyEvolution.management(version).maxBarsInTrade)
        }
    }.also { changed(); wake() }

    private fun room(d: PaperDesk, symbol: String): String? {
        if (d.freeSlot() != null) return null
        d.state.slots.firstOrNull { it.ending != null }?.let { return "Slot ${it.number} is free when its open trade is closed." }
        val goes = DeskObservers.leaves(d.state.slots, symbol) ?: return "All ${PaperDesk.SLOTS} slots hold contenders."
        d.remove(goes.id, "It makes room for a contender")
        return if (d.freeSlot() != null) null else "Slot ${goes.number} is free when its open trade is closed."
    }

    /** Contenders that lose more than luck explains. */
    fun losing(): Set<String> = after { d -> d.board().scores.filter { it.slot.ending == null && it.verdict == DeskVerdict.LOSES }.mapNotNullTo(HashSet()) { it.slot.versionId } }

    fun endVersion(versionId: String, why: String) {
        after { d -> d.state.slots.filter { it.versionId == versionId && it.ending == null }.forEach { d.remove(it.id, why) } }
        changed()
    }

    fun remove(slot: DeskSlot) = order("${slot.name} is being ended.") { d ->
        d.remove(slot.id)
        if (d.state.slots.any { it.id == slot.id }) "Its open trade is closed at the next open. Then the slot is free." else "Slot ${slot.number} is free."
    }

    /** One press for everything that runs by itself: the desk, its background work, the campaign, the watched engines, the researcher, a research mission, every test, a task of Master AI and the session of the chart. */
    fun stopEverything() {
        controller.campaigns.stop()
        controller.researcher.switch(false)
        controller.pauseMission()
        controller.exams.stop(); controller.scans.stop(); controller.rules.stop(); controller.formulas.stop(); controller.patterns.stop()
        controller.chat.tasks.pause()
        message = null
        orders.execute {
            val d = open()
            d.stop(now())
            if (controller.paperEngine?.paused == false) controller.paperPause()
            controller.publish { message = "Everything is stopped, also the autopilot and the researcher. When you start the desk again, it checks the stop and target of its open trades for the time between."; waiting = null; nextLookMs = null }
            changed()
            wake()
        }
    }

    fun start() = order("The desk starts.") { it.start(now()); null }
    fun startNewPeak() = order("The desk starts again.") { it.startNewPeak(now()); null }
    fun setContinuous(on: Boolean) = order("Your choice is being saved.") { it.settings(continuous = on); null }
    fun setOnlyCharging(on: Boolean) = order("Your choice is being saved.") { it.settings(onlyCharging = on); null }

    /** What the desk says about [versionId] as a contender. */
    fun evidence(versionId: String): DeskEvidence = DeskEvidence(opened?.trades().orEmpty().filter { it.versionId == versionId })

    /** One line for the notification. */
    fun line(): String {
        val s = opened?.state ?: return "The paper desk starts."
        val open = s.slots.count { it.session.position != null }
        return "${s.slots.size} of ${PaperDesk.SLOTS} slots · $open open ${if (open == 1) "trade" else "trades"}"
    }

    companion object {
        /** The exchange needs a moment to finish a candle. */
        const val SETTLE_MS = 3_000L
        const val RETRY_MS = 5 * 60_000L
        private const val LIVE_OFF = "Live prices of Binance are off. Switch them on in Settings."
    }
}
