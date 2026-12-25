package com.fot.feature.autonomous

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.marketdata.MarketDataService
import com.fot.core.marketdata.ProviderResult
import com.fot.core.marketdata.VolumeSemantics
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.AgentChart
import com.fot.core.p23.agent.ChartControl
import com.fot.core.p23.agent.ChartDrawingTools
import com.fot.core.p23.agent.ChartLook
import com.fot.core.p23.agent.ChartMarket
import com.fot.core.p23.agent.ToolExecutionScope
import com.fot.core.p23.agent.UndoneLook
import com.fot.core.p23.agent.loop.WorldFact
import com.fot.core.p23.marketdata.catalog.ChartDataset
import com.fot.core.p23.marketdata.catalog.ChartDatasets
import com.fot.core.p23.marketdata.live.LiveSources

/**
 * The chart of the owner in the hands of Master AI. It uses the same functions as a tap of the owner, on the main
 * thread and in one piece. When a call fails, the chart shows again what it showed before.
 */
internal class TerminalChartControl(private val controller: AutonomousController) : ChartControl {
    private val terminal get() = controller.terminal

    /** One change by Master AI: how to go back, and what the chart showed right after it. */
    private class Change(val what: String, val back: () -> Unit, val screen: UnifiedTerminalWorkspace?, val after: List<Any?>)
    /** The newest is the last. Only the main thread uses it. It holds loaded bars, so it is short. */
    private val changes = ArrayDeque<Change>()

    /** Everything that a call can change, apart from the zoom. When it differs, the owner made another choice. */
    private fun look(): List<Any?> = terminal.state.activePane().let { p -> listOf(p.instrumentId, p.timeframeLabel, p.indicators, terminal.layers, terminal.state.templateId, terminal.state.replayAsOfMs, controller.institutional?.unifiedWorkspace) }

    private fun changed(what: String, back: () -> Unit, screen: UnifiedTerminalWorkspace?) {
        changes.addLast(Change(what, back, screen, look()))
        if (changes.size > MAX_CHANGES) changes.removeFirst()
    }

    override fun undo(): UndoneLook {
        val scope = scope()
        val (done, now) = scope.mutate {
            controller.onMain {
                val last = changes.lastOrNull() ?: error("There is no change of Master AI that can be taken back.")
                if (look() != last.after) { changes.clear(); error("The owner changed the chart since then, so nothing was taken back.") }
                changes.removeLast()
                last.back()
                last.screen?.let { controller.institutional?.selectUnifiedWorkspace(it) }
                controller.viewChanged()
                last to terminal.state.let { it.activePane().instrumentId to (it.replayAsOfMs ?: 0L) }
            }
        }
        awaitBars(scope, now.first)
        return scope.mutate { controller.onMain { UndoneLook(done.what, settle(now.first, now.second), changes.size) } }
    }

    /** The owner opened another chart during a call. That choice stays. */
    private class Overtaken : IllegalStateException("The owner changed the chart during the call.")

    override fun markets(): List<ChartMarket> {
        val live = controller.onMain { terminal.liveSettings }
        return SyntheticFixtures.instruments.map { ChartMarket(it.id.value, it.symbol, "built-in demo prices", listed = true) } +
            live.instruments.map { ChartMarket(it.id.value, it.displayName, if (live.activeFor(it)) "live from ${LiveSources.identity(it).displayName}" else "live, but the owner switched live data off") } +
            controller.datasetCatalog?.list().orEmpty().mapNotNull { m ->
                m.resolution.timeframe?.let { ChartMarket(m.datasetId, "${m.instrument} ${it.label}, ${m.source}", "imported bars, ${day(m.timeRangeUtc.firstEventMs)} to ${day(m.timeRangeUtc.lastEventMs)}", datasetId = m.datasetId) }
            }
    }

    override fun open(market: ChartMarket?, timeframe: Timeframe?, asOfMs: Long?): AgentChart {
        val scope = scope()
        val (pane, replay) = controller.onMain { terminal.state.activePane() to (asOfMs ?: terminal.state.replayAsOfMs ?: 0L) }
        val datasetId = if (market == null) ChartDatasets.datasetId(pane.instrumentId) else market.datasetId
        // The file is read before anything changes. Another time can need another part of it.
        val dataset = if (datasetId == null || market == null && asOfMs == null) null else read(datasetId, replay)
        val id = market?.let { it.datasetId?.let(ChartDatasets::instrumentId) ?: it.key } ?: pane.instrumentId
        // The bar size stays when the market has it. A dataset has no bars below its own size.
        val frame = timeframe ?: pane.timeframe().takeIf { dataset == null || dataset.at(it).candles.isNotEmpty() } ?: dataset!!.series.timeframe
        val (back, screen) = controller.onMain { terminal.keepView() to controller.institutional?.unifiedWorkspace }
        try {
            scope.mutate {
                controller.onMain {
                    if (dataset != null) terminal.publishDataset(dataset, open = true) else if (replay == 0L) terminal.exitReplay()
                    terminal.updateActivePane(instrumentId = id, timeframeLabel = frame.label)
                    if (terminal.isLive()) {
                        if (!terminal.liveSettings.activeFor(terminal.instrumentFor(terminal.state.activePane()))) error("Live data is switched off, so ${terminal.instrumentFor(terminal.state.activePane()).displayName} has no bars. Only the owner can switch it on.")
                        controller.live.follow(terminal.liveWanted())
                    }
                }
            }
            awaitBars(scope, id)
            return scope.mutate { controller.onMain { settle(id, replay).also { changed("the opening of ${it.series.symbol} ${it.series.timeframe.label}", back, screen) } } }
        } catch (e: Exception) {
            if (e !is Overtaken) controller.publish { back(); controller.viewChanged() }
            throw e
        }
    }

