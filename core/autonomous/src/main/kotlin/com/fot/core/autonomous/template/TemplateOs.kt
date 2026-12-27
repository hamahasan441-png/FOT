package com.fot.core.autonomous.template

import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.MetricsSnapshot
import com.fot.core.autonomous.execution.RiskAdjustedObjective
import com.fot.core.autonomous.execution.WalkForwardConfig
import com.fot.core.autonomous.execution.WalkForwardOptimizationRequest
import com.fot.core.autonomous.execution.WalkForwardOptimizer
import com.fot.core.autonomous.execution.WalkForwardVariant
import com.fot.core.autonomous.execution.WalkForwardVerdict
import com.fot.core.autonomous.storage.JsonFileStore
import com.fot.core.charts.engine.ChartMode
import com.fot.core.charts.engine.ChartPaneLayout
import com.fot.core.charts.engine.ChartType
import com.fot.core.charts.engine.IndicatorDisplayConfig
import com.fot.core.charts.template.ChartLayers
import com.fot.core.charts.template.ChartTemplate
import com.fot.core.charts.template.ChartTemplateDefaults
import com.fot.core.charts.template.ChartTemplateRepository
import com.fot.core.charts.template.LayerSettings
import com.fot.core.charts.template.TemplateOutcome
import com.fot.core.charts.template.WorkspaceLayoutSettings
import com.fot.core.common.noted
import com.fot.core.indicators.IndicatorInput
import com.fot.core.strategy.model.StrategyDefinition
import kotlinx.serialization.Serializable
import java.io.File
import java.security.MessageDigest
import java.util.Locale

@Serializable
data class AiTemplateDraft(
    val id: String,
    val name: String,
    val description: String,
    val baseTemplateId: String?,
    val template: ChartTemplate,
    val rationale: String,
    val status: String = "ISOLATED_DRAFT",
    val createdAtEpochMs: Long,
    val evaluationSummary: String = "",
    val evaluationScore: Double? = null,
    val appliedTemplateId: String? = null,
    val generatedBy: String = "Template Intelligence AI (deterministic rules; external AI provider NOT CONFIGURED)",
    val overwritesUserTemplate: Boolean = false,
    val note: String = "AI draft is isolated from personal templates and active configuration until the user explicitly applies it.",
)

@Serializable
data class TemplateVersionSnapshot(
    val versionId: String,
    val templateId: String,
    val versionNumber: Int,
    val template: ChartTemplate,
    val createdAtEpochMs: Long,
    val changeNote: String,
    val source: String,
)

@Serializable
data class TemplateOsFile(
    val schemaVersion: Int = 1,
    val aiDrafts: List<AiTemplateDraft> = emptyList(),
    val history: List<TemplateVersionSnapshot> = emptyList(),
)

@Serializable
data class TemplateLibrarySnapshot(
    val builtInCount: Int,
    val userCount: Int,
    val defaultTemplateId: String,
    val templates: List<ChartTemplate>,
    val aiDrafts: List<AiTemplateDraft>,
    val note: String = "Template Library includes built-in and user templates. AI drafts are isolated and never modify personal templates or settings.",
)

/**
 * Template OS service. It preserves the existing P2.1 [ChartTemplateRepository] CRUD/validation/
 * export/import/migration behaviour and adds version history, undo, rollback, isolated AI drafts
 * and explicit user-permission application of drafts. AI drafts are stored in a separate file and
 * never enter the user template repository automatically.
 */
