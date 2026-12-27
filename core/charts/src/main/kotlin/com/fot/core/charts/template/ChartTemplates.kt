package com.fot.core.charts.template

import com.fot.core.charts.engine.ChartMode
import com.fot.core.charts.engine.ChartPaneLayout
import com.fot.core.charts.engine.ChartPaneState
import com.fot.core.charts.engine.ChartState
import com.fot.core.charts.engine.ChartType
import com.fot.core.charts.engine.IndicatorDisplayConfig
import com.fot.core.charts.engine.PriceScale
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Timeframe
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class ChartLayerSpec(
    val id: String,
    val label: String,
    val category: String,
    /** False for a layer without a source. Saved templates hold it, but nobody can switch it on. */ val drawn: Boolean = true,
)

object ChartLayers {
    const val CANDLES = "candles"
    const val VOLUME = "volume"
    const val SESSIONS = "sessions"
    const val GRID = "grid"
    const val INDICATORS = "indicators"
    const val AI_SCENARIO_REGIONS = "ai_scenario_regions"
    const val AI_ENTRY_ZONES = "ai_entry_zones"
    const val AI_STOP_LOSS = "ai_stop_loss"
    const val AI_TAKE_PROFIT = "ai_take_profit"
    const val AI_INVALIDATION = "ai_invalidation"
    const val AI_KEY_LEVELS = "ai_key_levels"
    const val AI_LIQUIDITY_TARGETS = "ai_liquidity_targets"
    const val AI_PATTERNS = "ai_patterns"
    const val AI_EVIDENCE_MARKERS = "ai_evidence_markers"
    const val SMC_EVIDENCE = "smc_evidence"
    const val STRATEGY_SIGNALS = "strategy_signals"
    const val RISK_OVERLAYS = "risk_overlays"
    const val DRAWINGS = "drawings"
    const val ORDERS_POSITIONS = "orders_positions"
    const val MARKET_EVENTS = "market_events"
    /** V5 C03: higher-timeframe candles aggregated from the same dataset, point-in-time correct. */
    const val HTF_OVERLAY = "htf_overlay"
    /** The zones and signals of SNRZ, read on several bar sizes. While it is hidden, nothing is read. */
    const val SNRZ = "snrz"

    val all: List<ChartLayerSpec> = listOf(
        ChartLayerSpec(CANDLES, "Price series", "Chart"),
        ChartLayerSpec(VOLUME, "Volume", "Chart"),
        ChartLayerSpec(SESSIONS, "Session shading", "Chart"),
        ChartLayerSpec(GRID, "Grid & axes", "Chart"),
        ChartLayerSpec(INDICATORS, "Indicators", "Analysis"),
        ChartLayerSpec(AI_SCENARIO_REGIONS, "AI scenario regions", "AI"),
        ChartLayerSpec(AI_ENTRY_ZONES, "AI entry zones", "AI"),
        ChartLayerSpec(AI_STOP_LOSS, "AI stop-loss levels", "AI"),
        ChartLayerSpec(AI_TAKE_PROFIT, "AI take-profit zones", "AI"),
        ChartLayerSpec(AI_INVALIDATION, "AI invalidation levels", "AI"),
        ChartLayerSpec(AI_KEY_LEVELS, "AI key support / resistance", "AI"),
        ChartLayerSpec(AI_LIQUIDITY_TARGETS, "AI liquidity targets", "AI"),
        ChartLayerSpec(AI_PATTERNS, "AI patterns", "AI"),
        ChartLayerSpec(AI_EVIDENCE_MARKERS, "AI evidence markers", "AI"),
        ChartLayerSpec(SMC_EVIDENCE, "ICT / SMC evidence", "Analysis"),
        ChartLayerSpec(STRATEGY_SIGNALS, "Strategy signals", "Strategy"),
        ChartLayerSpec(RISK_OVERLAYS, "Risk overlays", "Risk"),
        ChartLayerSpec(DRAWINGS, "Drawings", "Chart"),
        ChartLayerSpec(ORDERS_POSITIONS, "Virtual orders / positions", "Virtual"),
        ChartLayerSpec(MARKET_EVENTS, "Market events", "Events", drawn = false),
        ChartLayerSpec(HTF_OVERLAY, "Higher-timeframe overlay", "Analysis"),
        ChartLayerSpec(SNRZ, "SNRZ zones and signals", "Strategy"),
    )

    val ids: List<String> = all.map { it.id }
    /** What the owner and Master AI can choose. */
    val shown: List<ChartLayerSpec> = all.filter { it.drawn }
    val labels: Map<String, String> = all.associate { it.id to it.label }

    val colorTokens: Set<String> = setOf(
        "canvas", "surface", "raised", "overlay", "borderSubtle", "borderStrong", "textPrimary",
        "textSecondary", "textMuted", "primary", "info", "warning", "danger", "unknown", "bull", "bear",
        "neutralData", "chartGrid", "chartCrosshair",
    )

    val panelIds: List<String> = listOf(
        "WATCHLIST", "INDICATORS", "STRATEGIES", "SMC", "AI_INTELLIGENCE", "ORDER_FLOW",
        "TRADE_PLANNING", "VIRTUAL_POSITIONS", "RISK_MONITOR", "MARKET_EVENTS", "NONE",
    )

    fun defaultVisibility(): Map<String, Boolean> = ids.associateWith { id ->
        id !in setOf(VOLUME, SESSIONS, SMC_EVIDENCE, STRATEGY_SIGNALS, RISK_OVERLAYS, ORDERS_POSITIONS, MARKET_EVENTS, HTF_OVERLAY, SNRZ) &&
            !id.startsWith("ai_")
    }
}

/** How much of the reading of the engines the chart shows. It is one chart with one state; a mode only chooses what is drawn over the bars. */
@Serializable
enum class ReadingMode(val label: String, val about: String) {
    OFF("Off", "Only the bars."),
    SMART("Smart", "One answer with its entry, stop and target."),
    PRO("Pro", "Where volume was traded, big trades, delta, absorption, sweeps and levels."),
    X("X", "Several timeframes, regime, uncertainty, evidence and scenarios."),
}

@Serializable
data class LayerSettings(
    val visibility: Map<String, Boolean> = ChartLayers.defaultVisibility(),
    val order: List<String> = ChartLayers.ids,
) {
    /** What was saved before a layer existed does not name it. The layer then stands at the end and is hidden. */
    fun complete(): LayerSettings = (ChartLayers.ids - order.toSet()).let { if (it.isEmpty()) this else copy(order = order + it) }
}

