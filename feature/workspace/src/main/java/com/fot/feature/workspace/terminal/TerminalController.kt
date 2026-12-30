package com.fot.feature.workspace.terminal

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.autonomous.evolution.OwnStrategies
import com.fot.core.autonomous.evolution.StrategyFile
import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.toMarketSeries
import com.fot.core.charts.drawing.EvidenceKind
import com.fot.core.charts.drawing.EvidenceRef
import com.fot.core.charts.drawing.EvidenceResolution
import com.fot.core.charts.drawing.EvidenceResolver
import com.fot.core.charts.htf.HigherTimeframe
import com.fot.core.charts.htf.HtfBar
import com.fot.core.charts.lod.LodBuildResult
import com.fot.core.charts.lod.LodCache
import com.fot.core.charts.overlay.PositionOverlay
import com.fot.core.charts.overlay.TradeOverlay
import com.fot.core.charts.overlay.TradeOverlaySpec
import com.fot.core.charts.drawing.DrawingAnchor
import com.fot.core.charts.drawing.DrawingEditor
import com.fot.core.charts.drawing.DrawingObject
import com.fot.core.charts.drawing.DrawingStyle
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.charts.drawing.FileDrawingStore
import com.fot.core.charts.engine.ChartInteraction
import com.fot.core.charts.engine.ChartSlide
import com.fot.core.charts.engine.ChartMode
import com.fot.core.charts.engine.ChartPaneLayout
import com.fot.core.charts.engine.ChartPaneState
import com.fot.core.autonomous.live.LiveCamera
import com.fot.core.autonomous.live.LiveMarket
import com.fot.core.charts.ChartViewport
import com.fot.core.charts.activity.ChartActivity
import com.fot.core.charts.engine.ChartState
import com.fot.core.charts.engine.ChartType
import com.fot.core.charts.engine.IndicatorDisplayConfig
import com.fot.core.charts.orderflow.OrderFlowAnalytics
import com.fot.core.charts.orderflow.OrderFlowSnapshot
import com.fot.core.charts.template.ChartLayers
import com.fot.core.charts.template.ChartTemplate
import com.fot.core.charts.template.ChartTemplateDefaults
import com.fot.core.charts.template.ChartTemplateRepository
import com.fot.core.charts.template.ChartVisualSettings
import com.fot.core.charts.template.LayerSettings
import com.fot.core.charts.template.ReadingMode
import com.fot.core.p23.omega.snrz.SnrzFrame
import com.fot.core.p23.omega.snrz.SnrzRequest
import com.fot.core.p23.omega.snrz.SnrzRoute
import com.fot.core.charts.template.TemplateOutcome
import com.fot.core.charts.template.TerminalSession
import com.fot.core.charts.template.TerminalSessionStore
import com.fot.core.charts.template.WorkspaceLayoutSettings
import com.fot.core.common.noted
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.marketdata.MarketConnectionState
import com.fot.core.p23.marketdata.catalog.ChartDataset
import com.fot.core.p23.marketdata.catalog.ChartDatasets
import com.fot.core.p23.marketdata.live.Broker
import com.fot.core.p23.marketdata.live.BrokerPair
import com.fot.core.p23.marketdata.live.Brokers
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.marketdata.live.LiveFeedStore
import com.fot.core.p23.marketdata.live.LiveSeriesId
import com.fot.core.p23.marketdata.live.LiveSeriesState
import com.fot.core.p23.marketdata.live.LiveSources
import com.fot.core.p23.marketdata.live.checkedBankState
import com.fot.core.p23.omega.chart.ChartReading
import com.fot.core.p23.omega.chart.ReadingContext
import com.fot.core.p23.omega.chart.ReadingRequest
import com.fot.core.p23.omega.engine.ScenarioEngine
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorMetadata
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.indicators.IndicatorResult
import com.fot.core.indicators.factor.FactorSyntaxException
import com.fot.core.indicators.factor.FormulaIndicator
import com.fot.core.intelligence.AiLayer
import com.fot.core.intelligence.DeterministicIntelligenceEngine
import com.fot.core.intelligence.IntelligenceRequest
import com.fot.core.intelligence.MarketAnalysis
import com.fot.core.marketdata.MarketDataService
import com.fot.core.marketdata.SeriesSnapshot
import com.fot.core.marketdata.VolumeSemantics
import com.fot.core.model.Candle
import com.fot.core.model.Instrument
import com.fot.core.model.Timeframe
import com.fot.core.strategy.backtest.BacktestReport
import com.fot.core.strategy.builder.BuildResult
import com.fot.core.strategy.builder.StrategyBuilder
import com.fot.core.strategy.catalog.StrategyCatalog
import com.fot.core.strategy.dsl.Operand
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.dsl.RuleOperator
import com.fot.core.strategy.model.RiskRequirements
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyCategory
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.StrategyLifecycle
import com.fot.core.strategy.model.TargetRule
import com.fot.core.strategy.smc.SmcDetector
import com.fot.core.strategy.smc.SmcEvidence
import com.fot.core.strategy.walkforward.WalkForwardReport
import com.fot.core.model.layout.LayoutParticipant
import com.fot.core.model.layout.LayoutStore
import com.fot.core.model.shell.FotNavGroup
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** V5 C03: paper engine output for the chart: the open position (Risk Engine levels), its bracket and closed trades. */
data class PaperChartOverlay(
    val position: PositionOverlay?,
    val openTrade: TradeOverlay?,
    val closedTrades: List<TradeOverlay>,
)

/** [playback] shows the run bar by bar on the chart; it is null when the engine tested nothing. */
data class UiBacktest(val strategy: StrategyDefinition, val report: BacktestReport, val timeframeLabel: String, val symbol: String, val playback: RunPlayback? = null)

data class UiWalkForward(val strategy: StrategyDefinition, val report: WalkForwardReport, val playback: RunPlayback?)

data class BuilderDraft(
    val name: String = "Custom RSI Reversion",
    val category: StrategyCategory = StrategyCategory.entries.first(),
    val indicatorId: String = "rsi",
    val entryMode: String = "INDICATOR_BELOW",
    val threshold: Double = 30.0,
    val stopPercent: Double = 2.0,
    val targetRR: Double = 1.5,
    val riskPercent: Double = 0.5,
)

private const val MAX_FORMULA_LABEL = 40
/** More lines than this hide the prices. */
private const val MAX_INDICATORS = 12

/** A jump to a time shows at least this many earlier bars when the dataset has them. */
private const val CONTEXT_BARS = 300
private const val START_EQUITY = 100_000.0
private const val WARM_UP_BARS = 50
private const val LEAST_UNSEEN_BARS = 45
/** The unseen bars of one window are at least this part of the series. */
private const val WINDOW_PART = 10
/** Empty places after the last bar while a run plays: what is not known yet. */
private const val PLAY_AHEAD = 12
/** A pane whose first bar in view is this close to its start asks for older bars. */
private const val OLDER_EDGE_BARS = 3
/** At most this many older bars on one live chart; the data center keeps longer history for tests. */
private const val MAX_OLDER_BARS = 50_000

/**
 * Shared state holder for the chart-first terminal (Focus + Workspace modes).
 *
 * It owns the single [ChartState] used by both modes and wires the P2.1 engines: demo, live and imported
 * candles, indicator registry, deterministic intelligence, SMC detectors, order-flow
 * capabilities, strategy builder/backtests, template repository, drawings and session persistence.
 * It places no orders.
 */
