package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.charts.drawing.DrawingAnchor
import com.fot.core.charts.drawing.DrawingObject
import com.fot.core.charts.drawing.DrawingStyle
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.common.noted
import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.Candle
import com.fot.core.model.Instrument
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.live.LiveSeriesId
import com.fot.core.p23.marketdata.live.LiveSeriesState
import com.fot.core.p23.marketdata.live.LiveSources
import com.fot.core.p23.quant.scenario.FiledForecast
import com.fot.core.p23.quant.scenario.FollowedMarket
import com.fot.core.p23.quant.scenario.ForecastLedger
import com.fot.core.p23.quant.scenario.ScenarioAnswer
import com.fot.core.p23.quant.scenario.ScenarioDesk
import com.fot.core.p23.quant.scenario.ScenarioWords
import com.fot.core.p23.quant.scenario.TrackRecord
import java.util.concurrent.Executors

/** What may come next on the chart, and the record of what was said before. */
class ScenarioResearch internal constructor(private val controller: AutonomousController, private val nowMs: () -> Long) {
    class Shown(val symbol: String, val timeframe: Timeframe, val answer: ScenarioAnswer)

    var result: Shown? by mutableStateOf(null)
        private set
    var tracks: List<TrackRecord> by mutableStateOf(emptyList())
        private set
    var recent: List<FiledForecast> by mutableStateOf(emptyList())
        private set
    var followed: List<FollowedMarket> by mutableStateOf(emptyList())
        private set
    /** Why the record is not complete, or null. */
    var problem: String? by mutableStateOf(null)
        private set
    private val job = ResearchJob(controller, "fot-scenarios")
    val working: Boolean get() = job.working != null
    val note: String? get() = job.note?.second
    private val desk: ScenarioDesk get() = controller.p23Facade.scenarios
    private val ledger: ForecastLedger get() = desk.ledger
    /** Its own thread, because it waits for the exchange and paper trading must not wait with it. */
    private val worker by lazy { Executors.newSingleThreadExecutor { task -> Thread(task, "fot-forecasts").apply { isDaemon = true } } }
    private fun background(work: () -> Unit) = worker.execute { runCatching(work).noted("Forecasts in the background") }

    fun run(ahead: Int) {
        if (working) return
        result = null
        val series = controller.activeSeries()
        job.run("scenarios", readsHistory = false) {
            val answer = desk.ask(series, ahead, history = ::history)
            controller.publish { result = Shown(series.symbol, series.timeframe, answer) }
            read()
            if (answer.filed) "Written into the record. Later bars will judge it." else "Not written into the record. ${answer.notFiled}"
        }
    }

    // ------------------------------------------------------------------ the chart

    /** Draws the two prices up to the end of the time ahead. Returns why that is not possible, or null. */
    fun showOnChart(): String? {
        val shown = result ?: return "There is nothing to show yet."
        val series = controller.activeSeries()
        if (series.symbol != shown.symbol || series.timeframe != shown.timeframe) return "The chart shows ${series.symbol} ${series.timeframe.label} now. Weigh it again for this market."
        val pane = controller.terminal.state.activePaneIndex
        controller.terminal.drawingObjects(pane).filter { it.id.startsWith(PREFIX) }.forEach { controller.terminal.deleteDrawing(pane, it.id) }
        val r = shown.answer.reading
        val end = r.lastBarMs + r.question.ahead * shown.timeframe.minutes * 60_000L
        fun line(name: String, price: Double, chance: Double, usual: Double) = controller.terminal.addDrawing(pane, DrawingObject(
            id = "$PREFIX${name}_${shown.symbol}_${shown.timeframe.label}", tool = DrawingTool.PATH, anchors = listOf(DrawingAnchor(r.lastBarMs, price), DrawingAnchor(end, price)),
            label = "$name first ${if (shown.answer.knows) "${ScenarioWords.percent(chance)}, " else ""}usual ${ScenarioWords.percent(usual)}. Not observed",
            style = DrawingStyle(colorToken = "unknown", lineWidth = 1.5f, dashed = true), createdAtEpochMs = nowMs(), updatedAtEpochMs = nowMs(), symbol = shown.symbol))
        val drawn = line("Up", r.question.up, r.chances.up, r.usual.up) and line("Down", r.question.down, r.chances.down, r.usual.down)
        return if (drawn) null else "The chart did not take the drawing."
    }

    // ------------------------------------------------------------------ the record

    /** Reads the record for the screen. */
    private fun read() {
        val all = ledger.all()
        val (t, f, p) = Triple(ledger.tracks(), ledger.followed(), ledger.problem)
        controller.publish { tracks = t; recent = all.takeLast(RECENT).asReversed(); followed = f; problem = p }
    }

