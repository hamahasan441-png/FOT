package com.fot.core.p23.benchmark

import com.fot.core.model.Candle
import com.fot.core.p23.quant.level.LevelTest
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs

/** The comparison must find an effect that is there, or its "no" on market data would mean nothing. */
class LevelModelFamiliesTest {
    private fun scores(seed: Long, effect: (DoubleArray) -> Double): Map<String, LevelModelFamilies.Scores> {
        val random = Random(seed)
        var price = 100.0
        val bars = List(40_000) { i -> val o = price; price *= 1 + 0.001 * random.nextGaussian(); Candle(i * 300_000L, o, maxOf(o, price), minOf(o, price), price, 1.0) }
        val tests = List(4_000) { i ->
            val x = DoubleArray(6) { random.nextGaussian() }
            LevelTest(i * 10, i * 10 + 5, true, 100.0, 0.6, random.nextDouble() < 0.6 + effect(x), x)
        }
        return LevelModelFamilies.compare(bars, tests, 6).associateBy { it.name }
    }

    @Test fun aCurvedEffectIsFoundByTreesAndALinearOneByTheModelOfFot() {
        val curved = scores(1) { if (abs(it[0]) < 0.7) 0.12 else -0.12 }
        assertTrue(curved.getValue("boosted trees / chance").z > 3)
        assertTrue(curved.getValue("boosted trees / logistic").z > 3)
        assertTrue(curved.getValue("logistic / chance").z < 2)
        val linear = scores(2) { (0.1 * it[0]).coerceIn(-0.2, 0.2) }
        assertTrue(linear.getValue("logistic / chance").z > 3)
        assertTrue(linear.getValue("boosted trees / logistic").z < 2)
    }

    @Test fun withoutAnEffectNoFamilyBeatsTheChance() {
        for (seed in 3L..6L) scores(seed) { 0.0 }.filterKeys { it.endsWith("/ chance") }.forEach { (name, s) -> assertTrue("$name ${s.z}", s.z < 3) }
    }

    @Test fun theStatesAndTheTrendUseThePastOnly() {
        val random = Random(9)
        val r = DoubleArray(3_000) { (if (it % 1_000 < 500) 0.0005 else 0.002) * random.nextGaussian() }
        val calm = LevelModelFamilies.hiddenStates(r, 2_000)
        assertTrue("the quiet part is recognised", (2_100 until 2_500).count { calm[it] > 0.5 } > 360 && (2_600 until 3_000).count { calm[it] < 0.5 } > 360)
        val changed = r.copyOf().also { for (i in 2_500 until 3_000) it[i] *= 9.0 }
        assertTrue((0 until 2_500).all { abs(LevelModelFamilies.hiddenStates(changed, 2_000)[it] - calm[it]) < 1e-12 })
        var price = 100.0
        val bars = List(600) { i -> price += if (i < 300) 0.1 else -0.1; Candle(i * 300_000L, price, price + 0.1, price - 0.1, price, 1.0) }
        val slope = LevelModelFamilies.kalmanSlope(bars)
        assertTrue(slope[299] > 0 && slope[599] < 0)
        assertTrue(LevelModelFamilies.kalmanSlope(bars.take(400)).withIndex().all { (i, v) -> v == slope[i] })
    }
}
