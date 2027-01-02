package com.fot.core.p23.qx.campaign

import com.fot.core.model.Timeframe
import com.fot.core.p23.omega.found.FoundStage
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.QxStrategyRecipe
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.FailureCause
import com.fot.core.p23.qx.mission.MissionCheck
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.QuestionKind
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.qx.mission.ofCampaign
import com.fot.core.p23.qx.researcher.Lab
import com.fot.core.p23.qx.researcher.ResearchSeries
import com.fot.core.p23.qx.researcher.Researcher
import com.fot.core.p23.qx.researcher.ResearcherLimits
import com.fot.core.p23.qx.researcher.archive
import com.fot.core.p23.qx.researcher.finish
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.ZoneOffset

class CampaignsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun at(text: String) = LocalDateTime.parse(text).toInstant(ZoneOffset.UTC).toEpochMilli()
    private fun lab(start: String = "2026-12-05T23:00:00", wave: (String) -> Double = { 0.0 }) = Lab(tmp.newFolder(), at(start), listOf(BTC, ETH), archive(wave)).also { it.researcher.acceptTerms(true) }
    private fun Lab.begin(idea: String = "After a fast fall the price comes back", p: Permission = Permission(listOf(BTC, ETH), nights = 14, rules = 40)): Campaign =
        (campaigns.start(idea, IdeaReader.read(idea).reading!!, p) as? Campaigns.Started.Yes ?: throw AssertionError("refused")).campaign
    private fun Lab.now() = campaigns.all.last()
    private fun Lab.tests() = phone.missions.all()!!.filter { it.ofCampaign }.sortedBy { it.createdAtMs }
    private fun Lab.night(open: Lab = this): String = open.campaigns.work(false, open).also { clock += 86_400_000L }

    /** A finished test whose best rule failed at [check]. */
    private fun Lab.failed(m: ResearchMission, check: String) {
        finish(m, 2)
        val done = phone.missions.load(m.id)!!
        phone.missions.save(done.copy(candidates = done.candidates.mapIndexed { i, c -> c.copy(origin = m.question!!.rules[i % m.question!!.rules.size].name, draft = c.draft.copy(recipe = m.question!!.rules[i % m.question!!.rules.size].recipe), trades = 200,
            checks = listOf(MissionCheck(check, "FAIL", 0.5, "It failed."))) }))
    }

    @Test fun anIdeaIsReadWithoutAModelAndNothingIsGuessed() {
        val fall = IdeaReader.read("Gold H4: after a fast fall in calm markets the price bounces").let { it.reading!! to it.markets }
        assertEquals(listOf("fall"), fall.first.causes)
        assertEquals("calm", fall.first.condition)
        assertEquals(listOf(ResearchSeries("XAUUSD", Timeframe.H4)), fall.second)
        assertTrue(fall.first.wrongIf.isNotBlank() && fall.first.simpler.isNotBlank())
        assertEquals(listOf("fall"), IdeaReader.read("بیتکۆین دوای دابەزینێکی خێرا بەرز دەبێتەوە").reading!!.causes)
        assertEquals("little volume is not much volume", listOf("dry"), IdeaReader.read("falls with low volume turn").reading!!.causes)
        val unclear = IdeaReader.read("make me money with bitcoin")
        assertNull(unclear.reading)
        assertTrue(unclear.question.isNotBlank() && unclear.choices.size == 4)
        assertEquals(unclear.choices[1].causes, IdeaReader.chosen(unclear.idea, unclear.choices[1]).causes)
        assertTrue(IdeaReader.choices.flatMap { it.causes }.all { com.fot.core.p23.qx.researcher.IdeaBank.cause(it) != null })
    }

    @Test fun nothingBeginsWithoutThePermission() {
        val lab = lab()
        assertEquals(Campaigns.NONE, lab.campaigns.work(false, lab))
        assertFalse(lab.campaigns.hasWork)
        val reading = IdeaReader.read("a fast fall").reading!!
        fun no(p: Permission, idea: String = "After a fast fall") = (lab.campaigns.start(idea, reading, p) as Campaigns.Started.No).reason
        assertTrue(no(Permission(emptyList())).startsWith("Choose at least one market"))
        assertTrue(no(Permission(listOf(BTC), nights = 61)).contains("nights"))
        assertTrue(no(Permission(listOf(BTC), rules = 101)).contains("rules"))
        assertTrue(no(Permission(listOf(BTC), aiCapUsd = "51", model = "m")).contains("dollars"))
        assertTrue(no(Permission(listOf(BTC), aiCapUsd = "3")).contains("model"))
        assertTrue(no(Permission(listOf(BTC)), "short").contains("characters"))
        assertNull("nothing happened yet, so there is no report", lab.campaigns.report(lab.begin()))
        assertTrue("one idea at a time", no(Permission(listOf(BTC))).contains("not over yet"))
        lab.clock = at("2026-12-06T15:00:00")
        assertTrue(lab.campaigns.work(false, lab).startsWith("It works at night"))
        assertEquals(0, lab.tests().size)
        // The owner may ask for one test in the daytime. It counts for the night.
        lab.run = { lab.finish(it, 2) }
        assertEquals("The test is done.", lab.campaigns.work(true, lab))
        assertEquals(1, lab.tests().size)
    }

    @Test fun aRoundGoesFromTheIdeaToTheNextHypothesis() {
        val lab = lab()
        lab.run = { lab.failed(it, "COST_STRESS") }
        val c = lab.begin("Bitcoin comes back after a fast fall", Permission(listOf(BTC, ETH), nights = 3, rules = 40))
        assertTrue(lab.night().contains("tests were made this night"))
        val first = lab.now()
        assertEquals(listOf(HypothesisState.FAILED, HypothesisState.FAILED), first.hypotheses.map { it.state })
        assertEquals(listOf(HypothesisOrigin.IDEA, HypothesisOrigin.NEXT), first.hypotheses.map { it.origin })
        assertEquals("it is written down before it is tested", first.hypotheses[0].claim, lab.tests()[0].question!!.text)
        assertEquals(1, first.hypotheses[1].parent)
        assertEquals("only what the failure asks for changes", listOf(2.5, 3.0), first.hypotheses[1].rules.single().recipe.let { listOf(it.atrMultiple, it.targetR) })
        assertEquals(FailureCause.COSTS, first.hypotheses[0].cause)
        assertEquals(CampaignStep.LEARN, first.step)
        val report = lab.campaigns.report(first)!!
        assertEquals(listOf("2026-12-05", "No rule passed. FOT knows now what does not work."), listOf(report.night, report.title))
        assertTrue(report.complete && report.tests == 2 && report.rules == first.rulesTested && report.needs.isEmpty())
        assertTrue(report.learned.joinToString(), report.learned.size == 2 && report.learned[0].startsWith("H1, BTCUSDT 4H, failed. "))
        assertTrue(report.tonight, report.tonight.startsWith("H3: "))
        assertTrue(first.readNight.isEmpty() && lab.campaigns.read(first.id, report.night))
        assertEquals("2026-12-05", lab.open().campaigns.all.last().readNight)
        assertTrue(first.hypotheses[0].lesson, "Its costs" !in first.hypotheses[0].lesson && first.hypotheses[0].lesson.contains("smaller than the costs"))
        repeat(3) { lab.night() }
        val end = lab.now()
        assertEquals("three nights were allowed", CampaignState.ENDED, end.state)
        assertTrue(end.endedWhy, end.endedWhy.contains("nights that you allowed"))
        assertEquals(3, end.nights.size)
        assertEquals(6, lab.tests().size)
        assertEquals("the other market of the idea was asked too", setOf(BTC, ETH), end.hypotheses.map { it.market }.toSet())
        assertEquals("no rule twice on one market", end.hypotheses.size, end.hypotheses.map { it.market to it.rules.first().recipe.configurationKey() }.toSet().size)
        assertEquals(c.id, end.id)
        assertTrue(lab.tests().all { it.budget.aiProposals == 0 && it.budget.searchTrials == 0 && it.holdout == null })
        // The researcher does not see the tests of a campaign as its own questions, but the limits of the phone count them.
        assertTrue(lab.researcher.book()!!.results.isEmpty())
        assertEquals(end.rulesTested, ResearcherLimits.use(lab.phone.missions.all()!!, lab.clock, ZoneOffset.UTC).rulesThisMonth)
    }

    @Test fun aFailureThatSaysNoEndsThatWay() {
        val lab = lab()
        lab.run = { lab.failed(it, com.fot.core.autonomous.execution.RandomEntryTest.METHOD) }
        lab.begin("After a fast fall", Permission(listOf(BTC), nights = 10, rules = 40))
        repeat(12) { lab.night() }
        val c = lab.now()
        assertTrue("entries that are chance get no second try", c.hypotheses.none { it.origin == HypothesisOrigin.NEXT })
        assertEquals("the reason of the idea and the three close to it", listOf("fall", "cheap", "rejection", "dry"), c.hypotheses.map { it.group })
        assertEquals(CampaignState.ENDED, c.state)
        assertTrue(c.endedWhy, c.endedWhy.startsWith("Every reason that FOT knows"))
    }

    @Test fun aTestThatCouldNotTellIsNoAnswer() {
        val lab = lab()
        lab.run = { m ->
            lab.failed(m, com.fot.core.autonomous.execution.RandomEntryTest.METHOD)
            val done = lab.phone.missions.load(m.id)!!
            lab.phone.missions.save(done.copy(candidates = done.candidates.map { it.copy(verdict = "INCONCLUSIVE", sight = "Up to +0.30 R is still possible, so it cannot tell.", possibleEdgeR = 0.3) }))
        }
        lab.begin("After a fast fall", Permission(listOf(BTC), nights = 1, rules = 40))
        lab.night()
        val h = lab.now().hypotheses.first()
        assertEquals(HypothesisState.UNCLEAR to FailureCause.TOO_SMALL_TO_SEE, h.state to h.cause)
        assertTrue(h.lesson, h.lesson.contains("This is not a no.") && h.lesson.endsWith("Up to +0.30 R is still possible, so it cannot tell."))
        assertEquals("The tests of this night gave no clear answer.", lab.campaigns.report(lab.now())!!.title)
    }

    @Test fun theNumberOfRulesIsNeverExceededAlsoWithRestarts() {
        var lab = lab("2026-11-20T23:00:00")
        lab.begin(p = Permission(listOf(BTC, ETH), nights = 30, rules = 13))
        var n = 0
        repeat(60) {
            // Android ends the app in the middle of every third test.
            lab.run = { m -> if (n++ % 3 == 1) { lab.phone.missions.save(m.copy(state = MissionState.RUNNING)); throw IllegalStateException("The app ended.") } else lab.finish(m, 6) }
            if (runCatching { lab.campaigns.work(false, lab) }.isFailure) lab = lab.open()
            lab.clock += 12 * 3_600_000L
        }
        val c = lab.now()
        assertEquals(CampaignState.ENDED, c.state)
        assertEquals("All 13 rules that you allowed were tested.", c.endedWhy)
        assertEquals(13, c.rulesTested)
        assertEquals(13, lab.tests().sumOf(ResearcherLimits::rules))
        assertTrue(lab.tests().groupingBy { ResearcherLimits.night(it.createdAtMs, ZoneOffset.UTC) }.eachCount().values.all { it <= ResearcherLimits.MISSIONS_PER_NIGHT })
        assertEquals("every test belongs to one hypothesis", lab.tests().map { it.id }.toSet(), c.hypotheses.map { it.missionId }.toSet())
    }

    @Test fun theOwnerCanStopItAtAnyTime() {
        val lab = lab()
        val c = lab.begin()
        // The pause comes in the middle of a test. The work after it does not take it back.
        lab.run = { m -> lab.campaigns.pause(c.id); lab.phone.missions.save(m.copy(state = MissionState.PAUSED, message = "Paused.")) }
        lab.campaigns.work(false, lab)
        assertEquals(CampaignState.PAUSED, lab.now().state)
        assertFalse(lab.campaigns.hasWork)
        assertEquals("You paused it.", lab.campaigns.work(false, lab))
        assertTrue(lab.campaigns.goOn(c.id))
        lab.run = { lab.finish(it, 1) }
        lab.campaigns.work(false, lab)
        assertEquals("the same test went on", 1, lab.now().hypotheses.count { it.missionId == lab.tests()[0].id && it.state == HypothesisState.FAILED })

        assertNull(lab.campaigns.add(c.id, "Ethereum after a new high in calm markets"))
        assertTrue(lab.campaigns.add(c.id, "Ethereum after a new high in calm markets")!!.contains("already"))
        assertTrue(lab.campaigns.add(c.id, "something with candles")!!.contains("did not find a reason"))
        assertEquals("what the owner wrote comes first", HypothesisOrigin.OWNER, lab.campaigns.next(lab.now())!!.origin)
        lab.clock += 86_400_000L
        lab.run = { m ->
            lab.campaigns.end(c.id)
            assertEquals("ending stops the test", MissionState.CANCELLED, lab.phone.missions.load(m.id)!!.state)
            // The thread that tests saves once more at its safe point, which must not keep the mission open.
            lab.phone.missions.save(m.copy(state = MissionState.PAUSED))
        }
        assertEquals(Campaigns.NONE, lab.campaigns.work(false, lab))
        assertTrue(lab.tests().all { it.state.finished })
        assertEquals("You ended it.", lab.now().endedWhy)
        assertEquals(HypothesisState.UNCLEAR, lab.now().hypotheses.first { it.origin == HypothesisOrigin.OWNER }.state)
        assertFalse(lab.campaigns.pause(c.id))
        assertEquals(lab.now(), lab.open().campaigns.all.last())
    }

    @Test fun missingPricesAskTheOwnerAndThreeProblemsEndIt() {
        val lab = lab().also { it.researcher.acceptTerms(false) }
        lab.begin(p = Permission(listOf(BTC, GOLD)))
        val why = lab.campaigns.work(false, lab)
        assertEquals(CampaignState.NEEDS_YOU, lab.now().state)
        assertTrue(why, Researcher.NO_DATA in why && "Connect a source for XAUUSD 4H" in why)
        assertEquals(why, lab.now().needs)
        assertNull(lab.campaigns.report(lab.now()))
        lab.campaigns.work(false, lab)
        assertEquals("one try in a night", listOf("XAUUSD 4H"), lab.fetched)
        assertTrue("a night without a test is not used up", lab.now().nights.isEmpty())
        assertEquals(emptyList<String>(), lab.downloads)
        // Prices of one market are enough to go on.
        lab.researcher.acceptTerms(true)
        lab.run = { lab.finish(it, 0, MissionState.FAILED) }
        lab.night()
        assertEquals("", lab.now().needs)
        assertEquals(setOf(BTC), lab.now().hypotheses.map { it.market }.toSet())
        lab.night()
        assertEquals(3, lab.tests().size)
        assertTrue(lab.now().endedWhy, lab.now().endedWhy.startsWith("3 tests in a row ended without an answer"))
    }

    @Test fun theAiStaysInsideOfItsCostsAndIsPaidOnlyOnce() {
        var lab = lab()
        var n = 0
        fun rule(threshold: Double) = QxStrategyRecipe(QxRecipeFamily.FACTOR_SCORE, 20, 50, 14, 50, 1.5, 2.0, "A fall that is larger than usual for this market brings buyers who waited for a lower price.", "The fall is only the start of a longer one.", "-1 * delta(close, 7)", 60, threshold)
        lab.ai = { lab.spent = lab.spent!! + BigDecimal("0.40"); QxDiscoveryResult.Proposed(QxAiDraft("d", "BTCUSDT", Timeframe.H4, "m", "a", rule(1.0 + 0.1 * n++))) }
        lab.run = { m -> lab.failed(m, com.fot.core.autonomous.execution.RandomEntryTest.METHOD) }
        lab.begin(p = Permission(listOf(BTC), nights = 14, rules = 60, aiCapUsd = "1", model = "anthropic:x"))
        lab.night()
        assertEquals("the idea of the owner is tested first, then the AI has heard a result", listOf(HypothesisOrigin.IDEA, HypothesisOrigin.AI), lab.now().hypotheses.map { it.origin })
        val (goal, cap) = lab.told.single()
        assertEquals("the cap is what the phone spent before plus what is left", "2.50", cap)
        assertTrue(goal, goal.startsWith("Idea: After a fast fall") && "Failed, its entries are not better than chance" in goal && goal.length <= 1_000)
        assertEquals("0.4", lab.now().aiSpentUsd)
        assertEquals("0.4", lab.now().log.last { it.kind == CampaignNoteKind.AI }.costUsd)

        // The app ends after the request was paid and before the answer was saved.
        lab.ai = { lab.spent = lab.spent!! + BigDecimal("0.40"); throw StackOverflowError() }
        assertTrue(runCatching { lab.campaigns.work(false, lab) }.isFailure)
        lab = lab.open()
        assertEquals("1.9", lab.now().aiOpenFromUsd.toBigDecimal().stripTrailingZeros().toPlainString())
        lab.run = { m -> lab.failed(m, com.fot.core.autonomous.execution.RandomEntryTest.METHOD) }
        lab.ai = { lab.spent = lab.spent!! + BigDecimal("0.05"); QxDiscoveryResult.Blocked("Nothing usable.") }
        repeat(9) { lab.night() }
        assertTrue("it ends only when the model gave nothing in three nights: ${lab.now().endedWhy}", lab.now().over && lab.now().endedWhy.startsWith("Every reason"))
        assertEquals(3, lab.now().log.filter { it.kind == CampaignNoteKind.AI && it.hypothesis == 0 }.map { it.night }.distinct().size)
        assertTrue(lab.now().aiSpentUsd, lab.now().spent <= BigDecimal("1"))
        val refused = lab.now().log.filter { it.kind == CampaignNoteKind.AI && "gave no new rule" in it.text }
        assertTrue("it was asked again in later nights", refused.size > 1)
        assertEquals(lab.told.size, refused.size)
        assertEquals("a refused request is not repeated in the same night", refused.size, refused.map { it.night }.distinct().size)
        assertTrue("the answer that was lost is still paid for", lab.now().log.any { it.kind == CampaignNoteKind.AI && it.costUsd == "0.4" && "was lost" in it.text })
        assertTrue("no request may take more than the limit leaves: ${lab.told.map { it.second }}", lab.told.all { it.second.toBigDecimal() <= BigDecimal("2.50") })
        // Without a readable record nothing is asked at all.
        val other = lab().also { it.spent = null; it.ai = { throw AssertionError("asked") }; it.run = { m -> it.finish(m, 1) } }
        other.begin(p = Permission(listOf(BTC), aiCapUsd = "1", model = "anthropic:x"))
        other.night()
        assertEquals(2, other.now().hypotheses.size)
        assertEquals(BigDecimal.ZERO, other.now().spent)
    }

    /** The real tests, with prices that go around their mean in waves on one market and have no memory on the other. */
    @Test fun aRuleThatPassesBecomesASilentEngineAndIsTestedElsewhere() {
        val lab = lab { if (it == "BTCUSDT") 0.08 else 0.0 }
        lab.begin("A price far below its average returns to it", Permission(listOf(BTC, ETH), nights = 14, rules = 60))
        var nights = 0
        while (lab.now().hypotheses.none { it.state == HypothesisState.PASSED } && !lab.now().over && nights++ < 8) lab.night()
        val story = lab.now().log.joinToString("\n") { it.text } + "\n" + lab.tests().joinToString("\n") { m -> m.log.joinToString("\n") { it.summary } }
        val h = lab.now().hypotheses.firstOrNull { it.state == HypothesisState.PASSED } ?: throw AssertionError(story)
        assertEquals(story, BTC, h.market)
        val e = lab.engines.find(h.engineId) ?: throw AssertionError(story)
        assertTrue(e.stage == FoundStage.SILENT || e.stage == FoundStage.REFUSED)
        assertEquals(lab.now().id, e.campaignId)
        assertTrue("a campaign never gives a voice", lab.engines.all().none { it.stage == FoundStage.VOICE || it.proven })
        assertTrue("nobody approves for the owner", lab.versions.all().isEmpty() && lab.desk.isEmpty())
        while (lab.now().hypotheses.none { it.origin == HypothesisOrigin.MARKET && it.over } && !lab.now().over && nights++ < 14) lab.night()
        val there = lab.now().hypotheses.first { it.origin == HypothesisOrigin.MARKET }
        assertEquals(ETH, there.market)
        assertEquals(h.number, there.parent)
        assertEquals("the rule is not changed for the other market", h.passed!!.recipe, lab.tests().first { it.id == there.missionId }.candidates.single().draft.recipe)
        assertEquals(story, HypothesisState.FAILED, there.state)
        assertTrue(lab.tests().all { it.question!!.kind == QuestionKind.CAMPAIGN && it.candidates.all { c -> c.state != CandidateState.TESTED || c.planId != null } })
        assertNotNull(e.past)
        // While an engine is watched, a mission gets the prices from before it only, so the new ones stay for the engine.
        if (e.stage == FoundStage.SILENT) {
            lab.clock = at("2027-01-05T23:00:00")
            lab.researcher.switch(true)
            // It first asks whether the rules of BTC also work on ETH. The prices of BTC get new bars when a question needs them.
            var asked = 0
            while (lab.researcher.dataset(BTC)!!.timeRangeUtc.lastEventMs < e.madeAtMs && asked++ < 5) { lab.researcher.work(false, lab); lab.clock += 86_400_000L }
            assertTrue(lab.researcher.dataset(BTC)!!.timeRangeUtc.lastEventMs > e.madeAtMs)
            assertTrue(lab.researcher.forMission(BTC)!!.timeRangeUtc.lastEventMs < e.madeAtMs)
        }
    }

    private companion object {
        val BTC = ResearchSeries("BTCUSDT", Timeframe.H4)
        val ETH = ResearchSeries("ETHUSDT", Timeframe.H4)
        val GOLD = ResearchSeries("XAUUSD", Timeframe.H4)
    }
}
