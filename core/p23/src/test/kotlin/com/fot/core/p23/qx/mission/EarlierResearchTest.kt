package com.fot.core.p23.qx.mission

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.QxStrategyRecipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Random

class EarlierResearchTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun tested(n: Int, family: QxRecipeFamily, timed: Boolean, symbol: String = "XAUUSD") = TestedRule("plan$n",
        QxAiDraft("d", symbol, Timeframe.M5, "m", "a", QxStrategyRecipe(family, 20, 50, 14, 50, 1.5, 2.0, "h", "a")), AssetClass.METAL, n.toLong(), "", timed)

    @Test fun theRecordIsUsedOnlyWhenItPredictsBetterThanTheAverage() {
        val levels = QxRecipeFamily.LEVEL_BOUNCE
        val trend = QxRecipeFamily.EMA_CROSS
        // Level rules worked and trend rules did not.
        val clear = ResearchRecord(List(40) { i -> tested(i, if (i % 2 == 0) levels else trend, i % 2 == 0) })
        assertTrue("${clear.check!!.loss} ${clear.check!!.lossAverage}", clear.useful && clear.check!!.tests == 35)
        assertTrue(clear.chance(tested(0, levels, true).kind) > 0.8 && clear.chance(tested(0, trend, true).kind) < 0.2)
        assertTrue("a kind without tests stays near the average", clear.chance(tested(0, QxRecipeFamily.RSI_REVERSION, true).kind) in 0.4..0.6)
        assertTrue("another market shares what the family learned", clear.chance(tested(0, levels, true, "XAGUSD").kind) > 0.7)
        // The outcome has nothing to do with the kind of rule.
        val useful = (1L..40L).count { seed -> val r = Random(seed); ResearchRecord(List(40) { i -> tested(i, if (r.nextBoolean()) levels else trend, r.nextBoolean()) }).useful }
        assertTrue("$useful of 40", useful <= 16)
        assertNull("too few tests to know", ResearchRecord(List(20) { i -> tested(i, levels, true) }).check)
        assertFalse(ResearchRecord(emptyList()).useful)
    }

    @Test fun aRuleThatPassedOnOneMarketIsTestedUnchangedOnAnother() {
        val phone = TestPhone(tmp.newFolder())
        phone.import(75_000, pull = 0.01, seed = 1, name = "XAGUSD")
        val silver = phone.run(phone.create("Research Silver M5 and discover why support levels break or reverse.").id)
        assertEquals(silver.report, "ACCEPTED", silver.candidates.first().verdict)
        phone.import(75_000, pull = 0.01, seed = 2)
        val gold = phone.run(phone.create("Research Gold M5 and discover why support levels break or reverse.", MissionBudget(maxCandidates = 4)).id)
        assertEquals(gold.message, MissionState.COMPLETE, gold.state)
        // The studies of both markets can find the same rule. Then it is on the list already and no transfer.
        val key = silver.candidates.first().draft.recipe.configurationKey()
        val same = gold.candidates.first { it.draft.recipe.configurationKey() == key }
        assertEquals("XAUUSD", same.draft.symbol)
        val moved = gold.candidates.filter { it.fromPlan.isNotEmpty() }
        moved.forEach { c ->
            assertEquals("Passed on XAGUSD 5m", c.origin)
            assertEquals(phone.plans.all()!!.first { it.specHash == c.fromPlan }.request.aiDraft!!.recipe.configurationKey(), c.draft.recipe.configurationKey())
        }
        val tests = EarlierResearch(phone.plans, phone.experiments, phone.missions)
        val all = tests.tests()!!
        assertTrue(all.any { it.draft.symbol == "XAGUSD" && it.verdict == "ACCEPTED" && it.timed })
        assertTrue(tests.transfers(all, "XAUUSD") { true }.all { it.draft.symbol == "XAGUSD" })
        assertTrue("a rule is not moved to its own market", tests.transfers(all, "XAGUSD") { true }.none { it.draft.symbol == "XAGUSD" })
    }
}