class TemplateOsService(
    val repository: ChartTemplateRepository = ChartTemplateRepository(),
    file: File? = null,
    private val clock: () -> Long = { 0L },
) {
    private val store: JsonFileStore<TemplateOsFile>? = file?.let {
        JsonFileStore(
            file = it,
            serializer = TemplateOsFile.serializer(),
            schemaSupported = { f -> f.schemaVersion == 1 },
            schemaWarning = { f -> "Unsupported Template OS schema ${f.schemaVersion}" },
        )
    }
    var lastLoadWarning: String? = null
        private set
    private var aiDrafts = ArrayList<AiTemplateDraft>()
    private var history = ArrayList<TemplateVersionSnapshot>()

    init {
        val decoded = store?.load { TemplateOsFile() } ?: TemplateOsFile()
        lastLoadWarning = store?.lastLoadWarning
        aiDrafts = decoded.aiDrafts.mapTo(ArrayList()) { it.copy(template = it.template.copy(layers = it.template.layers.complete())) }
        history = decoded.history.mapTo(ArrayList()) { it.copy(template = it.template.copy(layers = it.template.layers.complete())) }
        recoverUserTemplatesFromHistory()
        // Baseline history for existing user templates (idempotent).
        repository.userTemplates().forEach { t ->
            if (history.none { it.templateId == t.id }) {
                appendSnapshot(t, "Baseline snapshot at Template OS load", "BASELINE", clock())
            }
        }
    }

    /** Restores missing user templates from the newest valid history snapshot without touching built-ins. */
    private fun recoverUserTemplatesFromHistory() {
        val candidates = history.mapIndexed { index, snapshot -> index to snapshot }
            .sortedWith(compareByDescending<Pair<Int, TemplateVersionSnapshot>> { it.second.versionNumber }.thenByDescending { it.first })
        val visited = HashSet<String>()
        for ((_, snapshot) in candidates) {
            val id = snapshot.templateId
            if (!visited.add(id)) continue
            // The newest snapshot is the user's latest intent. A DELETE event must be honored so a
            // deleted template is not resurrected on restart; undoLastChange can still restore it explicitly.
            if (snapshot.source == "DELETE") continue
            if (id.startsWith("builtin.") || id.startsWith("ai.draft.")) continue
            if (repository.find(id) != null) continue
            val restored = snapshot.template.copy(
                id = id,
                isBuiltIn = false,
                schemaVersion = ChartTemplateDefaults.CURRENT_SCHEMA_VERSION,
            )
            if (repository.validate(restored).isNotEmpty()) continue
            when (val saved = repository.save(restored, allowBuiltInEdit = false)) {
                is TemplateOutcome.Ok -> {
                    lastLoadWarning = listOfNotNull(
                        lastLoadWarning,
                        "Recovered user template '$id' from Template OS history version ${snapshot.versionNumber}.",
                    ).joinToString(" ")
                }
                is TemplateOutcome.Error -> {
                    lastLoadWarning = listOfNotNull(
                        lastLoadWarning,
                        "Could not recover user template '$id' from history: ${saved.message}",
                    ).joinToString(" ")
                }
            }
        }
    }

    fun library(): TemplateLibrarySnapshot = TemplateLibrarySnapshot(
        builtInCount = repository.builtIns().size,
        userCount = repository.userTemplates().size,
        defaultTemplateId = repository.defaultTemplateId,
        templates = repository.all(),
        aiDrafts = aiDrafts.toList(),
    )

    fun allTemplates(): List<ChartTemplate> = repository.all()
    fun builtIns(): List<ChartTemplate> = repository.builtIns()
    fun userTemplates(): List<ChartTemplate> = repository.userTemplates()
    fun find(id: String): ChartTemplate? = repository.find(id)
    fun defaultTemplate(): ChartTemplate = repository.defaultTemplate()
    fun validate(template: ChartTemplate): List<String> = repository.validate(template)

    fun create(name: String, description: String = "", basedOnId: String? = null, nowMs: Long = 0L): TemplateOutcome<ChartTemplate> {
        val basedOn = basedOnId?.let { repository.find(it) ?: return TemplateOutcome.Error("NOT_FOUND", "Template '$basedOnId' does not exist") }
        val result = repository.createFrom(name = name, description = description, basedOn = basedOn)
        if (result is TemplateOutcome.Ok && !appendSnapshot(result.value, "Created from ${basedOnId ?: repository.defaultTemplateId}", "CREATE", now(nowMs))) {
            repository.delete(result.value.id, confirmed = true)
            return TemplateOutcome.Error("PERSIST_FAILED", lastLoadWarning ?: "Template history could not be persisted")
        }
        return result
    }

    fun edit(id: String, changeNote: String, allowBuiltInEdit: Boolean = false, nowMs: Long = 0L, transform: (ChartTemplate) -> ChartTemplate): TemplateOutcome<ChartTemplate> {
        val current = repository.find(id) ?: return TemplateOutcome.Error("NOT_FOUND", "Template '$id' does not exist")
        if (current.isBuiltIn && !allowBuiltInEdit) {
            return TemplateOutcome.Error("BUILTIN_READ_ONLY", "Built-in template '$id' is preserved; duplicate it to create a user template before editing")
        }
        val result = repository.update(id, transform)
        if (result is TemplateOutcome.Ok && !appendSnapshot(result.value, changeNote.ifBlank { "Edited template" }, "EDIT", now(nowMs))) {
            repository.save(current, allowBuiltInEdit = current.isBuiltIn, preserveTimestamps = true)
            return TemplateOutcome.Error("PERSIST_FAILED", lastLoadWarning ?: "Template history could not be persisted")
        }
        return result
    }

    fun duplicate(id: String, newName: String, nowMs: Long = 0L): TemplateOutcome<ChartTemplate> {
        val result = repository.duplicate(id, newName)
        if (result is TemplateOutcome.Ok && !appendSnapshot(result.value, "Duplicated from $id", "DUPLICATE", now(nowMs))) {
            repository.delete(result.value.id, confirmed = true)
            return TemplateOutcome.Error("PERSIST_FAILED", lastLoadWarning ?: "Template history could not be persisted")
        }
        return result
    }

    fun delete(id: String, confirmed: Boolean, nowMs: Long = 0L): TemplateOutcome<Unit> {
        val current = repository.find(id)
        val previousDefault = repository.defaultTemplateId
        val result = repository.delete(id, confirmed)
        if (result is TemplateOutcome.Ok && !appendSnapshotEvent(id, "Template deleted by user (history retained; undo can restore it)", "DELETE", now(nowMs))) {
            if (current != null) repository.save(current, allowBuiltInEdit = false, preserveTimestamps = true)
            repository.setDefault(previousDefault)
            return TemplateOutcome.Error("PERSIST_FAILED", lastLoadWarning ?: "Template history could not be persisted")
        }
        return result
    }

    fun setDefault(id: String, nowMs: Long = 0L): TemplateOutcome<Unit> = repository.setDefault(id)

    /** Restores built-in factory defaults only; all user templates are preserved. */
    fun restoreDefaults(nowMs: Long = 0L): Int {
        val previousBuiltIns = repository.builtIns()
        val previousDefault = repository.defaultTemplateId
        val count = repository.restoreDefaults()
        if (count == 0) return 0
        val historySizeBefore = history.size
        var allOk = true
        repository.builtIns().forEach {
            if (!appendSnapshotEvent(it.id, "Built-in restored to factory defaults", "RESTORE_DEFAULT", now(nowMs))) allOk = false
        }
        if (!allOk) {
            while (history.size > historySizeBefore) history.removeAt(history.lastIndex)
            previousBuiltIns.forEach { repository.save(it, allowBuiltInEdit = true, preserveTimestamps = true) }
            repository.setDefault(previousDefault)
            return 0
        }
        return count
    }

    fun exportTemplate(id: String): TemplateOutcome<String> = repository.exportTemplate(id)

    fun importTemplate(jsonText: String, nowMs: Long = 0L): TemplateOutcome<ChartTemplate> {
        val result = repository.importTemplate(jsonText)
        if (result is TemplateOutcome.Ok && !result.value.isBuiltIn && !appendSnapshot(result.value, "Imported from JSON (schema migrated if needed)", "IMPORT", now(nowMs))) {
            repository.delete(result.value.id, confirmed = true)
            return TemplateOutcome.Error("PERSIST_FAILED", lastLoadWarning ?: "Template history could not be persisted")
        }
        return result
    }

    fun versions(templateId: String): List<TemplateVersionSnapshot> =
        history.filter { it.templateId == templateId }.sortedByDescending { it.versionNumber }

    fun historyFor(templateId: String): List<TemplateVersionSnapshot> = versions(templateId)

    /** Undoes the most recent change to a user template by restoring the previous stored snapshot. Built-ins are never modified. */
    fun undoLastChange(templateId: String, nowMs: Long = 0L): TemplateOutcome<ChartTemplate> {
        val current = repository.find(templateId)
        if (current?.isBuiltIn == true) return TemplateOutcome.Error("BUILTIN_READ_ONLY", "Built-in template '$templateId' cannot be undone; use restoreDefaults")
        val prior = versions(templateId).firstOrNull { it.template != current } ?: return TemplateOutcome.Error("NO_PRIOR_VERSION", "No earlier version is stored for '$templateId'")
        return restoreSnapshot(prior, "UNDO", "Undo to version ${prior.versionNumber}: ${prior.changeNote}", nowMs)
    }

    /** Safe rollback to a specific stored version. Only a user template can be rolled back; personal data of other templates is untouched. */
    fun rollbackToVersion(templateId: String, versionId: String, nowMs: Long = 0L): TemplateOutcome<ChartTemplate> {
        val current = repository.find(templateId)
        if (current?.isBuiltIn == true) return TemplateOutcome.Error("BUILTIN_READ_ONLY", "Built-in template '$templateId' cannot be rolled back; use restoreDefaults")
        val snapshot = versions(templateId).firstOrNull { it.versionId == versionId }
            ?: return TemplateOutcome.Error("VERSION_NOT_FOUND", "Version '$versionId' is not in the history of '$templateId'")
        return restoreSnapshot(snapshot, "ROLLBACK", "Rollback to version ${snapshot.versionNumber}: ${snapshot.changeNote}", nowMs)
    }

    private fun restoreSnapshot(snapshot: TemplateVersionSnapshot, source: String, note: String, nowMs: Long): TemplateOutcome<ChartTemplate> {
        val current = repository.find(snapshot.templateId)
        val restored = snapshot.template.copy(
            id = snapshot.templateId,
            isBuiltIn = false,
            schemaVersion = ChartTemplateDefaults.CURRENT_SCHEMA_VERSION,
        )
        val errors = repository.validate(restored)
        if (errors.isNotEmpty()) return TemplateOutcome.Error("INVALID_TEMPLATE", "Stored version failed validation: ${errors.joinToString("; ")}")
        val saved = repository.save(restored, allowBuiltInEdit = false)
        if (saved is TemplateOutcome.Ok && !appendSnapshot(saved.value, note, source, now(nowMs))) {
            if (current == null) repository.delete(saved.value.id, confirmed = true)
            else repository.save(current, allowBuiltInEdit = false, preserveTimestamps = true)
            return TemplateOutcome.Error("PERSIST_FAILED", lastLoadWarning ?: "Template history could not be persisted")
        }
        return saved
    }

    // --- AI draft isolation ---
    fun aiDrafts(): List<AiTemplateDraft> = aiDrafts.toList()
    fun findAiDraft(id: String): AiTemplateDraft? = aiDrafts.firstOrNull { it.id == id }

    /** Stores an AI-generated draft only in the isolated draft list. It never writes to the template repository. */
    fun storeAiDraft(draft: AiTemplateDraft): TemplateOutcome<AiTemplateDraft> {
        if (!draft.template.id.startsWith("ai.draft.")) return TemplateOutcome.Error("INVALID_DRAFT_ID", "AI draft template id must start with 'ai.draft.'")
        if (draft.template.isBuiltIn) return TemplateOutcome.Error("INVALID_DRAFT", "AI draft must not be marked built-in")
        val errors = repository.validate(draft.template)
        if (errors.isNotEmpty()) return TemplateOutcome.Error("INVALID_TEMPLATE", errors.joinToString("; "))
        if (repository.find(draft.template.id) != null || aiDrafts.any { it.id == draft.id && it != draft }) {
            return TemplateOutcome.Error("DRAFT_EXISTS", "AI draft '${draft.id}' already exists; drafts are immutable, generate a new draft id")
        }
        if (aiDrafts.none { it.id == draft.id }) aiDrafts.add(draft)
        if (!persist()) {
            aiDrafts.removeAll { it.id == draft.id }
            return TemplateOutcome.Error("PERSIST_FAILED", lastLoadWarning ?: "AI draft could not be saved")
        }
        return TemplateOutcome.Ok(draft)
    }

    /**
     * Applies an AI draft as a NEW user template. Requires explicit user confirmation. It never
     * overwrites an existing personal template, active configuration, drawings or settings.
     */
    fun applyAiDraft(draftId: String, confirmed: Boolean, nowMs: Long = 0L): TemplateOutcome<ChartTemplate> {
        if (!confirmed) return TemplateOutcome.Error("CONFIRMATION_REQUIRED", "Applying AI draft '$draftId' requires explicit user confirmation; no personal template was changed")
        val draft = aiDrafts.firstOrNull { it.id == draftId } ?: return TemplateOutcome.Error("NOT_FOUND", "AI draft '$draftId' does not exist")
        if (draft.status == "APPLIED") return TemplateOutcome.Error("ALREADY_APPLIED", "AI draft '$draftId' was already applied as ${draft.appliedTemplateId}")
        val base = draft.template.copy(id = draft.template.id, isBuiltIn = false)
        val created = repository.createFrom(
            name = draft.name.removePrefix("AI Draft: ").take(60),
            description = draft.description.take(400),
            basedOn = base,
        )
        if (created is TemplateOutcome.Error) return created
        val result = created as TemplateOutcome.Ok
        val draftIndex = aiDrafts.indexOfFirst { it.id == draftId }
        val updated = draft.copy(status = "APPLIED", appliedTemplateId = result.value.id)
        val historySizeBefore = history.size
        aiDrafts[draftIndex] = updated
        val snapshotOk = appendSnapshot(result.value, "Applied from AI draft ${draft.id} with explicit user confirmation", "AI_DRAFT_APPLY", now(nowMs))
        if (!snapshotOk || !persist()) {
            while (history.size > historySizeBefore) history.removeAt(history.lastIndex)
            aiDrafts[draftIndex] = draft
            repository.delete(result.value.id, confirmed = true)
            return TemplateOutcome.Error("PERSIST_FAILED", lastLoadWarning ?: "Applied AI draft could not be persisted")
        }
        return result
    }

    fun discardAiDraft(draftId: String): Boolean {
        val index = aiDrafts.indexOfFirst { it.id == draftId }
        if (index < 0) return false
        val removed = aiDrafts.removeAt(index)
        if (!persist()) {
            aiDrafts.add(index, removed)
            return false
        }
        return true
    }

    private fun appendSnapshot(template: ChartTemplate, note: String, source: String, atMs: Long): Boolean {
        if (template.isBuiltIn) return true
        val existingCount = history.count { it.templateId == template.id }
        val versionNumber = existingCount + 1
        val snapshot = TemplateVersionSnapshot(
            versionId = "${template.id}#v$versionNumber",
            templateId = template.id,
            versionNumber = versionNumber,
            template = template,
            createdAtEpochMs = atMs,
            changeNote = note,
            source = source,
        )
        history.add(snapshot)
        if (!persist()) {
            history.remove(snapshot)
            return false
        }
        return true
    }

    private fun appendSnapshotEvent(templateId: String, note: String, source: String, atMs: Long): Boolean {
        val existingCount = history.count { it.templateId == templateId }
        val template = repository.find(templateId) ?: history.lastOrNull { it.templateId == templateId }?.template ?: return true
        val snapshot = TemplateVersionSnapshot(
            versionId = "$templateId#ev${existingCount + 1}",
            templateId = templateId,
            versionNumber = existingCount + 1,
            template = template,
            createdAtEpochMs = atMs,
            changeNote = note,
            source = source,
        )
        history.add(snapshot)
        if (!persist()) {
            history.remove(snapshot)
            return false
        }
        return true
    }

    private fun persist(): Boolean {
        val s = store ?: return true
        val ok = s.save(TemplateOsFile(aiDrafts = aiDrafts.toList(), history = history.toList()))
        if (!ok) lastLoadWarning = s.persistWarning ?: "Template OS persistence failed."
        return ok
    }

    private fun now(nowMs: Long): Long = if (nowMs > 0L) nowMs else clock()
}

