package com.fot.core.p23.omega

import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.SharedStrategyEvaluator
import com.fot.core.indicators.factor.FactorField
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.FuturesState
import com.fot.core.model.OtherBar
import com.fot.core.model.Timeframe
import com.fot.core.p23.omega.dna.DnaBench
import com.fot.core.p23.omega.dna.DnaChanges
import com.fot.core.p23.omega.dna.Gene
import com.fot.core.p23.omega.dna.GeneKind
import com.fot.core.p23.omega.dna.GeneRole
import com.fot.core.p23.omega.dna.SearchMethod
import com.fot.core.p23.omega.dna.Sides
import com.fot.core.p23.omega.dna.StrategyDna
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.QxRecipeCompiler
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.QxStrategyRecipe
import com.fot.core.strategy.dsl.RuleEvaluator
import com.fot.core.strategy.model.MarketDataNeed
import com.fot.core.strategy.model.StopRule
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.exp

class StrategyDnaTest {
    private val formulas = listOf("delta(close, 5)", "mean(close, 5) - mean(close, 20)")
    private val all = FactorField.entries.toSet()
    /** A walk with the accounts of small traders, who sell what rose and buy what fell, and with a market beside it that moves half as it does. */
    private fun walk(count: Int, seed: Int, start: Double = 100.0) = MadeMarkets.walk(count, seed, start = start).let { bars ->
        val own = MadeMarkets.walk(count, seed + 500, start = start)
        bars.mapIndexed { i, c -> c.copy(futures = FuturesState(longShort = exp(-(c.close - bars[maxOf(0, i - 20)].close) / start * 20)), other = own[i].let { o -> OtherBar((c.high + o.high) / 2, (c.low + o.low) / 2, (c.close + o.close) / 2) }) }
    }
    private val costs = ExecutionCosts(slippagePct = 0.01, commissionPct = 0.02)
    private fun gene(k: GeneKind) = Gene(k, formula = if (k == GeneKind.FORMULA_EXTREME) formulas[0] else "")
    private fun dna(k: GeneKind) = when (k.role) {
        GeneRole.TRIGGER -> StrategyDna(Sides.BOTH, gene(k))
        GeneRole.STATE -> StrategyDna(Sides.BOTH, gene(GeneKind.CHANNEL_BREAK), listOf(gene(k)))
        GeneRole.EXIT -> StrategyDna(Sides.BOTH, gene(GeneKind.CHANNEL_BREAK), exit = gene(k))
    }
    private fun recipe(d: StrategyDna) = QxStrategyRecipe.of(d, "A made hypothesis that is long enough for the check of the text.", "It is only chance, nothing more.")
    private fun compile(d: StrategyDna) = QxRecipeCompiler.compile(QxAiDraft("data", "TESTUSD", Timeframe.M15, "local/test", "audit", recipe(d)), AssetClass.CRYPTO, 1L)

    /** Hundreds of strategies from every method, each made from the ones before. */
    private fun many(count: Int, seed: Long = 1): List<StrategyDna> {
        val r = Random(seed)
        val changes = DnaChanges(r, all, formulas)
        val made = ArrayList<StrategyDna>()
        while (made.size < count) {
            val method = SearchMethod.entries[r.nextInt(SearchMethod.entries.size)]
            fun one() = made.takeIf { it.isNotEmpty() }?.let { it[r.nextInt(it.size)] }
            changes.make(method, one(), one())?.let(made::add)
        }
        return made
    }

    @Test fun everyPartWithItsUsualNumbersIsAValidStrategy() {
        for (k in GeneKind.entries) {
            val d = dna(k)
            assertEquals(k.name, emptyList<String>(), d.errors())
            assertEquals(k.name, emptyList<String>(), recipe(d).errors())
            compile(d)
        }
    }

    @Test fun whatIsMadeObeysTheGrammarAndComesBackFromItsText() {
        val made = many(1_500)
        for (d in made) {
            assertEquals(d.summary(), emptyList<String>(), d.errors())
            assertEquals(d, Json.decodeFromString(StrategyDna.serializer(), Json.encodeToString(StrategyDna.serializer(), d)))
            assertEquals("the order of the states says nothing", d.key(), d.copy(states = d.states.reversed()).key())
        }
        made.distinctBy { it.key() }.take(200).forEach(::compile)
        assertTrue("${made.distinctBy { it.key() }.size}", made.distinctBy { it.key() }.size > 1_000)
        assertEquals("every kind is used", GeneKind.entries.toSet(), made.flatMap { d -> d.genes.map { it.kind } }.toSet())
        assertEquals(Sides.entries.toSet(), made.map { it.sides }.toSet())
    }

