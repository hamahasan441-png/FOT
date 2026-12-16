package com.fot.app

import com.fot.core.autonomous.paper.PaperRiskPolicy
import com.fot.core.autonomous.paper.PaperTradingEngine
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class P22HardeningControllerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun pair(dir: java.io.File): Pair<TerminalController, AutonomousController> {
        val terminal = TerminalController(filesDir = dir, persist = true)
        return terminal to AutonomousController(filesDir = dir, terminal = terminal, persist = true)
    }

    @Test
    fun paperSessionRestoresAcrossRestartAndReportsSymbolTimeframeMismatch() {
        val dir = temp.newFolder()
        val (terminal, c) = pair(dir)
        c.startOrLoadPaperSession()
        val engine = c.paperEngine
        assertNotNull(engine)
        assertFalse(engine!!.riskPolicy.allowWarningEntries)
        assertEquals(PaperRiskPolicy.CURRENT_VERSION, engine.riskPolicy.version)
        var steps = 0
        while (c.paperEngine!!.snapshot().pendingEntry == null && steps < 120) {
            c.paperStep()
            steps++
        }
        val saved = c.paperEngine!!.snapshot()
        assertTrue("expected a pending simulated order within 120 bars", steps < 120)
        assertNotNull(saved.pendingEntry)
        assertTrue(saved.nextBarIndex > 0)

        // Restart with the same chart state restores the simulated session.
        val (terminal2, c2) = pair(dir)
        c2.startOrLoadPaperSession()
        assertNotNull(c2.paperEngine)
        assertEquals(saved.nextBarIndex, c2.paperEngine!!.nextBarIndex)
        assertEquals(saved.decisions.size, c2.paperEngine!!.decisionsSnapshot().size)
        assertNotNull(c2.paperEngine!!.snapshot().pendingEntry)
        assertTrue(c2.message.orEmpty().contains("Restored simulated paper session", ignoreCase = true))

        // Changing the chart symbol/timeframe must not silently restore a mismatched session.
        terminal2.updateActivePane(instrumentId = "XAUUSD", timeframeLabel = "4H")
        val (_, c3) = pair(dir)
        c3.startOrLoadPaperSession()
        assertNotNull(c3.paperEngine)
        assertEquals(0, c3.paperEngine!!.nextBarIndex)
        assertTrue(c3.message.orEmpty().contains("not", ignoreCase = true) && c3.message.orEmpty().contains("fresh", ignoreCase = true))
        assertTrue(c3.paperEngine!!.warnings.isEmpty())
        assertNotNull(terminal)
    }

    @Test
    fun paperSessionBindsActiveTemplateAndPreservesArchivePerSymbolTimeframe() {
        val dir = temp.newFolder()
        val (terminal, c) = pair(dir)
        assertTrue(terminal.applyTemplateById("builtin.ict_pro"))
        terminal.notifyTemplatesChanged()
        val template = terminal.templateById("builtin.ict_pro")!!
        val initialPane = terminal.state.activePane()
        c.startOrLoadPaperSession()
        val first = c.paperEngine!!
        assertEquals("builtin.ict_pro", first.snapshot().templateId)
        assertEquals("v${template.schemaVersion}", first.snapshot().templateVersion)
        assertTrue(first.riskPolicy.version == PaperRiskPolicy.CURRENT_VERSION)
        c.paperStep()
        val originalNextBar = c.paperEngine!!.nextBarIndex
        assertTrue(originalNextBar > 0)

        // Another symbol/timeframe gets its own fresh session and never overwrites the first archive.
        terminal.updateActivePane(instrumentId = "NAS100", timeframeLabel = "4H")
        val c2 = AutonomousController(filesDir = dir, terminal = terminal, persist = true)
        c2.startOrLoadPaperSession()
        assertNotNull(c2.paperEngine)
        assertEquals("NAS100", c2.paperEngine!!.snapshot().symbol)
        assertEquals(0, c2.paperEngine!!.nextBarIndex)
        assertEquals("builtin.ict_pro", c2.paperEngine!!.snapshot().templateId)
        c2.paperStep()
        val secondNextBar = c2.paperEngine!!.nextBarIndex
        assertTrue(secondNextBar > 0)

        // Returning to the first symbol/timeframe restores its original position/progress.
        terminal.updateActivePane(instrumentId = initialPane.instrumentId, timeframeLabel = initialPane.timeframeLabel)
        val c3 = AutonomousController(filesDir = dir, terminal = terminal, persist = true)
        c3.startOrLoadPaperSession()
        assertEquals(originalNextBar, c3.paperEngine!!.nextBarIndex)
        assertEquals("builtin.ict_pro", c3.paperEngine!!.snapshot().templateId)
        assertTrue(c3.message.orEmpty().contains("Restored simulated paper session", ignoreCase = true))
        assertTrue(dir.resolve("p2.2").listFiles().orEmpty().count { it.name.startsWith("paper_session_") && it.name != "paper_session.json" } >= 2)
    }

    @Test
    fun corruptPaperArchiveIsReportedAsWarningWithoutCrashingRestore() {
        val dir = temp.newFolder()
        val (_, c) = pair(dir)
        c.startOrLoadPaperSession()
        c.paperStep()
        val archive = dir.resolve("p2.2").listFiles().orEmpty().first { it.name.startsWith("paper_session_") && it.name != "paper_session.json" }
        archive.writeText("{not valid json")
        val c2 = AutonomousController(filesDir = dir, terminal = c.terminal, persist = true)
        c2.startOrLoadPaperSession()
        assertNotNull(c2.paperEngine)
        assertTrue(c2.message.orEmpty().contains("Paper session load warning", ignoreCase = true))
        assertTrue(c2.loadWarnings().any { it.contains("paper", ignoreCase = true) || it.isNotBlank() })
        assertEquals(0, c2.paperEngine!!.nextBarIndex)
    }

    @Test
    fun paperStartOrLoadSwitchesSessionWhenChartSymbolOrTimeframeChanges() {
        val dir = temp.newFolder()
        val (terminal, c) = pair(dir)
        c.startOrLoadPaperSession()
        c.paperStep()
        val firstNext = c.paperEngine!!.nextBarIndex
        assertEquals("EURUSD", c.paperEngine!!.snapshot().symbol)
        assertEquals("1H", c.paperEngine!!.snapshot().timeframeLabel)

        terminal.updateActivePane(instrumentId = "NAS100", timeframeLabel = "4H")
        c.startOrLoadPaperSession()
        assertEquals("NAS100", c.paperEngine!!.snapshot().symbol)
        assertEquals("4H", c.paperEngine!!.snapshot().timeframeLabel)
        assertTrue(c.message.orEmpty().contains("Switched", ignoreCase = true))
        c.paperStep()
        val secondNext = c.paperEngine!!.nextBarIndex

        terminal.updateActivePane(instrumentId = "EURUSD", timeframeLabel = "4H")
        c.startOrLoadPaperSession()
        assertEquals("EURUSD", c.paperEngine!!.snapshot().symbol)
        assertEquals("4H", c.paperEngine!!.snapshot().timeframeLabel)
        assertEquals(0, c.paperEngine!!.nextBarIndex)

        terminal.updateActivePane(instrumentId = "EURUSD", timeframeLabel = "1H")
        c.startOrLoadPaperSession()
        assertEquals("EURUSD", c.paperEngine!!.snapshot().symbol)
        assertEquals("1H", c.paperEngine!!.snapshot().timeframeLabel)
        assertEquals(firstNext, c.paperEngine!!.nextBarIndex)

        terminal.updateActivePane(instrumentId = "NAS100", timeframeLabel = "4H")
        c.startOrLoadPaperSession()
        assertEquals("NAS100", c.paperEngine!!.snapshot().symbol)
        assertEquals("4H", c.paperEngine!!.snapshot().timeframeLabel)
        assertEquals(secondNext, c.paperEngine!!.nextBarIndex)
    }

    @Test
    fun paperPersistenceFailureIsReportedAndResetDoesNotClaimSuccess() {
        val dir = temp.newFolder()
        val (_, c) = pair(dir)
        c.startOrLoadPaperSession()
        c.paperStep()
        val p22 = dir.resolve("p2.2")
        val archive = p22.listFiles().orEmpty().first { it.name.startsWith("paper_session_") && it.name != "paper_session.json" }
        val savedNext = c.paperEngine!!.nextBarIndex
        // Block the store's temporary file with a non-empty directory so persistence fails deterministically.
        val blocker = java.io.File(p22, archive.name + ".tmp")
        assertTrue(blocker.mkdirs())
        assertTrue(java.io.File(blocker, "block").createNewFile())

        c.paperStep()
        val afterFailedStep = c.paperEngine!!.nextBarIndex
        assertTrue(afterFailedStep > savedNext)
        val stepMessage = c.message.orEmpty()
        assertTrue("step message must not hide save failure: $stepMessage", stepMessage.contains("could not be saved", ignoreCase = true) || stepMessage.contains("not be saved", ignoreCase = true))
        assertTrue(c.loadWarnings().any { it.contains("could not be written", ignoreCase = true) || it.contains("not be saved", ignoreCase = true) })

        c.paperReset()
        assertEquals("failed reset must preserve the old in-memory session", afterFailedStep, c.paperEngine!!.nextBarIndex)
        assertTrue("failed reset must not claim success: ${c.message}", !c.message.orEmpty().contains("Reset simulated paper session."))
        assertTrue(c.message.orEmpty().contains("failed", ignoreCase = true) || c.message.orEmpty().contains("not be", ignoreCase = true))
        val persisted = com.fot.core.autonomous.paper.PaperTradingStore(archive).load()
        assertNull(persisted.warning)
        assertEquals(savedNext, persisted.snapshot!!.nextBarIndex)

        blocker.deleteRecursively()
        c.paperStep()
        assertEquals(afterFailedStep + 1, c.paperEngine!!.nextBarIndex)
        assertFalse(c.message.orEmpty().contains("could not be saved", ignoreCase = true))
    }

    @Test
    fun controllerPublishesUiStateOnMainThreadWhenCalledFromBackground() {
        val (_, c) = pair(temp.newFolder())
        var workerError: Throwable? = null
        val worker = Thread {
            try {
                c.seedHypotheses()
            } catch (t: Throwable) {
                workerError = t
            }
        }
        worker.start()
        worker.join(5_000)
        assertFalse(worker.isAlive)
        assertNull("background controller call failed: $workerError", workerError)
        assertNull("UI state must not be written directly from the background thread", c.message)
        ShadowLooper.idleMainLooper()
        assertNotNull(c.message)
        assertTrue(c.message.orEmpty().contains("Seeded"))
    }

    @Test
    fun orchestratorRunsFrozenHypothesisAndReportsActionErrors() {
        val (_, c) = pair(temp.newFolder())
        c.seedHypotheses()
        val original = c.orchestrator.hypothesisQueue().first()
        val altered = original.copy(
            researchQuestion = "Altered question after validation",
            plannedExperimentId = "exp-altered-after-validation",
        )
        val outcome = c.orchestrator.runHypothesis(altered, c.activeSeries(), nowMs = 1_797_292_800_000L)
        assertEquals(original.id, outcome.record.hypothesisId)
        assertTrue(outcome.record.experimentId.startsWith(original.plannedExperimentId))
        assertEquals(original, c.learningStore.hypothesis(original.id))
        assertFalse(outcome.record.experimentId.startsWith("exp-altered-after-validation"))

        c.reportActionError(IllegalStateException("simulated failure"))
        assertTrue(c.message.orEmpty().contains("Action failed"))
        assertTrue(c.message.orEmpty().contains("simulated failure"))
    }
}
