package com.fot.app

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.fot.core.designsystem.theme.FotTheme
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

/** Two imported markets become one dataset that a mission can choose. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class SideBySideUiTest {
    @get:Rule val rule = mainThreadRule()
    @get:Rule val temp = TemporaryFolder()

    private fun shown(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun choose(list: String, text: String) {
        rule.onNodeWithTag(list).performScrollTo().performClick()
        rule.onNode(hasText(text, substring = true) and androidx.compose.ui.test.hasClickAction() and androidx.compose.ui.test.SemanticsMatcher("an entry of the list") { n ->
            n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.TestTag) { "" }.startsWith("dropdown_item_")
        }).performClick()
        rule.waitForIdle()
    }

    @Test fun `two markets are put side by side and the result is said`() {
        val c = AutonomousController(filesDir = temp.root, terminal = TerminalController(filesDir = temp.root))
        val first = c.importTestBars(600)
        c.selectDestination(QuantDestination.RESEARCH_DATA)
        rule.setContent { FotTheme { QuantOsScreen(controller = c) } }
        rule.waitUntil(10_000) { shown("side_by_side") && rule.onAllNodes(hasText("Import bars of two markets first.")).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(!shown("side_make"))

        val other = c.importTestBars(600, phase = 1.0, instrument = "GBPUSD")
        rule.waitUntil(10_000) { shown("side_make") }
        rule.onNodeWithTag("side_make").performScrollTo().assertIsNotEnabled()
        choose("side_first", "EURUSD 1H")
        choose("side_other", "GBPUSD 1H")
        rule.onNodeWithTag("side_make").performScrollTo().assertIsEnabled().performClick()
        rule.waitUntil(20_000) { shown("side_result") }
        rule.onNode(hasText("600 of them with a bar of GBPUSD", substring = true)).assertExists()

        val made = c.datasetCatalog!!.list().single { it.other != null }
        assertEquals(listOf("EURUSD", first, "GBPUSD", other), listOf(made.instrument, made.other!!.firstDatasetId, made.other!!.instrument, made.other!!.datasetId))
        assertEquals(1, c.datasetChoices().count { it.name.contains("with GBPUSD beside it") && it.selectable })
    }
}
