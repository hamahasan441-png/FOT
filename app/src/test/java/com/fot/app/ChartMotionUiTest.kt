package com.fot.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.fot.core.designsystem.theme.FotWindowClassProvider
import com.fot.core.designsystem.theme.FotTheme
import com.fot.feature.workspace.terminal.ChartRenderProbe
import com.fot.feature.workspace.terminal.ChartTerminalScreen
import com.fot.feature.workspace.terminal.TerminalController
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
import kotlin.math.abs
import kotlin.math.floor

/** The hand on the chart: it moves by parts of a bar, runs on, and lands on whole bars. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class ChartMotionUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val temp = TemporaryFolder()

    private lateinit var c: TerminalController

    private fun show(reduceMotion: Boolean = false, back: Int = 60) {
        c = TerminalController(filesDir = temp.newFolder())
        rule.setContent { FotTheme { FotWindowClassProvider(reduceMotionPreference = reduceMotion) { ChartTerminalScreen(controller = c) } } }
        ShellTestSupport.reading(rule, c)
        rule.runOnIdle { c.panViewport(0, c.state.activePane(), total, -back) }
        rule.waitForIdle()
    }

    private val total get() = c.candlesFor(0).size
    private fun first() = c.viewportFor(0, c.state.activePane(), total).firstVisibleIndex
    /** The first bar that the chart draws, with its part. */
    private fun drawn(): Float {
        rule.runOnUiThread { rule.activity.window.decorView.run { draw(Canvas(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888))) } }
        return ChartRenderProbe.lastFirstBar
    }
    private fun touch(block: TouchInjectionScope.() -> Unit) = rule.onNodeWithTag("terminal_chart_pane_0").performTouchInput(block)
    private fun whole(v: Float) = abs(v - floor(v + 0.5f)) < 1e-4f

    @Test
    fun theBarsFollowTheFingerByPartsOfABarAndLandOnWholeOnes() {
        show()
        val still = drawn()
        assertEquals("a chart at rest stands on whole bars", first().toFloat(), still, 0f)
        touch { down(center); moveBy(Offset(viewConfiguration.touchSlop + 1f, 0f)) }
        rule.waitForIdle()
        val begun = drawn()
        var last = begun
        repeat(6) {
            touch { moveBy(Offset(1f, 0f)) }
            rule.waitForIdle()
            val now = drawn()
            assertTrue("every pixel of the finger moves the chart: $last $now", now < last && last - now < 0.5f)
            last = now
        }
        assertTrue("$last", !whole(last) || !whole(begun))
        // The finger rests before it leaves, so the chart does not run on.
        touch { advanceEventTime(500); move(); up() }
        rule.waitForIdle()
        assertTrue(whole(drawn()))
        assertEquals(first().toFloat(), drawn(), 0f)
        assertTrue("it lands on the nearest one", abs(first() - last) <= 0.51f)
    }

    @Test
    fun aFastFingerLetsTheChartRunOnAndTheNextTouchStopsIt() {
        show(back = 5)
        rule.mainClock.autoAdvance = false
        touch { swipe(center, center + Offset(100f, 0f), 60) }
        rule.mainClock.advanceTimeByFrame()
        val left = first()
        rule.mainClock.advanceTimeBy(100)
        assertTrue("$left ${first()}", first() in 1 until left)
        touch { down(center); up() }
        rule.mainClock.advanceTimeByFrame()
        val stopped = first()
        rule.mainClock.advanceTimeBy(2_000)
        assertTrue("$stopped ${first()}", abs(first() - stopped) <= 1)
        assertNull("the touch that stops the chart is no tap", c.state.crosshairIndex)
        assertTrue(whole(drawn()))
        touch { down(center); advanceEventTime(30); up() }
        rule.mainClock.advanceTimeBy(1_000)
        assertNotNull("a tap on a chart at rest is one", c.state.crosshairIndex)
    }

    @Test
    fun withoutMovementTheChartStopsWithTheFinger() {
        show(reduceMotion = true)
        rule.mainClock.autoAdvance = false
        touch { swipe(center, center + Offset(200f, 0f), 60) }
        rule.mainClock.advanceTimeByFrame()
        val left = first()
        assertTrue(whole(drawn()))
        rule.mainClock.advanceTimeBy(2_000)
        assertEquals(left, first())
    }

    @Test
    fun theChartStopsAtItsEnds() {
        show()
        rule.runOnIdle { c.panViewport(0, c.state.activePane(), total, -total) }
        rule.waitForIdle()
        touch { swipe(center, center + Offset(300f, 0f), 60) }
        rule.waitForIdle()
        assertEquals(0, first())
        assertEquals(0f, drawn(), 0f)
    }

    @Test
    fun nothingIsWorkedOutTwiceForOnePicture() {
        show()
        drawn()
        val before = ChartRenderProbe.placesMade
        repeat(5) { drawn() }
        assertEquals("the same picture needs no new places", before, ChartRenderProbe.placesMade)
        rule.runOnIdle { c.panViewport(0, c.state.activePane(), total, -3) }
        rule.waitForIdle()
        drawn()
        assertTrue("${ChartRenderProbe.placesMade - before}", ChartRenderProbe.placesMade - before in 1..2)
    }
}
