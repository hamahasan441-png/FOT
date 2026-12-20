package com.fot.app

import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.Timeframe
import com.fot.core.model.layout.LayoutStore
import com.fot.feature.autonomous.InstitutionalTerminalController
import com.fot.feature.autonomous.UnifiedTerminalWorkspace
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.After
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
import java.io.File

/**
 * V5 N05: the Trade group's full state survives process death through the layout store, and the
 * two legacy files are imported once with preset parity and kept as backups.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class N05LayoutMigrationTest {
    @get:Rule
    val temp = TemporaryFolder()

    @After
    fun dropStores() = LayoutStore.dropSharedInstances()

    private class App(dir: File) {
        val store = LayoutStore.shared(LayoutStore.fileIn(dir))
        val terminal = TerminalController(filesDir = dir, layoutStore = store)
        val institutional = InstitutionalTerminalController(filesDir = dir, terminal = terminal, layoutStore = store)
    }

    /** Process death: nothing in memory survives; the next launch reads disk. */
    private fun relaunch(dir: File): App {
        LayoutStore.dropSharedInstances()
        return App(dir)
    }

    @Test
    fun theTradeGroupRestoresWorkspaceInstrumentTimeframePanelsAndReplay() {
        val dir = temp.newFolder()
        val a = App(dir)
        val instrument = SyntheticFixtures.instruments.first { it != SyntheticFixtures.defaultInstrument }
        a.terminal.updateActivePane(instrumentId = instrument.id.value, timeframeLabel = Timeframe.M15.label)
        a.terminal.updateWorkspace { it.copy(leftCollapsed = false, leftWidthDp = 300, rightWidthDp = 400) }
        a.terminal.toggleReplay()
        a.terminal.stepReplay(-7)
        val replay = a.terminal.state.replayIndex
        assertNotNull(replay)
        a.institutional.selectUnifiedWorkspace(UnifiedTerminalWorkspace.FOOTPRINT)
        a.institutional.updateRightPanelWidthDp(352f)
        a.institutional.resizeFlowPane("delta", 0.04f)
        val flow = a.institutional.flowPaneFractions

        val b = relaunch(dir)
        assertTrue("a new instance read disk", b.store !== a.store)
        assertEquals(instrument.id.value, b.terminal.state.activePane().instrumentId)
        assertEquals(Timeframe.M15.label, b.terminal.state.activePane().timeframeLabel)
        assertEquals(replay, b.terminal.state.replayIndex)
        assertEquals(300, b.terminal.workspace.leftWidthDp)
        assertEquals(400, b.terminal.workspace.rightWidthDp)
        assertFalse(b.terminal.workspace.leftCollapsed)
        assertEquals(UnifiedTerminalWorkspace.FOOTPRINT, b.institutional.unifiedWorkspace)
        assertEquals(352f, b.institutional.rightPanelWidthDp, 0.01f)
        assertEquals("C02 flow pane heights now persist", flow, b.institutional.flowPaneFractions)
        assertNull(b.institutional.loadNotice)
        assertNull(b.terminal.sessionWarning)
    }

    @Test
    fun theInstitutionalPropertiesFileMigratesOnceWithPresetParity() {
        val dir = temp.newFolder()
        val legacy = File(dir, "p2_3_1/institutional_terminal.properties")
        legacy.parentFile!!.mkdirs()
        val presets = listOf("desk-a", "desk-b", "night")
        legacy.writeText(
            buildString {
                appendLine("schemaVersion=2")
                appendLine("workspace=LIQUIDITY")
                appendLine("unifiedWorkspace=LIQUIDITY")
                appendLine("presetNames=" + presets.joinToString("\u001F"))
                presets.forEach { p ->
                    appendLine("preset.$p.ids=footprint")
                    appendLine("preset.$p.footprint.enabled=true")
                    appendLine("preset.$p.footprint.opacity=0.5")
                    appendLine("preset.$p.footprint.colorHex=#D4AF37")
                    appendLine("preset.$p.footprint.thicknessDp=1.5")
                    appendLine("preset.$p.footprint.presetId=custom")
                }
            },
        )
        val legacyText = legacy.readText()

        val a = App(dir)
        assertEquals(presets.sorted(), a.institutional.presetNames())
        assertEquals(UnifiedTerminalWorkspace.LIQUIDITY, a.institutional.unifiedWorkspace)
        val m = a.store.migrations().single { it.section == InstitutionalTerminalController.LAYOUT_OWNER }
        assertEquals("preset count parity is logged", presets.size, m.presets)
        assertFalse(legacy.exists())
        assertEquals("the old file is kept byte for byte", legacyText, File(legacy.parentFile, m.backup).readText())

        val b = relaunch(dir)
        assertEquals(presets.sorted(), b.institutional.presetNames())
        assertEquals("imported once", 1, b.store.migrations().count { it.section == InstitutionalTerminalController.LAYOUT_OWNER })
    }

    @Test
    fun theTerminalSessionFileMigratesOnceAndIsKeptAsABackup() {
        val dir = temp.newFolder()
        // P2.1 behaviour (no layout store) writes terminal_session.json.
        TerminalController(filesDir = dir, layoutStore = null).updateActivePane(instrumentId = "XAUUSD", timeframeLabel = Timeframe.H4.label)
        val legacy = File(dir, "terminal_session.json")
        assertTrue(legacy.isFile)

        val a = App(dir)
        assertEquals("XAUUSD", a.terminal.state.activePane().instrumentId)
        assertEquals(Timeframe.H4.label, a.terminal.state.activePane().timeframeLabel)
        assertFalse(legacy.exists())
        assertTrue(File(dir, "terminal_session.json" + LayoutStore.MIGRATED_SUFFIX).isFile)
        assertEquals(1, a.store.migrations().count { it.section == "terminal" })
        assertEquals("XAUUSD", relaunch(dir).terminal.state.activePane().instrumentId)
    }

    @Test
    fun aMissingInstrumentFallsBackToTheDefaultWithAWarning() {
        val dir = temp.newFolder()
        TerminalController(filesDir = dir, layoutStore = null).updateActivePane(instrumentId = "XAUUSD")
        val legacy = File(dir, "terminal_session.json")
        legacy.writeText(legacy.readText().replace("\"instrumentId\":\"XAUUSD\"", "\"instrumentId\":\"DELISTED1\""))
        val a = App(dir)
        assertEquals(SyntheticFixtures.defaultInstrument.id.value, a.terminal.state.activePane().instrumentId)
        assertTrue(a.terminal.sessionWarning!!.contains("DELISTED1"))
    }

    @Test
    fun panelWidthsFromADamagedOrLargerLayoutAreClamped() {
        val dir = temp.newFolder()
        App(dir).terminal.updateWorkspace { it.copy(leftWidthDp = 5000, rightWidthDp = 1) }
        val b = relaunch(dir)
        assertTrue(b.terminal.workspace.leftWidthDp <= 420)
        assertTrue(b.terminal.workspace.rightWidthDp >= 160)
    }

    @Test
    fun resetLayoutKeepsPresetsTicketsInstrumentAndTimeframe() {
        val dir = temp.newFolder()
        val a = App(dir)
        a.terminal.updateActivePane(instrumentId = "XAUUSD", timeframeLabel = Timeframe.M5.label)
        a.institutional.selectUnifiedWorkspace(UnifiedTerminalWorkspace.BIG_TRADE)
        a.institutional.updateRightPanelWidthDp(400f)
        assertTrue(a.institutional.savePreset("keep-me"))
        assertEquals(2, a.store.resetGroup("TRADE"))
        assertEquals(UnifiedTerminalWorkspace.DEFAULT, a.institutional.unifiedWorkspace)
        assertEquals(316f, a.institutional.rightPanelWidthDp, 0.01f)
        assertEquals(listOf("keep-me"), a.institutional.presetNames())
        assertEquals("XAUUSD", a.terminal.state.activePane().instrumentId)
        assertEquals(Timeframe.M5.label, a.terminal.state.activePane().timeframeLabel)
        assertEquals("the reset is persisted", UnifiedTerminalWorkspace.DEFAULT, relaunch(dir).institutional.unifiedWorkspace)
    }

    @Test
    fun coldStartCostOfTheStoreIsMeasured() {
        // V5 N05 acceptance 3: JVM-only measurement (G02 on a device is not runnable here); reported in N05_EVIDENCE.
        val dir = temp.newFolder()
        val a = App(dir)
        repeat(LayoutStore.MAX_LAYOUTS_PER_GROUP) { i -> a.store.saveLayout("TRADE", "Layout $i", overwrite = false) }
        val bytes = LayoutStore.fileIn(dir).length()
        val runs = (1..5).map {
            LayoutStore.dropSharedInstances()
            val t0 = System.nanoTime()
            LayoutStore.shared(LayoutStore.fileIn(dir)).layouts("TRADE")
            (System.nanoTime() - t0) / 1_000_000.0
        }
        println("N05 cold-start: store=${bytes}B layouts=${LayoutStore.MAX_LAYOUTS_PER_GROUP} loadMs=${runs.joinToString { "%.2f".format(it) }}")
        assertTrue("store load stays well under a frame budget multiple: $runs", runs.drop(1).all { it < 250.0 })
    }
}

/** V5 N05: a layout saved on a wide window, opened on a narrower one, keeps the chart usable. */
class N05SidePanelFitTest {
    @Test
    fun widthsThatFitAreUnchangedAndOthersShrinkInProportion() {
        val fit = com.fot.feature.workspace.terminal.fitSidePanels(availableDp = 1280, leftDp = 300, rightDp = 400)
        assertEquals(300 to 400, fit)
        val (l, r) = com.fot.feature.workspace.terminal.fitSidePanels(availableDp = 700, leftDp = 300, rightDp = 400)
        assertEquals(700 - com.fot.feature.workspace.terminal.CHART_MIN_DP, l + r)
        assertTrue(l in 1 until 300 && r in 1 until 400)
        assertEquals("proportional", 300.0 / 700, l.toDouble() / (l + r), 0.01)
        assertEquals(0 to 0, com.fot.feature.workspace.terminal.fitSidePanels(availableDp = 200, leftDp = 300, rightDp = 400))
        assertEquals(0 to 0, com.fot.feature.workspace.terminal.fitSidePanels(availableDp = 200, leftDp = 0, rightDp = 0))
    }
}
