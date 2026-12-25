package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.AgentToolCall
import com.fot.core.p23.agent.ToolExecutionContext
import com.fot.core.p23.agent.ToolPermission
import com.fot.core.p23.agent.ToolResult
import com.fot.core.p23.qx.QxLevelResearch
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** From a study to the model that Master AI may use, on the Memory screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class LevelModelsUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private fun click(tag: String) = rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
    private fun waitUntil(condition: () -> Boolean) { rule.waitUntil(timeoutMillis = 60_000) { ShadowLooper.idleMainLooper(); condition() }; rule.waitForIdle() }
    private fun done(c: AutonomousController) = c.models.working == null && c.models.note != null

    @Test
    fun theOwnerChoosesAModelOnlyAfterItDidBetterOnNewBars() {
        val dir = temp.newFolder()
        val c = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
        val first = c.importTestGold(20_000, pull = 0.008, seed = 3)
        assertTrue(c.studyLevels(first) is QxLevelResearch.Result.Done)
        c.selectDestination(QuantDestination.LEARNING_CENTER)
        rule.setContent { QuantOsScreen(controller = c) }
        waitUntil { c.models.state?.versions?.size == 1 }
        rule.onNode(hasText("Not tested on new bars")).assertExists()

        click("model_test_1")
        waitUntil { done(c) }
        rule.onNode(hasText("There are no new bars of XAUUSD 5m", substring = true)).assertExists()
        assertEquals("a model without a test cannot be chosen", 0, rule.onAllNodesWithTag("model_use_1").fetchSemanticsNodes().size)

        c.importTestGold(40_000, pull = 0.008, seed = 3)
        click("model_test_1")
        waitUntil { done(c) && c.models.state!!.tests.isNotEmpty() }
        rule.onNode(hasText("Passed on new bars")).assertExists()
        rule.onNodeWithTag("model_calibration").assertExists()
        rule.onNodeWithTag("market_change").assertExists()
        click("market_change_open")
        rule.onNode(hasText("Size of a move in %")).assertExists()

        val context = ToolExecutionContext(permissions = setOf(ToolPermission.STRUCTURE_READ), nowMs = System.currentTimeMillis())
        fun ask() = c.p23Facade.invokeTool(AgentToolCall("ForecastLevel", "market_structure_researcher", mapOf("symbol" to c.activeSeries().symbol, "timeframe" to c.activeSeries().timeframe.label)), context)
        assertNull(c.models.state!!.inUse("XAUUSD", Timeframe.M5))
        click("model_use_1")
        waitUntil { done(c) && c.models.state!!.inUse("XAUUSD", Timeframe.M5)?.number == 1 }
        rule.onNode(hasText("In use")).assertExists()
        // The chart of a new installation shows demo prices.
        assertEquals("NO_FORECAST", (ask() as? ToolResult.Success ?: throw AssertionError("${ask()}")).output["status"])

        click("model_stop_1")
        waitUntil { done(c) && c.models.state!!.inUse("XAUUSD", Timeframe.M5) == null }
        rule.onNodeWithTag("model_use_1").assertExists()
    }
}
