package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.fot.core.autonomous.execution.DatasetSource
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

/** From a formula search to a rule in the test form, and the overview of the 67 roles. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class FormulaUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private fun controller(): AutonomousController {
        val dir = temp.newFolder()
        return AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
    }

    private fun show(c: AutonomousController, section: QuantDestination) {
        c.selectDestination(section)
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
    }

    private fun click(tag: String) = rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
    private fun waitUntil(condition: () -> Boolean) { rule.waitUntil(timeoutMillis = 60_000) { ShadowLooper.idleMainLooper(); condition() }; rule.waitForIdle() }
    private fun texts(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    @Test
    fun aFoundFormulaOpensInTheTestForm() {
        val c = controller()
        c.selectDataset(DatasetSource.Catalog(c.importTestGold(20_000, pull = 0.01)))
        show(c, QuantDestination.DISCOVERY)
        click("formula_search")
        waitUntil { c.formulas.working == null && c.formulas.note != null }
        assertTrue(c.formulas.note!!.second, c.formulas.result!!.second.search.held.isNotEmpty())
        assertNull("the progress ends with the search", c.formulas.progress)
        assertEquals("the first formula is open", 1, texts("Lowest fifth"))
        assertTrue(texts("held equal") >= 4)
        assertTrue(c.p23Facade.memoryStore.all().any { it.strategyVersion == "formula:search" })
        click("formula_test_0")
        rule.waitForIdle()
        rule.onNode(hasText("score(60) of", substring = true)).assertExists()

        click("formula_chart_0")
        waitUntil { c.terminal.state.activePane().indicators.any { it.formula != null } }
        val pane = c.terminal.state.activePane()
        val line = pane.indicators.single { it.formula != null }
        assertTrue(line.formula in c.formulas.result!!.second.search.found.map { it.result.expression.text })
        assertTrue("the chart has its values", c.terminal.indicatorResult(pane, line)!!.outputs.single().values.takeLast(100).all { it != null })

        rule.onNodeWithTag("formula_text").performTextInput("close / delay(close, 30)")
        click("formula_examine")
        waitUntil { c.formulas.working == null && c.formulas.result?.second?.search?.found?.size == 1 }
        assertEquals("close / delay(close, 30)", c.formulas.result!!.second.search.found.single().result.expression.text)
    }

    @Test
    fun aWrongFormulaIsRefusedWithItsReason() {
        val c = controller()
        c.selectDataset(DatasetSource.Catalog(c.importTestGold(8_000)))
        show(c, QuantDestination.DISCOVERY)
        rule.onNodeWithTag("formula_examine").assertIsNotEnabled()
        rule.onNodeWithTag("formula_text").performTextInput("rank(close)")
        click("formula_examine")
        waitUntil { c.formulas.working == null && c.formulas.note != null }
        assertTrue(texts("compares several instruments") > 0)
        assertNull(c.formulas.result)
    }

    @Test
    fun theOwnerSeesWhichRolesWorkAndWhatTheOthersNeed() {
        show(controller(), QuantDestination.SPECIALISTS)
        assertEquals(0, rule.onAllNodesWithTag("specialist_B30").fetchSemanticsNodes().size)
        click("specialists")
        rule.waitForIdle()
        rule.onNodeWithTag("specialist_B30").assertExists()
        click("specialists_flow")
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithTag("specialist_B30").fetchSemanticsNodes().size)
        rule.onNodeWithTag("specialist_B13").assertExists()
        assertTrue(texts("Live crypto markets only.") > 0)
        click("specialists_market")
        rule.waitForIdle()
        rule.onNodeWithTag("specialist_B10").assertExists()
        assertEquals(1, texts("Needs a news source."))
    }
}
