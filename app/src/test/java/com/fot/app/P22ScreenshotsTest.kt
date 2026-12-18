package com.fot.app

import androidx.compose.ui.test.junit4.createComposeRule
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantMode
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun p22Controller(temp: TemporaryFolder): Pair<TerminalController, AutonomousController> {
    val dir = temp.newFolder()
    val terminal = TerminalController(filesDir = dir, persist = false)
    return terminal to AutonomousController(filesDir = dir, terminal = terminal, persist = false)
}

private fun AutonomousController.seedResearch() {
    observe()
    seedHypotheses()
    runAiRoles()
}

private fun AutonomousController.seedPaper() {
    startOrLoadPaperSession()
    paperRunToEnd()
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class P22PhoneScreenshotsTest(private val matrixEntry: ScreenshotMatrix.Entry) {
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
    fun p22_focus_live_chart_phone() {
        matrixEntry.activate()
        val (_, c) = p22Controller(temp)
        c.selectMode(QuantMode.FOCUS)
        rule.captureFot("p22_focus_live_chart_phone") { QuantOsScreen(controller = c, onBack = {}) }
    }

    @Test
    fun p22_ai_intelligence_phone() {
        matrixEntry.activate()
        val (_, c) = p22Controller(temp)
        c.seedResearch()
        c.selectDestination(QuantDestination.AI_INTELLIGENCE)
        rule.captureFot("p22_ai_intelligence_phone") { QuantOsScreen(controller = c, onBack = {}) }
    }

    @Test
    fun p22_backtest_lab_phone() {
        matrixEntry.activate()
        val (_, c) = p22Controller(temp)
        c.runBacktest()
        c.runWalkForward()
        c.exportLatestReport()
        c.selectDestination(QuantDestination.BACKTEST_LAB)
        rule.captureFot("p22_backtest_lab_phone") { QuantOsScreen(controller = c, onBack = {}) }
    }

    @Test
    fun p22_strategy_lab_phone() {
        matrixEntry.activate()
        val (_, c) = p22Controller(temp)
        c.runResearchCycle()
        c.createDraftVersion()
        val draft = c.versionStore.all().first()
        c.submitCandidate(draft.versionId)
        c.rejectVersion(draft.versionId)
        c.createDraftVersion()
        c.submitCandidate(c.versionStore.all().last().versionId)
        c.selectDestination(QuantDestination.STRATEGY_LAB)
        rule.captureFot("p22_strategy_lab_phone") { QuantOsScreen(controller = c, onBack = {}) }
    }

    @Test
    fun p22_template_studio_phone() {
        matrixEntry.activate()
        val (_, c) = p22Controller(temp)
        c.evaluateTemplates()
        c.generateDrafts()
        c.selectDestination(QuantDestination.TEMPLATE_STUDIO)
        rule.captureFot("p22_template_studio_phone") { QuantOsScreen(controller = c, onBack = {}) }
    }

    @Test
    fun p22_learning_center_phone() {
        matrixEntry.activate()
        val (_, c) = p22Controller(temp)
        c.seedHypotheses()
        c.runHypothesis(c.orchestrator.hypothesisQueue().first().id)
        c.runResearchCycle()
        c.selectDestination(QuantDestination.LEARNING_CENTER)
        rule.captureFot("p22_learning_center_phone") { QuantOsScreen(controller = c, onBack = {}) }
    }

    @Test
    fun p22_paper_trading_phone() {
        matrixEntry.activate()
        val (_, c) = p22Controller(temp)
        c.seedPaper()
        c.selectDestination(QuantDestination.PAPER_TRADING)
        rule.captureFot("p22_paper_trading_phone") { QuantOsScreen(controller = c, onBack = {}) }
    }

    @Test
    fun p22_history_reports_phone() {
        matrixEntry.activate()
        val (_, c) = p22Controller(temp)
        c.runBacktest()
        c.exportLatestReport()
        c.runResearchCycle()
        c.seedPaper()
        c.selectDestination(QuantDestination.HISTORY_REPORTS)
        rule.captureFot("p22_history_reports_phone") { QuantOsScreen(controller = c, onBack = {}) }
    }

    @Test
    fun p22_settings_phone() {
        matrixEntry.activate()
        val (_, c) = p22Controller(temp)
        c.seedPaper()
        c.paperPause()
        c.selectDestination(QuantDestination.SETTINGS)
        rule.captureFot("p22_settings_phone") { QuantOsScreen(controller = c, onBack = {}) }
    }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class P22TabletScreenshotsTest(private val matrixEntry: ScreenshotMatrix.Entry) {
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
    fun p22_ai_command_center_tablet() {
        matrixEntry.activate()
        val (_, c) = p22Controller(temp)
        c.seedResearch()
        c.runResearchCycle()
        c.selectMode(QuantMode.AI_COMMAND_CENTER)
        rule.captureFot("p22_ai_command_center_tablet") { QuantOsScreen(controller = c, onBack = {}) }
    }

    @Test
    fun p22_research_backtest_tablet() {
        matrixEntry.activate()
        val (_, c) = p22Controller(temp)
        c.runBacktest()
        c.runWalkForward()
        c.selectMode(QuantMode.RESEARCH)
        rule.captureFot("p22_research_backtest_tablet") { QuantOsScreen(controller = c, onBack = {}) }
    }

    @Test
    fun p22_template_studio_tablet() {
        matrixEntry.activate()
        val (_, c) = p22Controller(temp)
        c.evaluateTemplates()
        c.generateDrafts()
        c.selectDestination(QuantDestination.TEMPLATE_STUDIO)
        rule.captureFot("p22_template_studio_tablet") { QuantOsScreen(controller = c, onBack = {}) }
    }

    @Test
    fun p22_paper_trading_tablet() {
        matrixEntry.activate()
        val (_, c) = p22Controller(temp)
        c.seedPaper()
        c.selectDestination(QuantDestination.PAPER_TRADING)
        rule.captureFot("p22_paper_trading_tablet") { QuantOsScreen(controller = c, onBack = {}) }
    }
}
