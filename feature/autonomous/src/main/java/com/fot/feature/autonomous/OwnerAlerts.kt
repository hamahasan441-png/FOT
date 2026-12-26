package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.common.noted
import com.fot.core.marketdata.ProviderResult
import com.fot.core.marketdata.VolumeSemantics
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.p23.desk.DeskSeries
import com.fot.core.p23.marketdata.live.LiveSeriesId
import com.fot.core.p23.marketdata.live.LiveSources
import com.fot.core.p23.omega.chart.AlertRules
import com.fot.core.p23.omega.chart.ReadMarket
import com.fot.core.charts.template.ReadingMode
import com.fot.core.p23.omega.chart.ReadingRequest
import com.fot.core.p23.omega.chart.WatchedMarket
import com.fot.core.p23.omega.engine.SignalRecord
import com.fot.core.p23.omega.exam.ExamWords
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

enum class AlertKind { SIGNAL, MISSION }

/** One message of the phone. The same [id] never makes a second one. */
class OwnerAlert(val kind: AlertKind, val id: String, val title: String, val text: String, val symbol: String = "", val timeframe: String = "")

/**
 * Tells the owner of new confirmed signals and finished missions while the app is closed. While a market is on the chart, the
 * chart itself marks a new signal, and the saved signals are shared, so nothing is told twice.
 */
class OwnerAlerts internal constructor(file: File?, private val controller: AutonomousController) {
    private val store = file?.let { P23JsonStore(it, AlertRules.serializer()) }
    var rules: AlertRules by mutableStateOf((store?.load() as? StoreLoadResult.Loaded)?.value ?: AlertRules())
        private set
    var message: String? by mutableStateOf(null)
        private set

    /** Shows one message of the phone. The app sets it. False when Android does not show it. */
    @Volatile var post: (OwnerAlert) -> Boolean = { false }
    /** Asks Android to call [look] from time to time, or ends that. The app sets it. */
    @Volatile var schedule: (on: Boolean) -> Unit = {}
    @Volatile private var visible = false

    /** A message that the owner tapped. The app shows the chart and calls [opened]. */
    var tapped: Boolean by mutableStateOf(false)
        private set

    private val looks by lazy { Executors.newSingleThreadExecutor { Thread(it, "fot-alerts").apply { isDaemon = true } } }

    /** Main thread. */
    fun appVisible(on: Boolean) { visible = on }

    private fun change(next: AlertRules): Boolean {
        val before = rules.watched.isNotEmpty()
        rules = next
        val saved = store?.save(next) ?: true
        message = if (saved) null else "This choice could not be saved. It counts until the app ends."
        if (next.watched.isNotEmpty() != before) schedule(next.watched.isNotEmpty())
        return saved
    }

    /** A new start of the app, also after a restore on another phone. */
    fun appStarted() { if (rules.watched.isNotEmpty()) schedule(true) }

    fun tellMissions(on: Boolean) = change(rules.copy(missions = on))

    /** The live market on the chart when it can be watched, or null. */
    internal fun offered(): DeskSeries? = controller.terminal.liveOnChart()?.let { DeskSeries(it.instrument, it.timeframe) }
        ?.takeIf { s -> s.timeframe.minutes >= MIN_MINUTES && rules.watched.size < MAX_WATCHED && rules.watched.none { it.series.same(s) } }

    fun watch(series: DeskSeries) { if (rules.watched.size < MAX_WATCHED && rules.watched.none { it.series.same(series) }) change(rules.copy(watched = rules.watched + WatchedMarket(series))) }
    fun forget(series: DeskSeries) { change(rules.copy(watched = rules.watched.filterNot { it.series.same(series) })) }

    /** Reads every watched market that has a new finished bar. [done] is called in any case. Any thread. */
    fun look(done: () -> Unit = {}) = looks.execute {
        try {
            if (controller.backups?.working == null) HashMap<String, Long?>().let { times -> controller.onMain { rules.watched }.forEach { read(it, times) } }
        } finally { done() }
    }