@Serializable
data class ChartVisualSettings(
    val backgroundColorToken: String = "canvas",
    val bullColorToken: String = "bull",
    val bearColorToken: String = "bear",
    val wickBullColorToken: String = "bull",
    val wickBearColorToken: String = "bear",
    val borderColorToken: String = "borderSubtle",
    val showGrid: Boolean = true,
    val gridLineStyle: String = "solid",
    val showAxes: Boolean = true,
    val textScale: Float = 1.0f,
    val crosshairStyle: String = "dashed",
    val showPriceLine: Boolean = true,
    val showSessionShading: Boolean = false,
)

@Serializable
data class ChartConfigSettings(
    val chartType: ChartType = ChartType.CANDLESTICK,
    /** Empty when the template keeps the market that the chart shows. */
    val defaultSymbol: String = "EURUSD",
    val defaultTimeframe: String = "1H",
    val priceScale: PriceScale = PriceScale.LINEAR,
    val timeScale: String = "UTC",
    val visibleHistoryBars: Int = 90,
    val layout: ChartPaneLayout = ChartPaneLayout.SINGLE,
    val linkSymbol: Boolean = true,
    val linkTimeframe: Boolean = true,
    val linkCrosshair: Boolean = true,
    val multiChartTimeframes: List<String> = emptyList(),
)

