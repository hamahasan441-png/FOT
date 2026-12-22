package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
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
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.IOException

/** Knowledge search and packs, from the controller and on the screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class H06KnowledgeTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private fun controller(dir: File, persist: Boolean): AutonomousController =
        AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = persist)

    private fun pack(version: Int, text: String) = """{"schema":1,"id":"mine","version":$version,"title":"My notes","publisher":"Owner","licence":"Own work","items":[
        {"id":"stops","subject":"EXECUTION","title":"Quasar stops","text":"$text","evidence":"REPORT","availableFrom":"2020-01-01"}]}"""

    @Test
    fun anImportedPackIsSearchedSurvivesARestartAndCanBeRemoved() {
        val dir = temp.newFolder()
        val c = controller(dir, persist = true)
        c.importKnowledgePack { pack(1, "Wide quasar stops.").byteInputStream() }
        assertTrue(c.message, c.message!!.startsWith("Installed 'My notes' version 1 with 1 entries"))
        c.knowledgeText = "quasar"
        c.searchKnowledge()
        assertEquals(listOf("mine@1#stops"), c.knowledgeResult!!.hits.map { it.ref })
        c.importKnowledgePack { pack(2, "Narrow quasar stops.").byteInputStream() }
        assertEquals("the visible result follows the new version", listOf("mine@2#stops"), c.knowledgeResult!!.hits.map { it.ref })

        val again = controller(dir, persist = true)
        again.knowledgeText = "quasar"
        again.searchKnowledge()
        assertEquals(listOf("mine@2#stops"), again.knowledgeResult!!.hits.map { it.ref })
        again.removeKnowledgePack("mine")
        assertEquals(0, again.knowledgeResult!!.matching)
    }

    @Test
    fun aFileThatCannotBeUsedInstallsNothingAndSaysWhy() {
        val c = controller(temp.newFolder(), persist = false)
        c.importKnowledgePack { throw IOException("gone") }
        assertTrue(c.message, c.message!!.contains("cannot be read"))
        c.importKnowledgePack { "timestamp,open\n1,2".byteInputStream() }
        assertTrue(c.message, c.message!!.contains("not a knowledge pack"))
        c.importKnowledgePack { ByteArray(4_100_000) { 32 }.inputStream() }
        assertTrue(c.message, c.message!!.contains("larger than 4 MB"))
        assertEquals(1, c.p23Facade.knowledgePacks.active().size)
    }

    @Test
    fun theScreenSearchesAndShowsSourceAndLimits() {
        val c = controller(temp.newFolder(), persist = false)
        c.selectDestination(QuantDestination.AI_INTELLIGENCE)
        c.importKnowledgePack { pack(1, "Wide quasar stops.").byteInputStream() }
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        assertNull(c.knowledgeResult)
        rule.onNodeWithTag("knowledge_pack_fot-core").assertExists()
        rule.onNodeWithTag("knowledge_import").assertExists()
        assertEquals("the pack of the app cannot be removed", 0, rule.onAllNodesWithTag("knowledge_remove_fot-core").fetchSemanticsNodes().size)

        rule.onNodeWithTag("knowledge_search_input").performScrollTo().performTextInput("support resistance")
        rule.onNodeWithTag("knowledge_search").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 10_000) { ShadowLooper.idleMainLooper(); c.knowledgeResult != null }
        rule.waitForIdle()
        rule.onNodeWithTag("knowledge_count").assertTextContains("found", substring = true)
        rule.onNodeWithTag("knowledge_hit_0").assertExists()
        assertEquals("fot-core@1#support-resistance-fx", c.knowledgeResult!!.hits.first().ref)

        rule.onNodeWithTag("knowledge_remove_mine").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("one tap removes nothing", 2, c.p23Facade.knowledgePacks.active().size)
        rule.onNodeWithTag("knowledge_remove_confirm_mine").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = 10_000) { ShadowLooper.idleMainLooper(); c.p23Facade.knowledgePacks.active().size == 1 }
    }
}