    override fun bars(market: ChartMarket, timeframe: Timeframe, count: Int, asOfMs: Long): MarketSeries {
        val until = asOfMs.takeIf { it > 0L }
        market.datasetId?.let { id ->
            return when (val got = controller.readChartDataset(id, until)) {
                is ProviderResult.Success -> got.value.at(timeframe).let { s -> if (s.candles.isEmpty()) error(s.sourceLabel) else got.value.series.copy(timeframe = timeframe, candles = s.candles) }
                is ProviderResult.Failure -> error(got.message)
            }
        }
        val live = controller.onMain { terminal.liveSettings.instruments.firstOrNull { it.id.value == market.key } }
            ?: return controller.onMain { controller.orchestrator.buildMarketSeries(terminal.snapshotFor(terminal.state.activePane().copy(instrumentId = market.key, timeframeLabel = timeframe.label))) }
        return when (val got = controller.live.lastBars(live, timeframe, count, until)) {
            is ProviderResult.Success -> MarketSeries(live.id.value, timeframe, got.value, LiveSources.identity(live).feedId, LiveSources.identity(live).displayName, isSynthetic = false,
                volumeSemantics = (if (LiveSources.isJForex(live)) VolumeSemantics.QUOTED else VolumeSemantics.CENTRALIZED_EXCHANGE).label)
            is ProviderResult.Failure -> error(got.message)
        }
    }

    private fun read(datasetId: String, replay: Long): ChartDataset {
        controller.datasetCatalog?.get(datasetId)?.let { m -> m.resolution.timeframe?.let { inside(replay, m.timeRangeUtc.firstEventMs, m.timeRangeUtc.lastEventMs, it.minutes * 60_000L) } }
        return when (val got = controller.readChartDataset(datasetId, replay.takeIf { it > 0L })) {
            is ProviderResult.Success -> got.value
            is ProviderResult.Failure -> error(got.message)
        }
    }

    /** A replay needs a bar that had ended by then and one that ended later. */
    private fun inside(replay: Long, firstMs: Long, lastMs: Long, step: Long) {
        if (replay > 0L && replay !in firstMs + step until lastMs + step)
            error("There is no replay at ${time(replay)} here: the first bar ended at ${time(firstMs + step)} and the last one at ${time(lastMs + step)}. Give another asOf, or latest.")
    }

    /** Only a live market has to wait for its bars. */
    private fun awaitBars(scope: ToolExecutionScope, id: String) {
        val end = System.nanoTime() + WAIT_MS * 1_000_000L
        while (controller.onMain { terminal.isLive() && terminal.allCandles(shown(id)).isEmpty() }) {
            scope.requireActive()
            if (System.nanoTime() > end) error("No bars came within ${WAIT_MS / 1000} seconds. " + controller.onMain { terminal.liveStateFor(shown(id))?.problem.orEmpty() })
            Thread.sleep(100)
        }
    }

    private fun shown(id: String) = terminal.state.activePane().also { if (it.instrumentId != id) throw Overtaken() }

    private fun settle(id: String, replay: Long): AgentChart {
        val pane = shown(id)
        val bars = terminal.allCandles(pane)
        if (bars.isEmpty()) error(terminal.snapshotFor(pane).sourceLabel)
        inside(replay, bars.first().openTimeEpochMs, bars.last().openTimeEpochMs, terminal.barMs(pane))
        if (replay > 0L) terminal.replayUntil(replay)
        return AgentChart(controller.activeSeries(), terminal.state.replayAsOfMs ?: 0L)
    }

    override val views: List<String> get() = if (controller.institutional == null) emptyList() else ChartControl.VIEWS

    override fun templates(): List<String> = controller.onMain { terminal.templates().map { it.id } }

