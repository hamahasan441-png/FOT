package com.fot.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.fot.core.charts.engine.ChartMode
import com.fot.core.designsystem.theme.FotTheme
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.FotChartPane
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h659dp-xhdpi")
class SmallHeightChartRenderTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val temp = TemporaryFolder()

    private fun drawDecorView() {
        rule.runOnUiThread {
            val view = rule.activity.window.decorView
            val bitmap = Bitmap.createBitmap(maxOf(1, view.width), maxOf(1, view.height), Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
        }
        rule.waitForIdle()
    }

    @Test
    fun zeroHeightChartPaneDrawsWithoutCrash() {
        val terminal = TerminalController(filesDir = temp.newFolder(), persist = false)
        rule.setContent {
            FotTheme {
                Box(Modifier.size(411.dp, 0.dp)) {
                    FotChartPane(controller = terminal, paneIndex = 0)
                }
            }
        }
        rule.waitForIdle()
        drawDecorView()
    }

    @Test
    fun quantOsWorkspaceModeOnShortPhoneKeepsChartHeightAndDrawsWithoutCrash() {
        val dir = temp.newFolder()
        val terminal = TerminalController(filesDir = dir, persist = false)
        val controller = AutonomousController(filesDir = dir, terminal = terminal, persist = false)
        terminal.setMode(ChartMode.WORKSPACE)
        rule.setContent {
            FotTheme {
                Box(Modifier.size(411.dp, 659.dp)) {
                    QuantOsScreen(controller = controller, onBack = {})
                }
            }
        }
        rule.waitForIdle()
        val paneHeight = rule.onNodeWithTag("terminal_chart_pane_0").fetchSemanticsNode().boundsInRoot.height
        assertTrue("Chart pane must stay visible on a short phone", paneHeight > 0f)
        drawDecorView()
        rule.onNodeWithTag("quant_os_screen").assertExists()
        rule.onNodeWithTag("chart_terminal_screen").assertExists()
    }
}