    @Test fun aStrategyThatBreaksTheGrammarIsRefused() {
        val good = StrategyDna(Sides.LONG, gene(GeneKind.SWEEP))
        fun bad(d: StrategyDna) = assertTrue(d.summary(), d.errors().isNotEmpty() && recipe(d).errors().isNotEmpty())
        bad(good.copy(trigger = gene(GeneKind.TREND_SIDE)))
        bad(good.copy(states = listOf(gene(GeneKind.SWEEP))))
        bad(good.copy(states = listOf(gene(GeneKind.HOURS), gene(GeneKind.HOURS))))
        bad(good.copy(states = listOf(gene(GeneKind.TREND_STRONG), gene(GeneKind.TREND_WEAK))))
        bad(good.copy(exit = gene(GeneKind.HOURS)))
        bad(good.copy(trigger = Gene(GeneKind.SWEEP, listOf(21.0))))
        bad(good.copy(trigger = Gene(GeneKind.SWEEP, listOf(Double.NaN))))
        bad(good.copy(trigger = Gene(GeneKind.SWEEP, emptyList())))
        bad(good.copy(trigger = Gene(GeneKind.AVERAGE_CROSS, listOf(40.0, 20.0))))
        bad(good.copy(trigger = Gene(GeneKind.SWEEP, formula = "close")))
        bad(good.copy(trigger = Gene(GeneKind.FORMULA_EXTREME, formula = "run(close)")))
        bad(good.copy(stopAtr = 1.55))
        bad(good.copy(structureBars = 10, stopAtr = 2.0))
        bad(good.copy(maxBars = 400))
        assertTrue(recipe(good).copy(atrMultiple = 2.0).errors().isNotEmpty())
        assertTrue(recipe(good).copy(family = QxRecipeFamily.EMA_CROSS).errors().isNotEmpty())
        assertTrue(recipe(good).copy(dna = null).errors().isNotEmpty())
    }

    /** On prices that are turned upside down a long trade starts where a short one started before. */
    @Test fun theShortSideIsTheMirrorOfTheLongSide() {
        val bars = walk(1_200, seed = 4, start = 1_000.0)
        val top = 2_000.0
        val mirror = bars.map { it.copy(open = top - it.open, high = top - it.low, low = top - it.high, close = top - it.close, boughtVolume = it.volume - it.boughtVolume!!, futures = FuturesState(longShort = 1 / it.futures!!.longShort!!), other = it.other!!.let { o -> OtherBar(top - o.low, top - o.high, top - o.close) }) }
        // These look at the size of moves in percent, which is another number upside down, and are the same for both sides.
        val same = setOf(GeneKind.VOLATILITY_HIGH, GeneKind.VOLATILITY_LOW)
        for (k in GeneKind.entries - same) for (gene in listOf(gene(k)) + many(300, k.ordinal + 7L).flatMap { it.genes }.filter { it.kind == k }.take(3)) {
            val long = RuleEvaluator.evaluate(gene.rule(true), bars)
            val short = RuleEvaluator.evaluate(gene.rule(false), mirror)
            val differ = long.indices.count { long[it] != short[it] }
            // Prices far from zero round differently when they are turned, so a tie can fall to the other side.
            assertTrue("${gene.text()}: $differ of ${long.count { it }}", differ <= 2)
            assertTrue("${gene.text()} never holds", long.any { it } || gene != gene(k))
        }
    }

    @Test fun laterBarsChangeNoSignal() {
        val bars = walk(700, seed = 9)
        for (d in GeneKind.entries.map(::dna) + many(60, 5)) {
            val s = compile(d)
            val whole = SharedStrategyEvaluator.evaluateSeries(s, bars)
            for (cut in listOf(331, 512, 640)) assertEquals("${d.summary()} at $cut", whole.subList(0, cut), SharedStrategyEvaluator.evaluateSeries(s, bars.subList(0, cut)))
        }
    }

