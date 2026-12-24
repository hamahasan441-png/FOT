package com.fot.core.p23.quant.pattern

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.quant.pattern.KnownPattern.*
import java.util.Random
import kotlin.math.exp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KnownPatternsTest {
    private val hour = 3_600_000L
    private val free = ExecutionCosts(slippagePct = 0.0)

    private fun candle(i: Int, open: Double, high: Double, low: Double, close: Double) = Candle(1_600_000_000_000L / hour * hour + i * hour, open, high, low, close, 1.0)

    /** Prices that go in straight lines from corner to corner: pairs of bars and price. */
    private fun path(vararg corners: Pair<Int, Double>): List<Candle> {
        val closes = ArrayList<Double>()
        var price = corners.first().second
        for ((bars, to) in corners.drop(1)) { val from = price; for (i in 1..bars) closes += from + (to - from) * i / bars; price = to }
        val turns = corners.drop(1).runningFold(-1) { bar, c -> bar + c.first }.toSet()
        return closes.mapIndexed { i, close ->
            val open = if (i == 0) corners.first().second else closes[i - 1]
            // Only the corner itself has the highest or lowest price.
            val wick = if (i in turns) 0.03 else 0.01
            candle(i, open, maxOf(open, close) + wick, minOf(open, close) - wick, close)
        }
    }

    private fun upsideDown(c: List<Candle>, around: Double = 1_000.0) = c.map { it.copy(open = around - it.open, high = around - it.low, low = around - it.high, close = around - it.close) }
    private fun series(c: List<Candle>) = MarketSeries("TEST", Timeframe.H1, c)
    private fun text(e: PatternEvent) = "${e.kind} ${e.up} ${e.knownAt} ${e.points.joinToString { "${it.bar}:${"%.6f".format(java.util.Locale.ROOT, it.price)}" }}"

    /** A fair price: every bar holds [steps] small moves. [drift] is added to each of them, and it may read all earlier bars. */
    private fun walk(n: Int, seed: Long, steps: Int = 12, drift: (List<Candle>) -> Double = { 0.0 }): List<Candle> {
        val r = Random(seed)
        val out = ArrayList<Candle>()
        var price = 400.0
        for (i in 0 until n) {
            val open = price
            var high = price
            var low = price
            val push = drift(out)
            repeat(steps) { price += push + 0.3 * r.nextGaussian(); high = maxOf(high, price); low = minOf(low, price) }
            out += candle(i, open, high, low, price)
        }
        return out
    }

    private val lead = 20 to 100.0

    /** The first event of [kind] in prices that follow [corners], and in the same prices upside down. */
    private fun first(kind: KnownPattern, size: Int, vararg corners: Pair<Int, Double>): PatternEvent {
        val c = path(0 to 100.0, *corners)
        val found = KnownPatterns.find(c, size)
        val e = found.firstOrNull { it.kind == kind } ?: throw AssertionError("no $kind in ${found.map(::text)}")
        val other = KnownPatterns.find(upsideDown(c), size).first { it.kind == kind }
        assertEquals(!e.up, other.up)
        assertEquals(e.knownAt, other.knownAt)
        return e
    }

    @Test fun chartPatternsAreFoundWhenThePriceLeavesThem() {
        // A pause at 100 gives the first average ranges, then 8 bars to 108, back to 104, 107.8 and down.
        val double = first(DOUBLE, 24, lead, 8 to 108.0, 6 to 104.0, 6 to 107.8, 10 to 98.0)
        assertFalse(double.up)
        assertEquals(listOf(27, 33, 39), double.points.map { it.bar })
        // 107.8 falls by 0.98 a bar: the fourth close is below 104.
        assertEquals(43, double.knownAt)
        assertEquals(4, double.delay)
        val head = first(HEAD_SHOULDERS, 24, lead, 8 to 108.0, 6 to 104.0, 8 to 112.0, 8 to 104.2, 6 to 108.2, 12 to 96.0)
        assertFalse(head.up)
        assertEquals(listOf(27, 33, 41, 49, 55), head.points.map { it.bar })
        // The line through the lows is at 104.3 here, and the price falls by 1.017 a bar from 108.2.
        assertEquals(59, head.knownAt)
        val triangle = first(TRIANGLE, 24, lead, 8 to 110.0, 6 to 102.0, 6 to 108.0, 6 to 104.0, 8 to 113.0)
        assertTrue(triangle.up)
        // The upper line falls from 110 at bar 27 by 1 in 6 bars, and the price rises by 1.125 a bar from 104 at bar 45.
        assertTrue(triangle.points.map { it.bar }.containsAll(listOf(27, 39)))
        assertEquals(48, triangle.knownAt)
        // Highs that rise from 111 to 112.6 and lows that rise faster, from 102 to 107. The high at bar 52 is known at bar 55, and
        // the price is below the lower line by then.
        val wedge = first(WEDGE, 24, lead, 8 to 108.0, 6 to 102.0, 8 to 111.0, 6 to 107.0, 5 to 112.6, 12 to 97.0)
        assertFalse(wedge.up)
        assertEquals(listOf(33, 41, 47, 52), wedge.points.map { it.bar })
        assertEquals(55, wedge.knownAt)
        val box = first(RECTANGLE, 24, lead, 8 to 106.0, 6 to 101.0, 6 to 106.2, 6 to 101.1, 12 to 112.0)
        assertTrue(box.up)
        val wide = first(BROADENING, 24, lead, 6 to 104.0, 6 to 101.5, 8 to 106.5, 10 to 98.0, 14 to 112.0)
        assertTrue(wide.up)
        val flag = first(FLAG, 24, 40 to 99.5, 8 to 112.0, 6 to 109.0, 8 to 116.0)
        assertTrue(flag.up)
        assertEquals(listOf(39, 47, 53), flag.points.map { it.bar })
        assertEquals("the first close above the rise", 57, flag.knownAt)
    }

    @Test fun harmonicPatternsAreCompleteWhenThePriceReachesTheLastCorner() {
        fun harmonic(kind: KnownPattern, b: Double, c: Double, d: Double): PatternEvent {
            // X at 90, A at 110: one leg of 20.
            val pb = 110 - b * 20
            val pc = pb + c * (110 - pb)
            val e = first(kind, 24, 20 to 100.0, 10 to 90.0, 12 to 110.0, 10 to pb, 10 to pc, 24 to 110 - d * 20 - 4)
            assertTrue(e.up)
            assertEquals(listOf(29, 41, 51, 61), e.points.take(4).map { it.bar })
            // The wicks of 0.03 at X and A make the leg 20.06 long.
            assertEquals(110.03 - d * 20.06, e.points.last().price, 0.001)
            assertEquals(0, e.delay)
            return e
        }
        harmonic(GARTLEY, 0.618, 0.6, 0.786)
        harmonic(BAT, 0.45, 0.6, 0.886)
        harmonic(BUTTERFLY, 0.786, 0.6, 1.27)
        harmonic(CRAB, 0.5, 0.886, 1.618)
        val legs = first(EQUAL_LEGS, 24, 20 to 100.0, 12 to 110.0, 10 to 102.0, 8 to 107.0, 16 to 97.0)
        assertTrue(legs.up)
        assertEquals("8 below the third corner", 99.0, legs.points.last().price, 0.06)
        // A price that closes above the third corner first has other legs.
        assertTrue(KnownPatterns.find(path(0 to 100.0, 20 to 100.0, 12 to 110.0, 10 to 102.0, 8 to 107.0, 4 to 105.0, 4 to 108.0, 14 to 96.0), 24).none { it.kind == EQUAL_LEGS && it.points[2].bar == 49 })
    }

    @Test fun candlePatternsAreKnownAtTheirClose() {
        // 20 bars that fall by 0.3, each with a range of 0.8. The last one ends at 104.
        val falling = (0 until 20).map { i -> val open = 110 - 0.3 * i; candle(i, open, open + 0.2, open - 0.6, open - 0.3) }
        fun check(kind: KnownPattern, vararg bars: Candle) {
            val c = falling + bars
            for ((market, up) in listOf(c to true, upsideDown(c) to false)) {
                val e = KnownPatterns.find(market, 24).filter { it.kind == kind }
                assertEquals("$kind", listOf(c.lastIndex to up), e.map { it.knownAt to it.up })
            }
        }
        check(ENGULFING, candle(20, 103.9, 105.0, 103.8, 104.9))
        check(PIN_BAR, candle(20, 104.0, 104.1, 102.9, 104.05))
        check(STAR, candle(20, 104.0, 104.1, 102.4, 102.5), candle(21, 102.4, 102.6, 102.2, 102.5), candle(22, 102.5, 103.9, 102.4, 103.8))
        check(THREE_BARS, candle(20, 104.0, 104.9, 103.9, 104.8), candle(21, 104.8, 105.7, 104.7, 105.6), candle(22, 105.6, 106.5, 105.5, 106.4))
        check(INSIDE_BREAK, candle(20, 104.0, 104.1, 103.8, 103.9), candle(21, 103.9, 105.0, 103.8, 104.9))
    }

    @Test fun laterBarsChangeNothingAboutThePast() {
        val counted = HashMap<KnownPattern, Int>()
        for (seed in 1L..6L) for (size in listOf(8, 24, 64)) {
            val c = walk(1_500, seed)
            val all = KnownPatterns.find(c, size)
            all.forEach { counted.merge(it.kind, 1, Int::plus) }
            for (end in listOf(200, 463, 731, 1_102, 1_377)) assertEquals("seed $seed size $size until $end", all.filter { it.knownAt < end }.map(::text), KnownPatterns.find(c.subList(0, end), size).map(::text))
            assertTrue(all.all { e -> e.points.all { it.bar <= e.knownAt } && e.points.zipWithNext().all { (a, b) -> a.bar < b.bar } })
        }
        assertEquals("every pattern occurs in random prices", KnownPattern.entries.toSet(), counted.keys)
    }

    @Test fun theMirrorImageOfAMarketHasTheMirrorImageOfItsPatterns() {
        for (seed in 11L..16L) for (size in listOf(8, 24, 64)) {
            val c = walk(1_500, seed)
            fun mirrored(e: PatternEvent) = Triple(e.kind, !e.up, e.knownAt)
            assertEquals(KnownPatterns.find(c, size).map { Triple(it.kind, it.up, it.knownAt) }.toSet(), KnownPatterns.find(upsideDown(c), size).map(::mirrored).toSet())
        }
    }

    @Test fun aRaceEndsAtTheFirstOfTwoPrices() {
        val flat = (0 until 80).map { candle(it, 100.0, 100.5, 99.5, 100.0) }
        val range = DoubleArray(200) { 1.0 }
        // The entry is the open of bar 71, and the two prices are 98 and 102.
        fun race(vararg after: Candle): Pair<Double, Int> = KnownPatternStudy.Races(series(flat.take(71) + after), range).let { it.up[70] to it.end[70] }
        assertEquals(1.0 to 72, race(candle(71, 100.0, 101.0, 99.0, 101.0), candle(72, 101.0, 102.0, 100.5, 102.0)))
        assertEquals(0.0 to 71, race(candle(71, 100.0, 101.0, 97.0, 99.0), candle(72, 101.0, 105.0, 100.5, 102.0)))
        assertEquals("one bar with both prices has no order", 0.5 to 71, race(candle(71, 100.0, 103.0, 97.0, 99.0)))
        assertTrue("not over yet", race(candle(71, 100.0, 101.0, 99.0, 101.0)).first.isNaN())
        val quiet = flat.take(71) + (71 until 200).map { candle(it, 100.0, 100.5, 99.5, 100.0) }
        assertEquals("nothing happened in 100 bars", 0.5 to 170, KnownPatternStudy.Races(series(quiet), range).let { it.up[70] to it.end[70] })
    }

    @Test fun inRandomPricesPatternsRarelyHold() {
        assertNull(KnownPatternStudy.run(series(walk(1_999, 1)), 24, free))
        val reports = (1L..24L).toList().parallelStream().map { KnownPatternStudy.run(series(walk(8_000, 100 + it)), 24, free)!! }.toList()
        assertTrue("held in ${reports.count { it.held.isNotEmpty() }} of 24 markets", reports.count { it.held.isNotEmpty() } <= 4)
        assertTrue("most patterns come often enough", reports.all { it.tested.size >= 12 && it.tried.size == it.tested.size })
        for (r in reports.flatMap { it.tested }) {
            // A fair price gives one half, and both directions together stay near it.
            assertEquals(0.5, r.later.usual, 0.08)
            assertEquals(0.5, r.needed, 0.0)
            assertEquals("a range needs 30 cases", r.later.cases >= 30, r.range != null)
            r.range?.let { (low, high) -> assertTrue(low <= r.later.edge && r.later.edge <= high) }
        }
    }

    /** Prices that go on for 8 bars after an engulfing bar: [strength] in every small move, in its direction or against it. */
    private fun afterEngulfing(n: Int, seed: Long, strength: Double): List<Candle> {
        var push = 0.0
        var left = 0
        return walk(n, seed) { bars ->
            if (left > 0) left--
            if (left == 0) push = 0.0
            if (bars.size > 60) KnownPatterns.find(bars.subList(bars.size - 40, bars.size), 8).lastOrNull { it.kind == ENGULFING && it.knownAt == 39 }?.let { push = if (it.up) strength else -strength; left = 8 }
            push
        }
    }

    @Test fun aPatternThatWorksIsFoundAndSoIsOneThatWorksAgainstItsClaim() {
        for ((direction, seed) in listOf(1.0 to 5L, -1.0 to 6L)) {
            val r = KnownPatternStudy.run(series(afterEngulfing(9_000, seed, direction * 0.12)), 24, free)!!
            val found = r.results.first { it.kind == ENGULFING }
            assertTrue("${found.first.edge} ${found.later.edge} ${found.shiftedP}", found.holds(r.tested.size))
            assertEquals(direction < 0, found.against)
            assertFalse("the last moves do not tell it", found.explained)
        }
    }

    @Test fun aMarketThatGoesOnAfterEveryLargeBarExplainsItsPatterns() {
        // Every bar pushes the next one. Patterns that end with a strong close then work, but no better than the last move alone.
        val c = walk(12_000, 9) { bars -> bars.lastOrNull()?.let { 0.03 * (it.close - it.open) } ?: 0.0 }
        val r = KnownPatternStudy.run(series(c), 24, free)!!
        val breaks = r.results.first { it.kind == INSIDE_BREAK }
        assertTrue("${breaks.later.edge} ${breaks.sameMoves}", breaks.later.edge > 0 && breaks.sameMoves < breaks.later.edge)
        assertTrue(r.held.map { "${it.kind} ${it.later.edge} ${it.sameMoves}" }.toString(), r.held.isNotEmpty() && r.held.count { it.explained } * 2 >= r.held.size)
    }

    private fun together(vararg markets: List<Candle>) = markets.mapIndexed { i, c -> PatternMarket(series(c).copy(symbol = "M$i"), free) }

    @Test fun manyMarketsShowAnEffectThatIsTooSmallForOne() {
        val markets = (1L..8L).toList().parallelStream().map { afterEngulfing(5_000, 20 + it, 0.008) }.toList()
        val alone = markets.map { KnownPatternStudy.run(series(it), 24, free)!! }
        assertTrue("alone it held in ${alone.count { r -> r.held.any { it.kind == ENGULFING } }}", alone.count { r -> r.held.any { it.kind == ENGULFING } } <= 2)
        val all = KnownPatternStudy.run(together(*markets.toTypedArray()), 24)!!
        val found = all.results.first { it.kind == ENGULFING }
        assertTrue("${found.first.edge} ${found.later.edge} ${found.shiftedP}", found.holds(all.tested.size) && !found.against)
        assertEquals(8, found.markets.size)
        assertEquals("every case is there", alone.sumOf { r -> r.results.first { it.kind == ENGULFING }.let { it.first.cases + it.later.cases } }, found.first.cases + found.later.cases)
        assertTrue("another test than one market alone", all.tried.none { it in alone.first().tried })
    }

    @Test fun theSameMarketTwiceIsNoSecondWitness() {
        val c = walk(6_000, 41)
        val one = KnownPatternStudy.run(series(c), 24, free)!!
        val copies = KnownPatternStudy.run(together(c, c, c), 24)!!
        for (r in one.tested) {
            val same = copies.tested.first { it.kind == r.kind }
            assertEquals(3 * r.later.cases, same.later.cases)
            assertEquals(r.later.edge, same.later.edge, 1e-12)
            assertEquals("${r.kind}", r.shiftedP, same.shiftedP, 0.0)
        }
    }

    @Test fun marketsWithOtherPeriodsShareOneTimeAxis() {
        val c = walk(6_000, 42)
        // The second market starts later and misses bars, and the third one is too short.
        val late = walk(6_000, 43).drop(1_500).filterIndexed { i, _ -> i !in 700..760 }
        val r = KnownPatternStudy.run(together(c, late, c.take(1_999)), 24)!!
        assertEquals(listOf("M0", "M1"), r.markets.map { it.symbol })
        assertNull(KnownPatternStudy.run(together(c.take(500), c.take(1_999)), 24))
        // Both markets change from the earlier to the later part at the same time.
        val from = c[60 + ((6_000 - 60) * 0.6).toInt()].openTimeEpochMs
        val later = listOf(c, late).map { own -> KnownPatterns.find(own, 24).count { it.kind == ENGULFING && own[it.knownAt].openTimeEpochMs >= from } }
        assertTrue("$later", later.all { it > 100 })
        // The newest cases have no result yet.
        assertEquals(later.sum().toDouble(), r.results.first { it.kind == ENGULFING }.later.cases.toDouble(), 6.0)
        assertTrue(r.now.all { it.event.knownAt >= r.markets[it.market].candles.size - 24 })
    }

    @Test fun costsRaiseTheShareThatIsNeeded() {
        val c = walk(4_000, 3)
        val cheap = KnownPatternStudy.run(series(c), 24, free)!!
        val dear = KnownPatternStudy.run(series(c), 24, ExecutionCosts(slippagePct = 0.02, commissionPct = 0.1))!!
        // 0.24 percent of about 400 against four average ranges of about 1.7.
        assertTrue(dear.results.all { it.needed in 0.55..0.85 })
        assertEquals(cheap.results.map { it.later.right }, dear.results.map { it.later.right })
    }
}