@Serializable
data class TemplateBacktestSummary(
    val runId: String,
    val status: String,
    val tradeCount: Int,
    val netPnl: Double,
    val netReturnPct: Double,
    val expectancyR: Double?,
    val profitFactor: Double?,
    val maxDrawdownPct: Double,
    val sharpeRatio: Double?,
    val riskAdjustedScore: Double?,
)

@Serializable
data class IndicatorUsefulness(
    val indicatorId: String,
    val label: String,
    val pane: String,
    val visible: Boolean,
    val known: Boolean,
    val outputSeriesCount: Int,
    val coveragePct: Double,
    val warmUpBars: Int?,
    val relativeCostUnits: Double,
    val useful: Boolean,
    val note: String,
)

@Serializable
data class TemplateEvaluation(
    val templateId: String,
    val name: String,
    val isBuiltIn: Boolean,
    val symbol: String,
    val timeframeLabel: String,
    val templateTimeframeLabel: String,
    val timeframeMatchesEvaluationSeries: Boolean,
    val backtest: TemplateBacktestSummary?,
    val walkForwardVerdict: String,
    val walkForwardTestWindows: Int,
    val walkForwardOosTrades: Int,
    val walkForwardOosExpectancyR: Double?,
    val walkForwardOosMaxDrawdownPct: Double?,
    val walkForwardOverfitWarning: Boolean?,
    val regimeCompatibility: Map<String, String>,
    val indicatorUsefulness: List<IndicatorUsefulness>,
    val readabilityScore: Double,
    val readabilityNotes: List<String>,
    val resourceUnits: Double,
    val resourceNote: String,
    val rankScore: Double,
    val recommendation: String,
    val recommendationReasons: List<String>,
    val generatedAtEpochMs: Long,
    val limitations: List<String> = EVALUATION_LIMITATIONS,
) {
    companion object {
        val EVALUATION_LIMITATIONS = listOf(
            "Chart templates configure visuals and workspace layout only; they do not change strategy execution rules. Backtest and walk-forward metrics therefore describe the supplied strategy on the supplied series, not a causal effect of template visuals.",
            "Readability score and resource units are deterministic heuristic proxies, not measured device FPS, memory or battery benchmarks.",
            "Synthetic/historical OHLC data only; no live market data or external AI provider is configured.",
            "Indicator usefulness measures non-null output coverage on the evaluated series; it does not prove predictive value.",
        )
    }
}

