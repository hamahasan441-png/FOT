package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.designsystem.perf.FotPerfTrace
import com.fot.core.marketdata.VolumeSemantics
import com.fot.core.model.AssetClass
import com.fot.core.model.layout.LayoutParticipant
import com.fot.core.model.layout.LayoutStore
import com.fot.core.p23.quant.AdaptiveProfileConfig
import com.fot.core.p23.quant.BacktestVariant
import com.fot.core.p23.quant.BigTradeMode
import com.fot.core.p23.quant.FootprintSettingsLibrary
import com.fot.core.p23.quant.InstitutionalBacktester
import com.fot.core.p23.quant.InstitutionalChartLayer
import com.fot.core.p23.quant.InstitutionalChartLayerBuilder
import com.fot.core.p23.quant.InstitutionalOverlayStyle
import com.fot.core.p23.quant.InstitutionalPerformanceProbe
import com.fot.core.p23.quant.InstitutionalReplayDataset
import com.fot.core.p23.quant.InstitutionalReplayEngine
import com.fot.core.p23.quant.InstitutionalSignalCache
import com.fot.core.p23.quant.InstitutionalTemplate
import com.fot.core.p23.quant.InstitutionalTemplates
import com.fot.core.p23.quant.InstitutionalWorkspace
import com.fot.core.p23.quant.ProfileConfig
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.QuantTimeframe
import com.fot.core.p23.quant.ReplayStepReport
import com.fot.core.p23.quant.SessionCalendar
import com.fot.core.p23.quant.StrategyAction
import com.fot.core.p23.quant.StrategyDecision
import com.fot.core.p23.quant.quantTimeframeFor
import com.fot.feature.workspace.terminal.TerminalController
import java.io.File
import java.math.BigDecimal
import java.util.Properties

/**
 * State holder for the P2.3.1 institutional terminal. V5 N05: its settings live in the
 * `institutional` section of the shared [LayoutStore]; the old
 * `p2_3_1/institutional_terminal.properties` is imported once and kept as a `.migrated-bak` backup.
 * It never touches existing chart/terminal/quant templates, signals or paper history. All visual state is derived from shared FOT
 * engines and deterministic synthetic demo fixtures, so nothing is presented as live data.
 */
