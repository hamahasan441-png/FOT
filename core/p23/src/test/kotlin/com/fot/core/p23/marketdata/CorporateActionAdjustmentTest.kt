package com.fot.core.p23.marketdata

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CorporateActionAdjustment
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetAdapters
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.DatasetSemanticsGuard
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Phase 04: corporate-action adjustment status on dataset imports and manifests. */
class CorporateActionAdjustmentTest {
    @get:Rule val tmp = TemporaryFolder()

    private val t0 = 1_704_067_200_000L
    private val h = 3_600_000L
    private val now = 1_765_000_000_000L
    private var count = 0

    private fun catalog() = FileDatasetCatalog(File(tmp.root, "datasets-${count++}")) { now }

    private fun request(
        assetClass: AssetClass = AssetClass.EQUITY,
        instrumentType: InstrumentType = InstrumentType.EQUITY,
        isSynthetic: Boolean = false,
        adjustment: CorporateActionAdjustment = CorporateActionAdjustment.UNKNOWN,
    ) = CsvImportRequest(
        instrument = if (assetClass == AssetClass.EQUITY) "AAPL" else "EURUSD",
        assetClass = assetClass, venue = "test", source = "unit-test", licence = DatasetLicence.PUBLIC_TERMS,
        timeframe = Timeframe.H1, isSynthetic = isSynthetic, instrumentType = instrumentType,
        corporateActionAdjustment = adjustment,
    )

    private val csv = "timestamp,open,high,low,close,volume\n$t0,100.0,101.0,99.5,100.5,1000\n${t0 + h},100.5,102.0,100.0,101.5,1200\n"

    private fun run(req: CsvImportRequest, c: FileDatasetCatalog = catalog()): ImportResult =
        CsvDatasetImporter(c) { now }.import(csv.byteInputStream(), req, csv.length.toLong(), null)

    @Test
    fun equityRequiresExplicitAdjustedOrUnadjustedStatus() {
        for (status in listOf(CorporateActionAdjustment.UNKNOWN, CorporateActionAdjustment.NOT_APPLICABLE)) {
            val c = catalog()
            val r = run(request(adjustment = status), c)
            assertTrue("expected rejection for $status, got $r", r is ImportResult.Rejected)
            assertEquals(DatasetSemanticsGuard.CORPORATE_ACTION_STATUS_REQUIRED, (r as ImportResult.Rejected).code)
            assertTrue("rejected import must write nothing", c.list().isEmpty())
        }

        val adjusted = run(request(adjustment = CorporateActionAdjustment.ADJUSTED)) as ImportResult.Success
        assertEquals(CorporateActionAdjustment.ADJUSTED, adjusted.manifest.corporateActionAdjustment)
        assertEquals(DatasetManifest.SCHEMA_VERSION, adjusted.manifest.schemaVersion)
        assertTrue(DatasetAdapters.provenanceNote(adjusted.manifest).contains("corporate actions: Adjusted prices"))
        assertFalse(adjusted.manifest.qualityReport.issues.any { it.contains("unadjusted for corporate actions") })

        val unadjusted = run(request(adjustment = CorporateActionAdjustment.UNADJUSTED)) as ImportResult.Success
        assertEquals(CorporateActionAdjustment.UNADJUSTED, unadjusted.manifest.corporateActionAdjustment)
        assertTrue(DatasetAdapters.provenanceNote(unadjusted.manifest).contains("corporate actions: Unadjusted prices"))
        assertTrue(unadjusted.manifest.qualityReport.issues.any { it.contains("unadjusted for corporate actions") })
    }

    @Test
    fun syntheticDataCannotClaimRealCorporateActionTreatment() {
        for (status in listOf(CorporateActionAdjustment.ADJUSTED, CorporateActionAdjustment.UNADJUSTED)) {
            val r = run(request(assetClass = AssetClass.FX, instrumentType = InstrumentType.UNKNOWN, isSynthetic = true, adjustment = status))
            assertTrue("expected rejection for synthetic $status, got $r", r is ImportResult.Rejected)
            assertEquals(DatasetSemanticsGuard.SYNTHETIC_CORPORATE_ACTION_STATUS, (r as ImportResult.Rejected).code)
        }
        for (status in listOf(CorporateActionAdjustment.NOT_APPLICABLE, CorporateActionAdjustment.UNKNOWN)) {
            val m = (run(request(assetClass = AssetClass.FX, instrumentType = InstrumentType.UNKNOWN, isSynthetic = true, adjustment = status)) as ImportResult.Success).manifest
            assertEquals(status, m.corporateActionAdjustment)
        }
    }

    @Test
    fun oldManifestJsonWithoutTheFieldDecodesAsUnknownAndNewValueRoundTrips() {
        val m = (run(request(adjustment = CorporateActionAdjustment.ADJUSTED)) as ImportResult.Success).manifest
        val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        val full = json.encodeToJsonElement(DatasetManifest.serializer(), m).jsonObject
        assertEquals(CorporateActionAdjustment.ADJUSTED, json.decodeFromJsonElement(DatasetManifest.serializer(), full).corporateActionAdjustment)
        val old = JsonObject(full - "corporateActionAdjustment")
        assertFalse(old.containsKey("corporateActionAdjustment"))
        assertEquals(CorporateActionAdjustment.UNKNOWN, json.decodeFromJsonElement(DatasetManifest.serializer(), old).corporateActionAdjustment)
    }

    @Test
    fun adjustmentStatusIsNotPartOfTheDatasetIdAndDedupKeepsTheFirstManifest() {
        val c = catalog()
        val first = run(request(adjustment = CorporateActionAdjustment.ADJUSTED), c) as ImportResult.Success
        val second = run(request(adjustment = CorporateActionAdjustment.UNADJUSTED), c) as ImportResult.Success
        assertTrue(second.deduplicated)
        assertEquals(first.manifest.datasetId, second.manifest.datasetId)
        assertEquals(first.manifest.fingerprint, second.manifest.fingerprint)
        assertEquals(CorporateActionAdjustment.ADJUSTED, second.manifest.corporateActionAdjustment)
    }

    @Test
    fun nonEquityImportsKeepTheDefaultUnknownStatusAndUnchangedNote() {
        val m = (run(request(assetClass = AssetClass.FX, instrumentType = InstrumentType.UNKNOWN)) as ImportResult.Success).manifest
        assertEquals(CorporateActionAdjustment.UNKNOWN, m.corporateActionAdjustment)
        assertFalse(DatasetAdapters.provenanceNote(m).contains("corporate actions"))
        assertTrue(m.qualityReport.issues.none { it.contains("unadjusted") })
    }
}
