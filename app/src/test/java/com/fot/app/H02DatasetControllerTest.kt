package com.fot.app

import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.QuarantineResult
import com.fot.core.p23.qx.QxPlanResult
import com.fot.core.p23.qx.QxResearchIdea
import com.fot.core.p23.qx.QxResearchRequest
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.DatasetChoice
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** V5 H02: the dataset picker's controller path (selection, resolution, provenance, no silent fallback). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class H02DatasetControllerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun controller(): AutonomousController {
        val dir = temp.newFolder()
        val terminal = TerminalController(filesDir = dir, persist = false)
        return AutonomousController(filesDir = dir, terminal = terminal, persist = true)
    }

    @Test
    fun defaultIsTheSharedChartSeriesWithDerivedSyntheticProvenance() {
        val c = controller()
        assertNull(c.selectedDataset)
        val choices = c.datasetChoices()
        assertEquals(listOf(DatasetChoice.CHART_KEY, DatasetChoice.SYNTHETIC_KEY), choices.map { it.key })
        assertTrue(choices.all { it.selectable })
        assertEquals(DatasetChoice.CHART_KEY, c.selectedDatasetChoice(choices).key)

        c.runBacktest()
        val provenance = c.latestBacktest!!.provenance!!
        assertTrue(provenance.isSynthetic)
        assertEquals(DatasetProvenance.LICENCE_SYNTHETIC, provenance.licence)
        assertTrue(provenance.datasetId.startsWith("synthetic:"))
    }

    @Test
    fun aZipWithBi5FilesOfGoldBecomesADatasetWithItsSpread() {
        val file = java.util.Base64.getDecoder().decode("XQAAgAD//////////wAAYARoqGuXEbjqvX8fnJnGnVoq2gu+3yFx0UbODC4j1syhhI1tYQ6JPfsdb4A=")
        val zip = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(zip).use { it.putNextEntry(java.util.zip.ZipEntry("XAUUSD/2024/05/03/00h_ticks.bi5")); it.write(file) }
        val c = controller()
        val request = CsvImportRequest("XAUUSD", AssetClass.METAL, "Dukascopy", "unit-test", DatasetLicence.USER_ASSERTED_LICENSED, timeframe = Timeframe.M1, isSynthetic = false)
        val result = c.importDataset({ zip.toByteArray().inputStream() }, zip.size().toLong(), request)
        val m = (result as ImportResult.Success).manifest
        assertEquals(listOf(2063.145, 2063.7), c.datasetCatalog!!.candles(m.datasetId)!!.map { it.close })
        assertEquals(0.305, m.averageSpread!!, 1e-9)
        assertTrue(c.datasetChoices().any { it.key == m.datasetId && it.selectable })
    }

    @Test
    fun everyResultOfAPanelCountsForLaterTestsOnTheSamePrices() {
        val dir = temp.newFolder()
        val c = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
        val registry = java.io.File(dir, "p2.2/qx-trials/registry.jsonl")
        c.runBacktest()
        c.terminal.runBacktest()
        assertFalse("invented prices of the demo chart", registry.exists())

        c.selectDataset(DatasetSource.Catalog(importBars(c, rows = 600)))
        fun trials() = com.fot.core.autonomous.stats.TrialRegistry(registry).readEntries()!!.map { it.configurationHash }.distinct().size
        c.runBacktest()
        assertEquals("the run and the two that it is compared with", 3, trials())
        c.runWalkForward()
        assertEquals("the same three", 3, trials())

        registry.writeText("damaged")
        c.runBacktest()
        assertTrue("${c.message}", c.message.orEmpty().contains("could not be counted"))
    }

    @Test
    fun catalogDatasetFlowsIntoBacktestWalkForwardAndReplay() {
        val c = controller()
        val id = importBars(c, rows = 600)
        val row = c.datasetChoices().single { it.key == id }
        assertTrue(row.selectable)
        assertEquals("PUBLIC_TERMS", row.licence)
        assertEquals("1H", row.resolution)

        c.selectDataset(row.source)
        assertEquals(DatasetSource.Catalog(id), c.selectedDataset)
        assertEquals(id, c.selectedDatasetChoice().key)

        c.runBacktest()
        val report = c.latestBacktest!!
        assertEquals(id, report.provenance!!.datasetId)
        assertFalse(report.provenance!!.isSynthetic)
        assertEquals("PUBLIC_TERMS", report.provenance!!.licence)
        assertEquals(id, report.reproducibility!!.datasetId)
        assertEquals(report.reproducibility!!.dataFingerprint, report.provenance!!.fingerprint)
        assertEquals(3, c.latestComparison.size)

        c.runWalkForward()
        assertEquals(id, c.latestWalkForward!!.provenance!!.datasetId)

        c.openDatasetReplay()
        val replay = c.datasetReplay!!
        assertEquals(id, replay.provenance!!.datasetId)
        val first = c.datasetReplaySnapshot!!
        assertFalse(first.dataIsSynthetic)
        c.stepDatasetReplay(10)
        assertEquals(first.currentIndex + 10, c.datasetReplaySnapshot!!.currentIndex)
        c.stepDatasetReplay(-1_000)
        assertEquals(replay.minIndex, c.datasetReplaySnapshot!!.currentIndex)
        c.closeDatasetReplay()
        assertNull(c.datasetReplaySnapshot)
    }

    @Test
    fun reRunningTheSameCatalogDatasetIsReproducible() {
        val c = controller()
        val id = importBars(c, rows = 400)
        c.selectDataset(DatasetSource.Catalog(id))
        c.runBacktest()
        val a = c.latestBacktest!!
        c.runBacktest()
        val b = c.latestBacktest!!
        assertEquals(a.reproducibility!!.configHash, b.reproducibility!!.configHash)
        assertEquals(a.metrics, b.metrics)
        assertEquals(a.trades, b.trades)
    }

    @Test
    fun quarantinedDatasetStartsNoRunAndNeverFallsBackToSynthetic() {
        val c = controller()
        val id = importBars(c, rows = 300)
        c.selectDataset(DatasetSource.Catalog(id))
        val moved = c.datasetCatalog!!.quarantine(id, "test")
        assertTrue("quarantine refused: $moved", moved is QuarantineResult.Quarantined)

        c.runBacktest()
        assertNull("no run may start on a quarantined dataset", c.latestBacktest)
        val msg = c.message.orEmpty()
        assertTrue(msg, msg.contains("DATASET_QUARANTINED"))
        assertTrue(msg, msg.contains("No run was started"))
        c.runWalkForward()
        assertNull(c.latestWalkForward)
        c.openDatasetReplay()
        assertNull(c.datasetReplay)

        val choices = c.datasetChoices()
        val quarantined = choices.single { it.quarantined }
        assertEquals(id, quarantined.datasetId)
        assertFalse(quarantined.selectable)
        assertNull(quarantined.source)
        val current = c.selectedDatasetChoice(choices)
        assertTrue("the selection shows the quarantined dataset, not a substitute", current.quarantined)
        assertNotNull(current.unavailableReason)

        // A dataset deleted outright (not quarantined) shows as unavailable, never as synthetic.
        c.selectDataset(DatasetSource.Catalog("ds-deleted-after-citation"))
        val missing = c.selectedDatasetChoice()
        assertEquals("missing", missing.key)
        assertFalse(missing.isSynthetic)
        c.runBacktest()
        assertNull(c.latestBacktest)
        assertTrue(c.message.orEmpty().contains("DATASET_UNAVAILABLE"))
    }

    @Test
    fun seededSyntheticDemoIsLabelledSyntheticAndReproducible() {
        val c = controller()
        c.selectDataset(AutonomousController.SYNTHETIC_DEMO)
        c.runBacktest()
        val a = c.latestBacktest!!
        assertTrue(a.provenance!!.isSynthetic)
        assertEquals(DatasetProvenance.LICENCE_SYNTHETIC, a.provenance!!.licence)
        assertEquals(AutonomousController.SYNTHETIC_DEMO, a.provenance!!.source)
        c.runBacktest()
        assertEquals(a.reproducibility!!.configHash, c.latestBacktest!!.reproducibility!!.configHash)
        assertEquals(a.metrics, c.latestBacktest!!.metrics)
    }

    @Test
    fun anImportedDatasetOnTheChartReachesResearchWithoutItsReservedBars() {
        val dir = temp.newFolder()
        fun open() = TerminalController(filesDir = dir).let { it to AutonomousController(filesDir = dir, terminal = it) }
        val (t, c) = open()
        val id = c.importTestBars(rows = 1_000)
        c.showDatasetOnChart(id)
        assertTrue(c.message!!, "EURUSD 1H" in c.message!!)
        assertEquals("IMPORTED HISTORY", t.feedBadge(t.state.activePane()))
        assertFalse(t.isLive())
        assertTrue(t.liveWanted().isEmpty())
        val series = c.activeSeries()
        assertEquals("EURUSD", series.symbol)
        assertEquals(1_000, series.candles.size)
        assertFalse(series.isSynthetic)
        c.runBacktest()
        val report = c.latestBacktest!!
        assertEquals(id, report.provenance!!.datasetId)
        assertEquals("PUBLIC_TERMS", report.provenance!!.licence)
        assertEquals(report.reproducibility!!.dataFingerprint, report.provenance!!.fingerprint)

        // Paper trading needs bars that go on.
        c.startOrLoadPaperSession()
        assertNull(c.paperEngine)
        assertTrue(c.message!!, "imported dataset" in c.message!!)

        // A replay stays inside the bars that are shown.
        t.toggleReplay()
        assertEquals("REPLAY OF IMPORTED HISTORY", t.feedBadge(t.state.activePane()))
        assertTrue(c.activeSeries().candles.size <= 1_000)

        // A frozen plan reserves the end of the dataset. The chart gives it up at once.
        val reserved = H02_T0 + 801 * H02_HOUR
        val plan = c.freezeQxPlan(QxResearchRequest(DatasetSource.Catalog(id, H02_T0, H02_T0 + 799 * H02_HOUR), QxResearchIdea.ATR_STOP_COMPARISON,
            AssetClass.FX, ExecutionCosts(spreadTicks = 1.0, tickSize = 0.0001, slippagePct = 0.01), reservedFromMs = reserved, frozenAtMs = H02_T0 + 2_000 * H02_HOUR))
        assertTrue("$plan", plan is QxPlanResult.Saved)
        assertNull("other bars end the replay", t.replayIndex)
        val limit = c.qxDevelopmentLimit(id)!!
        assertTrue(limit <= reserved)
        assertTrue(c.activeSeries().candles.all { it.openTimeEpochMs + H02_HOUR <= limit })
        assertTrue(c.activeSeries().candles.size < 1_000)

        // After a restart the pane waits for its dataset. Demo bars never stand in for it.
        val (t2, c2) = open()
        assertTrue(t2.isDataset())
        assertFalse(t2.snapshotFor(t2.state.activePane()).isSynthetic)
        val end = System.nanoTime() + 20_000_000_000L
        while (t2.datasetFor() == null) {
            assertTrue("the dataset was not read", System.nanoTime() < end)
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
        assertEquals(c.activeSeries().candles, c2.activeSeries().candles)

        // A live or demo instrument can be chosen again.
        t2.updateActivePane(instrumentId = "GBPUSD")
        assertTrue(c2.activeSeries().isSynthetic)
    }

    @Test
    fun aMissingDatasetLeavesTheChartWithAMessage() {
        val c = controller()
        c.showDatasetOnChart("ds-0000000000000000")
        assertTrue(c.message!!, "not in the catalog" in c.message!!)
        assertTrue(c.activeSeries().isSynthetic)
    }

    private fun importBars(c: AutonomousController, rows: Int): String = c.importTestBars(rows)
}