@Serializable
data class TemplateComparisonRow(
    val templateId: String,
    val name: String,
    val isBuiltIn: Boolean,
    val rankScore: Double,
    val recommendation: String,
    val readabilityScore: Double,
    val resourceUnits: Double,
    val walkForwardVerdict: String,
    val walkForwardOosExpectancyR: Double?,
    val netReturnPct: Double?,
    val maxDrawdownPct: Double?,
    val tradeCount: Int,
    val visibleIndicators: Int,
    val reasons: List<String>,
)

@Serializable
data class TemplateRecommendationReport(
    val symbol: String,
    val timeframeLabel: String,
    val rows: List<TemplateComparisonRow>,
    val recommendedTemplateIds: List<String>,
    val note: String = "Recommendations rank templates with a bounded evidence score from the supplied series. They never modify user templates or active configuration.",
)

@Serializable
data class AdaptiveLayoutPlan(
    val widthClass: String,
    val mode: String,
    val leftPanel: String,
    val rightPanel: String,
    val bottomPanel: String,
    val leftWidthDp: Int,
    val rightWidthDp: Int,
    val leftCollapsed: Boolean,
    val rightCollapsed: Boolean,
    val bottomCollapsed: Boolean,
    val visibleHistoryBars: Int,
    val preserveChartState: Boolean = true,
    val notes: List<String>,
)

