package com.fot.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.fot.core.model.FotDestinations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The owner can speak on every screen. The words are a text to check first, and writing always works. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class VoiceUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var nav: NavHostController

    private fun launch() {
        rule.setContent { nav = rememberNavController(); FotApp(uiState = FotUiState(), navController = nav) }
        rule.waitForIdle()
    }
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun count(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun answer(result: Int, vararg words: String) {
        val request = shadowOf(rule.activity).nextStartedActivityForResult
        assertNotNull("the speech app was asked", request)
        assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, request.intent.action)
        rule.runOnUiThread { shadowOf(rule.activity).receiveResult(request.intent, result, Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf(*words))) }
        rule.waitForIdle()
    }

    @Test
    fun theOwnerSpeaksOnEveryScreenAndChecksTheWordsBeforeTheyAreSent() {
        launch()
        val places = listOf("terminal" to "fot_speak", "research/discovery" to "fot_speak", "settings" to "fot_speak", FotDestinations.LAB_ROUTE to "lab_speak")
        for ((route, button) in places) {
            rule.runOnIdle { nav.navigate(route) { launchSingleTop = true } }
            rule.waitForIdle()
            assertEquals("$route: one button", 1, count(button))
            assertEquals("$route: closed before", 0, count("chat_input"))
            click(button)
            assertEquals("$route: nothing opens before there are words", 0, count("chat_input"))
            answer(Activity.RESULT_OK, "What is the trend on $route?")
            rule.onNode(hasText("What is the trend on $route?")).assertExists()
            rule.onNodeWithTag("chat_transcript").assertExists()
            assertEquals("$route: nothing was sent", 0, count("chat_busy"))
            assertTrue(FotControllers.shared(ApplicationProvider.getApplicationContext()).autonomous.chat.messages.isEmpty())
            click("chat_discard")
            assertEquals(0, count("chat_transcript"))
            rule.onNode(hasText("What is the trend on $route?")).assertDoesNotExist()
            click("master_ai_close")
        }
    }

    @Test
    fun aStoppedInputChangesNothingAndAPhoneWithoutASpeechAppTakesText() {
        launch()
        click("fot_speak")
        answer(Activity.RESULT_CANCELED)
        assertEquals("the owner went back", 0, count("chat_input"))

        val context = ApplicationProvider.getApplicationContext<Context>()
        shadowOf(rule.activity.application).checkActivities(true)
        click("fot_speak")
        assertNull(shadowOf(rule.activity).nextStartedActivityForResult)
        rule.onNodeWithTag("chat_input").assertExists()
        rule.onNode(hasText("has no app that understands speech", substring = true)).assertExists()
        assertEquals(0, count("chat_transcript"))

        val asked = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertFalse("the speech app holds the microphone", Manifest.permission.RECORD_AUDIO in asked)
    }
}

/** On a wide screen the button stands in the top bar. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class VoiceWideTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aWideScreenHasOneButtonToo() {
        rule.setContent { FotApp(uiState = FotUiState(), navController = rememberNavController()) }
        rule.waitForIdle()
        assertEquals(1, rule.onAllNodesWithTag("fot_speak", useUnmergedTree = true).fetchSemanticsNodes().size)
    }
}
