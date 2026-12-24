package com.fot.feature.autonomous

import com.fot.core.indicators.factor.FactorLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FactorCatalogTest {
    @Test fun everyCalculatedFactorIsInTheBundledCatalogAndReadsNoUndeclaredInput() {
        val rows = File("src/main/assets/qx/zoo/factors.json").readLines().filter { it.startsWith("{") }.associate { line ->
            Regex("\"id\":\"(\\w+)\"").find(line)!!.groupValues[1] to
                Regex("\"inputs\":\\[([^]]*)]").find(line)!!.groupValues[1].split(',').map { it.trim('"') }.toSet()
        }
        assertEquals(487, rows.size)
        assertTrue(rows.keys.containsAll(FactorLibrary.ids))
        for (factor in FactorLibrary.all()) {
            val declared = rows.getValue(factor.id)
            // The Chinese catalog derives the average price from the traded amount and volume.
            val allowed = declared + if ("amount" in declared) setOf("vwap", "volume") else emptySet()
            val used = factor.expression.fields.map { it.text }.toSet()
            assertTrue("${factor.id} reads $used, declared $declared", allowed.containsAll(used))
        }
    }
}
