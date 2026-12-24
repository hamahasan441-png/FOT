package com.fot.core.p23.quant.factor

import com.fot.core.indicators.factor.FactorEngine
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorField
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.indicators.factor.FactorNeed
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
        assertEquals(FactorLibrary.ids.filterNot { it.startsWith("futures_") }.toSet(), seen)
        assertEquals(434, seen.size)
    }

    /** These are formulas of this app, so no other code gives their values. They are calculated here once more by plain loops. */
    @Test fun theFormulasOfPerpetualsGiveWhatTheySay() {
        for (k in 0 until FactorPanels.INSTRUMENTS) {
            fun column(field: FactorField) = panel.column(field)[k]
            val funding = column(FactorField.FUNDING)
            val interest = column(FactorField.OPEN_INTEREST)
            val crowd = column(FactorField.LONG_SHORT)
            val top = column(FactorField.TOP_LONG_SHORT)
            val close = column(FactorField.CLOSE)
            fun mean(x: DoubleArray, i: Int, n: Int): Double { var sum = 0.0; for (j in i - n + 1..i) sum += x[j]; return sum / n }
            val expected = mapOf<String, (Int) -> Double>(
                "funding" to { i -> funding[i] },
                "funding_move" to { i -> funding[i] - mean(funding, i, 60) },
                "interest_move" to { i -> interest[i] / interest[i - 20] - 1 },
                "interest_side" to { i -> (interest[i] / interest[i - 20] - 1) * if (close[i] > close[i - 20]) 1 else if (close[i] < close[i - 20]) -1 else 0 },
                "turnover" to { i -> mean(column(FactorField.VOLUME), i, 20) / mean(interest, i, 20) },
                "crowd" to { i -> crowd[i] },
                "crowd_move" to { i -> crowd[i] / mean(crowd, i, 60) },
                "top" to { i -> top[i] / crowd[i] },
                "top_move" to { i -> top[i] / mean(top, i, 60) },
            )
            assertEquals(FactorLibrary.ids.filter { it.startsWith("futures_") }.toSet(), expected.keys.map { "futures_$it" }.toSet())
            for ((name, value) in expected) for (i in listOf(59, 60, 137, 329)) assertEquals("$name at $i", value(i), values.getValue("futures_$name")[k][i], 1e-9)
        }
        // Nobody can take them for a formula of a book, and a market without these values refuses them.
        for (f in FactorLibrary.all()) assertEquals(f.id, f.id.startsWith("futures_"), FactorNeed.PERPETUAL in f.needs)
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
        // 443 entries are 410 calculations; the rest are the same formula in two books.
        assertEquals(410, groups.size)
        assertEquals(384, FactorLibrary.all().map { it.expression.signalFingerprint }.distinct().size)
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
