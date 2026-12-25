package com.fot.app

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.compose.rememberNavController
import com.fot.core.model.layout.LayoutStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File

/**
 * The speed measurements need a device, so no build notices when a screen that they look for is gone. This test walks the
 * same way through the same names, which it reads from their source (DEF-046).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class JourneyTagsTest {
    @get:Rule val rule = createComposeRule()

    @After fun dropStores() = LayoutStore.dropSharedInstances()

    private val tags = File("../benchmark/src/main/java/com/fot/benchmark/FotJourneys.kt").readText()
        .let { Regex("const val ([A-Z_]+) = \"([a-z_]+)\"").findAll(it).associate { m -> m.groupValues[1] to m.groupValues[2] } }

    @Test
    fun everyNameOfTheJourneysLeadsThroughTheApp() {
        assertEquals(setOf("DEMO", "CHART", "RESEARCH", "SECTIONS", "BACKTEST_LAB", "BACKTEST_CONTENT", "RUN_BACKTEST", "MESSAGE"), tags.keys)
        fun node(name: String) = rule.onNodeWithTag(tags.getValue(name))
        fun chart() = rule.onAllNodes(hasContentDescription("Interactive chart", substring = true)).fetchSemanticsNodes().isNotEmpty()
        rule.setContent { FotApp(uiState = FotUiState(), navController = rememberNavController(), askForMarket = true) }
        rule.waitForIdle()
        assertFalse("a new phone shows no made-up prices by itself", chart())
        node("DEMO").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(chart())
        node("RESEARCH").performClick()
        node("SECTIONS").performClick()
        node("BACKTEST_LAB").performScrollTo().performClick()
        node("BACKTEST_CONTENT").assertExists()
        node("RUN_BACKTEST").performScrollTo().performClick()
        // The result is published on the main thread, which stands still here until it is asked to go on.
        fun wait(until: () -> Boolean) = rule.waitUntil(30_000) { ShadowLooper.idleMainLooper(); until() }
        wait(::chart)
        node("RESEARCH").performClick()
        wait {
            rule.onAllNodesWithTag(tags.getValue("MESSAGE")).fetchSemanticsNodes().any { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { "Backtest Lab run" in it.text } }
        }
        node("CHART").performClick()
        rule.waitForIdle()
        assertTrue(chart())
    }
}
