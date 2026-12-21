package com.fot.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.unit.dp
import com.fot.core.charts.drawing.DrawingAnchor
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.charts.drawing.EvidenceDetail
import com.fot.core.charts.drawing.EvidenceKind
import com.fot.core.charts.drawing.EvidenceResolution
import com.fot.core.charts.drawing.EvidenceResolver
import com.fot.core.charts.overlay.TradeOutcome
import com.fot.core.charts.overlay.TradeOverlay
import com.fot.core.charts.overlay.TradePoint
import com.fot.core.charts.overlay.TradeSide
import com.fot.core.charts.overlay.TradeSource
import com.fot.core.charts.template.ChartLayers
import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.designsystem.theme.FotTheme
import com.fot.feature.workspace.terminal.EvidenceHost
import com.fot.feature.workspace.terminal.FotChartPane
import com.fot.feature.workspace.terminal.PaperChartOverlay
import com.fot.feature.workspace.terminal.TerminalController
import com.fot.feature.workspace.terminal.TradeOverlayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** V5 C03: trade list ↔ chart bracket highlight, and annotation evidence (sheet on Compact, side panel on Expanded). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xhdpi")
class C03ResearchOverlaysUiTest {
    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    private fun controllerWithTrades(dir: File = temp.newFolder()): Pair<TerminalController, List<TradeOverlay>> {
        val c = TerminalController(filesDir = dir, persist = false)
        val pane = c.state.activePane()
        val candles = c.allCandles(pane)
        // Two paper trades from the (fake) paper engine output: one closed win and one open trade
        // spanning the right half of the default viewport.
        val closed = TradeOverlay(
            "paper-1", TradeSide.LONG, TradePoint(candles[160].openTimeEpochMs, candles[160].close), TradePoint(candles[170].openTimeEpochMs, candles[170].close),
            stop = candles[160].low, target = candles[160].high, outcome = TradeOutcome.WIN, rMultiple = 1.4, source = TradeSource.PAPER,
        )
        val open = TradeOverlay(
            "paper-2", TradeSide.SHORT, TradePoint(candles[180].openTimeEpochMs, candles[180].close), exit = null,
            stop = candles[180].high, target = candles[180].low, outcome = TradeOutcome.OPEN, source = TradeSource.PAPER,
        )
        c.paperOverlaySource = { _, _ -> PaperChartOverlay(position = null, openTrade = open, closedTrades = listOf(closed)) }
        if (!c.isLayerVisible(ChartLayers.STRATEGY_SIGNALS)) c.toggleLayer(ChartLayers.STRATEGY_SIGNALS)
        return c to listOf(closed, open)
    }

    @Test
    fun tradeListRowAndChartBracketHighlightEachOther() {
        val (c, trades) = controllerWithTrades()
        rule.setContent {
            FotTheme(appearance = FotAppearance.OBSIDIAN_DARK) {
                Column {
                    FotChartPane(c, 0, modifier = Modifier.fillMaxWidth().height(360.dp))
                    TradeOverlayList(c, c.tradeOverlays(c.state.activePane()))
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("terminal_trade_row_paper-1").assertIsNotSelected()

        // List → chart: the row is selected and the chart reads the selected trade.
        rule.onNodeWithTag("terminal_trade_row_paper-1").performClick()
        rule.runOnIdle { assertEquals("paper-1", c.selectedTradeId) }
        rule.onNodeWithTag("terminal_trade_row_paper-1").assertIsSelected()
        assertTrue(chartDescription().contains("Selected trade paper-1, long, Win"))

        // Chart → list: a tap on the right edge of the chart lands inside the open trade's bracket.
        rule.onNodeWithTag("terminal_chart_pane_0").performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 0.80f, height * 0.5f)) }
        rule.runOnIdle { assertEquals("paper-2", c.selectedTradeId) }
        rule.onNodeWithTag("terminal_trade_row_paper-2").assertIsSelected()
        rule.onNodeWithTag("terminal_trade_row_paper-1").assertIsNotSelected()
        assertTrue(chartDescription().contains("Selected trade paper-2, short, Open"))
        assertEquals(trades.map { it.tradeId }, c.tradeOverlays(c.state.activePane()).map { it.tradeId })
    }