object AdaptiveLayoutEngine {
    /** Pure layout recommendation for a screen width. It never mutates the template or chart state. */
    fun plan(template: ChartTemplate, availableWidthDp: Int, availableHeightDp: Int): AdaptiveLayoutPlan {
        val w = template.workspace
        val widthClass = when {
            availableWidthDp < 600 -> "COMPACT"
            availableWidthDp < 840 -> "MEDIUM"
            else -> "EXPANDED"
        }
        val notes = ArrayList<String>()
        val mode = when {
            widthClass == "COMPACT" && w.mode != ChartMode.FOCUS -> { notes.add("Compact width: chart-first layout keeps the template mode but collapses side panels."); w.mode }
            else -> w.mode
        }
        val left = when (widthClass) {
            "COMPACT" -> 180
            "MEDIUM" -> w.leftWidthDp.coerceIn(180, 280)
            else -> w.leftWidthDp.coerceIn(180, 480)
        }
        val right = when (widthClass) {
            "COMPACT" -> 240
            "MEDIUM" -> w.rightWidthDp.coerceIn(240, 360)
            else -> w.rightWidthDp.coerceIn(240, 560)
        }
        val leftCollapsed = if (widthClass == "COMPACT") true else w.leftCollapsed
        val rightCollapsed = if (widthClass == "COMPACT") true else if (widthClass == "MEDIUM" && !w.leftCollapsed) true else w.rightCollapsed
        val bottomCollapsed = if (widthClass == "COMPACT") true else w.bottomCollapsed
        val bars = when (widthClass) {
            "COMPACT" -> template.chart.visibleHistoryBars.coerceIn(20, 90)
            "MEDIUM" -> template.chart.visibleHistoryBars.coerceIn(20, 140)
            else -> template.chart.visibleHistoryBars.coerceIn(20, 600)
        }
        if (availableHeightDp < 500) notes.add("Short viewport: bottom panel is collapsed to protect chart height.")
        if (notes.isEmpty()) notes.add("Layout fits the available viewport; template workspace panels are preserved.")
        return AdaptiveLayoutPlan(
            widthClass = widthClass,
            mode = mode.name,
            leftPanel = w.leftPanel,
            rightPanel = w.rightPanel,
            bottomPanel = w.bottomPanel,
            leftWidthDp = left,
            rightWidthDp = right,
            leftCollapsed = leftCollapsed,
            rightCollapsed = rightCollapsed,
            bottomCollapsed = bottomCollapsed || availableHeightDp < 500,
            visibleHistoryBars = bars,
            notes = notes,
        )
    }
}

/**
 * Deterministic Template Intelligence: evaluates templates on the shared Backtest Lab and
 * Walk-Forward engine, indicator output coverage, regime performance, readability heuristic and
 * relative resource model, compares templates, recommends candidates and generates isolated AI drafts.
 */
object TemplateIntelligenceEngine {
    private const val INDICATOR_HINTS = 0.12

    fun defaultWfoConfig(): WalkForwardConfig = WalkForwardConfig(
        inSampleBars = 120,
        testBars = 40,
        trainValidationRatios = listOf(0.7),
        warmUpBars = 50,
        minTrades = 1,
        minEvaluatedWindows = 1,
        maxDrawdownConstraintPct = 30.0,
        monteCarloRuns = 40,
        monteCarloSeed = 20261216L,
    )