class InstitutionalTerminalController(
    filesDir: File,
    val terminal: TerminalController,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val persist: Boolean = true,
    private val layoutStore: LayoutStore? = if (persist) LayoutStore.shared(LayoutStore.fileIn(filesDir)) else null,
) {
    private val dir = File(filesDir, "p2_3_1")
    private val storeFile = File(dir, "institutional_terminal.properties")
    private val savedOverrides = LinkedHashMap<String, SavedStyle>()
    private val presets = LinkedHashMap<String, Map<String, SavedStyle>>()

    private data class SavedStyle(val enabled: Boolean, val opacity: Float, val colorHex: String, val thicknessDp: Float, val presetId: String, val settings: Map<String, String>)

    var workspace: InstitutionalWorkspace by mutableStateOf(InstitutionalWorkspace.TRADING_FOCUS)
        private set

    /**
     * V5 N03: the active Unified Terminal workspace. Persisted as `unifiedWorkspace` (schema 2); a v1 file
     * has no such key and migrates to [UnifiedTerminalWorkspace.DEFAULT] with its other keys kept.
     */
    var unifiedWorkspace: UnifiedTerminalWorkspace by mutableStateOf(UnifiedTerminalWorkspace.DEFAULT)
        private set

    /**
     * V5 N03 (failure behaviour): set when the preferences file could not be read or held invalid values.
     * Those values fall back to defaults; the terminal shows this once until dismissed. Never persisted.
     */
    var loadNotice: String? by mutableStateOf(null)
        private set
    var templateId: String by mutableStateOf(DEFAULT_TEMPLATE_ID)
        private set
    var overlays: List<InstitutionalOverlayStyle> by mutableStateOf(
        InstitutionalTemplates.catalog().firstOrNull { it.id == DEFAULT_TEMPLATE_ID }?.overlays ?: InstitutionalTemplates.catalog().first().overlays,
    )
        private set
    var rightPanelWidthDp: Float by mutableStateOf(316f)
        private set

    /**
     * V5 C02: delta / CVD pane heights as a fraction of the chart canvas, clamped to the token limits.
     * V5 N05: persisted as `flowPane.<layerId>` (schema 3).
     */
    var flowPaneFractions: Map<String, Float> by mutableStateOf(emptyMap())
        private set

    fun resizeFlowPane(layerId: String, step: Float) {
        val current = flowPaneFractions[layerId] ?: com.fot.core.charts.orderflow.FlowPaneLayout.DEFAULT_FRACTION
        flowPaneFractions = flowPaneFractions + (layerId to com.fot.core.charts.orderflow.FlowPaneLayout.clampFraction(current + step))
        save()
    }
    var rightPanelCollapsed: Boolean by mutableStateOf(false)
        private set
    var revision by mutableStateOf(0)
        private set
    var paperTickets: List<InstitutionalPaperTicket> by mutableStateOf(emptyList())
        private set
    var researchBundle: InstitutionalResearchBundle? by mutableStateOf(null)
        private set
    var researchStatus: String by mutableStateOf("NOT RUN")
    var lastActionMessage: String by mutableStateOf("")
        private set
    var decisionHistory: List<Pair<String, String>> by mutableStateOf(emptyList())
        private set

    private var cachedKey: String = ""
    private var cachedStep: ReplayStepReport? = null

    init {
        load()
        layoutStore?.register(layoutParticipant())
    }

    companion object {
        const val DEFAULT_TEMPLATE_ID = "adaptive-dual-hvn-big-trade-pro-forex-full"

        /** V5 N03: 1 = P2.3.1 (no unified key); 2 = adds `unifiedWorkspace`; 3 (V5 N05) = adds `flowPane.<layerId>`. */
        const val SCHEMA_VERSION = 3

        /** V5 N05: this controller's section in the layout store. */
        const val LAYOUT_OWNER = "institutional"

        /** Keys that are user data, not layout: a named layout or "Reset layout" never changes them. */
        private fun isDataKey(key: String) = key == "presetNames" || key.startsWith("preset.") || key == "paperTicketCount" || key.startsWith("ticket.")

        // In the companion: load() runs from init, before later member initialisers.
        private val HEX = Regex("^#[0-9A-Fa-f]{6}$")
    }

    fun templates(): List<InstitutionalTemplate> = InstitutionalTemplates.catalog()
    fun currentTemplate(): InstitutionalTemplate = templates().firstOrNull { it.id == templateId } ?: templates().first()
    fun presetNames(): List<String> = presets.keys.sorted()
    fun isUsingSavedOverrides(): Boolean = savedOverrides.isNotEmpty()

    fun selectWorkspace(next: InstitutionalWorkspace) {
        workspace = next
        // V5 N03: an institutional selection is also the unified selection (Dual HVN stays if it maps here).
        if (unifiedWorkspace.institutional != next) unifiedWorkspace = UnifiedTerminalWorkspace.forInstitutional(next)
        save()
    }

    /** V5 N03: select a Unified Terminal workspace; its analytics workspace follows (Advanced Chart keeps it). */
    fun selectUnifiedWorkspace(next: UnifiedTerminalWorkspace) {
        unifiedWorkspace = next
        next.institutional?.let { workspace = it }
        save()
    }

    fun dismissLoadNotice() {
        loadNotice = null
    }

    /**
     * Switches template scope. Existing user overlay customisations are preserved; the template's
     * layer list and preset metadata merge underneath them. Existing FOT chart layouts and saved
     * templates are never modified.
     */
    fun selectTemplate(id: String) {
        val tpl = templates().firstOrNull { it.id == id } ?: return
        templateId = tpl.id
        overlays = tpl.overlays.map { preset ->
            val saved = savedOverrides[preset.layerId]
            if (saved != null) preset.copy(
                enabled = saved.enabled, opacity = saved.opacity.coerceIn(0f, 1f), colorHex = saved.colorHex,
                thicknessDp = saved.thicknessDp.coerceAtLeast(0.2f), presetId = saved.presetId,
                settings = preset.settings + saved.settings,
            ) else preset
        }
        invalidateCache()
        lastActionMessage = "Template applied: ${tpl.name}. User overlay customisations preserved; chart workspace and saved templates untouched."
        save()
    }

    fun applyTemplateDefaultsReset() {
        val tpl = currentTemplate()
        savedOverrides.clear()
        overlays = tpl.overlays
        invalidateCache()
        lastActionMessage = "Template defaults restored for ${tpl.name}. Existing FOT chart templates are untouched."
        save()
    }

    fun updateOverlay(layerId: String, transform: (InstitutionalOverlayStyle) -> InstitutionalOverlayStyle) {
        overlays = overlays.map { style ->
            if (style.layerId != layerId) style else transform(style).let { next ->
                next.copy(opacity = next.opacity.coerceIn(0f, 1f), thicknessDp = next.thicknessDp.coerceIn(0.2f, 6f), presetId = "custom")
            }
        }
        overlays.firstOrNull { it.layerId == layerId }?.let { style ->
            savedOverrides[layerId] = SavedStyle(style.enabled, style.opacity, style.colorHex, style.thicknessDp, style.presetId, style.settings)
        }
        invalidateCache()
        save()
    }

    fun toggleOverlay(layerId: String) = updateOverlay(layerId) { it.copy(enabled = !it.enabled) }

    fun setOverlayPreset(layerId: String, presetId: String) {
        val palettes = mapOf(
            "default" to null,
            "high-contrast" to ("#FFFFFF" to 1.0f),
            "fot-gold" to ("#D4AF37" to 0.9f),
            "emerald" to ("#2BB673" to 0.85f),
            "crimson" to ("#E0525E" to 0.85f),
            "slate" to ("#94A3B8" to 0.7f),
        )
        val palette = palettes[presetId] ?: return
        val base = currentTemplate().overlays.firstOrNull { it.layerId == layerId }
        updateOverlay(layerId) { cur ->
            if (palette == null && base != null) cur.copy(enabled = base.enabled, opacity = base.opacity, colorHex = base.colorHex, thicknessDp = base.thicknessDp, presetId = "default")
            else cur.copy(colorHex = palette.first, opacity = (if (cur.opacity < 0.4f) 0.8f else cur.opacity), presetId = presetId)
        }
    }

    fun resetOverlay(layerId: String) {
        val base = currentTemplate().overlays.firstOrNull { it.layerId == layerId } ?: return
        savedOverrides.remove(layerId)
        overlays = overlays.map { if (it.layerId == layerId) base else it }
        invalidateCache()
        save()
    }

    fun resetAllOverlays() {
        savedOverrides.clear()
        overlays = currentTemplate().overlays
        invalidateCache()
        save()
    }

    fun updateRightPanelWidthDp(width: Float) {
        rightPanelWidthDp = width.coerceIn(248f, 420f)
        save()
    }

    fun toggleRightPanel() {
        rightPanelCollapsed = !rightPanelCollapsed
        save()
    }

    fun savePreset(name: String): Boolean {
        val clean = name.trim()
        if (clean.isEmpty() || clean.length > 28 || clean in presets) return false
        presets[clean] = overlays.associate { s ->
            s.layerId to SavedStyle(s.enabled, s.opacity, s.colorHex, s.thicknessDp, s.presetId, s.settings)
        }
        lastActionMessage = "User preset saved: $clean"
        save()
        return true
    }

    fun applyPreset(name: String): Boolean {
        val preset = presets[name] ?: return false
        overlays = overlays.map { cur -> preset[cur.layerId]?.let { s -> cur.copy(enabled = s.enabled, opacity = s.opacity, colorHex = s.colorHex, thicknessDp = s.thicknessDp, presetId = s.presetId) } ?: cur }
        invalidateCache()
        lastActionMessage = "User preset applied: $name"
        save()
        return true
    }

    fun deletePreset(name: String): Boolean {
        val removed = presets.remove(name) != null
        if (removed) save()
        return removed
    }

    private fun invalidateCache() {
        cachedKey = ""
        cachedStep = null
        revision++
    }

    // ------------------------------------------------------------------ dataset and replay

    fun currentMarketType(): QuantMarketType {
        val pane = terminal.state.activePane()
        val instrument = terminal.instrumentFor(pane)
        return if (instrument.assetClass == AssetClass.CRYPTO) QuantMarketType.CRYPTO else QuantMarketType.FOREX
    }

    fun dataset(): InstitutionalReplayDataset {
        val pane = terminal.state.activePane()
        val snapshot = terminal.snapshotFor(pane)
        val instrument = terminal.instrumentFor(pane)
        val market = if (instrument.assetClass == AssetClass.CRYPTO) QuantMarketType.CRYPTO else QuantMarketType.FOREX
        val tpl = currentTemplate()
        val session = if (market == QuantMarketType.CRYPTO) SessionCalendar.CRYPTO_UTC_24H else SessionCalendar.FOREX_LONDON
        val tick = BigDecimal.valueOf(instrument.tickSize).stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }
        val profile = tpl.profileConfig
        val adaptive = tpl.adaptiveConfig.copy(profile = profile)
        val footprintSettings = FootprintSettingsLibrary.forMarket(market, tick).let { base ->
            base.copy(
                imbalanceRatio = tpl.footprintSettings.imbalanceRatio,
                minImbalanceVolume = tpl.footprintSettings.minImbalanceVolume,
                minSampleSize = tpl.footprintSettings.minSampleSize,
                stackedMinLevels = tpl.footprintSettings.stackedMinLevels,
                method = tpl.footprintSettings.method,
            )
        }
        val series = MarketSeries(
            symbol = terminal.symbolOf(pane),
            timeframe = pane.timeframe(),
            candles = snapshot.candles,
            feedId = snapshot.feedIdentity.feedId,
            feedLabel = snapshot.feedIdentity.displayName,
            isSynthetic = snapshot.isSynthetic,
            volumeSemantics = snapshot.volumeSemantics.label,
            volumeAvailable = snapshot.volumeSemantics != VolumeSemantics.UNSUPPORTED,
            dataWarnings = listOf(if (snapshot.isSynthetic) "Deterministic synthetic demo fixture; no trade-event or order-book feed is connected." else "Finished candles only; no trade-event or order-book feed is connected."),
        )
        val notes = listOf(
            "Data source: ${snapshot.feedIdentity.displayName} (${snapshot.feedIdentity.sourceKind.name}); isSynthetic=${snapshot.isSynthetic}. ${if (snapshot.isSynthetic) "Not exchange data." else "Candles and volume of this one source."}",
            "No trade events connected: footprint uses clearly labelled OHLCV volume approximation; no Bid x Ask, delta or aggressor claim.",
            if (market == QuantMarketType.FOREX) "Forex: tick/bar volume is provider volume, not centralized global Forex volume. Big Trade mode is FOREX_PROXY_MODE."
            else "Crypto: Big Trade mode is UNAVAILABLE_MODE without provider-verified trade stream; no synthetic big-trade events are invented.",
            "No order-book snapshots captured: DOM and liquidity heatmap stay UNAVAILABLE; missing depth is never fabricated.",
            "Template: ${tpl.name}; profile A=Active Session/Developing Volume Profile, profile B=Adaptive Composite/Adaptive Reference Profile.",
        )
        return InstitutionalReplayDataset(
            series = series, symbol = terminal.symbolOf(pane), marketType = market,
            quantTimeframe = quantTimeframeFor(pane.timeframe(), QuantTimeframe.H1), tickSize = tick,
            sessionDefinition = session, profileConfig = profile, adaptiveConfig = adaptive,
            footprintSettings = footprintSettings, trades = emptyList(), bookSnapshots = emptyList(), dataNotes = notes,
        )
    }

    fun effectiveIndex(): Int {
        val pane = terminal.state.activePane()
        val total = terminal.snapshotFor(pane).candles.size
        return (terminal.state.replayIndex ?: (total - 1)).coerceIn(0, (total - 1).coerceAtLeast(0))
    }

    fun replayStep(): ReplayStepReport {
        val pane = terminal.state.activePane()
        val idx = effectiveIndex()
        val lastBar = terminal.snapshotFor(pane).candles.getOrNull(idx)?.openTimeEpochMs
        val key = "${pane.instrumentId}|${pane.timeframeLabel}|$idx|$lastBar|$templateId|$revision"
        cachedStep?.takeIf { cachedKey == key }?.let { return it }
        val ds = dataset()
        val step = FotPerfTrace.trace("FotReplayStep") {
            InstitutionalReplayEngine.replayStep(ds, idx.coerceIn(0, ds.series.candles.lastIndex.coerceAtLeast(0)))
        }
        cachedKey = key
        cachedStep = step
        step.decision?.let { d ->
            val entry = fmtReplayTime(step.asOfMs) to "${d.action.name} · risk ${d.riskStatus.name} · ${d.dominantScenario.name} · conf ${String.format(java.util.Locale.US, "%.2f", d.confidence)}"
            if (decisionHistory.firstOrNull()?.first != entry.first) decisionHistory = (listOf(entry) + decisionHistory).take(20)
        }
        return step
    }

    private fun fmtReplayTime(ms: Long): String =
        java.text.SimpleDateFormat("dd MMM HH:mm", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date(ms)) + " UTC"

    fun terminalHistorySnapshot(): List<Pair<String, String>> = decisionHistory

    fun chartLayer(): InstitutionalChartLayer? {
        val pane = terminal.state.activePane()
        val step = replayStep()
        val ds = dataset()
        val bars = ds.quantBars
        return FotPerfTrace.trace("FotChartLayerBuild") {
            InstitutionalChartLayerBuilder.build(
                overlays = overlays,
                barTimesMs = bars.map { it.openTimeMs },
                closePrices = bars.map { it.close.toDouble() },
                barVolumes = bars.map { it.volume.toDouble() },
                barHighs = bars.map { it.high.toDouble() },
                barLows = bars.map { it.low.toDouble() },
                step = step,
                syntheticInput = ds.isSynthetic,
            )
        }
    }

    fun runResearchBlocking(): InstitutionalResearchBundle {
        val ds = dataset()
        val cache = InstitutionalSignalCache(ds)
        val ablation = InstitutionalBacktester.runAblation(ds, cache = cache)
        val walkForward = InstitutionalBacktester.runWalkForward(ds, BacktestVariant.G_ADAPTIVE_FULL, cache = cache)
        val adaptive = InstitutionalBacktester.runVariant(ds, BacktestVariant.G_ADAPTIVE_FULL, cache = cache)
        val perf = InstitutionalPerformanceProbe.run(eventCount = 4_000, incrementalSteps = 120, candleCount = 200)
        return InstitutionalResearchBundle(
            ablation = ablation, walkForward = walkForward, adaptiveBacktest = adaptive, performance = perf,
            datasetNotes = ds.dataNotes, computedAtMs = nowMs(),
        )
    }

    fun publishResearch(bundle: InstitutionalResearchBundle) {
        researchBundle = bundle
        researchStatus = "RUN COMPLETE (${bundle.ablation.verdict}; synthetic research diagnostics only)"
    }

    fun runResearchSuite() {
        researchStatus = "RUNNING"
        runCatching { runResearchBlocking() }.onSuccess { bundle ->
            publishResearch(bundle)
        }.onFailure { error ->
            researchStatus = "ERROR: ${error.message ?: error.javaClass.simpleName}"
        }
    }

    // ------------------------------------------------------------------ paper tickets (simulated only)

    fun requestPaperTicket(decision: StrategyDecision?): Boolean {
        if (decision == null) {
            lastActionMessage = "No strategy decision available."
            return false
        }
        if (decision.action != StrategyAction.ENTER_PAPER) {
            lastActionMessage = "Paper ticket rejected: strategy action is ${decision.action.name}; only ENTER_PAPER with Risk PASS can request a simulated ticket."
            return false
        }
        if (decision.riskStatus != com.fot.core.autonomous.ai.RiskState.PASS) {
            lastActionMessage = "Paper ticket rejected: Risk Engine ${decision.riskStatus.name} (final veto)."
            return false
        }
        val proposal = decision.riskProposal
        if (proposal == null) {
            lastActionMessage = "Paper ticket rejected: risk proposal incomplete."
            return false
        }
        val id = "PAPER-${paperTickets.size + 1}-${decision.decisionId.take(8)}"
        val ticket = InstitutionalPaperTicket(
            id = id, symbol = decision.symbol, side = proposal.direction.name,
            entryPrice = proposal.entry.toPlainString(), stopPrice = proposal.stopLoss.toPlainString(),
            targetPrice = proposal.takeProfit.toPlainString(), quantity = proposal.requestedQuantity?.toString() ?: "UNSPECIFIED",
            decisionId = decision.decisionId, openedAtMs = nowMs(),
        )
        paperTickets = (listOf(ticket) + paperTickets).take(30)
        lastActionMessage = "Simulated paper ticket $id logged for the existing paper engine. No broker/live order was sent."
        save()
        return true
    }

    // ------------------------------------------------------------------ persistence (own file only)

    private fun load() {
        if (!persist) return
        val store = layoutStore
        val section = store?.section(LAYOUT_OWNER)
        val savedProps = Properties()
        var readFailed = false
        if (section != null) {
            section.forEach { (k, v) -> savedProps.setProperty(k, v) }
        } else {
            readFailed = runCatching {
                if (storeFile.isFile) storeFile.inputStream().use { savedProps.load(it) }
            }.isFailure
            if (readFailed) savedProps.clear() // V5 N03: an unreadable file is not half-applied.
            // V5 N05: one-time import of the legacy file; the file is kept as `.migrated-bak`.
            if (!readFailed && store != null && storeFile.isFile) {
                val presetCount = savedProps.getProperty("presetNames")?.split('\u001F')?.count { it.isNotBlank() } ?: 0
                store.migrateLegacy(LAYOUT_OWNER, storeFile, savedProps.toStringMap(), presetCount)
            }
        }
        loadFrom(savedProps, readFailed)
    }

    private fun Properties.toStringMap(): Map<String, String> = stringPropertyNames().sorted().associateWith { getProperty(it) }

    private fun loadFrom(savedProps: Properties, readFailed: Boolean) {
        savedOverrides.clear()
        presets.clear()
        // V5 N03: values present but unusable fall back to defaults and are reported in [loadNotice].
        val invalid = LinkedHashSet<String>() // a layer appears in several templates; report each key once
        fun validate(key: String, ok: (String) -> Boolean) {
            val v = savedProps.getProperty(key) ?: return
            if (!ok(v)) invalid += key
        }
        validate("templateId") { id -> templates().any { it.id == id } }
        validate("workspace") { name -> InstitutionalWorkspace.entries.any { it.name == name } }
        validate("rightPanelWidthDp") { it.toFloatOrNull()?.isFinite() == true }
        validate("rightPanelCollapsed") { it.toBooleanStrictOrNull() != null }
        val version = savedProps.getProperty("schemaVersion")
        val catalog = templates()
        val loadedTemplate = catalog.firstOrNull { it.id == savedProps.getProperty("templateId") }
            ?: catalog.firstOrNull { it.id == DEFAULT_TEMPLATE_ID } ?: catalog.first()
        templateId = loadedTemplate.id
        workspace = InstitutionalWorkspace.entries.firstOrNull { it.name == savedProps.getProperty("workspace") } ?: InstitutionalWorkspace.TRADING_FOCUS
        // V5 N03 migration: v1 (or no version) has no unified key → the default, which keeps the pre-N03 landing.
        unifiedWorkspace = when (version) {
            null, "1" -> UnifiedTerminalWorkspace.DEFAULT
            else -> {
                validate("unifiedWorkspace") { UnifiedTerminalWorkspace.byName(it) != null }
                UnifiedTerminalWorkspace.byName(savedProps.getProperty("unifiedWorkspace")) ?: UnifiedTerminalWorkspace.DEFAULT
            }
        }
        rightPanelWidthDp = savedProps.getProperty("rightPanelWidthDp")?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(248f, 420f) ?: 316f
        rightPanelCollapsed = savedProps.getProperty("rightPanelCollapsed")?.toBooleanStrictOrNull() ?: false
        // V5 N05 (schema 3): flow pane heights, clamped to the token limits.
        flowPaneFractions = savedProps.stringPropertyNames().filter { it.startsWith("flowPane.") }.mapNotNull { key ->
            val v = savedProps.getProperty(key).toFloatOrNull()?.takeIf { it.isFinite() }
            if (v == null) { invalid += key; null } else key.removePrefix("flowPane.") to com.fot.core.charts.orderflow.FlowPaneLayout.clampFraction(v)
        }.toMap()
        catalog.forEach { tpl ->
            tpl.overlays.forEach { style ->
                val prefix = "overlay.${style.layerId}."
                validate(prefix + "enabled") { it.toBooleanStrictOrNull() != null }
                val enabled = savedProps.getProperty(prefix + "enabled")?.toBooleanStrictOrNull()
                if (enabled != null) {
                    validate(prefix + "opacity") { it.toFloatOrNull()?.isFinite() == true }
                    validate(prefix + "colorHex") { HEX.matches(it) }
                    validate(prefix + "thicknessDp") { it.toFloatOrNull()?.isFinite() == true }
                    val saved = SavedStyle(
                        enabled = enabled,
                        opacity = savedProps.getProperty(prefix + "opacity")?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: style.opacity,
                        colorHex = validHexOr(savedProps.getProperty(prefix + "colorHex"), style.colorHex),
                        thicknessDp = savedProps.getProperty(prefix + "thicknessDp")?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0.2f, 6f) ?: style.thicknessDp,
                        presetId = savedProps.getProperty(prefix + "presetId") ?: "custom",
                        settings = emptyMap(),
                    )
                    savedOverrides[style.layerId] = saved
                }
            }
        }
        overlays = loadedTemplate.overlays.map { preset ->
            val saved = savedOverrides[preset.layerId]
            if (saved != null) preset.copy(enabled = saved.enabled, opacity = saved.opacity, colorHex = saved.colorHex, thicknessDp = saved.thicknessDp, presetId = saved.presetId) else preset
        }
        val names = savedProps.getProperty("presetNames")?.split('\u001F')?.filter { it.isNotBlank() } ?: emptyList()
        for (name in names) {
            val ids = savedProps.getProperty("preset.$name.ids")?.split('\u001F')?.filter { it.isNotBlank() } ?: emptyList()
            val map = LinkedHashMap<String, SavedStyle>()
            for (id in ids) {
                val p = "preset.$name.$id."
                val enabled = savedProps.getProperty(p + "enabled")?.toBooleanStrictOrNull() ?: continue
                map[id] = SavedStyle(
                    enabled = enabled,
                    opacity = savedProps.getProperty(p + "opacity")?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f,
                    colorHex = validHexOr(savedProps.getProperty(p + "colorHex"), "#D4AF37"),
                    thicknessDp = savedProps.getProperty(p + "thicknessDp")?.toFloatOrNull()?.coerceIn(0.2f, 6f) ?: 1.5f,
                    presetId = savedProps.getProperty(p + "presetId") ?: "custom",
                    settings = emptyMap(),
                )
            }
            if (map.isNotEmpty()) presets[name] = map
        }
        val ticketCount = savedProps.getProperty("paperTicketCount")?.toIntOrNull()?.coerceIn(0, 30) ?: 0
        paperTickets = (0 until ticketCount).mapNotNull { i ->
            val p = "ticket.$i."
            val id = savedProps.getProperty(p + "id") ?: return@mapNotNull null
            InstitutionalPaperTicket(
                id = id, symbol = savedProps.getProperty(p + "symbol") ?: "-", side = savedProps.getProperty(p + "side") ?: "-",
                entryPrice = savedProps.getProperty(p + "entry") ?: "-", stopPrice = savedProps.getProperty(p + "stop") ?: "-",
                targetPrice = savedProps.getProperty(p + "target") ?: "-", quantity = savedProps.getProperty(p + "qty") ?: "-",
                decisionId = savedProps.getProperty(p + "decisionId") ?: "-", openedAtMs = savedProps.getProperty(p + "openedAtMs")?.toLongOrNull() ?: 0L,
            )
        }
        invalidateCache()
        loadNotice = when {
            readFailed -> "Terminal preferences could not be read. Defaults are in use; your next change saves a new file."
            invalid.isNotEmpty() -> "${invalid.size} saved terminal setting(s) were invalid and reset to defaults: " +
                invalid.take(3).joinToString(", ") + (if (invalid.size > 3) ", …" else "") + "."
            version != null && version.toIntOrNull()?.let { it in 1..SCHEMA_VERSION } != true ->
                "Terminal preferences have an unknown version ($version). Known settings were read; others use defaults."
            else -> null
        }
    }

    private fun validHexOr(value: String?, fallback: String): String =
        value?.takeIf { HEX.matches(it) } ?: fallback

    private fun save() {
        if (!persist) return
        // V5 N05: one section of the shared layout store (atomic, backed up); no store means no persistence.
        layoutStore?.putSection(LAYOUT_OWNER, toProperties().toStringMap())
    }

    private fun toProperties(): Properties {
        val p = Properties()
        p.setProperty("schemaVersion", SCHEMA_VERSION.toString())
        p.setProperty("workspace", workspace.name)
        p.setProperty("unifiedWorkspace", unifiedWorkspace.name)
        p.setProperty("templateId", templateId)
        p.setProperty("rightPanelWidthDp", rightPanelWidthDp.toString())
        p.setProperty("rightPanelCollapsed", rightPanelCollapsed.toString())
        overlays.forEach { s ->
            val prefix = "overlay.${s.layerId}."
            if (s.layerId in savedOverrides) {
                p.setProperty(prefix + "enabled", s.enabled.toString())
                p.setProperty(prefix + "opacity", s.opacity.toString())
                p.setProperty(prefix + "colorHex", s.colorHex)
                p.setProperty(prefix + "thicknessDp", s.thicknessDp.toString())
                p.setProperty(prefix + "presetId", s.presetId)
            }
        }
        p.setProperty("presetNames", presets.keys.joinToString("\u001F"))
        presets.forEach { (name, map) ->
            p.setProperty("preset.$name.ids", map.keys.joinToString("\u001F"))
            map.forEach { (id, s) ->
                val prefix = "preset.$name.$id."
                p.setProperty(prefix + "enabled", s.enabled.toString())
                p.setProperty(prefix + "opacity", s.opacity.toString())
                p.setProperty(prefix + "colorHex", s.colorHex)
                p.setProperty(prefix + "thicknessDp", s.thicknessDp.toString())
                p.setProperty(prefix + "presetId", s.presetId)
            }
        }
        p.setProperty("paperTicketCount", paperTickets.size.toString())
        paperTickets.forEachIndexed { i, t ->
            val prefix = "ticket.$i."
            p.setProperty(prefix + "id", t.id)
            p.setProperty(prefix + "symbol", t.symbol)
            p.setProperty(prefix + "side", t.side)
            p.setProperty(prefix + "entry", t.entryPrice)
            p.setProperty(prefix + "stop", t.stopPrice)
            p.setProperty(prefix + "target", t.targetPrice)
            p.setProperty(prefix + "qty", t.quantity)
            p.setProperty(prefix + "decisionId", t.decisionId)
            p.setProperty(prefix + "openedAtMs", t.openedAtMs.toString())
        }
        flowPaneFractions.forEach { (layerId, f) -> p.setProperty("flowPane.$layerId", f.toString()) }
        return p
    }

    /**
     * V5 N05: named layouts and "Reset layout" for the Trade group. A layout holds the workspace,
     * template, panel and overlay keys; presets and paper tickets are user data and are always kept.
     */
    private fun layoutParticipant() = object : LayoutParticipant {
        override val owner = LAYOUT_OWNER
        override val group = com.fot.core.model.shell.FotNavGroup.CHART.layoutKey
        override fun capture(): Map<String, String> = toProperties().toStringMap().filterKeys { !isDataKey(it) }
        override fun apply(values: Map<String, String>) = replaceLayout(values.filterKeys { !isDataKey(it) })
        override fun reset() = replaceLayout(mapOf("schemaVersion" to SCHEMA_VERSION.toString()))
    }

    private fun replaceLayout(layout: Map<String, String>) {
        val p = Properties()
        toProperties().toStringMap().filterKeys(::isDataKey).forEach { (k, v) -> p.setProperty(k, v) }
        layout.forEach { (k, v) -> p.setProperty(k, v) }
        loadFrom(p, readFailed = false)
        save()
    }

    /** Test/diagnostics hook: expected big-trade mode for the active instrument, never fabricated. */
    fun expectedBigTradeMode(): BigTradeMode =
        if (currentMarketType() == QuantMarketType.FOREX) BigTradeMode.FOREX_PROXY_MODE else BigTradeMode.UNAVAILABLE_MODE

    // Avoid unused-import warnings for configuration types referenced by callers/tests.
    @Suppress("unused")
    private fun defaults(): Pair<ProfileConfig, AdaptiveProfileConfig> = currentTemplate().profileConfig to currentTemplate().adaptiveConfig
}
