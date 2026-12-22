package com.fot.feature.autonomous

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CorporateActionAdjustment
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetSemanticsGuard
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.InstrumentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DatasetImportRequestTest {
    private fun request(
        instrument: String = "GC",
        venue: String = "COMEX",
        licence: DatasetLicence = DatasetLicence.PUBLIC_TERMS,
        isSynthetic: Boolean = false,
        eventLevel: Boolean = false,
        timeframe: Timeframe = Timeframe.M15,
        instrumentType: InstrumentType = InstrumentType.FUTURES,
        sourceRevision: String = "",
        corporateActionAdjustment: CorporateActionAdjustment = CorporateActionAdjustment.UNKNOWN,
        assetClass: AssetClass? = null,
        volumeSemantics: DatasetVolumeSemantics = DatasetVolumeSemantics.UNKNOWN,
    ) = buildDatasetImportRequest(
        instrument = instrument,
        venue = venue,
        source = "file-import:gc.csv",
        licence = licence,
        isSynthetic = isSynthetic,
        eventLevel = eventLevel,
        timeframe = timeframe,
        instrumentType = instrumentType,
        sourceRevision = sourceRevision,
        corporateActionAdjustment = corporateActionAdjustment,
        assetClass = assetClass,
        volumeSemantics = volumeSemantics,
    )

    @Test
    fun goldIndicesAndUnknownSymbolsAreNotImportedAsFx() {
        fun asset(symbol: String, type: InstrumentType) = request(instrument = symbol, venue = "file", instrumentType = type).assetClass
        assertEquals(AssetClass.METAL, asset("XAUUSD", InstrumentType.SPOT))
        assertEquals(AssetClass.METAL, asset("GC", InstrumentType.FUTURES))
        assertEquals(AssetClass.INDEX, asset("NAS100", InstrumentType.CFD))
        assertEquals(AssetClass.INDEX, asset("ANYNAME", InstrumentType.INDEX))
        assertEquals(AssetClass.CRYPTO, asset("SOLUSDT", InstrumentType.SPOT))
        assertEquals(AssetClass.FX, asset("EURUSD", InstrumentType.SPOT))
        assertEquals(AssetClass.UNKNOWN, asset("MYDATA", InstrumentType.UNKNOWN))
        // The owner's choice wins over the symbol.
        assertEquals(AssetClass.EQUITY, request(instrument = "MYDATA", venue = "file", instrumentType = InstrumentType.UNKNOWN, assetClass = AssetClass.EQUITY).assetClass)
    }

    @Test
    fun theDeclaredVolumeMeaningIsKeptExceptForSyntheticData() {
        assertEquals(DatasetVolumeSemantics.TICK_COUNT, request(instrument = "EURUSD", venue = "file", instrumentType = InstrumentType.SPOT, volumeSemantics = DatasetVolumeSemantics.TICK_COUNT).volumeSemantics)
        assertEquals(DatasetVolumeSemantics.SYNTHETIC, request(isSynthetic = true, volumeSemantics = DatasetVolumeSemantics.EXCHANGE).volumeSemantics)
    }

    @Test
    fun buildsRequestWithTrimmedFieldsAndDeclaredType() {
        val r = request(instrument = " gc ", venue = " COMEX ", sourceRevision = " 2026-12-01-export ")
        assertEquals("GC", r.instrument)
        assertEquals("COMEX", r.venue)
        assertEquals(InstrumentType.FUTURES, r.instrumentType)
        assertEquals("2026-12-01-export", r.sourceRevision)
        assertEquals(Timeframe.M15, r.timeframe)
        assertEquals(DatasetVolumeSemantics.UNKNOWN, r.volumeSemantics)
        assertEquals(DatasetSemanticsGuard.Check.Ok, DatasetSemanticsGuard.validateRequest(r))
    }

    @Test
    fun blankRevisionBecomesNullAndEventLevelHasNoTimeframe() {
        val r = request(instrument = "btcusd", venue = "bitstamp", instrumentType = InstrumentType.SPOT, eventLevel = true, sourceRevision = "   ")
        assertEquals("BTCUSD", r.instrument)
        assertEquals(AssetClass.CRYPTO, r.assetClass)
        assertNull(r.sourceRevision)
        assertNull(r.timeframe)
    }

    @Test
    fun syntheticChoiceSetsSyntheticVolumeAndKeepsDeclaredType() {
        val r = request(instrument = "XAUUSD", venue = "file", isSynthetic = true, instrumentType = InstrumentType.UNKNOWN)
        assertTrue(r.isSynthetic)
        assertEquals(DatasetVolumeSemantics.SYNTHETIC, r.volumeSemantics)
        assertEquals(InstrumentType.UNKNOWN, r.instrumentType)
        assertEquals(DatasetSemanticsGuard.Check.Ok, DatasetSemanticsGuard.validateRequest(r))
    }

    @Test
    fun equityTypeSetsEquityAssetClassAndRequiresExplicitAdjustment() {
        val missing = request(instrument = " aapl ", venue = "file", instrumentType = InstrumentType.EQUITY)
        assertEquals("AAPL", missing.instrument)
        assertEquals(AssetClass.EQUITY, missing.assetClass)
        assertEquals(InstrumentType.EQUITY, missing.instrumentType)
        assertEquals(CorporateActionAdjustment.UNKNOWN, missing.corporateActionAdjustment)
        assertEquals(
            DatasetSemanticsGuard.CORPORATE_ACTION_STATUS_REQUIRED,
            (DatasetSemanticsGuard.validateRequest(missing) as DatasetSemanticsGuard.Check.Rejected).code,
        )
        for (status in listOf(CorporateActionAdjustment.ADJUSTED, CorporateActionAdjustment.UNADJUSTED)) {
            val r = request(instrument = "AAPL", venue = "file", instrumentType = InstrumentType.EQUITY, corporateActionAdjustment = status)
            assertEquals(status, r.corporateActionAdjustment)
            assertEquals(AssetClass.EQUITY, r.assetClass)
            assertEquals(DatasetSemanticsGuard.Check.Ok, DatasetSemanticsGuard.validateRequest(r))
        }
        // Synthetic data cannot claim a real corporate-action treatment.
        val syntheticAdjusted = request(instrument = "AAPL", venue = "file", isSynthetic = true, instrumentType = InstrumentType.EQUITY, corporateActionAdjustment = CorporateActionAdjustment.ADJUSTED)
        assertEquals(
            DatasetSemanticsGuard.SYNTHETIC_CORPORATE_ACTION_STATUS,
            (DatasetSemanticsGuard.validateRequest(syntheticAdjusted) as DatasetSemanticsGuard.Check.Rejected).code,
        )
        val syntheticNotApplicable = request(instrument = "AAPL", venue = "file", isSynthetic = true, instrumentType = InstrumentType.EQUITY, corporateActionAdjustment = CorporateActionAdjustment.NOT_APPLICABLE)
        assertEquals(DatasetSemanticsGuard.Check.Ok, DatasetSemanticsGuard.validateRequest(syntheticNotApplicable))
    }

    @Test
    fun spotDeclaredOnFuturesVenueIsRejectedByTheGuard() {
        val r = request(instrument = "GC", venue = "COMEX", instrumentType = InstrumentType.SPOT)
        assertEquals(
            DatasetSemanticsGuard.VENUE_INSTRUMENT_TYPE_CONFLICT,
            (DatasetSemanticsGuard.validateRequest(r) as DatasetSemanticsGuard.Check.Rejected).code,
        )
        val exchangeVol = CsvImportRequest(
            instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "file", source = r.source,
            licence = r.licence, timeframe = r.timeframe, volumeSemantics = DatasetVolumeSemantics.EXCHANGE,
            isSynthetic = false, instrumentType = InstrumentType.SPOT,
        )
        assertEquals(
            DatasetSemanticsGuard.SPOT_EXCHANGE_VOLUME,
            (DatasetSemanticsGuard.validateRequest(exchangeVol) as DatasetSemanticsGuard.Check.Rejected).code,
        )
    }
}