@Serializable
data class WorkspaceLayoutSettings(
    val mode: ChartMode = ChartMode.FOCUS,
    val leftPanel: String = "WATCHLIST",
    val rightPanel: String = "AI_INTELLIGENCE",
    val bottomPanel: String = "NONE",
    val leftWidthDp: Int = 236,
    val rightWidthDp: Int = 360,
    val leftCollapsed: Boolean = true,
    val rightCollapsed: Boolean = false,
    val bottomCollapsed: Boolean = true,
    val watchlistPlacement: String = "LEFT",
    val aiPanelPlacement: String = "RIGHT",
    val panelOrder: List<String> = listOf(
        "WATCHLIST", "INDICATORS", "STRATEGIES", "SMC", "AI_INTELLIGENCE", "ORDER_FLOW",
        "TRADE_PLANNING", "VIRTUAL_POSITIONS", "RISK_MONITOR", "MARKET_EVENTS",
    ),
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ChartTemplate(
    val id: String,
    val name: String,
    val description: String = "",
    val schemaVersion: Int = ChartTemplateDefaults.CURRENT_SCHEMA_VERSION,
    val isBuiltIn: Boolean = false,
    val createdAtEpochMs: Long = 0L,
    val updatedAtEpochMs: Long = 0L,
    val visual: ChartVisualSettings = ChartVisualSettings(),
    val chart: ChartConfigSettings = ChartConfigSettings(),
    val indicators: List<IndicatorDisplayConfig> = emptyList(),
    val layers: LayerSettings = LayerSettings(),
    val workspace: WorkspaceLayoutSettings = WorkspaceLayoutSettings(),
    /** The mode of the engines that belongs to this look, or null when the owner's own one stays. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val reading: ReadingMode? = null,
)

object ChartTemplateDefaults {
    const val CURRENT_SCHEMA_VERSION = 1

    fun builtIns(nowMs: Long = 0L): List<ChartTemplate> = listOf(
        cleanPriceAction(nowMs),
        ictPro(nowMs),
        quantFlow(nowMs),
        aiIntelligence(nowMs),
        multiTimeframe(nowMs),
        snrz(nowMs),
    )

    private fun cleanPriceAction(nowMs: Long): ChartTemplate {
        val visible = ChartLayers.defaultVisibility().toMutableMap()
        visible[ChartLayers.VOLUME] = false
        visible[ChartLayers.INDICATORS] = false
        return ChartTemplate(
            id = "builtin.clean_price_action",
            name = "Clean Price Action",
            description = "Maximum chart space, candlesticks only, no indicators or AI overlays. Focus mode.",
            isBuiltIn = true,
            createdAtEpochMs = nowMs,
            updatedAtEpochMs = nowMs,
            chart = ChartConfigSettings(chartType = ChartType.CANDLESTICK, visibleHistoryBars = 110),
            layers = LayerSettings(visibility = visible),
            workspace = WorkspaceLayoutSettings(mode = ChartMode.FOCUS, leftCollapsed = true, rightCollapsed = true, bottomCollapsed = true),
        )
    }

    private fun ictPro(nowMs: Long): ChartTemplate {
        val visible = ChartLayers.defaultVisibility().toMutableMap()
        visible[ChartLayers.SESSIONS] = true
        visible[ChartLayers.SMC_EVIDENCE] = true
        visible[ChartLayers.STRATEGY_SIGNALS] = true
        visible[ChartLayers.VOLUME] = true
        visible[ChartLayers.DRAWINGS] = true
        return ChartTemplate(
            id = "builtin.ict_pro",
            name = "ICT Pro",
            description = "Session shading, ICT/SMC evidence layer, EMA 20 + RSI 14 and drawing tools. Workspace mode.",
            isBuiltIn = true,
            createdAtEpochMs = nowMs,
            updatedAtEpochMs = nowMs,
            visual = ChartVisualSettings(showSessionShading = true),
            chart = ChartConfigSettings(chartType = ChartType.CANDLESTICK, visibleHistoryBars = 120),
            indicators = listOf(
                IndicatorDisplayConfig(indicatorId = "ema", label = "EMA 20", params = mapOf("period" to 20.0), pane = "OVERLAY"),
                IndicatorDisplayConfig(indicatorId = "rsi", label = "RSI 14", params = mapOf("period" to 14.0), pane = "SEPARATE"),
            ),
            layers = LayerSettings(visibility = visible),
            workspace = WorkspaceLayoutSettings(
                mode = ChartMode.WORKSPACE, rightPanel = "SMC", rightCollapsed = false,
                leftCollapsed = false, bottomCollapsed = true,
            ),
        )
    }

    private fun quantFlow(nowMs: Long): ChartTemplate {
        val visible = ChartLayers.defaultVisibility().toMutableMap()
        visible[ChartLayers.VOLUME] = true
        visible[ChartLayers.INDICATORS] = true
        visible[ChartLayers.STRATEGY_SIGNALS] = true
        visible[ChartLayers.DRAWINGS] = true
        return ChartTemplate(
            id = "builtin.quant_flow",
            name = "Quant Flow",
            description = "Hollow candles with EMA 20, VWAP, volume profile approximation and OBV. Order-flow panel docked right.",
            isBuiltIn = true,
            createdAtEpochMs = nowMs,
            updatedAtEpochMs = nowMs,
            chart = ChartConfigSettings(chartType = ChartType.HOLLOW_CANDLES, visibleHistoryBars = 120),
            indicators = listOf(
                IndicatorDisplayConfig(indicatorId = "ema", label = "EMA 20", params = mapOf("period" to 20.0), pane = "OVERLAY"),
                IndicatorDisplayConfig(indicatorId = "vwap", label = "VWAP", pane = "OVERLAY", colorToken = "warning"),
                IndicatorDisplayConfig(indicatorId = "volume_profile", label = "Volume profile", pane = "OVERLAY", colorToken = "unknown"),
                IndicatorDisplayConfig(indicatorId = "obv", label = "OBV", pane = "SEPARATE", colorToken = "info"),
            ),
            layers = LayerSettings(visibility = visible),
            workspace = WorkspaceLayoutSettings(
                mode = ChartMode.WORKSPACE, rightPanel = "ORDER_FLOW", rightCollapsed = false,
                leftCollapsed = false, bottomCollapsed = true,
            ),
        )
    }

    private fun aiIntelligence(nowMs: Long): ChartTemplate {
        val visible = ChartLayers.defaultVisibility().toMutableMap()
        ChartLayers.ids.filter { it.startsWith("ai_") }.forEach { visible[it] = true }
        visible[ChartLayers.VOLUME] = true
        visible[ChartLayers.SMC_EVIDENCE] = true
        visible[ChartLayers.RISK_OVERLAYS] = true
        return ChartTemplate(
            id = "builtin.ai_intelligence",
            name = "AI Intelligence",
            description = "Chart-native structured scenarios, evidence markers, key levels and AI panel. Deterministic demo engine only.",
            isBuiltIn = true,
            createdAtEpochMs = nowMs,
            updatedAtEpochMs = nowMs,
            chart = ChartConfigSettings(chartType = ChartType.CANDLESTICK, visibleHistoryBars = 120),
            indicators = listOf(
                IndicatorDisplayConfig(indicatorId = "ema", label = "EMA 20", params = mapOf("period" to 20.0), pane = "OVERLAY"),
                IndicatorDisplayConfig(indicatorId = "rsi", label = "RSI 14", params = mapOf("period" to 14.0), pane = "SEPARATE"),
                IndicatorDisplayConfig(indicatorId = "macd", label = "MACD 12/26/9", pane = "SEPARATE", colorToken = "info"),
            ),
            layers = LayerSettings(visibility = visible),
            workspace = WorkspaceLayoutSettings(
                mode = ChartMode.WORKSPACE, rightPanel = "AI_INTELLIGENCE", rightCollapsed = false,
                leftCollapsed = true, bottomCollapsed = true,
            ),
        )
    }

    private fun multiTimeframe(nowMs: Long): ChartTemplate {
        val visible = ChartLayers.defaultVisibility().toMutableMap()
        visible[ChartLayers.VOLUME] = true
        visible[ChartLayers.SESSIONS] = true
        visible[ChartLayers.DRAWINGS] = true
        return ChartTemplate(
            id = "builtin.multi_timeframe",
            name = "Multi-Timeframe Analysis",
            description = "Two stacked charts linked by symbol with independent timeframes (1H + 4H) and EMA 50.",
            isBuiltIn = true,
            createdAtEpochMs = nowMs,
            updatedAtEpochMs = nowMs,
            visual = ChartVisualSettings(showSessionShading = true),
            chart = ChartConfigSettings(
                chartType = ChartType.CANDLESTICK,
                visibleHistoryBars = 80,
                layout = ChartPaneLayout.TWO_VERTICAL,
                linkSymbol = true,
                linkTimeframe = false,
                linkCrosshair = true,
                multiChartTimeframes = listOf("1H", "4H"),
            ),
            indicators = listOf(
                IndicatorDisplayConfig(indicatorId = "ema", label = "EMA 50", params = mapOf("period" to 50.0), pane = "OVERLAY"),
            ),
            layers = LayerSettings(visibility = visible),
            workspace = WorkspaceLayoutSettings(
                mode = ChartMode.WORKSPACE, rightPanel = "INDICATORS", rightCollapsed = true,
                leftCollapsed = true, bottomCollapsed = true,
            ),
        )
    }

    /** The pair of the worked example of the course: zones on one hour above, confirmations on five minutes below. */
    private fun snrz(nowMs: Long): ChartTemplate = ChartTemplate(
        id = "builtin.snrz",
        name = "SNRZ Multi-Timeframe",
        description = "SNRZ zones of 1H above and their confirmation on 5m below, for the market that the chart shows. Signals with entry, stop, two targets and a stop that moves to the entry. All six pairs of bar sizes are read at once.",
        isBuiltIn = true,
        createdAtEpochMs = nowMs,
        updatedAtEpochMs = nowMs,
        visual = ChartVisualSettings(bullColorToken = "info", bearColorToken = "textPrimary", wickBullColorToken = "info", wickBearColorToken = "textPrimary", showGrid = false),
        chart = ChartConfigSettings(
            chartType = ChartType.CANDLESTICK,
            defaultSymbol = "",
            defaultTimeframe = "5m",
            visibleHistoryBars = 100,
            layout = ChartPaneLayout.TWO_VERTICAL,
            linkSymbol = true,
            linkTimeframe = false,
            linkCrosshair = true,
            multiChartTimeframes = listOf("1H", "5m"),
        ),
        // The cloud of the course is context for the eye. No signal needs it.
        indicators = listOf(
            IndicatorDisplayConfig(indicatorId = "ichimoku", label = "Ichimoku 9 / 26 / 52", params = mapOf("tenkan" to 9.0, "kijun" to 26.0, "senkouB" to 52.0), pane = "OVERLAY"),
        ),
        layers = LayerSettings(visibility = ChartLayers.defaultVisibility() + mapOf(ChartLayers.SNRZ to true, ChartLayers.GRID to false)),
        workspace = WorkspaceLayoutSettings(mode = ChartMode.FOCUS, rightPanel = "INDICATORS", rightCollapsed = true, leftCollapsed = true, bottomCollapsed = true),
        // Two answers with two plans on one chart would only confuse.
        reading = ReadingMode.OFF,
    )

    /** Captures the current chart state + surrounding layout as a new template draft. */
    fun captureFromState(
        id: String,
        name: String,
        description: String,
        state: ChartState,
        workspace: WorkspaceLayoutSettings,
        layers: LayerSettings,
        visual: ChartVisualSettings = ChartVisualSettings(
            showGrid = layers.visibility[ChartLayers.GRID] ?: true,
            showSessionShading = layers.visibility[ChartLayers.SESSIONS] ?: false,
        ),
        nowMs: Long = 0L,
    ): ChartTemplate {
        val active = state.activePane()
        return ChartTemplate(
            id = id,
            name = name,
            description = description,
            isBuiltIn = false,
            createdAtEpochMs = nowMs,
            updatedAtEpochMs = nowMs,
            visual = visual,
            chart = ChartConfigSettings(
                chartType = active.chartType,
                defaultSymbol = active.instrumentId,
                defaultTimeframe = active.timeframeLabel,
                visibleHistoryBars = state.visibleBars,
                layout = state.layout,
                linkSymbol = state.linkedSymbol,
                linkTimeframe = state.linkedTimeframe,
                linkCrosshair = state.linkedCrosshair,
                multiChartTimeframes = state.panes.map { it.timeframeLabel },
            ),
            indicators = active.indicators,
            layers = layers,
            workspace = workspace.copy(mode = state.mode),
        )
    }

    /** Applies a template to a chart state; mode changes do not reset replay or drawings. */
    fun apply(template: ChartTemplate, base: ChartState? = null): ChartState {
        val count = template.chart.layout.count
        val tfs = template.chart.multiChartTimeframes.ifEmpty { listOf(template.chart.defaultTimeframe) }
        val visibility = template.layers.visibility
        val market = template.chart.defaultSymbol.ifEmpty { base?.activePane()?.instrumentId ?: ChartConfigSettings().defaultSymbol }
        val panes = (0 until count).map { i ->
            val existing = base?.panes?.getOrNull(i)
            ChartPaneState(
                paneId = existing?.paneId ?: if (i == 0) "main" else "pane_${i + 1}",
                instrumentId = market,
                timeframeLabel = tfs.getOrElse(i) { tfs.last() },
                chartType = template.chart.chartType,
                showVolume = visibility[ChartLayers.VOLUME] ?: true,
                indicators = template.indicators.filter { it.visible },
                overlayVisibility = visibility,
                drawingScopeId = if (base?.sharedDrawings == false) (existing?.drawingScopeId ?: "pane_${i + 1}") else null,
            )
        }
        return (base ?: ChartState()).copy(
            panes = panes,
            layout = template.chart.layout,
            linkedSymbol = template.chart.linkSymbol,
            linkedTimeframe = template.chart.linkTimeframe,
            linkedCrosshair = template.chart.linkCrosshair,
            mode = template.workspace.mode,
            templateId = template.id,
            visibleBars = template.chart.visibleHistoryBars.coerceIn(20, 600),
            activePaneIndex = 0,
            crosshairIndex = null,
            crosshairPaneIndex = null,
            selectedDrawingId = null,
            activeDrawingTool = null,
        )
    }
}

@Serializable
data class TemplateStoreFile(
    val schemaVersion: Int = 1,
    val defaultTemplateId: String? = null,
    val templates: List<ChartTemplate> = emptyList(),
)

sealed interface TemplateOutcome<out T> {
    data class Ok<T>(val value: T) : TemplateOutcome<T>
    data class Error(val code: String, val message: String) : TemplateOutcome<Nothing>
}

object ChartTemplateMigrations {
    private val strict = Json { ignoreUnknownKeys = false; encodeDefaults = true; prettyPrint = false }
    private val lenient = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false; isLenient = true }

    @Serializable
    private data class LegacyTemplateV0(
        val id: String? = null,
        val name: String? = null,
        val chartType: String? = null,
        val symbol: String? = null,
        val timeframe: String? = null,
        val defaultSymbol: String? = null,
        val defaultTimeframe: String? = null,
    )

    /** Migrates schema v0 (flat legacy template) to v1. Throws IllegalArgumentException on unsupported input. */
    fun migrate(jsonText: String): String {
        val element = runCatching { strict.parseToJsonElement(jsonText) }
            .getOrElse { throw IllegalArgumentException("Malformed template JSON") }
        val obj = element as? kotlinx.serialization.json.JsonObject
            ?: throw IllegalArgumentException("Template JSON must be an object")
        val version = obj["schemaVersion"]?.let { it.toString().trim('"').toIntOrNull() }
        return when {
            version == null || version == 0 -> {
                val legacy = runCatching { lenient.decodeFromJsonElement(LegacyTemplateV0.serializer(), obj) }
                    .getOrElse { throw IllegalArgumentException("Legacy template could not be read") }
                val chartType = runCatching {
                    ChartType.entries.firstOrNull { it.name.equals(legacy.chartType, ignoreCase = true) || it.label.equals(legacy.chartType, ignoreCase = true) } ?: ChartType.CANDLESTICK
                }.getOrDefault(ChartType.CANDLESTICK)
                val migrated = ChartTemplate(
                    id = legacy.id?.takeIf { ID_REGEX.matches(it) } ?: "user.migrated_template",
                    name = legacy.name?.takeIf { it.isNotBlank() } ?: "Migrated template",
                    description = "Migrated from schema v0.",
                    schemaVersion = ChartTemplateDefaults.CURRENT_SCHEMA_VERSION,
                    chart = ChartConfigSettings(
                        chartType = chartType,
                        defaultSymbol = legacy.defaultSymbol ?: legacy.symbol ?: "EURUSD",
                        defaultTimeframe = legacy.defaultTimeframe ?: legacy.timeframe ?: "1H",
                    ),
                )
                strict.encodeToString(migrated)
            }
            version == ChartTemplateDefaults.CURRENT_SCHEMA_VERSION -> jsonText
            else -> throw IllegalArgumentException("Unsupported template schema version $version (current is ${ChartTemplateDefaults.CURRENT_SCHEMA_VERSION})")
        }
    }

    private val ID_REGEX = Regex("^[a-z0-9][a-z0-9._-]{2,63}$")
}