    fun evaluateTemplate(
        template: ChartTemplate,
        series: MarketSeries,
        strategy: StrategyDefinition,
        wfoConfig: WalkForwardConfig = defaultWfoConfig(),
        nowMs: Long = 0L,
        runWalkForward: Boolean = true,
    ): TemplateEvaluation {
        val report = BacktestLabEngine.run(
            BacktestLabRequest(
                strategy = strategy,
                series = series,
                warmUpBars = 50,
                generatedAtEpochMs = nowMs,
            ),
        )
        val m = report.metrics
        val btSummary = m?.let {
            TemplateBacktestSummary(
                runId = report.runId,
                status = report.status,
                tradeCount = it.tradeCount,
                netPnl = it.netProfit,
                netReturnPct = it.netReturnPct,
                expectancyR = it.expectancyR,
                profitFactor = it.profitFactor,
                maxDrawdownPct = it.maxDrawdownPct,
                sharpeRatio = it.sharpeRatio,
                riskAdjustedScore = RiskAdjustedObjective.score(it, minTrades = 1),
            )
        }
        var wfVerdict = "NOT_EVALUATED"
        var wfWindows = 0
        var wfTrades = 0
        var wfExp: Double? = null
        var wfDd: Double? = null
        var wfOverfit: Boolean? = null
        if (runWalkForward) {
            val wf = WalkForwardOptimizer.run(
                WalkForwardOptimizationRequest(
                    variants = listOf(WalkForwardVariant(label = "template_strategy", definition = strategy)),
                    series = series,
                    config = wfoConfig.copy(monteCarloRuns = wfoConfig.monteCarloRuns.coerceIn(0, 40)),
                    generatedAtEpochMs = nowMs,
                ),
            )
            wfVerdict = wf.overallVerdict.name
            wfWindows = wf.ratioReports.sumOf { it.evaluatedTestWindows }
            wfTrades = wf.ratioReports.maxOfOrNull { it.totalTestTrades } ?: 0
            val supporting = wf.ratioReports.filter { it.verdict == WalkForwardVerdict.RESEARCH_SUPPORTED }.maxByOrNull { it.aggregateTestScore ?: Double.NEGATIVE_INFINITY }
                ?: wf.ratioReports.maxByOrNull { it.evaluatedTestWindows }
            wfExp = supporting?.aggregateTestMetrics?.expectancyR
            wfDd = supporting?.worstTestDrawdownPct
            wfOverfit = supporting?.diagnostics?.overfitWarning
        }

        val indicatorUsefulness = template.indicators.map { cfg -> assessIndicator(cfg, series) }
        val visibleIndicators = template.indicators.count { it.visible }
        val visibility = template.layers.visibility
        val visibleLayers = visibility.count { it.value }
        val readabilityNotes = ArrayList<String>()
        var readability = 1.0
        if (visibleIndicators > 3) { readability -= 0.06 * (visibleIndicators - 3); readabilityNotes.add("More than 3 visible indicators can crowd the chart.") }
        if (visibleLayers > 8) { readability -= 0.04 * (visibleLayers - 8); readabilityNotes.add("More than 8 visible layers can add visual noise.") }
        if (template.chart.layout.count > 1 && visibleIndicators > 4) { readability -= 0.08; readabilityNotes.add("Multi-pane layout with many indicators reduces per-pane space.") }
        if (template.chart.visibleHistoryBars < 60) { readability -= 0.05; readabilityNotes.add("Fewer than 60 visible bars limits pattern context.") }
        if (template.chart.chartType == ChartType.RENKO) { readabilityNotes.add("Renko bricks compress time and hide wicks.") }
        if (template.chart.chartType == ChartType.LINE) { readability -= 0.05; readabilityNotes.add("Line charts hide OHLC range and wicks.") }
        if (readabilityNotes.isEmpty()) readabilityNotes.add("No readability penalty applied by the deterministic heuristic.")
        readability = readability.coerceIn(0.0, 1.0)

        val resourceUnits = (series.candles.size.toDouble() * (visibleIndicators * 1.0 + visibleLayers * 0.05) + template.chart.layout.count * 50.0).coerceAtLeast(0.0)
        val regimeCompatibility = m?.regimePerformance?.mapValues { (_, rp) ->
            "trades=${rp.tradeCount}, netPnl=${fmt(rp.netPnl, 2)}, winRate%=${fmt(rp.winRatePct)}, avgR=${fmt(rp.avgR)}"
        } ?: emptyMap()

        val btComponent = when {
            m == null || m.tradeCount == 0 -> 0.0
            else -> {
                val pf = (m.profitFactor ?: 0.0).coerceIn(0.0, 3.0) / 3.0 * 0.25
                val exp = ((m.expectancyR ?: 0.0).coerceIn(-1.0, 0.5) + 1.0) / 1.5 * 0.20
                val dd = (1.0 - (m.maxDrawdownPct / 30.0).coerceIn(0.0, 1.0)) * 0.10
                pf + exp + dd
            }
        }
        val wfComponent = when (wfVerdict) {
            "RESEARCH_SUPPORTED" -> 0.25
            "INCONCLUSIVE" -> 0.08
            "REJECTED" -> 0.0
            else -> 0.0
        }
        val indicatorComponent = if (template.indicators.isEmpty()) 0.05 else {
            val usefulRatio = indicatorUsefulness.filter { it.visible }.let { list -> if (list.isEmpty()) 1.0 else list.count { it.useful }.toDouble() / list.size }
            usefulRatio * 0.10
        }
        val readabilityComponent = readability * 0.07
        val resourceComponent = 0.03 // Resource units are compared relatively during template comparison; base credit is constant.
        val rankScore = (btComponent + wfComponent + indicatorComponent + readabilityComponent + resourceComponent).coerceIn(0.0, 1.0)
        val reasons = ArrayList<String>()
        reasons.add("Backtest: status=${report.status}, trades=${m?.tradeCount ?: 0}, netReturn%=${fmt(m?.netReturnPct)}, expectancyR=${fmt(m?.expectancyR)}, profitFactor=${fmt(m?.profitFactor)}, maxDD%=${fmt(m?.maxDrawdownPct)}.")
        reasons.add("Walk-forward: verdict=$wfVerdict, testWindows=$wfWindows, OOS trades=$wfTrades, OOS expectancyR=${fmt(wfExp)}, overfitWarning=${wfOverfit ?: "n/a"}.")
        reasons.add("Indicators: ${indicatorUsefulness.count { it.visible && it.useful }}/${visibleIndicators} visible indicators show usable output coverage; readability=${fmt(readability)}; resourceUnits=${fmt(resourceUnits, 1)}.")
        reasons.add("Rank score is a bounded heuristic (backtest, walk-forward, indicator coverage, readability, resource) and is not a performance guarantee.")
        val recommendation = when {
            report.status != "OK" || (m?.tradeCount ?: 0) == 0 -> "NOT_RECOMMENDED"
            rankScore >= 0.60 -> "RECOMMENDED"
            rankScore >= 0.40 -> "SUITABLE_WITH_CAVEATS"
            else -> "NOT_RECOMMENDED"
        }
        if (!template.chart.defaultTimeframe.equals(series.timeframe.label, ignoreCase = true)) {
            reasons.add("Template default timeframe ${template.chart.defaultTimeframe} differs from evaluated series timeframe ${series.timeframe.label}; review timeframe fit.")
        }
        return TemplateEvaluation(
            templateId = template.id,
            name = template.name,
            isBuiltIn = template.isBuiltIn,
            symbol = series.symbol,
            timeframeLabel = series.timeframe.label,
            templateTimeframeLabel = template.chart.defaultTimeframe,
            timeframeMatchesEvaluationSeries = template.chart.defaultTimeframe.equals(series.timeframe.label, ignoreCase = true),
            backtest = btSummary,
            walkForwardVerdict = wfVerdict,
            walkForwardTestWindows = wfWindows,
            walkForwardOosTrades = wfTrades,
            walkForwardOosExpectancyR = wfExp,
            walkForwardOosMaxDrawdownPct = wfDd,
            walkForwardOverfitWarning = wfOverfit,
            regimeCompatibility = regimeCompatibility,
            indicatorUsefulness = indicatorUsefulness,
            readabilityScore = readability,
            readabilityNotes = readabilityNotes,
            resourceUnits = resourceUnits,
            resourceNote = "Relative model units from bars x (visible indicators + 0.05 x visible layers) + panes x 50; not a measured device benchmark.",
            rankScore = rankScore,
            recommendation = recommendation,
            recommendationReasons = reasons,
            generatedAtEpochMs = nowMs,
        )
    }

