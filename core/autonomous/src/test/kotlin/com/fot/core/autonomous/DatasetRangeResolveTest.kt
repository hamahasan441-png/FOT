package com.fot.core.autonomous

import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.autonomous.execution.CatalogDatasetProvider
import com.fot.core.autonomous.execution.CatalogLoad
import com.fot.core.autonomous.execution.CatalogRangeProvider
import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.autonomous.execution.DatasetResolveResult
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.DatasetSourceResolver
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase 03 regression tests: the resolver uses the range capability instead of loading and filtering the full series. */
class DatasetRangeResolveTest {
    private val step = Timeframe.H1.minutes * 60_000L
    private val t0 = 1_704_067_200_000L
    private val datasetId = "ds-0123456789abcdef"

    private fun candles(n: Int = 10): List<Candle> = (0 until n).map { i ->
        Candle(t0 + i * step, 100.0 + i, 101.0 + i, 99.0 + i, 100.5 + i, 10.0 + i)
    }

    private fun series(list: List<Candle>): MarketSeries = MarketSeries(
        symbol = "TESTUSD", timeframe = Timeframe.H1, candles = list, feedId = "catalog-import",
        feedLabel = "Test series", isSynthetic = false, volumeAvailable = true, datasetId = datasetId,
    )

    private fun provenance(full: List<Candle>): DatasetProvenance = DatasetProvenance(
        datasetId = datasetId, name = "test", fingerprintVersion = 2,
        fingerprint = DatasetFingerprint.v2(full, Timeframe.H1.minutes, true), licence = "PUBLIC_TERMS", isSynthetic = false,
    )

    private class RangeProvider(private val full: List<Candle>, private val prov: DatasetProvenance) : CatalogDatasetProvider, CatalogRangeProvider {
        var loadCalls = 0
        var rangeCalls = 0
        var lastFrom: Long? = null
        var lastTo: Long? = null
        override fun load(datasetId: String): CatalogLoad {
            loadCalls++
            return CatalogLoad.Found(seriesOf(full, prov, datasetId), prov)
        }
        override fun loadRange(datasetId: String, fromMs: Long?, toMs: Long?): CatalogLoad {
            rangeCalls++
            lastFrom = fromMs
            lastTo = toMs
            val windowed = DatasetSourceResolver.window(full, fromMs, toMs)
            return CatalogLoad.Found(seriesOf(windowed, prov, datasetId), prov)
        }
        private fun seriesOf(list: List<Candle>, p: DatasetProvenance, id: String): MarketSeries = MarketSeries(
            symbol = "TESTUSD", timeframe = Timeframe.H1, candles = list, feedId = "catalog-import",
            feedLabel = "Test series", isSynthetic = false, volumeAvailable = true, datasetId = id,
        )
    }

    @Test
    fun rangedRequestUsesRangeLoadOnlyAndRecomputesTheWindowFingerprint() {
        val full = candles()
        val provider = RangeProvider(full, provenance(full))
        val resolver = DatasetSourceResolver(provider)
        val from = t0 + 2 * step
        val to = t0 + 5 * step
        val result = resolver.resolve(DatasetSource.Catalog(datasetId, fromMs = from, toMs = to))
        assertTrue("expected Resolved, got $result", result is DatasetResolveResult.Resolved)
        val resolved = (result as DatasetResolveResult.Resolved).dataset
        assertEquals(0, provider.loadCalls)
        assertEquals(1, provider.rangeCalls)
        assertEquals(from, provider.lastFrom)
        assertEquals(to, provider.lastTo)
        val expected = full.subList(2, 6)
        assertEquals(expected, resolved.series.candles)
        assertEquals(DatasetFingerprint.v2(expected, Timeframe.H1.minutes, true), resolved.provenance.fingerprint)
        assertNotEquals(provider.let { provenance(full).fingerprint }, resolved.provenance.fingerprint)
        assertEquals(2, resolved.provenance.fingerprintVersion)
        assertEquals(datasetId, resolved.series.datasetId)
        assertEquals(datasetId, resolved.provenance.datasetId)
        assertEquals(DatasetSource.Catalog(datasetId, fromMs = from, toMs = to), resolved.provenance.source)
    }

    @Test
    fun unrangedRequestUsesTheFullLoadPath() {
        val full = candles()
        val provider = RangeProvider(full, provenance(full))
        val resolver = DatasetSourceResolver(provider)
        val result = resolver.resolve(DatasetSource.Catalog(datasetId))
        val resolved = (result as DatasetResolveResult.Resolved).dataset
        assertEquals(1, provider.loadCalls)
        assertEquals(0, provider.rangeCalls)
        assertEquals(full, resolved.series.candles)
        assertEquals(provenance(full).fingerprint, resolved.provenance.fingerprint)
    }