private const val H02_T0 = 1_704_067_200_000L
private const val H02_HOUR = 3_600_000L

/** Deterministic H1 OHLC CSV; [phase] changes the content (and so the dataset ID). */
internal fun h02BarsCsv(rows: Int, phase: Double = 0.0): String = buildString {
    append("timestamp,open,high,low,close,volume\n")
    for (i in 0 until rows) {
        val o = 1.10 + Math.sin(i / 7.0 + phase) * 0.01 + i * 0.00002
        val cl = o + Math.cos(i / 3.0 + phase) * 0.002
        append(H02_T0 + i * H02_HOUR).append(',').append(o).append(',').append(maxOf(o, cl) + 0.001).append(',')
            .append(minOf(o, cl) - 0.001).append(',').append(cl).append(",100\n")
    }
}

/** Imports [h02BarsCsv] through the controller's H01 pipeline and returns the dataset ID. */
internal fun AutonomousController.importTestBars(
    rows: Int,
    phase: Double = 0.0,
    licence: DatasetLicence = DatasetLicence.PUBLIC_TERMS,
    instrument: String = "EURUSD",
): String {
    val text = h02BarsCsv(rows, phase)
    val result = importDataset(
        open = { text.byteInputStream() },
        sizeBytes = text.length.toLong(),
        request = CsvImportRequest(
            instrument = instrument,
            assetClass = AssetClass.FX,
            venue = "test",
            source = "unit-test",
            licence = licence,
            timeframe = Timeframe.H1,
            volumeSemantics = DatasetVolumeSemantics.TICK_COUNT,
            isSynthetic = false,
        ),
    )
    assertTrue("import failed: $result", result is ImportResult.Success)
    return (result as ImportResult.Success).manifest.datasetId
}
