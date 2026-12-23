package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.knowledge.KnowledgeSubject
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.quant.pattern.KnownPattern
import com.fot.core.p23.qx.QxShapeResearch
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.Random

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class PatternUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    /** Random test prices. */
    private fun import(c: AutonomousController, bars: Int, name: String = "COIN", seed: Long = 4): String {
        val random = Random(seed)
        var price = 1_000.0
        val text = "timestamp,open,high,low,close,volume\n" + (0 until bars).joinToString("\n") { i ->
            val open = price
            var high = price
            var low = price
            repeat(12) { price += 0.4 * random.nextGaussian(); high = maxOf(high, price); low = minOf(low, price) }
            "${1_600_000_000_000L - 1_600_000_000_000L % 3_600_000L + i * 3_600_000L},$open,$high,$low,$price,${100 + random.nextInt(50)}"
        }
        val request = CsvImportRequest(instrument = name, assetClass = AssetClass.CRYPTO, venue = "T", source = "test",
            licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.H1, volumeSemantics = DatasetVolumeSemantics.EXCHANGE,
            isSynthetic = false, instrumentType = InstrumentType.SPOT)
        return (CsvDatasetImporter(c.datasetCatalog!!).import(text.byteInputStream(), request) as ImportResult.Success).manifest.datasetId
    }

    private fun open(bars: Int?, vararg others: String): AutonomousController {
        val dir = temp.newFolder()
        val c = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
        if (bars != null) c.selectDataset(DatasetSource.Catalog(import(c, bars)))
        others.forEachIndexed { i, name -> import(c, bars!!, name, 20L + i) }
        c.selectDestination(QuantDestination.DISCOVERY)
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        return c
    }

    private fun click(tag: String) = rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
    private fun waitFor(what: () -> Boolean) = rule.waitUntil(timeoutMillis = 30_000) { ShadowLooper.idleMainLooper(); what() }
    private fun shown(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun everyPatternSaysWhatWasMeasuredAndTheLastCaseIsDrawnOnTheChart() {
        val c = open(6_000)
        click("pattern_size_16")
        click("pattern_test")
        waitFor { shown("Trials counted on these prices") }
        val done = c.patterns.result!!.second
        assertEquals(16, done.study.size)
        waitFor { shown("${done.study.tested.size} patterns were tested.") }
        // A negative answer is knowledge too.
        assertTrue(c.p23Facade.memoryStore.all().any { it.strategyVersion == "pattern:named" && (it.subject == KnowledgeSubject.NEGATIVE) == done.study.held.isEmpty() })

        val triangle = done.study.tested.first { it.kind == KnownPattern.TRIANGLE }
        if (triangle !in done.study.held) click("pattern_triangle_row")
        for (name in listOf("Earlier part", "Later part", "Shifted copies as strong", "Costs need", "Move after 12 bars", "Comes", "Known")) assertTrue(name, shown(name))
        click("pattern_show_triangle")
        waitFor { c.terminal.drawingObjects(0).isNotEmpty() }
        val drawn = c.terminal.drawingObjects(0).single()
        assertEquals(DrawingTool.PATH, drawn.tool)
        assertEquals(triangle.last.event.points.map { done.study.markets.single().candles[it.bar].openTimeEpochMs to it.price }, drawn.anchors.map { it.timeMs to it.price })
        assertTrue(drawn.label, drawn.label.startsWith("Triangle, known "))
        // The chart moved to it.
        val pane = c.terminal.state.activePane()
        val bars = c.terminal.candlesFor(0, pane)
        val view = c.terminal.viewportFor(0, pane, bars.size)
        val seen = bars.subList(view.firstVisibleIndex, view.firstVisibleIndex + view.visibleCount).map { it.openTimeEpochMs }
        assertTrue(drawn.anchors.all { it.timeMs in seen } && done.study.markets.single().candles[triangle.last.event.knownAt].openTimeEpochMs in seen)
    }

    @Test
    fun aShapeWithoutANameIsShownWithItsFormAndItsLastPlaces() {
        val c = open(9_000)
        click("pattern_size_16")
        click("pattern_search")
        waitFor { c.patterns.shapes != null && c.patterns.working == null }
        rule.waitForIdle()
        val done = c.patterns.shapes!!.second
        assertEquals(16, done.size)
        assertTrue(shown(QxShapeResearch.answer(done).take(60)))
        assertTrue("random prices repeat shapes too", done.shapes.isNotEmpty())
        done.shapes.indices.forEach { rule.onNodeWithTag("shape_$it").assertExists() }
        rule.onNode(hasContentDescription("Form of Shape 1 of 16 bars")).assertExists()
        assertTrue(c.p23Facade.memoryStore.all().any { it.strategyVersion == "pattern:unnamed" })

        click("shape_show_0")
        waitFor { c.terminal.drawingObjects(0).isNotEmpty() }
        val series = done.series
        val drawn = c.terminal.drawingObjects(0)
        assertTrue(drawn.all { it.tool == DrawingTool.RECTANGLE && it.label.startsWith("Shape 1 of 16 bars") })
        val last = done.shapes[0].places.last()
        assertEquals(series.candles[last].openTimeEpochMs, drawn.maxOf { it.anchors.last().timeMs })
        // The chart moved to the last one.
        val pane = c.terminal.state.activePane()
        val bars = c.terminal.candlesFor(0, pane)
        val view = c.terminal.viewportFor(0, pane, bars.size)
        assertTrue(series.candles[last].openTimeEpochMs in bars.subList(view.firstVisibleIndex, view.firstVisibleIndex + view.visibleCount).map { it.openTimeEpochMs })
        // Pressed again, it draws nothing twice.
        click("shape_show_0")
        ShadowLooper.idleMainLooper()
        rule.waitForIdle()
        assertEquals(drawn.size, c.terminal.drawingObjects(0).size)
    }

    @Test
    fun allMarketsAreTestedTogetherAndACaseOpensTheMarketItCameFrom() {
        val c = open(4_000, "OTHER")
        waitFor { shown("Test them in 2 markets together") }
        click("pattern_test_all")
        waitFor { shown("Trials counted on these prices") }
        val study = c.patterns.result!!.second.study
        assertEquals(listOf("COIN", "OTHER"), study.markets.map { it.symbol })
        waitFor { shown("COIN, OTHER") && shown("patterns were tested in 2 markets together.") }

        val r = study.tested.first { it.last.market == 1 && it.markets.size == 2 }
        val tag = r.kind.name.lowercase()
        if (r !in study.held) click("pattern_${tag}_row")
        assertTrue(shown("of 2 markets"))
        click("pattern_show_$tag")
        waitFor { c.terminal.drawingObjects(0).isNotEmpty() }
        assertEquals("OTHER", c.terminal.symbolOf(c.terminal.state.activePane()))
        val drawn = c.terminal.drawingObjects(0).single()
        assertEquals("OTHER", drawn.symbol)
        assertEquals(study.markets[1].candles[r.last.event.points.first().bar].openTimeEpochMs, drawn.anchors.first().timeMs)
    }

    @Test
    fun aShortHistoryIsRefusedWithItsCount() {
        open(300)
        rule.onNodeWithTag("pattern_test_all").assertDoesNotExist()
        click("pattern_test")
        waitFor { shown("2000 closed bars, and 300 may be read") }
    }

    @Test
    fun withoutADatasetThereIsNothingToTest() {
        open(null)
        rule.onNodeWithTag("pattern_test").assertIsNotEnabled()
    }
}
