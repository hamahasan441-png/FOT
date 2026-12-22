package com.fot.core.p23.quant.factor

import com.fot.core.indicators.factor.FactorEngine
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorField
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.p23.quant.factor.FactorPanels.only
import com.fot.core.p23.quant.factor.FactorPanels.prefix
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max

class FactorLibraryTest {
    private val panel = FactorPanels.golden
    private val values by lazy { FactorLibrary.all().associate { it.id to FactorEngine.evaluate(it.expression, panel) } }

    /**
     * Upstream gives these a verdict although a correlation inside them is undefined because
     * one side does not change in its window. FOT leaves such a value undefined.
     */
    private val undefinedCorrelation = setOf("alpha101_068", "alpha101_074", "alpha101_075", "alpha101_081", "alpha101_088",
        "alpha101_092", "alpha101_096", "gtja191_064", "gtja191_101", "gtja191_115")

    @Test fun everyFactorGivesTheValuesOfTheReviewedUpstreamCode() {
        val rows = javaClass.getResourceAsStream("/qx/factor-golden.tsv")!!.bufferedReader().use { it.readLines() }
        val cells = rows[0].split('\t').drop(1).map { cell -> cell.split(':').let { it[0].toInt() to it[1].toInt() } }
        val seen = HashSet<String>()
        for (row in rows.drop(1)) {
            val parts = row.split('\t')
            val id = parts[0]
            seen += id
            // Upstream starts this recursive average with zeros during the warm-up. The start fades.
            val lateOnly = id == "gtja191_023"
            val warmUp = FactorLibrary.find(id)!!.expression.lookback
            for ((k, cell) in cells.withIndex()) {
                val (instrument, bar) = cell
                if (lateOnly && bar != panel.size - 1) continue
                val got = values.getValue(id)[instrument][bar]
                val expected = parts[k + 1].toDoubleOrNull()
                val at = "$id instrument $instrument bar $bar"
                if (expected == null) assertTrue("$at should be undefined, was $got", got.isNaN())
                else if (got.isNaN()) assertTrue("$at is undefined, expected $expected", bar < warmUp || id in undefinedCorrelation)
                else assertEquals(at, expected, got, max(1.0, abs(expected)) * if (lateOnly) 1e-5 else 1e-8)
            }
        }
        assertEquals(FactorLibrary.ids, seen)
        assertEquals(434, seen.size)
    }

    @Test fun noFactorReadsALaterBar() {
        val early = panel.prefix(290)
        for (factor in FactorLibrary.all()) {
            val full = values.getValue(factor.id)
            FactorEngine.evaluate(factor.expression, early).forEachIndexed { r, row ->
                assertArrayEquals(factor.id, full[r].copyOf(290), row, 0.0)
            }
        }
    }

    @Test fun aFactorIsUndefinedUntilItsWindowsAreFull() {
        for (factor in FactorLibrary.all()) for (row in values.getValue(factor.id)) {
            for (i in 0 until factor.expression.lookback) assertTrue("${factor.id} at $i", row[i].isNaN())
        }
    }

    @Test fun aFactorOfOneInstrumentDoesNotDependOnTheOthers() {
        val alone = panel.only(3)
        for (factor in FactorLibrary.all()) if (!factor.expression.crossSectional) {
            assertArrayEquals(factor.id, values.getValue(factor.id)[3], FactorEngine.evaluate(factor.expression, alone).single(), 0.0)
        }
    }

    @Test fun equalFingerprintsMeanEqualValuesAndTheDistinctCountIsReportedHonestly() {
        val groups = FactorLibrary.all().groupBy { it.expression.fingerprint }
        for (group in groups.values) for (other in group.drop(1)) {
            val first = values.getValue(group[0].id)
            values.getValue(other.id).forEachIndexed { r, row -> assertArrayEquals("${group[0].id} ${other.id}", first[r], row, 1e-7) }
        }
        assertEquals(listOf("alpha101_026"), FactorLibrary.sameCalculation("gtja191_005"))
        // 434 entries are 401 calculations; the rest are the same formula in two books.
        assertEquals(401, groups.size)
        assertEquals(375, FactorLibrary.all().map { it.expression.signalFingerprint }.distinct().size)
    }

    @Test fun missingBarsAndColumnsAreNeverReplaced() {
        val columns = panel.fields.associateWith { field -> panel.column(field).map { it.copyOf() } }
        columns.getValue(FactorField.CLOSE)[0][200] = Double.NaN
        val gap = FactorPanel(panel.instruments, panel.size, columns)
        val row = FactorEngine.evaluate(FactorExpression.parse("mean(close, 5)"), gap)[0]
        assertTrue((200..204).all { row[it].isNaN() } && !row[199].isNaN() && !row[205].isNaN())
        val error = runCatching {
            FactorEngine.evaluate(FactorExpression.parse("volume"), FactorPanel(listOf("A"), 1, mapOf(FactorField.CLOSE to listOf(doubleArrayOf(1.0)))))
        }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException && "volume" in error.message!!)
    }
}
