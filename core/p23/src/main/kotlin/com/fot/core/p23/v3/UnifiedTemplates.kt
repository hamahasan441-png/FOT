package com.fot.core.p23.v3

import com.fot.core.autonomous.template.AiTemplateDraft
import com.fot.core.autonomous.template.TemplateOsService
import com.fot.core.autonomous.template.TemplateVersionSnapshot
import com.fot.core.charts.template.ChartTemplate
import com.fot.core.charts.template.ChartTemplateRepository
import com.fot.core.charts.template.TemplateOutcome
import com.fot.core.p23.quant.InstitutionalTemplate
import com.fot.core.p23.quant.InstitutionalTemplates
import com.fot.core.p23.quant.QuantMarketType
import java.io.File
import java.util.Properties

/** The 14 unified template families. Each maps to real configurations over existing engines. */
enum class TemplateFamily(val id: String, val label: String) {
    CHART("chart", "Chart Templates"),
    MARKET_STRUCTURE("market_structure", "Market Structure Templates"),
    VOLUME_PROFILE("volume_profile", "Volume Profile Templates"),
    FOOTPRINT("footprint", "Footprint Templates"),
    BIG_TRADE("big_trade", "Big Trade Templates"),
    ORDER_FLOW("order_flow", "Order Flow Templates"),
    LIQUIDITY("liquidity", "Liquidity Templates"),
    STRATEGY("strategy", "Strategy Templates"),
    MULTI_TIMEFRAME("multi_timeframe", "Multi-Timeframe Templates"),
    AI_INTELLIGENCE("ai_intelligence", "AI Intelligence Templates"),
    RESEARCH_BACKTEST("research_backtest", "Research and Backtest Templates"),
    CRYPTO("crypto", "Crypto Templates"),
    FOREX("forex", "Forex Templates"),
    CROSS_MARKET("cross_market", "Cross-Market Templates"),
}

enum class TemplateSource(val label: String) {
    LEGACY_CHART("Legacy ChartTemplate"),
    TEMPLATE_OS("Template OS"),
    INSTITUTIONAL("InstitutionalTemplate"),
    FUTURE("Future adapter"),
}

enum class TemplateLifecycle { ACTIVE, INACTIVE, DRAFT, ARCHIVED }

data class TemplateParameterSpec(
    val key: String,
    val label: String,
    val valueType: String = "DOUBLE",
    val min: Double? = null,
    val max: Double? = null,
    val defaultValue: Double? = null,
    val unit: String = "",
    val description: String = "",
    val options: List<String> = emptyList(),
)

data class TemplateValidationResult(
    val valid: Boolean,
    val errors: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
)

/**
 * Canonical registry entry. It is an adapter view over the native model (legacy [ChartTemplate],
 * Template OS draft or [InstitutionalTemplate]); it never creates a second Template OS.
 */
data class UnifiedTemplate(
    val id: String,
    val name: String,
    val description: String,
    val family: TemplateFamily,
    val source: TemplateSource,
    val nativeId: String,
    val version: String,
    val schemaVersion: Int,
    val marketCompatibility: Set<QuantMarketType>,
    val instrumentCompatibility: String,
    val timeframeCompatibility: List<String>,
    val engineDependencies: List<String>,
    val overlayConfiguration: Map<String, String>,
    val strategyConfiguration: Map<String, String>,
    val dataRequirements: List<String>,
    val riskConstraints: List<String>,
    val parameterSchema: List<TemplateParameterSpec>,
    val provenance: String,
    val userOwned: Boolean,
    val builtIn: Boolean,
    val isAiDraft: Boolean,
    val lifecycle: TemplateLifecycle,
    val baseTemplateId: String? = null,
    val chartTemplate: ChartTemplate? = null,
    val institutionalTemplate: InstitutionalTemplate? = null,
)

data class TemplateVersionComparison(
    val templateId: String,
    val fromVersionId: String,
    val toVersionId: String,
    val differences: List<String>,
    val identical: Boolean,
)

/** Native adapter for the preserved legacy/ChartTemplate repository (5 built-ins + user templates). */
class LegacyChartTemplateAdapter(private val repository: ChartTemplateRepository) {
    fun adaptAll(): List<UnifiedTemplate> = repository.all().map(::adapt)

