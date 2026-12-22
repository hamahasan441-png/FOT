package com.fot.core.p23.marketdata

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetAdapters
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.DatasetSemanticsGuard
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Phase 04: canonical event availability time, source revision and their provenance round trip. */
class CanonicalAvailabilitySourceRevisionTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_765_000_000_000L
    private val h = 3_600_000L
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    private fun event(
        eventTs: Long = now - 1_000L,
        receiveTs: Long = now,
        availableAtMs: Long? = null,
        sourceRevision: String? = null,
        provenanceRevision: String? = "rev-prov",
    ) = CanonicalMarketEvent(
        eventId = "e1", kind = CanonicalEventKind.QUOTE, instrumentId = "EURUSD", canonicalSymbol = "EURUSD",
        providerSymbol = "EUR/USD", assetClass = AssetClass.FX, providerId = "test", feedId = "test-feed",
        eventTimestampMs = eventTs, receiveTimestampMs = receiveTs, bid = 1.10, ask = 1.1002,
        quality = DataQualityState.VALID, qualityFlags = listOf(DataQualityState.VALID),
        provenance = DataProvenance("test", "test-feed", "EUR/USD", "unit-test", "test", now, sourceRevision = provenanceRevision),
        availableAtMs = availableAtMs, sourceRevision = sourceRevision,
    )

    private val mapping = InstrumentMapping("EURUSD", "test", "EUR/USD", AssetClass.FX)

    @Test
    fun normalizerFillsAvailabilityFromReceiveTimeAndKeepsExplicitSourceValues() {
        val normalized = MarketDataNormalizer.normalize(event(), mapping, now, staleAfterMs = 60_000)
        assertEquals(DataQualityState.VALID, normalized.quality)
        assertEquals(now, normalized.availableAtMs)
        assertEquals("rev-prov", normalized.sourceRevision)
        assertEquals("rev-prov", normalized.provenance.sourceRevision)

        val explicit = MarketDataNormalizer.normalize(
            event(availableAtMs = now - 500L, sourceRevision = " rev-2 "), mapping, now, staleAfterMs = 60_000,
        )
        assertEquals(DataQualityState.VALID, explicit.quality)
        assertEquals(now - 500L, explicit.availableAtMs)
        assertEquals("rev-2", explicit.sourceRevision)

        val noRevision = MarketDataNormalizer.normalize(
            event(sourceRevision = "  ", provenanceRevision = null), mapping, now, staleAfterMs = 60_000,
        )
        assertNull(noRevision.sourceRevision)
        assertNull(noRevision.provenance.sourceRevision)
    }

    @Test
    fun availabilityBeforeTheEventTimeIsFlaggedAsClockSkew() {
        val bad = MarketDataNormalizer.normalize(
            event(eventTs = now - 1_000L, availableAtMs = now - 2_000L), mapping, now, staleAfterMs = 60_000,
        )
        assertEquals(now - 2_000L, bad.availableAtMs)
        assertTrue(bad.qualityFlags.contains(DataQualityState.CLOCK_SKEW))
        assertEquals(DataQualityState.CLOCK_SKEW, bad.quality)
        assertFalse(bad.quality.usableForLiveRisk())
    }

    @Test
    fun canonicalEventJsonRoundTripsAndOldJsonWithoutNewFieldsDecodesAsNull() {
        val original = event(availableAtMs = now - 500L, sourceRevision = "rev-3")
        val encoded = json.encodeToJsonElement(CanonicalMarketEvent.serializer(), original).jsonObject
        assertTrue(encoded.containsKey("availableAtMs"))
        assertTrue(encoded.containsKey("sourceRevision"))
        val decoded = json.decodeFromJsonElement(CanonicalMarketEvent.serializer(), encoded)
        assertEquals(original, decoded)

        val provenanceWithoutRevision = JsonObject(encoded.getValue("provenance").jsonObject - "sourceRevision")
        val oldJson = JsonObject(encoded - "availableAtMs" - "sourceRevision" + ("provenance" to provenanceWithoutRevision))
        val old = json.decodeFromJsonElement(CanonicalMarketEvent.serializer(), oldJson)
        assertNull(old.availableAtMs)
        assertNull(old.sourceRevision)
        assertNull(old.provenance.sourceRevision)
        assertEquals(original.eventId, old.eventId)
        assertEquals(original.bid, old.bid)
    }

    private var catalogCount = 0
    private fun catalog() = FileDatasetCatalog(File(tmp.root, "datasets-${catalogCount++}")) { now }

    private fun request(revision: String?) = CsvImportRequest(
        instrument = "EURUSD", assetClass = AssetClass.FX, venue = "owner-file", source = "unit-test",
        licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.H1,
        volumeSemantics = DatasetVolumeSemantics.TICK_COUNT, isSynthetic = false, sourceRevision = revision,
    )

    private val csv = "timestamp,open,high,low,close,volume\n" +
        "${now - 1500L * h},1.1,1.2,1.0,1.15,5\n" +
        "${now - 1500L * h + h},1.15,1.25,1.1,1.2,6\n"

    @Test
    fun importerStoresSourceRevisionInManifestProvenanceAndAdapters() {
        val c = catalog()
        val result = CsvDatasetImporter(c) { now }.import(csv.byteInputStream(), request("  github:abc123  "), csv.length.toLong(), null)
        assertTrue("import failed: $result", result is ImportResult.Success)
        val manifest = (result as ImportResult.Success).manifest
        assertEquals("github:abc123", manifest.sourceRevision)
        assertEquals("github:abc123", manifest.qualityReport.provenance?.sourceRevision)
        assertEquals(DatasetManifest.INGESTOR_VERSION, manifest.qualityReport.provenance?.providerVersion)
        assertTrue(DatasetAdapters.provenanceNote(manifest).contains("source revision github:abc123"))
        val canonical = DatasetAdapters.toCanonicalDataset(manifest, c.records(manifest.datasetId)!!)!!
        assertEquals("github:abc123", canonical.provenance.sourceRevision)

        // Additive fields: an old manifest/provenance JSON without sourceRevision decodes with null.
        val manifestJson = json.encodeToJsonElement(DatasetManifest.serializer(), manifest).jsonObject
        val oldManifest = json.decodeFromJsonElement(DatasetManifest.serializer(), JsonObject(manifestJson - "sourceRevision"))
        assertNull(oldManifest.sourceRevision)
        assertEquals(manifest.datasetId, oldManifest.datasetId)
        val provenanceJson = json.encodeToJsonElement(DataProvenance.serializer(), manifest.qualityReport.provenance!!).jsonObject
        val oldProvenance = json.decodeFromJsonElement(DataProvenance.serializer(), JsonObject(provenanceJson - "sourceRevision"))
        assertNull(oldProvenance.sourceRevision)
        assertEquals(manifest.qualityReport.provenance?.providerVersion, oldProvenance.providerVersion)

        val noRevision = CsvDatasetImporter(c) { now }.import(csv.byteInputStream(), request(null), csv.length.toLong(), null) as ImportResult.Success
        assertTrue(noRevision.deduplicated)
        assertEquals("github:abc123", noRevision.manifest.sourceRevision)
        // A fresh catalog with no revision stores null, not an empty string.
        val fresh = CsvDatasetImporter(catalog()) { now }.import(csv.byteInputStream(), request(null), csv.length.toLong(), null) as ImportResult.Success
        assertNull(fresh.manifest.sourceRevision)
        assertNull(fresh.manifest.qualityReport.provenance?.sourceRevision)
        assertFalse(DatasetAdapters.provenanceNote(fresh.manifest).contains("source revision"))
    }

    @Test
    fun invalidSourceRevisionIsRejectedAndWritesNothing() {
        val c = catalog()
        for (bad in listOf("   ", "rev\n1", "rev\u00001", "x".repeat(DatasetSemanticsGuard.MAX_SOURCE_REVISION_CHARS + 1))) {
            val r = CsvDatasetImporter(c) { now }.import(csv.byteInputStream(), request(bad), csv.length.toLong(), null)
            assertTrue("expected rejection for '$bad', got $r", r is ImportResult.Rejected)
            assertEquals(DatasetSemanticsGuard.INVALID_SOURCE_REVISION, (r as ImportResult.Rejected).code)
        }
        assertTrue(c.list().isEmpty())
        val max = "r".repeat(DatasetSemanticsGuard.MAX_SOURCE_REVISION_CHARS)
        val ok = CsvDatasetImporter(c) { now }.import(csv.byteInputStream(), request(max), csv.length.toLong(), null)
        assertTrue("expected success for max-length revision, got $ok", ok is ImportResult.Success)
        assertEquals(max, (ok as ImportResult.Success).manifest.sourceRevision)
    }
}
