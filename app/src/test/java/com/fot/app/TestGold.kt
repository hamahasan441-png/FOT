package com.fot.app

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.feature.autonomous.AutonomousController
import java.util.Random

/**
 * Test prices under the name XAUUSD. They return to 1000 by the share [pull] of the distance, twelve times in
 * a bar. A longer history of the same seed starts with the shorter one.
 */
internal fun AutonomousController.importTestGold(bars: Int, pull: Double = 0.0, seed: Long = 1, synthetic: Boolean = false): String {
    val random = Random(seed)
    var price = 1_000.0
    val text = StringBuilder("timestamp,open,high,low,close,volume\n")
    for (i in 0 until bars) {
        val open = price
        var high = price
        var low = price
        repeat(12) { price += 0.5 * random.nextGaussian() - pull * (price - 1_000.0); high = maxOf(high, price); low = minOf(low, price) }
        text.append("${1_600_000_000_000L - 1_600_000_000_000L % 300_000L + i * 300_000L},$open,$high,$low,$price,100\n")
    }
    val request = CsvImportRequest(instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "T", source = "test", licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.M5,
        volumeSemantics = if (synthetic) DatasetVolumeSemantics.SYNTHETIC else DatasetVolumeSemantics.TICK_COUNT,
        isSynthetic = synthetic, instrumentType = if (synthetic) InstrumentType.SYNTHETIC else InstrumentType.CFD)
    return CsvDatasetImporter(datasetCatalog!!).import(text.toString().byteInputStream(), request).let { it as? ImportResult.Success ?: throw AssertionError("$it") }.manifest.datasetId
}