class TerminalController(
    filesDir: File,
    initialInstrument: Instrument = SyntheticFixtures.defaultInstrument,
    initialTimeframe: Timeframe = Timeframe.H1,
    initialMode: ChartMode? = null,
    private val nowMs: () -> Long = { SyntheticFixtures.AS_OF_EPOCH_MS },
    private val persist: Boolean = true,
    private val layoutStore: LayoutStore? = if (persist) LayoutStore.shared(LayoutStore.fileIn(filesDir)) else null,
    /** The clock of the phone. Only live data uses it; the demo has its own fixed time. */
    private val wallClockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val liveStore = LiveFeedStore(if (persist) File(filesDir, LiveFeedStore.FILE_NAME) else null)

    /** The owner's live-data choices. The Quant OS controller changes them and runs the feed. */
    var liveSettings: LiveFeedSettings by mutableStateOf(liveStore.load())
        private set

    /** Newest state of each live series by instrument and timeframe. Bars in it are finished. */
    private var liveStates: Map<String, LiveSeriesState> by mutableStateOf(emptyMap())
    /** Clock of each source minus the clock of the phone, by feed. */
    private val liveClockOffsetMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Imported datasets that are ready for a pane, by the instrument ID the pane uses for them. */
    private var datasets: Map<String, ChartDataset> by mutableStateOf(emptyMap())

    /** Every instrument a pane can show: the demo ones, the live ones the owner added, then the opened datasets. */
    val instruments: List<Instrument> get() = SyntheticFixtures.instruments + liveSettings.instruments + datasets.values.map { it.instrument }

    /** A dataset pane is known before its bars are read, also after a restart. */
    private fun canShow(instrumentId: String) = ChartDatasets.datasetId(instrumentId) != null || instruments.any { it.id.value == instrumentId }

    val templateRepo: ChartTemplateRepository = ChartTemplateRepository(File(filesDir, "chart_templates.json"), nowMs)
    // V5 N05: the session lives in the layout store's `terminal` section; `terminal_session.json` is imported once.
    val sessionStore: TerminalSessionStore = terminalSessionStore(filesDir, layoutStore)
    val drawingStore: FileDrawingStore = FileDrawingStore(File(filesDir, "drawings.json"))
    val marketData: MarketDataService = MarketDataService()
    val intelligenceEngine: DeterministicIntelligenceEngine = DeterministicIntelligenceEngine()
    val sessionWarning: String? get() = sessionStore.lastLoadWarning ?: restoreWarning ?: templateRepo.lastLoadWarning

    /** V5 N05: set when a restored session named an instrument this build does not have (it falls back to the default). */
    var restoreWarning: String? = null
        private set

    private val loadedSession: TerminalSession? = sessionStore.loadSession()?.let { restored ->
        val missing = restored.state.panes.map { it.instrumentId }.filterNot(::canShow).distinct()
        if (missing.isEmpty()) restored else {
            restoreWarning = "Saved instrument ${missing.joinToString()} is not available; ${initialInstrument.symbol} is shown instead."
            restored.copy(state = restored.state.copy(panes = restored.state.panes.map { if (canShow(it.instrumentId)) it else it.copy(instrumentId = initialInstrument.id.value) }))
        }
    }?.let { it.copy(workspace = it.workspace?.let(::clampWorkspace)) }
    private val startTemplate: ChartTemplate = templateRepo.defaultTemplate()

    var state: ChartState by mutableStateOf(computeInitialState(initialInstrument, initialTimeframe, initialMode))
        private set
    var layers: LayerSettings by mutableStateOf(loadedSession?.layers ?: startTemplate.layers)
        private set
    var workspace: WorkspaceLayoutSettings by mutableStateOf(loadedSession?.workspace ?: startTemplate.workspace)
        private set
    var visual: ChartVisualSettings by mutableStateOf(loadedSession?.visual ?: startTemplate.visual)
        private set
    /** The reading of the engines, and the mode that shows it. */
    val readings = ChartReadings(if (persist) File(filesDir, "signals.json") else null, loadedSession?.reading ?: ReadingMode.SMART, ::realNowMs) { persistSession() }
    /** SNRZ on several bar sizes. It reads only while its layer is shown. */
    val snrz = ChartSnrz(if (persist) File(filesDir, "snrz_signals.json") else null, routeOf(loadedSession), ::realNowMs) { persistSession() }

    var templatesRevision: Int by mutableStateOf(0)
        private set
    var drawingsRevision: Int by mutableStateOf(0)
        private set
    var priceStretch: Float by mutableStateOf(1f)
        private set
    var tableMode: Boolean by mutableStateOf(false)

    // ---- Indicators ----
    private val indicatorCache = boundedCache<IndicatorResult?>(64)

    // ---- Data / analysis caches ----
    private val snapshotCache = HashMap<String, SeriesSnapshot>()
    private val analysisCache = boundedCache<MarketAnalysis>(32)
    private val smcCache = boundedCache<List<SmcEvidence>>(32)
    private val orderFlowCache = boundedCache<OrderFlowSnapshot>(32)

    /** A live series gets a new key with every bar, so the oldest entries have to go. */
    private fun <V> boundedCache(max: Int): MutableMap<String, V> = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, V>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>) = size > max
        },
    )

    // ---- Viewports ----
    /**
     * What a pane shows, chosen for [total] bars and [ahead] empty places. [zoom] is the number of places that the owner
     * wants, which a short series cannot fill. [fromMs] is the first bar in view, or null when the bars of the pane have no fixed place.
     */
    private class View(val port: ChartViewport, val total: Int, val ahead: Int, val zoom: Int, val fromMs: Long?) {
        val atEnd: Boolean get() = port.firstVisibleIndex + port.visibleCount >= total
        val wanted: ChartViewport get() = port.copy(visibleCount = zoom - port.space)
        fun ended() = View(ChartInteraction.keepEnd(wanted, total, 0, maxOf(ahead, 1)), total, ahead, zoom, null)
    }
    private val views = HashMap<String, View>()
    private var viewportRevision by mutableStateOf(0)
    private var independentCrosshair: Pair<Int, Int?>? by mutableStateOf(null)

    // ---- Drawings ----
    private val editors = HashMap<String, DrawingEditor>()
    private var customTemplateCounter = 0

    // ---- Strategies ----
    private val catalogStrategies: List<StrategyDefinition> = StrategyCatalog.examples()
    var selectedStrategyId: String by mutableStateOf(catalogStrategies.first().id)
    var backtest: UiBacktest? by mutableStateOf(null)
        private set
    var backtestHistory: List<UiBacktest> by mutableStateOf(emptyList())
        private set
    var walkForwardRun: UiWalkForward? by mutableStateOf(null)
        private set
    val walkForward: WalkForwardReport? get() = walkForwardRun?.report
    var strategyError: String? by mutableStateOf(null)
        private set
    private val ownStrategies = OwnStrategies(if (persist) File(filesDir, OwnStrategies.FILE_NAME) else null)
    /** What the owner built or read from a file. It is kept on the phone. */
    var customStrategies: List<StrategyDefinition> by mutableStateOf(ownStrategies.all())
        private set
    var builderDraft: BuilderDraft by mutableStateOf(BuilderDraft())
    var builderMessage: String? by mutableStateOf(ownStrategies.problem)
        private set
    private var builderCounter = 0

    private fun computeInitialState(initialInstrument: Instrument, initialTimeframe: Timeframe, initialMode: ChartMode?): ChartState {
        val session = loadedSession
        if (session != null && templateRepo.find(session.state.templateId) != null) {
            return if (initialMode == null) session.state else session.state.copy(mode = initialMode)
        }
        val applied = ChartTemplateDefaults.apply(startTemplate, ChartState())
        val withSymbol = if (
            applied.activePane().instrumentId != initialInstrument.id.value ||
            applied.activePane().timeframeLabel != initialTimeframe.label
        ) {
            ChartInteraction.updatePane(
                applied,
                applied.activePaneIndex,
                instrumentId = initialInstrument.id.value,
                timeframeLabel = initialTimeframe.label,
            )
        } else {
            applied
        }
        return if (initialMode == null) withSymbol else withSymbol.copy(mode = initialMode)
    }

    init {
        layoutStore?.register(layoutParticipant())
    }

    /**
     * V5 N05: named layouts and "Reset layout" for the Trade group. A layout is the whole terminal
     * session (panes, instruments, timeframes, layers, panels, replay position). Reset applies the
     * default template and keeps the active instrument and timeframe.
     */
    private fun layoutParticipant() = object : LayoutParticipant {
        override val owner = TERMINAL_LAYOUT_OWNER
        override val group = FotNavGroup.CHART.layoutKey
        override fun capture(): Map<String, String> = mapOf(TERMINAL_SESSION_KEY to sessionStore.encode(currentSession()))
        override fun apply(values: Map<String, String>) {
            values[TERMINAL_SESSION_KEY]?.let(::showView)
        }
        override fun reset() {
            val pane = state.activePane()
            applyTemplate(templateRepo.defaultTemplate())
            updateActivePane(instrumentId = pane.instrumentId, timeframeLabel = pane.timeframeLabel)
        }
    }

    private fun clearViewState() {
        independentCrosshair = null
        views.clear()
        viewportRevision++
        templatesRevision++
    }

    /** What the chart shows now, as a text for [showView]: markets, bar sizes, replay, layers, indicators and panels. Zoom and drawings are not in it. */
    fun viewText(): String = sessionStore.encode(currentSession())

    /** Shows what [viewText] gave. False when the text cannot be read; then nothing changes. */
    fun showView(text: String): Boolean {
        val session = TerminalSessionStore(read = { text }, write = { false }).loadSession() ?: return false
        show(session)
        glides++
        return true
    }

    private fun show(session: TerminalSession) {
        state = session.state
        session.layers?.let { layers = it }
        readings.restore(session.reading)
        compared = session.compared.take(MAX_COMPARED)
        snrz.restore(routeOf(session))
        if (!isLayerVisible(ChartLayers.SNRZ)) snrz.rest()
        session.workspace?.let { workspace = clampWorkspace(it) }
        session.visual?.let { visual = it }
        clearViewState()
        persistSession()
    }

    /** Keeps everything that the chart shows now, also the zoom and the loaded datasets. Calling the result brings it back. */
    fun keepView(): () -> Unit {
        val session = currentSession()
        val (sets, held) = datasets to HashMap(views)
        val (shownRun, trade, stretch) = Triple(run, selectedTradeId, priceStretch)
        return {
            show(session)
            datasets = sets
            views.putAll(held)
            run = shownRun
            selectedTradeId = trade
            priceStretch = stretch
            glides++
        }
    }

    private fun currentSession() = TerminalSession(state = state, layers = layers, workspace = workspace, visual = visual, savedAtEpochMs = nowMs(), reading = readings.mode, compared = compared, snrz = snrz.route?.name)

    private fun routeOf(session: TerminalSession?): SnrzRoute? = SnrzRoute.entries.firstOrNull { it.name == session?.snrz }

    // ------------------------------------------------------------------ session / state

    private fun persistSession() {
        if (!persist) return
        sessionStore.saveSession(currentSession())
    }

    fun templateName(): String {
        templatesRevision
        return templateRepo.find(state.templateId)?.name ?: "Custom (unsaved)"
    }

    fun setMode(mode: ChartMode) {
        state = state.copy(mode = mode)
        workspace = workspace.copy(mode = mode)
        persistSession()
    }

    fun setLayout(layout: ChartPaneLayout) {
        state = ChartInteraction.setLayout(state, layout)
        independentCrosshair = null
        persistSession()
    }

    fun setActivePane(index: Int) {
        if (index !in state.panes.indices) return
        state = state.copy(activePaneIndex = index, crosshairIndex = null, crosshairPaneIndex = null, selectedDrawingId = null)
        independentCrosshair = null
        persistSession()
    }

    fun updateActivePane(instrumentId: String? = null, timeframeLabel: String? = null, chartType: ChartType? = null) {
        state = ChartInteraction.updatePane(
            state = state,
            paneIndex = state.activePaneIndex,
            instrumentId = instrumentId,
            timeframeLabel = timeframeLabel,
            chartType = chartType,
        )
        independentCrosshair = null
        persistSession()
    }

    fun toggleLinkSymbol() { state = state.copy(linkedSymbol = !state.linkedSymbol); persistSession() }
    fun toggleLinkTimeframe() { state = state.copy(linkedTimeframe = !state.linkedTimeframe); persistSession() }
    fun toggleLinkCrosshair() { state = state.copy(linkedCrosshair = !state.linkedCrosshair); persistSession() }
    fun toggleSharedDrawings() { state = state.copy(sharedDrawings = !state.sharedDrawings); persistSession() }
    fun toggleTableMode() { tableMode = !tableMode }

    fun updateWorkspace(transform: (WorkspaceLayoutSettings) -> WorkspaceLayoutSettings) {
        workspace = transform(workspace)
        persistSession()
    }

    /**
     * V5 N03: the Compact workspace panel (was local UI state in the chart terminal), hoisted so Market Watch
     * can open the watchlist. In memory only, like before.
     */
    var compactPanel: String by mutableStateOf("AI_INTELLIGENCE")
    var compactPanelOpen: Boolean by mutableStateOf(false)

    /** The panel below the chart in Focus mode, or null. */
    var focusPanel: String? by mutableStateOf(null)

    /** The part of the toolbox that is open, or null. */
    var toolbox: ChartToolboxTab? by mutableStateOf(null)
    private var lastTools = ChartToolboxTab.VIEW

    /** Opens [tab], or closes the toolbox when it is open there. Without a [tab] it opens where it was closed. */
    fun openToolbox(tab: ChartToolboxTab?) {
        toolbox = if (toolbox != null && (tab == null || tab == toolbox)) null else tab ?: lastTools
        toolbox?.let { if (it != ChartToolboxTab.MARKET) lastTools = it }
    }

    /** The chart fills the screen: the shell hides its bars and only one line stays above the chart. */
    var immersive: Boolean by mutableStateOf(false)

    /** V5 N03: Market Watch is the terminal watchlist panel: workspace mode with the watchlist open. */
    fun openWatchlist() {
        setMode(ChartMode.WORKSPACE)
        updateWorkspace { it.copy(leftPanel = "WATCHLIST", leftCollapsed = false) }
        compactPanel = "WATCHLIST"
        compactPanelOpen = true
    }

    // ------------------------------------------------------------------ movement (V5-DEC-10)

    /** New and removed things that the chart shows with a light. */
    val news = ChartNews()

    /** The places on the chart that the newest answer of Master AI rests on. */
    val marks = AnswerMarks()

    /** What the active pane shows, for the engines. Null when nothing is to be read: the mode is off, there are no bars, or a run plays. */
    internal fun readingRequest(): ReadingRequest? {
        val pane = state.activePane()
        if (readings.mode == ReadingMode.OFF || tableMode || !readable(pane)) return null
        val bars = candlesFor(state.activePaneIndex, pane)
        if (bars.isEmpty()) return null
        val snapshot = snapshotFor(pane)
        val dataset = datasetFor(pane)
        val series = dataset?.series?.copy(timeframe = pane.timeframe(), candles = bars, regimeByIndex = null) ?: snapshot.toMarketSeries(bars)
        val present = state.replayAsOfMs == null && isLive(pane)
        val end = bars.last().openTimeEpochMs + barMs(pane)
        // The past is read as it was at the end of its last bar. Nothing from today belongs to it.
        val others = otherMarkets(pane)
        if (!present) return ReadingRequest(series, state.replayAsOfMs ?: (end + series.publicationLagMs), context = ReadingContext(others = others))
        val now = liveStateFor(pane)
        val context = readings.context().beside(others)
        val middle = if (now?.bid != null && now.ask != null) (now.bid!! + now.ask!!) / 2 else null
        val spread = if (middle != null && middle > 0) (now!!.ask!! - now.bid!!) / middle * 100 else null
        return ReadingRequest(series, maxOf(marketNowMs(), end), now?.forming, if (spread == null) context else context.with(spread), live = true)
    }

    // ------------------------------------------------------------------ SNRZ

    /** The pair of bar sizes that the chart shows: the one the owner chose, else the one that two panes of the market show together, else the one of the active pane. */
    fun snrzRoute(): SnrzRoute = snrz.route ?: state.activePane().let { pane ->
        val shown = state.panes.filter { it.instrumentId == pane.instrumentId }.mapNotNull { SnrzFrame.of(it.timeframe()) }
        val own = SnrzFrame.of(pane.timeframe())
        SnrzRoute.entries.firstOrNull { (it.analysis == own || it.confirm == own) && it.analysis in shown && it.confirm in shown } ?: SnrzRoute.forChart(pane.timeframe())
    }

    /** The bars of the market on the active pane in every size that is known, or null when nothing is to be read. [hidden] also reads while the layer is hidden; a live market then has only the sizes that something else loaded. */
    fun snrzRequest(hidden: Boolean = false): SnrzRequest? {
        val pane = state.activePane()
        if (!hidden && (!isLayerVisible(ChartLayers.SNRZ) || tableMode) || !readable(pane)) return null
        val dataset = datasetFor(pane)
        val sizes = SnrzRoute.wanted()
        val series = when {
            dataset != null -> sizes.map { dataset.series.copy(timeframe = it, candles = dataset.at(it).candles, regimeByIndex = null) }
            isLive(pane) -> sizes.mapNotNull { liveStates["${pane.instrumentId}|${it.label}"]?.takeIf { s -> usableForReading(s) }?.snapshot?.toMarketSeries() }
            // Each size of the demo is a market of its own, so only the bars of the chart are read, and the larger ones are built from them.
            else -> listOf(snapshotFor(pane).toMarketSeries())
        }.filter { it.candles.isNotEmpty() }
        if (series.isEmpty()) return null
        val end = series.maxOf { it.candles.last().openTimeEpochMs + it.timeframe.minutes * 60_000L + it.publicationLagMs }
        val live = state.replayAsOfMs == null && isLive(pane)
        val now = state.replayAsOfMs ?: if (live) maxOf(marketNowMs(), end) else end
        return SnrzRequest(marketOf(pane), feedOf(pane), snapshotFor(pane).isSynthetic, series, now, live)
    }

    /** Shows SNRZ on the active pane with one signal opened, from a message of the phone. */
    fun showSnrz(route: SnrzRoute, id: String?) {
        updateActivePane(timeframeLabel = route.confirm.label)
        showLayer(ChartLayers.SNRZ)
        snrz.choose(route.takeIf { it != SnrzRoute.forChart(state.activePane().timeframe()) })
        snrz.show(id)
    }

    private fun marketOf(pane: ChartPaneState) = datasetFor(pane)?.series?.symbol ?: pane.instrumentId
    private fun feedOf(pane: ChartPaneState) = datasetFor(pane)?.series?.feedId ?: snapshotFor(pane).feedIdentity.feedId

    /** What SNRZ says about the market of [pane], or null. A report that knows a later bar is never shown in a replay, and a saved signal stands as it was then. */
    fun snrzOf(pane: ChartPaneState = state.activePane()): SnrzShown? {
        if (!isLayerVisible(ChartLayers.SNRZ) || !readable(pane)) return null
        val (report, saved) = snrz.newest ?: return null
        if (report.symbol != marketOf(pane) || report.feedId != feedOf(pane)) return null
        val asOf = state.replayAsOfMs
        if (asOf != null && report.asOfMs > asOf) return null
        val mine = saved.filter { it.symbol == report.symbol && it.feedId == report.feedId }
        return SnrzShown(report, if (asOf == null) mine else mine.filter { it.closedMs <= asOf }.map { it.asOf(asOf) })
    }

    /** Live markets that the owner lets the engines compare with the one on the chart. Each one is one more small stream of bars. */
    var compared: List<String> by mutableStateOf(loadedSession?.compared.orEmpty().take(MAX_COMPARED))
        private set

    /** The live markets that can stand next to the one on the chart. */
    fun comparable(): List<Instrument> = liveSettings.instruments.filter { liveSettings.activeFor(it) && it.id.value != state.activePane().instrumentId }

    /** False when there are [MAX_COMPARED] already. */
    fun compare(id: String, wanted: Boolean): Boolean {
        val next = if (wanted) (compared + id).distinct() else compared - id
        if (next.size > MAX_COMPARED) return false
        compared = next
        persistSession()
        return true
    }

    /** Bars of the other charts on the screen and of the chosen markets that have the bar size of [pane]. The engines cut them at the time of the reading. */
    fun otherMarkets(pane: ChartPaneState = state.activePane()): List<MarketSeries> {
        val shown = state.panes.filter { it.instrumentId != pane.instrumentId && it.timeframeLabel == pane.timeframeLabel }.mapNotNull { other ->
            datasetFor(other)?.series ?: snapshotFor(other).takeIf { it.candles.isNotEmpty() }?.toMarketSeries()
        }
        val chosen = if (!isLive(pane)) emptyList() else compared.filter { it != pane.instrumentId }.mapNotNull { liveStates["$it|${pane.timeframeLabel}"]?.takeIf { s -> usableForReading(s) }?.snapshot?.takeIf { s -> s.candles.isNotEmpty() }?.toMarketSeries() }
        return (shown + chosen).distinctBy { it.symbol to it.feedId }
    }

    /** True while the chart shows a live market as it is now, and not a past time. */
    internal fun readingIsLive() = state.replayAsOfMs == null && isLive(state.activePane())

    private fun readable(pane: ChartPaneState) = pane.chartType != ChartType.RENKO && playerOn(pane) == null && researchRunOn(pane) == null && !bankAnalysisPaused(pane)

    /** The reading of the bars that [pane] shows now, or null. A reading that knows a later bar is never shown in a replay. */
    fun readingOf(pane: ChartPaneState = state.activePane()): ChartReading? {
        val r = readings.newest?.takeIf { readings.mode != ReadingMode.OFF && readable(pane) } ?: return null
        val end = shownUntil(pane)
        val feed = datasetFor(pane)?.series?.feedId ?: snapshotFor(pane).feedIdentity.feedId
        return r.takeIf { it.market.symbol == (datasetFor(pane)?.series?.symbol ?: pane.instrumentId) && it.market.timeframe == pane.timeframe().label && it.market.feedId == feed && it.world.closedMs in end - 2 * barMs(pane)..end }
    }

    /** The running bar of a live pane that shows the present, or null. */
    fun formingOn(pane: ChartPaneState): Candle? = if (state.replayAsOfMs != null || !isLive(pane)) null else liveStateFor(pane)?.forming?.takeIf { it.openTimeEpochMs >= shownUntil(pane) }

    /** The marks that belong to a pane. While a run plays, the chart is its own. */
    fun marksOn(paneIndex: Int = state.activePaneIndex): List<AnswerMark> {
        if (marks.answer == 0L) return emptyList()
        val pane = state.panes.getOrNull(paneIndex) ?: return emptyList()
        if (playerOn(pane) != null || drawnCandles(pane).isEmpty()) return emptyList()
        return marks.of(liveMarket(paneIndex), state.replayAsOfMs, drawingObjects(paneIndex).filterNot { it.hidden }.mapTo(HashSet()) { it.id })
    }

    /** Brings the bars from [fromMs] to [toMs] into view with the zoom that the chart has, unless they are in view. False without such bars. */
    fun bringIntoView(fromMs: Long, toMs: Long): Boolean {
        val now = shownPeriod() ?: return false
        if (fromMs >= now.fromMs && toMs < now.toMs) return true
        val wide = now.toMs - now.fromMs
        if (toMs - fromMs >= wide) return showPeriod(fromMs, toMs)
        val middle = fromMs + (toMs - fromMs) / 2
        return followPeriod(middle - wide / 2, middle + wide / 2)
    }

    /** The work of Master AI that the chart shows, or null. The controller of Master AI sets where it comes from. */
    var activity: () -> ChartActivity? = { null }

    /** Counts the times that the view went to another place without the hand of the owner. The chart then glides there. */
    var glides: Int by mutableStateOf(0)
        private set

    /** Counts the times that the owner moved or zoomed the chart. Research that follows its own bars stops doing so then. */
    var movesByHand: Int by mutableStateOf(0)
        private set

    // ------------------------------------------------------------------ viewports / crosshair

    private fun viewKey(paneIndex: Int, pane: ChartPaneState): String = "$paneIndex|${pane.instrumentId}|${pane.timeframeLabel}"

    /** Candles by their place in the view. A pane of price bricks has none. */
    private fun drawnCandles(pane: ChartPaneState) = if (pane.chartType == ChartType.RENKO) emptyList() else allCandles(pane)

    /** The end of the last bar that [pane] shows, or 0 without bars. */
    private fun shownUntil(pane: ChartPaneState): Long {
        val bars = allCandles(pane)
        val shown = state.replayAsOfMs?.let { ChartInteraction.endedBy(bars, barMs(pane), it) } ?: bars.size
        return bars.getOrNull(shown - 1)?.let { it.openTimeEpochMs + barMs(pane) } ?: 0L
    }

    /** Empty places after the last bar: a few always, and as many more as a drawing reaches beyond it. */
    private fun placesAhead(paneIndex: Int, pane: ChartPaneState): Int {
        val end = shownUntil(pane)
        val reach = if (end == 0L || pane.chartType == ChartType.RENKO || !isLayerVisible(ChartLayers.DRAWINGS)) 0L
        else drawingObjects(paneIndex).filter { !it.hidden }.maxOfOrNull { d -> (d.anchors.maxOf { it.timeMs } - end) / barMs(pane) + 1 } ?: 0L
        // The scenarios stand after the last bar, so they need their places.
        val fan = if (readings.mode == ReadingMode.X && paneIndex == state.activePaneIndex) readingOf(pane)?.readings?.of(ScenarioEngine)?.points?.size ?: 0 else 0
        val least = if (playerOn(pane) != null) PLAY_AHEAD else maxOf(state.rightOffsetBars.coerceAtLeast(0), fan)
        return (least + reach.coerceIn(0L, ChartInteraction.MAX_AHEAD.toLong()).toInt()).coerceAtMost(ChartInteraction.MAX_AHEAD)
    }

    private fun hold(paneIndex: Int, pane: ChartPaneState, port: ChartViewport, total: Int, ahead: Int): ChartViewport {
        val key = viewKey(paneIndex, pane)
        // When the whole series is in view, the pane may want more than there is.
        val zoom = if (port.visibleCount < total) port.places else maxOf(port.places, views[key]?.zoom ?: state.visibleBars)
        views[key] = View(port, total, ahead, zoom, drawnCandles(pane).getOrNull(port.firstVisibleIndex)?.openTimeEpochMs)
        return port
    }

    /** What the pane shows of [total] bars. New bars change neither the zoom nor a time in the past that the owner looks at. */
    fun viewportFor(paneIndex: Int, pane: ChartPaneState, total: Int): ChartViewport {
        viewportRevision
        val ahead = placesAhead(paneIndex, pane)
        val held = views[viewKey(paneIndex, pane)]
        if (held == null || held.total == 0) return hold(paneIndex, pane, ChartInteraction.initialViewport(total, held?.zoom ?: state.visibleBars, ahead), total, ahead)
        val bars = drawnCandles(pane)
        // A live series can lose bars at its start. Then the time in view counts, not the number of the bar.
        val moved = held.fromMs != null && bars.isNotEmpty() && bars.getOrNull(held.port.firstVisibleIndex)?.openTimeEpochMs != held.fromMs
        if (held.total == total && held.ahead == ahead && !moved) return held.port
        val port = when {
            held.atEnd -> ChartInteraction.keepEnd(held.wanted, total, held.ahead, ahead)
            moved -> held.port.copy(firstVisibleIndex = barAt(bars, held.fromMs!!)).clamp(total, ahead)
            else -> held.port.clamp(total, ahead)
        }
        return hold(paneIndex, pane, port, total, ahead)
    }

    /** A replay went to another time: every pane shows its last bar again, with the zoom that it had. */
    private fun showEnds() {
        views.replaceAll { _, v -> v.ended() }
        viewportRevision++
    }

    fun panViewport(paneIndex: Int, pane: ChartPaneState, total: Int, deltaBars: Int) {
        val ahead = placesAhead(paneIndex, pane)
        atStart(pane, hold(paneIndex, pane, ChartInteraction.pan(viewportFor(paneIndex, pane, total), total, deltaBars, ahead), total, ahead))
        viewportRevision++
        movesByHand++
    }

    /** Moves the bars of a pane by [bars] to the right, also by a part of a bar. [shift] is what the last move left, and the pane keeps the new one. */
    fun slideViewport(paneIndex: Int, pane: ChartPaneState, total: Int, shift: Float, bars: Float): ChartSlide {
        val ahead = placesAhead(paneIndex, pane)
        val before = viewportFor(paneIndex, pane, total)
        val slide = ChartInteraction.slide(before, total, shift, bars, ahead)
        if (slide.viewport != before) {
            atStart(pane, hold(paneIndex, pane, slide.viewport, total, ahead))
            viewportRevision++
            movesByHand++
        }
        return slide
    }

    /** With [anchor] this bar stays where it is, unless the last bar is in view: then that one stays. */
    fun zoomViewport(paneIndex: Int, pane: ChartPaneState, total: Int, factor: Double, anchor: Int? = null) {
        val ahead = placesAhead(paneIndex, pane)
        val current = viewportFor(paneIndex, pane, total)
        // V5 C03: beyond the exact-bar cap only when the dataset has a level-of-detail pyramid.
        val maxVisible = if (total > ChartInteraction.MAX_VISIBLE_BARS && factor > 1.0) mostBars(paneIndex, pane) else ChartInteraction.MAX_VISIBLE_BARS.coerceAtLeast(current.places)
        val kept = anchor?.takeIf { current.firstVisibleIndex + current.visibleCount < total }
        atStart(pane, hold(paneIndex, pane, ChartInteraction.zoom(current, total, factor, kept, maxVisibleBars = maxVisible, ahead = ahead), total, ahead))
        viewportRevision++
        movesByHand++
    }

    /** The most bars that [pane] can show at once. */
    private fun mostBars(paneIndex: Int, pane: ChartPaneState): Int = when (val lod = lodFor(pane, candlesFor(paneIndex, pane))) {
        is LodBuildResult.Ok -> { lodNotice = null; ChartInteraction.MAX_LOD_VISIBLE_BARS }
        is LodBuildResult.Failed -> { lodNotice = lod.notice; ChartInteraction.MAX_VISIBLE_BARS }
    }

    // ---- Older bars of a live chart ----
    /**
     * The older bars of one live series, loaded page by page when the owner scrolls back, as FoxTrader does. [ended] says that
     * the source has nothing older, [capped] that the chart holds as many as it keeps, [problem] why the last page failed.
     */
    data class OlderBars(val bars: List<Candle> = emptyList(), val loading: Boolean = false, val ended: Boolean = false, val capped: Boolean = false, val problem: String? = null)

    /**
     * Asks the source of a live market for the bars before [beforeMs]. Wired by the Quant OS controller, which asks away from
     * the main thread and answers with [receiveOlder].
     */
    var olderBarsSource: (instrument: Instrument, timeframe: Timeframe, beforeMs: Long) -> Unit = { _, _, _ -> }

    private var older: Map<String, OlderBars> by mutableStateOf(emptyMap())
    private val mergedOlder = boundedCache<Triple<SeriesSnapshot, List<Candle>, SeriesSnapshot>>(32)

    private fun seriesKey(pane: ChartPaneState) = "${pane.instrumentId}|${pane.timeframeLabel}"

    /** What there is of the older bars of the live [pane], or null before the owner scrolled back. */
    fun olderBars(pane: ChartPaneState): OlderBars? = older[seriesKey(pane)]

    /** After a failure only the button of the note asks again, so that a drag at the start does not ask with every move. */
    private fun atStart(pane: ChartPaneState, port: ChartViewport) {
        if (port.firstVisibleIndex <= OLDER_EDGE_BARS && older[seriesKey(pane)]?.problem == null) loadOlder(pane)
    }

    /**
     * Asks for the page before the first bar of the live [pane]. False when it is no live pane, a replay runs, a page is on its
     * way, the source has nothing older, or the chart holds [MAX_OLDER_BARS] older bars already.
     */
    fun loadOlder(pane: ChartPaneState): Boolean {
        if (!isLive(pane) || state.replayAsOfMs != null) return false
        val key = seriesKey(pane)
        val have = older[key] ?: OlderBars()
        if (have.loading || have.ended) return false
        if (have.bars.size >= MAX_OLDER_BARS) {
            older = older + (key to have.copy(ended = true, capped = true))
            return false
        }
        val first = snapshotFor(pane).candles.firstOrNull()?.openTimeEpochMs ?: return false
        older = older + (key to have.copy(loading = true, problem = null))
        runCatching { olderBarsSource(instrumentFor(pane), pane.timeframe(), first) }.onFailure {
            older = older + (key to have.copy(loading = false, problem = "Older bars could not be asked for: ${it.javaClass.simpleName}."))
        }
        return true
    }

    /** The answer to [loadOlder]: [bars] before [beforeMs], or [problem] when the source failed. No bar means that the source has nothing older. */
    fun receiveOlder(instrumentId: String, timeframe: Timeframe, beforeMs: Long, bars: List<Candle>?, problem: String? = null) {
        val key = "$instrumentId|${timeframe.label}"
        val have = older[key] ?: return
        val first = (have.bars.firstOrNull() ?: liveStates[key]?.snapshot?.candles?.firstOrNull())?.openTimeEpochMs
        older = older + (key to when {
            // The series started again meanwhile; the page belongs to its old start.
            first != beforeMs -> have.copy(loading = false)
            bars == null -> have.copy(loading = false, problem = problem ?: "The source gave no answer.")
            else -> bars.filter { it.openTimeEpochMs < beforeMs }.distinctBy { it.openTimeEpochMs }.sortedBy { it.openTimeEpochMs }.let { page ->
                if (page.isEmpty()) have.copy(loading = false, ended = true) else have.copy(bars = page + have.bars, loading = false)
            }
        })
    }

    /**
     * The live window of a series moves on with each bar. The bars it lets go stay with the older bars, so no gap opens. A
     * window that no longer meets the one before, after a long break, takes the older bars away: they would leave a hole.
     */
    private fun keepDropped(key: String, before: List<Candle>, now: List<Candle>) {
        val have = older[key] ?: return
        val first = now.firstOrNull()?.openTimeEpochMs
        if (before.isEmpty() || first == null || first > before.last().openTimeEpochMs) { older = older - key; return }
        if (have.bars.isEmpty()) return
        val last = have.bars.last().openTimeEpochMs
        val dropped = before.filter { it.openTimeEpochMs in (last + 1) until first }
        if (dropped.isNotEmpty()) older = older + (key to have.copy(bars = have.bars + dropped))
    }

    /** [live] with the older bars of its series in front. The result is kept, because every frame of the chart asks for it. */
    private fun withOlder(key: String, live: SeriesSnapshot): SeriesSnapshot {
        val before = older[key]?.bars.orEmpty()
        val first = live.candles.firstOrNull()?.openTimeEpochMs ?: return live
        if (before.isEmpty()) return live
        mergedOlder[key]?.let { (l, b, merged) -> if (l === live && b === before) return merged }
        return live.copy(candles = before.filter { it.openTimeEpochMs < first } + live.candles).also { mergedOlder[key] = Triple(live, before, it) }
    }

    /** True while the pane shows its newest bar. Then it follows new bars; elsewhere it keeps the time that the owner looks at. */
    fun followsNewest(paneIndex: Int, pane: ChartPaneState): Boolean {
        viewportRevision
        return views[viewKey(paneIndex, pane)]?.atEnd ?: true
    }

    /** Shows the newest bar with the same zoom and follows new ones again. */
    fun showNewest(paneIndex: Int, pane: ChartPaneState) {
        views.computeIfPresent(viewKey(paneIndex, pane)) { _, v -> v.ended() }
        viewportRevision++
        movesByHand++
    }

    /** The first look of the pane: the newest bars, the usual number of them, and prices that fill the height. */
    fun resetViewport(paneIndex: Int, pane: ChartPaneState, total: Int) {
        views.remove(viewKey(paneIndex, pane))
        priceStretch = 1f
        viewportFor(paneIndex, pane, total)
        viewportRevision++
    }

    fun adjustPriceStretch(delta: Float) {
        priceStretch = (priceStretch + delta).coerceIn(0.5f, 3.0f)
    }

    fun crosshairForPane(paneIndex: Int): Int? =
        if (state.linkedCrosshair) state.crosshairIndex else independentCrosshair?.takeIf { it.first == paneIndex }?.second

    fun setCrosshair(paneIndex: Int, index: Int?) {
        if (state.linkedCrosshair) {
            state = ChartInteraction.updateCrosshair(state, paneIndex, index)
        } else {
            independentCrosshair = if (index == null) null else paneIndex to index
        }
    }

    // ------------------------------------------------------------------ layers

    fun isLayerVisible(layerId: String): Boolean = layers.visibility[layerId] ?: false

    private fun setLayerVisibility(next: Map<String, Boolean>) {
        layers = layers.copy(visibility = next)
        if (next[ChartLayers.SNRZ] != true) snrz.rest()
        state = state.copy(panes = state.panes.map { it.copy(overlayVisibility = next, showVolume = next[ChartLayers.VOLUME] ?: it.showVolume) })
        persistSession()
    }

    fun toggleLayer(layerId: String) {
        setLayerVisibility(ChartInteraction.toggleOverlay(layers.visibility, layerId))
    }

    /** Whoever puts something on the chart wants to see it, also on a look that hides its layer. */
    private fun showLayer(layerId: String) { if (!isLayerVisible(layerId)) toggleLayer(layerId) }

    /** The layers that the chart can draw, in their order. */
    val shownLayers: List<String> get() = layers.order.filter { id -> ChartLayers.shown.any { it.id == id } }

    fun moveLayer(layerId: String, moveUp: Boolean) {
        val moved = ChartInteraction.reorderSetting(shownLayers, layerId, moveUp)
        layers = layers.copy(order = moved + (layers.order - moved.toSet()))
        persistSession()
    }

    fun aiLayerVisible(layer: AiLayer): Boolean = isLayerVisible(chartLayerForAi(layer))

    fun toggleAiLayer(layer: AiLayer) = toggleLayer(chartLayerForAi(layer))

    // ------------------------------------------------------------------ replay

    /** The last bar of the active pane that a replay shows, -1 when none had ended by then, null without a replay. */
    val replayIndex: Int?
        get() = state.replayAsOfMs?.let { asOf -> state.activePane().let { ChartInteraction.endedBy(allCandles(it), barMs(it), asOf) - 1 } }

    /** Counts the strategies whose results are shown here. It returns what the owner must know when that failed. */
    var onStrategiesTried: ((List<StrategyDefinition>) -> String?)? = null

    /**
     * Shows an imported dataset around a time, or its newest bars for null. The chart holds only a part of a long
     * dataset. Wired by the research workspace, which reads the file.
     */
    var datasetPart: ((datasetId: String, asOfMs: Long?) -> Unit)? = null

    fun replayLabel(): String {
        val total = allCandles(state.activePane()).size
        val shown = replayIndex ?: return "LATEST BAR · $total bars"
        val later = drawingsOf(state.activePaneIndex).count { !it.hidden } - drawingObjects(state.activePaneIndex).count { !it.hidden }
        return "REPLAY ${shown + 1}/$total · ${MarketDataService.formatUtc(state.replayAsOfMs!!)} · future bars hidden" + if (later > 0) " · $later later drawing${if (later == 1) "" else "s"} hidden" else ""
    }

    private fun replayTo(asOfMs: Long?) {
        state = state.copy(replayAsOfMs = asOfMs, crosshairIndex = null, crosshairPaneIndex = null)
        independentCrosshair = null
        showEnds()
        persistSession()
    }

    fun toggleReplay() {
        val pane = state.activePane()
        if (state.replayAsOfMs != null) {
            replayTo(null)
            // A jump to a time put an older part of the dataset on the chart.
            val dataset = datasetFor(pane)
            if (dataset?.untilMs != null && researchRunOn(pane) == null) datasetPart?.invoke(dataset.datasetId, null)
        } else {
            val bars = allCandles(pane)
            if (bars.isNotEmpty()) replayTo(bars[(bars.size - 1 - 25).coerceAtLeast(0)].openTimeEpochMs + barMs(pane))
        }
    }

    fun stepReplay(delta: Int) {
        val pane = state.activePane()
        val bars = allCandles(pane)
        replayTo(ChartInteraction.stepReplay(bars.size, replayIndex, delta)?.let { bars[it].openTimeEpochMs + barMs(pane) })
        followRunTrade()
    }

    fun exitReplay() {
        if (state.replayAsOfMs != null) replayTo(null)
    }

    /**
     * Goes back to [text], a UTC time such as 2026-05-01 12:30. The panes then show what had ended by that time.
     * Returns why this is not possible, or null.
     */
    fun replayAt(text: String): String? {
        val time = MarketDataService.parseUtc(text) ?: return "Write a time in UTC, for example 2026-05-01 or 2026-05-01 12:30."
        val pane = state.activePane()
        val bars = allCandles(pane)
        if (bars.isEmpty()) return "This chart has no candles yet."
        val ended = ChartInteraction.endedBy(bars, barMs(pane), time)
        val dataset = datasetFor(pane)
        val first = dataset?.firstMs ?: bars.first().openTimeEpochMs
        val last = dataset?.lastMs ?: bars.last().openTimeEpochMs
        if (time < first + barMs(pane)) return "The first candle here ended at ${MarketDataService.formatUtc(first + barMs(pane))}."
        if (time >= last + barMs(pane)) return "The last candle here ended at ${MarketDataService.formatUtc(last + barMs(pane))}. Choose an earlier time."
        // Enough bars before the time for the indicators, and at least one after it.
        val part = datasetPart
        if (dataset != null && part != null && (ended == bars.size || (ended < CONTEXT_BARS && bars.first().openTimeEpochMs > first))) part(dataset.datasetId, time)
        else replayTo(time)
        return null
    }

    // ------------------------------------------------------------------ market data

    fun instrumentFor(pane: ChartPaneState): Instrument =
        instruments.firstOrNull { it.id.value == pane.instrumentId }
            ?: if (ChartDatasets.datasetId(pane.instrumentId) != null) ChartDatasets.placeholder(pane.instrumentId) else SyntheticFixtures.defaultInstrument

    fun snapshotFor(pane: ChartPaneState): SeriesSnapshot {
        val key = "${pane.instrumentId}|${pane.timeframeLabel}"
        if (isDataset(pane)) return datasets[pane.instrumentId]?.at(pane.timeframe()) ?: ChartDatasets.emptySnapshot(pane.instrumentId, pane.timeframe())
        val instrument = instrumentFor(pane)
        // A live pane without data stays empty. It never shows demo bars instead.
        if (!instrument.demoOnly) return liveStateFor(pane)?.snapshot?.let { withOlder(key, it) } ?: emptyLiveSnapshot(instrument, pane)
        return snapshotCache.getOrPut(key) { marketData.loadDemoSeries(instrument, pane.timeframe(), count = 240) }
    }

    // ------------------------------------------------------------------ live data

    fun isLive(pane: ChartPaneState = state.activePane()): Boolean = !isDataset(pane) && !instrumentFor(pane).demoOnly

    fun liveStateFor(pane: ChartPaneState): LiveSeriesState? = liveStates["${pane.instrumentId}|${pane.timeframeLabel}"]?.checkedBankState()

    private fun usableForReading(s: LiveSeriesState): Boolean = state.replayAsOfMs != null ||
        !LiveSources.isJForex(s.id.instrument) || (liveSettings.activeFor(s.id.instrument) && s.bankHealth != null && s.checkedBankState().snapshot.isLive)

    /** The chart keeps its closed bars. New live readings need a current, timestamped quote. */
    fun bankAnalysisPaused(pane: ChartPaneState = state.activePane()): Boolean =
        state.replayAsOfMs == null && isLive(pane) && LiveSources.isJForex(instrumentFor(pane)) &&
            liveStateFor(pane)?.let(::usableForReading) != true

    /** A login or a change of bridge starts a new bank session. Do not retain the old quote or clock. */
    fun clearBankFeed() {
        val bank = liveStates.filterValues { LiveSources.isJForex(it.id.instrument) }
        bank.values.firstOrNull()?.let { liveClockOffsetMs.remove(it.snapshot.feedIdentity.feedId) }
        older = older - bank.keys
        liveStates = liveStates - bank.keys
    }

    /** Wake Compose even when the network thread is stuck waiting for a response. */
    fun expireBankQuotes() {
        val expired = liveStates.filterValues { it.bankHealth != null && it.problem == null && !it.checkedBankState().snapshot.isLive }
        if (expired.isNotEmpty()) liveStates = liveStates + expired.mapValues { it.value.checkedBankState() }
    }

    /** Every pair of each connected broker, as the broker gave it. The live feed fills it after a connection. */
    var brokerPairs: Map<Broker, List<BrokerPair>> by mutableStateOf(emptyMap())
        private set

    fun publishBrokerPairs(broker: Broker, pairs: List<BrokerPair>) {
        brokerPairs = if (pairs.isEmpty()) brokerPairs - broker else brokerPairs + (broker to pairs)
    }

    /** Adds a pair of a broker that is not followed yet and shows it. The live feed sets it; null without one. */
    var openPair: ((Broker, String) -> Unit)? = null

    /** Reads the full lists of the connected brokers when they are not known yet. The live feed sets it. */
    var askPairs: (() -> Unit)? = null

    /** The newest word of the live feed to the owner, or null. */
    var liveMessage: String? by mutableStateOf(null)

    /** The brokers that give prices now. */
    fun connectedBrokers(): List<Broker> = buildList {
        if (liveSettings.bridgeActive) add(Broker.DUKASCOPY)
        if (liveSettings.active) add(Broker.BINANCE)
    }

    /**
     * What the market chooser offers: the pairs of the connected brokers and the opened datasets. The made-up demo
     * markets are there only while no broker gives prices, and the market of the active pane always.
     */
    fun pickable(): List<Instrument> {
        val live = liveSettings.instruments.filter { liveSettings.activeFor(it) }
        val shown = instrumentFor(state.activePane())
        val demo = if (live.isEmpty()) SyntheticFixtures.instruments else SyntheticFixtures.instruments.filter { it.id == shown.id }
        return demo + live + datasets.values.map { it.instrument }
    }

    /** The pairs of [broker] that the owner does not follow yet. */
    fun unfollowedPairs(broker: Broker): List<BrokerPair> {
        val mine = liveSettings.instruments.filter { Brokers.of(it) == broker }.map(Brokers::symbolAt).toSet()
        return brokerPairs[broker].orEmpty().filter { it.symbol !in mine }
    }

    /** True while the watchlist is on the screen. The feed then also follows one hour candles of every live symbol. */
    var watchlistShown: Boolean by mutableStateOf(false)

    /** The live series of the active pane, or null when it shows a past, a dataset or demo bars, or live data is off. */
    fun liveOnChart(): LiveSeriesId? = state.activePane().takeIf { state.replayAsOfMs == null && isLive(it) && liveSettings.activeFor(instrumentFor(it)) }?.let { LiveSeriesId(instrumentFor(it), it.timeframe()) }

    /** The live series the visible panes and the watchlist need; empty while live data is off. */
    fun liveWanted(): Set<LiveSeriesId> = if (!liveSettings.anyActive) emptySet() else buildSet {
        state.panes.filter(::isLive).forEach { add(LiveSeriesId(instrumentFor(it), it.timeframe())) }
        if (watchlistShown) liveSettings.instruments.forEach { add(LiveSeriesId(it, Timeframe.H1)) }
        if (isLayerVisible(ChartLayers.SNRZ)) liveOnChart()?.let { chart -> SnrzRoute.wanted().forEach { add(LiveSeriesId(chart.instrument, it)) } }
        if (readings.mode != ReadingMode.OFF) liveOnChart()?.let { chart -> comparable().filter { it.id.value in compared }.forEach { add(LiveSeriesId(it, chart.timeframe)) } }
    }.filterTo(LinkedHashSet()) { liveSettings.activeFor(it.instrument) }

    /** A live symbol in the watchlist. [price] is the newest one, [dayChangePct] compares it with 24 hours before the last finished hour. */
    class WatchedPrice(val price: Double?, val dayChangePct: Double?, val status: String, val live: Boolean, val problem: String?)

    /** Null when nothing is known about [instrument] yet. */
    fun watchedPrice(instrument: Instrument): WatchedPrice? {
        val series = liveStates.filterKeys { it.substringBefore('|') == instrument.id.value }.values
        val newest = series.minByOrNull { it.id.timeframe.minutes }?.checkedBankState() ?: return null
        // A price from after the replay time would show the future.
        if (state.replayAsOfMs != null) return WatchedPrice(null, null, "REPLAY", false, null)
        val price = newest.lastPrice ?: newest.snapshot.candles.lastOrNull()?.close
        val hours = series.firstOrNull { it.id.timeframe == Timeframe.H1 }?.snapshot?.candles.orEmpty()
        val dayAgo = hours.lastOrNull()?.let { last -> hours.firstOrNull { it.openTimeEpochMs == last.openTimeEpochMs - 23 * 3_600_000L } }
        val change = if (price != null && dayAgo != null) (price / dayAgo.open - 1) * 100 else null
        return WatchedPrice(price, change, newest.snapshot.statusBadge, newest.snapshot.isLive, newest.problem)
    }

    /** Stores the owner's choices. A pane that shows a removed instrument returns to the default one. */
    fun updateLiveSettings(next: LiveFeedSettings): Boolean {
        if (!liveStore.save(next)) return false
        liveSettings = next
        val known = next.instruments.map { it.id.value }.toSet()
        leavePanes { !canShow(it.instrumentId) }
        liveStates = liveStates.filterKeys { it.substringBefore('|') in known }
        older = older.filterKeys { it.substringBefore('|') in known }
        return true
    }

    /** Panes that match return to the default demo instrument. */
    private fun leavePanes(match: (ChartPaneState) -> Boolean) {
        if (state.panes.none(match)) return
        state = state.copy(panes = state.panes.map { if (match(it)) it.copy(instrumentId = SyntheticFixtures.defaultInstrument.id.value) else it }, replayAsOfMs = null)
        independentCrosshair = null
        viewportRevision++
        persistSession()
    }

    // ------------------------------------------------------------------ imported datasets

    /** Name of the instrument in texts and research series. The ID of a dataset pane is not a name. */
    fun symbolOf(pane: ChartPaneState): String = if (isDataset(pane)) instrumentFor(pane).symbol else pane.instrumentId

    fun isDataset(pane: ChartPaneState = state.activePane()): Boolean = ChartDatasets.datasetId(pane.instrumentId) != null

    fun datasetFor(pane: ChartPaneState = state.activePane()): ChartDataset? = datasets[pane.instrumentId]

    /** Datasets the panes show, read or not. */
    fun datasetsWanted(): Set<String> = state.panes.mapNotNullTo(LinkedHashSet()) { ChartDatasets.datasetId(it.instrumentId) }

    fun openedDatasets(): List<ChartDataset> = datasets.values.toList()

    /** Gives the panes the bars of [dataset]; with [open] the active pane changes to it. Bars of datasets that no pane shows are let go. */
    fun publishDataset(dataset: ChartDataset, open: Boolean) {
        val id = dataset.instrument.id.value
        // Another part of the file is another picture.
        if (datasets[id]?.series?.candles?.firstOrNull()?.openTimeEpochMs != dataset.series.candles.firstOrNull()?.openTimeEpochMs) views.keys.removeAll { it.substringAfter('|').substringBeforeLast('|') == id }
        datasets = datasets + (id to dataset)
        // A replay goes on when the new bars reach past its time.
        val asOf = state.replayAsOfMs
        val pane = state.activePane()
        if (open || (asOf != null && pane.instrumentId == id && ChartInteraction.endedBy(allCandles(pane), barMs(pane), asOf) !in 1 until allCandles(pane).size)) exitReplay()
        if (open) updateActivePane(instrumentId = id, timeframeLabel = dataset.series.timeframe.label)
        datasets = datasets.filterKeys { key -> state.panes.any { it.instrumentId == key } }
    }

    /** The dataset cannot be shown any more. */
    fun dropDataset(datasetId: String) {
        val id = ChartDatasets.instrumentId(datasetId)
        datasets = datasets - id
        leavePanes { it.instrumentId == id }
    }

    /** Takes new states from the live feed; [clockOffsetMs] is exchange time minus phone time. */
    fun publishLive(states: List<LiveSeriesState>, clockOffsetMs: Long?) {
        // The states of one call come from one source.
        val feed = states.firstOrNull()?.let { LiveSources.identity(it.id.instrument).feedId }
        if (feed != null && clockOffsetMs != null) liveClockOffsetMs[feed] = clockOffsetMs
        val known = liveSettings.instruments.map { it.id }.toSet()
        val next = LinkedHashMap(liveStates)
        for (s in states) {
            if (s.id.instrument.id !in known) continue
            val key = "${s.id.instrument.id.value}|${s.id.timeframe.label}"
            val held = next[key]?.snapshot?.candles?.firstOrNull()?.openTimeEpochMs
            // A series that started again begins later. During a replay the pane keeps the candles it has.
            if (state.replayAsOfMs != null && held != null && s.snapshot.candles.firstOrNull()?.openTimeEpochMs != held) continue
            keepDropped(key, next[key]?.snapshot?.candles.orEmpty(), s.snapshot.candles)
            next[key] = s
        }
        liveStates = next
    }

    /**
     * The clock of the phone, without the offset of an exchange. Every source that measures its own offset to an exchange starts
     * from it, so the whole app has one clock, and a test that sets it sets the time of everything.
     */
    fun phoneNowMs(): Long = wallClockMs()

    /** The time of the exchanges, whatever the chart shows. */
    fun realNowMs(): Long = wallClockMs() + (liveClockOffsetMs.values.firstOrNull() ?: 0L)

    /** Exchange time while the active pane is live, the clock of the phone for a dataset, else the fixed time of the demo. */
    fun marketNowMs(): Long = when {
        isLive() -> wallClockMs() + (liveClockOffsetMs[LiveSources.identity(instrumentFor(state.activePane())).feedId] ?: 0L)
        isDataset() -> wallClockMs()
        else -> nowMs()
    }

    /** What the chart may call its data. A replay is never live. */
    fun feedBadge(pane: ChartPaneState): String {
        val snapshot = snapshotFor(pane)
        return when {
            state.replayAsOfMs == null || snapshot.isSynthetic -> snapshot.statusBadge
            isDataset(pane) -> "REPLAY OF IMPORTED HISTORY"
            else -> "REPLAY OF REAL DATA"
        }
    }

    private fun emptyLiveSnapshot(instrument: Instrument, pane: ChartPaneState): SeriesSnapshot {
        val on = liveSettings.activeFor(instrument)
        val feed = LiveSources.identity(instrument)
        val connection = if (on) MarketConnectionState.CONNECTING else MarketConnectionState.DISCONNECTED
        return SeriesSnapshot(
            feedIdentity = feed,
            instrumentId = instrument.id,
            timeframe = pane.timeframe(),
            candles = emptyList(),
            quote = null,
            quality = null,
            connectionState = connection,
            liveStatusLabel = connection.label,
            sourceLabel = if (on) "${instrument.displayName}: waiting for the first bars" else "${instrument.displayName}: live data is switched off",
            asOfLabel = "No data",
            isSynthetic = false,
            volumeSemantics = if (LiveSources.isJForex(instrument)) VolumeSemantics.QUOTED else VolumeSemantics.CENTRALIZED_EXCHANGE,
        )
    }

    fun allCandles(pane: ChartPaneState): List<com.fot.core.model.Candle> = snapshotFor(pane).candles

    fun candlesFor(paneIndex: Int, pane: ChartPaneState = state.panes.getOrElse(paneIndex) { state.activePane() }): List<com.fot.core.model.Candle> {
        return ChartInteraction.asOfWindow(allCandles(pane), barMs(pane), state.replayAsOfMs)
    }

    // ------------------------------------------------------------------ V5 C03 research and trading overlays

    /** Trade selected in the trade list or on the chart; the list row and the chart bracket highlight together. */
    var selectedTradeId: String? by mutableStateOf(null)

    /** Read-only research lookup for annotation evidence. Wired by the Quant OS controller; NONE until then. */
    var evidenceResolver: EvidenceResolver = EvidenceResolver.NONE

    /** Paper engine output for a symbol and timeframe. Wired by the Quant OS controller; reads only. */
    var paperOverlaySource: (symbol: String, timeframeLabel: String) -> PaperChartOverlay? = { _, _ -> null }

    /** The evidence sheet or side panel, when open. */
    var evidenceOpen: EvidenceResolution? by mutableStateOf(null)

    /** Drawing whose evidence link prompt is open. */
    var evidenceLinkDrawingId: String? by mutableStateOf(null)

    /** Shown when a level-of-detail build failed and zoom fell back to the exact-bar cap. */
    var lodNotice: String? by mutableStateOf(null)

    private val lodCache = LodCache()
    private val fingerprintCache = boundedCache<String>(256)
    private val htfCache = HashMap<String, List<HtfBar>>()

    fun backtestTradeOverlays(pane: ChartPaneState): List<TradeOverlay> =
        backtest?.takeIf { it.symbol == pane.instrumentId && it.timeframeLabel == pane.timeframeLabel }
            ?.report?.trades.orEmpty().map { TradeOverlayAdapters.fromBacktest(it) }

    fun paperOverlay(pane: ChartPaneState): PaperChartOverlay? =
        runCatching { paperOverlaySource(pane.instrumentId, pane.timeframeLabel) }.noted("Paper trades on the chart").getOrNull()

    /**
     * The approved rule of the market of a pane, on its finished bars. Wired by the Quant OS controller, which answers
     * with what it has and works out a new answer away from the main thread.
     */
    var ruleLayerSource: (pane: ChartPaneState, bars: List<Candle>) -> RuleLayerView? = { _, _ -> null }

    /** False after the owner hid the signals of the approved rule. The chip stays. */
    var ruleSignalsShown: Boolean by mutableStateOf(true)

    /** The approved rule of the market of [pane], or null. Only live bars go on, so a dataset or demo chart has none. */
    fun ruleLayer(pane: ChartPaneState): RuleLayerView? {
        if (!isLive(pane)) return null
        val index = state.panes.indexOf(pane).coerceAtLeast(0)
        return runCatching { ruleLayerSource(pane, candlesFor(index, pane)) }.noted("The approved rule on the chart").getOrNull()
    }

    /** Every trade overlay shown on [pane]: a research run, backtest trades, then paper trades. A replay hides what comes later. */
    fun tradeOverlays(pane: ChartPaneState): List<TradeOverlay> {
        playerOn(pane)?.let { return it.run.overlays(it.at) }
        val paper = paperOverlay(pane)
        val run = researchRunOn(pane)
        val others = backtestTradeOverlays(pane) + paper?.closedTrades.orEmpty() + listOfNotNull(paper?.openTrade)
        if (state.replayAsOfMs == null) return run?.trades.orEmpty() + others
        val last = candlesFor(state.panes.indexOf(pane).coerceAtLeast(0), pane).lastOrNull()?.openTimeEpochMs ?: return emptyList()
        // The last bar of the pane is complete, and it can hold several bars of the run.
        val runBar = run?.let { last + barMs(pane) - it.barMs } ?: last
        return run?.trades.orEmpty().mapNotNull { it.asOf(runBar) } + others.mapNotNull { it.asOf(last) }
    }

    // ------------------------------------------------------------------ a research run on the chart

    private var run: ResearchRunView? by mutableStateOf(null)

    /** The research run whose bars [pane] shows, or null. */
    fun researchRunOn(pane: ChartPaneState = state.activePane()): ResearchRunView? =
        run?.takeIf { it.run.datasetId == ChartDatasets.datasetId(pane.instrumentId) && datasetFor(pane)?.untilMs == it.window.toMs }

    /** Shows the trades of one test window. The bars until the end of the window must be on the chart. */
    fun showResearchRun(view: ResearchRunView) {
        run = view
        selectedTradeId = null
        if (!isLayerVisible(ChartLayers.STRATEGY_SIGNALS)) toggleLayer(ChartLayers.STRATEGY_SIGNALS)
        if (view.trades.isEmpty()) lookAt(view.window.fromMs) else selectRunTrade(1)
    }

    fun closeResearchRun() {
        val closed = run ?: return
        run = null
        selectedTradeId = null
        exitReplay()
        closed.close()
    }

    /** Goes [step] trades on. During a replay the chart stops at the bar before the entry, so the trade is still unknown. */
    fun selectRunTrade(step: Int) {
        val view = researchRunOn() ?: return
        if (view.trades.isEmpty()) return
        val now = view.trades.indexOfFirst { it.tradeId == selectedTradeId }
        val next = (if (now >= 0) now + step else if (step >= 0) 0 else view.trades.lastIndex).coerceIn(view.trades.indices)
        selectedTradeId = view.trades[next].tradeId
        val entry = view.trades[next].entry.timeMs
        if (state.replayAsOfMs != null) replayUntil(entry) else lookAt(entry)
    }

    /** Selects the trade that a replay has just reached. */
    private fun followRunTrade() {
        val view = researchRunOn() ?: return
        val known = tradeOverlays(state.activePane()).mapTo(HashSet()) { it.tradeId }
        val reached = view.trades.indexOfLast { it.tradeId in known }
        if (reached > view.trades.indexOfFirst { it.tradeId == selectedTradeId }) selectedTradeId = view.trades[reached].tradeId
    }

    /** Hides every bar that had not ended at [timeMs]. */
    fun replayUntil(timeMs: Long) {
        if (allCandles(state.activePane()).isNotEmpty()) replayTo(timeMs)
    }

    /** Moves the active pane so that the bar at [timeMs] is in the middle. */
    private fun lookAt(timeMs: Long) {
        val index = state.activePaneIndex
        val pane = state.activePane()
        val bars = candlesFor(index, pane)
        if (bars.isEmpty()) return
        val now = viewportFor(index, pane, bars.size)
        val ahead = placesAhead(index, pane)
        hold(index, pane, now.copy(firstVisibleIndex = barAt(bars, timeMs) - now.places / 2).clamp(bars.size, ahead), bars.size, ahead)
        viewportRevision++
        glides++
    }

    /** Moves and zooms the active pane so that the bars from [fromMs] to [toMs] fill the middle of it. False when the chart has none of them. */
    fun showPeriod(fromMs: Long, toMs: Long): Boolean {
        val index = state.activePaneIndex
        val pane = state.activePane()
        val bars = candlesFor(index, pane)
        if (bars.isEmpty() || toMs < fromMs || toMs < bars.first().openTimeEpochMs || fromMs >= bars.last().openTimeEpochMs + barMs(pane)) return false
        val ahead = placesAhead(index, pane)
        val after = ((toMs - bars.last().openTimeEpochMs) / barMs(pane)).coerceIn(0L, ahead.toLong()).toInt()
        val (first, last) = barAt(bars, fromMs) to barAt(bars, toMs) + after
        val count = ((last - first + 1) * 3L / 2).coerceIn(ChartInteraction.MIN_VISIBLE_BARS * 2L, ChartInteraction.MAX_VISIBLE_BARS.toLong()).toInt()
        hold(index, pane, ChartViewport((first + last + 1 - count) / 2, count).clamp(bars.size, ahead), bars.size, ahead)
        viewportRevision++
        glides++
        return true
    }

    /** The market of [paneIndex] as research names it. */
    fun liveMarket(paneIndex: Int = state.activePaneIndex): LiveMarket {
        val pane = state.panes.getOrElse(paneIndex) { state.activePane() }
        return LiveMarket(symbolOf(pane), pane.timeframe().label, ChartDatasets.datasetId(pane.instrumentId).orEmpty(), snapshotFor(pane).isSynthetic)
    }

    /** The bars that the active pane shows now, or null without bars. */
    fun shownPeriod(): LiveCamera.Period? {
        val index = state.activePaneIndex
        val pane = state.activePane()
        val bars = candlesFor(index, pane)
        if (bars.isEmpty()) return null
        val port = viewportFor(index, pane, bars.size)
        val first = port.firstVisibleIndex.coerceIn(0, bars.lastIndex)
        return LiveCamera.Period(bars[first].openTimeEpochMs, bars[(first + port.visibleCount - 1).coerceIn(first, bars.lastIndex)].openTimeEpochMs + barMs(pane))
    }

    /** Fills the active pane with the bars from [fromMs] to [toMs]: the camera of running research. False when the chart has none of them. */
    fun followPeriod(fromMs: Long, toMs: Long): Boolean {
        val index = state.activePaneIndex
        val pane = state.activePane()
        val bars = candlesFor(index, pane)
        if (bars.isEmpty() || toMs <= fromMs || toMs < bars.first().openTimeEpochMs || fromMs >= bars.last().openTimeEpochMs + barMs(pane)) return false
        val (first, last) = barAt(bars, fromMs) to barAt(bars, toMs - 1)
        val most = if (last - first >= ChartInteraction.MAX_VISIBLE_BARS) mostBars(index, pane) else ChartInteraction.MAX_VISIBLE_BARS
        val ahead = placesAhead(index, pane)
        hold(index, pane, ChartViewport(first, (last - first + 1).coerceIn(ChartInteraction.MIN_VISIBLE_BARS * 2, most)).clamp(bars.size, ahead), bars.size, ahead)
        viewportRevision++
        glides++
        return true
    }

    private fun barAt(bars: List<com.fot.core.model.Candle>, timeMs: Long): Int =
        bars.binarySearchBy(timeMs) { it.openTimeEpochMs }.let { if (it >= 0) it else (-it - 2).coerceAtLeast(0) }

    fun selectTrade(tradeId: String?) {
        selectedTradeId = tradeId
    }

    /** Chart tap: selects the trade whose bracket spans the tapped bar time, if any. Returns the selected id. */
    fun selectTradeAt(pane: ChartPaneState, timeMs: Long): String? {
        val trades = tradeOverlays(pane)
        if (trades.isEmpty()) return null
        val last = allCandles(pane).lastOrNull()?.openTimeEpochMs ?: timeMs
        val hit = TradeOverlaySpec.tradeAt(trades, timeMs, last) ?: return null
        selectedTradeId = hit.tradeId
        return hit.tradeId
    }

    fun datasetIdFor(pane: ChartPaneState): String = "${pane.instrumentId}|${pane.timeframeLabel}|${snapshotFor(pane).feedIdentity.feedId}"

    /**
     * Fingerprint (DatasetFingerprint v2) of [pane]'s series up to [anchorTimeMs], excluding the developing
     * last bar. Appending bars does not change it; re-importing different history does.
     */
    fun fingerprintUpTo(pane: ChartPaneState, anchorTimeMs: Long): String? {
        val all = allCandles(pane)
        if (all.isEmpty()) return null
        val key = "${datasetIdFor(pane)}|$anchorTimeMs|${all.size}|${all.first().openTimeEpochMs}"
        return fingerprintCache.getOrPut(key) {
            val closed = all.subList(0, all.size - 1).filter { it.openTimeEpochMs <= anchorTimeMs }
            DatasetFingerprint.v2(closed, pane.timeframe().minutes)
        }
    }

    private fun currentFingerprintFor(ref: EvidenceRef, obj: DrawingObject): String? {
        val pane = state.panes.firstOrNull { datasetIdFor(it) == ref.datasetId } ?: return null
        val anchor = obj.anchors.minOfOrNull { it.timeMs } ?: return null
        return fingerprintUpTo(pane, anchor)
    }

    /**
     * Links [drawingId] to a research item. The item must exist. The link records the pane's dataset ID and
     * the fingerprint of the series up to the drawing's first anchor. Returns an error message, or null on success.
     */
    fun linkEvidence(paneIndex: Int, drawingId: String, kind: EvidenceKind, id: String): String? {
        val obj = drawingById(paneIndex, drawingId) ?: return "Drawing not found."
        if (obj.locked) return "Unlock the drawing before linking evidence."
        val trimmed = id.trim()
        val candidate = EvidenceRef(kind, trimmed)
        if (EvidenceRef.validate(candidate).isNotEmpty()) return "Enter a valid ${kind.label.lowercase()} ID."
        if (runCatching { evidenceResolver.resolve(kind, trimmed) }.getOrNull() == null) {
            return "${EvidenceResolution.REFERENCE_NOT_FOUND}: no ${kind.label.lowercase()} with ID $trimmed."
        }
        val pane = state.panes.getOrElse(paneIndex) { state.activePane() }
        val anchor = obj.anchors.minOfOrNull { it.timeMs } ?: return "Drawing has no anchor."
        val ref = candidate.copy(datasetId = datasetIdFor(pane), datasetFingerprint = fingerprintUpTo(pane, anchor))
        val editor = editorFor(paneIndex)
        if (!editor.setEvidence(drawingId, ref)) return "Could not link evidence."
        afterDrawingChange(paneIndex)
        evidenceLinkDrawingId = null
        return null
    }

    fun unlinkEvidence(paneIndex: Int, drawingId: String): Boolean {
        val obj = drawingById(paneIndex, drawingId) ?: return false
        if (obj.locked || obj.evidenceRef == null) return false
        val changed = editorFor(paneIndex).setEvidence(drawingId, null)
        if (changed) afterDrawingChange(paneIndex)
        return changed
    }

    /** Opens the evidence of [drawingId]. A missing item opens the sheet with "Reference not found"; it never throws. */
    fun openEvidence(paneIndex: Int, drawingId: String): EvidenceResolution? {
        val obj = drawingById(paneIndex, drawingId) ?: return null
        val ref = obj.evidenceRef ?: return null
        val resolution = EvidenceResolution.resolve(ref, evidenceResolver, currentFingerprintFor(ref, obj))
        evidenceOpen = resolution
        return resolution
    }

    fun closeEvidence() {
        evidenceOpen = null
    }

    /** Higher-timeframe bars for [candles] (already as-of the replay time), point-in-time correct. */
    fun htfBars(pane: ChartPaneState, candles: List<com.fot.core.model.Candle>): List<HtfBar> {
        val baseMinutes = pane.timeframe().minutes
        val htf = HigherTimeframe.defaultFor(baseMinutes) ?: return emptyList()
        if (candles.isEmpty()) return emptyList()
        val key = "${datasetIdFor(pane)}|$htf|${candles.size}|${candles.last().openTimeEpochMs}|${candles.last().close}"
        if (htfCache.size > 16) htfCache.clear()
        return htfCache.getOrPut(key) {
            HigherTimeframe.aggregate(candles, baseMinutes * 60_000L, htf * 60_000L, asOfIndex = candles.lastIndex)
        }
    }

    fun htfLabel(pane: ChartPaneState): String? = HigherTimeframe.defaultFor(pane.timeframe().minutes)?.let { HigherTimeframe.label(it) }

    /** The level-of-detail pyramid for [pane]'s full series, keyed by its dataset fingerprint. */
    fun lodFor(pane: ChartPaneState, series: List<com.fot.core.model.Candle> = candlesFor(state.panes.indexOf(pane).coerceAtLeast(0), pane)): LodBuildResult {
        // Built over the displayed series (as-of the replay time), so no bucket ever holds a future bar.
        val all = series
        val fpKey = "lod|${datasetIdFor(pane)}|${all.size}|${all.firstOrNull()?.openTimeEpochMs}|${all.lastOrNull()?.openTimeEpochMs}"
        val fingerprint = fingerprintCache.getOrPut(fpKey) { DatasetFingerprint.v2(all, pane.timeframe().minutes) }
        return lodCache.getOrBuild(fingerprint) { all }
    }

    // ------------------------------------------------------------------ indicators

    fun availableIndicators(): List<IndicatorMetadata> = IndicatorRegistry.all.map { it.metadata }

    fun indicatorMetadata(id: String): IndicatorMetadata? = IndicatorRegistry.get(id)?.metadata

    /** Like [indicatorMetadata], also for a line that shows a formula. */
    fun metadataOf(config: IndicatorDisplayConfig): IndicatorMetadata? = config.indicator()?.metadata

    private fun hasTradedVolume(pane: ChartPaneState) = snapshotFor(pane).volumeSemantics == VolumeSemantics.CENTRALIZED_EXCHANGE

    fun indicatorResult(pane: ChartPaneState, config: IndicatorDisplayConfig): IndicatorResult? {
        val candles = allCandles(pane)
        val key = "${pane.instrumentId}|${pane.timeframeLabel}|${candles.size}|${candles.lastOrNull()?.openTimeEpochMs}|${config.indicatorId}|${config.params}"
        return indicatorCache.getOrPut(key) {
            runCatching { config.indicator(hasTradedVolume(pane))?.calculate(IndicatorInput(candles, config.params)) }.noted("Indicator ${config.indicatorId}").getOrNull()
        }
    }

    /** The values of an indicator that is not on the chart, with its usual settings. */
    internal fun tryIndicator(id: String, candles: List<com.fot.core.model.Candle>): IndicatorResult? =
        runCatching { IndicatorRegistry.get(id)?.calculate(IndicatorInput(candles, indicatorMetadata(id)!!.params.associate { it.key to it.defaultValue })) }.noted("Indicator $id").getOrNull()

    private fun activeIndicators(candles: List<com.fot.core.model.Candle>): List<IndicatorDisplayConfig> = state.activePane().indicators

    fun addIndicator(indicatorId: String) {
        val meta = indicatorMetadata(indicatorId) ?: return
        val pane = state.activePane()
        if (pane.indicators.any { it.indicatorId == indicatorId }) {
            setIndicatorVisible(indicatorId, true)
            return
        }
        val cfg = IndicatorDisplayConfig(
            indicatorId = indicatorId,
            label = meta.name,
            params = meta.params.associate { it.key to it.defaultValue },
        )
        updatePaneIndicators(pane.indicators + cfg)
    }

    /** Draws [text] under the active pane. Returns why that is not possible, or null. */
    fun addFormula(text: String): String? {
        val meta = try { FormulaIndicator.of(text).metadata } catch (e: FactorSyntaxException) { return e.message ?: "The formula is not valid." }
        val pane = state.activePane()
        if (pane.indicators.any { it.indicatorId == meta.id }) { setIndicatorVisible(meta.id, true); return null }
        updatePaneIndicators(pane.indicators + IndicatorDisplayConfig(indicatorId = meta.id, label = meta.name.let { if (it.length > MAX_FORMULA_LABEL) it.take(MAX_FORMULA_LABEL) + "…" else it },
            params = meta.params.associate { it.key to it.defaultValue }, displayOptions = mapOf(FormulaIndicator.OPTION to meta.name)))
        return null
    }

    /** Adds and removes indicators of the active pane in one step. Returns why that is not possible, or null; then nothing changed. */
    fun changeIndicators(add: List<IndicatorDisplayConfig>, remove: List<String>): String? {
        val now = state.activePane().indicators
        remove.firstOrNull { id -> now.none { it.indicatorId == id } }?.let { return "The chart does not show $it." }
        val next = now.filterNot { i -> i.indicatorId in remove || add.any { it.indicatorId == i.indicatorId } } + add
        if (next.size > MAX_INDICATORS && next.size > now.size) return "The chart would have ${next.size} indicators, and $MAX_INDICATORS are readable at most. Remove some."
        if (next != now) updatePaneIndicators(next)
        return null
    }

    fun removeIndicator(indicatorId: String) {
        updatePaneIndicators(state.activePane().indicators.filterNot { it.indicatorId == indicatorId })
    }

    fun setIndicatorVisible(indicatorId: String, visible: Boolean) {
        updatePaneIndicators(state.activePane().indicators.map { if (it.indicatorId == indicatorId) it.copy(visible = visible) else it })
    }

    fun toggleIndicatorVisible(indicatorId: String) {
        updatePaneIndicators(state.activePane().indicators.map { if (it.indicatorId == indicatorId) it.copy(visible = !it.visible) else it })
    }

    fun updateIndicatorParam(indicatorId: String, key: String, value: Double) {
        val meta = state.activePane().indicators.firstOrNull { it.indicatorId == indicatorId }?.let(::metadataOf) ?: return
        val spec = meta.params.firstOrNull { it.key == key } ?: return
        val clamped = value.coerceIn(spec.min, spec.max).let { if (spec.integerOnly) kotlin.math.round(it) else it }
        updatePaneIndicators(
            state.activePane().indicators.map { cfg ->
                if (cfg.indicatorId == indicatorId) cfg.copy(params = cfg.params + (key to clamped)) else cfg
            },
        )
    }

    private fun updatePaneIndicators(next: List<IndicatorDisplayConfig>) {
        val activeIdx = state.activePaneIndex
        val shown = state.activePane().indicators.filter { it.visible }.map { it.indicatorId }
        val added = next.filter { it.visible && it.indicatorId !in shown }
        added.forEach { news.add(ChartNews.indicator(activeIdx, it.indicatorId)) }
        state = state.copy(
            panes = state.panes.mapIndexed { index, pane ->
                if (index == activeIdx) pane.copy(indicators = next) else pane
            },
        )
        if (added.isNotEmpty()) showLayer(ChartLayers.INDICATORS)
        persistSession()
    }

    // ------------------------------------------------------------------ AI / SMC / order flow

    fun analysisFor(pane: ChartPaneState = state.activePane()): MarketAnalysis {
        val candles = if (bankAnalysisPaused(pane)) emptyList() else candlesFor(state.panes.indexOf(pane).coerceAtLeast(0), pane)
        val snapshot = snapshotFor(pane)
        val key = "${pane.instrumentId}|${pane.timeframeLabel}|${candles.size}|${candles.lastOrNull()?.openTimeEpochMs ?: 0L}"
        return analysisCache.getOrPut(key) {
            intelligenceEngine.analyze(
                IntelligenceRequest(
                    instrumentSymbol = pane.instrumentId,
                    timeframeLabel = pane.timeframeLabel,
                    candles = candles,
                    timeframeMinutes = pane.timeframe().minutes,
                    feedId = snapshot.feedIdentity.feedId,
                    feedSourceLabel = snapshot.sourceLabel,
                    isSyntheticInput = snapshot.isSynthetic,
                    generatedAtEpochMs = (candles.lastOrNull()?.openTimeEpochMs ?: nowMs()) + pane.timeframe().minutes * 60_000L,
                ),
            )
        }
    }

    fun smcEvidenceFor(pane: ChartPaneState = state.activePane(), limit: Int = 14): List<SmcEvidence> {
        if (bankAnalysisPaused(pane)) return emptyList()
        val candles = candlesFor(state.panes.indexOf(pane).coerceAtLeast(0), pane)
        val key = "${pane.instrumentId}|${pane.timeframeLabel}|${candles.size}|${candles.lastOrNull()?.openTimeEpochMs ?: 0L}"
        val all = smcCache.getOrPut(key) { runCatching { SmcDetector.detectAll(candles) }.noted("Market structure on the chart").getOrDefault(emptyList()) }
        return all.sortedByDescending { it.toIndex }.take(limit)
    }

    fun orderFlowFor(pane: ChartPaneState = state.activePane()): OrderFlowSnapshot? {
        if (bankAnalysisPaused(pane)) return null
        val candles = candlesFor(state.panes.indexOf(pane).coerceAtLeast(0), pane)
        if (candles.isEmpty()) return null
        val key = "${pane.instrumentId}|${pane.timeframeLabel}|${candles.size}|${candles.lastOrNull()?.openTimeEpochMs ?: 0L}"
        return orderFlowCache[key] ?: runCatching { OrderFlowAnalytics.analyze(candles) }.noted("Order flow on the chart").getOrNull()?.also { orderFlowCache[key] = it }
    }

    fun volumeSemanticsLabel(pane: ChartPaneState = state.activePane()): String = when (snapshotFor(pane).volumeSemantics) {
        VolumeSemantics.SYNTHETIC_FIXTURE -> "Synthetic fixture volume (not real market volume)"
        VolumeSemantics.BROKER_TICK -> "Broker tick volume (not centralized exchange volume)"
        VolumeSemantics.QUOTED -> "Quoted volume (offered, not traded)"
        VolumeSemantics.CENTRALIZED_EXCHANGE -> "Centralized exchange volume"
        VolumeSemantics.UNKNOWN -> "Volume of unknown meaning"
        VolumeSemantics.UNSUPPORTED -> "Volume not supported by this feed"
    }

    fun priceStep(pane: ChartPaneState = state.activePane()): Double {
        val tick = instrumentFor(pane).tickSize
        return if (tick > 0.0) tick * 10 else 0.0001
    }

    fun barMs(pane: ChartPaneState = state.activePane()): Long = pane.timeframe().minutes * 60_000L

    // ------------------------------------------------------------------ drawings

    fun drawingGroupKey(paneIndex: Int): String = if (state.sharedDrawings) "shared" else "pane_${paneIndex + 1}"

    private fun editorFor(paneIndex: Int): DrawingEditor {
        val key = drawingGroupKey(paneIndex)
        return editors.getOrPut(key) { DrawingEditor(drawingStore.loadGroup(key), clock = nowMs) }
    }

    fun editor(paneIndex: Int): DrawingEditor = editorFor(paneIndex)

    /** The drawings of the instrument in the pane. */
    private fun drawingsOf(paneIndex: Int): List<DrawingObject> {
        drawingsRevision
        val symbol by lazy { state.panes.getOrNull(paneIndex)?.let(::symbolOf) }
        return editorFor(paneIndex).state.objects.filter { it.symbol.isEmpty() || it.symbol == symbol }
    }

    /** The drawings that the pane shows. A replay leaves out those that show something of a later time. */
    fun drawingObjects(paneIndex: Int): List<DrawingObject> {
        val all = drawingsOf(paneIndex)
        val asOf = state.replayAsOfMs ?: return all
        val barMs = barMs(state.panes.getOrNull(paneIndex) ?: return all)
        return all.filter { it.knownAt(asOf, barMs) }
    }

    /** The end of the last bar that a drawing at [anchors] is taken from: its last bar, or the last bar in the pane when it reaches further. */
    private fun seenUntil(paneIndex: Int, anchors: List<DrawingAnchor>): Long {
        val pane = state.panes.getOrNull(paneIndex) ?: return 0L
        return minOf(shownUntil(pane), (anchors.maxOfOrNull { it.timeMs } ?: 0L) + barMs(pane))
    }

    /** Adds a finished drawing, as Master AI makes it. It is one step for undo and keeps the selection of the owner. A pattern says itself when it was known. */
    fun addDrawing(paneIndex: Int, drawing: DrawingObject): Boolean {
        val editor = editorFor(paneIndex)
        val selected = editor.state.selectedId
        if (!editor.addExisting(drawing.copy(groupKey = drawingGroupKey(paneIndex), seenUntilMs = maxOf(drawing.seenUntilMs, seenUntil(paneIndex, drawing.anchors))))) return false
        editor.select(selected)
        news.add(drawing.id)
        showLayer(ChartLayers.DRAWINGS)
        afterDrawingChange(paneIndex)
        return true
    }

    fun deleteDrawing(paneIndex: Int, id: String): Boolean {
        val drawing = drawingObjects(paneIndex).firstOrNull { it.id == id }
        if (!editorFor(paneIndex).delete(id)) return false
        drawing?.let(news::leave)
        afterDrawingChange(paneIndex)
        return true
    }

    private fun afterDrawingChange(paneIndex: Int) {
        val editor = editorFor(paneIndex)
        if (persist) drawingStore.saveGroup(drawingGroupKey(paneIndex), editor.state.objects)
        drawingsRevision++
        state = state.copy(selectedDrawingId = editor.state.selectedId)
    }

    fun selectDrawing(paneIndex: Int, id: String?) {
        editorFor(paneIndex).select(id)
        val selectedId = editorFor(paneIndex).state.selectedId
        state = state.copy(selectedDrawingId = selectedId)
        drawingsRevision++
    }

    fun setDrawingTool(tool: DrawingTool?) {
        if (tool != null) {
            editorFor(state.activePaneIndex).select(null)
            showLayer(ChartLayers.DRAWINGS)
        }
        state = state.copy(
            activeDrawingTool = tool?.name,
            selectedDrawingId = if (tool != null) null else state.selectedDrawingId,
        )
        drawingsRevision++
    }

    fun addDrawing(paneIndex: Int, tool: DrawingTool, anchors: List<DrawingAnchor>): DrawingObject? {
        val editor = editorFor(paneIndex)
        val obj = editor.add(tool, anchors, groupKey = drawingGroupKey(paneIndex), symbol = state.panes.getOrNull(paneIndex)?.let(::symbolOf).orEmpty(), seenUntilMs = seenUntil(paneIndex, anchors)) ?: return null
        editor.select(obj.id)
        news.add(obj.id)
        state = state.copy(activeDrawingTool = null, selectedDrawingId = obj.id)
        afterDrawingChange(paneIndex)
        return obj
    }

    fun drawingById(paneIndex: Int, id: String?): DrawingObject? {
        drawingsRevision
        if (id == null) return null
        return drawingObjects(paneIndex).firstOrNull { it.id == id }
    }

    private fun editSelected(paneIndex: Int, block: (DrawingEditor, String) -> Boolean): Boolean {
        val editor = editorFor(paneIndex)
        // A drawing that this chart does not show cannot be changed from it.
        val id = drawingById(paneIndex, state.selectedDrawingId)?.id ?: return false
        val changed = block(editor, id)
        if (changed) afterDrawingChange(paneIndex)
        return changed
    }

    fun nudgeSelectedDrawing(paneIndex: Int, deltaBars: Int, deltaPriceSteps: Int): Boolean {
        val obj = drawingById(paneIndex, state.selectedDrawingId) ?: return false
        if (obj.locked) return false
        val pane = state.panes.getOrElse(paneIndex) { state.activePane() }
        return editSelected(paneIndex) { editor, id ->
            editor.move(id, deltaBars * barMs(pane), deltaPriceSteps * priceStep(pane)) { seenUntil(paneIndex, it) }
        }
    }

    fun nudgeSelectedAnchor(paneIndex: Int, anchorIndex: Int, deltaBars: Int, deltaPriceSteps: Int): Boolean {
        val obj = drawingById(paneIndex, state.selectedDrawingId) ?: return false
        if (obj.locked) return false
        val anchor = obj.anchors.getOrNull(anchorIndex) ?: return false
        val pane = state.panes.getOrElse(paneIndex) { state.activePane() }
        return editSelected(paneIndex) { editor, id ->
            editor.moveAnchor(
                id,
                anchorIndex,
                DrawingAnchor(anchor.timeMs + deltaBars * barMs(pane), (anchor.price + deltaPriceSteps * priceStep(pane)).coerceAtLeast(1e-9)),
            ) { seenUntil(paneIndex, it) }
        }
    }

    fun toggleSelectedLock(paneIndex: Int): Boolean = editSelected(paneIndex) { editor, id -> editor.toggleLock(id) }

    fun toggleSelectedHidden(paneIndex: Int): Boolean = editSelected(paneIndex) { editor, id -> editor.toggleHidden(id) }

    fun deleteSelectedDrawing(paneIndex: Int): Boolean {
        val drawing = drawingById(paneIndex, state.selectedDrawingId)
        return editSelected(paneIndex) { editor, id -> editor.delete(id) }.also { if (it) drawing?.let(news::leave) }
    }

    fun duplicateSelectedDrawing(paneIndex: Int): Boolean = editSelected(paneIndex) { editor, id ->
        val copy = editor.duplicate(id) ?: return@editSelected false
        editor.select(copy.id)
        news.add(copy.id)
        true
    }

    fun undoDrawing(paneIndex: Int): Boolean = stepDrawing(paneIndex, DrawingEditor::undo, DrawingEditor::redo)

    fun redoDrawing(paneIndex: Int): Boolean = stepDrawing(paneIndex, DrawingEditor::redo, DrawingEditor::undo)

    /** A step that would change only drawings of another instrument is taken back, because nobody would see it. */
    private fun stepDrawing(paneIndex: Int, move: (DrawingEditor) -> Boolean, back: (DrawingEditor) -> Boolean): Boolean {
        val editor = editorFor(paneIndex)
        val before = drawingObjects(paneIndex)
        if (!move(editor)) return false
        val seen = drawingObjects(paneIndex) != before
        if (!seen) back(editor)
        afterDrawingChange(paneIndex)
        return seen
    }

    fun setSelectedDrawingLabel(paneIndex: Int, label: String): Boolean {
        val obj = drawingById(paneIndex, state.selectedDrawingId) ?: return false
        if (obj.locked) return false
        return editSelected(paneIndex) { editor, id -> editor.setLabel(id, label) }
    }

    fun cycleSelectedDrawingColor(paneIndex: Int): Boolean {
        val obj = drawingById(paneIndex, state.selectedDrawingId) ?: return false
        if (obj.locked) return false
        val tokens = listOf("primary", "info", "warning", "danger", "bull", "bear", "unknown")
        val next = tokens[(tokens.indexOf(obj.style.colorToken).coerceAtLeast(0) + 1) % tokens.size]
        return editSelected(paneIndex) { editor, id -> editor.editStyle(id, obj.style.copy(colorToken = next)) }
    }

    // ------------------------------------------------------------------ templates

    fun templates(): List<ChartTemplate> {
        templatesRevision
        return templateRepo.all()
    }

    fun templateById(id: String): ChartTemplate? {
        templatesRevision
        return templateRepo.find(id)
    }

    fun applyTemplate(template: ChartTemplate) {
        val leaves = templateRepo.find(state.templateId)?.reading
        val mode = template.reading
        // A look with its own mode gives the owner's mode back when it goes.
        if (mode != null) readings.choose(mode) else if (leaves == ReadingMode.OFF && readings.mode == ReadingMode.OFF) readings.toggle()
        val applied = ChartTemplateDefaults.apply(template, state)
        applied.panes.forEachIndexed { i, pane ->
            val shown = state.panes.getOrNull(i)?.indicators.orEmpty().filter { it.visible }.map { it.indicatorId }
            pane.indicators.forEach { if (it.visible && it.indicatorId !in shown) news.add(ChartNews.indicator(i, it.indicatorId)) }
        }
        state = applied
        workspace = template.workspace
        layers = template.layers.complete()
        if (!isLayerVisible(ChartLayers.SNRZ)) snrz.rest()
        visual = template.visual
        clearViewState()
        persistSession()
    }

    fun applyTemplateById(id: String): Boolean {
        val template = templateById(id) ?: return false
        applyTemplate(template)
        return true
    }

    fun notifyTemplatesChanged() {
        templatesRevision++
        persistSession()
    }

    fun saveCurrentAsTemplate(name: String, description: String): TemplateOutcome<ChartTemplate> {
        if (name.isBlank()) return TemplateOutcome.Error("INVALID_NAME", "Template name must not be blank")
        var id = "user.custom_${++customTemplateCounter}"
        while (templateRepo.find(id) != null) id = "user.custom_${++customTemplateCounter}"
        val captured = ChartTemplateDefaults.captureFromState(
            id = id,
            name = name.trim(),
            description = description.trim(),
            state = state,
            layers = layers,
            workspace = workspace.copy(mode = state.mode),
            visual = visual,
            nowMs = marketNowMs(),
        )
        val outcome = templateRepo.save(captured.copy(isBuiltIn = false), allowBuiltInEdit = false)
        if (outcome is TemplateOutcome.Ok) templatesRevision++
        return outcome
    }

    // ------------------------------------------------------------------ strategies

    fun strategies(): List<StrategyDefinition> = customStrategies + catalogStrategies

    fun strategyById(id: String): StrategyDefinition? = strategies().firstOrNull { it.id == id }

    fun selectedStrategy(): StrategyDefinition = strategyById(selectedStrategyId) ?: catalogStrategies.first()

    fun selectStrategy(id: String) {
        if (strategyById(id) != null) selectedStrategyId = id
    }

    /** A live instrument pays the fee and the price step of its exchange, a dataset the costs of its market, a demo instrument a fixed amount. */
    private fun simulationCosts(pane: ChartPaneState): ExecutionCosts = datasetFor(pane)?.costs
        ?: if (isLive(pane)) LiveSources.assumedCosts(instrumentFor(pane)) else ExecutionCosts(commissionPerTrade = 5.0, slippagePct = 0.02)

    /** A strategy with everything that a test of it needs, so the test can run away from the screen. */
    private inner class TestOrder(val strategy: StrategyDefinition) {
        val pane = state.activePane()
        val candles = candlesFor(state.activePaneIndex, pane)
        val costs = simulationCosts(pane)
        val barMs = barMs(pane)
        private val asOfMs = state.replayAsOfMs

        fun isStillShown(): Boolean = state.activePane().let { it.instrumentId == pane.instrumentId && it.timeframeLabel == pane.timeframeLabel } && state.replayAsOfMs == asOfMs

        fun backtest(): UiBacktest {
            val report = SharedBacktestAdapter.runBacktest(
                strategy = strategy,
                candles = candles,
                initialEquity = START_EQUITY,
                costs = costs,
                timeframe = pane.timeframe(),
                warmUpBars = WARM_UP_BARS,
                symbol = pane.instrumentId,
            )
            return UiBacktest(strategy, report, pane.timeframeLabel, pane.instrumentId, RunPlayback.ofBacktest(strategy.name, pane.instrumentId, pane.timeframeLabel, barMs, candles, report, START_EQUITY))
        }

        /** Every window compares the settings on its learning bars and tests the best one on the bars after them. */
        fun walkForward(): UiWalkForward {
            // A long series gets longer windows, not more of them, so the work stays the same.
            val unseen = maxOf(LEAST_UNSEEN_BARS, candles.size / WINDOW_PART)
            val settings = PlaySetting.ALL.associateBy { it.label }
            val report = SharedBacktestAdapter.runWalkForward(
                variants = settings.map { (label, setting) -> label to setting.of(strategy) },
                candles = candles,
                initialEquity = START_EQUITY,
                costs = costs,
                inSampleBars = unseen * 2,
                outOfSampleBars = unseen,
                warmUpBars = WARM_UP_BARS,
                timeframe = pane.timeframe(),
            )
            return UiWalkForward(strategy, report, RunPlayback.ofWalkForward(strategy.name, pane.instrumentId, pane.timeframeLabel, barMs, candles, report, settings, START_EQUITY))
        }
    }

    private fun show(result: UiBacktest) {
        backtest = result
        backtestHistory = (listOf(result) + backtestHistory.filterNot { it.strategy.id == result.strategy.id && it.timeframeLabel == result.timeframeLabel && it.symbol == result.symbol }).take(6)
        strategyError = onStrategiesTried?.invoke(listOf(result.strategy))
    }

    private fun show(result: UiWalkForward) {
        walkForwardRun = result
        // Whoever sees the best of several settings has tried them all.
        strategyError = if (result.report.windows.isEmpty()) null else onStrategiesTried?.invoke(PlaySetting.ALL.map { it.of(result.strategy) })
    }

    private fun order(strategyId: String): TestOrder? {
        val strategy = strategyById(strategyId) ?: return null
        selectedStrategyId = strategy.id
        strategyError = null
        closePlayback()
        return TestOrder(strategy)
    }

    fun runBacktest(strategyId: String = selectedStrategyId) {
        val order = order(strategyId) ?: return
        runCatching { show(order.backtest()) }.onFailure { strategyError = "Backtest failed: ${it.message ?: it.javaClass.simpleName}" }
    }

    fun runWalkForward(strategyId: String = selectedStrategyId) {
        val order = order(strategyId) ?: return
        runCatching { show(order.walkForward()) }.onFailure { strategyError = "Walk-forward failed: ${it.message ?: it.javaClass.simpleName}" }
    }

    // ------------------------------------------------------------------ a finished run, played on the chart

    /** The test that is calculated now, or null. */
    var testing: PlayKind? by mutableStateOf(null)
        private set

    /** Why the last test cannot be played, or null. */
    var playNotice: String? by mutableStateOf(null)

    private var held: RunPlayer? by mutableStateOf(null)

    /** The run that plays on the chart. Whoever takes the chart to another time, market or bar size ends it. */
    val player: RunPlayer? get() = held?.takeIf { p -> state.replayAsOfMs == p.knownMs && state.panes.any { playsOn(it, p) } }

    fun playerOn(pane: ChartPaneState): RunPlayer? = player?.takeIf { playsOn(pane, it) }

    private fun playsOn(pane: ChartPaneState, p: RunPlayer): Boolean {
        if (pane.instrumentId != p.run.instrumentId || pane.timeframeLabel != p.run.timeframeLabel) return false
        val bars = allCandles(pane)
        return bars.isNotEmpty() && bars.first().openTimeEpochMs <= p.run.firstMs && bars.last().openTimeEpochMs >= p.run.lastMs
    }

    /** Tests the selected strategy away from the screen and plays the result. */
    suspend fun testAndPlay(kind: PlayKind, playing: Boolean) {
        if (testing != null) return
        playNotice = null
        val order = order(selectedStrategyId) ?: return
        testing = kind
        try {
            val (back, walk) = withContext(Dispatchers.Default) { if (kind == PlayKind.BACKTEST) order.backtest() to null else null to order.walkForward() }
            // A result of another chart is not shown, so it is not counted either.
            if (!order.isStillShown()) { playNotice = "The chart changed during the test. Run it again."; return }
            back?.let(::show)
            walk?.let(::show)
            val run = back?.playback ?: walk?.playback
            if (run != null) play(run, playing)
            else playNotice = if (kind == PlayKind.WALK_FORWARD) "This chart has ${order.candles.size} bars. A walk-forward needs at least ${3 * LEAST_UNSEEN_BARS}."
            else backtest?.report?.errors?.firstOrNull() ?: "This strategy could not be tested on this chart."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            playNotice = "The test failed: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            testing = null
        }
    }

    /** Puts [run] on the chart at its first bar. */
    fun play(run: RunPlayback, playing: Boolean) {
        val before = player?.before ?: state.replayAsOfMs.takeIf { player == null }
        playNotice = null
        toolbox = null
        focusPanel = null
        compactPanelOpen = false
        showLayer(ChartLayers.STRATEGY_SIGNALS)
        held = RunPlayer(run, before).also { it.playing = playing }
        playAt(0)
        if (player == null) { held = null; replayTo(before); playNotice = "The bars of this run are no longer on the chart. Run the test again." }
    }

    /** Shows the run at [at], with every later bar hidden. */
    fun playAt(at: Int) {
        val p = held ?: return
        p.at = at.coerceIn(0, p.run.size - 1)
        state = state.copy(replayAsOfMs = p.knownMs, crosshairIndex = null, crosshairPaneIndex = null)
        independentCrosshair = null
        p.frame.trade?.let { if (p.at >= it.entryAt) selectedTradeId = it.overlay.tradeId }
        showEnds()
    }

    fun closePlayback() {
        val p = player
        held = null
        if (p == null) return
        selectedTradeId = null
        replayTo(p.before)
    }

    /** Opens [panel] where the chart shows panels now, or closes it when it is open there. A [compact] window has one place, below the chart. */
    fun togglePanel(panel: String, compact: Boolean) {
        val open = !panelOpen(panel, compact)
        when {
            state.mode == ChartMode.FOCUS -> focusPanel = panel.takeIf { open }
            compact -> { compactPanel = panel; compactPanelOpen = open }
            else -> updateWorkspace { it.copy(rightPanel = panel, rightCollapsed = !open) }
        }
    }

    fun panelOpen(panel: String, compact: Boolean): Boolean = when {
        state.mode == ChartMode.FOCUS -> focusPanel == panel
        compact -> compactPanelOpen && compactPanel == panel
        else -> !workspace.rightCollapsed && workspace.rightPanel == panel
    }

    fun updateBuilderDraft(transform: (BuilderDraft) -> BuilderDraft) {
        builderDraft = transform(builderDraft)
        builderMessage = null
    }

    fun builderIndicatorOptions(): List<IndicatorMetadata> =
        listOf("rsi", "ema", "sma", "zscore", "cci", "roc", "macd", "williams_r", "stochastic", "atr").mapNotNull { indicatorMetadata(it) }

    fun builderRuleModes(): List<Pair<String, String>> = listOf(
        "INDICATOR_BELOW" to "Indicator below threshold (entry) / above (exit)",
        "INDICATOR_ABOVE" to "Indicator above threshold (entry) / below (exit)",
        "CROSSES_ABOVE" to "Price crosses above indicator (entry) / below (exit)",
        "CROSSES_BELOW" to "Price crosses below indicator (entry) / above (exit)",
        "ABOVE" to "Price above indicator (entry) / below (exit)",
        "BELOW" to "Price below indicator (entry) / above (exit)",
    )

    /** Builds a validated typed strategy from the visual builder, stores it as a DRAFT version and backtests it. */
    fun buildCustomStrategyFromDraft() {
        val draft = builderDraft
        val meta = indicatorMetadata(draft.indicatorId)
        if (meta == null) {
            builderMessage = "Select a valid indicator."
            return
        }
        if (draft.name.isBlank()) {
            builderMessage = "Strategy name is required."
            return
        }
        val params = meta.params.associate { it.key to it.defaultValue }
        val outputKey = meta.outputs.firstOrNull { it.key.contains("hist", ignoreCase = true) }?.key ?: meta.outputs.first().key
        val indicatorOperand = Operand.IndicatorValue(draft.indicatorId, outputKey, params)
        val threshold = Operand.Constant(draft.threshold)
        val entry: RuleExpr
        val exit: RuleExpr
        when (draft.entryMode) {
            "CROSSES_ABOVE" -> {
                entry = RuleExpr.Condition(Operand.Close, RuleOperator.CROSSES_ABOVE, indicatorOperand)
                exit = RuleExpr.Condition(Operand.Close, RuleOperator.CROSSES_BELOW, indicatorOperand)
            }
            "CROSSES_BELOW" -> {
                entry = RuleExpr.Condition(Operand.Close, RuleOperator.CROSSES_BELOW, indicatorOperand)
                exit = RuleExpr.Condition(Operand.Close, RuleOperator.CROSSES_ABOVE, indicatorOperand)
            }
            "ABOVE" -> {
                entry = RuleExpr.Condition(Operand.Close, RuleOperator.GT, indicatorOperand)
                exit = RuleExpr.Condition(Operand.Close, RuleOperator.LT, indicatorOperand)
            }
            "BELOW" -> {
                entry = RuleExpr.Condition(Operand.Close, RuleOperator.LT, indicatorOperand)
                exit = RuleExpr.Condition(Operand.Close, RuleOperator.GT, indicatorOperand)
            }
            "INDICATOR_ABOVE" -> {
                entry = RuleExpr.Condition(indicatorOperand, RuleOperator.GT, threshold)
                exit = RuleExpr.Condition(indicatorOperand, RuleOperator.LT, threshold)
            }
            else -> {
                entry = RuleExpr.Condition(indicatorOperand, RuleOperator.LT, threshold)
                exit = RuleExpr.Condition(indicatorOperand, RuleOperator.GT, threshold)
            }
        }
        val slug = draft.name.lowercase().filter { it.isLetterOrDigit() }.take(24).ifBlank { "strategy" }
        val versionNumber = (customStrategies.filter { it.name == draft.name.trim() }.maxOfOrNull { it.version.substringAfterLast('.').toIntOrNull() ?: 0 } ?: 0) + 1
        // The counter starts again with the app, and the strategies stay.
        val id = generateSequence { "user.builder.$slug.v$versionNumber.${++builderCounter}" }.first { strategyById(it) == null }
        val previous = customStrategies.lastOrNull { it.name == draft.name.trim() }
        val lastSelectedPane = state.activePane()
        val builder = StrategyBuilder
            .create(id, draft.name.trim(), draft.category)
            .description("Built with the visual strategy builder (${draft.entryMode} ${meta.name}, synthetic research only).")
            .version("1.0.$versionNumber")
            .assetClasses(*com.fot.core.model.AssetClass.entries.toTypedArray())
            .timeframes(*Timeframe.entries.toTypedArray())
            .indicator(draft.indicatorId, listOf(outputKey), params)
            .entry(entry)
            .exit(exit)
            .stop(StopRule.Percent(draft.stopPercent.coerceIn(0.1, 20.0)))
            .target(TargetRule.RiskReward(draft.targetRR.coerceIn(0.5, 10.0)))
            .risk(
                RiskRequirements(
                    maxRiskPerTradePercent = draft.riskPercent.coerceIn(0.1, 5.0),
                    maxOpenPositions = 1,
                    maxDailyLossPercent = 2.0,
                    minRiskReward = 1.2,
                ),
            )
            .regimeAssumption("Rules are evaluated on synthetic research candles only.")
            .weakness("Visual builder version has no out-of-sample, paper-forward or owner-approval evidence.")
            .parentVersion(previous?.id)
            .lifecycle(StrategyLifecycle.DRAFT)
            .createdAt(nowMs())
        when (val result = builder.build(nowMs())) {
            is BuildResult.Invalid -> builderMessage = "Invalid strategy: ${result.errors.joinToString("; ")}"
            is BuildResult.Success -> {
                val refused = ownStrategies.add(result.strategy)
                if (refused != null) { builderMessage = "Not saved. $refused"; return }
                customStrategies = ownStrategies.all()
                selectedStrategyId = result.strategy.id
                builderMessage = "Saved ${result.strategy.name} v${result.strategy.version} as DRAFT and ran a backtest on ${lastSelectedPane.instrumentId} ${lastSelectedPane.timeframeLabel}."
                runBacktest(result.strategy.id)
            }
        }
    }

    fun isOwnStrategy(id: String): Boolean = customStrategies.any { it.id == id }

    fun deleteOwnStrategy(id: String) {
        val name = customStrategies.firstOrNull { it.id == id }?.name ?: return
        val refused = ownStrategies.delete(id)
        customStrategies = ownStrategies.all()
        if (strategyById(selectedStrategyId) == null) selectedStrategyId = catalogStrategies.first().id
        builderMessage = if (refused == null) "Deleted $name." else "Not deleted. $refused"
    }

    /** Adds the strategy of a file as a draft. It never replaces one that is there. */
    fun importStrategy(text: String) {
        val read = when (val r = StrategyFile.read(text)) {
            is StrategyFile.Read.Refused -> { builderMessage = r.reason; return }
            is StrategyFile.Read.Ok -> r.strategy
        }
        val written = StrategyFile.write(read)
        val same = strategies().firstOrNull { StrategyFile.write(it.copy(id = read.id)) == written }
        if (same != null) {
            selectedStrategyId = same.id
            builderMessage = "${same.name} is here already."
            return
        }
        val new = read.copy(id = (sequenceOf(read.id) + generateSequence(2) { it + 1 }.map { "${read.id}.$it" }).first { strategyById(it) == null })
        val refused = ownStrategies.add(new)
        if (refused == null) { customStrategies = ownStrategies.all(); selectedStrategyId = new.id }
        builderMessage = if (refused != null) "Not saved. $refused" else "Read ${new.name} v${new.version} as DRAFT. A file brings rules and no proof, so test it here."
    }

    /** For the screen, when a file could not be opened. */
    fun strategyFileMessage(text: String) { builderMessage = text }
}