    private fun assessIndicator(cfg: IndicatorDisplayConfig, series: MarketSeries): IndicatorUsefulness {
        val indicator = cfg.indicator()
        if (indicator == null) {
            return IndicatorUsefulness(cfg.indicatorId, cfg.label.ifBlank { cfg.indicatorId }, cfg.pane, cfg.visible, false, 0, 0.0, null, 0.0, false, "Unknown indicator id; not usable.")
        }
        val computed = runCatching { indicator.calculate(IndicatorInput(series.candles, cfg.params)) }.noted("Indicator ${cfg.indicatorId}").getOrNull()
        if (computed == null) {
            return IndicatorUsefulness(cfg.indicatorId, cfg.label.ifBlank { indicator.metadata.name }, cfg.pane, cfg.visible, true, 0, 0.0, indicator.metadata.warmUpBars, series.candles.size.toDouble() * 0.5, false, "Indicator did not return a result on this series.")
        }
        val totalSlots = (computed.outputs.size * series.candles.size).coerceAtLeast(1)
        val nonNull = computed.outputs.sumOf { out -> out.values.count { it != null && it.isFinite() } }
        val coverage = nonNull.toDouble() / totalSlots * 100.0
        val cost = series.candles.size.toDouble() * (0.5 + 0.25 * computed.outputs.size)
        val useful = coverage >= 20.0 && computed.outputs.isNotEmpty()
        return IndicatorUsefulness(
            indicatorId = cfg.indicatorId,
            label = cfg.label.ifBlank { indicator.metadata.name },
            pane = cfg.pane,
            visible = cfg.visible,
            known = true,
            outputSeriesCount = computed.outputs.size,
            coveragePct = coverage,
            warmUpBars = indicator.metadata.warmUpBars,
            relativeCostUnits = cost,
            useful = useful,
            note = "${indicator.metadata.name} v${indicator.metadata.calculationVersion}; outputs=${computed.outputs.joinToString { it.key }}; non-null coverage=${fmt(coverage, 1)}% on ${series.candles.size} bars." +
                if (computed.warnings.isNotEmpty()) " Warnings: ${computed.warnings.joinToString("; ")}" else "",
        )
    }

    fun compareTemplates(
        templates: List<ChartTemplate>,
        series: MarketSeries,
        strategy: StrategyDefinition,
        wfoConfig: WalkForwardConfig = defaultWfoConfig(),
        nowMs: Long = 0L,
    ): List<TemplateComparisonRow> = templates.map { t ->
        val e = evaluateTemplate(t, series, strategy, wfoConfig, nowMs)
        TemplateComparisonRow(
            templateId = t.id,
            name = t.name,
            isBuiltIn = t.isBuiltIn,
            rankScore = e.rankScore,
            recommendation = e.recommendation,
            readabilityScore = e.readabilityScore,
            resourceUnits = e.resourceUnits,
            walkForwardVerdict = e.walkForwardVerdict,
            walkForwardOosExpectancyR = e.walkForwardOosExpectancyR,
            netReturnPct = e.backtest?.netReturnPct,
            maxDrawdownPct = e.backtest?.maxDrawdownPct,
            tradeCount = e.backtest?.tradeCount ?: 0,
            visibleIndicators = t.indicators.count { it.visible },
            reasons = e.recommendationReasons,
        )
    }.sortedWith(compareByDescending<TemplateComparisonRow> { it.rankScore }.thenBy { it.resourceUnits }.thenBy { it.templateId })

    fun recommendTemplates(
        templates: List<ChartTemplate>,
        series: MarketSeries,
        strategy: StrategyDefinition,
        wfoConfig: WalkForwardConfig = defaultWfoConfig(),
        maxRecommendations: Int = 3,
        nowMs: Long = 0L,
    ): TemplateRecommendationReport {
        val rows = compareTemplates(templates, series, strategy, wfoConfig, nowMs)
        return TemplateRecommendationReport(
            symbol = series.symbol,
            timeframeLabel = series.timeframe.label,
            rows = rows,
            recommendedTemplateIds = rows.filter { it.recommendation != "NOT_RECOMMENDED" }.take(maxRecommendations.coerceIn(1, 5)).map { it.templateId },
        )
    }

