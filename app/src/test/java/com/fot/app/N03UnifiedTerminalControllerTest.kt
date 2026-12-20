package com.fot.app

import com.fot.core.p23.quant.InstitutionalWorkspace
import com.fot.feature.autonomous.InstitutionalTerminalController
import com.fot.feature.autonomous.UnifiedTerminalWorkspace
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
import java.io.File
import java.util.Properties

/** V5 N03: unified workspace state, persisted-format compatibility and the corrupt-file notice. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class N03UnifiedTerminalControllerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun controller(dir: File, terminal: TerminalController = TerminalController(filesDir = dir, persist = false)) =
        InstitutionalTerminalController(filesDir = dir, terminal = terminal, persist = true)

    private fun store(dir: File) = File(dir, "p2_3_1/institutional_terminal.properties")

    private fun writeStore(dir: File, text: String) {
        store(dir).parentFile!!.mkdirs()
        store(dir).writeText(text)
    }

    // V5 N05: saved settings are read back from the layout store's `institutional` section (a fresh instance
    // reads disk); the legacy file written by writeStore() is imported once and kept as `.migrated-bak`.
    private fun readStore(dir: File) = Properties().apply {
        com.fot.core.model.layout.LayoutStore(com.fot.core.model.layout.LayoutStore.fileIn(dir))
            .section(InstitutionalTerminalController.LAYOUT_OWNER)!!.forEach { (k, v) -> setProperty(k, v) }
    }

    /** The exact key set P2.3.1 (schema 1) writes, as a fixture of the current format. */
    private val v1Fixture = """
        #FOT P2.3.1 institutional terminal preferences (own file; existing configs untouched)
        schemaVersion=1
        workspace=FOOTPRINT
        templateId=adaptive-dual-hvn-big-trade-pro-crypto-conservative
        rightPanelWidthDp=352.0
        rightPanelCollapsed=true
        overlay.footprint.enabled=false
        overlay.footprint.opacity=0.42
        overlay.footprint.colorHex=#2BB673
        overlay.footprint.thicknessDp=2.5
        overlay.footprint.presetId=custom
        presetNames=desk-a
        preset.desk-a.ids=footprint
        preset.desk-a.footprint.enabled=true
        preset.desk-a.footprint.opacity=0.5
        preset.desk-a.footprint.colorHex=#D4AF37
        preset.desk-a.footprint.thicknessDp=1.5
        preset.desk-a.footprint.presetId=custom
        paperTicketCount=1
        ticket.0.id=PAPER-1-abcdef12
        ticket.0.symbol=EURUSD
        ticket.0.side=BUY
        ticket.0.entry=1.08
        ticket.0.stop=1.07
        ticket.0.target=1.10
        ticket.0.qty=1000
        ticket.0.decisionId=abcdef1234
        ticket.0.openedAtMs=1700000000000
    """.trimIndent()

    @Test
    fun aSchemaOneFileLoadsUnchangedAndMigratesToSchemaTwoOnTheNextSave() {
        val dir = temp.newFolder()
        writeStore(dir, v1Fixture)
        val c = controller(dir)
        assertNull("a valid v1 file loads without a notice", c.loadNotice)
        assertEquals(InstitutionalWorkspace.FOOTPRINT, c.workspace)
        assertEquals("adaptive-dual-hvn-big-trade-pro-crypto-conservative", c.templateId)
        assertEquals(352f, c.rightPanelWidthDp, 0.001f)
        assertTrue(c.rightPanelCollapsed)
        val footprint = c.overlays.first { it.layerId == "footprint" }
        assertFalse(footprint.enabled)
        assertEquals(0.42f, footprint.opacity, 0.0001f)
        assertEquals("#2BB673", footprint.colorHex)
        assertEquals(listOf("desk-a"), c.presetNames())
        assertEquals(listOf("PAPER-1-abcdef12"), c.paperTickets.map { it.id })
        assertFalse(c.paperTickets.single().brokerSent)
        // Migration: v1 had no unified key, so the terminal keeps its pre-N03 landing (Advanced Chart).
        assertEquals(UnifiedTerminalWorkspace.ADVANCED_CHART, c.unifiedWorkspace)

        c.selectUnifiedWorkspace(UnifiedTerminalWorkspace.BIG_TRADE)
        val saved = readStore(dir)
        // V5 N05: the current schema is 3 (adds `flowPane.<layerId>`); a v1 file still migrates on the next save.
        assertEquals(InstitutionalTerminalController.SCHEMA_VERSION.toString(), saved.getProperty("schemaVersion"))
        assertEquals("3", saved.getProperty("schemaVersion"))
        assertEquals("BIG_TRADE", saved.getProperty("unifiedWorkspace"))
        assertEquals("BIG_TRADE", saved.getProperty("workspace"))
        // Every v1 key except the two that changed is written back unchanged.
        val v1 = Properties().apply { load(v1Fixture.reader()) }
        for (key in v1.stringPropertyNames() - setOf("schemaVersion", "workspace")) {
            assertEquals(key, v1.getProperty(key).toDoubleOrNull() ?: v1.getProperty(key), saved.getProperty(key).toDoubleOrNull() ?: saved.getProperty(key))
        }
    }

    @Test
    fun theActiveUnifiedWorkspacePersistsAcrossControllerInstances() {
        val dir = temp.newFolder()
        controller(dir).selectUnifiedWorkspace(UnifiedTerminalWorkspace.DUAL_HVN)
        val reloaded = controller(dir)
        assertEquals(UnifiedTerminalWorkspace.DUAL_HVN, reloaded.unifiedWorkspace)
        assertEquals("Dual HVN uses the Volume Profile analytics", InstitutionalWorkspace.VOLUME_PROFILE, reloaded.workspace)
        assertNull(reloaded.loadNotice)

        reloaded.selectUnifiedWorkspace(UnifiedTerminalWorkspace.ADVANCED_CHART)
        assertEquals("Advanced Chart keeps the last analytics workspace", InstitutionalWorkspace.VOLUME_PROFILE, reloaded.workspace)
        assertEquals(UnifiedTerminalWorkspace.ADVANCED_CHART, controller(dir).unifiedWorkspace)
    }

    @Test
    fun anInstitutionalSelectionIsAlsoTheUnifiedSelection() {
        val c = controller(temp.newFolder())
        c.selectWorkspace(InstitutionalWorkspace.LIQUIDITY)
        assertEquals(UnifiedTerminalWorkspace.LIQUIDITY, c.unifiedWorkspace)
        c.selectUnifiedWorkspace(UnifiedTerminalWorkspace.DUAL_HVN)
        c.selectWorkspace(InstitutionalWorkspace.VOLUME_PROFILE)
        assertEquals("Dual HVN already maps to Volume Profile", UnifiedTerminalWorkspace.DUAL_HVN, c.unifiedWorkspace)
        UnifiedTerminalWorkspace.entries.forEach { ws ->
            c.selectUnifiedWorkspace(ws)
            ws.institutional?.let { assertEquals(ws.name, it, c.workspace) }
        }
    }

    @Test
    fun invalidSavedValuesFallBackToDefaultsWithANotice() {
        val dir = temp.newFolder()
        writeStore(
            dir,
            """
            schemaVersion=2
            workspace=NOT_A_WORKSPACE
            unifiedWorkspace=NOPE
            rightPanelWidthDp=wide
            overlay.footprint.enabled=true
            overlay.footprint.colorHex=red
            overlay.footprint.opacity=NaN
            """.trimIndent(),
        )
        val c = controller(dir)
        assertEquals(InstitutionalWorkspace.TRADING_FOCUS, c.workspace)
        assertEquals(UnifiedTerminalWorkspace.DEFAULT, c.unifiedWorkspace)
        assertEquals(316f, c.rightPanelWidthDp, 0.001f)
        val footprint = c.overlays.first { it.layerId == "footprint" }
        assertTrue(Regex("^#[0-9A-Fa-f]{6}$").matches(footprint.colorHex))
        assertTrue(footprint.opacity in 0f..1f)
        val notice = assertNotNullNotice(c)
        assertTrue(notice, notice.startsWith("5 saved terminal setting(s) were invalid and reset to defaults"))
        assertTrue(notice, "workspace" in notice)
        c.dismissLoadNotice()
        assertNull(c.loadNotice)
    }

    @Test
    fun anUnreadableFileUsesDefaultsWithANoticeAndIsReplacedOnTheNextSave() {
        val dir = temp.newFolder()
        // A malformed \u escape makes Properties.load throw.
        writeStore(dir, "schemaVersion=2\nworkspace=FOOTPRINT\nunifiedWorkspace=\\uZZZZ\n")
        val c = controller(dir)
        assertEquals("nothing of an unreadable file is half-applied", InstitutionalWorkspace.TRADING_FOCUS, c.workspace)
        assertEquals(UnifiedTerminalWorkspace.DEFAULT, c.unifiedWorkspace)
        assertTrue(assertNotNullNotice(c).startsWith("Terminal preferences could not be read"))
        c.selectUnifiedWorkspace(UnifiedTerminalWorkspace.REPLAY)
        assertEquals("REPLAY", readStore(dir).getProperty("unifiedWorkspace"))
        assertNull(controller(dir).loadNotice)
    }

    @Test
    fun anUnknownSchemaVersionReadsKnownKeysAndSaysSo() {
        val dir = temp.newFolder()
        writeStore(dir, "schemaVersion=9\nworkspace=ORDER_FLOW\nunifiedWorkspace=ORDER_FLOW\n")
        val c = controller(dir)
        assertEquals(UnifiedTerminalWorkspace.ORDER_FLOW, c.unifiedWorkspace)
        assertTrue(assertNotNullNotice(c).contains("unknown version (9)"))
    }

    @Test
    fun switchingWorkspaceDuringReplayKeepsTheReplayPosition() {
        val dir = temp.newFolder()
        val terminal = TerminalController(filesDir = dir, persist = false)
        val c = controller(dir, terminal)
        terminal.toggleReplay()
        terminal.stepReplay(-5)
        val index = terminal.state.replayIndex
        assertNotNull("replay is active", index)
        UnifiedTerminalWorkspace.entries.forEach { c.selectUnifiedWorkspace(it) }
        assertEquals(index, terminal.state.replayIndex)
    }

    private fun assertNotNullNotice(c: InstitutionalTerminalController): String {
        assertNotNull("expected a load notice", c.loadNotice)
        return c.loadNotice!!
    }
}