    /** [times] keeps the time of each source, so that one look asks for it once. */
    private fun read(w: WatchedMarket, times: MutableMap<String, Long?>) {
        val s = w.series
        // The clock of the phone can be wrong or changed, and nothing else asks for the time while the app is closed.
        val now = times.getOrPut(LiveSources.identity(s.instrument).feedId) { runCatching { controller.live.askedNow(s.instrument) }.noted("Time of the market").getOrNull() }
            ?: return note(s, w.readUntilMs, "The market is switched off or did not answer.")
        if (now < w.readUntilMs + s.stepMs + SETTLE_MS) return
        val bars = when (val got = runCatching { controller.live.barsSince(LiveSeriesId(s.instrument, s.timeframe), (now / s.stepMs - BARS + 1) * s.stepMs, BARS) }
            .getOrElse { ProviderResult.Failure("NO_ANSWER", "The market did not answer: ${it.javaClass.simpleName}.") }) {
            is ProviderResult.Failure -> return note(s, w.readUntilMs, got.message)
            is ProviderResult.Success -> got.value
        }
        val until = bars.lastOrNull()?.let { it.openTimeEpochMs + s.stepMs } ?: return note(s, w.readUntilMs, "The market gave no bars.")
        if (until <= w.readUntilMs) return
        val from = LiveSources.identity(s.instrument)
        val series = MarketSeries(s.instrument.id.value, s.timeframe, bars, from.feedId, from.displayName, isSynthetic = false,
            volumeSemantics = (if (LiveSources.isJForex(s.instrument)) VolumeSemantics.QUOTED else VolumeSemantics.CENTRALIZED_EXCHANGE).label)
        val answered = CountDownLatch(1)
        controller.terminal.readings.reader.watch(ReadingRequest(series, maxOf(now, until), live = true)) { new ->
            new?.let { post(signal(it, s, ExamWords.standing(controller.p23Facade.exams.judge(ReadMarket(it.symbol, it.timeframe, it.feedId)), it.rules))) }
            answered.countDown()
        }
        // Without an answer the bar is read again at the next look.
        if (answered.await(READ_MS, TimeUnit.MILLISECONDS)) note(s, until, "")
    }

    private fun note(series: DeskSeries, until: Long, problem: String) = controller.onMain {
        val next = rules.copy(watched = rules.watched.map { if (it.series.same(series)) it.copy(readUntilMs = until, problem = problem) else it })
        if (next != rules) change(next)
    }

    /** Main thread. Told by the controller when a mission has ended. */
    fun missionEnded(m: ResearchMission) {
        if (!rules.missions || visible || !m.state.finished || m.state == MissionState.CANCELLED) return
        post(OwnerAlert(AlertKind.MISSION, m.id, "Research has ended: ${m.state.label}", m.goal.text.ifBlank { m.goal.market }.take(120)))
    }

    /** The owner tapped a message. Opens the market of a signal with the signal chosen. Main thread. */
    fun open(kind: AlertKind, id: String, symbol: String, timeframe: String) {
        if (kind != AlertKind.SIGNAL) return
        val bar = Timeframe.entries.firstOrNull { it.label == timeframe } ?: return
        // The message can be older than the settings, and any app can send one that looks the same.
        val market = controller.terminal.liveSettings.instruments.firstOrNull { it.id.value == symbol } ?: return
        controller.live.openOnChart(market.id.value)
        controller.terminal.updateActivePane(timeframeLabel = bar.label)
        controller.terminal.readings.apply { if (mode == ReadingMode.OFF) toggle(); show(id) }
        tapped = true
    }

    fun opened() { tapped = false }

    companion object {
        /** Android wakes a closed app every 15 minutes at most. */
        const val MIN_MINUTES = 15
        const val MAX_WATCHED = 5
        /** As many as the engines use on the chart, so both read the same. */
        internal const val BARS = 2_000
        private const val SETTLE_MS = 3_000L
        private const val READ_MS = 60_000L

        private fun DeskSeries.same(o: DeskSeries) = instrument.id == o.instrument.id && timeframe == o.timeframe

        internal fun signal(r: SignalRecord, s: DeskSeries, standing: ExamWords.Standing): OwnerAlert {
            fun price(v: Double) = String.format(java.util.Locale.ROOT, "%.${s.instrument.pricePrecision}f", v)
            return OwnerAlert(AlertKind.SIGNAL, r.id, "${if (r.side == Direction.LONG) "BUY" else "SELL"} reading: ${s.label}",
                "Price ${price(r.price)}, stop ${price(r.stop)}, target ${price(r.target)}. Made by fixed rules, ${standing.short} on the past of this market. Not a forecast and not advice.", r.symbol, r.timeframe)
        }
    }
}