    /** The search uses the engine of every other backtest and must not see other trades than the final test. */
    @Test fun theBenchGivesTheTradesOfTheBacktest() {
        val series = MadeMarkets.series(walk(3_000, seed = 2))
        val bench = DnaBench(series, costs, AssetClass.CRYPTO)
        var trades = 0
        for (d in GeneKind.entries.map(::dna) + many(40, 11)) {
            val strategy = compile(d)
            val lab = BacktestLabEngine.run(BacktestLabRequest(strategy, series, costs = costs, warmUpBars = DnaBench.WARM_UP, generatedAtEpochMs = 1L,
                positionManagement = PositionManagement(maxBarsInTrade = d.maxBars), startIndex = DnaBench.WARM_UP, endIndex = bench.searchTo))
            assertEquals(d.summary() + lab.errors, "OK", lab.status)
            val own = bench.trades(d, DnaBench.WARM_UP, bench.searchTo)!!
            assertEquals(d.summary(), lab.trades.map { listOf(it.direction, it.entryIndex, it.exitIndex, it.entryPrice, it.exitPrice, it.rMultiple) }, own.map { listOf(it.direction, it.entryIndex, it.exitIndex, it.entryPrice, it.exitPrice, it.rMultiple) })
            if (d.sides == Sides.LONG) assertTrue(own.all { it.direction == Direction.LONG })
            if (d.sides == Sides.SHORT) assertTrue(own.all { it.direction == Direction.SHORT })
            assertTrue(own.all { it.exitIndex <= bench.searchTo && it.durationBars <= d.maxBars + 1 })
            trades += own.size
        }
        assertTrue("$trades", trades > 1_000)
    }

    /** The opposite claim: the signals of one side open the position of the other, in the bench and in the backtest alike. */
    @Test fun theOppositeClaimTradesTheOtherSideAndIsATrialOfItsOwn() {
        val series = MadeMarkets.series(walk(3_000, seed = 4))
        val bench = DnaBench(series, costs, AssetClass.CRYPTO)
        val base = com.fot.core.autonomous.research.ResearchStrategyFactory.baseTrend()
        var trades = 0
        for (d in many(30, 21) + Sides.entries.map { StrategyDna(it, gene(GeneKind.CHANNEL_BREAK)) }) {
            val o = d.copy(against = true)
            assertNotEquals(d.key(), o.key())
            assertFalse(d.key().contains("against"))
            val a = d.rules(base)
            val b = o.rules(base)
            assertEquals(d.summary(), a.shortEntryRules ?: com.fot.core.strategy.dsl.Rules.NEVER, b.entryRules)
            assertEquals(d.summary(), if (d.sides == Sides.SHORT) null else a.entryRules, b.shortEntryRules)
            assertEquals(a.indicatorDependencies, b.indicatorDependencies)
            val lab = BacktestLabEngine.run(BacktestLabRequest(compile(o), series, costs = costs, warmUpBars = DnaBench.WARM_UP, generatedAtEpochMs = 1L,
                positionManagement = PositionManagement(maxBarsInTrade = o.maxBars), startIndex = DnaBench.WARM_UP, endIndex = bench.searchTo))
            val own = bench.trades(o, DnaBench.WARM_UP, bench.searchTo)!!
            assertEquals(o.summary(), lab.trades.map { listOf(it.direction, it.entryIndex, it.exitIndex, it.rMultiple) }, own.map { listOf(it.direction, it.entryIndex, it.exitIndex, it.rMultiple) })
            if (d.sides == Sides.LONG) assertTrue(own.all { it.direction == Direction.SHORT })
            if (d.sides == Sides.SHORT) assertTrue(own.all { it.direction == Direction.LONG })
            trades += own.size
        }
        assertTrue("$trades", trades > 300)
        val plain = StrategyDna(Sides.BOTH, gene(GeneKind.CHANNEL_BREAK))
        assertFalse("saved strategies keep their text", Json.encodeToString(StrategyDna.serializer(), plain).contains("against"))
        assertEquals(plain.copy(against = true), Json.decodeFromString(StrategyDna.serializer(), Json.encodeToString(StrategyDna.serializer(), plain.copy(against = true))))
        assertTrue(plain.copy(against = true).summary().startsWith("Opposite of "))
        assertTrue(com.fot.core.p23.omega.dna.RuleSheet.read("BOTH", "CHANNEL_BREAK", against = true).against)
    }

    @Test fun theSearchCannotSeeTheLaterPart() {
        val bars = walk(3_000, seed = 6)
        val cut = DnaBench(MadeMarkets.series(bars), costs, AssetClass.CRYPTO).searchTo
        // Everything after the first part is replaced by another market.
        val other = walk(3_000, seed = 60)
        val scale = bars[cut].close / other[cut].close
        val changed = bars.subList(0, cut + 1) + other.drop(cut + 1).map { it.copy(open = it.open * scale, high = it.high * scale, low = it.low * scale, close = it.close * scale) }
        val a = DnaBench(MadeMarkets.series(bars), costs, AssetClass.CRYPTO)
        val b = DnaBench(MadeMarkets.series(changed), costs, AssetClass.CRYPTO)
        var differ = 0
        for (d in many(60, 3)) {
            assertEquals(d.summary(), a.search(d), b.search(d))
            if (a.later(d) != b.later(d)) differ++
        }
        assertTrue("$differ", differ > 30)
        assertTrue(a.laterFrom - a.searchTo > StrategyDna.HOLD.max)
    }

