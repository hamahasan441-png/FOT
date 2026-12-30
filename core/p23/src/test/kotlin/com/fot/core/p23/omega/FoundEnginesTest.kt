package com.fot.core.p23.omega

import com.fot.core.model.AssetClass
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.p23.omega.chart.ReadMarket
import com.fot.core.p23.omega.engine.Certainty
import com.fot.core.p23.omega.engine.EngineId
import com.fot.core.p23.omega.engine.EngineInput
import com.fot.core.p23.omega.engine.EngineRuntime
import com.fot.core.p23.omega.engine.Evidence
import com.fot.core.p23.omega.engine.Family
import com.fot.core.p23.omega.engine.FoundVoice
import com.fot.core.p23.omega.engine.Verdict
import com.fot.core.p23.omega.engine.WorldModel
import com.fot.core.p23.omega.found.FoundEngine
import com.fot.core.p23.omega.found.FoundEngines
import com.fot.core.p23.omega.found.FoundSides
import com.fot.core.p23.omega.found.FoundSpeakers
import com.fot.core.p23.omega.found.FoundStage
import com.fot.core.p23.omega.found.SilentLook
import com.fot.core.p23.omega.found.silentLooks
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.QxStrategyRecipe
import com.fot.core.p23.qx.evolution.ErrorLedger
import com.fot.core.p23.qx.evolution.ForwardOutcome
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.MissionQuestion
import com.fot.core.p23.qx.mission.MissionRunner
import com.fot.core.p23.qx.mission.QuestionKind
import com.fot.core.p23.qx.mission.QuestionRule
import com.fot.core.p23.qx.mission.TestPhone
import com.fot.core.p23.qx.researcher.IdeaBank
import com.fot.core.p23.qx.researcher.Idea
import com.fot.core.p23.v4.protocol.ResearchProtocol
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FoundEnginesTest {
    @get:Rule val tmp = TemporaryFolder()

    /** A phone whose clock stands at the end of its first prices, as when a rule passes on the day it was found. */
    private class Lab(val phone: TestPhone, var clock: Long, dir: File = phone.dir) {
        val looks = silentLooks(File(dir, "found-looks"))
        val engines = FoundEngines(File(dir, "found.json"), looks, phone.plans, { ResearchProtocol.experiment(phone.experiments, it)?.verdict }, phone.catalog, { ErrorLedger(looks::all) }) { clock }
        fun open() = Lab(phone.open(), clock)
    }

    private fun done(r: FoundEngines.Result) = r as? FoundEngines.Result.Done ?: throw AssertionError("$r")
    private fun refused(r: FoundEngines.Result) = (r as? FoundEngines.Result.Refused ?: throw AssertionError("$r")).reason

    @Test fun aRuleThatPassedIsWatchedAndSpeaksOnlyAfterTheOwner() {
        val phone = TestPhone(tmp.newFolder())
        phone.import(FIRST, PULL, seed = 1)
        val rule = QuestionRule("Far below its average", QxStrategyRecipe(QxRecipeFamily.FACTOR_SCORE, 20, 50, 14, 50, 2.0, 2.0, "A price far below its average of many bars returns to it in this made market.",
            "The old price is not right any more.", "mean(close, 100) / close", 120, 1.0))
        val question = MissionQuestion(QuestionKind.ELSEWHERE, "test", "XAUUSD", Timeframe.M5, "Does a cheap price rise?", "A test.", listOf(rule))
        val created = phone.runner.create(question, phone.catalog.list().single().datasetId, MissionBudget(maxCandidates = 1)) as MissionRunner.Created.Saved
        val mission = phone.run(created.mission.id)
        assertEquals("${mission.candidates.map { it.why }}", 1, mission.accepted.size)
        val planId = mission.accepted.first().planId!!
        val end = TestPhone.start + FIRST * TestPhone.step
        val lab = Lab(phone, end)
        assertTrue(refused(lab.engines.make("0".repeat(64), "Nothing")).startsWith("The plan is not on this phone"))
        val e = done(lab.engines.make(planId, "Support that holds", mission.id, "c1")).engine
        assertEquals(e.steps.joinToString { it.why }, FoundStage.SILENT, e.stage)
        assertEquals("E1", e.short)
        val past = e.past!!
        assertTrue("$past", past.first >= 30 && past.later >= FoundEngines.MIN_LATER && past.firstPct > 0 && past.laterPct > 0 && past.alikeShare < FoundEngines.ALIKE)
        assertEquals("the same rule is the same engine", e, done(lab.engines.make(planId, "Another name")).engine)

        // Nobody can give it a voice before new prices spoke for it.
        assertTrue(lab.engines.giveVoice(e.id)!!.startsWith("New prices have not spoken"))
        assertTrue(refused(lab.engines.watch(e.id)).startsWith("There are no new prices"))
        phone.import(FIRST + 300, PULL, seed = 1)
        val early = refused(lab.engines.watch(e.id))
        assertTrue(early, early.endsWith("A look needs 30."))
        assertEquals("a look without a result is not a test", 0, lab.looks.all()!!.size)

        phone.import(FIRST + 40_000, PULL, seed = 1)
        assertTrue(lab.engines.progress(e.id)!!.let { it.cases >= it.need })
        val found = done(lab.engines.watch(e.id))
        val look = found.look!!
        assertEquals(look.reason, ForwardOutcome.BETTER, look.outcome)
        assertEquals("no price from before the engine counts", end, look.fromMs)
        assertEquals(FoundStage.YOUR_WORD, found.engine.stage)
        assertEquals(listOf(e.id), lab.engines.waiting().map { it.id })
        val market = ReadMarket("XAUUSD", "5m", "any")
        assertNull("it is silent until the owner says so", FoundSpeakers(lab.engines::all).of(market))
        assertNull(lab.engines.giveVoice(e.id))

        // Everything is still there after a restart.
        val again = lab.open()
        assertEquals(FoundStage.VOICE, again.engines.find(e.id)!!.stage)
        assertTrue(again.engines.find(e.id)!!.steps.last().byOwner)
        assertEquals(listOf("E1"), FoundSpeakers(again.engines::all).of(market)!!.names)
        assertNull("another market does not hear it", FoundSpeakers(again.engines::all).of(ReadMarket("XAGUSD", "5m", "any")))
        assertTrue(refused(again.engines.watch(e.id)).startsWith("There are no new prices"))

        // Now a price that fell goes on falling, and the engine is silent again without anybody asking.
        phone.import(FIRST + 80_000, PULL, seed = 1, calmFrom = FIRST + 40_000, runs = true)
        val over = done(again.engines.watch(e.id))
        assertEquals(over.text, FoundStage.MUTED, over.engine.stage)
        assertNotNull("a muted engine gets no voice", again.engines.giveVoice(e.id))
        assertNull(FoundSpeakers(again.engines::all).of(market))
    }

    /** A bounce at a support is what the engine of FOT for supports says already. A second voice for it would count one fact twice. */
    @Test fun aRuleThatSaysNothingNewBecomesNoEngine() {
        val phone = TestPhone(tmp.newFolder())
        phone.import(BARS, pull = 0.01, seed = 1)
        val mission = phone.run(phone.create("Gold M5: find support and resistance that work").id)
        val lab = Lab(phone, TestPhone.start + BARS * TestPhone.step)
        val e = done(lab.engines.make(mission.accepted.first().planId!!, "Support that holds", mission.id)).engine
        assertEquals(FoundStage.REFUSED, e.stage)
        assertEquals(EngineId.LEVELS, e.past!!.alike)
        assertTrue(e.steps.last().why, e.steps.last().why.endsWith("It would count one fact twice."))
        assertTrue(refused(lab.engines.watch(e.id)).contains("is not watched"))
        assertNotNull(lab.engines.giveVoice(e.id))
    }

    @Test fun aSideComesFromBarsThatWereThere() {
        val bars = MadeMarkets.walk(1_200)
        val rule = engine().rule()
        val whole = FoundSides.say(rule, MadeMarkets.series(bars))
        assertTrue(whole.sides.count { it != Direction.NEUTRAL } > 20)
        for (n in listOf(300, 555, 801, 1_100)) assertEquals("bar $n", whole.sides[n - 1], FoundSides.say(rule, MadeMarkets.series(bars.take(n))).sides[n - 1])
        val cases = FoundSides.cases(rule, MadeMarkets.series(bars), 400)
        assertTrue(cases.cases.all { it.bar >= 400 && whole.since[it.bar] == it.bar })
        assertTrue("no price counts twice", cases.cases.zipWithNext().all { (a, b) -> b.bar - a.bar >= FoundSides.HORIZON })
    }

    /** Whatever they say and however many they are, the found engines are one voice of the two that a side needs. */
    @Test fun foundEnginesNeverMakeASideAlone() {
        val x = EngineInput.at(MadeMarkets.series(MadeMarkets.walk(700)), Long.MAX_VALUE / 2, spreadPct = 0.0005, news = emptyList())
        fun crowd(side: Direction) = object : FoundVoice {
            override val names = List(10) { "E$it" }
            override fun speak(x: EngineInput) = List(10) { Evidence("f$it", EngineId.DISCOVERY, "found.$it", side, 1.0, Family.FOUND, 1, 1, Certainty.CONFIRMED, "Found engine $it speaks.") }
        }
        val muted = EngineId.entries.toSet()
        for (side in listOf(Direction.LONG, Direction.SHORT)) {
            val (w, r) = WorldModel.read(x, EngineRuntime(), muted, emptyList(), crowd(side)) { false }
            assertTrue("${w.verdict}", w.verdict == Verdict.WAIT || w.verdict == Verdict.NO_TRADE)
            assertEquals(listOf(Family.FOUND), w.voices.map { it.family })
            assertEquals(side, w.voices.single().side)
            assertEquals(10, r.found.size)
            assertTrue(w.rules, w.rules.endsWith("with E0,E1,E2,E3,E4,E5,E6,E7,E8,E9"))
        }
        // Evidence that claims another family is not heard, so nobody can pass as a built-in engine.
        val liar = object : FoundVoice { override val names = listOf("E1"); override fun speak(x: EngineInput) = listOf(Evidence("l", EngineId.STRUCTURE, "x", Direction.LONG, 1.0, Family.TREND, 1, 1, Certainty.CONFIRMED, "")) }
        assertTrue(WorldModel.read(x, EngineRuntime(), muted, emptyList(), liar) { false }.first.voices.isEmpty())
        assertEquals("without found engines nothing changes", WorldModel.VERSION, WorldModel.read(x, EngineRuntime()).first.rules)
        assertNotEquals("signals of other rules are never counted together", WorldModel.rules(emptySet()), WorldModel.rules(emptySet(), listOf("E1")))
    }

    @Test fun aVoiceThatDoesNotHelpAnyMoreIsTakenAwayAfterARestartToo() {
        val phone = TestPhone(tmp.newFolder())
        val lab = Lab(phone, 1_000)
        // The app ended after the look was saved and before the engine followed it.
        val store = com.fot.core.p23.storage.P23JsonStore(File(phone.dir, "found.json"), com.fot.core.p23.omega.found.FoundBook.serializer())
        val e = engine().copy(stage = FoundStage.VOICE, proven = true, counted = 0)
        assertTrue(store.save(com.fot.core.p23.omega.found.FoundBook(listOf(e))))
        assertNotNull(lab.looks.add(SilentLook(engineId = e.id, look = 1, datasetId = "d", fingerprint = "f", fromMs = 1, toMs = 2, gains = List(30) { -0.01 }, driftPct = 0.0, costPct = 0.2, low = -0.1, high = 0.1,
            outcome = ForwardOutcome.UNDECIDED, reason = "Nothing is clear.", atMs = 5, level = 0.02, chance = 0.6)))
        val again = lab.open()
        assertTrue(refused(again.engines.watch(e.id)).contains("is not watched"))
        assertEquals(FoundStage.MUTED, again.engines.find(e.id)!!.stage)
        assertFalse(again.engines.find(e.id)!!.mayHaveVoice)
        assertEquals("a look counts once", 1, again.open().engines.find(e.id)!!.counted)
    }

    private fun engine(): FoundEngine {
        val recipe = Idea(listOf(IdeaBank.causes.first())).recipe()
        return FoundEngine(FoundEngine.idOf(recipe, "BTCUSDT", Timeframe.H1), 1, "A price at its highest", 1, "BTCUSDT", Timeframe.H1, AssetClass.CRYPTO, recipe, "p", madeAtMs = 1_000)
    }

    private companion object {
        const val BARS = 75_000
        const val FIRST = 40_000
        const val PULL = 0.004
    }
}
