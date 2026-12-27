package com.fot.core.charts.template

import com.fot.core.charts.engine.ChartMode
import com.fot.core.charts.engine.ChartPaneLayout
import com.fot.core.charts.engine.ChartState
import com.fot.core.charts.engine.ChartType
import com.fot.core.charts.engine.IndicatorDisplayConfig
import com.fot.core.charts.engine.PriceScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ChartTemplatesTest {
    private fun tempFile(): File = File(Files.createTempDirectory("fot-templates").toFile(), "templates.json")

    @Test
    fun sixBuiltInExamplesExistAndAreValid() {
        val repo = ChartTemplateRepository(clock = { 100L })
        val builtIns = repo.builtIns()
        assertEquals(6, builtIns.size)
        assertEquals(
            listOf("Clean Price Action", "ICT Pro", "Quant Flow", "AI Intelligence", "Multi-Timeframe Analysis", "SNRZ Multi-Timeframe"),
            builtIns.map { it.name },
        )
        builtIns.forEach { template ->
            assertTrue("Template ${template.id} must validate", repo.validate(template).isEmpty())
            assertTrue(template.isBuiltIn)
            assertEquals(ChartTemplateDefaults.CURRENT_SCHEMA_VERSION, template.schemaVersion)
        }
        assertEquals("builtin.clean_price_action", repo.defaultTemplateId)
        assertEquals(ChartMode.FOCUS, repo.defaultTemplate().workspace.mode)
        val ict = repo.find("builtin.ict_pro")!!
        assertTrue(ict.layers.visibility[ChartLayers.SMC_EVIDENCE] == true)
        assertTrue(ict.indicators.any { it.indicatorId == "ema" })
        val mtf = repo.find("builtin.multi_timeframe")!!
        assertEquals(ChartPaneLayout.TWO_VERTICAL, mtf.chart.layout)
        assertFalse(mtf.chart.linkTimeframe)
        assertTrue(mtf.chart.linkSymbol)
        val quant = repo.find("builtin.quant_flow")!!
        assertTrue(quant.indicators.any { it.indicatorId == "volume_profile" })
        val ai = repo.find("builtin.ai_intelligence")!!
        assertEquals(ChartMode.WORKSPACE, ai.workspace.mode)
        assertTrue(ai.layers.visibility[ChartLayers.AI_SCENARIO_REGIONS] == true)
    }

    @Test
    fun snrzKeepsTheMarketOfTheChartAndShowsItsPairOfBarSizes() {
        val template = ChartTemplateDefaults.builtIns().first { it.id == "builtin.snrz" }
        val base = ChartState().let { s -> s.copy(panes = listOf(s.panes.first().copy(instrumentId = "BTCUSDT"))) }
        val applied = ChartTemplateDefaults.apply(template, base)
        assertEquals(listOf("BTCUSDT" to "1H", "BTCUSDT" to "5m"), applied.panes.map { it.instrumentId to it.timeframeLabel })
        assertTrue(applied.panes.all { it.overlayVisibility[ChartLayers.SNRZ] == true })
        assertEquals("without a chart there is still a market", "EURUSD", ChartTemplateDefaults.apply(template).panes.first().instrumentId)
        assertEquals("the page of SNRZ is the only answer on this look", ReadingMode.OFF, template.reading)
        assertEquals("other looks do not show it", emptyList<String>(), ChartTemplateDefaults.builtIns().filter { it.id != template.id && it.layers.visibility[ChartLayers.SNRZ] == true }.map { it.id })
    }

    @Test
    fun whatWasSavedBeforeALayerExistedIsKept() {
        val file = File(Files.createTempDirectory("fot").toFile(), "old_templates.json")
        val repo = ChartTemplateRepository(file, clock = { 1L })
        val mine = (repo.createFrom("My own look") as TemplateOutcome.Ok).value
        // The same file as an app without the layer wrote it.
        val old = file.readText().replace(",\"${ChartLayers.SNRZ}\":false", "").replace(",\"${ChartLayers.SNRZ}\":true", "").replace(",\"${ChartLayers.SNRZ}\"", "")
        assertFalse("\"${ChartLayers.SNRZ}\"" in old)
        file.writeText(old)
        val next = ChartTemplateRepository(file, clock = { 2L })
        assertEquals("My own look", next.find(mine.id)?.name)
        assertEquals(null, next.lastLoadWarning)
        assertEquals(ChartLayers.ids, next.find(mine.id)!!.layers.order)
        assertFalse(next.find(mine.id)!!.layers.visibility[ChartLayers.SNRZ] ?: false)
        assertTrue(next.importTemplate((repo.exportTemplate(mine.id) as TemplateOutcome.Ok).value.replace(Regex(",\\s*\"${ChartLayers.SNRZ}\"(: false)?"), "")) is TemplateOutcome.Ok)
        val session = TerminalSession(state = ChartState(), layers = LayerSettings(order = ChartLayers.ids - ChartLayers.SNRZ))
        val text = TerminalSessionStore({ null }, { true }).encode(session)
        assertEquals("the switch of the layer is there after an update", ChartLayers.ids, TerminalSessionStore({ text }, { true }).loadSession()!!.layers!!.order)
    }

    @Test
    fun applyTemplateBuildsChartStateAndModeSwitchKeepsSharedState() {
        val templates = ChartTemplateDefaults.builtIns()
        val mtf = templates.first { it.id == "builtin.multi_timeframe" }
        val base = ChartState(replayAsOfMs = 120L, visibleBars = 50)
        val applied = ChartTemplateDefaults.apply(mtf, base)
        assertEquals(2, applied.panes.size)
        assertEquals("EURUSD", applied.panes[0].instrumentId)
        assertEquals("1H", applied.panes[0].timeframeLabel)
        assertEquals("4H", applied.panes[1].timeframeLabel)
        assertFalse(applied.linkedTimeframe)
        assertTrue(applied.linkedSymbol)
        assertTrue(applied.linkedCrosshair)
        assertEquals(ChartMode.WORKSPACE, applied.mode)
        assertEquals("builtin.multi_timeframe", applied.templateId)
        assertEquals(80, applied.visibleBars)
        assertEquals(120L, applied.replayAsOfMs)
        assertTrue(applied.panes[0].indicators.isNotEmpty())
        assertTrue(applied.panes[1].indicators.isEmpty() || applied.panes[1].indicators.all { it.visible })

        // Switching mode must keep panes, indicators, template and replay.
        val focus = applied.copy(mode = ChartMode.FOCUS)
        assertEquals(applied.panes, focus.panes)
        assertEquals(applied.replayAsOfMs, focus.replayAsOfMs)
        assertEquals(applied.templateId, focus.templateId)

        val ai = templates.first { it.id == "builtin.ai_intelligence" }
        val aiState = ChartTemplateDefaults.apply(ai)
        assertEquals(IndicatorDisplayConfig::class, aiState.panes[0].indicators.first()::class)
        assertTrue(aiState.panes[0].indicators.any { it.indicatorId == "rsi" })
        assertEquals(ChartPaneLayout.SINGLE, aiState.layout)
        assertEquals(PriceScale.LINEAR, ai.chart.priceScale)

        // Template edited example: duplicate of built-in is a user template.
        val repo = ChartTemplateRepository(clock = { 10L })
        val dup = repo.duplicate("builtin.ict_pro", "My ICT")
        assertTrue(dup is TemplateOutcome.Ok)
        val copy = (dup as TemplateOutcome.Ok).value
        assertFalse(copy.isBuiltIn)
        assertTrue(copy.id.startsWith("user."))
        assertEquals("My ICT", copy.name)
        assertEquals(copy.id, repo.find(copy.id)?.id)

        // Capture current state into a template.
        val captured = ChartTemplateDefaults.captureFromState(
            id = "user.captured",
            name = "Captured",
            description = "from state",
            state = applied.copy(mode = ChartMode.FOCUS),
            workspace = WorkspaceLayoutSettings(mode = ChartMode.FOCUS, rightPanel = "RISK_MONITOR"),
            layers = LayerSettings(),
            nowMs = 55L,
        )
        assertEquals(ChartPaneLayout.TWO_VERTICAL, captured.chart.layout)
        assertEquals(listOf("1H", "4H"), captured.chart.multiChartTimeframes)
        assertEquals(ChartMode.FOCUS, captured.workspace.mode)
        assertTrue(repo.validate(captured).isEmpty())
        assertTrue(repo.save(captured) is TemplateOutcome.Ok)
    }

    @Test
    fun crudDefaultsPersistenceAndRestoreDefaultsPreserveUserTemplates() {
        val file = tempFile()
        var now = 100L
        val repo = ChartTemplateRepository(file, clock = { now++ })
        val created = repo.createFrom("Scalping Flow", "Fast chart")
        assertTrue(created is TemplateOutcome.Ok)
        val user = (created as TemplateOutcome.Ok).value
        assertFalse(user.isBuiltIn)
        assertEquals("Scalping Flow", user.name)
        assertNotNull(repo.find(user.id))

        assertTrue(repo.rename(user.id, "Scalping Flow v2") is TemplateOutcome.Ok)
        assertEquals("Scalping Flow v2", repo.find(user.id)!!.name)
        assertTrue(repo.rename(user.id, "   ") is TemplateOutcome.Error)

        val edited = repo.update(user.id) { it.copy(chart = it.chart.copy(chartType = ChartType.HEIKIN_ASHI, visibleHistoryBars = 50)) }
        assertTrue(edited is TemplateOutcome.Ok)
        assertEquals(ChartType.HEIKIN_ASHI, repo.find(user.id)!!.chart.chartType)
        now += 50L
        assertTrue(repo.save(user.copy(name = "Stale overwrite attempt", chart = user.chart.copy(chartType = ChartType.LINE), isBuiltIn = false)) is TemplateOutcome.Ok)

        assertTrue(repo.setDefault(user.id) is TemplateOutcome.Ok)
        assertEquals(user.id, repo.defaultTemplateId)
        assertTrue(repo.setDefault("missing") is TemplateOutcome.Error)

        // Built-in editing is allowed (they are editable examples) and can be reset.
        assertTrue(repo.update("builtin.ict_pro") { it.copy(description = "Customised built-in") } is TemplateOutcome.Ok)
        assertEquals("Customised built-in", repo.find("builtin.ict_pro")!!.description)

        // Delete requires confirmation and protects built-ins.
        assertTrue(repo.delete(user.id, confirmed = false) is TemplateOutcome.Error)
        assertTrue(repo.delete("builtin.ict_pro", confirmed = true) is TemplateOutcome.Error)
        assertTrue(repo.delete(user.id, confirmed = true) is TemplateOutcome.Ok)
        assertNull(repo.find(user.id))
        assertEquals("builtin.clean_price_action", repo.defaultTemplateId)

        // Persistence across recreation: create two user templates, edit a built-in, set default.
        val a = (repo.createFrom("Persisted A", "A") as TemplateOutcome.Ok).value
        val b = (repo.createFrom("Persisted B", "B") as TemplateOutcome.Ok).value
        repo.update("builtin.clean_price_action") { it.copy(description = "Edited built-in") }
        repo.setDefault(a.id)
        val reopened = ChartTemplateRepository(file, clock = { 999L })
        assertNotNull(reopened.find(a.id))
        assertNotNull(reopened.find(b.id))
        assertEquals(a.id, reopened.defaultTemplateId)
        assertEquals("Edited built-in", reopened.find("builtin.clean_price_action")!!.description)

        // Restoring defaults resets built-ins and keeps user templates (upgrade-safe).
        val restored = reopened.restoreDefaults()
        assertEquals(6, restored)
        assertFalse(reopened.find("builtin.clean_price_action")!!.description.contains("Edited built-in"))
        assertEquals(ChartTemplateDefaults.builtIns().first().description, reopened.find("builtin.clean_price_action")!!.description)
        assertNotNull(reopened.find(a.id))
        assertNotNull(reopened.find(b.id))

        // Corrupt store falls back to built-ins with a warning.
        file.writeText("not-json")
        val corrupt = ChartTemplateRepository(file, clock = { 1L })
        assertEquals(6, corrupt.builtIns().size)
        assertNotNull(corrupt.lastLoadWarning)

        file.parentFile?.deleteRecursively()
    }

    @Test
    fun exportImportValidationMigrationAndSessionStoreWork() {
        val repo = ChartTemplateRepository(clock = { 1L })
        val exported = repo.exportTemplate("builtin.quant_flow")
        assertTrue(exported is TemplateOutcome.Ok)
        val json = (exported as TemplateOutcome.Ok).value
        assertTrue(json.contains("\"schemaVersion\": 1"))

        // Import with a colliding id creates a new user template with "(imported)".
        val imported = repo.importTemplate(json)
        assertTrue(imported is TemplateOutcome.Ok)
        val imp = (imported as TemplateOutcome.Ok).value
        assertFalse(imp.isBuiltIn)
        assertTrue(imp.id.startsWith("user."))
        assertEquals("Quant Flow (imported)", imp.name)
        assertTrue(repo.validate(imp).isEmpty())

        // Invalid inputs fail with clear errors.
        assertTrue(repo.importTemplate("{oops") is TemplateOutcome.Error)
        assertTrue(repo.importTemplate(json.replace("\"schemaVersion\": 1", "\"schemaVersion\": 99")) is TemplateOutcome.Error)
        assertTrue(repo.importTemplate(json.replace("\"indicatorId\": \"vwap\"", "\"indicatorId\": \"not_a_real_indicator\"")) is TemplateOutcome.Error)
        assertTrue(repo.importTemplate(json.replace("\"visibleHistoryBars\": 120", "\"visibleHistoryBars\": 5")) is TemplateOutcome.Error)
        assertTrue(repo.importTemplate(json.replace("\"name\": \"Quant Flow\"", "\"name\": \"\"")).let { it is TemplateOutcome.Error })
        assertTrue(repo.importTemplate(json.replace("\"linkSymbol\": true", "\"linkSymbol\": \"yes\"")) is TemplateOutcome.Error)

        // Legacy schema v0 migrates.
        val legacy = """{"id":"legacy.old","name":"Old Template","chartType":"LINE","symbol":"XAUUSD","timeframe":"4H"}"""
        val migrated = ChartTemplateMigrations.migrate(legacy)
        assertTrue(migrated.contains("\"schemaVersion\":1"))
        assertTrue(migrated.contains("\"chartType\":\"LINE\""))
        val importedLegacy = repo.importTemplate(legacy)
        assertTrue(importedLegacy is TemplateOutcome.Ok)
        val old = (importedLegacy as TemplateOutcome.Ok).value
        assertEquals("Old Template", old.name)
        assertEquals(ChartType.LINE, old.chart.chartType)
        assertEquals("XAUUSD", old.chart.defaultSymbol)
        assertEquals("4H", old.chart.defaultTimeframe)

        // Terminal session state persists and reloads.
        val dir = Files.createTempDirectory("fot-session").toFile()
        val sessionFile = File(dir, "session.json")
        val store = TerminalSessionStore(sessionFile)
        assertNull(store.load())
        val state = repo.find("builtin.multi_timeframe")!!.let { ChartTemplateDefaults.apply(it, ChartState(visibleBars = 77)) }
        assertTrue(store.save(state, 1234L))
        val loaded = TerminalSessionStore(sessionFile).load()
        assertEquals(state, loaded)
        sessionFile.writeText("broken")
        val broken = TerminalSessionStore(sessionFile)
        assertNull(broken.load())
        assertNotNull(broken.lastLoadWarning)
        dir.deleteRecursively()
    }

    @Test
    fun legacyFlatTemplateStoreIsMigratedToUserTemplate() {
        val dir = Files.createTempDirectory("fot-templates-legacy-store").toFile()
        val file = File(dir, "templates.json")
        file.writeText("{\"id\":\"legacy.flat\",\"name\":\"Legacy Flat\",\"chartType\":\"LINE\",\"symbol\":\"XAUUSD\",\"timeframe\":\"4H\"}")
        val repo = ChartTemplateRepository(file) { 100L }
        assertNotNull(repo.lastLoadWarning)
        val migrated = repo.find("legacy.flat")
        assertNotNull(migrated)
        assertFalse(migrated!!.isBuiltIn)
        assertEquals("Legacy Flat", migrated.name)
        assertEquals("XAUUSD", migrated.chart.defaultSymbol)
        assertEquals("4H", migrated.chart.defaultTimeframe)
        assertEquals(6, repo.builtIns().size)
        assertTrue(repo.createFrom("Second User") is TemplateOutcome.Ok)
        val reloaded = ChartTemplateRepository(file) { 200L }
        assertNotNull(reloaded.find("legacy.flat"))
        assertEquals(2, reloaded.userTemplates().size)
        dir.deleteRecursively()
    }

    @Test
    fun corruptTemplateStoreIsBackedUpBeforeAnyOverwrite() {
        val dir = Files.createTempDirectory("fot-templates-backup").toFile()
        val file = File(dir, "templates.json")
        val repo = ChartTemplateRepository(file) { 100L }
        val created = repo.createFrom("Keep My Layout", "User layout")
        assertTrue(created is TemplateOutcome.Ok)
        val user = (created as TemplateOutcome.Ok).value

        val corruptText = "{ this is not valid template json"
        file.writeText(corruptText)
        val reloaded = ChartTemplateRepository(file) { 200L }
        assertEquals(6, reloaded.builtIns().size)
        assertTrue(reloaded.userTemplates().isEmpty())
        assertNotNull(reloaded.lastLoadWarning)
        val backupPath = reloaded.lastBackupPath
        assertNotNull("corrupt file must be backed up", backupPath)
        val backup = File(backupPath!!)
        assertTrue(backup.exists())
        assertEquals(corruptText, backup.readText())
        assertTrue(backup.name.startsWith("templates.json.corrupt-"))

        // The original file is still intact until a later write succeeds.
        assertEquals(corruptText, file.readText())
        val newUser = reloaded.createFrom("New Layout")
        assertTrue(newUser is TemplateOutcome.Ok)
        assertTrue(backup.exists())
        assertEquals(corruptText, backup.readText())
        assertNotNull(reloaded.find((newUser as TemplateOutcome.Ok).value.id))
        assertNull(reloaded.find(user.id))
        dir.deleteRecursively()
    }

    @Test
    fun newerRootSchemaIsBackedUpAndOlderAppCannotOverwriteIt() {
        val dir = Files.createTempDirectory("fot-templates-newer-root").toFile()
        val file = File(dir, "templates.json")
        val repo = ChartTemplateRepository(file) { 100L }
        val exported = (repo.exportTemplate("builtin.quant_flow") as TemplateOutcome.Ok).value.trim()
        val newerStore = """{"schemaVersion":2,"defaultTemplateId":"builtin.clean_price_action","templates":[$exported]}"""
        file.writeText(newerStore)

        val loaded = ChartTemplateRepository(file) { 200L }
        assertNotNull(loaded.lastLoadWarning)
        assertTrue(loaded.lastLoadWarning!!.contains("newer", ignoreCase = true))
        val backupPath = loaded.lastBackupPath
        assertNotNull("newer schema file must be backed up", backupPath)
        assertEquals(newerStore, File(backupPath!!).readText())
        assertEquals("original newer file stays intact until an explicit safe write", newerStore, file.readText())

        val createAttempt = loaded.createFrom("Blocked Older Write")
        assertTrue(createAttempt is TemplateOutcome.Error)
        assertEquals("PERSIST_FAILED", (createAttempt as TemplateOutcome.Error).code)
        assertEquals("older app must not overwrite newer schema", newerStore, file.readText())
        assertNull(loaded.userTemplates().firstOrNull { it.name == "Blocked Older Write" })
        dir.deleteRecursively()
    }

    @Test
    fun newerTemplateEntryIsBackedUpAndBlocksOlderAppOverwrite() {
        val dir = Files.createTempDirectory("fot-templates-newer-entry").toFile()
        val file = File(dir, "templates.json")
        val repo = ChartTemplateRepository(file) { 100L }
        val exported = (repo.exportTemplate("builtin.quant_flow") as TemplateOutcome.Ok).value.trim()
        val futureTemplate = exported.replaceFirst("\"schemaVersion\": 1", "\"schemaVersion\": 2")
        val storeJson = """{"schemaVersion":1,"defaultTemplateId":"builtin.clean_price_action","templates":[$futureTemplate]}"""
        file.writeText(storeJson)

        val loaded = ChartTemplateRepository(file) { 200L }
        assertNotNull(loaded.lastLoadWarning)
        assertTrue(loaded.lastLoadWarning!!.contains("newer schema", ignoreCase = true))
        val backupPath = loaded.lastBackupPath
        assertNotNull("future template entry must be backed up", backupPath)
        assertEquals(storeJson, File(backupPath!!).readText())

        val createAttempt = loaded.createFrom("Blocked Future Entry Write")
        assertTrue(createAttempt is TemplateOutcome.Error)
        assertEquals("PERSIST_FAILED", (createAttempt as TemplateOutcome.Error).code)
        assertEquals("file with future template entry must not be overwritten", storeJson, file.readText())
        dir.deleteRecursively()
    }

    @Test
    fun oversizedTemplateImportIsRejectedWithoutChangingTheLibrary() {
        val repo = ChartTemplateRepository(clock = { 100L })
        val exported = (repo.exportTemplate("builtin.quant_flow") as TemplateOutcome.Ok).value
        val before = repo.all()
        val oversized = " ".repeat(300_000) + exported
        val result = repo.importTemplate(oversized)
        assertTrue(result is TemplateOutcome.Error)
        assertEquals("IMPORT_TOO_LARGE", (result as TemplateOutcome.Error).code)
        assertEquals(before, repo.all())
    }

    @Test
    fun repositoryWriteFailureReturnsErrorAndRollsBackInMemoryState() {
        val dir = Files.createTempDirectory("fot-templates-writefail").toFile()
        val file = File(dir, "templates.json")
        val repo = ChartTemplateRepository(file) { 100L }
        val created = (repo.createFrom("Stable Layout", "Keep me") as TemplateOutcome.Ok).value
        val before = repo.find(created.id)!!
        val defaultBefore = repo.defaultTemplateId

        // Block the temporary file path with a non-empty directory so temp write fails deterministically.
        val tempBlocker = File(dir, "templates.json.tmp")
        assertTrue(tempBlocker.mkdirs())
        assertTrue(File(tempBlocker, "block").createNewFile())

        val renameAttempt = repo.rename(created.id, "Should Not Persist")
        assertTrue(renameAttempt is TemplateOutcome.Error)
        assertEquals("PERSIST_FAILED", (renameAttempt as TemplateOutcome.Error).code)
        assertEquals(before, repo.find(created.id))

        val deleteAttempt = repo.delete(created.id, confirmed = true)
        assertTrue(deleteAttempt is TemplateOutcome.Error)
        assertEquals("PERSIST_FAILED", (deleteAttempt as TemplateOutcome.Error).code)
        assertEquals(before, repo.find(created.id))

        val duplicateAttempt = repo.duplicate(created.id, "Duplicate Should Fail")
        assertTrue(duplicateAttempt is TemplateOutcome.Error)
        assertEquals(1, repo.userTemplates().size)
        assertEquals(before, repo.find(created.id))

        val defaultAttempt = repo.setDefault("builtin.quant_flow")
        assertTrue(defaultAttempt is TemplateOutcome.Error)
        assertEquals(defaultBefore, repo.defaultTemplateId)

        val restoreCount = repo.restoreDefaults()
        assertEquals(0, restoreCount)
        assertEquals(before, repo.find(created.id))

        val exportedJson = (repo.exportTemplate(created.id) as TemplateOutcome.Ok<String>).value
        val importAttempt = repo.importTemplate(exportedJson)
        assertTrue(importAttempt is TemplateOutcome.Error)
        assertEquals(1, repo.userTemplates().size)
        assertNotNull(repo.lastPersistWarning)
        tempBlocker.deleteRecursively()
        dir.deleteRecursively()
    }
}