    fun adapt(t: ChartTemplate): UnifiedTemplate {
        val family = familyFor(t.id)
        val deps = LinkedHashSet<String>().apply {
            add("FotChartCanvas (shared chart renderer)")
            add("FotChartState (shared chart state)")
            when (t.id) {
                "builtin.ict_pro" -> add("SmcDetector (core:strategy)")
                "builtin.quant_flow" -> {
                    add("VolumeProfileEngine (OHLCV approximation when no trade events)")
                    add("OrderFlowAnalytics")
                    add("IndicatorRegistry")
                }
                "builtin.ai_intelligence" -> add("DeterministicIntelligenceEngine (deterministic, not external AI)")
                "builtin.multi_timeframe" -> {
                    add("SmcDetector (core:strategy)")
                    add("HigherTimeframeSeries")
                }
                "builtin.snrz" -> add("SnrzEngine (core:p23, zones and signals on several bar sizes)")
                else -> Unit
            }
        }
        val params = t.indicators.flatMap { ind ->
            ind.params.map { (key, value) ->
                TemplateParameterSpec(
                    key = "${ind.indicatorId}.$key",
                    label = "${ind.label} · $key",
                    valueType = if (value % 1.0 == 0.0) "INTEGER" else "DOUBLE",
                    min = 1.0,
                    max = 500.0,
                    defaultValue = value,
                    description = "Indicator ${ind.indicatorId} parameter $key (bounded)",
                )
            }
        }
        val layers = t.layers.visibility.map { (k, v) -> k to v.toString() }
        return UnifiedTemplate(
            id = t.id,
            name = t.name,
            description = t.description,
            family = family,
            source = TemplateSource.LEGACY_CHART,
            nativeId = t.id,
            version = "v${t.schemaVersion}",
            schemaVersion = t.schemaVersion,
            marketCompatibility = setOf(QuantMarketType.CRYPTO, QuantMarketType.FOREX),
            instrumentCompatibility = "All supported FOT synthetic/historical instruments",
            timeframeCompatibility = listOf("ALL"),
            engineDependencies = deps.toList(),
            overlayConfiguration = linkedMapOf(
                "chartType" to t.chart.chartType.name,
                "layout" to t.chart.layout.name,
                "visibleHistoryBars" to t.chart.visibleHistoryBars.toString(),
                "mode" to t.workspace.mode.name,
            ) + layers,
            strategyConfiguration = linkedMapOf(
                "kind" to "CHART_LAYOUT_ONLY",
                "strategyRulesChanged" to "false",
                "indicators" to t.indicators.joinToString(",") { "${it.indicatorId}:${it.label}" },
            ),
            dataRequirements = listOf(
                "OHLCV candles (synthetic fixture or historical bars)",
                if (t.id == "builtin.quant_flow") "Order-flow/volume overlays are approximate when no genuine trade events exist" else "Chart state only",
            ),
            riskConstraints = listOf(
                "Chart-only template: does not change strategy rules or Risk Engine authority.",
                "Risk Engine final veto remains in force; research/paper only.",
            ),
            parameterSchema = params,
            provenance = "core/charts ChartTemplateRepository id=${t.id} schema v${t.schemaVersion}",
            userOwned = !t.isBuiltIn,
            builtIn = t.isBuiltIn,
            isAiDraft = false,
            lifecycle = if (repository.isDefault(t.id)) TemplateLifecycle.ACTIVE else TemplateLifecycle.INACTIVE,
            chartTemplate = t,
        )
    }

    fun find(id: String): UnifiedTemplate? = repository.find(id)?.let(::adapt)

    companion object {
        fun familyFor(id: String): TemplateFamily = when (id) {
            "builtin.clean_price_action" -> TemplateFamily.CHART
            "builtin.ict_pro" -> TemplateFamily.MARKET_STRUCTURE
            "builtin.quant_flow" -> TemplateFamily.ORDER_FLOW
            "builtin.ai_intelligence" -> TemplateFamily.AI_INTELLIGENCE
            "builtin.multi_timeframe" -> TemplateFamily.MULTI_TIMEFRAME
            "builtin.snrz" -> TemplateFamily.STRATEGY
            else -> TemplateFamily.CHART
        }
    }
}

/**
 * Native adapter for Template OS isolated AI drafts. Built-in/user chart templates are already
 * represented by [LegacyChartTemplateAdapter] over the same repository; Template OS remains the
 * single version/draft/persistence owner.
 */
class TemplateOsAdapter(private val templateOs: TemplateOsService) {
    fun adaptAll(): List<UnifiedTemplate> = templateOs.aiDrafts().map(::adapt)

