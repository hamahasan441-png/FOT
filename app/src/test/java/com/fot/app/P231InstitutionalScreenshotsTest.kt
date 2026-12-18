package com.fot.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.quant.InstitutionalWorkspace
import com.fot.feature.autonomous.InstitutionalTerminalController
import com.fot.feature.autonomous.InstitutionalTerminalScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Institutional Terminal screenshots (moved from P231InstitutionalUiTest for the G01 matrix). */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class P231InstitutionalScreenshotsTest(private val matrixEntry: ScreenshotMatrix.Entry) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun matrix(): List<Array<Any>> = ScreenshotMatrix.parameterRows()
    }

    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    private fun controller(dir: File = temp.newFolder()): InstitutionalTerminalController {
        val terminal = TerminalController(filesDir = dir, persist = false)
        return InstitutionalTerminalController(filesDir = dir, terminal = terminal, persist = false)
    }

    @Composable
    private fun Screen(c: InstitutionalTerminalController) {
        FotTheme(appearance = FotAppearance.OBSIDIAN_DARK) {
            InstitutionalTerminalScreen(c, onBack = {})
        }
    }

    private fun captureWorkspace(ws: InstitutionalWorkspace, name: String) {
        matrixEntry.activate()
        val c = controller()
        c.selectWorkspace(ws)
        rule.captureFot(name) { Screen(c) }
    }

    @Test fun shot_desktop_trading_focus() = captureWorkspace(InstitutionalWorkspace.TRADING_FOCUS, "p231_desktop_01_trading_focus")
    @Test fun shot_desktop_footprint() = captureWorkspace(InstitutionalWorkspace.FOOTPRINT, "p231_desktop_02_footprint")
    @Test fun shot_desktop_order_flow() = captureWorkspace(InstitutionalWorkspace.ORDER_FLOW, "p231_desktop_03_order_flow")
    @Test fun shot_desktop_volume_profile() = captureWorkspace(InstitutionalWorkspace.VOLUME_PROFILE, "p231_desktop_04_volume_profile")
    @Test fun shot_desktop_big_trade() = captureWorkspace(InstitutionalWorkspace.BIG_TRADE, "p231_desktop_05_big_trade")
    @Test fun shot_desktop_liquidity() = captureWorkspace(InstitutionalWorkspace.LIQUIDITY, "p231_desktop_06_liquidity")
    @Test fun shot_desktop_master_trader() = captureWorkspace(InstitutionalWorkspace.MASTER_TRADER, "p231_desktop_07_master_trader")
    @Test fun shot_desktop_research() = captureWorkspace(InstitutionalWorkspace.STRATEGY_RESEARCH, "p231_desktop_08_strategy_research")
    @Test fun shot_desktop_replay() = captureWorkspace(InstitutionalWorkspace.REPLAY, "p231_desktop_09_replay")
    @Test fun shot_desktop_paper() = captureWorkspace(InstitutionalWorkspace.PAPER_TRADING, "p231_desktop_10_paper_trading")

    @Test
    fun shot_phone_focus() {
        matrixEntry.activate()
        val c = controller()
        c.selectWorkspace(InstitutionalWorkspace.TRADING_FOCUS)
        rule.captureFot("p231_phone_01_trading_focus") { Screen(c) }
    }

    @Test
    fun shot_phone_more_sheet() {
        matrixEntry.activate()
        val c = controller()
        c.selectWorkspace(InstitutionalWorkspace.FOOTPRINT)
        rule.captureFot("p231_phone_02_footprint") { Screen(c) }
    }
}