    /** Asks the sources for the bars that open forecasts wait for, and reads the record. */
    fun refresh() = background { settleDue(); read() }

    /** The live market on the chart, or null. */
    fun market(): LiveSeriesId? = controller.terminal.liveOnChart()

    fun followsChart(): FollowedMarket? = market()?.let { m -> followed.firstOrNull { it.symbol == m.instrument.id.value && it.timeframe == m.timeframe.label } }

    /** While a market is on a chart, FOT files a forecast for it as soon as the one before is answered. */
    fun follow(ahead: Int?) {
        val m = market() ?: return
        val series = controller.activeSeries()
        background {
            if (ahead == null) ledger.unfollow(m.instrument.id.value, m.timeframe.label) else ledger.follow(FollowedMarket(m.instrument.id.value, m.timeframe.label, ahead))
            next(series)
            read()
        }
    }

    private val seen = HashMap<LiveSeriesId, Long>()

    /** New live bars: they answer open forecasts, and a followed market gets its next one. Main thread. */
    internal fun received(states: List<LiveSeriesState>) {
        for (state in states) {
            val last = state.snapshot.candles.lastOrNull()?.openTimeEpochMs ?: continue
            if (seen.put(state.id, last) != last) background { next(controller.orchestrator.buildMarketSeries(state.snapshot)) }
        }
    }

    private fun next(series: MarketSeries) {
        fun mine() = ledger.all().filter { it.open && it.symbol == series.symbol && it.timeframe == series.timeframe.label && it.feedId == series.feedId }
        val answered = if (mine().isEmpty()) 0 else ledger.settle(series.symbol, series.timeframe.label, series.feedId, series.candles)
        val follows = ledger.followed().firstOrNull { it.symbol == series.symbol && it.timeframe == series.timeframe.label }
        // Its bars may be older than those of the chart.
        if (follows != null && ledger.due().any { it in mine() }) settleDue()
        val filed = follows != null && mine().none { it.author == ForecastLedger.FOT } && runCatching { desk.ask(series, follows.ahead, history = ::history).filed }.getOrDefault(false)
        if (answered > 0 || filed) read()
    }

    /** Fetches the bars of forecasts whose time is over. A market that cannot be reached waits. */
    private fun settleDue() {
        val tried = HashSet<String>()
        while (true) {
            val f = ledger.due().firstOrNull { it.id !in tried } ?: return
            tried += f.id
            val timeframe = Timeframe.entries.firstOrNull { it.label == f.timeframe } ?: continue
            val instrument = instrument(f.symbol, f.feedId) ?: continue
            // One page holds the start and, when bars are missing, enough bars after the planned end.
            val until = minOf(nowMs(), f.endsAtMs + SPARE_BARS * f.stepMs)
            val bars = (controller.live.lastBars(instrument, timeframe, LiveSources.MAX_LIMIT, until) as? ProviderResult.Success)?.value ?: continue
            ledger.settle(f.symbol, f.timeframe, f.feedId, bars)
        }
    }

    // ------------------------------------------------------------------ history

    private fun instrument(symbol: String, feedId: String): Instrument? =
        controller.terminal.instruments.firstOrNull { it.id.value == symbol && LiveSources.identity(it).feedId == feedId }

    /** The last history that was read, so that the next question about the same market needs no download. */
    private var kept: Pair<String, List<Candle>>? = null

    /** At least [count] closed bars up to the end of [series], when its source has them. Never on the main thread. */
    @Synchronized
    internal fun history(series: MarketSeries, count: Int): List<Candle> {
        if (series.isSynthetic || series.datasetId != null || series.candles.isEmpty()) return series.candles
        val instrument = instrument(series.symbol, series.feedId) ?: return series.candles
        val key = "${series.feedId}|${series.symbol}|${series.timeframe.name}"
        val first = series.candles.first().openTimeEpochMs
        val step = series.timeframe.minutes * 60_000L
        // Kept bars help only when nothing is missing between them and the chart.
        val old = kept?.takeIf { it.first == key }?.second?.takeIf { it.last().openTimeEpochMs >= first - step }?.filter { it.openTimeEpochMs < first }.orEmpty()
        var bars = old + series.candles
        while (bars.size < count) {
            val page = (controller.live.lastBars(instrument, series.timeframe, LiveSources.MAX_LIMIT, bars.first().openTimeEpochMs) as? ProviderResult.Success)?.value
                ?.filter { it.openTimeEpochMs < bars.first().openTimeEpochMs }.orEmpty()
            if (page.isEmpty()) break
            bars = page + bars
        }
        kept = key to bars
        return bars
    }

    companion object {
        /** IDs of the two lines on the chart. */
        const val PREFIX = "scenario_"
        private const val RECENT = 6
        private const val SPARE_BARS = 300
    }
}