    @Test fun oneStrategyHasOneNameAndItsStopMovesWithIt() {
        val d = StrategyDna(Sides.BOTH, gene(GeneKind.SWEEP), listOf(gene(GeneKind.TREND_SIDE)))
        assertEquals(recipe(d).configurationKey(), recipe(d).configurationKey())
        assertNotEquals(recipe(d).configurationKey(), recipe(d.copy(maxBars = 44)).configurationKey())
        assertNotEquals(recipe(d).configurationKey(), recipe(d.copy(sides = Sides.LONG)).configurationKey())
        val wide = recipe(d).withStop(2.4)!!
        assertEquals(emptyList<String>(), wide.errors())
        assertEquals(StopRule.AtrMultiple(2.4, 14), wide.dna!!.stop)
        val structure = d.copy(structureBars = 10)
        assertEquals(null, recipe(structure).withStop(2.0))
        assertEquals(StopRule.Structure(10), compile(structure).stopRule)
        assertEquals("a recipe without parts is saved as before", false, Json { encodeDefaults = true }.encodeToString(QxStrategyRecipe.serializer(),
            QxStrategyRecipe(QxRecipeFamily.EMA_CROSS, 20, 50, 14, 50, 1.5, 2.0, "x", "y")).contains("dna"))
    }

    /** One new low that the other market makes too, and one that it does not. */
    @Test fun smtIsANewLowThatTheOtherMarketDoesNotMake() {
        val closes = DoubleArray(40) { 100.0 + it % 3 }.also { it[30] = 90.0; it[35] = 80.0 }
        val bars = MadeMarkets.closes(*closes).mapIndexed { i, c -> c.copy(other = if (i == 30) OtherBar(50.0, 30.0, 40.0) else OtherBar(50.0, 45.0, 48.0)) }
        val rule = Gene(GeneKind.SMT_SPLIT, listOf(20.0))
        fun held(long: Boolean, of: List<Candle>) = RuleEvaluator.evaluate(rule.rule(long), of).withIndex().filter { it.value }.map { it.index }
        assertEquals("both fell at bar 30", listOf(35), held(true, bars))
        assertEquals("nothing is known without the other market", emptyList<Int>(), held(true, bars.map { it.copy(other = null) }))
        val hole = bars.mapIndexed { i, c -> if (i == 28) c.copy(other = null) else c }
        assertEquals("nor with a hole in it", emptyList<Int>(), held(true, hole))
        assertEquals(setOf(MarketDataNeed.OHLC, MarketDataNeed.OTHER_MARKET), compile(StrategyDna(Sides.LONG, rule)).requiredMarketData)
    }

    @Test fun aGeneTellsWhatTheMarketMustGive() {
        assertEquals(setOf(FactorField.OTHER_HIGH, FactorField.OTHER_LOW), dna(GeneKind.SMT_SPLIT).reads)
        assertEquals(setOf(FactorField.VOLUME, FactorField.BOUGHT), dna(GeneKind.DELTA_SIDE).reads)
        assertEquals(setOf(FactorField.VOLUME), StrategyDna(Sides.LONG, Gene(GeneKind.FORMULA_EXTREME, formula = "corr(close, volume, 10)")).reads - FactorField.CLOSE)
        val plain = DnaChanges(Random(1), setOf(FactorField.OPEN, FactorField.HIGH, FactorField.LOW, FactorField.CLOSE), emptyList())
        repeat(300) { assertFalse(plain.fresh(null).genes.any { it.kind in setOf(GeneKind.DELTA_SIDE, GeneKind.VOLUME_HIGH, GeneKind.FORMULA_EXTREME, GeneKind.SMT_SPLIT, GeneKind.OTHER_AHEAD) }) }
    }

    @Test fun theHoursOfTheDayCanPassMidnight() {
        val bars = List(48) { Candle(MadeMarkets.START + it * 3_600_000L, 1.0, 1.0, 1.0, 1.0, 1.0) }
        fun hours(from: Double, count: Double) = RuleEvaluator.evaluate(Gene(GeneKind.HOURS, listOf(from, count)).rule(true), bars).withIndex().filter { it.value && it.index < 24 }.map { it.index }
        assertEquals((7..15).toList(), hours(7.0, 9.0))
        assertEquals(listOf(0, 1, 2, 22, 23), hours(22.0, 5.0))
        assertEquals((8..23).toList(), hours(8.0, 16.0))
    }
}
