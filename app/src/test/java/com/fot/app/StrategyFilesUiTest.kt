package com.fot.app

import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import com.fot.core.designsystem.theme.FotTheme
import com.fot.feature.workspace.terminal.StrategyBuilderScreen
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
import org.robolectric.shadows.ShadowLooper
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class StrategyFilesUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    /** The strategies of the owner went with the app when it was closed, although it said that they were saved (DEF-047). */
    @Test
    fun aBuiltStrategyIsThereAfterARestart() {
        val dir = temp.newFolder()
        fun open() = TerminalController(filesDir = dir)
        val first = open()
        first.buildCustomStrategyFromDraft()
        val made = first.customStrategies.single()
        val second = open()
        assertEquals(listOf(made), second.customStrategies)
        second.runBacktest(made.id)
        assertEquals(made.id, second.backtest!!.strategy.id)
        second.buildCustomStrategyFromDraft()
        assertEquals(listOf("1.0.1", "1.0.2"), second.customStrategies.map { it.version })
        assertEquals(2, second.customStrategies.map { it.id }.distinct().size)
    }

    @Test
    fun aStrategyGoesToAFileAndComesBackFromIt() {
        val file = File(temp.newFolder(), "s.json")
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                    if (contract is ActivityResultContracts.CreateDocument) file.createNewFile()
                    dispatchResult(requestCode, Uri.fromFile(file))
                }
            }
        }
        val c = TerminalController(filesDir = temp.newFolder(), persist = false)
        c.buildCustomStrategyFromDraft()
        val made = c.customStrategies.single()
        rule.setContent { CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) { FotTheme { StrategyBuilderScreen(controller = c, onBack = {}) } } }
        fun tap(tag: String) = rule.onNodeWithTag(tag).performScrollTo().performClick()
        fun said(text: String) = rule.waitUntil(10_000) { ShadowLooper.idleMainLooper(); c.builderMessage.orEmpty().contains(text) }

        tap("builder_export")
        said("Wrote ${made.name}")
        tap("builder_import")
        said("is here already")
        tap("builder_delete")
        assertEquals("the first tap only asks", 1, c.customStrategies.size)
        tap("builder_delete")
        assertTrue(c.customStrategies.isEmpty())
        rule.onNodeWithTag("builder_delete").assertDoesNotExist()
        tap("builder_import")
        said("no proof")
        assertEquals(listOf(made), c.customStrategies)
        assertEquals(made.id, c.selectedStrategyId)

        // Other rules under the same ID do not replace what is there.
        file.writeText(file.readText().replace("\"minRiskReward\": 1.2", "\"minRiskReward\": 1.3"))
        tap("builder_import")
        said("no proof")
        rule.waitUntil(10_000) { ShadowLooper.idleMainLooper(); c.customStrategies.size == 2 }
        assertEquals(listOf(made.id, "${made.id}.2"), c.customStrategies.map { it.id })
        file.writeText("nothing")
        tap("builder_import")
        said("no strategy file")
        assertEquals(2, c.customStrategies.size)
    }
}
