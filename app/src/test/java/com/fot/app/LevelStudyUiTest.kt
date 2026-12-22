package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.Random

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class LevelStudyUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    /** Random test prices. */
    private fun import(c: AutonomousController, bars: Int): String {
        val random = Random(4)
        var price = 1_000.0
        val text = "timestamp,open,high,low,close,volume\n" + (0 until bars).joinToString("\n") { i ->
            val open = price
            var high = price
            var low = price
            repeat(24) { price += 0.2 * random.nextGaussian(); high = maxOf(high, price); low = minOf(low, price) }
            "${1_600_000_000_000L - 1_600_000_000_000L % 3_600_000L + i * 3_600_000L},$open,$high,$low,$price,${100 + random.nextInt(50)}"
        }
        val request = CsvImportRequest(instrument = "COIN", assetClass = AssetClass.CRYPTO, venue = "T", source = "test",
            licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.H1, volumeSemantics = DatasetVolumeSemantics.EXCHANGE,
            isSynthetic = false, instrumentType = InstrumentType.SPOT)
        return (CsvDatasetImporter(c.datasetCatalog!!).import(text.byteInputStream(), request) as ImportResult.Success).manifest.datasetId
    }

    private fun open(bars: Int?): AutonomousController {
        val dir = temp.newFolder()
        val c = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
        if (bars != null) c.selectDataset(DatasetSource.Catalog(import(c, bars)))
        c.selectDestination(QuantDestination.AI_INTELLIGENCE)
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()
        return c
    }

    private fun runAndWaitFor(text: String) {
        rule.onNodeWithTag("level_study_run").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = 30_000) {
            ShadowLooper.idleMainLooper()
            rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun theAnswerIsShownStoredAndOpensInTheTestForm() {
        val c = open(5_000)
        runAndWaitFor("Trials counted for this dataset")
        rule.onNode(hasText("expected by chance", substring = true) and hasText("First part", substring = true)).assertExists()
        rule.onNodeWithTag("level_bin_0").assertExists()
        assertTrue(c.p23Facade.memoryStore.all().any { it.strategyVersion == "level:visit" })
        rule.onNodeWithTag("level_test_plain").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNode(hasText("visit to a support that holds", substring = true)).assertExists()
        rule.onNodeWithTag("qx_freeze_research_plan").assertExists()
    }

    @Test
    fun aShortHistoryIsRefusedWithItsCount() {
        open(200)
        runAndWaitFor("The study needs 120")
    }

    @Test
    fun withoutADatasetThereIsNothingToStudy() {
        open(null)
        rule.onNodeWithTag("level_study_run").assertIsNotEnabled()
    }
}
