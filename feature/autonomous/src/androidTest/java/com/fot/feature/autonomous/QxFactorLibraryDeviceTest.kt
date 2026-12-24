package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.ResolvedDataset
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.qx.QxDatasetInput
import com.fot.core.p23.qx.QxHistoricalInput
import com.fot.core.p23.qx.QxSnapshotStudy
import org.junit.Rule
import org.junit.Test

class QxFactorLibraryDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun searchBundledCatalogAndSwitchFromTickCountToExchangeVolume() {
        val start = 1_800_000_000_000L
        val candles = (0 until 96).map { i ->
            val close = 100.0 + i % 7
            Candle(start + i * 300_000L, close, close + 1, close - 1, close, 10.0)
        }
        fun fixture(kind: DatasetVolumeSemantics): QxSnapshotStudy {
            val source = DatasetSource.Catalog("device-fixture")
            val series = MarketSeries("TEST", Timeframe.M5, candles, isSynthetic = false,
                volumeSemantics = kind.label, volumeAvailable = true, datasetId = source.datasetId)
            val provenance = DatasetProvenance(source.datasetId, "UI test fixture", 2,
                DatasetFingerprint.v2(candles, 5, true), "TEST_FIXTURE", false, source)
            val ready = QxHistoricalInput.prepare(source, ResolvedDataset(series, provenance)) as QxDatasetInput.Ready
            return QxSnapshotStudy.inspect(ready)
        }
        val tick = fixture(DatasetVolumeSemantics.TICK_COUNT)
        val exchange = fixture(DatasetVolumeSemantics.EXCHANGE)
        val current = mutableStateOf(tick)
        compose.setContent {
            FotTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) { QxFactorLibrary(current.value) }
            }
        }
        compose.onNodeWithTag("qx_open_zoo").performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextReplacement("qlib158_vma5")
        compose.onNodeWithText("1 / 487").assertExists()
        compose.onNodeWithText("Requires a historical catalog dataset", substring = true).assertExists()
        compose.onNodeWithText("Compare factor with subsequent returns").assertDoesNotExist()
        compose.runOnIdle { current.value = exchange }
        compose.onNodeWithText("1.00000").assertExists()
        compose.onNodeWithText("Compare factor with subsequent returns").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("The factor or forward returns have constant ranks.").fetchSemanticsNodes().isNotEmpty()
        }
    }
}
