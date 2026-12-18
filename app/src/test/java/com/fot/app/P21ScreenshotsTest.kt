package com.fot.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.fot.core.charts.drawing.DrawingAnchor
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.charts.engine.ChartMode
import com.fot.core.charts.engine.ChartPaneLayout
import com.fot.core.charts.template.ChartLayers
import com.fot.feature.workspace.terminal.ChartTemplatesScreen
import com.fot.feature.workspace.terminal.ChartTerminalScreen
import com.fot.feature.workspace.terminal.StrategyBuilderScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun richController(temp: TemporaryFolder): TerminalController {
    val c = TerminalController(filesDir = temp.newFolder(), persist = false)
    c.addIndicator("ema")
    c.addIndicator("rsi")
    listOf(
        ChartLayers.VOLUME,
        ChartLayers.AI_SCENARIO_REGIONS,
        ChartLayers.AI_ENTRY_ZONES,
        ChartLayers.RISK_OVERLAYS,
        ChartLayers.DRAWINGS,
    ).forEach { layer -> if (!c.isLayerVisible(layer)) c.toggleLayer(layer) }
    val candles = c.candlesFor(0)
    c.addDrawing(
        0,
        DrawingTool.TRENDLINE,
        listOf(
            DrawingAnchor(candles[196].openTimeEpochMs, candles[196].low),
            DrawingAnchor(candles[214].openTimeEpochMs, candles[214].high),
        ),
    )
    c.addDrawing(
        0,
        DrawingTool.HORIZONTAL_LINE,
        listOf(DrawingAnchor(candles[220].openTimeEpochMs, candles[220].high)),
    )
    return c
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class P21PhoneScreenshotsTest(private val matrixEntry: ScreenshotMatrix.Entry) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun matrix(): List<Array<Any>> = ScreenshotMatrix.parameterRows()
    }

    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun p21_focus_phone() {
        matrixEntry.activate()
        val c = richController(temp)
        rule.captureFot("p21_focus_phone") { ChartTerminalScreen(controller = c) }
    }

    @Test
    fun p21_workspace_phone() {
        matrixEntry.activate()
        val c = richController(temp)
        c.setMode(ChartMode.WORKSPACE)
        c.updateWorkspace { it.copy(rightPanel = "AI_INTELLIGENCE", rightCollapsed = false) }
        rule.captureFot("p21_workspace_phone") { ChartTerminalScreen(controller = c) }
    }

    @Test
    fun p21_focus_ai_panel_phone() {
        matrixEntry.activate()
        val c = richController(temp)
        rule.captureFotAfter(
            "p21_focus_ai_panel_phone",
            interaction = {
                onNodeWithTag("terminal_focus_panel_AI_INTELLIGENCE").performScrollTo().performClick()
                waitForIdle()
            },
        ) { ChartTerminalScreen(controller = c) }
    }

    @Test
    fun p21_drawing_tools_phone() {
        matrixEntry.activate()
        val c = richController(temp)
        c.selectDrawing(0, c.drawingObjects(0).first().id)
        rule.captureFotAfter(
            "p21_drawing_tools_phone",
            interaction = {
                onNodeWithTag("terminal_draw_toggle").performClick()
                waitForIdle()
            },
        ) { ChartTerminalScreen(controller = c) }
    }

    @Test
    fun p21_replay_phone() {
        matrixEntry.activate()
        val c = richController(temp)
        c.toggleReplay()
        rule.captureFot("p21_replay_phone") { ChartTerminalScreen(controller = c) }
    }

    @Test
    fun p21_table_phone() {
        matrixEntry.activate()
        val c = richController(temp)
        c.toggleTableMode()
        rule.captureFot("p21_table_phone") { ChartTerminalScreen(controller = c) }
    }

    @Test
    fun p21_templates_phone() {
        matrixEntry.activate()
        val c = richController(temp)
        rule.captureFot("p21_templates_phone") { ChartTemplatesScreen(controller = c, onBack = {}) }
    }

    @Test
    fun p21_strategy_builder_phone() {
        matrixEntry.activate()
        val c = richController(temp)
        c.selectStrategy("trend.ma_adx_pullback")
        c.runBacktest("trend.ma_adx_pullback")
        c.runWalkForward("trend.ma_adx_pullback")
        rule.captureFot("p21_strategy_builder_phone") { StrategyBuilderScreen(controller = c, onBack = {}) }
    }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class P21TabletScreenshotsTest(private val matrixEntry: ScreenshotMatrix.Entry) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun matrix(): List<Array<Any>> = ScreenshotMatrix.parameterRows()
    }

    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun p21_workspace_tablet() {
        matrixEntry.activate()
        ScreenshotMatrix.assumeRenderable("p21_workspace_tablet", matrixEntry)
        val c = richController(temp)
        c.setMode(ChartMode.WORKSPACE)
        c.updateWorkspace {
            it.copy(
                leftPanel = "WATCHLIST",
                leftCollapsed = false,
                rightPanel = "AI_INTELLIGENCE",
                rightCollapsed = false,
                bottomPanel = "NONE",
                bottomCollapsed = true,
            )
        }
        rule.captureFot("p21_workspace_tablet") { ChartTerminalScreen(controller = c) }
    }

    @Test
    fun p21_multichart_tablet() {
        matrixEntry.activate()
        val c = richController(temp)
        c.setMode(ChartMode.WORKSPACE)
        c.updateWorkspace { it.copy(leftCollapsed = true, rightCollapsed = true, bottomCollapsed = true) }
        c.setLayout(ChartPaneLayout.FOUR)
        c.toggleLinkTimeframe()
        c.setActivePane(1)
        c.updateActivePane(timeframeLabel = "4H")
        c.setActivePane(2)
        c.updateActivePane(timeframeLabel = "15M")
        c.setActivePane(3)
        c.updateActivePane(timeframeLabel = "1D")
        c.setActivePane(0)
        rule.captureFot("p21_multichart_tablet") { ChartTerminalScreen(controller = c) }
    }

    @Test
    fun p21_templates_tablet() {
        matrixEntry.activate()
        val c = richController(temp)
        rule.captureFot("p21_templates_tablet") { ChartTemplatesScreen(controller = c, onBack = {}) }
    }

    @Test
    fun p21_strategy_builder_tablet() {
        matrixEntry.activate()
        val c = richController(temp)
        c.selectStrategy("smc.liquidity_sweep_fvg")
        c.runBacktest("smc.liquidity_sweep_fvg")
        c.runWalkForward("smc.liquidity_sweep_fvg")
        rule.captureFot("p21_strategy_builder_tablet") { StrategyBuilderScreen(controller = c, onBack = {}) }
    }
}