    override fun show(look: ChartLook): Map<String, String> = scope().mutate {
        controller.onMain {
            val back = terminal.keepView()
            val screen = controller.institutional?.unifiedWorkspace
            try {
                look.template?.let { id ->
                    val pane = terminal.state.activePane()
                    if (!terminal.applyTemplateById(id)) error("There is no template $id.")
                    // A template names a market and a bar size of its own.
                    terminal.updateActivePane(instrumentId = pane.instrumentId, timeframeLabel = pane.timeframeLabel)
                }
                look.view?.let(::screen)
                look.show.filterNot(terminal::isLayerVisible).forEach(terminal::toggleLayer)
                look.hide.filter(terminal::isLayerVisible).forEach(terminal::toggleLayer)
                terminal.changeIndicators(look.add, look.remove)?.let { error(it) }
                val index = terminal.state.activePaneIndex
                val pane = terminal.state.activePane()
                val bars = terminal.candlesFor(index, pane)
                val step = terminal.barMs(pane)
                if (look.fromMs != null && !terminal.showPeriod(look.fromMs!!, look.toMs ?: bars.lastOrNull()?.openTimeEpochMs ?: 0L))
                    error(if (bars.isEmpty()) "The chart has no bars." else "The chart has no bars in that period. It has ${time(bars.first().openTimeEpochMs)} to ${time(bars.last().openTimeEpochMs + step)}.")
                val port = terminal.viewportFor(index, pane, bars.size)
                val inView = bars.drop(port.firstVisibleIndex).take(port.visibleCount)
                mapOf(
                    "inView" to if (inView.isEmpty()) "no bars" else "${inView.size} bars, ${time(inView.first().openTimeEpochMs)} to ${time(inView.last().openTimeEpochMs + step)}",
                    "layers" to ChartControl.LAYERS.filter(terminal::isLayerVisible).joinToString(),
                    "indicators" to pane.indicators.filter { it.visible }.joinToString { it.label.ifEmpty { it.indicatorId } }.ifEmpty { "none" },
                    "view" to (controller.institutional?.unifiedWorkspace?.name ?: ChartControl.VIEWS.first()),
                    "template" to terminal.state.templateId,
                ).also { changed("what the chart shows", back, screen) }
            } catch (e: IllegalStateException) {
                back()
                screen?.let { controller.institutional?.selectUnifiedWorkspace(it) }
                throw e
            }
        }
    }

    /** What is on the screen besides the bars. Main thread. */
    fun facts(drawings: Boolean): List<WorldFact> {
        val index = terminal.state.activePaneIndex
        val pane = terminal.state.activePane()
        val at = terminal.candlesFor(index, pane).lastIndex
        val lines = pane.indicators.filter { it.visible }.take(MAX_LINES).map { i ->
            // The lines are calculated once for all bars. A replay reads them at its last visible bar.
            val values = terminal.indicatorResult(pane, i)?.outputs?.joinToString(", ") { "${it.key} ${it.values.getOrNull(at)?.let(::number) ?: "not known yet"}" }
            i.indicatorId + (if (i.params.isEmpty()) "" else i.params.entries.joinToString(", ", " (", ")") { "${it.key} ${number(it.value)}" }) + ": " + (values ?: "no values")
        }
        val own = terminal.drawingObjects(index).filterNot { it.id.startsWith(ChartDrawingTools.PREFIX) }
        return listOf(
            WorldFact("Indicators on the chart", lines.joinToString("; ").ifEmpty { "none" }, "chart of the owner"),
            WorldFact("Layers on the chart", ChartControl.LAYERS.filter(terminal::isLayerVisible).joinToString(), "chart of the owner"),
            WorldFact("Drawings of the owner", if (own.isEmpty()) "none" else if (!drawings) "${own.size}" else own.take(MAX_LINES).joinToString("; ") { d -> d.tool.name + " at " + d.anchors.joinToString(" to ") { number(it.price) } + if (d.label.isBlank()) "" else " \"${d.label.take(60)}\"" },
                "chart of the owner", if (own.isEmpty()) "" else if (drawings) "Ideas of the owner, no evidence." else "The owner did not allow the model to read them."),
        )
    }

    private fun number(x: Double) = "%.6g".format(java.util.Locale.ROOT, x).let { if ('.' in it && 'e' !in it) it.trimEnd('0').trimEnd('.') else it }

    private fun screen(name: String) {
        val stage = controller.institutional ?: error("The screens around the chart are not connected.")
        stage.selectUnifiedWorkspace(UnifiedTerminalWorkspace.byName(name) ?: error("There is no view $name."))
    }

    /** What the owner sees now, as a text for [bringBack]. */
    fun keep(): String = controller.onMain { "${controller.institutional?.unifiedWorkspace?.name.orEmpty()}\n${terminal.viewText()}" }

    /** Main thread. False when the text cannot be read; then nothing changes. */
    fun bringBack(view: String): Boolean {
        if (!terminal.showView(view.substringAfter('\n'))) return false
        UnifiedTerminalWorkspace.byName(view.substringBefore('\n'))?.let { controller.institutional?.selectUnifiedWorkspace(it) }
        controller.viewChanged()
        return true
    }

    private fun scope() = ToolExecutionScope.current() ?: error("The chart needs an active tool call.")
    private fun time(ms: Long) = MarketDataService.formatUtc(ms)
    private fun day(ms: Long) = time(ms).take(10)

    private companion object {
        const val WAIT_MS = 20_000L
        const val MAX_LINES = 8
        const val MAX_CHANGES = 3
    }
}