    /**
     * Generates bounded AI draft templates that combine chart types, indicators, parameters, layers
     * and workspace layouts. Drafts are returned for isolation in [TemplateOsService]; this
     * function never touches the template repository or user data.
     */
    fun generateDraftTemplates(nowMs: Long = 0L, maxDrafts: Int = 3): List<AiTemplateDraft> {
        val bases = ChartTemplateDefaults.builtIns(nowMs).associateBy { it.id }
        val out = ArrayList<AiTemplateDraft>()
        fun draft(
            key: String,
            name: String,
            description: String,
            baseId: String,
            rationale: String,
            transform: (ChartTemplate) -> ChartTemplate,
        ): AiTemplateDraft? {
            val base = bases[baseId] ?: return null
            val transformed = transform(base).copy(
                id = "ai.draft.$key",
                name = "AI Draft: $name",
                description = description,
                isBuiltIn = false,
                schemaVersion = ChartTemplateDefaults.CURRENT_SCHEMA_VERSION,
                createdAtEpochMs = nowMs,
                updatedAtEpochMs = nowMs,
            )
            return AiTemplateDraft(
                id = "ai.draft.$key",
                name = "AI Draft: $name",
                description = description,
                baseTemplateId = baseId,
                template = transformed,
                rationale = rationale,
                createdAtEpochMs = nowMs,
            )
        }
        draft(
            key = "smc_structure_focus",
            name = "SMC Structure Focus",
            description = "Candles with EMA20/RSI, SMC evidence layer, strategy signals and evidence markers in Workspace mode.",
            baseId = "builtin.ict_pro",
            rationale = "Tests a structure-focused combination: candlestick chart, 2 indicators, SMC + strategy + evidence layers and a docked SMC panel.",
        ) { t ->
            t.copy(
                chart = t.chart.copy(chartType = ChartType.CANDLESTICK, visibleHistoryBars = 110),
                indicators = listOf(
                    IndicatorDisplayConfig("ema", "EMA 20", mapOf("period" to 20.0), "OVERLAY"),
                    IndicatorDisplayConfig("rsi", "RSI 14", mapOf("period" to 14.0), "SEPARATE", "info"),
                ),
                layers = t.layers.copy(
                    visibility = t.layers.visibility + mapOf(
                        ChartLayers.SMC_EVIDENCE to true,
                        ChartLayers.STRATEGY_SIGNALS to true,
                        ChartLayers.AI_EVIDENCE_MARKERS to true,
                        ChartLayers.VOLUME to true,
                    ),
                ),
                workspace = t.workspace.copy(mode = ChartMode.WORKSPACE, rightPanel = "SMC", rightCollapsed = false, leftCollapsed = true),
            )
        }?.let { out.add(it) }
        draft(
            key = "quant_momentum_dense",
            name = "Quant Momentum Dense",
            description = "Hollow candles with EMA20/EMA50/ATR/ADX, volume and risk overlays in Workspace mode.",
            baseId = "builtin.quant_flow",
            rationale = "Tests a quantitative combination with parameterized EMA/ATR/ADX indicators and risk overlays; resource cost is higher because 4 indicators are visible.",
        ) { t ->
            t.copy(
                chart = t.chart.copy(chartType = ChartType.HOLLOW_CANDLES, visibleHistoryBars = 120),
                indicators = listOf(
                    IndicatorDisplayConfig("ema", "EMA 20", mapOf("period" to 20.0), "OVERLAY"),
                    IndicatorDisplayConfig("ema", "EMA 50", mapOf("period" to 50.0), "OVERLAY", "info"),
                    IndicatorDisplayConfig("atr", "ATR 14", mapOf("period" to 14.0), "SEPARATE", "warning"),
                    IndicatorDisplayConfig("adx", "ADX 14", mapOf("period" to 14.0), "SEPARATE", "unknown"),
                ),
                layers = t.layers.copy(
                    visibility = t.layers.visibility + mapOf(
                        ChartLayers.VOLUME to true,
                        ChartLayers.INDICATORS to true,
                        ChartLayers.RISK_OVERLAYS to true,
                        ChartLayers.STRATEGY_SIGNALS to true,
                    ),
                ),
                workspace = t.workspace.copy(mode = ChartMode.WORKSPACE, rightPanel = "RISK_MONITOR", rightCollapsed = false, leftCollapsed = false),
            )
        }?.let { out.add(it) }
        draft(
            key = "ai_command_clean",
            name = "AI Command Clean",
            description = "Candles with EMA20 and RSI, AI scenario/evidence layers and AI panel in Focus layout with history context.",
            baseId = "builtin.ai_intelligence",
            rationale = "Tests a lower-density AI overlay combination: 2 indicators, AI evidence layers, Focus workspace with collapsed side panels.",
        ) { t ->
            val visibility = ChartLayers.defaultVisibility().toMutableMap()
            listOf(ChartLayers.AI_SCENARIO_REGIONS, ChartLayers.AI_ENTRY_ZONES, ChartLayers.AI_EVIDENCE_MARKERS, ChartLayers.AI_KEY_LEVELS, ChartLayers.RISK_OVERLAYS).forEach { visibility[it] = true }
            t.copy(
                chart = t.chart.copy(chartType = ChartType.CANDLESTICK, visibleHistoryBars = 100),
                indicators = listOf(
                    IndicatorDisplayConfig("ema", "EMA 20", mapOf("period" to 20.0), "OVERLAY"),
                    IndicatorDisplayConfig("rsi", "RSI 14", mapOf("period" to 14.0), "SEPARATE", "info"),
                ),
                layers = LayerSettings(visibility = visibility, order = ChartLayers.ids),
                workspace = WorkspaceLayoutSettings(mode = ChartMode.FOCUS, leftCollapsed = true, rightCollapsed = true, bottomCollapsed = true, rightPanel = "AI_INTELLIGENCE"),
            )
        }?.let { out.add(it) }
        return out.take(maxDrafts.coerceIn(1, 3))
    }

    private fun fmt(v: Double?, decimals: Int = 4): String =
        v?.let { if (it.isNaN() || it.isInfinite()) "n/a" else "%.${decimals}f".format(Locale.ROOT, it) } ?: "n/a"
}
