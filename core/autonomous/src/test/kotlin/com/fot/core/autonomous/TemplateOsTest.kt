package com.fot.core.autonomous

import com.fot.core.autonomous.observer.TimeframeAggregator
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.autonomous.template.AdaptiveLayoutEngine
import com.fot.core.autonomous.template.TemplateIntelligenceEngine
import com.fot.core.autonomous.template.TemplateOsService
import com.fot.core.charts.template.ChartLayers
import com.fot.core.charts.template.ChartTemplateRepository
import com.fot.core.charts.template.TemplateOutcome
import com.fot.core.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TemplateOsTest {
    private val now = 1_797_350_400_000L

    private fun setup(): Triple<File, ChartTemplateRepository, TemplateOsService> {
        val dir = P22TestFixtures.tempDir("fot-template-os")
        val repoFile = File(dir, "templates.json")
        val osFile = File(dir, "template_os.json")
        val repo = ChartTemplateRepository(repoFile) { now }
        val os = TemplateOsService(repo, osFile) { now }
        return Triple(dir, repo, os)
    }

    @Test fun built_ins_are_preserved_and_user_templates_get_version_history_undo_and_rollback() {
        val (dir, repo, os) = setup()
        assertEquals(5, repo.builtIns().size)
        assertTrue(repo.userTemplates().isEmpty())
        val cleanBefore = repo.find("builtin.clean_price_action")!!

        // Built-ins cannot be edited or deleted through Template OS without explicit override.
        val blockedEdit = os.edit("builtin.quant_flow", "try edit") { it.copy(name = "Hacked") }
        assertTrue(blockedEdit is TemplateOutcome.Error)
        assertEquals("BUILTIN_READ_ONLY", (blockedEdit as TemplateOutcome.Error).code)
        assertEquals("Quant Flow", repo.find("builtin.quant_flow")!!.name)
        val builtinDelete = repo.delete("builtin.clean_price_action", confirmed = true)
        assertTrue(builtinDelete is TemplateOutcome.Error)
        assertEquals("BUILTIN_PROTECTED", (builtinDelete as TemplateOutcome.Error).code)

        // Create a user template from Quant Flow and edit it.
        val created = os.create("My Layout", "Personal layout", "builtin.quant_flow", nowMs = now)
        assertTrue(created is TemplateOutcome.Ok)
        val t = (created as TemplateOutcome.Ok).value
        assertTrue(t.id.startsWith("user."))
        assertFalse(t.isBuiltIn)
        assertEquals(120, t.chart.visibleHistoryBars)
        assertEquals(1, os.versions(t.id).size)

        val edited = os.edit(t.id, "Increase history bars", nowMs = now + 1000) { it.copy(chart = it.chart.copy(visibleHistoryBars = 200)) }
        assertTrue(edited is TemplateOutcome.Ok)
        assertEquals(200, (edited as TemplateOutcome.Ok).value.chart.visibleHistoryBars)
        assertEquals(2, os.versions(t.id).size)
        assertEquals("Increase history bars", os.versions(t.id).first().changeNote)

        // Undo restores the previous state and appends a new history entry.
        val undone = os.undoLastChange(t.id, nowMs = now + 2000)
        assertTrue(undone is TemplateOutcome.Ok)
        assertEquals(120, (undone as TemplateOutcome.Ok).value.chart.visibleHistoryBars)
        assertEquals(120, repo.find(t.id)!!.chart.visibleHistoryBars)
        assertEquals(3, os.versions(t.id).size)
        assertEquals("UNDO", os.versions(t.id).first().source)

        // Rollback to a specific version (the 200-bar version) works and is audited in history.
        val editVersion = os.versions(t.id).first { it.changeNote == "Increase history bars" }
        val rolled = os.rollbackToVersion(t.id, editVersion.versionId, nowMs = now + 3000)
        assertTrue(rolled is TemplateOutcome.Ok)
        assertEquals(200, repo.find(t.id)!!.chart.visibleHistoryBars)
        assertEquals("ROLLBACK", os.versions(t.id).first().source)
        assertTrue(os.rollbackToVersion(t.id, "missing#v99") is TemplateOutcome.Error)

        // A second personal template is untouched by operations on the first.
        val other = (os.create("Other Layout", "Do not touch", "builtin.ict_pro", nowMs = now) as TemplateOutcome.Ok).value
        val otherBefore = repo.find(other.id)!!
        os.undoLastChange(t.id, nowMs = now + 4000)
        os.restoreDefaults(nowMs = now + 5000)
        assertEquals(otherBefore, repo.find(other.id))
        assertEquals(2, repo.userTemplates().size)
        assertEquals(cleanBefore.id, repo.find("builtin.clean_price_action")!!.id)

        // Duplicate, delete (requires confirmation) and restore via undo.
        val dup = os.duplicate("builtin.quant_flow", "My Duplicate", nowMs = now)
        assertTrue(dup is TemplateOutcome.Ok)
        val dupTemplate = (dup as TemplateOutcome.Ok).value
        assertEquals("user.my_duplicate", dupTemplate.id)
        assertFalse(dupTemplate.isBuiltIn)
        assertTrue(os.delete(dupTemplate.id, confirmed = false) is TemplateOutcome.Error)
        assertNotNull(repo.find(dupTemplate.id))
        assertTrue(os.delete(dupTemplate.id, confirmed = true) is TemplateOutcome.Ok)
        assertNull(repo.find(dupTemplate.id))
        assertTrue(os.versions(dupTemplate.id).isNotEmpty())
        val restored = os.undoLastChange(dupTemplate.id, nowMs = now + 6000)
        assertTrue(restored is TemplateOutcome.Ok)
        assertNotNull(repo.find(dupTemplate.id))
        assertEquals("My Duplicate", repo.find(dupTemplate.id)!!.name)

        // Templates and version history persist across reload.
        val repoReloaded = ChartTemplateRepository(File(dir, "templates.json")) { now }
        val osReloaded = TemplateOsService(repoReloaded, File(dir, "template_os.json")) { now }
        assertEquals(repo.userTemplates().map { it.id }.toSet(), repoReloaded.userTemplates().map { it.id }.toSet())
        assertEquals(repo.find(t.id), repoReloaded.find(t.id))
        assertEquals(os.versions(t.id).size, osReloaded.versions(t.id).size)
        assertEquals(os.versions(dupTemplate.id).size, osReloaded.versions(dupTemplate.id).size)
    }

    @Test fun export_import_and_schema_migration_validate_input() {
        val (_, repo, os) = setup()
        val created = (os.create("Export Me", "For export", "builtin.clean_price_action", nowMs = now) as TemplateOutcome.Ok).value
        val exported = os.exportTemplate(created.id)
        assertTrue(exported is TemplateOutcome.Ok)
        val json = (exported as TemplateOutcome.Ok).value
        assertTrue(json.contains("\"schemaVersion\": 1"))
        assertTrue(json.contains("Export Me"))

        // Importing the same JSON with a conflicting id must create a new user template without overwriting.
        val imported = os.importTemplate(json, nowMs = now)
        assertTrue(imported is TemplateOutcome.Ok)
        val importedTemplate = (imported as TemplateOutcome.Ok).value
        assertNotEquals(created.id, importedTemplate.id)
        assertEquals("Export Me (imported)", importedTemplate.name)
        assertFalse(importedTemplate.isBuiltIn)
        assertEquals(created, repo.find(created.id))
        assertTrue(os.versions(importedTemplate.id).isNotEmpty())

        // Legacy schema v0 migrates safely to v1.
        val legacy = """{"id":"legacy.demo.chart","name":"Legacy Demo","chartType":"LINE","symbol":"XAUUSD","timeframe":"4H"}"""
        val migrated = os.importTemplate(legacy, nowMs = now + 1)
        assertTrue(migrated is TemplateOutcome.Ok)
        val m = (migrated as TemplateOutcome.Ok).value
        assertEquals(1, m.schemaVersion)
        assertEquals("Legacy Demo", m.name)
        assertEquals("XAUUSD", m.chart.defaultSymbol)
        assertEquals("4H", m.chart.defaultTimeframe)

        // Invalid JSON/template is rejected with an error and does not enter the library.
        val broken = os.importTemplate("{ not json", nowMs = now)
        assertTrue(broken is TemplateOutcome.Error)
        val unknownSchema = os.importTemplate("""{"schemaVersion":99,"id":"user.future","name":"Future"}""", nowMs = now)
        assertTrue(unknownSchema is TemplateOutcome.Error)
        val invalid = os.importTemplate("""{"schemaVersion":1,"id":"user.bad","name":"Bad","chart":{"defaultTimeframe":"99H"}}""", nowMs = now)
        assertTrue(invalid is TemplateOutcome.Error)
        assertNull(repo.find("user.bad"))
        assertNull(repo.find("user.future"))
    }

    @Test fun ai_drafts_are_isolated_from_personal_templates_until_explicitly_applied_and_survive_reload() {
        val dir = P22TestFixtures.tempDir("fot-template-ai")
        val repoFile = File(dir, "templates.json")
        val osFile = File(dir, "template_os.json")
        val repo = ChartTemplateRepository(repoFile) { now }
        val os = TemplateOsService(repo, osFile) { now }
        val personal = (os.create("Personal Core", "Must never be overwritten", "builtin.quant_flow", nowMs = now) as TemplateOutcome.Ok).value
        val personalBefore = repo.find(personal.id)!!
        val repoSnapshotBefore = repo.all().map { it.id to it }.toMap()

        val drafts = TemplateIntelligenceEngine.generateDraftTemplates(nowMs = now, maxDrafts = 3)
        assertEquals(3, drafts.size)
        assertEquals(3, drafts.map { it.id }.distinct().size)
        drafts.forEach { d ->
            assertTrue(d.template.id.startsWith("ai.draft."))
            assertFalse(d.template.isBuiltIn)
            assertTrue("AI draft must not overwrite user data", !d.overwritesUserTemplate)
            assertTrue(os.validate(d.template).isEmpty())
            assertTrue(d.template.id !in repoSnapshotBefore.keys)
        }
        // Drafts cannot use non-isolated ids.
        val badDraft = drafts.first().copy(id = "bad.draft", template = drafts.first().template.copy(id = "user.some_template"))
        assertTrue(os.storeAiDraft(badDraft) is TemplateOutcome.Error)

        drafts.forEach { d ->
            val stored = os.storeAiDraft(d)
            assertTrue(stored is TemplateOutcome.Ok)
        }
        assertEquals(3, os.aiDrafts().size)
        assertTrue("AI drafts must never enter the template repository", repo.all().none { it.id.startsWith("ai.draft.") })
        assertEquals(repoSnapshotBefore, repo.all().map { it.id to it }.toMap())

        // Applying requires explicit confirmation and never modifies an existing personal template.
        val draft = drafts.first()
        val denied = os.applyAiDraft(draft.id, confirmed = false, nowMs = now + 1000)
        assertTrue(denied is TemplateOutcome.Error)
        assertEquals("CONFIRMATION_REQUIRED", (denied as TemplateOutcome.Error).code)
        assertEquals(repoSnapshotBefore, repo.all().map { it.id to it }.toMap())
        assertEquals("ISOLATED_DRAFT", os.findAiDraft(draft.id)!!.status)

        val applied = os.applyAiDraft(draft.id, confirmed = true, nowMs = now + 2000)
        assertTrue(applied is TemplateOutcome.Ok)
        val appliedTemplate = (applied as TemplateOutcome.Ok).value
        assertTrue(appliedTemplate.id.startsWith("user."))
        assertFalse(appliedTemplate.isBuiltIn)
        assertFalse(appliedTemplate.id.startsWith("ai.draft."))
        assertTrue(repo.find(appliedTemplate.id) != null)
        assertEquals("existing personal template must not change", personalBefore, repo.find(personal.id))
        assertEquals("APPLIED", os.findAiDraft(draft.id)!!.status)
        assertEquals(appliedTemplate.id, os.findAiDraft(draft.id)!!.appliedTemplateId)
        assertTrue(os.versions(appliedTemplate.id).isNotEmpty())
        val reapply = os.applyAiDraft(draft.id, confirmed = true, nowMs = now + 3000)
        assertTrue(reapply is TemplateOutcome.Error && (reapply as TemplateOutcome.Error).code == "ALREADY_APPLIED")

        // Discarding a draft only removes the isolated draft, not personal templates.
        val discardId = drafts.last().id
        assertTrue(os.discardAiDraft(discardId))
        assertEquals(2, os.aiDrafts().size)
        assertEquals(personalBefore, repo.find(personal.id))

        // Persistence across reload: templates, drafts and history are restored.
        val repoReloaded = ChartTemplateRepository(repoFile) { now }
        val osReloaded = TemplateOsService(repoReloaded, osFile) { now }
        assertEquals(repo.all().map { it.id }.toSet(), repoReloaded.all().map { it.id }.toSet())
        assertEquals(personalBefore, repoReloaded.find(personal.id))
        assertEquals(os.aiDrafts().size, osReloaded.aiDrafts().size)
        assertEquals("APPLIED", osReloaded.findAiDraft(draft.id)!!.status)
        assertEquals(os.versions(appliedTemplate.id).size, osReloaded.versions(appliedTemplate.id).size)

        // Corrupt OS file falls back without touching templates.
        osFile.writeText("corrupt")
        val recovered = TemplateOsService(ChartTemplateRepository(repoFile) { now }, osFile) { now }
        assertTrue(recovered.lastLoadWarning!!.contains("before the last save"))
        assertTrue(recovered.aiDrafts().isNotEmpty())
        File(osFile.path + ".bak").writeText("corrupt")
        val corruptOs = TemplateOsService(ChartTemplateRepository(repoFile) { now }, osFile) { now }
        assertNotNull(corruptOs.lastLoadWarning)
        assertTrue(corruptOs.aiDrafts().isEmpty())
        assertTrue(repo.all().isNotEmpty())
    }

    @Test fun template_intelligence_evaluates_compares_recommends_and_keeps_execution_logic_unchanged() {
        val (_, repo, _) = setup()
        val series = P22TestFixtures.series(Timeframe.H1, 240)
        val strategy = ResearchStrategyFactory.baseTrend()
        val wfoCfg = TemplateIntelligenceEngine.defaultWfoConfig().copy(monteCarloRuns = 8, inSampleBars = 100, testBars = 30)

        val clean = repo.find("builtin.clean_price_action")!!
        val quant = repo.find("builtin.quant_flow")!!
        val cleanEval = TemplateIntelligenceEngine.evaluateTemplate(clean, series, strategy, wfoCfg, nowMs = now)
        val quantEval = TemplateIntelligenceEngine.evaluateTemplate(quant, series, strategy, wfoCfg, nowMs = now)
        assertNotNull(cleanEval.backtest)
        assertNotNull(quantEval.backtest)
        assertEquals("template visuals must not change strategy execution results", cleanEval.backtest!!.tradeCount, quantEval.backtest!!.tradeCount)
        assertEquals(cleanEval.backtest!!.netPnl, quantEval.backtest!!.netPnl, 1e-9)
        assertEquals(cleanEval.backtest!!.runId, quantEval.backtest!!.runId)

        assertTrue(cleanEval.indicatorUsefulness.isEmpty())
        assertEquals(4, quantEval.indicatorUsefulness.size)
        assertTrue(quantEval.indicatorUsefulness.all { it.known })
        assertTrue(quantEval.indicatorUsefulness.any { it.indicatorId == "ema" && it.coveragePct > 50.0 && it.useful })
        assertTrue("template with four visible indicators costs more than clean price action", quantEval.resourceUnits > cleanEval.resourceUnits)
        assertTrue(quantEval.readabilityScore in 0.0..1.0)
        assertTrue(cleanEval.readabilityScore in 0.0..1.0)
        assertTrue(quantEval.rankScore in 0.0..1.0)
        assertTrue(cleanEval.rankScore in 0.0..1.0)
        assertTrue(quantEval.walkForwardVerdict in setOf("RESEARCH_SUPPORTED", "REJECTED", "INCONCLUSIVE", "NOT_EVALUATED"))
        assertTrue(quantEval.recommendationReasons.isNotEmpty())
        assertTrue(quantEval.limitations.any { it.contains("do not change strategy execution rules") })
        assertEquals(now, quantEval.generatedAtEpochMs)
        assertTrue(quantEval.timeframeMatchesEvaluationSeries)
        assertTrue(quantEval.regimeCompatibility.isNotEmpty() || quantEval.backtest!!.tradeCount == 0)

        // A template with a different default timeframe reports the mismatch honestly.
        val multi = repo.find("builtin.multi_timeframe")!!.copy(chart = repo.find("builtin.multi_timeframe")!!.chart.copy(defaultTimeframe = "4H"))
        val mismatch = TemplateIntelligenceEngine.evaluateTemplate(multi, series, strategy, wfoCfg, nowMs = now, runWalkForward = false)
        assertFalse(mismatch.timeframeMatchesEvaluationSeries)
        assertEquals("NOT_EVALUATED", mismatch.walkForwardVerdict)
        assertNull(mismatch.walkForwardOosExpectancyR)
        assertTrue(mismatch.recommendationReasons.any { it.contains("differs from evaluated series timeframe") })

        // Compare and recommend on the full library; rows sorted by descending bounded score.
        val templates = repo.all()
        val rows = TemplateIntelligenceEngine.compareTemplates(templates, series, strategy, wfoCfg, nowMs = now)
        assertEquals(templates.size, rows.size)
        rows.zipWithNext().forEach { (a, b) -> assertTrue("rows must be sorted by rank score", a.rankScore >= b.rankScore - 1e-12) }
        rows.forEach { row ->
            assertTrue(row.templateId.isNotBlank())
            assertTrue(row.recommendation in setOf("RECOMMENDED", "SUITABLE_WITH_CAVEATS", "NOT_RECOMMENDED"))
            assertTrue(row.reasons.isNotEmpty())
        }
        val rec = TemplateIntelligenceEngine.recommendTemplates(templates, series, strategy, wfoCfg, maxRecommendations = 3, nowMs = now)
        assertEquals(series.symbol, rec.symbol)
        assertTrue(rec.recommendedTemplateIds.size <= 3)
        assertTrue(rec.recommendedTemplateIds.all { id -> rows.any { it.templateId == id } })
        assertTrue(rec.note.contains("never modify user templates"))
        assertEquals(templates.size, repo.all().size)
    }

    @Test fun adaptive_layout_engine_is_pure_and_respects_width_classes() {
        val (_, repo, _) = setup()
        val template = repo.find("builtin.quant_flow")!!
        val before = template
        val compact = AdaptiveLayoutEngine.plan(template, availableWidthDp = 360, availableHeightDp = 720)
        assertEquals("COMPACT", compact.widthClass)
        assertTrue(compact.leftCollapsed)
        assertTrue(compact.rightCollapsed)
        assertTrue(compact.bottomCollapsed)
        assertTrue(compact.visibleHistoryBars <= 90)
        assertTrue(compact.leftWidthDp in 180..480)
        assertTrue(compact.rightWidthDp in 240..560)
        assertTrue(compact.notes.isNotEmpty())
        assertTrue(compact.preserveChartState)

        val medium = AdaptiveLayoutEngine.plan(template, availableWidthDp = 700, availableHeightDp = 900)
        assertEquals("MEDIUM", medium.widthClass)
        assertTrue(medium.visibleHistoryBars <= 140)
        assertTrue(medium.leftWidthDp in 180..280)
        assertTrue(medium.rightWidthDp in 240..360)

        val expanded = AdaptiveLayoutEngine.plan(template, availableWidthDp = 1280, availableHeightDp = 800)
        assertEquals("EXPANDED", expanded.widthClass)
        assertEquals(template.workspace.leftPanel, expanded.leftPanel)
        assertEquals(template.workspace.rightPanel, expanded.rightPanel)
        assertEquals(template.workspace.leftCollapsed, expanded.leftCollapsed)
        assertEquals(template.workspace.rightCollapsed, expanded.rightCollapsed)
        assertEquals(template.chart.visibleHistoryBars, expanded.visibleHistoryBars)

        val short = AdaptiveLayoutEngine.plan(template, availableWidthDp = 1280, availableHeightDp = 420)
        assertTrue(short.bottomCollapsed)
        assertEquals("plan must not mutate the template", before, template)
        assertEquals(before, repo.find("builtin.quant_flow"))
    }

    @Test fun generated_ai_draft_combinations_are_valid_and_cover_chart_indicator_layer_options() {
        val drafts = TemplateIntelligenceEngine.generateDraftTemplates(nowMs = now, maxDrafts = 3)
        assertEquals(3, drafts.size)
        val chartTypes = drafts.map { it.template.chart.chartType }.toSet()
        assertTrue(chartTypes.size >= 2)
        val allIndicators = drafts.flatMap { d -> d.template.indicators.map { it.indicatorId to it.params } }
        assertTrue(allIndicators.any { it.first == "ema" })
        assertTrue(allIndicators.any { it.first == "rsi" })
        assertTrue(allIndicators.any { it.first == "atr" })
        assertTrue(allIndicators.any { it.first == "adx" })
        assertTrue(drafts.any { d -> d.template.layers.visibility[ChartLayers.ORDERS_POSITIONS] == true || d.template.layers.visibility[ChartLayers.RISK_OVERLAYS] == true })
        assertTrue(drafts.any { d -> d.template.layers.visibility[ChartLayers.AI_EVIDENCE_MARKERS] == true || d.template.layers.visibility[ChartLayers.SMC_EVIDENCE] == true })
        assertTrue(drafts.all { it.template.workspace.panelOrder.isNotEmpty() })
        drafts.forEach { d ->
            assertTrue(d.rationale.isNotBlank())
            assertTrue(d.generatedBy.contains("NOT CONFIGURED"))
            assertTrue(d.note.contains("isolated"))
            assertTrue(d.id.startsWith("ai.draft."))
            assertEquals(d.id, d.template.id)
        }
        // The built-in factory templates are not modified by draft generation.
        val fresh = ChartTemplateRepository(null) { now }
        assertEquals(5, fresh.all().size)
        assertEquals(0, fresh.userTemplates().size)
    }

    @Test fun timeframe_aggregator_helpers_do_not_mutate_inputs() {
        val series = P22TestFixtures.series(Timeframe.H1, 96)
        val before = series.candles.toList()
        val h4 = TimeframeAggregator.aggregate(series.candles, Timeframe.H1, Timeframe.H4)
        assertEquals(24, h4.size)
        assertEquals(before, series.candles)
        h4.forEach { c ->
            assertTrue(c.high >= c.open && c.high >= c.close)
            assertTrue(c.low <= c.open && c.low <= c.close)
        }
    }
}