    fun adapt(draft: AiTemplateDraft): UnifiedTemplate {
        val family = LegacyChartTemplateAdapter.familyFor(draft.baseTemplateId ?: draft.template.id)
        return UnifiedTemplate(
            id = draft.template.id,
            name = draft.name,
            description = draft.description,
            family = family,
            source = TemplateSource.TEMPLATE_OS,
            nativeId = draft.id,
            version = "draft-v${draft.template.schemaVersion}",
            schemaVersion = draft.template.schemaVersion,
            marketCompatibility = setOf(QuantMarketType.CRYPTO, QuantMarketType.FOREX),
            instrumentCompatibility = "All supported FOT synthetic/historical instruments",
            timeframeCompatibility = listOf("ALL"),
            engineDependencies = listOf("FotChartCanvas (shared chart renderer)", "TemplateOsService (draft isolation)"),
            overlayConfiguration = draft.template.layers.visibility.map { (k, v) -> k to v.toString() }.toMap(),
            strategyConfiguration = mapOf(
                "kind" to "AI_DRAFT_TEMPLATE",
                "status" to draft.status,
                "generatedBy" to draft.generatedBy,
                "overwritesUserTemplate" to draft.overwritesUserTemplate.toString(),
            ),
            dataRequirements = listOf("OHLCV candles for evaluation/preview"),
            riskConstraints = listOf("Draft only until explicit user approval; never overwrites existing templates."),
            parameterSchema = draft.template.indicators.flatMap { ind ->
                ind.params.map { (k, v) ->
                    TemplateParameterSpec("${ind.indicatorId}.$k", "${ind.label} · $k", defaultValue = v, min = 1.0, max = 500.0)
                }
            },
            provenance = "Template OS draft ${draft.id}; generatedBy=${draft.generatedBy}",
            userOwned = false,
            builtIn = false,
            isAiDraft = true,
            lifecycle = TemplateLifecycle.DRAFT,
            baseTemplateId = draft.baseTemplateId,
            chartTemplate = draft.template,
        )
    }
}

/** Native adapter for the six P2.3.1 institutional templates (IDs preserved exactly). */
class InstitutionalTemplateAdapter {
    fun adaptAll(): List<UnifiedTemplate> = InstitutionalTemplates.catalog().map(::adapt)

