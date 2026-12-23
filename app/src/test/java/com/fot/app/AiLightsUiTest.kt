package com.fot.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.charts.activity.ActivityEnd
import com.fot.core.charts.activity.ActivityKind
import com.fot.core.charts.activity.ActivityStep
import com.fot.core.charts.activity.ChartActivity
import com.fot.core.charts.activity.StepState
import com.fot.core.charts.drawing.DrawingAnchor
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.theme.FotWindowClassProvider
import com.fot.feature.workspace.terminal.ChartNews
import com.fot.feature.workspace.terminal.ChartTerminalScreen
import com.fot.feature.workspace.terminal.DrawingToolMenu
import com.fot.feature.workspace.terminal.LocalOpenMasterAi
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
import org.robolectric.annotation.GraphicsMode

/** The steps of Master AI on the chart, the light that draws, and the tools (V5-DEC-09, `06 §11`). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class AiLightsUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private var work: ChartActivity? by mutableStateOf(null)
    private var opened = 0

    private fun terminal(still: Boolean = false): TerminalController {
        val c = TerminalController(filesDir = temp.newFolder(), persist = false)
        c.activity = { work }
        rule.setContent {
            FotTheme { FotWindowClassProvider(reduceMotionPreference = still) { CompositionLocalProvider(LocalOpenMasterAi provides { opened++ }) { ChartTerminalScreen(controller = c) } } }
        }
        rule.waitForIdle()
        return c
    }

    private fun after(ms: Long) { rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }
    private fun step(i: Int, kind: ActivityKind, text: String, state: StepState) = ActivityStep("E$i", kind, text, state)
    private fun says(text: String) = rule.onNodeWithTag("chart_ai_step", useUnmergedTree = true).assertTextEquals(text)

    @Test
    fun theChartNamesEveryStepAndLeadsToMasterAi() {
        val c = terminal()
        rule.onNodeWithTag("chart_ai_stage").assertDoesNotExist()
        fun chart() = Triple(rule.onNodeWithTag("terminal_chart_pane_0").fetchSemanticsNode().config[SemanticsProperties.ContentDescription], c.candlesFor(0), c.viewportFor(0, c.state.activePane(), c.candlesFor(0).size))
        val before = chart()

        work = ChartActivity("t", listOf(step(1, ActivityKind.THINK, "Thinks about the next step", StepState.RUNS)))
        after(600)
        says("Thinks about the next step")
        rule.onNode(hasTestTag("chart_ai_stage").and(hasContentDescription("Master AI. Thinks about the next step. Step 1"))).assertExists()

        // Every kind of step has a light of its own, and none of them stops the chart.
        val steps = listOf(step(1, ActivityKind.THINK, "Thinks about the next step", StepState.DONE)) + ActivityKind.entries.drop(1).mapIndexed { i, kind -> step(i + 2, kind, "Step of ${kind.name}", StepState.DONE) }
        val seen = mutableSetOf<String>()
        // While one text goes and the next one comes, both are there.
        fun texts() = rule.onAllNodesWithTag("chart_ai_step", useUnmergedTree = true).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].single().text }
        rule.mainClock.autoAdvance = false
        work = ChartActivity("t", steps.dropLast(1) + steps.last().copy(state = StepState.RUNS))
        repeat(90) { rule.mainClock.advanceTimeBy(100); seen += texts() }
        assertTrue("not shown: " + (steps.map { it.text } - seen), seen.containsAll(steps.map { it.text }))
        assertEquals("lights change neither the prices nor what is said about them", before, chart())

        rule.onNodeWithTag("chart_ai_stage").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, opened)

        // The last step can run for minutes, and the end is said all the same.
        rule.mainClock.advanceTimeBy(60_000)
        assertEquals(listOf(steps.last().text), texts())
        work = ChartActivity("t", steps, ActivityEnd.DONE, ending = "Master AI has an answer")
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1_000)
        assertEquals(listOf("Master AI has an answer"), texts())
        rule.mainClock.autoAdvance = true
        after(6_000)
        rule.onNodeWithTag("chart_ai_stage").assertDoesNotExist()
        rule.onNodeWithTag("terminal_chart_pane_0").assertExists()
    }

    @Test
    fun aFailedStepAndAnotherChartAreNamed() {
        terminal()
        work = ChartActivity("t", listOf(step(1, ActivityKind.READ, "Reads earlier bars", StepState.FAILED), step(2, ActivityKind.THINK, "Thinks about the next step", StepState.RUNS)), onThisChart = false, market = "ETHUSDT 4H")
        after(5_000)
        rule.onNode(hasTestTag("chart_ai_stage").and(hasContentDescription("Thinks about the next step. Step 2. ETHUSDT 4H", substring = true))).assertExists()
        // Work that had ended before the chart opened is not played again.
        work = ChartActivity("old", listOf(step(1, ActivityKind.READ, "Reads earlier bars", StepState.DONE)), ActivityEnd.DONE, ending = "Master AI has an answer")
        after(5_000)
        rule.onNodeWithTag("chart_ai_stage").assertDoesNotExist()
    }

    @Test
    fun withoutMovementTheStepsAreTheSameWords() {
        val c = terminal(still = true)
        work = ChartActivity("t", listOf(step(1, ActivityKind.LEVELS, "Looks for liquidity", StepState.RUNS)))
        after(100)
        says("Looks for liquidity")
        val d = c.addDrawing(0, DrawingTool.TRENDLINE, line(c))
        assertNotNull(d)
        rule.waitForIdle()
        assertFalse("a drawing stands at once", d!!.id in c.news)
    }

    private fun line(c: TerminalController) = c.candlesFor(0).let { bars -> listOf(DrawingAnchor(bars[bars.size - 40].openTimeEpochMs, bars[bars.size - 40].low), DrawingAnchor(bars.last().openTimeEpochMs, bars.last().high)) }

    @Test
    fun theLightDrawsANewDrawingOnceAndNeverAStoredOne() {
        val c = terminal()
        assertTrue(c.drawingObjects(0).none { it.id in c.news })
        val d = c.addDrawing(0, DrawingTool.TRENDLINE, line(c))!!
        assertTrue("the light has it to draw", d.id in c.news)
        after(4_000)
        assertFalse("it is drawn", d.id in c.news)
        assertEquals("the drawing itself never changed", d, c.drawingObjects(0).single())

        c.selectDrawing(0, d.id)
        c.deleteSelectedDrawing(0)
        assertEquals(listOf(d), c.news.gone)
        after(4_000)
        assertTrue(c.news.gone.isEmpty() && c.drawingObjects(0).isEmpty())
        // An undo brings back something that the owner knows, so no light draws it again.
        assertTrue(c.undoDrawing(0))
        assertFalse(d.id in c.news)

        // The first look of the app hides the layer of indicators. Who adds one sees it.
        assertFalse(c.isLayerVisible("indicators"))
        c.addIndicator("ema")
        assertTrue(c.isLayerVisible("indicators"))
        assertTrue(ChartNews.indicator(0, "ema") in c.news)
        after(4_000)
        assertFalse(ChartNews.indicator(0, "ema") in c.news)
    }

    @Test
    fun everyDrawingToolIsATileThatCanBeChosenAndPutAway() {
        val c = terminal()
        rule.onNodeWithTag("terminal_draw_toggle").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        for (tool in DrawingTool.entries) {
            val tile = rule.onNodeWithTag("terminal_drawing_tool_${tool.name}")
            tile.assert(hasContentDescription(tool.label)).assertIsNotSelected()
            tile.performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
            rule.waitForIdle()
            assertEquals(tool.name, c.state.activeDrawingTool)
            tile.assertIsSelected()
            val size = tile.fetchSemanticsNode().size
            val least = 48 * rule.density.density
            assertTrue("${tool.name}: $size", size.width >= least && size.height >= least)
        }
        rule.onNodeWithTag("terminal_drawing_tool_${DrawingTool.entries.last().name}").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertNull(c.state.activeDrawingTool)
    }

    @Test
    fun theMenuOfTheOtherChartsHasEveryToolToo() {
        val c = TerminalController(filesDir = temp.newFolder(), persist = false)
        var open by mutableStateOf(true)
        rule.setContent { FotTheme { DrawingToolMenu(c, open) { open = false } } }
        rule.waitForIdle()
        for (tool in DrawingTool.entries) rule.onNodeWithTag("chart_draw_${tool.name}").assert(hasContentDescription(tool.label))
        rule.onNodeWithTag("chart_draw_PATH").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertFalse("the chart is free for the first corner", open)
        assertEquals("PATH", c.state.activeDrawingTool)
        c.addDrawing(0, DrawingTool.TRENDLINE, line(c))
        open = true
        rule.waitForIdle()
        rule.onNodeWithTag("chart_draw_undo").performSemanticsAction(SemanticsActions.OnClick)
        assertTrue(c.drawingObjects(0).isEmpty())
        rule.onNodeWithTag("chart_draw_redo").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        c.selectDrawing(0, c.drawingObjects(0).single().id)
        rule.waitForIdle()
        rule.onNodeWithTag("chart_draw_delete").performSemanticsAction(SemanticsActions.OnClick)
        assertTrue(c.drawingObjects(0).isEmpty())
    }
}
