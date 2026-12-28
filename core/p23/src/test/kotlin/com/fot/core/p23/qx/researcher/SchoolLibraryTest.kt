package com.fot.core.p23.qx.researcher

import com.fot.core.indicators.factor.*
import com.fot.core.model.AssetClass
import com.fot.core.model.OtherBar
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.MarketReadTools
import com.fot.core.p23.agent.factory.NamedFormulas
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.omega.MadeMarkets
import com.fot.core.p23.omega.dna.RuleSheet
import com.fot.core.p23.omega.dna.Sides
import com.fot.core.p23.omega.engine.EngineInput
import com.fot.core.p23.omega.engine.LiquidityEngine
import com.fot.core.p23.quant.*
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.QxRecipeCompiler
import com.fot.core.p23.qx.mission.QuestionKind
import com.fot.core.p23.qx.mission.TestedRule
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class SchoolLibraryTest {
    private val market = ResearchSeries("BTCUSDT", Timeframe.H4)
    private val all = FactorField.entries.toSet()

    @Test fun everyRuleCompilesAndMasterCanReproduceTheSameEntry() {
        val library = SchoolLibrary
        assertEquals(30, library.schools.size)
        assertEquals(50, library.byGroup.size)
        assertEquals(48, library.factors.size)
        val seen = FactorLibrary.all().mapTo(hashSetOf()) { it.expression.signalFingerprint }
        IdeaBank.causes.forEach { seen.add(FactorExpression.parse(it.formula).signalFingerprint) }
        val names = NamedFormulas { null }
        val keys = hashSetOf<String>()
        for (s in library.studies) {
            val formula = s.expression?.let {
                assertTrue(s.title, seen.add(it.signalFingerprint))
                assertEquals(it.fingerprint, names.read(s.factorId).fingerprint)
                assertEquals(it.fields, names.read("mean(${s.factorId},3)").fields)
                it.text
            }
            assertEquals(s.title, 4, s.rules.size)
            for (r in s.rules) {
                val recipe = r.recipe
                assertTrue(r.name, keys.add(recipe.configurationKey()))
                assertEquals(r.name, emptyList<String>(), recipe.errors())
                val dna = recipe.dna!!
                val copy = RuleSheet.read(dna.sides.name, s.trigger.kind.name, dna.states.singleOrNull()?.kind?.name, formula = formula)
                assertEquals(dna.key(), copy.key())
                QxRecipeCompiler.compile(QxAiDraft("d", market.symbol, market.timeframe, "test", "test", recipe), AssetClass.CRYPTO, 1L)
            }
        }
        assertEquals(200, keys.size)
        assertTrue(MarketReadTools.findFactors(mapOf("query" to "wyckoff")).getValue("schoolStudies").contains("school1_spring"))
    }

    @Test fun noFutureBarsAndNoInventedDelta() {
        val peer = MadeMarkets.walk(500, 33)
        val bars = MadeMarkets.walk(500).mapIndexed { i, c ->
            c.copy(tradedValue = c.close * c.volume, other = peer[i].let { OtherBar(it.high, it.low, it.close) })
        }
        val data = MadeMarkets.series(bars).copy(volumeSemantics = DatasetVolumeSemantics.EXCHANGE.label)
        val now = bars[400].openTimeEpochMs
        val snapshot = SchoolReadings.snapshot(EngineInput.at(data, now))
        assertEquals(snapshot, SchoolReadings.snapshot(EngineInput.at(data.copy(candles = bars.take(400)), now)))
        val short = FactorPanel.of("X", bars.take(400), true)
        val full = FactorPanel.of("X", bars, true)
        for (s in SchoolLibrary.factors.values) {
            val v = FactorEngine.evaluate(s.expression!!, full).single()
            assertTrue(s.title, v.any { it.isFinite() })
            assertArrayEquals(s.title, v.copyOf(400), FactorEngine.evaluate(s.expression!!, short).single(), 1e-8)
        }
        val noFlow = data.copy(candles = bars.map { it.copy(boughtVolume = null) })
        assertTrue(SchoolReadings.snapshot(EngineInput.at(noFlow, now)).contains(FactorField.BOUGHT.need!!))
    }

    @Test fun oldPhonesKeepTheirChoicesAndTheQueueDoesNotRepeatTransfersOrPastTests() {
        assertEquals("", Json.decodeFromString(ResearcherState.serializer(), "{}").school)
        fun queue(fields: Set<FactorField>, tests: List<TestedRule> = emptyList()) =
            QuestionBook(emptyList(), emptyList(), tests, 1000L, listOf(market), SchoolLibrary.ALL, mapOf(market to fields)).open
                .filter { it.kind == QuestionKind.SCHOOL }
        assertTrue(queue(emptySet()).isEmpty())
        val plain = queue(all - FactorField.BOUGHT - FactorField.OTHER_CLOSE)
        assertFalse(plain.any { it.group.endsWith(".spring") || it.group.endsWith(".leader") })
        val questions = queue(all)
        assertEquals(50, questions.size)
        val first = questions.first()
        val recipe = first.rules.first().recipe
        val draft = QxAiDraft("d", market.symbol, market.timeframe, "m", "a", recipe)
        val tried = TestedRule("p", draft, AssetClass.CRYPTO, 100L, "REJECTED", false)
        val rest = queue(all, listOf(tried)).flatMap { it.rules }
        assertEquals(199, rest.size)
        assertFalse(rest.any { it.recipe == recipe })
        val winner = TestedRule("p2", draft.copy(symbol = "ETHUSDT"), AssetClass.CRYPTO, 100L, "ACCEPTED", true)
        val open = QuestionBook(emptyList(), listOf(winner), listOf(winner), 1000L, listOf(market), SchoolLibrary.ALL, mapOf(market to all)).open
        assertEquals(QuestionKind.ELSEWHERE, open.first().kind)
        assertEquals(1, open.flatMap { it.rules }.count { it.recipe == recipe })
        assertEquals(setOf(Sides.LONG, Sides.SHORT), first.rules.map { it.recipe.dna!!.sides }.toSet())
    }

    @Test fun onlyAnObservedDipAndRecoveryAtTheSamePriceCounts() {
        val frames = (1L..3L).map { HeatmapFrame(it, it, emptyList(), BookSyncState.SYNCHRONIZED, true) }
        fun change(t: Long, a: Int, b: Int) = LiquidityChange(t, t+1, 100.toBigDecimal(), AggressorSide.BUY,
            a.toBigDecimal(), b.toBigDecimal(), (b-a).toBigDecimal(),
            if (a > b) LiquidityChangeKind.SIZE_DECREASE else LiquidityChangeKind.SIZE_INCREASE)
        val book = LiquidityHeatmapResult(frames, true, "", emptyList(), listOf(change(1, 5, 2), change(2, 2, 4)), emptyList(),
            LiquidityMigration(null, null, null, null, ""), emptyList(), true)
        assertNull(LiquidityEngine.depthHistory(book, 2L))
        assertTrue(LiquidityEngine.depthHistory(book, 3L)!!.contains("Visible refills: 1"))
        assertTrue(LiquidityEngine.depthHistory(book.copy(changes = listOf(change(1, 5, 0), change(2, 0, 4))), 3L)!!.contains("Visible refills: 0"))
    }
}
