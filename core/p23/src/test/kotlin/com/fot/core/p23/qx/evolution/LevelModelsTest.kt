package com.fot.core.p23.qx.evolution

import com.fot.core.autonomous.execution.CatalogLoad
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.knowledge.KnowledgeSubject
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.quant.level.LevelModel
import com.fot.core.p23.quant.level.LevelStudy
import com.fot.core.p23.qx.QxAnalysisRequest
import com.fot.core.p23.qx.QxLevelResearch
import com.fot.core.p23.qx.QxSnapshotStudy
import com.fot.core.p23.qx.QxSource
import com.fot.core.p23.qx.QxSourceKind
import com.fot.core.p23.qx.chat.ChartTopic
import com.fot.core.p23.qx.chat.ChatAnswers
import com.fot.core.p23.qx.chat.ChatLanguage
import com.fot.core.p23.qx.mission.SeenData
import com.fot.core.p23.qx.mission.TestPhone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LevelModelsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val phone by lazy { TestPhone(tmp.newFolder("phone")) }
    private var clock = TestPhone.NOW
    private fun open() = LevelModels(File(phone.dir, "models"), phone.catalog, phone.plans::developmentLimit, SeenData(phone.catalog, phone.memory, phone.plans, phone.missions)::until, phone.memory) { clock++ }

    private fun study(id: String) = QxLevelResearch(phone.catalog, null, phone.plans::developmentLimit).run(id) as QxLevelResearch.Result.Done
    private fun series(id: String): MarketSeries = (CatalogSeriesProvider(phone.catalog).loadRange(id, null, null) as CatalogLoad.Found).series
    private fun LevelModels.Result.text() = (this as? LevelModels.Result.Done ?: throw AssertionError("$this")).text
    private fun LevelModels.Result.reason() = (this as? LevelModels.Result.Refused ?: throw AssertionError("$this")).reason

    @Test fun aModelIsUsedOnlyAfterNewBarsAndTheOwnerCanGoBack() {
        val models = open()
        val early = study(phone.import(20_000, pull = 0.008, seed = 3))
        val one = models.learn(early)!!
        assertTrue("$one", one.better && one.number == 1 && one.parentId.isEmpty())
        assertNull("the same study makes no second version", models.learn(early))
        assertTrue(models.test(one.id).reason().startsWith("There are no new bars of XAUUSD 5m"))
        assertTrue(models.use(one.id).reason().startsWith("Only a model that did better"))

        val little = phone.import(20_200, pull = 0.008, seed = 3)
        assertTrue(models.test(one.id).reason().endsWith("A test needs ${LevelModels.MIN_VISITS}."))
        assertEquals("a refused test leaves no look", 0, models.state()!!.tests.size)

        val longer = phone.import(40_000, pull = 0.008, seed = 3)
        assertTrue(models.test(one.id).text().startsWith("Better than chance and better than every baseline"))
        val test = models.state()!!.test(one.id)!!
        assertEquals(one.knownToMs, test.fromMs)
        assertTrue("$test", test.lossModel < test.lossAverage && test.lossModel < test.lossChance && test.low > 0 && test.lossOpponent == null)
        assertNotNull(phone.memory.all().single { it.strategyVersion == "level:model-1" && it.category == ResearchMemoryCategory.VERIFIED_FINDING })
        assertNull("nothing is used without the owner", models.state()!!.inUse("XAUUSD", Timeframe.M5))
        models.use(one.id).text()

        // The model that is in use is also an opponent of the next version.
        val two = models.learn(study(longer))!!
        assertEquals(one.id, two.parentId)
        assertEquals(2, two.number)
        phone.import(60_000, pull = 0.008, seed = 3)
        models.test(two.id)
        val second = models.state()!!.test(two.id)!!
        assertEquals(one.id, second.opponentId)
        assertNotNull(second.lossOpponent)
        assertTrue("both models have not read these bars", second.fromMs >= maxOf(two.knownToMs, test.toMs + TestPhone.step))
        assertEquals("a test does not change the choice", one.id, models.state()!!.inUse("XAUUSD", Timeframe.M5)!!.id)

        models.stop("XAUUSD", Timeframe.M5).text()
        assertNull(models.state()!!.inUse("XAUUSD", Timeframe.M5))
        models.use(one.id).text()
        assertEquals("the same after a restart", one.id, open().state()!!.inUse("xau/usd", Timeframe.M5)!!.id)

        // Every bar of the chart gives the same answer when later bars are missing.
        val all = series(longer)
        val plain = LevelStudy.features(FactorPanel.fields(all.candles, tradedVolume = false))
        val visit = LevelStudy.visits(all, plain).tests.last()
        val then = all.copy(candles = all.candles.subList(0, visit.index + 1))
        val forecast = open().forecast(then) as LevelAnswer.Open
        assertEquals(0, forecast.barsAgo)
        assertEquals(visit.level, forecast.level, 0.0)
        assertEquals(LevelModel.of(one.model, plain)!!.probability(visit), forecast.probability, 1e-6)
        assertEquals(1, forecast.model.number)
        val chart = QxSnapshotStudy.inspect(QxAnalysisRequest("levels", "XAUUSD", Timeframe.M5, then.candles.last().openTimeEpochMs + TestPhone.step,
            QxSource("fixture", "test", QxSourceKind.DECLARED_HISTORICAL, "test"), then.candles.takeLast(2_000), extendedMarketEvidence = true))
        for (language in ChatLanguage.entries) {
            val said = ChatAnswers(language).chart(chart, ChartTopic.LEVELS, forecast = forecast)
            val shown = Regex("([0-9.]+) %").findAll(said.text).map { it.groupValues[1].toDouble() / 100 }.toList().takeLast(2)
            assertEquals(said.text, forecast.probability, shown[0], 0.001)
            assertEquals(said.text, forecast.chance, shown[1], 0.001)
            assertTrue(said.evidence.last().toString(), said.evidence.any { it.text.contains("${test.visits}") && it.text.contains("%.4f".format(java.util.Locale.ROOT, test.lossModel)) })
        }
        assertEquals("The prices of this chart are not real.", (open().forecast(then.copy(isSynthetic = true)) as LevelAnswer.None).reason)
        assertTrue((open().forecast(then.copy(timeframe = Timeframe.M15)) as LevelAnswer.None).reason.startsWith("No level model is in use for XAUUSD 15m"))

        File(phone.dir, "models/versions/${one.id}.json").let { it.writeText(it.readText().replace("\"number\":1", "\"number\":7")) }
        assertNull(open().state())
        assertTrue(open().use(one.id).reason().contains("cannot be read"))
        assertNotNull(series(little))
    }

    @Test fun aModelThatFailsOnNewBarsIsKeptAsNegativeKnowledge() {
        val models = open()
        val one = models.learn(study(phone.import(20_000, pull = 0.008, seed = 3)))!!
        // From here on the price does not return any more, so what the model learned is wrong.
        phone.import(60_000, pull = 0.008, seed = 3, calmFrom = 20_000)
        val text = models.test(one.id).text()
        val test = models.state()!!.test(one.id)!!
        assertEquals("$text $test", ForwardOutcome.WORSE, test.outcome)
        assertTrue(models.use(one.id) is LevelModels.Result.Refused)
        val claim = phone.memory.all().single { it.strategyVersion == "level:model-1" }
        assertEquals(ResearchMemoryCategory.REJECTED_HYPOTHESIS, claim.category)
        assertEquals(KnowledgeSubject.NEGATIVE, claim.subject)
        assertTrue("the market changed: ${test.market}", test.market.any { it.unusual })
        assertTrue("the same bars are not a second look", models.test(one.id) is LevelModels.Result.Refused)
    }

    @Test fun aModelWithoutAnEffectIsStoredButNotTested() {
        val models = open()
        val one = models.learn(study(phone.import(20_000, pull = 0.0, seed = 5)))!!
        assertTrue(!one.better)
        phone.import(40_000, pull = 0.0, seed = 5)
        assertTrue(models.test(one.id).reason().contains("did not beat chance"))
    }
}
