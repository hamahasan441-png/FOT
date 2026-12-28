package com.fot.core.p23.qx

import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeTier
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStep
import com.fot.core.p23.qx.mission.TestPhone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class QxFormulaDiscoveryTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun discovery(phone: TestPhone, limit: Long? = Long.MAX_VALUE) = QxFormulaDiscovery(phone.catalog, phone.trials) { limit }

    @Test fun aFoundFormulaIsStoredAndBecomesARule() {
        val phone = TestPhone(tmp.newFolder())
        val id = phone.import(20_000, pull = 0.01, seed = 1)
        val done = discovery(phone).run(id) as QxFormulaDiscovery.Result.Done
        assertTrue(QxFormulaDiscovery.answer(done.search), done.search.held.isNotEmpty())
        assertTrue(QxFormulaDiscovery.answer(done.search), Regex("^[0-9]+ formulas? went with the next move in both parts of the data, ").containsMatchIn(QxFormulaDiscovery.answer(done.search)))
        assertEquals("every formula counts", done.search.tried.size, done.trials!!.trials)
        assertEquals("the same search tries nothing new", done.search.tried.size, (discovery(phone).run(id) as QxFormulaDiscovery.Result.Done).trials!!.trials)

        val ledger = KnowledgeLedger(phone.memory) { TestPhone.NOW }
        assertEquals(1 + done.search.held.size, discovery(phone).remember(done, ledger, phone.memory))
        assertEquals(0, discovery(phone).remember(done, ledger, phone.memory))
        assertTrue(phone.memory.all().all { it.tier == KnowledgeTier.T2_STATISTICAL_DISCOVERY && it.symbol == "XAUUSD" })

        val best = done.search.held.first()
        val rule = QxFormulaDiscovery.test(done, best)!!.draft
        assertEquals(emptyList<String>(), rule.recipe.errors())
        assertEquals("low values are turned around", best.result.low, rule.recipe.formula.startsWith("-1 * ("))
        assertEquals(done.search.tried.size, rule.comparedSignals)
        assertNotNull(QxRecipeCompiler.compile(rule, com.fot.core.model.AssetClass.METAL, 1L))
    }

    @Test fun aWrittenFormulaGetsTheSameQuestions() {
        val phone = TestPhone(tmp.newFolder())
        val id = phone.import(12_000, pull = 0.01, seed = 1)
        val done = discovery(phone).examine(id, "close / mean(close, 40)") as QxFormulaDiscovery.Result.Done
        assertEquals(1, done.trials!!.trials)
        val r = done.search.found.single().result
        assertTrue(QxFormulaDiscovery.line(r), r.low && r.heldEqual.size == 4 && r.groups.size == 5)
        assertFalse("currency" in QxFormulaDiscovery.line(r))
        val other = TestPhone(tmp.newFolder())
        val mixed = discovery(other).examine(other.import(12_000, pull = 0.01, seed = 1), "close - mean(close, 40) + ts_rank(close, 5)") as QxFormulaDiscovery.Result.Done
        assertTrue(QxFormulaDiscovery.line(mixed.search.found.single().result).endsWith("mixes price with a plain number."))
        fun reason(formula: String) = (discovery(phone).examine(id, formula) as QxFormulaDiscovery.Result.Unavailable).reason
        assertTrue(reason("close +").contains("Invalid formula"))
        assertTrue(reason("rank(close)").contains("several instruments"))
        assertTrue(reason("volume / mean(volume, 5)").contains("exchange-reported volume"))
        assertTrue(reason("mean(close, 200)").contains("reaches back"))
        assertTrue(reason("close - close").contains("no value"))
        assertEquals("a formula that could not run is no trial", 2, phone.trials.count(QxRecipeCompiler.strategyId(QxRecipeFamily.FACTOR_SCORE), QxResearchBridge.hypothesisId(id, QxRecipeFamily.FACTOR_SCORE)).trials)
    }

    @Test fun aLongerFileOfTheSameMarketGoesOnWithTheCount() {
        val phone = TestPhone(tmp.newFolder())
        fun examine(id: String, formula: String) = (discovery(phone).examine(id, formula) as QxFormulaDiscovery.Result.Done).trials!!.trials
        val old = phone.import(12_000, pull = 0.01, seed = 1)
        assertEquals(1, examine(old, "close / mean(close, 40)"))
        val longer = phone.import(12_300, pull = 0.01, seed = 1)
        assertTrue(old != longer)
        assertEquals(2, examine(longer, "close / mean(close, 20)"))
        assertEquals("the same formula again is no new test", 2, examine(longer, "close / mean(close, 40)"))
        assertEquals("another market", 1, examine(phone.import(12_000, pull = 0.01, seed = 1, name = "XAGUSD"), "close / mean(close, 40)"))
    }

    @Test fun reservedBarsAreNotReadAndANegativeAnswerIsStored() {
        val phone = TestPhone(tmp.newFolder())
        val id = phone.import(12_000, pull = 0.0, seed = 4)
        val times = phone.catalog.get(id)!!.timeRangeUtc
        val limit = times.firstEventMs + 9_000 * 300_000L
        val done = discovery(phone, limit).run(id, budget = 60) as QxFormulaDiscovery.Result.Done
        assertEquals(limit - 300_000L, done.series.candles.last().openTimeEpochMs)
        assertTrue(discovery(phone, null).run(id) is QxFormulaDiscovery.Result.Unavailable)
        assertTrue((discovery(phone, times.firstEventMs + 2_000 * 300_000L).run(id) as QxFormulaDiscovery.Result.Unavailable).reason.contains("at least"))
        discovery(phone, limit).remember(done, KnowledgeLedger(phone.memory) { TestPhone.NOW }, phone.memory)
        if (done.search.held.isEmpty()) assertEquals(ResearchMemoryCategory.REJECTED_HYPOTHESIS, phone.memory.all().single().category)
        val stopped = discovery(phone).run(id, cancelled = { true }) as QxFormulaDiscovery.Result.Done
        assertNull("a stopped search shows nothing and counts nothing", stopped.trials)
        assertTrue(stopped.search.found.isEmpty())
    }

    @Test fun aMissionAboutFormulasSearchesAndTestsThem() {
        val phone = TestPhone(tmp.newFolder())
        phone.import(24_000, pull = 0.01, seed = 1)
        val m = phone.run(phone.create("Gold M5: find a formula that times the price", MissionBudget(maxCandidates = 2)).id)
        assertEquals(m.message, MissionState.COMPLETE, m.state)
        assertTrue(m.report, m.log.first { it.step == MissionStep.STUDY }.facts.any { it.contains("formulas were tried") })
        assertTrue(m.report, m.candidates.any { it.origin.startsWith("Formula search") && it.verdict.isNotEmpty() })
    }
}