    private fun chartDescription(): String =
        rule.onNodeWithTag("terminal_chart_pane_0").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].joinToString()

    private fun resolver(known: Set<String>) = EvidenceResolver { kind, id ->
        if (id in known) EvidenceDetail(kind, id, "Does London open sweep Asia range?", listOf("Status" to "COMPLETED")) else null
    }

    private fun addNote(c: TerminalController): String {
        val pane = c.state.activePane()
        val candle = c.allCandles(pane)[200]
        return c.addDrawing(0, DrawingTool.TEXT_ANNOTATION, listOf(DrawingAnchor(candle.openTimeEpochMs, candle.close)))!!.id
    }

    @Test
    fun annotationLinksThroughThePromptAndOpensEvidenceInASheetOnCompact() {
        val c = TerminalController(filesDir = temp.newFolder(), persist = false)
        c.evidenceResolver = resolver(setOf("run-7"))
        val id = addNote(c)
        // A reference that does not exist is refused at link time.
        assertTrue(c.linkEvidence(0, id, EvidenceKind.RUN_CARD, "run-404").orEmpty().startsWith(EvidenceResolution.REFERENCE_NOT_FOUND))

        rule.setContent { FotTheme(appearance = FotAppearance.OBSIDIAN_DARK) { EvidenceHost(c, Modifier.fillMaxWidth().height(600.dp)) { m -> FotChartPane(c, 0, m) } } }
        rule.runOnIdle { c.evidenceLinkDrawingId = id }
        rule.onNodeWithTag("evidence_link_prompt").assertExists()
        rule.onNodeWithTag("evidence_link_kind_RUN_CARD").performClick()
        rule.onNodeWithTag("evidence_link_id").performTextReplacement("run-7")
        rule.onNodeWithTag("evidence_link_confirm").performClick()
        rule.runOnIdle {
            val ref = c.drawingById(0, id)?.evidenceRef
            assertNotNull(ref)
            assertEquals(EvidenceKind.RUN_CARD, ref!!.kind)
            assertEquals("run-7", ref.id)
            assertEquals(c.datasetIdFor(c.state.activePane()), ref.datasetId)
            assertTrue(ref.datasetFingerprint.orEmpty().startsWith("fp2:"))
            assertNull(c.evidenceLinkDrawingId)
        }
        rule.onNodeWithTag("evidence_link_prompt").assertDoesNotExist()

        rule.runOnIdle { c.openEvidence(0, id) }
        rule.onNodeWithTag("evidence_sheet").assertExists()
        rule.onNodeWithTag("evidence_title", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("evidence_side_panel").assertDoesNotExist()
        rule.onNodeWithTag("evidence_close", useUnmergedTree = true).performClick()
        rule.runOnIdle { assertNull(c.evidenceOpen) }

        // The research item disappears: the note stays and the sheet says "Reference not found".
        rule.runOnIdle {
            c.evidenceResolver = EvidenceResolver.NONE
            c.openEvidence(0, id)
        }
        rule.onNodeWithTag("evidence_not_found", useUnmergedTree = true).assertExists()
        assertNotNull(c.drawingById(0, id)?.evidenceRef)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun evidenceOpensInASidePanelOnExpanded() {
        val c = TerminalController(filesDir = temp.newFolder(), persist = false)
        c.evidenceResolver = resolver(setOf("exp-3"))
        val id = addNote(c)
        assertNull(c.linkEvidence(0, id, EvidenceKind.EXPERIMENT, "exp-3"))
        rule.setContent { FotTheme(appearance = FotAppearance.OBSIDIAN_DARK) { EvidenceHost(c, Modifier.fillMaxWidth().height(600.dp)) { m -> FotChartPane(c, 0, m) } } }
        rule.runOnIdle { c.openEvidence(0, id) }
        rule.onNodeWithTag("evidence_side_panel").assertExists()
        rule.onNodeWithTag("evidence_sheet").assertDoesNotExist()
        rule.onNodeWithTag("evidence_title", useUnmergedTree = true).assertExists()
    }

    @Test
    fun evidenceLinkPersistsAcrossRestartAndFlagsAChangedDataset() {
        val dir = temp.newFolder()
        val c = TerminalController(filesDir = dir, persist = true)
        c.evidenceResolver = resolver(setOf("kl-1"))
        val id = addNote(c)
        assertNull(c.linkEvidence(0, id, EvidenceKind.LEDGER_CLAIM, "kl-1"))

        val reopened = TerminalController(filesDir = dir, persist = true)
        reopened.evidenceResolver = resolver(setOf("kl-1"))
        val ref = reopened.drawingById(0, id)?.evidenceRef
        assertEquals(EvidenceKind.LEDGER_CLAIM, ref?.kind)
        val same = reopened.openEvidence(0, id) as EvidenceResolution.Found
        assertTrue("same dataset is not flagged", !same.datasetChanged)

        // Simulate a re-imported dataset: the stored fingerprint no longer matches the series.
        val editor = reopened.editor(0)
        editor.setEvidence(id, ref!!.copy(datasetFingerprint = "fp2:reimported"))
        val changed = reopened.openEvidence(0, id) as EvidenceResolution.Found
        assertTrue(changed.datasetChanged)
        assertEquals(EvidenceResolution.DATASET_CHANGED, changed.notice)
    }
}
