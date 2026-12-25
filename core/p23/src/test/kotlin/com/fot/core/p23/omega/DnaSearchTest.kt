package com.fot.core.p23.omega

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.indicators.factor.FactorField
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.p23.omega.dna.DnaBench
import com.fot.core.p23.omega.dna.DnaChanges
import com.fot.core.p23.omega.dna.DnaResult
import com.fot.core.p23.omega.dna.DnaScore
import com.fot.core.p23.omega.dna.DnaSearch
import com.fot.core.p23.omega.dna.DnaStart
import com.fot.core.p23.omega.dna.DnaTrial
import com.fot.core.p23.omega.dna.Gene
import com.fot.core.p23.omega.dna.GeneKind
import com.fot.core.p23.omega.dna.MethodRecord
import com.fot.core.p23.omega.dna.SearchEnd
import com.fot.core.p23.omega.dna.SearchMethod
import com.fot.core.p23.omega.dna.Sides
import com.fot.core.p23.omega.dna.StrategyDna
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.exp

class DnaSearchTest {
    private val costs = ExecutionCosts(slippagePct = 0.01, commissionPct = 0.02)
    private fun bench(bars: List<Candle>) = DnaBench(MadeMarkets.series(bars), costs, AssetClass.CRYPTO)

    /** After a close beyond the last 20 bars the price often goes on for a while. A made effect, to see whether the search finds it. */
    private fun breakouts(count: Int, seed: Int): List<Candle> {
        val r = Random(seed.toLong())
        val bars = ArrayList<Candle>()
        var p = 100.0; var push = 0.0; var left = 0
        for (i in 0 until count) {
            val open = p
            var hi = open; var lo = open
            repeat(8) { p *= exp(r.nextGaussian() * 0.0007 + (if (left > 0) push else 0.0) / 8); hi = maxOf(hi, p); lo = minOf(lo, p) }
            left--
            if (left <= 0 && i > 20) {
                val last = bars.takeLast(20)
                if (p > last.maxOf { it.high }) { push = 0.0003; left = 14 } else if (p < last.minOf { it.low }) { push = -0.0003; left = 14 }
            }
            bars += Candle(MadeMarkets.START + i * 900_000L, open, hi, lo, p, 100.0)
        }
        return bars
    }

    @Test fun aRealEffectIsFoundAndHoldsInTheLaterPart() {
        val b = bench(breakouts(12_000, 3))
        val r = DnaSearch.on(b, emptyList(), 240, "test").run(emptyList())
        println("effect: " + r.answer() + " best " + r.chosen.firstOrNull()?.let { "${it.dna.summary()} t=${it.score!!.t} later=${it.later!!.t}" } + " " + r.methods)
        assertTrue(r.answer(), r.chosen.isNotEmpty())
        val best = r.chosen.first()
        assertTrue("${best.dna.summary()}: ${best.score!!.t} and ${best.later!!.t}", best.score!!.t > 4 && best.later!!.t > 2)
        assertTrue(r.trials.size <= 240)
    }

    /** Hundreds of trials on chance alone always leave a good-looking one, so the later part must refuse most of them. */
    @Test fun onChanceAloneTheLaterPartShowsNoGain() {
        val later = ArrayList<Double>(); val first = ArrayList<Double>()
        for (seed in 1..8) {
            val r = DnaSearch.on(bench(MadeMarkets.walk(6_000, seed = 100 + seed)), emptyList(), 120, "test").run(emptyList())
            r.trials.filter { it.later != null }.forEach { first += it.score!!.meanR; later += it.later!!.meanR }
        }
        println("chance: ${first.size} finalists, first ${first.average()} later ${later.average()}")
        assertTrue("${first.average()}", first.average() > 0.05)
        assertTrue("${later.average()}", later.average() < 0.05)
        assertTrue("the search part flatters", first.average() - later.average() > 0.05)
    }

