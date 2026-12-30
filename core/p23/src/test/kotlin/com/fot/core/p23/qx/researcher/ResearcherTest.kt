package com.fot.core.p23.qx.researcher

import com.fot.core.model.Timeframe
import com.fot.core.p23.qx.evolution.StrategyEvolution
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.QuestionKind
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ResearcherTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun lab(start: String, markets: List<ResearchSeries> = FOUR_HOURS, wave: (String) -> Double = { 0.0 }) = Lab(tmp.newFolder(), at(start), markets, archive(wave)).also { it.researcher.acceptTerms(true); it.researcher.switch(true) }

    @Test fun schoolPreferenceSurvivesRestartAndRunsBothDirectionsThroughTheMission() {
        val lab = lab("2026-12-05T23:00:00", listOf(ResearchSeries("BTCUSDT", Timeframe.H4)))
        importMade(lab.phone, "BTCUSDT", Timeframe.H4, YearMonth.of(2020, 12), YearMonth.of(2026, 12), 0.0)
        lab.researcher.setSchool("Price Action")
        val reopened = lab.open()
        assertEquals("Price Action", reopened.researcher.state.school)
        val next = reopened.researcher.book()!!.open.first()
        assertEquals(QuestionKind.SCHOOL, next.kind)
        val result = reopened.researcher.work(true, reopened)
        val mission = reopened.mine().single()
        val message = "$result ${mission.message} ${mission.candidates.map { it.why }}"
        assertEquals(message, MissionState.COMPLETE, mission.state)
        assertEquals(next.key, mission.question!!.key)
        assertEquals(0, mission.budget.searchTrials)
        assertEquals(0, mission.aiRequests)
        assertNull(mission.holdout)
        assertEquals(message, 4, mission.candidates.count { it.refines == null && it.state == CandidateState.TESTED })
        assertEquals(2, SchoolReadings.controls(mission).size)
        assertTrue(mission.log.any { it.facts.containsAll(SchoolReadings.controls(mission)) })
        assertFalse(reopened.researcher.book()!!.open.any { it.key == next.key })
    }

    @Test fun fortyNightsWithRestartsStayInsideTheLimits() {
        var lab = lab("2026-11-20T12:00:00", ResearchSeries.ALL)
        val random = Random(4)
        repeat(40 * 24) { hour ->
            // Android ends the app in the middle of every third mission.
            lab.run = { m -> if (random.nextInt(3) == 0) { lab.phone.missions.save(m.copy(state = MissionState.RUNNING)); throw IllegalStateException("The app ended.") } else lab.finish(m, 1 + random.nextInt(6)) }
            val before = lab.mine().size
            if (runCatching { lab.researcher.work(false, lab) }.isFailure || random.nextInt(4) == 0) lab = lab.open()
            val now = ResearcherLimits.isNight(lab.clock - 1, ZoneOffset.UTC) || ResearcherLimits.isNight(lab.clock, ZoneOffset.UTC)
            if (!now) assertEquals("nothing begins in the daytime", before, lab.mine().size)
            lab.clock = at("2026-11-20T12:00:00") + (hour + 1) * 3_600_000L
        }
        val mine = lab.mine()
        val nights = mine.groupingBy { ResearcherLimits.night(it.createdAtMs, ZoneOffset.UTC) }.eachCount()
        assertTrue("$nights", nights.values.all { it <= 2 } && nights.size > 20)
        val months = mine.groupBy { YearMonth.from(java.time.Instant.ofEpochMilli(it.createdAtMs).atZone(ZoneOffset.UTC)) }.mapValues { (_, all) -> all.sumOf(ResearcherLimits::rules) }
        assertTrue("$months", months.values.all { it <= 100 } && months.getValue(YearMonth.of(2026, 12)) == 100)
        assertEquals("no question twice", mine.size, mine.map { it.question!!.key }.toSet().size)
        assertTrue(mine.all { it.question!!.why.isNotBlank() && it.budget.aiProposals == 0 && it.holdout == null })
        // The diary survived: every question that was asked and every answer.
        val notes = lab.researcher.state.notes
        assertEquals(mine.count { it.state.finished }, notes.count { it.kind == NoteKind.ANSWER })
        assertEquals(mine.size, notes.count { it.kind == NoteKind.ASKED })
        assertTrue(lab.researcher.checks().first { it.name == "Limits" }.ok)
        // These made up missions never told the register about their rules, and that is noticed.
        assertFalse(lab.researcher.checks().first { it.name == "Count" }.ok)
    }

    @Test fun onlyTheOwnerStartsItAndEveryStopHolds() {
        val lab = Lab(tmp.newFolder(), at("2026-12-10T23:00:00"), FOUR_HOURS, archive { 0.0 })
        lab.run = { lab.finish(it, 2) }
        assertEquals("It is switched off.", lab.researcher.work(false, lab))
        lab.researcher.switch(true)
        assertEquals("nothing is downloaded before the terms are accepted", Researcher.NO_DATA, lab.researcher.work(false, lab))
        assertEquals(emptyList<String>(), lab.downloads)
        lab.researcher.acceptTerms(true)
        lab.hold = "The phone is hot."
        assertEquals("The phone is hot.", lab.researcher.work(false, lab))
        assertEquals(0, lab.mine().size)
        lab.hold = null

        // The owner pauses the mission. It stays paused in the next night, and goes on after the switch.
        lab.run = { m -> lab.phone.missions.save(m.copy(state = MissionState.PAUSED, message = "Paused.")) }
        lab.researcher.work(false, lab)
        assertEquals(1, lab.mine().size)
        lab.run = { lab.finish(it, 2) }
        lab.clock += 86_400_000L
        assertEquals("Its mission was paused by you.", lab.researcher.work(false, lab))
        lab.researcher.switch(false)
        lab.researcher.switch(true)
        lab.researcher.work(false, lab)
        assertEquals(listOf(MissionState.COMPLETE, MissionState.COMPLETE), lab.mine().map { it.state })

        // In the daytime it answers one question when it is asked, and that counts for the night.
        lab.clock = at("2026-12-12T15:00:00")
        assertTrue(lab.researcher.work(false, lab).startsWith("It works at night"))
        assertEquals("The question is answered.", lab.researcher.work(true, lab))
        assertEquals(3, lab.mine().size)
        lab.clock = at("2026-12-12T23:00:00")
        assertTrue(lab.researcher.work(false, lab).startsWith("2 questions were asked this night"))
        assertEquals(4, lab.mine().size)
    }

    @Test fun threeProblemsInARowSwitchItOff() {
        val lab = lab("2026-12-10T23:00:00")
        lab.run = { lab.finish(it, 0, MissionState.FAILED) }
        repeat(3) { lab.researcher.work(false, lab); lab.clock += 86_400_000L }
        assertEquals(3, lab.mine().size)
        assertFalse(lab.researcher.state.on)
        assertTrue(lab.researcher.state.stoppedWhy, "The bars cannot be read." in lab.researcher.state.stoppedWhy)
        assertFalse(lab.researcher.checks().first { it.name == "Problems" }.ok)
        // The owner can start it again, and the old problems do not stop it at once.
        lab.researcher.switch(true)
        lab.run = { lab.finish(it, 1) }
        lab.researcher.work(false, lab)
        assertTrue(lab.researcher.state.on)
        assertEquals(5, lab.mine().size)
    }

    @Test fun pricesComeOnceAMonthAndOnlyForTheQuestion() {
        val lab = lab("2027-01-01T23:00:00", listOf(ResearchSeries("BTCUSDT", Timeframe.H4)))
        lab.run = { lab.finish(it, 1) }
        lab.researcher.work(false, lab)
        assertEquals("the newest file is not there yet", listOf("BTCUSDT 4H 2026-12", "BTCUSDT 4H 2026-11"), lab.downloads)
        lab.clock += 86_400_000L
        lab.researcher.work(false, lab)
        assertEquals(3, lab.downloads.size)
        lab.clock = at("2027-01-04T23:00:00")
        repeat(3) { lab.researcher.work(false, lab); lab.clock += 86_400_000L }
        assertEquals(listOf("BTCUSDT 4H 2026-12"), lab.downloads.drop(3))
        assertEquals(2, lab.phone.catalog.list().size)
        assertTrue(lab.mine().last().datasetId != lab.mine().first().datasetId)
    }

    /** Prices of one market go around their mean in waves, those of the other one have no memory. */
    @Test fun aFindingBecomesACandidateTradesOnPaperAndIsTestedElsewhere() {
        val lab = lab("2026-12-05T23:00:00", listOf(ResearchSeries("BTCUSDT", Timeframe.H4), ResearchSeries("ETHUSDT", Timeframe.H4))) { if (it == "BTCUSDT") 0.08 else 0.0 }
        lab.full = "The paper desk is stopped."
        var nights = 0
        while (lab.versions.all().isEmpty() && nights++ < 14) { lab.researcher.work(false, lab); lab.clock = lab.clock / DAY * DAY + DAY + 23 * 3_600_000L }
        val story = lab.researcher.state.notes.joinToString("\n") { it.text } + "\n" + lab.mine().joinToString("\n") { m -> m.candidates.joinToString("\n") { "${m.question!!.symbol} ${it.origin} ${it.verdict} ${it.trades} ${it.why}" } }
        val version = lab.versions.all().firstOrNull() ?: throw AssertionError(story)
        val home = lab.mine().first { m -> m.accepted.isNotEmpty() }
        assertEquals("BTCUSDT", home.question!!.symbol)
        assertNull("the reserved bars stay for the owner", home.holdout)
        assertTrue("only prices after the discovery can confirm it", version.parametersNew.getValue(StrategyEvolution.KNOWN_TO).toLong() >= home.createdAtMs)
        assertNull("nobody but the owner approves", lab.versions.activeVersionId(version.strategyId))
        assertTrue(lab.desk.isEmpty() && lab.researcher.checks().first { it.name == "Rules" }.let { !it.ok && "The paper desk is stopped." in it.text })
        // Several rules can wait. Each is said once, however often the researcher looks.
        lab.researcher.work(true, lab)
        val waits = lab.researcher.state.notes.filter { "waits for a place" in it.text }
        assertTrue(waits.isNotEmpty() && waits.size == lab.researcher.state.taken.values.count { it.isNotEmpty() })
        lab.full = null
        lab.researcher.work(false, lab)
        assertTrue(story, lab.desk.contains(version.versionId))
        assertTrue(lab.researcher.checks().first { it.name == "Rules" }.let { it.ok && "on paper" in it.text })
        // All rules that passed are asked for the other market, one after the other, before other questions.
        val next = lab.researcher.book()!!.open.firstOrNull { it.kind == QuestionKind.ELSEWHERE } ?: lab.mine().first { it.question!!.kind == QuestionKind.ELSEWHERE }.question!!
        assertEquals("ETHUSDT", next.symbol)
        while (lab.mine().none { it.question!!.kind == QuestionKind.ELSEWHERE } && nights++ < 16) { lab.researcher.work(false, lab); lab.clock = lab.clock / DAY * DAY + DAY + 23 * 3_600_000L }
        val there = lab.mine().first { it.question!!.kind == QuestionKind.ELSEWHERE }
        val same = there.candidates.single()
        assertEquals("the rule is not changed for the other market", there.question!!.rules.single().recipe, same.draft.recipe)
        assertTrue(same.verdict, same.verdict != "ACCEPTED")
        assertTrue(lab.researcher.checks().first { it.name == "Count" }.let { it.ok && "All" in it.text })

        // The desk says that it loses: it goes and stays away. The version itself is not changed.
        lab.losers = setOf(version.versionId)
        lab.researcher.work(false, lab)
        assertFalse(version.versionId in lab.desk)
        assertTrue("because of losses" in lab.researcher.checks().first { it.name == "Rules" }.text)
        lab.losers = emptySet()
        lab.clock += DAY
        lab.researcher.work(false, lab)
        assertFalse(version.versionId in lab.desk)

        // The next month brings prices that did not exist. The version is compared with them before a mission reads them.
        lab.clock = at("2027-01-05T23:00:00")
        lab.researcher.work(false, lab)
        val data = lab.phone.catalog.list().filter { it.instrument == "BTCUSDT" }.maxBy { it.timeRangeUtc.lastEventMs }.datasetId
        assertEquals(data, lab.researcher.state.checked[version.versionId])
        val notes = lab.researcher.state.notes.filter { it.atMs >= at("2027-01-05T23:00:00") }
        val compared = notes.indexOfFirst { it.text.startsWith("${version.name} on new prices: ") }
        assertTrue(notes.joinToString("\n") { it.text }, compared >= 0 && "A test needs 30" in notes[compared].text)
        assertTrue("no mission reads the new prices before", notes.take(compared).none { it.kind == NoteKind.ASKED && "BTCUSDT" in it.text })
    }

    companion object {
        private const val DAY = 86_400_000L
        private val FOUR_HOURS = ResearchSeries.ALL.filter { it.timeframe == Timeframe.H4 }
    }
}
