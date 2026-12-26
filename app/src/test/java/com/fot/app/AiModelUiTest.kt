package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.fot.core.p23.omega.ai.AiModelPrice
import com.fot.core.p23.omega.ai.AiProvider
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantSettingsSections
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** The card in Settings that chooses the one AI model. No request leaves the test, and the test computer has no key store. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class AiModelUiTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    @get:Rule val temp = TemporaryFolder()

    private fun controller(dir: File) = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun waitUntil(condition: () -> Boolean) { rule.waitUntil(timeoutMillis = 60_000) { ShadowLooper.idleMainLooper(); condition() }; rule.waitForIdle() }

    @Test fun theOwnerWritesWhatEveryTaskShouldKnow() {
        val dir = temp.newFolder()
        val c = controller(dir)
        rule.setContent { QuantSettingsSections(c) }
        rule.waitForIdle()
        rule.onNodeWithTag("master_ai_about_save").assertIsNotEnabled()
        rule.onNodeWithTag("master_ai_about").performTextInput("I want short answers. My key is sk-abcdefghijkl123.")
        click("master_ai_about_save")
        val stored = "I want short answers. My key is [REDACTED_KEY]."
        assertEquals("a key is never stored here", stored, c.chat.settings.about)
        rule.onNodeWithTag("master_ai_about").assertTextContains(stored)
        rule.onNodeWithTag("master_ai_about_save").assertIsNotEnabled()
        waitUntil { File(dir, "p23").walk().plus(dir.walk()).any { it.name == "master_ai_settings.json" && "short answers" in it.readText() } }
        assertEquals(stored, controller(dir).chat.settings.about)
        rule.onNodeWithTag("master_ai_about").performTextReplacement("")
        click("master_ai_about_save")
        assertEquals("", c.chat.settings.about)
    }

    @Test fun anotherProviderNeedsItsPricesAndANewConsent() {
        val dir = temp.newFolder()
        val c = controller(dir)
        c.chat.changeSettings(c.chat.settings.copy(model = "vendor/model", limitUsd = "2.50", answerAtOnce = true))
        rule.setContent { QuantSettingsSections(c) }
        rule.waitForIdle()
        rule.onNodeWithTag("ai_price_input").assertDoesNotExist()
        rule.onNodeWithTag("master_ai_save").assertIsNotEnabled()

        for (p in AiProvider.entries.drop(1)) {
            click("ai_provider_${p.name}")
            rule.onNode(hasText(p.host, substring = true)).assertExists()
            rule.onNodeWithTag("ai_key_state").assertTextContains("No key of ${p.label} is stored.")
        }
        assertEquals("a look at a provider changes nothing", "vendor/model", c.chat.settings.model)
        assertTrue(c.chat.settings.mayAnswerAtOnce)

        click("ai_provider_GEMINI")
        rule.onNodeWithTag("master_ai_model").performTextInput("gemini-2.5-pro")
        rule.onNodeWithTag("master_ai_save").assertIsNotEnabled()
        rule.onNodeWithTag("ai_price_input").performTextInput("1,25")
        rule.onNodeWithTag("ai_price_output").performTextInput("10")
        rule.onNodeWithTag("master_ai_save").assertIsNotEnabled()
        rule.onNode(hasText("Write a number such as 2.50.", substring = true)).assertExists()
        rule.onNodeWithTag("ai_price_input").performTextReplacement("1.25")
        rule.onNodeWithTag("master_ai_save").assertIsEnabled()
        click("master_ai_save")
        assertEquals("gemini:gemini-2.5-pro", c.chat.settings.model)
        assertEquals(listOf(AiModelPrice("gemini:gemini-2.5-pro", "1.25", "10")), c.chat.settings.prices)
        assertFalse("another model needs a new consent", c.chat.settings.mayAnswerAtOnce)

        waitUntil { controller(dir).chat.settings == c.chat.settings }
        click("ai_provider_OPENROUTER")
        rule.onNodeWithTag("master_ai_model").performTextInput("vendor/model")
        click("master_ai_save")
        assertEquals("the price stays for the way back", 1, c.chat.settings.prices.size)
        click("ai_provider_GEMINI")
        rule.onNodeWithTag("master_ai_model").performTextInput("gemini-2.5-pro")
        rule.onNodeWithTag("ai_price_input").assertTextContains("1.25")
    }

    @Test fun aNameThatCanChangeItsMeaningIsNotSaved() {
        val c = controller(temp.newFolder())
        rule.setContent { QuantSettingsSections(c) }
        rule.waitForIdle()
        rule.onNodeWithTag("master_ai_model").performTextInput("model without vendor")
        rule.onNodeWithTag("master_ai_save").assertIsNotEnabled()
        click("ai_provider_OPENAI")
        rule.onNodeWithTag("ai_price_input").assertExists()
        rule.onNodeWithTag("master_ai_model").performTextReplacement("gpt-5-latest")
        rule.onNodeWithTag("ai_price_find").assertIsNotEnabled()
        rule.onNodeWithTag("master_ai_save").assertIsNotEnabled()
        assertEquals("", c.chat.settings.model)
    }

    @Test fun theKeyLeavesTheScreenAtOnceAndNoOtherTextHoldsIt() {
        val secret = "sk-test-0123456789abcdef"
        val c = controller(temp.newFolder())
        rule.setContent { QuantSettingsSections(c) }
        rule.waitForIdle()
        click("ai_provider_ANTHROPIC")
        rule.onNodeWithTag("ai_key_save").assertIsNotEnabled()
        rule.onNodeWithTag("ai_key").performTextInput(secret)
        rule.onNodeWithTag("ai_key").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        assertEquals("the screen shows dots", "•".repeat(secret.length), rule.onNodeWithTag("ai_key").fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        click("ai_key_save")
        // The test computer has no key store, so the honest answer is that nothing was stored.
        waitUntil { rule.onAllNodesWithTag("ai_key_message").fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasText("The key could not be stored.", substring = true)).assertExists()
        rule.onNodeWithTag("ai_key_save").assertIsNotEnabled()
        rule.onNodeWithTag("ai_key_check").assertIsNotEnabled()
        rule.onNodeWithTag("ai_key_remove").assertIsNotEnabled()
        assertTrue(rule.onAllNodes(hasText(secret, substring = true)).fetchSemanticsNodes().isEmpty())
        click("ai_provider_OPENAI")
        assertTrue("the words belong to the other provider", rule.onAllNodesWithTag("ai_key_message").fetchSemanticsNodes().isEmpty())
    }
}
