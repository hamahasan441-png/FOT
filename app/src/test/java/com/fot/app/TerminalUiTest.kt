package com.fot.app

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import com.fot.core.charts.engine.ChartMode
import com.fot.core.charts.engine.ChartPaneLayout
import com.fot.core.charts.engine.ChartType
import com.fot.core.charts.template.ChartLayers
import com.fot.core.designsystem.theme.FotTheme
import com.fot.feature.workspace.terminal.ChartTemplatesScreen
import com.fot.feature.workspace.terminal.ChartTerminalScreen
import com.fot.feature.workspace.terminal.StrategyBuilderScreen
import com.fot.feature.workspace.terminal.TerminalController
import com.fot.core.charts.template.ReadingMode
import com.fot.feature.workspace.terminal.ChartToolboxTab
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class TerminalUiTest {
    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    private fun controller(): TerminalController = TerminalController(filesDir = temp.newFolder(), persist = false)

    private fun setTerminal(c: TerminalController, onOpenBuilder: () -> Unit = {}) {
        rule.setContent { FotTheme { ChartTerminalScreen(controller = c, onOpenStrategyBuilder = onOpenBuilder) } }
        rule.waitForIdle()
    }

    /** Opens the part of the toolbox that holds [tag], as an owner does. */
    private fun scrollClick(tag: String) {
        when {
            tag.startsWith("terminal_symbol_") || tag.startsWith("terminal_tf_") -> ChartToolboxTab.MARKET
            listOf("terminal_chart_type_", "terminal_layout_", "terminal_zoom_", "terminal_table_toggle").any(tag::startsWith) -> ChartToolboxTab.VIEW
            tag.startsWith("terminal_layer") -> ChartToolboxTab.LAYERS
            tag.startsWith("terminal_mode_") || tag.startsWith("terminal_focus_panel_") -> ChartToolboxTab.PANELS
            tag == "terminal_replay_toggle" -> ChartToolboxTab.MORE
            else -> null
        }?.let { ShellTestSupport.tools(rule, it) }
        val node = rule.onNodeWithTag(tag)
        if (tag != "terminal_draw_toggle") node.performScrollTo() // stands in the bar, which does not scroll
        node.performClick()
        rule.waitForIdle()
    }

    private fun templatesScrollClick(tag: String, cardTag: String? = null) {
        val root = rule.onNodeWithTag("chart_templates_screen")
        repeat(10) {
            root.performTouchInput { swipeDown(startY = top + 10f, endY = bottom - 10f, durationMillis = 60) }
        }
        rule.waitForIdle()
        val revealTag = cardTag ?: tag
        var guard = 0
        while (rule.onNodeWithTag(revealTag).fetchSemanticsNode().boundsInRoot.height == 0f && guard < 30) {
            root.performTouchInput { swipeUp(startY = bottom - 10f, endY = top + 10f, durationMillis = 60) }
            rule.waitForIdle()
            guard++
        }
        rule.onNodeWithTag(tag).performClick()
        rule.waitForIdle()
    }

    @Test
    fun focusAndWorkspaceModesShareStateAndLayoutsRenderPanes() {
        val c = controller()
        setTerminal(c)
        rule.onNodeWithTag("chart_terminal_screen").assertExists()
        rule.onNodeWithTag("terminal_chart_pane_0").assertExists()
        rule.onNodeWithTag("terminal_feed_badge").assertExists()
        ShellTestSupport.tools(rule, ChartToolboxTab.MARKET)
        assertTrue(rule.onAllNodesWithText("NOT CONFIGURED", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("SYNTHETIC DEMO FEED", substring = true).fetchSemanticsNodes().isNotEmpty())

        scrollClick("terminal_symbol_XAUUSD")
        assertEquals("XAUUSD", c.state.activePane().instrumentId)
        scrollClick("terminal_tf_4H")
        assertEquals("4H", c.state.activePane().timeframeLabel)

        scrollClick("terminal_mode_workspace")
        assertEquals(ChartMode.WORKSPACE, c.state.mode)
        rule.onNodeWithTag("terminal_chart_pane_0").assertExists()
        assertEquals("XAUUSD", c.state.activePane().instrumentId)
        assertEquals("4H", c.state.activePane().timeframeLabel)

        scrollClick("terminal_layout_FOUR")
        assertEquals(ChartPaneLayout.FOUR, c.state.layout)
        assertEquals(4, c.state.panes.size)
        rule.onNodeWithTag("terminal_chart_pane_3").assertExists()

        scrollClick("terminal_mode_focus")
        assertEquals(ChartMode.FOCUS, c.state.mode)
        assertEquals(ChartPaneLayout.FOUR, c.state.layout)
        scrollClick("terminal_layout_SINGLE")
        rule.onNodeWithTag("terminal_chart_pane_0").assertExists()
        assertTrue(rule.onAllNodesWithTag("terminal_chart_pane_1").fetchSemanticsNodes().isEmpty())

        scrollClick("terminal_chart_type_LINE")
        assertEquals(ChartType.LINE, c.state.activePane().chartType)
    }

    @Test
    fun layersChartTypesTableReplayZoomAndInspectorWork() {
        val c = controller()
        setTerminal(c)
        scrollClick("terminal_layer_sessions")
        rule.onNodeWithTag("terminal_layers_panel").assertExists()
        assertTrue(c.isLayerVisible(ChartLayers.SESSIONS))
        val orderBefore = c.layers.order.toList()
        scrollClick("terminal_layer_up_sessions")
        assertTrue(c.layers.order != orderBefore)

        scrollClick("terminal_chart_type_HEIKIN_ASHI")
        assertEquals(ChartType.HEIKIN_ASHI, c.state.activePane().chartType)

        scrollClick("terminal_table_toggle")
        rule.onNodeWithTag("terminal_table_row_0").assertExists()
        scrollClick("terminal_table_toggle")
        rule.onNodeWithTag("terminal_chart_pane_0").assertExists()

        scrollClick("terminal_replay_toggle")
        assertNotNull(c.replayIndex)
        rule.onNodeWithTag("terminal_replay_banner").assertExists()
        val replayBefore = c.replayIndex!!
        rule.onNodeWithTag("terminal_replay_back").performClick()
        rule.waitForIdle()
        assertTrue(c.replayIndex!! < replayBefore)
        scrollClick("terminal_replay_toggle")
        assertNull(c.replayIndex)

        val pane = c.state.activePane()
        val total = c.candlesFor(0, pane).size
        val visibleBefore = c.viewportFor(0, pane, total).visibleCount
        scrollClick("terminal_zoom_in")
        assertTrue(c.viewportFor(0, pane, total).visibleCount < visibleBefore)
        scrollClick("terminal_zoom_reset")
        assertEquals(visibleBefore, c.viewportFor(0, pane, total).visibleCount)

        rule.onNodeWithTag("terminal_tools_toggle").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("terminal_toolbox").assertDoesNotExist()
        rule.onNodeWithTag("terminal_chart_pane_0").performTouchInput { click(center) }
        rule.waitForIdle()
        assertNotNull("Tap on chart should set the crosshair", c.state.crosshairIndex)
        rule.onNodeWithTag("terminal_inspector_0").assertExists()
    }

    @Test
    fun aSlowFingerMovesTheChartAsFarAsAFastOne() {
        val c = controller()
        setTerminal(c)
        val pane = c.state.activePane()
        val total = c.candlesFor(0, pane).size
        fun first() = c.viewportFor(0, pane, total).firstVisibleIndex
        fun drag(steps: Int, stepPx: Float): Int {
            c.resetViewport(0, pane, total)
            rule.waitForIdle()
            val before = first()
            rule.onNodeWithTag("terminal_chart_pane_0").performTouchInput { down(center); repeat(steps) { moveBy(androidx.compose.ui.geometry.Offset(stepPx, 0f)) }; advanceEventTime(500); move(); up() }
            rule.waitForIdle()
            return before - first()
        }
        // The finger rests before it leaves, so neither one lets the chart run on.
        val fast = drag(10, 30f)
        val slow = drag(150, 2f)
        assertTrue("$fast", fast >= 10)
        assertTrue("$slow instead of $fast", kotlin.math.abs(fast - slow) <= 5)
    }

    @Test
    fun theChartSaysWhatWasNotObserved() {
        val c = controller()
        setTerminal(c)
        rule.onNodeWithTag("terminal_chart_pane_0").assert(!androidx.compose.ui.test.hasContentDescription("not observed prices", substring = true))
        val last = c.candlesFor(0).last()
        assertNotNull(c.addDrawing(0, com.fot.core.charts.drawing.DrawingTool.TRENDLINE, listOf(com.fot.core.charts.drawing.DrawingAnchor(last.openTimeEpochMs, last.close), com.fot.core.charts.drawing.DrawingAnchor(last.openTimeEpochMs + 10 * c.barMs(), last.close * 1.01))))
        rule.waitForIdle()
        rule.onNodeWithTag("terminal_chart_pane_0").assert(androidx.compose.ui.test.hasContentDescription("14 places after the last bar show what drawings expect, not observed prices.", substring = true))
        // The drawing tools reach the places after the last bar too.
        c.selectDrawing(0, null)
        scrollClick("terminal_draw_toggle")
        scrollClick("terminal_drawing_tool_HORIZONTAL_LINE")
        rule.onNodeWithTag("terminal_chart_pane_0").performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 0.86f, centerY)) }
        rule.waitForIdle()
        assertTrue(c.drawingObjects(0).last().anchors.single().timeMs > last.openTimeEpochMs)
    }

    @Test
    fun focusPanelsShowAiEvidenceOrderFlowIndicatorsAndStrategies() {
        val c = controller()
        var openedBuilder = false
        setTerminal(c) { openedBuilder = true }

        scrollClick("terminal_focus_panel_AI_INTELLIGENCE")
        rule.onNodeWithTag("terminal_panel_AI_INTELLIGENCE").assertExists()
        rule.onNodeWithTag("ai_final_decision").assertExists()
        rule.onNodeWithTag("ai_win_probability").assertExists()
        rule.onNodeWithTag("ai_scenario_BULLISH").assertExists()
        rule.onNodeWithTag("ai_scenario_BEARISH").assertExists()
        rule.onNodeWithTag("ai_scenario_SIDEWAYS_NO_TRADE").assertExists()
        rule.onNodeWithTag("ai_layer_KEY_LEVELS").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue("AI layers start off and toggle on", c.isLayerVisible(ChartLayers.AI_KEY_LEVELS))
        rule.onNodeWithTag("terminal_panel_close_AI_INTELLIGENCE").performClick()
        rule.waitForIdle()

        scrollClick("terminal_focus_panel_ORDER_FLOW")
        rule.onNodeWithTag("terminal_panel_ORDER_FLOW").assertExists()
        rule.onNodeWithTag("orderflow_capability_delta").assertExists()
        assertTrue(rule.onAllNodesWithText("NOT AVAILABLE", substring = true).fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithTag("terminal_panel_close_ORDER_FLOW").performClick()
        rule.waitForIdle()

        scrollClick("terminal_focus_panel_INDICATORS")
        rule.onNodeWithTag("terminal_panel_INDICATORS").assertExists()
        rule.onNodeWithTag("terminal_add_indicator").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("indicator_add_ema").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf("ema"), c.state.activePane().indicators.map { it.indicatorId })
        rule.onNodeWithTag("indicator_active_ema").assertExists()
        rule.onNodeWithTag("indicator_param_inc_ema_period").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(21.0, c.state.activePane().indicators.first().params["period"])
        rule.onNodeWithTag("indicator_remove_ema").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(c.state.activePane().indicators.isEmpty())
        rule.onNodeWithTag("terminal_panel_close_INDICATORS").performClick()
        rule.waitForIdle()

        scrollClick("terminal_focus_panel_STRATEGIES")
        rule.onNodeWithTag("terminal_panel_STRATEGIES").assertExists()
        rule.onNodeWithTag("terminal_run_backtest").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("terminal_backtest_result").assertExists()
        rule.onNodeWithTag("terminal_open_strategy_builder").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(openedBuilder)
    }

    @Test
    fun drawingToolbarPlacesSelectsEditsLocksAndDeletesDrawing() {
        val c = controller()
        setTerminal(c)
        scrollClick("terminal_draw_toggle")
        rule.onNodeWithTag("terminal_drawing_toolbar").assertExists()
        scrollClick("terminal_drawing_tool_HORIZONTAL_LINE")
        assertEquals("HORIZONTAL_LINE", c.state.activeDrawingTool)
        rule.onNodeWithTag("terminal_drawing_hint").assertExists()

        rule.onNodeWithTag("terminal_chart_pane_0").performTouchInput { click(center) }
        rule.waitForIdle()
        assertEquals(1, c.drawingObjects(0).size)
        assertNull(c.state.activeDrawingTool)
        rule.onNodeWithTag("terminal_drawing_selected").assertExists()
        val anchorBefore = c.drawingObjects(0).first().anchors.first()

        scrollClick("drawing_move_right")
        assertTrue(c.drawingObjects(0).first().anchors.first().timeMs > anchorBefore.timeMs)

        scrollClick("drawing_toggle_lock")
        assertTrue(c.drawingObjects(0).first().locked)
        scrollClick("drawing_toggle_lock")
        assertFalse(c.drawingObjects(0).first().locked)

        rule.onNodeWithTag("drawing_label_input").performTextReplacement("Key level")
        rule.onNodeWithTag("drawing_label_apply").performClick()
        rule.waitForIdle()
        assertEquals("Key level", c.drawingObjects(0).first().label)

        scrollClick("drawing_delete")
        assertTrue(c.drawingObjects(0).isEmpty())
    }

    @Test
    fun aPathTakesCornersUntilTheLastOneIsTappedAgain() {
        val c = controller()
        setTerminal(c)
        scrollClick("terminal_draw_toggle")
        scrollClick("terminal_drawing_tool_PATH")
        rule.onNodeWithTag("terminal_drawing_hint").assert(hasText("Tap the last corner again to end it.", substring = true))
        fun tap(x: Float, y: Float) { rule.onNodeWithTag("terminal_chart_pane_0").performTouchInput { click(center + androidx.compose.ui.geometry.Offset(x, y)) }; rule.waitForIdle() }
        tap(-120f, 30f)
        tap(-40f, -40f)
        tap(40f, 30f)
        assertTrue(c.drawingObjects(0).isEmpty())
        tap(40f, 30f)
        val path = c.drawingObjects(0).single()
        assertEquals(3, path.anchors.size)
        assertTrue(path.anchors.zipWithNext().all { (a, b) -> a.timeMs < b.timeMs } && path.anchors[1].price > path.anchors[0].price)
        assertNull(c.state.activeDrawingTool)
    }

    @Test
    fun aReadingThatArrivesWhileTheOwnerDrawsDoesNotMoveTheChart() {
        val c = controller()
        c.readings.choose(ReadingMode.OFF)
        setTerminal(c)
        scrollClick("terminal_draw_toggle")
        scrollClick("terminal_drawing_tool_PATH")
        fun tap(x: Float, y: Float) { rule.onNodeWithTag("terminal_chart_pane_0").performTouchInput { click(center + androidx.compose.ui.geometry.Offset(x, y)) }; rule.waitForIdle() }
        tap(-120f, 30f)
        tap(-40f, -40f)
        tap(40f, 30f)
        rule.runOnIdle { c.readings.choose(ReadingMode.SMART) }
        ShellTestSupport.reading(rule, c)
        tap(40f, 30f)
        assertEquals("the second tap on the last corner ends the path", 3, c.drawingObjects(0).single().anchors.size)
        assertNull(c.state.activeDrawingTool)
    }

    @Test
    fun templateScreenAppliesEditsCreatesDuplicatesRenamesDeletesExportsImportsAndRestores() {
        val c = controller()
        var backed = false
        rule.setContent { FotTheme { ChartTemplatesScreen(controller = c, onBack = { backed = true }) } }
        rule.waitForIdle()
        rule.onNodeWithTag("chart_templates_screen").assertExists()
        rule.onNodeWithTag("template_card_builtin.clean_price_action").assertExists()
        assertEquals(5, c.templates().count { it.isBuiltIn })

        templatesScrollClick("template_apply_builtin.ict_pro", "template_card_builtin.ict_pro")
        assertEquals("builtin.ict_pro", c.state.templateId)
        rule.onNodeWithTag("template_active_badge_builtin.ict_pro").assertExists()

        // Edit built-in example.
        templatesScrollClick("template_edit_builtin.ict_pro", "template_card_builtin.ict_pro")
        rule.onNodeWithTag("template_editor").assertExists()
        rule.onNodeWithTag("template_editor_name").performScrollTo().performTextReplacement("ICT Pro Edited")
        rule.onNodeWithTag("template_editor_layer_smc_evidence").performScrollTo().performClick()
        rule.onNodeWithTag("template_editor_save").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("ICT Pro Edited", c.templateById("builtin.ict_pro")!!.name)
        rule.onNodeWithTag("template_message").assertExists()

        // Create new template from current chart.
        templatesScrollClick("template_new_button")
        rule.onNodeWithTag("template_editor").assertExists()
        rule.onNodeWithTag("template_editor_name").performScrollTo().performTextReplacement("Desk Template")
        rule.onNodeWithTag("template_editor_save").performScrollTo().performClick()
        rule.waitForIdle()
        val created = c.templates().firstOrNull { it.name == "Desk Template" }
        assertNotNull(created)
        assertFalse(created!!.isBuiltIn)

        // Duplicate, rename, set default, export.
        templatesScrollClick("template_duplicate_builtin.clean_price_action", "template_card_builtin.clean_price_action")
        assertTrue("names=" + c.templates().joinToString { it.name }, c.templates().any { it.name == "Clean Price Action copy" })
        templatesScrollClick("template_rename_builtin.clean_price_action", "template_card_builtin.clean_price_action")
        rule.onNodeWithTag("template_rename_input").performScrollTo().performTextReplacement("Clean Renamed")
        rule.onNodeWithTag("template_rename_save").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("Clean Renamed", c.templateById("builtin.clean_price_action")!!.name)
        templatesScrollClick("template_set_default_builtin.ict_pro", "template_card_builtin.ict_pro")
        assertEquals("builtin.ict_pro", c.templateRepo.defaultTemplateId)
        templatesScrollClick("template_export_builtin.ict_pro", "template_card_builtin.ict_pro")
        rule.onNodeWithTag("template_export_panel").assertExists()
        rule.onNodeWithTag("template_export_close").performScrollTo().performClick()
        rule.waitForIdle()

        // Delete user template with confirmation.
        val userTemplate = c.templates().first { it.name == "Desk Template" }
        templatesScrollClick("template_delete_${userTemplate.id}", "template_card_${userTemplate.id}")
        rule.onNodeWithTag("template_delete_confirm_row").assertExists()
        rule.onNodeWithTag("template_delete_confirm").performScrollTo().performClick()
        rule.waitForIdle()
        assertNull(c.templateById(userTemplate.id))

        // Invalid import is rejected with a message.
        templatesScrollClick("template_import_toggle")
        rule.onNodeWithTag("template_import_input").performScrollTo().performTextReplacement("{not valid json")
        rule.onNodeWithTag("template_import_button").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("template_message").assertExists()
        assertTrue(rule.onAllNodesWithText("INVALID", substring = true).fetchSemanticsNodes().isNotEmpty())

        // Restore defaults resets built-ins but keeps user templates.
        templatesScrollClick("template_restore_defaults")
        assertEquals("Clean Price Action", c.templateById("builtin.clean_price_action")!!.name)
        assertEquals("ICT Pro", c.templateById("builtin.ict_pro")!!.name)
        assertTrue(c.templates().any { it.name == "Clean Price Action copy" })
        templatesScrollClick("templates_back")
        assertTrue(backed)
    }

    @Test
    fun strategyBuilderSavesDraftRunsBacktestAndWalkForward() {
        val c = controller()
        rule.setContent { FotTheme { StrategyBuilderScreen(controller = c, onBack = {}) } }
        rule.waitForIdle()
        rule.onNodeWithTag("strategy_builder_screen").assertExists()
        rule.onNodeWithTag("builder_name").performScrollTo().performTextReplacement("UI RSI Strategy")
        rule.onNodeWithTag("builder_indicator_rsi").performScrollTo().performClick()
        rule.onNodeWithTag("builder_mode_INDICATOR_BELOW").performScrollTo().performClick()
        rule.onNodeWithTag("builder_threshold_inc").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(35.0, c.builderDraft.threshold, 1e-9)
        rule.onNodeWithTag("builder_save_button").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, c.customStrategies.size)
        assertEquals("UI RSI Strategy", c.customStrategies.first().name)
        assertEquals("DRAFT", c.customStrategies.first().lifecycle.name)
        rule.onNodeWithTag("builder_message").assertExists()
        rule.onNodeWithTag("builder_backtest_result").performScrollTo().assertExists()
        rule.onNodeWithTag("builder_run_walkforward").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("builder_walkforward_result").performScrollTo().assertExists()
        rule.onNodeWithTag("builder_toggle_detail").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithText("Entry:", substring = true).fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithTag("builder_back").performScrollTo().performClick()
    }
}
