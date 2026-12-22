package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class FactorMarketUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private fun import(c: AutonomousController, k: Int): String {
        val text = "timestamp,open,high,low,close,volume,turnover,taker_buy_volume\n" + (0 until 20).joinToString("\n") { i ->
            val p = 100.0 + k + i % 5
            "${1_600_000_000_000L + i * 3_600_000L},$p,${p + 2},${p - 2},${p + 1},10,${10 * p},4"
        }
        val request = CsvImportRequest(instrument = "COIN$k", assetClass = AssetClass.CRYPTO, venue = "T", source = "test",
            licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.H1, volumeSemantics = DatasetVolumeSemantics.EXCHANGE,
            isSynthetic = false, instrumentType = InstrumentType.SPOT)
        return (CsvDatasetImporter(c.datasetCatalog!!).import(text.byteInputStream(), request) as ImportResult.Success).manifest.datasetId
    }

    /** Random test prices, long enough for both parts of a comparison. */
    private fun importLong(c: AutonomousController, k: Int): String {
        val random = java.util.Random(k.toLong())
        var price = 100.0
        val text = "timestamp,open,high,low,close,volume\n" + (0 until 420).joinToString("\n") { i ->
            val open = price
            price += random.nextGaussian() * 0.5
            "${1_600_000_000_000L - 1_600_000_000_000L % 3_600_000L + i * 3_600_000L},$open,${maxOf(open, price) + 0.2},${minOf(open, price) - 0.2},$price,${100 + random.nextInt(50)}"
        }
        val request = CsvImportRequest(instrument = "LONG$k", assetClass = AssetClass.CRYPTO, venue = "T", source = "test",
            licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.H1, volumeSemantics = DatasetVolumeSemantics.EXCHANGE,
            isSynthetic = false, instrumentType = InstrumentType.SPOT)
        return (CsvDatasetImporter(c.datasetCatalog!!).import(text.byteInputStream(), request) as ImportResult.Success).manifest.datasetId
    }

    @Test
    fun aComparedFactorOpensInTheTestForm() {
        val dir = temp.newFolder()
        val c = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
        val first = (0..4).map { importLong(c, it) }.first()
        c.selectDataset(DatasetSource.Catalog(first))
        c.selectDestination(QuantDestination.AI_INTELLIGENCE)
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()
        runAndWaitFor("Trials counted for this dataset")
        rule.onAllNodes(hasText("on LONG0", substring = true) and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNode(hasText("compared signals", substring = true)).assertExists()
        rule.onNode(hasText("only later bars can give an independent check", substring = true)).assertExists()
        rule.onNodeWithTag("qx_freeze_research_plan").assertExists()
    }

    private fun runAndWaitFor(text: String) {
        rule.onNodeWithTag("factor_market_run").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = 30_000) {
            ShadowLooper.idleMainLooper()
            rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun theComparisonReadsImportedDatasetsAndSaysWhatIsMissing() {
        val dir = temp.newFolder()
        val c = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
        val first = import(c, 0)
        for (k in 1..3) import(c, k)
        c.selectDataset(DatasetSource.Catalog(first))
        c.selectDestination(QuantDestination.AI_INTELLIGENCE)
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()
        runAndWaitFor("The catalog has 4.")
        import(c, 4)
        // Five instruments are enough for a panel, but twenty bars are not enough for a result.
        runAndWaitFor("Not enough history")
        rule.onNode(hasText("COIN0, COIN1", substring = true)).assertExists()
    }
}