/** Template CRUD, validation, export/import with migration and JSON file persistence. */
class ChartTemplateRepository(
    private val file: File? = null,
    private val clock: () -> Long = { 0L },
) {
    private val json = Json { ignoreUnknownKeys = false; encodeDefaults = true; prettyPrint = false }
    private val templates = LinkedHashMap<String, ChartTemplate>()
    var defaultTemplateId: String = DEFAULT_TEMPLATE_ID
        private set
    var lastLoadWarning: String? = null
        private set
    var lastBackupPath: String? = null
        private set
    var lastPersistWarning: String? = null
        private set
    private var persistBlockedReason: String? = null

    init {
        resetBuiltIns()
        loadFromFile()
    }

    private fun resetBuiltIns() {
        templates.clear()
        ChartTemplateDefaults.builtIns(clock()).forEach { templates[it.id] = it }
        defaultTemplateId = DEFAULT_TEMPLATE_ID
    }

    private fun loadFromFile() {
        val f = file ?: return
        if (!f.exists()) return
        val raw = runCatching { f.readText() }.getOrNull()
        if (raw == null) {
            lastLoadWarning = "Template store unreadable; built-in defaults loaded."
            backupBeforeOverwrite(f)
            return
        }
        val decoded = runCatching { json.decodeFromString(TemplateStoreFile.serializer(), raw) }
            .getOrNull()
        if (decoded == null) {
            val legacy = runCatching {
                val migrated = ChartTemplateMigrations.migrate(raw)
                json.decodeFromString(ChartTemplate.serializer(), migrated)
            }.getOrNull()
            if (legacy != null) {
                val safeId = if (legacy.id.startsWith("builtin.") || legacy.id.startsWith("ai.draft.")) "user.migrated_template" else legacy.id
                val migrated = legacy.copy(layers = legacy.layers.complete(), id = safeId, isBuiltIn = false, schemaVersion = ChartTemplateDefaults.CURRENT_SCHEMA_VERSION)
                if (validate(migrated).isEmpty()) {
                    templates[migrated.id] = migrated
                    lastLoadWarning = "Legacy single-template store migrated to schema v${ChartTemplateDefaults.CURRENT_SCHEMA_VERSION}."
                    return
                }
            }
            lastLoadWarning = "Template store unreadable; built-in defaults loaded."
            backupBeforeOverwrite(f)
            return
        }
        val rootSchemaNewer = decoded.schemaVersion > 1
        if (rootSchemaNewer) {
            lastLoadWarning = "Template store schema ${decoded.schemaVersion} is newer than supported; using built-in defaults for unknown entries."
            val backedUp = backupBeforeOverwrite(f)
            if (backedUp) {
                persistBlockedReason = "contains schema ${decoded.schemaVersion} newer than supported schema 1; writes are blocked to protect newer data."
                lastLoadWarning = listOfNotNull(lastLoadWarning, "Original file backed up to $lastBackupPath.").joinToString(" ")
            }
        }
        var skipped = 0
        var futureSkipped = 0
        decoded.templates.map { it.copy(layers = it.layers.complete()) }.forEach { stored ->
            val candidate = when {
                stored.schemaVersion == ChartTemplateDefaults.CURRENT_SCHEMA_VERSION -> stored
                isUnknownFuture(stored) -> {
                    skipped++
                    futureSkipped++
                    return@forEach
                }
                stored.schemaVersion < ChartTemplateDefaults.CURRENT_SCHEMA_VERSION && stored.schemaVersion >= 0 ->
                    stored.copy(schemaVersion = ChartTemplateDefaults.CURRENT_SCHEMA_VERSION)
                else -> {
                    skipped++
                    return@forEach
                }
            }
            val reservedMismatch = candidate.id.startsWith("builtin.") != candidate.isBuiltIn
            if (!reservedMismatch && validate(candidate).isEmpty() && !isUnknownFuture(candidate)) {
                templates[candidate.id] = candidate
            } else {
                skipped++
            }
        }
        if (skipped > 0 && !rootSchemaNewer) {
            lastLoadWarning = listOfNotNull(lastLoadWarning, "$skipped stored template entry(ies) were invalid or from a newer schema and were skipped.").joinToString(" ")
            if (futureSkipped > 0) {
                val backedUp = backupBeforeOverwrite(f)
                if (backedUp) {
                    persistBlockedReason = "contains $futureSkipped template entry(ies) from a newer schema; writes are blocked to protect newer data."
                    lastLoadWarning = listOfNotNull(lastLoadWarning, "Future-schema entries preserved in backup $lastBackupPath.").joinToString(" ")
                }
            } else {
                val backedUp = backupBeforeOverwrite(f)
                if (backedUp) {
                    lastLoadWarning = listOfNotNull(lastLoadWarning, "Skipped entries preserved in backup $lastBackupPath.").joinToString(" ")
                }
            }
        }
        if (decoded.defaultTemplateId != null && templates.containsKey(decoded.defaultTemplateId)) {
            defaultTemplateId = decoded.defaultTemplateId
        } else if (templates.isNotEmpty()) {
            defaultTemplateId = templates.values.firstOrNull { it.id == DEFAULT_TEMPLATE_ID }?.id ?: templates.keys.first()
        }
    }

    /** Copies the unreadable/unsupported template file before any later write can replace it. */
    private fun backupBeforeOverwrite(f: File): Boolean {
        if (lastBackupPath != null) return true
        val parent = f.parentFile
        val base = "${f.name}.corrupt-${System.currentTimeMillis()}"
        var backup = File(parent, base)
        var suffix = 1
        while (backup.exists()) backup = File(parent, "$base-${suffix++}")
        val ok = runCatching {
            f.copyTo(backup, overwrite = false)
            true
        }.getOrDefault(false)
        if (ok) {
            lastBackupPath = backup.absolutePath
            return true
        }
        persistBlockedReason = "has an unreadable original without a backup; writes are blocked."
        lastLoadWarning = listOfNotNull(
            lastLoadWarning,
            "Could not back up the unreadable template store; writes are blocked to protect the original file.",
        ).joinToString(" ")
        return false
    }

    private fun isUnknownFuture(template: ChartTemplate): Boolean =
        template.schemaVersion > ChartTemplateDefaults.CURRENT_SCHEMA_VERSION

    private fun persist(): Boolean {
        lastPersistWarning = null
        val f = file ?: return true
        val blocked = persistBlockedReason
        if (blocked != null) {
            lastPersistWarning = "${f.name} $blocked"
            return false
        }
        return runCatching {
            f.parentFile?.mkdirs()
            val payload = TemplateStoreFile(
                schemaVersion = 1,
                defaultTemplateId = defaultTemplateId,
                templates = templates.values.toList(),
            )
            val temp = File(f.parentFile, f.name + ".tmp")
            try {
                temp.writeText(json.encodeToString(TemplateStoreFile.serializer(), payload))
                replaceTemplateFile(temp, f)
            } finally {
                if (temp.exists()) temp.delete()
            }
            lastPersistWarning = null
            true
        }.getOrElse { error ->
            lastPersistWarning = "${f.name} could not be written (${error.javaClass.simpleName})"
            false
        }
    }

    fun all(): List<ChartTemplate> = templates.values.toList()
    fun builtIns(): List<ChartTemplate> = templates.values.filter { it.isBuiltIn }
    fun userTemplates(): List<ChartTemplate> = templates.values.filter { !it.isBuiltIn }
    fun find(id: String): ChartTemplate? = templates[id]
    fun defaultTemplate(): ChartTemplate = templates[defaultTemplateId] ?: templates.values.firstOrNull() ?: ChartTemplateDefaults.cleanPriceActionForFallback()
    fun isDefault(id: String): Boolean = id == defaultTemplateId

    fun validate(template: ChartTemplate): List<String> {
        val errors = ArrayList<String>()
        if (!ID_REGEX.matches(template.id)) errors += "Template id must match ^[a-z0-9][a-z0-9._-]{2,63}$"
        if (template.name.isBlank()) errors += "Template name must not be blank"
        if (template.name.length > 60) errors += "Template name must be 60 characters or fewer"
        if (template.description.length > 400) errors += "Template description must be 400 characters or fewer"
        if (template.schemaVersion != ChartTemplateDefaults.CURRENT_SCHEMA_VERSION) errors += "Unsupported schema version ${template.schemaVersion}"
        val v = template.visual
        listOf(
            "backgroundColorToken" to v.backgroundColorToken,
            "bullColorToken" to v.bullColorToken,
            "bearColorToken" to v.bearColorToken,
            "wickBullColorToken" to v.wickBullColorToken,
            "wickBearColorToken" to v.wickBearColorToken,
            "borderColorToken" to v.borderColorToken,
        ).forEach { (field, token) -> if (token !in ChartLayers.colorTokens) errors += "Unknown colour token '$token' for $field" }
        if (!v.textScale.isFinite() || v.textScale !in 0.8f..1.6f) errors += "textScale must be within 0.8..1.6"
        if (v.gridLineStyle !in setOf("solid", "dashed", "dotted", "none")) errors += "Unknown gridLineStyle '${v.gridLineStyle}'"
        if (v.crosshairStyle !in setOf("solid", "dashed", "dotted")) errors += "Unknown crosshairStyle '${v.crosshairStyle}'"
        val c = template.chart
        if (c.defaultSymbol != c.defaultSymbol.trim() || c.defaultSymbol.length > 16) errors += "defaultSymbol must have at most 16 characters, or be empty to keep the market of the chart"
        if (Timeframe.entries.none { it.label == c.defaultTimeframe }) errors += "Unknown defaultTimeframe '${c.defaultTimeframe}'"
        if (c.timeScale !in setOf("UTC", "LOCAL")) errors += "timeScale must be UTC or LOCAL"
        if (c.visibleHistoryBars !in 20..600) errors += "visibleHistoryBars must be within 20..600"
        if (c.multiChartTimeframes.size > c.layout.count) errors += "multiChartTimeframes has more entries than the layout pane count"
        c.multiChartTimeframes.forEach { tf -> if (Timeframe.entries.none { it.label == tf }) errors += "Unknown pane timeframe '$tf'" }
        template.indicators.forEach { ind ->
            val indicator = ind.indicator()
            if (indicator == null) errors += "Unknown indicator '${ind.indicatorId}'"
            if (ind.pane !in setOf("AUTO", "OVERLAY", "SEPARATE")) errors += "Unknown pane '${ind.pane}' for indicator ${ind.indicatorId}"
            if (ind.colorToken !in ChartLayers.colorTokens) errors += "Unknown colour token '${ind.colorToken}' for indicator ${ind.indicatorId}"
            if (!ind.lineWidth.isFinite() || ind.lineWidth !in 0.5f..6f) errors += "lineWidth out of range for indicator ${ind.indicatorId}"
            if (indicator != null) {
                ind.params.forEach { (key, value) ->
                    val param = indicator.metadata.params.firstOrNull { it.key == key }
                    if (param == null) errors += "Unknown parameter '$key' for indicator ${ind.indicatorId}"
                    else if (!value.isFinite() || value < param.min || value > param.max) errors += "Parameter '$key' out of range for indicator ${ind.indicatorId}"
                }
            }
            if (ind.visible.not() && template.indicators.none { it.visible }) {
                // All hidden is valid (price-action only).
            }
        }
        val unknownLayers = template.layers.visibility.keys.filter { it !in ChartLayers.ids }
        if (unknownLayers.isNotEmpty()) errors += "Unknown layer ids: ${unknownLayers.joinToString()}"
        val missingOrder = ChartLayers.ids.filter { it !in template.layers.order }
        if (missingOrder.isNotEmpty()) errors += "Layer order is missing: ${missingOrder.joinToString()}"
        if (template.layers.order.distinct().size != template.layers.order.size) errors += "Layer order contains duplicates"
        val unknownOrder = template.layers.order.filter { it !in ChartLayers.ids }
        if (unknownOrder.isNotEmpty()) errors += "Layer order contains unknown ids: ${unknownOrder.joinToString()}"
        val w = template.workspace
        if (w.leftPanel !in ChartLayers.panelIds) errors += "Unknown leftPanel '${w.leftPanel}'"
        if (w.rightPanel !in ChartLayers.panelIds) errors += "Unknown rightPanel '${w.rightPanel}'"
        if (w.bottomPanel !in ChartLayers.panelIds) errors += "Unknown bottomPanel '${w.bottomPanel}'"
        if (w.leftWidthDp !in 180..480) errors += "leftWidthDp must be within 180..480"
        if (w.rightWidthDp !in 240..560) errors += "rightWidthDp must be within 240..560"
        if (w.watchlistPlacement !in setOf("LEFT", "RIGHT")) errors += "watchlistPlacement must be LEFT or RIGHT"
        if (w.aiPanelPlacement !in setOf("LEFT", "RIGHT", "BOTTOM")) errors += "aiPanelPlacement must be LEFT, RIGHT or BOTTOM"
        if (w.panelOrder.distinct().size != w.panelOrder.size) errors += "panelOrder contains duplicates"
        return errors
    }

    private fun slugId(prefix: String, name: String): String {
        val base = name.lowercase().map { if (it.isLetterOrDigit()) it else '_' }.joinToString("").trim('_').ifBlank { "template" }.take(28)
        var candidate = "$prefix.$base"
        var n = 2
        while (templates.containsKey(candidate)) {
            candidate = "$prefix.$base.${n}"
            n++
        }
        return candidate
    }

    fun createFrom(name: String, description: String = "", basedOn: ChartTemplate? = null, workspace: WorkspaceLayoutSettings? = null, layers: LayerSettings? = null): TemplateOutcome<ChartTemplate> {
        if (name.isBlank()) return TemplateOutcome.Error("INVALID_NAME", "Template name must not be blank")
        val now = clock()
        val source = basedOn ?: defaultTemplate()
        val template = source.copy(
            id = slugId("user", name),
            name = name.trim(),
            description = description.trim(),
            isBuiltIn = false,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
            layers = layers ?: source.layers,
            workspace = workspace ?: source.workspace,
        )
        return save(template, allowBuiltInEdit = false)
    }

    fun save(template: ChartTemplate, allowBuiltInEdit: Boolean = true, preserveTimestamps: Boolean = false): TemplateOutcome<ChartTemplate> {
        if (template.id.startsWith("ai.draft.")) {
            return TemplateOutcome.Error("RESERVED_ID", "Template id prefix 'ai.draft.' is reserved for isolated AI drafts")
        }
        val existing = templates[template.id]
        if (template.isBuiltIn) {
            if (!allowBuiltInEdit) return TemplateOutcome.Error("BUILTIN_READ_ONLY", "Built-in templates cannot be overwritten by user templates")
            if (existing?.isBuiltIn != true) {
                return TemplateOutcome.Error("BUILTIN_READ_ONLY", "Only factory built-in templates can be built-in; user templates cannot be promoted")
            }
        } else {
            if (template.id.startsWith("builtin.")) {
                return TemplateOutcome.Error("BUILTIN_READ_ONLY", "Template ids with prefix 'builtin.' are reserved for factory built-ins")
            }
            if (existing?.isBuiltIn == true) {
                return TemplateOutcome.Error("BUILTIN_READ_ONLY", "Built-in template ids cannot be reused; duplicate the template instead")
            }
        }
        val toSave = if (preserveTimestamps) {
            template.copy(schemaVersion = ChartTemplateDefaults.CURRENT_SCHEMA_VERSION)
        } else {
            template.copy(
                updatedAtEpochMs = clock(),
                createdAtEpochMs = if (template.createdAtEpochMs == 0L) clock() else template.createdAtEpochMs,
                schemaVersion = ChartTemplateDefaults.CURRENT_SCHEMA_VERSION,
            )
        }
        val errors = validate(toSave)
        if (errors.isNotEmpty()) return TemplateOutcome.Error("INVALID_TEMPLATE", errors.joinToString("; "))
        val previous = templates[toSave.id]
        templates[toSave.id] = toSave
        if (!persist()) {
            if (previous == null) templates.remove(toSave.id) else templates[toSave.id] = previous
            return TemplateOutcome.Error("PERSIST_FAILED", lastPersistWarning ?: "Template could not be saved")
        }
        return TemplateOutcome.Ok(toSave)
    }

    fun update(id: String, transform: (ChartTemplate) -> ChartTemplate): TemplateOutcome<ChartTemplate> {
        val current = templates[id] ?: return TemplateOutcome.Error("NOT_FOUND", "Template '$id' does not exist")
        return save(transform(current).copy(id = current.id, isBuiltIn = current.isBuiltIn))
    }

    fun duplicate(id: String, newName: String): TemplateOutcome<ChartTemplate> {
        val current = templates[id] ?: return TemplateOutcome.Error("NOT_FOUND", "Template '$id' does not exist")
        if (newName.isBlank()) return TemplateOutcome.Error("INVALID_NAME", "Template name must not be blank")
        val now = clock()
        val copy = current.copy(
            id = slugId("user", newName),
            name = newName.trim(),
            description = if (current.isBuiltIn) "Copy of built-in template '${current.name}'." else current.description,
            isBuiltIn = false,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )
        val errors = validate(copy)
        if (errors.isNotEmpty()) return TemplateOutcome.Error("INVALID_TEMPLATE", errors.joinToString("; "))
        val previous = templates[copy.id]
        templates[copy.id] = copy
        if (!persist()) {
            if (previous == null) templates.remove(copy.id) else templates[copy.id] = previous
            return TemplateOutcome.Error("PERSIST_FAILED", lastPersistWarning ?: "Template could not be duplicated")
        }
        return TemplateOutcome.Ok(copy)
    }

    fun rename(id: String, newName: String): TemplateOutcome<ChartTemplate> {
        if (newName.isBlank()) return TemplateOutcome.Error("INVALID_NAME", "Template name must not be blank")
        return update(id) { it.copy(name = newName.trim()) }
    }

    /** Deleting requires explicit confirmation; built-ins are protected (use restoreDefaults to reset them). */
    fun delete(id: String, confirmed: Boolean): TemplateOutcome<Unit> {
        val current = templates[id] ?: return TemplateOutcome.Error("NOT_FOUND", "Template '$id' does not exist")
        if (!confirmed) return TemplateOutcome.Error("CONFIRMATION_REQUIRED", "Deleting '${current.name}' requires confirmation")
        if (current.isBuiltIn) return TemplateOutcome.Error("BUILTIN_PROTECTED", "Built-in templates cannot be deleted; edit them or restore defaults")
        val previousDefault = defaultTemplateId
        val removed = templates.remove(id)!!
        if (defaultTemplateId == id) {
            defaultTemplateId = templates.values.firstOrNull { it.isBuiltIn }?.id ?: templates.keys.firstOrNull() ?: DEFAULT_TEMPLATE_ID
        }
        if (!persist()) {
            templates[removed.id] = removed
            defaultTemplateId = previousDefault
            return TemplateOutcome.Error("PERSIST_FAILED", lastPersistWarning ?: "Template could not be deleted")
        }
        return TemplateOutcome.Ok(Unit)
    }

    fun setDefault(id: String): TemplateOutcome<Unit> {
        if (!templates.containsKey(id)) return TemplateOutcome.Error("NOT_FOUND", "Template '$id' does not exist")
        val previous = defaultTemplateId
        defaultTemplateId = id
        if (!persist()) {
            defaultTemplateId = previous
            return TemplateOutcome.Error("PERSIST_FAILED", lastPersistWarning ?: "Default template could not be saved")
        }
        return TemplateOutcome.Ok(Unit)
    }

    /**
     * Restores the five built-in example templates to their factory definitions.
     * User templates are preserved (upgrades never overwrite user templates).
     */
    fun restoreDefaults(): Int {
        val factory = ChartTemplateDefaults.builtIns(clock())
        val previousTemplates = LinkedHashMap(templates)
        val previousDefault = defaultTemplateId
        factory.forEach { templates[it.id] = it }
        if (!templates.containsKey(defaultTemplateId)) defaultTemplateId = DEFAULT_TEMPLATE_ID
        if (!persist()) {
            templates.clear()
            templates.putAll(previousTemplates)
            defaultTemplateId = previousDefault
            return 0
        }
        return factory.size
    }

    fun exportTemplate(id: String): TemplateOutcome<String> {
        val current = templates[id] ?: return TemplateOutcome.Error("NOT_FOUND", "Template '$id' does not exist")
        val errors = validate(current)
        if (errors.isNotEmpty()) return TemplateOutcome.Error("INVALID_TEMPLATE", errors.joinToString("; "))
        val pretty = Json { encodeDefaults = true; prettyPrint = true }
        return TemplateOutcome.Ok(pretty.encodeToString(ChartTemplate.serializer(), current))
    }

    fun importTemplate(jsonText: String): TemplateOutcome<ChartTemplate> {
        if (jsonText.length > MAX_IMPORT_CHARS) {
            return TemplateOutcome.Error("IMPORT_TOO_LARGE", "Template JSON is ${jsonText.length} characters; limit is $MAX_IMPORT_CHARS.")
        }
        val migrated = runCatching { ChartTemplateMigrations.migrate(jsonText) }
            .getOrElse { return TemplateOutcome.Error("INVALID_JSON", it.message ?: "Invalid template JSON") }
        val decoded = runCatching { json.decodeFromString(ChartTemplate.serializer(), migrated).let { it.copy(layers = it.layers.complete()) } }
            .getOrElse { return TemplateOutcome.Error("INVALID_TEMPLATE", "Template JSON does not match schema v${ChartTemplateDefaults.CURRENT_SCHEMA_VERSION}: ${it.message?.take(140)}") }
        val errors = validate(decoded)
        if (errors.isNotEmpty()) return TemplateOutcome.Error("INVALID_TEMPLATE", errors.joinToString("; "))
        if (decoded.id.startsWith("ai.draft.")) {
            return TemplateOutcome.Error("RESERVED_ID", "Template id prefix 'ai.draft.' is reserved for isolated AI drafts")
        }
        val now = clock()
        val conflict = templates.containsKey(decoded.id)
        val reservedBuiltInId = decoded.id.startsWith("builtin.")
        val needsNewId = conflict || reservedBuiltInId
        val imported = decoded.copy(
            id = if (needsNewId) slugId("user", decoded.name.ifBlank { "imported" }) else decoded.id,
            name = if (conflict) "${decoded.name} (imported)" else decoded.name,
            isBuiltIn = false,
            createdAtEpochMs = if (decoded.createdAtEpochMs == 0L) now else decoded.createdAtEpochMs,
            updatedAtEpochMs = now,
        )
        val previous = templates[imported.id]
        templates[imported.id] = imported
        if (!persist()) {
            if (previous == null) templates.remove(imported.id) else templates[imported.id] = previous
            return TemplateOutcome.Error("PERSIST_FAILED", lastPersistWarning ?: "Imported template could not be saved")
        }
        return TemplateOutcome.Ok(imported)
    }

    companion object {
        const val DEFAULT_TEMPLATE_ID = "builtin.clean_price_action"
        const val MAX_IMPORT_CHARS = 256 * 1024
        private val ID_REGEX = Regex("^[a-z0-9][a-z0-9._-]{2,63}$")
    }
}

