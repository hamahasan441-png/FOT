package com.fot.app

import androidx.compose.ui.test.junit4.createComposeRule
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Quant OS V3 Template Studio screenshots (moved from V3IntelligenceUiTest for the G01 matrix). */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class V3IntelligenceScreenshotsTest(private val matrixEntry: ScreenshotMatrix.Entry) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun matrix(): List<Array<Any>> = ScreenshotMatrix.parameterRows()
    }

    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    private fun controller(): Pair<TerminalController, AutonomousController> {
        val dir = temp.newFolder()
        val terminal = TerminalController(filesDir = dir, persist = false)
        return terminal to AutonomousController(filesDir = dir, terminal = terminal, persist = false)
    }

    @Test
    fun shot_v3TemplateStudioDesktop() {
        matrixEntry.activate()
        val (_, c) = controller()
        c.selectDestination(QuantDestination.TEMPLATE_STUDIO)
        c.selectV3Template("builtin.ict_pro")
        c.resolveV3Templates()
        rule.captureFot("v3_template_studio_desktop") { QuantOsScreen(controller = c, onBack = {}) }
    }

    @Test
    fun shot_v3TemplateStudioPhone() {
        matrixEntry.activate()
        val (_, c) = controller()
        c.selectDestination(QuantDestination.TEMPLATE_STUDIO)
        c.selectV3Template("builtin.quant_flow")
        rule.captureFot("v3_template_studio_phone") { QuantOsScreen(controller = c, onBack = {}) }
    }
}