    @Test fun theSameBarsGiveTheSameSearchAndAStoppedOneGoesOn() {
        val bars = MadeMarkets.walk(4_000, seed = 12)
        val whole = DnaSearch.on(bench(bars), listOf("delta(close, 5)"), 90, "test").run(emptyList())
        assertEquals(whole.trials, DnaSearch.on(bench(bars), listOf("delta(close, 5)"), 90, "test").run(emptyList()).trials)
        for (cut in listOf(7, 41, 74)) {
            val saved = LinkedHashMap<String, DnaTrial>()
            val part = DnaSearch.on(bench(bars), listOf("delta(close, 5)"), 90, "test").run(emptyList(), cancelled = { saved.size >= cut }) { saved[it.dna.key()] = it }
            assertEquals(SearchEnd.CANCELLED, part.end)
            assertTrue(part.chosen.isEmpty())
            var fresh = 0
            val rest = DnaSearch.on(bench(bars), listOf("delta(close, 5)"), 90, "test").run(emptyList(), known = saved.values.toList()) { fresh++ }
            assertEquals("cut at $cut", whole.trials, rest.trials)
            assertEquals(whole.chosen, rest.chosen)
            assertTrue("$fresh new and $cut saved of ${whole.trials.size}", fresh <= whole.trials.size - cut + DnaSearch.MAX_LATER)
        }
    }

    /** A made result for every strategy, so that the paths of the search can be seen without a market. */
    private fun score(trades: Int, robust: Double, fall: Double = 5.0, mark: Long = 0, bars: Double = 10.0) = DnaScore(trades, robust / 10, robust, robust, listOf(1.0, 1.0, 1.0, 1.0, 1.0), fall, 1.5, 0.3, bars, mark)
    private fun search(budget: Int, seed: Long = 1, later: (StrategyDna) -> DnaScore? = { score(20, 1.0) }, test: (StrategyDna) -> DnaScore?): DnaSearch {
        val r = Random(seed)
        return DnaSearch(test, later, DnaChanges(r, FactorField.entries.toSet(), listOf("delta(close, 5)")), r, budget)
    }

    @Test fun earlierSearchesChangeWhichMethodComesFirst() {
        fun run(prior: List<MethodRecord>) = Random(3).let { r ->
            DnaSearch({ d -> score(40, (Math.floorMod(d.key().hashCode(), 100)) / 50.0, mark = d.key().hashCode().toLong()) }, { score(20, 1.0) }, DnaChanges(r, FactorField.entries.toSet(), listOf("delta(close, 5)")), r, 150, prior).run(emptyList())
        }
        fun MethodRecord.good() = copy(gain = used * 0.9)
        val told = SearchMethod.entries.map { MethodRecord(it, 4, 0.0) }
        val plain = run(emptyList())
        assertEquals("without earlier searches nothing changes", plain.trials, run(emptyList()).trials)
        for (m in listOf(SearchMethod.TUNE, SearchMethod.COMBINE)) {
            val r = run(told.map { if (it.method == m) it.good() else it })
            val first = r.trials.filter { it.parents.isNotEmpty() }.take(3).map { it.method }
            assertEquals("the method that gave most comes first", listOf(m, m), first.take(2))
            assertTrue("every method still gets its chance: ${r.methods}", r.methods.all { it.used > 0 })
            assertEquals("the result counts only its own uses", r.methods.sumOf { it.used }.toDouble(), plain.methods.sumOf { it.used }.toDouble(), 60.0)
            assertTrue(r.trials.size <= 150)
        }
    }

    @Test fun nothingIsTriedTwiceAndTheBudgetHolds() {
        for (budget in listOf(20, 77, 200)) {
            val tried = ArrayList<String>()
            val r = search(budget) { d -> tried += d.key(); score(40 + d.maxBars, (d.key().hashCode() % 100) / 50.0, mark = d.key().hashCode().toLong()) }.run(emptyList())
            assertEquals(tried.size, tried.toSet().size)
            assertEquals(tried, r.trials.map { it.dna.key() })
            assertTrue("$budget: ${tried.size}", tried.size <= budget)
            assertEquals(r.trials.indices.map { it + 1 }, r.trials.map { it.number })
            assertTrue("a parent comes first", r.trials.all { t -> t.parents.all { it < t.number } })
        }
    }

    @Test fun aSearchWithoutAnyProgressStops() {
        val r = search(2_000) { score(5, 0.0) }.run(emptyList())
        assertEquals(SearchEnd.STAGNATION, r.end)
        assertTrue("${r.trials.size}", r.trials.size < 700)
        assertTrue(r.chosen.isEmpty() && r.trials.none { it.later != null })
        val late = search(2_000) { score(40, 1.0) }.run(emptyList(), overTime = { true })
        assertEquals(SearchEnd.TIME, late.end)
        assertTrue(late.trials.isEmpty())
    }