private fun replaceTemplateFile(temp: File, file: File) {
    try {
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } catch (_: Exception) {
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}

private fun ChartTemplateDefaults.cleanPriceActionForFallback(): ChartTemplate =
    builtIns(0L).first { it.id == ChartTemplateRepository.DEFAULT_TEMPLATE_ID }

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class TerminalSession(
    val schemaVersion: Int = 1,
    val state: ChartState,
    val layers: LayerSettings? = null,
    val workspace: WorkspaceLayoutSettings? = null,
    val visual: ChartVisualSettings? = null,
    val savedAtEpochMs: Long = 0L,
    /** Null in a session that was saved before there were modes. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val reading: ReadingMode? = null,
    /** IDs of the markets that the engines compare with the one on the chart. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val compared: List<String> = emptyList(),
    /** The pair of bar sizes that the owner chose for SNRZ, or null when it follows the chart. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val snrz: String? = null,
)

/**
 * Persists the last chart state (symbol, timeframe, layout, indicators, mode, replay position)
 * across restarts. V5 N05: the text can live in any backend ([read]/[write]); the app keeps it in
 * the `terminal` section of the layout store, and the [File] constructor keeps the P2.1 file format.
 */
class TerminalSessionStore(private val read: () -> String?, private val write: (String) -> Boolean) {
    constructor(file: File) : this(
        read = { if (file.exists()) file.readText() else null },
        write = { text ->
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(text)
            if (!temp.renameTo(file)) {
                file.writeText(temp.readText())
                temp.delete()
            }
            true
        },
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
    var lastLoadWarning: String? = null
        private set

    fun loadSession(): TerminalSession? {
        val text = runCatching { read() }.getOrElse { error ->
            lastLoadWarning = "Terminal session unreadable (${error.javaClass.simpleName}); defaults used."
            return null
        } ?: return null
        return runCatching {
            val decoded = json.decodeFromString(TerminalSession.serializer(), text)
            if (decoded.schemaVersion > 1) {
                lastLoadWarning = "Terminal session schema ${decoded.schemaVersion} unsupported; defaults used."
                null
            } else {
                decoded.copy(layers = decoded.layers?.complete())
            }
        }.getOrElse { error ->
            lastLoadWarning = "Terminal session unreadable (${error.javaClass.simpleName}); defaults used."
            null
        }
    }

    fun load(): ChartState? = loadSession()?.state

    fun save(state: ChartState, nowMs: Long = 0L): Boolean = saveSession(TerminalSession(state = state, savedAtEpochMs = nowMs))

    fun encode(session: TerminalSession): String = json.encodeToString(TerminalSession.serializer(), session.copy(schemaVersion = 1))

    fun saveSession(session: TerminalSession): Boolean = runCatching { write(encode(session)) }.getOrDefault(false)
}