    fun adapt(t: InstitutionalTemplate): UnifiedTemplate {
        val family = when {
            t.id.contains("-balanced-") -> TemplateFamily.CROSS_MARKET
            t.id.contains("-research-") -> TemplateFamily.RESEARCH_BACKTEST
            t.market == QuantMarketType.CRYPTO -> TemplateFamily.CRYPTO
            else -> TemplateFamily.FOREX
        }
        val markets = if (family == TemplateFamily.CROSS_MARKET) setOf(QuantMarketType.CRYPTO, QuantMarketType.FOREX) else setOf(t.market)
        val params = listOf(
            TemplateParameterSpec("valueAreaPct", "Value area %", "DOUBLE", 50.0, 90.0, t.profileConfig.valueAreaPct, "%", "Profile A/B value area coverage"),
            TemplateParameterSpec("bucketTicks", "Bucket ticks", "INTEGER", 1.0, 10.0, t.profileConfig.bucketTicks.toDouble(), "ticks", "Profile price bucket width"),
            TemplateParameterSpec("hvnThreshold", "HVN threshold", "DOUBLE", 1.1, 3.0, t.profileConfig.hvnThreshold, "x avg volume", "High-volume node threshold"),
            TemplateParameterSpec("lvnThreshold", "LVN threshold", "DOUBLE", 0.1, 0.9, t.profileConfig.lvnThreshold, "x avg volume", "Low-volume node threshold"),
            TemplateParameterSpec("largeTradeThresholdPercentile", "Large-trade threshold parameter", "DOUBLE", 0.0, 100.0, t.largeTradeThresholdPercentile, "native template unit", "Native institutional catalog threshold value preserved unchanged; not auto-applied to runtime BigTradeRequest (runtime request percentile stays explicit)"),
        )
        val layers = t.overlays.joinToString("|") { s ->
            "${s.layerId}:enabled=${s.enabled},opacity=${s.opacity},color=${s.colorHex},thickness=${s.thicknessDp},preset=${s.presetId}"
        }
        return UnifiedTemplate(
            id = t.id,
            name = t.name,
            description = t.description,
            family = family,
            source = TemplateSource.INSTITUTIONAL,
            nativeId = t.id,
            version = "2.3.1",
            schemaVersion = 1,
            marketCompatibility = markets,
            instrumentCompatibility = if (t.market == QuantMarketType.CRYPTO) "Crypto instruments (e.g. BTCUSD)" else "Forex/metals instruments (e.g. EURUSD, XAUUSD)",
            timeframeCompatibility = listOf("1m", "3m", "5m", "15m", "30m", "1H", "4H", "1D"),
            engineDependencies = listOf(
                "DualHvnEngine",
                "FootprintEngine",
                "BigTradeEngine",
                "OrderFlowAnalytics",
                "MarketStructureAdapter",
                "SharedExecutionEngine",
                "RiskEngine",
                "FotChartCanvas (dual-profile overlay)",
            ),
            overlayConfiguration = mapOf("overlays" to layers, "profileA" to "ACTIVE_SESSION_DEVELOPING", "profileB" to "ADAPTIVE_COMPOSITE_REFERENCE"),
            strategyConfiguration = linkedMapOf(
                "kind" to "INSTITUTIONAL_DUAL_HVN_BIG_TRADE",
                "profilePreset" to t.profilePreset,
                "sessionDefinition" to "${t.sessionDefinition.id}/${t.sessionDefinition.zoneId}",
                "defaultWorkspace" to t.defaultWorkspace.name,
                "expectedBigTradeMode" to t.expectedBigTradeMode.name,
                "executionMode" to t.executionMode,
                "riskPolicy" to t.riskPolicy,
            ),
            dataRequirements = listOf(
                "OHLCV candles (synthetic/historical)",
                "Genuine trade events for verified footprint and Big Trade (not available in synthetic demo)",
                "Captured synchronized book snapshots for DOM/heatmap (never reconstructed from candles)",
            ),
            riskConstraints = listOf(
                t.riskPolicy,
                "Research/paper only; no live brokerage or real-money order execution.",
                "Risk Engine BLOCKED/UNKNOWN cannot be overridden by any engine.",
            ),
            parameterSchema = params,
            provenance = "core/p23 InstitutionalTemplates.catalog() id=${t.id}; notes=${t.notes.size}",
            userOwned = false,
            builtIn = true,
            isAiDraft = false,
            lifecycle = TemplateLifecycle.INACTIVE,
            institutionalTemplate = t,
        )
    }

    fun find(id: String): UnifiedTemplate? = InstitutionalTemplates.byId(id)?.let(::adapt)
}

/**
 * One canonical registry over native adapters. Persistence of templates, versions, AI drafts and
 * imports/exports stays in the existing ChartTemplateRepository/TemplateOsService. Only V3
 * archive metadata is stored in a separate own file (`p3/template_metadata.properties`).
 */
