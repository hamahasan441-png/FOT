package com.fot.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.theme.FotTheme
import com.fot.feature.workspace.terminal.ChartRenderProbe
import com.fot.feature.workspace.terminal.FotChartPane
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** V5 C01: axis labels, provenance chip, keyboard input and the Paint allocation probe. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class C01ChartInstrumentTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val temp = TemporaryFolder()

    private fun controller() = TerminalController(filesDir = temp.newFolder(), persist = false)

    private fun drawDecorView() {
        rule.runOnUiThread {
            val view = rule.activity.window.decorView
            val bitmap = Bitmap.createBitmap(maxOf(1, view.width), maxOf(1, view.height), Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
        }
        rule.waitForIdle()
    }

    private fun setPane(c: TerminalController, widthDp: Int, heightDp: Int) {
        rule.setContent {
            FotTheme {
                Box(Modifier.size(widthDp.dp, heightDp.dp)) {
                    FotChartPane(controller = c, paneIndex = 0)
                }
            }
        }
        rule.waitForIdle()
        drawDecorView()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun timeAxisNeverShowsDayIndexLabelsAndNamesItsZone() {
        setPane(controller(), 411, 520)
        val labels = ChartRenderProbe.lastTimeAxisLabels
        assertTrue("time axis drew no labels", labels.isNotEmpty())
        val dayIndex = Regex("""^\d+d \d\d:\d\d$""")
        assertFalse("day-index label on the time axis: $labels", labels.any { dayIndex.matches(it) })
        assertEquals("UTC", ChartRenderProbe.lastTimeZoneLabel)
        assertTrue("price axis drew no labels", ChartRenderProbe.lastPriceAxisLabels.isNotEmpty())
    }

    /** V5 D02 (`06 §2`, V5-DEC-04): no canvas text below 10sp, even at the smallest chart text scale. */
    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun canvasTextIsNeverBelow10sp() {
        val c = controller()
        val base = c.templates().first()
        c.applyTemplate(base.copy(visual = base.visual.copy(textScale = 0.8f)))
        ChartRenderProbe.resetSmallestText()
        setPane(c, 411, 520)
        val density = rule.activity.resources.displayMetrics.density
        val smallest = ChartRenderProbe.smallestTextPx
        assertTrue("no canvas text drawn", smallest < Float.MAX_VALUE)
        assertTrue("canvas text ${smallest / density}sp < 10sp", smallest / density >= 9.99f)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun provenanceChipStaysVisibleOnCompact() {
        setPane(controller(), 360, 420)
        val chip = rule.onNodeWithTag("terminal_provenance_chip_0")
        chip.assertIsDisplayed()
        val chipBounds = chip.fetchSemanticsNode().boundsInRoot
        val paneBounds = rule.onNodeWithTag("terminal_chart_pane_0").fetchSemanticsNode().boundsInRoot
        assertTrue("provenance chip clipped: $chipBounds vs $paneBounds", chipBounds.right <= paneBounds.right + 0.5f && chipBounds.width > 0f)
        rule.onNodeWithTag("terminal_chip_band_0").assertIsDisplayed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    @Config(qualifiers = "w1280dp-h800dp-mdpi")
    fun keyboardPansAndZoomsOnExpandedWindows() {
        val c = controller()
        setPane(c, 1000, 600)
        val pane = c.state.activePane()
        val total = c.candlesFor(0, pane).size
        val node = rule.onNodeWithTag("terminal_chart_pane_0")
        node.requestFocus()
        node.performKeyInput { pressKey(Key.MoveHome) }
        rule.waitForIdle()
        assertEquals(0, c.viewportFor(0, c.state.activePane(), total).firstVisibleIndex)
        node.performKeyInput { pressKey(Key.DirectionRight) }
        rule.waitForIdle()
        val afterPan = c.viewportFor(0, c.state.activePane(), total)
        assertTrue("right arrow did not pan", afterPan.firstVisibleIndex > 0)
        node.performKeyInput { pressKey(Key.Minus) }
        rule.waitForIdle()
        val afterZoomOut = c.viewportFor(0, c.state.activePane(), total)
        assertTrue("minus did not zoom out", afterZoomOut.visibleCount > afterPan.visibleCount)
        node.performKeyInput { pressKey(Key.Equals) }
        rule.waitForIdle()
        assertTrue("equals did not zoom in", c.viewportFor(0, c.state.activePane(), total).visibleCount < afterZoomOut.visibleCount)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun panningCreatesNoPaint() {
        val c = controller()
        setPane(c, 411, 520)
        ShellTestSupport.reading(rule, c)
        drawDecorView()
        val before = ChartRenderProbe.paintsCreated
        val pane = c.state.activePane()
        val total = c.candlesFor(0, pane).size
        repeat(12) {
            rule.runOnUiThread { c.panViewport(0, c.state.activePane(), total, -3) }
            rule.waitForIdle()
            drawDecorView()
        }
        assertEquals("Paint objects created while panning", before, ChartRenderProbe.paintsCreated)
    }

    @Test
    fun chartPaneSourceHasNoPaintAllocationOrStringFormat() {
        val src = File("../feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartPaneView.kt").readText()
        assertFalse("ChartPaneView must not allocate Paint (use ChartText)", Regex("""\bPaint\(\)""").containsMatchIn(src))
        assertFalse("ChartPaneView must not use String.format", Regex("""".*%.*"\.format\(""").containsMatchIn(src))
        assertFalse("ChartPaneView must not use String.format", src.contains("String.format("))
    }
}
