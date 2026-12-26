package com.fot.core.p23.qx.evolution

import com.fot.core.indicators.factor.FactorField
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.qx.mission.TestPhone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LaterBarsOfPairsTest {
    @get:Rule val tmp = TemporaryFolder()

    /** The later test of a rule that compares gold with silver must not happen on gold with something else beside it. */
    @Test fun aRuleThatComparesTwoMarketsGetsTheSameTwoAgain() {
        val phone = TestPhone(tmp.newFolder())
        val (gold, silver, both) = phone.importPair(3_000, pull = 0.01, seed = 1)
        val from = TestPhone.start + 2_000 * TestPhone.step
        val compares = setOf(FactorField.OTHER_LOW)
        fun found(needs: Set<FactorField>, other: String?, limit: (String) -> Long? = { Long.MAX_VALUE }) = NewBars(phone.catalog, limit).after("XAUUSD", Timeframe.M5, from, 100, 50, needs, other)
        val got = found(compares, "XAGUSD")!!
        assertEquals(both, got.datasetId)
        assertEquals(1_000, got.series.candles.size - got.first)
        assertTrue(got.series.candles.all { it.other != null })
        assertNull(found(compares, "XPTUSD"))
        assertNull("it is not known what the rule compares", found(compares, null))
        assertTrue("another rule can use any dataset of the market", found(emptySet(), null)!!.datasetId in setOf(gold, both))
        // What a plan keeps back in the bars of silver is kept back here too.
        val reserved = from + 200 * TestPhone.step
        val shared = { id: String -> if (silver in phone.catalog.sameBars(id)) reserved else Long.MAX_VALUE }
        assertEquals(200, found(compares, "XAGUSD", shared)!!.let { it.series.candles.size - it.first })
        assertTrue(phone.catalog.list().map(DatasetManifest::datasetId).containsAll(listOf(gold, silver, both)))
    }
}
