package com.fot.core.p23.qx

import com.fot.core.model.Candle
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.indicators.factor.FactorNeed
import com.fot.core.p23.quant.factor.FactorPanels
import org.junit.Assert.*
import org.junit.Test

class QxVolumeFactorsTest {
    private val volumeIds = FactorLibrary.all().filter { it.family == "qlib158" && FactorNeed.TRADED_VOLUME in it.needs }.map { it.id }.toSet()
    private val bars = (0 until 80).map { i ->
        val close = 100.0 + i % 7 + (i * 7 % 11)
        Candle(1_800_000_000_000L + i * 300_000L, close, close + 1, close - 1, close, 20.0 + (i * 17 % 53))
    }

    @Test fun allVolumeDefinitionsMatchPinnedUpstreamIncludingWarmupBoundaries() {
        val checked = mutableSetOf<String>()
        val rows = javaClass.getResourceAsStream("/qx/vibe-volume-golden.tsv")!!.bufferedReader().use { it.readLines() }
        for (row in rows.drop(1)) {
            val (id, count, expected) = row.split('\t')
            checked += id
            val got = FactorPanels.last(id, bars.take(count.toInt()))
            if (expected == "undefined") assertNull(row, got)
            else assertEquals(row, expected.toDouble(), got!!, 1e-8)
        }
        assertEquals(40, checked.size)
        assertEquals(checked, volumeIds)
        assertEquals(154, FactorLibrary.ids.count { it.startsWith("qlib158_") })
    }

    @Test fun zeroConstantAndInvalidVolumesKeepTheirDistinctMeanings() {
        val constant = bars.map { it.copy(volume = 10.0) }
        assertNull(FactorPanels.last("qlib158_corr5", constant))
        assertNull(FactorPanels.last("qlib158_vsumd5", constant))
        assertEquals(0.0, FactorPanels.last("qlib158_vstd5", constant)!!, 0.0)
        val zero = bars.toMutableList()
        zero[zero.lastIndex - 1] = zero[zero.lastIndex - 1].copy(volume = 0.0)
        assertNull(FactorPanels.last("qlib158_cord5", zero))
        zero[zero.lastIndex] = zero.last().copy(volume = -1.0)
        for (id in volumeIds) assertNull(id, FactorPanels.last(id, zero))
    }
}
