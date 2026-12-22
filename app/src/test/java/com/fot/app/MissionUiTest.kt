package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.qx.mission.MissionState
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
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.Random

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class MissionUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private fun controller(dir: File) = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)

    /** Random test prices with the metadata of an imported gold history. */
    private fun import(c: AutonomousController, bars: Int): String {
        val random = Random(4)
        var price = 1_000.0
        val text = "timestamp,open,high,low,close,volume\n" + (0 until bars).joinToString("\n") { i ->
            val open = price
            var high = price
            var low = price
            repeat(12) { price += 0.5 * random.nextGaussian(); high = maxOf(high, price); low = minOf(low, price) }
            "${1_600_000_000_000L - 1_600_000_000_000L % 300_000L + i * 300_000L},$open,$high,$low,$price,100"
        }
        val request = CsvImportRequest(instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "T", source = "test", licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.M5,
            volumeSemantics = DatasetVolumeSemantics.TICK_COUNT, isSynthetic = false, instrumentType = InstrumentType.CFD)
        return (CsvDatasetImporter(c.datasetCatalog!!).import(text.byteInputStream(), request) as ImportResult.Success).manifest.datasetId
    }

    private fun show(c: AutonomousController) {
        c.selectDestination(QuantDestination.AI_INTELLIGENCE)
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()
    }

    private fun click(tag: String) = rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)

    private fun waitUntil(condition: () -> Boolean) = rule.waitUntil(timeoutMillis = 60_000) { ShadowLooper.idleMainLooper(); condition() }

    @Test
    fun oneSentenceRunsToAReportAndAShorterHistoryNeedsAnAnswer() {
        val c = controller(temp.newFolder())
        val dataset = import(c, 5_000)
        show(c)
        rule.onNodeWithTag("mission_start").assertIsNotEnabled()
        rule.onNodeWithTag("mission_text").performTextInput("Research one year of Gold M5 data and find a trend rule")
        click("mission_rules_1")
        click("mission_start")
        waitUntil { !c.missionRunning && c.mission?.state == MissionState.NEEDS_ANSWER }
        rule.waitForIdle()
        rule.onNode(hasText("17 of 365 days", substring = true)).assertExists()

        click("mission_shorter")
        waitUntil { !c.missionRunning && c.mission?.state != MissionState.NEEDS_ANSWER }
        rule.waitForIdle()
        val m = c.mission!!
        assertEquals("${m.state} ${m.message}", MissionState.COMPLETE, m.state)
        rule.onNodeWithTag("mission_conclusion").assertExists()
        // The rows show exactly the rules that the mission wrote; random prices may give none.
        m.candidates.forEach { rule.onNodeWithTag("mission_rule_${it.number}").assertExists() }
        assertTrue("a trend rule is always tested", m.candidates.any { it.verdict.isNotEmpty() })
        click("mission_steps")
        rule.onNodeWithTag("mission_step_report").assertExists()
        click("mission_report")
        rule.onNodeWithTag("mission_report_text").assertExists()
        assertEquals("the reserved bars are closed for every other research", m.data!!.holdoutFromMs, c.qxDevelopmentLimit(dataset))
        assertTrue(c.missions.any { it.id == m.id })
    }

    @Test
    fun aMissionWaitsForDataSurvivesARestartAndCanBeCancelled() {
        val dir = temp.newFolder()
        val c = controller(dir)
        show(c)
        rule.onNodeWithTag("mission_text").performTextInput("Gold M5: find a trend rule")
        click("mission_start")
        waitUntil { !c.missionRunning && c.mission?.state == MissionState.NEEDS_DATA }
        rule.waitForIdle()
        rule.onNode(hasText("No dataset for gold 5m", substring = true)).assertExists()

        val again = controller(dir)
        again.loadMissions()
        waitUntil { again.mission != null }
        assertEquals(c.mission!!.id, again.mission!!.id)
        again.cancelMission(again.mission!!.id)
        waitUntil { again.mission?.state == MissionState.CANCELLED }
        assertEquals(1, again.missions.size)
    }

    @Test
    fun aPaidRequestNeedsConsentAndALimit() {
        val c = controller(temp.newFolder())
        show(c)
        rule.onNodeWithTag("mission_text").performTextInput("Gold M5: find a trend rule")
        click("mission_ai_1")
        rule.waitForIdle()
        rule.onNodeWithTag("mission_model").performTextInput("vendor/model")
        click("mission_start")
        rule.waitForIdle()
        rule.onNode(hasText("Agree to the AI requests", substring = true)).assertExists()
        click("mission_consent")
        rule.waitForIdle()
        click("mission_start")
        rule.waitForIdle()
        rule.onNode(hasText("Enter the highest cost", substring = true)).assertExists()
        assertEquals(null, c.mission)
    }
}
