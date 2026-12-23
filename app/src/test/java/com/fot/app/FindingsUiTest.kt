package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.p23.qx.QxLevelResearch
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Memory shows what research found and what did not hold. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class FindingsUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun whatDidNotHoldIsShownNextToWhatDid() {
        val dir = temp.newFolder()
        val c = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
        c.selectDestination(QuantDestination.SAVED_RESEARCH)
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        rule.onNode(hasText("No result yet.", substring = true)).assertExists()

        // Prices without memory: no level can hold more often than chance.
        assertTrue(c.studyLevels(c.importTestGold(20_000, pull = 0.0, seed = 4)) is QxLevelResearch.Result.Done)
        rule.waitForIdle()
        val all = c.p23Facade.researchMemory()
        assertTrue(all.isNotEmpty())
        rule.onNodeWithTag("finding_0").assertExists()
        val failed = rule.onAllNodesWithTag("findings_failed").fetchSemanticsNodes().size + rule.onAllNodesWithTag("findings_open").fetchSemanticsNodes().size
        assertTrue("the picture has more than the good results", failed > 0)
        val chip = if (rule.onAllNodesWithTag("findings_failed").fetchSemanticsNodes().isNotEmpty()) "findings_failed" to "Did not hold" else "findings_open" to "Undecided"
        rule.onNodeWithTag(chip.first).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("finding_0").assertExists()
        assertEquals("the list has only the chosen results", 0, rule.onAllNodes(hasText("Held · ", substring = true)).fetchSemanticsNodes().size)
    }
}
