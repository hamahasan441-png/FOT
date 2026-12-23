package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import com.fot.core.p23.zoo.CatalogKind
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

/** The owner sees what FOT has, every thing once, and finds a thing by any of its names. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xhdpi")
class CatalogUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun there(tag: String) = rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(what: () -> Boolean) { rule.waitUntil(timeoutMillis = 30_000) { ShadowLooper.idleMainLooper(); what() }; rule.waitForIdle() }
    private fun text(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString()
    private fun says(row: Int, words: String) = rule.onAllNodes(hasText(words, substring = true) and hasAnyAncestor(hasTestTag("catalog_entry_$row"))).fetchSemanticsNodes().isNotEmpty()

    @Test fun everyThingIsThereOnceAndIsFoundByEveryName() {
        val dir = temp.newFolder()
        val c = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false, wallClockMs = { NOW }), persist = true)
        c.selectDestination(QuantDestination.KNOWLEDGE)
        rule.setContent { QuantOsScreen(controller = c, onOpenChart = {}) }
        waitFor { there("catalog_count") }
        assertEquals("372 different under 434 names", text("catalog_count"))
        for (kind in CatalogKind.entries) {
            click("catalog_${kind.name}")
            val tile = rule.onNodeWithTag("catalog_${kind.name}").fetchSemanticsNode().config
            assertTrue("$kind", tile.getOrNull(SemanticsProperties.ContentDescription)!!.single().startsWith(kind.label))
            assertEquals("Selected", tile.getOrNull(SemanticsProperties.StateDescription))
        }

        click("catalog_INDICATOR")
        assertTrue(there("catalog_entry_5") && !there("catalog_entry_6"))
        click("catalog_more")
        assertTrue(there("catalog_entry_6"))
        rule.onNodeWithTag("catalog_search").performTextReplacement("standard deviation bands")
        rule.waitForIdle()
        assertTrue(says(0, "Bollinger Bands") && says(0, "Same as Standard Deviation Bands") && !there("catalog_entry_1"))
        rule.onNodeWithTag("catalog_search").performTextReplacement("nothing has this name")
        rule.waitForIdle()
        assertTrue(!there("catalog_entry_0"))

        // What the owner stores is there at once.
        click("catalog_ALPHA")
        assertNull(c.scans.keep("stretch", "(close - mean(close, 17)) / std(close, 23) * delta(low, 3)"))
        waitFor { text("catalog_count").startsWith("373 different") }
        rule.onNodeWithTag("catalog_search").performTextReplacement("my.stretch")
        rule.waitForIdle()
        assertTrue(says(0, "my.stretch@1"))
    }

    private companion object { const val NOW = 1_797_292_800_000L }
}
