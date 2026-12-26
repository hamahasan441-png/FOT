package com.fot.core.autonomous.stats

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Reference values from statsmodels 0.14 `multipletests` and scipy `mannwhitneyu(method="asymptotic")`. */
class MultipleTestingTest {
    private val p = doubleArrayOf(0.01, 0.04, 0.03, 0.005, 0.20, 0.04)

    @Test
    fun `Benjamini-Hochberg gives the values of the reference`() {
        assertArrayEquals(doubleArrayOf(0.03, 0.048, 0.048, 0.03, 0.2, 0.048), MultipleTesting.benjaminiHochberg(p), 1e-12)
    }

    @Test
    fun `Holm gives the values of the reference`() {
        assertArrayEquals(doubleArrayOf(0.05, 0.12, 0.12, 0.03, 0.2, 0.12), MultipleTesting.holm(p), 1e-12)
    }

    @Test
    fun `corrections never make a value smaller and keep the order`() {
        val r = Random(7)
        repeat(50) {
            val x = DoubleArray(r.nextInt(1, 40)) { r.nextDouble() }
            val bh = MultipleTesting.benjaminiHochberg(x)
            val holm = MultipleTesting.holm(x)
            for (i in x.indices) {
                assertTrue(bh[i] >= x[i] - 1e-15 && bh[i] <= 1.0)
                assertTrue(holm[i] >= bh[i] - 1e-15)
                for (j in x.indices) if (x[i] < x[j]) assertTrue(bh[i] <= bh[j] + 1e-15 && holm[i] <= holm[j] + 1e-15)
            }
        }
    }

    @Test
    fun `an empty list stays empty`() {
        assertEquals(0, MultipleTesting.benjaminiHochberg(DoubleArray(0)).size)
        assertEquals(0, MultipleTesting.holm(DoubleArray(0)).size)
    }

    @Test
    fun `Mann-Whitney with ties gives the values of the reference`() {
        val t = RankTests.mannWhitney(doubleArrayOf(1.1, 2.5, 3.0, 3.0, 4.2, 5.0, 6.1), doubleArrayOf(2.0, 3.0, 3.5, 4.0, 6.0, 7.5, 8.0, 9.1))!!
        assertEquals(17.0, t.u, 1e-12)
        assertEquals(0.2226536979813717, t.pTwoSided, 1e-6)
        assertEquals(2 * 17.0 / 56 - 1, t.effect, 1e-12)
    }

    @Test
    fun `Mann-Whitney of fully separated groups`() {
        val t = RankTests.mannWhitney(doubleArrayOf(1.0, 2.0, 3.0, 4.0, 5.0), doubleArrayOf(6.0, 7.0, 8.0, 9.0, 10.0))!!
        assertEquals(0.0, t.u, 0.0)
        assertEquals(0.012185780355344813, t.pTwoSided, 1e-6)
        assertEquals(-1.0, t.effect, 0.0)
    }

    @Test
    fun `Mann-Whitney refuses what it cannot test`() {
        assertNull(RankTests.mannWhitney(doubleArrayOf(1.0), doubleArrayOf(2.0, 3.0)))
        assertNull(RankTests.mannWhitney(doubleArrayOf(1.0, 1.0), doubleArrayOf(1.0, 1.0)))
        assertNull(RankTests.mannWhitney(doubleArrayOf(Double.NaN, 1.0), doubleArrayOf(2.0, 3.0)))
    }

    @Test
    fun `Mann-Whitney on two samples of one distribution passes about as often as it should`() {
        val r = Random(11)
        var below = 0
        repeat(400) {
            val a = DoubleArray(60) { r.nextDouble() }
            val b = DoubleArray(80) { r.nextDouble() }
            if (RankTests.mannWhitney(a, b)!!.pTwoSided < 0.05) below++
        }
        // 5 % of 400 is 20; the bound leaves room for chance.
        assertTrue("$below of 400 below 0.05", below in 6..36)
    }
}