class UnifiedTemplateRegistry(
    private val repository: ChartTemplateRepository,
    private val templateOs: TemplateOsService,
    private val metadataFile: File? = null,
) {
    private val legacyAdapter = LegacyChartTemplateAdapter(repository)
    private val templateOsAdapter = TemplateOsAdapter(templateOs)
    private val institutionalAdapter = InstitutionalTemplateAdapter()
    private val archived = LinkedHashSet<String>()
    var lastLoadWarning: String? = null
        private set

    init {
        loadMetadata()
    }

    fun all(): List<UnifiedTemplate> {
        val combined = legacyAdapter.adaptAll() + institutionalAdapter.adaptAll() + templateOsAdapter.adaptAll()
        return combined.distinctBy { it.id }.map { t ->
            when {
                archived.contains(t.id) -> t.copy(lifecycle = TemplateLifecycle.ARCHIVED)
                t.isAiDraft -> t
                t.id == repository.defaultTemplateId -> t.copy(lifecycle = TemplateLifecycle.ACTIVE)
                else -> t
            }
        }
    }

    fun find(id: String): UnifiedTemplate? = all().firstOrNull { it.id == id }

    fun byFamily(family: TemplateFamily): List<UnifiedTemplate> = all().filter { it.family == family }

    fun byMarket(market: QuantMarketType): List<UnifiedTemplate> = all().filter { market in it.marketCompatibility }

    fun search(family: TemplateFamily? = null, market: QuantMarketType? = null, includeArchived: Boolean = false): List<UnifiedTemplate> =
        all().filter { t ->
            (includeArchived || t.lifecycle != TemplateLifecycle.ARCHIVED) &&
                (family == null || t.family == family) &&
                (market == null || market in t.marketCompatibility)
        }

    fun families(): List<TemplateFamily> = TemplateFamily.entries.toList()

    fun validate(template: UnifiedTemplate): TemplateValidationResult {
        val errors = ArrayList<String>()
        val warnings = ArrayList<String>()
        if (template.id.isBlank()) errors.add("Template id must not be blank.")
        if (template.name.isBlank()) errors.add("Template name must not be blank.")
        if (template.family !in TemplateFamily.entries) errors.add("Unsupported template family: ${template.family}.")
        if (template.marketCompatibility.isEmpty()) errors.add("Template must declare market compatibility.")
        if (template.engineDependencies.isEmpty()) errors.add("Template must declare engine dependencies.")
        template.chartTemplate?.let { ct ->
            errors.addAll(repository.validate(ct).map { "Native ChartTemplate: $it" })
        }
        template.institutionalTemplate?.let { it ->
            if (it.profileConfig.valueAreaPct <= 0.0 || it.profileConfig.valueAreaPct >= 100.0) errors.add("Institutional valueAreaPct must be in (0,100).")
            if (!it.executionMode.contains("PAPER") && !it.executionMode.contains("RESEARCH")) {
                errors.add("Institutional template execution mode '${it.executionMode}' is not research/paper only.")
            }
        }
        template.parameterSchema.forEach { p ->
            if (p.key.isBlank()) errors.add("Parameter key must not be blank.")
            val v = p.defaultValue
            if (v != null) {
                if (p.min != null && v < p.min) errors.add("Parameter '${p.key}' default $v is below min ${p.min}.")
                if (p.max != null && v > p.max) errors.add("Parameter '${p.key}' default $v is above max ${p.max}.")
            }
            if (p.min != null && p.max != null && p.min > p.max) errors.add("Parameter '${p.key}' has min > max.")
        }
        if (template.isAiDraft && template.lifecycle == TemplateLifecycle.ACTIVE) {
            errors.add("AI draft template cannot be ACTIVE without explicit approval as a new user template.")
        }
        if (template.builtIn && template.userOwned) warnings.add("Built-in template should not be user-owned.")
        return TemplateValidationResult(errors.isEmpty(), errors, warnings)
    }

    fun validateId(id: String): TemplateValidationResult =
        find(id)?.let(::validate) ?: TemplateValidationResult(false, listOf("Template '$id' does not exist in the unified registry."))

    // ------------------------------------------------------------------ lifecycle delegates (native Template OS)

    fun create(name: String, description: String = "", baseId: String? = null, nowMs: Long = 0L): TemplateOutcome<ChartTemplate> {
        if (baseId != null) {
            val base = find(baseId) ?: return TemplateOutcome.Error("NOT_FOUND", "Base template '$baseId' does not exist")
            if (base.institutionalTemplate != null) {
                return TemplateOutcome.Error("UNSUPPORTED_NATIVE_DUPLICATE", "Institutional templates are read-only catalog presets; duplicate a ChartTemplate instead.")
            }
        }
        return templateOs.create(name, description, baseId, nowMs)
    }

    fun edit(id: String, changeNote: String, nowMs: Long = 0L, transform: (ChartTemplate) -> ChartTemplate): TemplateOutcome<ChartTemplate> {
        val native = repository.find(id) ?: return TemplateOutcome.Error("NOT_FOUND", "Template '$id' is not an editable ChartTemplate")
        if (native.isBuiltIn) return TemplateOutcome.Error("BUILTIN_READ_ONLY", "Built-in template '$id' is preserved; duplicate it before editing")
        return templateOs.edit(id, changeNote, allowBuiltInEdit = false, nowMs = nowMs, transform = transform)
    }

    fun duplicate(id: String, newName: String, nowMs: Long = 0L): TemplateOutcome<ChartTemplate> {
        if (institutionalAdapter.find(id) != null) {
            return TemplateOutcome.Error("UNSUPPORTED_NATIVE_DUPLICATE", "Institutional catalog templates are immutable; create a ChartTemplate duplicate if a chart layout copy is needed.")
        }
        return templateOs.duplicate(id, newName, nowMs)
    }

    fun delete(id: String, confirmed: Boolean, nowMs: Long = 0L): TemplateOutcome<Unit> =
        templateOs.delete(id, confirmed, nowMs)

    fun importTemplate(jsonText: String, nowMs: Long = 0L): TemplateOutcome<ChartTemplate> = templateOs.importTemplate(jsonText, nowMs)

    fun exportTemplate(id: String): TemplateOutcome<String> = templateOs.exportTemplate(id)

    fun versions(templateId: String): List<TemplateVersionSnapshot> = templateOs.versions(templateId)

    fun compareVersions(templateId: String, fromVersionId: String, toVersionId: String): TemplateVersionComparison? {
        val versions = versions(templateId)
        val a = versions.firstOrNull { it.versionId == fromVersionId } ?: return null
        val b = versions.firstOrNull { it.versionId == toVersionId } ?: return null
        val diffs = ArrayList<String>()
        if (a.template.name != b.template.name) diffs.add("name: '${a.template.name}' -> '${b.template.name}'")
        if (a.template.description != b.template.description) diffs.add("description changed")
        if (a.template.indicators != b.template.indicators) {
            diffs.add("indicators: ${a.template.indicators.joinToString { it.label }} -> ${b.template.indicators.joinToString { it.label }}")
        }
        val keys = (a.template.layers.visibility.keys + b.template.layers.visibility.keys).distinct().sorted()
        val layerDiffs = keys.filter { a.template.layers.visibility[it] != b.template.layers.visibility[it] }
        if (layerDiffs.isNotEmpty()) diffs.add("layers: " + layerDiffs.joinToString { "$it=${a.template.layers.visibility[it]}->${b.template.layers.visibility[it]}" })
        if (a.template.workspace != b.template.workspace) diffs.add("workspace layout changed")
        if (a.template.visual != b.template.visual) diffs.add("visual settings changed")
        if (a.template.chart != b.template.chart) diffs.add("chart configuration changed")
        return TemplateVersionComparison(templateId, fromVersionId, toVersionId, diffs, diffs.isEmpty())
    }

    fun rollback(templateId: String, versionId: String, nowMs: Long = 0L): TemplateOutcome<ChartTemplate> =
        templateOs.rollbackToVersion(templateId, versionId, nowMs)

    fun undo(templateId: String, nowMs: Long = 0L): TemplateOutcome<ChartTemplate> = templateOs.undoLastChange(templateId, nowMs)

    fun aiDrafts(): List<AiTemplateDraft> = templateOs.aiDrafts()

    fun approveAiDraft(templateIdOrDraftId: String, confirmed: Boolean, nowMs: Long = 0L): TemplateOutcome<ChartTemplate> {
        val draft = templateOs.aiDrafts().firstOrNull { it.id == templateIdOrDraftId || it.template.id == templateIdOrDraftId }
            ?: return TemplateOutcome.Error("NOT_FOUND", "AI draft '$templateIdOrDraftId' does not exist")
        return templateOs.applyAiDraft(draft.id, confirmed, nowMs)
    }

    fun discardAiDraft(draftId: String): Boolean {
        val draft = templateOs.aiDrafts().firstOrNull { it.id == draftId || it.template.id == draftId }
        return draft != null && templateOs.discardAiDraft(draft.id)
    }

    // ------------------------------------------------------------------ V3 archive metadata (own file)

    fun archive(id: String): Boolean {
        if (find(id) == null) return false
        archived.add(id)
        persistMetadata()
        return true
    }

    fun restore(id: String): Boolean {
        val removed = archived.remove(id)
        if (removed) persistMetadata()
        return removed
    }

    fun isArchived(id: String): Boolean = id in archived
    fun archivedIds(): List<String> = archived.sorted()

    private fun loadMetadata() {
        val file = metadataFile ?: return
        if (!file.isFile) return
        runCatching {
            val p = Properties()
            file.inputStream().use { p.load(it) }
            val ids = p.getProperty("archivedIds", "").split(',').map { it.trim() }.filter { it.isNotBlank() }
            archived.addAll(ids)
        }.onFailure { lastLoadWarning = "V3 template metadata load warning: ${it.message}; using empty archive list; original file preserved." }
    }

    private fun persistMetadata() {
        val file = metadataFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val p = Properties()
            p.setProperty("schemaVersion", "1")
            p.setProperty("archivedIds", archived.sorted().joinToString(","))
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.outputStream().use { p.store(it, "FOT V3 template archive metadata (own file; native templates untouched)") }
            if (!tmp.renameTo(file)) {
                file.outputStream().use { p.store(it, "FOT V3 template archive metadata") }
                tmp.delete()
            }
        }.onFailure { lastLoadWarning = "V3 template metadata save warning: ${it.message}" }
    }
}