    /** Only the trigger matters here. The extra conditions of the start add nothing and must go. */
    @Test fun aPartThatAddsNothingIsTakenAway() {
        val start = StrategyDna(Sides.LONG, Gene(GeneKind.SWEEP), listOf(Gene(GeneKind.TREND_SIDE), Gene(GeneKind.HOURS)), Gene(GeneKind.AVERAGE_LOST))
        val r = search(100) { d -> if (d.trigger.kind == GeneKind.SWEEP && d.sides == Sides.LONG) score(60, 3.0, mark = d.key().hashCode().toLong()) else score(60, -1.0, mark = d.key().hashCode().toLong()) }.run(listOf(DnaStart(start, "a made start")))
        val best = r.chosen.first().dna
        assertTrue(best.summary(), best.states.isEmpty() && best.exit == null && best.trigger.kind == GeneKind.SWEEP)
        assertEquals("a made start", r.trials.first().origin)
        assertTrue(r.trials.any { it.method == SearchMethod.SIMPLIFY })
    }

    @Test fun strategiesOfDifferentKindsAreKept() {
        val r = search(300) { d -> score(60, 1.0 + d.maxBars / 100.0, mark = d.key().hashCode().toLong(), bars = d.maxBars / 2.0) }.run(emptyList())
        assertTrue("${r.places}", r.places >= 15)
        val front = DnaSearch.front(r.trials.filter { it.kept })
        for (a in front) for (b in front) if (a !== b) assertTrue(!(b.score!!.robust > a.score!!.robust && b.score!!.drawdownR < a.score!!.drawdownR && b.score!!.trades > a.score!!.trades && b.dna.complexity < a.dna.complexity))
        // The same trades under many names fill one place only.
        val copies = search(120) { d -> score(60, 1.0, mark = 7, bars = d.maxBars / 2.0) }.run(emptyList())
        val kept = copies.trials.filter { it.kept }
        assertTrue("only a simpler name replaces the last one", kept.zipWithNext().all { (a, b) -> b.dna.complexity < a.dna.complexity })
        assertEquals(1, copies.chosen.size)
    }

    @Test fun aMethodThatHelpsIsUsedMoreOften() {
        // Only numbers matter: every step of the holding time is better than the last.
        val r = search(400, seed = 3) { d -> score(60, d.maxBars / 8.0 + d.targetR + d.trigger.values.sumOf { it } / 500, mark = d.key().hashCode().toLong()) }.run(emptyList())
        val used = r.methods.associate { it.method to it.used }
        assertTrue("$used", used.values.all { it > 0 } && r.trials.size <= 400)
        val good = r.methods.maxBy { it.gain / it.used }
        println("methods ${r.methods}")
        assertTrue("${r.methods}", good.used >= r.methods.map { it.used }.average())
    }

    @Test fun fewTradesOrNoTestCountAsNothing() {
        val dna = StrategyDna(Sides.LONG, Gene(GeneKind.SWEEP))
        assertTrue(DnaTrial.fitness(dna, score(29, 9.0)) < DnaTrial.fitness(dna, score(30, -9.0)))
        assertTrue(DnaTrial.fitness(dna, null) < DnaTrial.fitness(dna, score(0, 0.0)))
        val r = search(60) { null }.run(emptyList())
        assertTrue(r.chosen.isEmpty() && r.trials.all { it.score == null && !it.kept })
        assertNotNull(DnaBench.score(emptyList(), 0, 99))
        assertNull(DnaBench.score(null, 0, 99))
    }

    @Test fun oneLuckyPeriodDoesNotCount() {
        val b = bench(MadeMarkets.walk(4_000, seed = 5))
        var seen = 0
        val r = Random(4)
        val changes = DnaChanges(r, emptySet(), emptyList())
        repeat(60) {
            val s = b.search(changes.fresh(null)) ?: return@repeat
            if (s.trades < 30) return@repeat
            seen++
            assertEquals(s.meanR * s.trades, s.blocks.sum(), 1e-6)
            assertTrue("${s.t} ${s.robust}", s.robust < s.t + 0.75)
            assertTrue(s.drawdownR >= 0 && s.exposure in 0.0..1.0)
        }
        assertTrue("$seen", seen > 20)
    }
}