/** Maps an AI overlay layer to the chart layer toggle that controls it. */
fun chartLayerForAi(layer: AiLayer): String = when (layer) {
    AiLayer.SCENARIO_REGIONS -> ChartLayers.AI_SCENARIO_REGIONS
    AiLayer.ENTRY_ZONES -> ChartLayers.AI_ENTRY_ZONES
    AiLayer.STOP_LOSS -> ChartLayers.AI_STOP_LOSS
    AiLayer.TAKE_PROFIT -> ChartLayers.AI_TAKE_PROFIT
    AiLayer.INVALIDATION -> ChartLayers.AI_INVALIDATION
    AiLayer.KEY_LEVELS -> ChartLayers.AI_KEY_LEVELS
    AiLayer.LIQUIDITY_TARGETS -> ChartLayers.AI_LIQUIDITY_TARGETS
    AiLayer.PATTERNS -> ChartLayers.AI_PATTERNS
    AiLayer.EVIDENCE_MARKERS, AiLayer.CONFIDENCE -> ChartLayers.AI_EVIDENCE_MARKERS
}

/** V5 N05: the terminal's section in the layout store, and its one key. */
const val TERMINAL_LAYOUT_OWNER = "terminal"
const val TERMINAL_SESSION_KEY = "session"

/** V5 N05: saved panel widths are clamped on restore, so a damaged or hand-edited value cannot squeeze the chart. */
internal fun clampWorkspace(w: WorkspaceLayoutSettings): WorkspaceLayoutSettings =
    w.copy(leftWidthDp = w.leftWidthDp.coerceIn(SIDE_PANEL_MIN_DP, LEFT_PANEL_MAX_DP), rightWidthDp = w.rightWidthDp.coerceIn(SIDE_PANEL_MIN_DP, RIGHT_PANEL_MAX_DP))

