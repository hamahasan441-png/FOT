package com.fot.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.DatasetChoiceList
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * V5 H02 baselines: the dataset picker list (empty catalog, several entries, a quarantined entry) and
 * the Backtest Lab report headers showing catalog provenance, across the G01 window matrix.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class H02DatasetPickerScreenshotsTest(private val matrixEntry: ScreenshotMatrix.Entry) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun matrix(): List<Array<Any>> = ScreenshotMatrix.parameterRows()
    }

    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    private fun controller(): AutonomousController {
        val dir = temp.newFolder()
        val terminal = TerminalController(filesDir = dir, persist = false)
        return AutonomousController(filesDir = dir, terminal = terminal, persist = true)
    }

    private fun captureList(name: String, c: AutonomousController) {
        val choices = c.datasetChoices()
        val selected = c.selectedDatasetChoice(choices).key
        rule.captureFot(name) {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) {
                DatasetChoiceList(choices, selected) {}
            }
        }
    }

    @Test
    fun h02_dataset_list_empty() {
        matrixEntry.activate()
        captureList("h02_dataset_list_empty", controller())
    }

    @Test
    fun h02_dataset_list_entries() {
        matrixEntry.activate()
        val c = controller()
        val a = c.importTestBars(rows = 300, phase = 0.0, licence = DatasetLicence.PUBLIC_TERMS)
        c.importTestBars(rows = 200, phase = 1.0, licence = DatasetLicence.USER_ASSERTED_LICENSED, instrument = "XAUUSD")
        c.importTestBars(rows = 120, phase = 2.0, licence = DatasetLicence.UNKNOWN, instrument = "GBPUSD")
        c.selectDataset(DatasetSource.Catalog(a))
        captureList("h02_dataset_list_entries", c)
    }

    @Test
    fun h02_dataset_list_quarantined() {
        matrixEntry.activate()
        val c = controller()
        c.importTestBars(rows = 300, phase = 0.0)
        val q = c.importTestBars(rows = 150, phase = 3.0, instrument = "USDJPY")
        c.datasetCatalog!!.quarantine(q, "screenshot fixture")
        captureList("h02_dataset_list_quarantined", c)
    }

    @Test
    fun h02_backtest_lab_catalog_provenance() {
        matrixEntry.activate()
        val c = controller()
        val id = c.importTestBars(rows = 600)
        c.selectDataset(DatasetSource.Catalog(id))
        c.runBacktest()
        c.runWalkForward()
        c.openDatasetReplay()
        c.stepDatasetReplay(40)
        c.selectDestination(QuantDestination.BACKTEST_LAB)
        rule.captureFot("h02_backtest_lab_catalog_provenance") { QuantOsScreen(controller = c, onBack = {}) }
    }
}