    @Test
    fun emptyRangeWindowIsRangeOutsideDatasetWithoutFallingBackToFullLoad() {
        val full = candles()
        val provider = RangeProvider(full, provenance(full))
        val resolver = DatasetSourceResolver(provider)
        val result = resolver.resolve(DatasetSource.Catalog(datasetId, fromMs = t0 + 100 * step, toMs = t0 + 200 * step))
        assertEquals(DatasetSourceResolver.RANGE_OUTSIDE_DATASET, (result as DatasetResolveResult.Unavailable).code)
        assertEquals(0, provider.loadCalls)
        assertEquals(1, provider.rangeCalls)
    }

    @Test
    fun invalidRangeIsRejectedBeforeAnyProviderCall() {
        val full = candles()
        val provider = RangeProvider(full, provenance(full))
        val resolver = DatasetSourceResolver(provider)
        val result = resolver.resolve(DatasetSource.Catalog(datasetId, fromMs = t0 + 5 * step, toMs = t0 + 2 * step))
        assertEquals(DatasetSourceResolver.RANGE_OUTSIDE_DATASET, (result as DatasetResolveResult.Unavailable).code)
        assertEquals(0, provider.loadCalls)
        assertEquals(0, provider.rangeCalls)
    }

    @Test
    fun providerWithoutRangeCapabilityKeepsTheFullLoadAndWindowPath() {
        val full = candles()
        val prov = provenance(full)
        val provider = CatalogDatasetProvider { CatalogLoad.Found(series(full), prov) }
        val resolver = DatasetSourceResolver(provider)
        val from = t0 + 2 * step
        val to = t0 + 5 * step
        val result = resolver.resolve(DatasetSource.Catalog(datasetId, fromMs = from, toMs = to))
        val resolved = (result as DatasetResolveResult.Resolved).dataset
        val expected = full.subList(2, 6)
        assertEquals(expected, resolved.series.candles)
        assertEquals(DatasetFingerprint.v2(expected, Timeframe.H1.minutes, true), resolved.provenance.fingerprint)
        // Single-bound ranges behave the same as before.
        val tail = resolver.resolve(DatasetSource.Catalog(datasetId, fromMs = t0 + 8 * step)) as DatasetResolveResult.Resolved
        assertEquals(full.subList(8, 10), tail.dataset.series.candles)
        val head = resolver.resolve(DatasetSource.Catalog(datasetId, toMs = t0 + 1 * step)) as DatasetResolveResult.Resolved
        assertEquals(full.subList(0, 2), head.dataset.series.candles)
    }

    @Test
    fun rangeProviderFailuresMapToTheSameTypedOutcomes() {
        val full = candles()
        val prov = provenance(full)
        val missing = DatasetSourceResolver(provider(loadRange = { _, _, _ -> CatalogLoad.Missing }))
        assertEquals(DatasetSourceResolver.DATASET_UNAVAILABLE, (missing.resolve(DatasetSource.Catalog(datasetId, fromMs = t0)) as DatasetResolveResult.Unavailable).code)
        val quarantined = DatasetSourceResolver(provider(loadRange = { _, _, _ -> CatalogLoad.Quarantined("owner removed") }))
        assertEquals(DatasetSourceResolver.DATASET_QUARANTINED, (quarantined.resolve(DatasetSource.Catalog(datasetId, fromMs = t0)) as DatasetResolveResult.Unavailable).code)
        val unreadable = DatasetSourceResolver(provider(loadRange = { _, _, _ -> CatalogLoad.Unreadable("records file missing") }))
        assertEquals(DatasetSourceResolver.DATASET_UNAVAILABLE, (unreadable.resolve(DatasetSource.Catalog(datasetId, fromMs = t0)) as DatasetResolveResult.Unavailable).code)
        val boom = DatasetSourceResolver(provider(loadRange = { _, _, _ -> throw IllegalStateException("disk") }))
        assertEquals(DatasetSourceResolver.DATASET_UNAVAILABLE, (boom.resolve(DatasetSource.Catalog(datasetId, fromMs = t0)) as DatasetResolveResult.Unavailable).code)
        val single = DatasetSourceResolver(provider(loadRange = { _, from, to -> CatalogLoad.Found(series(DatasetSourceResolver.window(full, from, to)), prov) }))
        val resolved = (single.resolve(DatasetSource.Catalog(datasetId, fromMs = t0 + 1 * step, toMs = t0 + 2 * step)) as DatasetResolveResult.Resolved).dataset
        assertEquals(full.subList(1, 3), resolved.series.candles)
        assertTrue(resolved.provenance.fingerprint.startsWith(DatasetFingerprint.V2_PREFIX))
    }

    private fun provider(loadRange: (String, Long?, Long?) -> CatalogLoad): CatalogDatasetProvider =
        object : CatalogDatasetProvider, CatalogRangeProvider {
            override fun load(datasetId: String): CatalogLoad = throw AssertionError("full load must not be called for a ranged request")
            override fun loadRange(datasetId: String, fromMs: Long?, toMs: Long?): CatalogLoad = loadRange(datasetId, fromMs, toMs)
        }
}