internal const val SIDE_PANEL_MIN_DP = 160
internal const val LEFT_PANEL_MAX_DP = 420
internal const val RIGHT_PANEL_MAX_DP = 520

/**
 * V5 N05: the session store for [filesDir]. With a layout store, the P2.1 `terminal_session.json` is
 * imported once into the `terminal` section (the file is kept as `.migrated-bak`); without one (no
 * persistence) the P2.1 file is read as before.
 */
internal fun terminalSessionStore(filesDir: File, store: LayoutStore?): TerminalSessionStore {
    val legacy = File(filesDir, "terminal_session.json")
    if (store == null) return TerminalSessionStore(legacy)
    if (store.section(TERMINAL_LAYOUT_OWNER) == null && legacy.isFile && legacy.length() <= LayoutStore.MAX_VALUE_CHARS) {
        runCatching { legacy.readText() }.getOrNull()?.let { text ->
            store.migrateLegacy(TERMINAL_LAYOUT_OWNER, legacy, mapOf(TERMINAL_SESSION_KEY to text), presets = 0)
        }
    }
    return TerminalSessionStore(
        // A read-only store (newer schema on disk) falls back to the P2.1 file if it is still there.
        read = { store.section(TERMINAL_LAYOUT_OWNER)?.get(TERMINAL_SESSION_KEY) ?: legacy.takeIf { it.isFile }?.readText() },
        write = { text -> store.putSection(TERMINAL_LAYOUT_OWNER, mapOf(TERMINAL_SESSION_KEY to text)) },
    )
}
