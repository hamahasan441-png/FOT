package com.fot.core.p23.omega

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.stats.FalseDiscovery
import com.fot.core.model.Direction
import com.fot.core.p23.omega.chart.ReadMarket
import com.fot.core.p23.omega.chart.ReadingWords
import com.fot.core.p23.omega.engine.EngineId
import com.fot.core.p23.omega.engine.EngineInput
import com.fot.core.p23.omega.engine.EngineRuntime
import com.fot.core.p23.omega.engine.SignalLedger
import com.fot.core.p23.omega.engine.TradeIdea
import com.fot.core.p23.omega.engine.Verdict
import com.fot.core.p23.omega.engine.WorldModel
import com.fot.core.p23.omega.exam.EngineExam
import com.fot.core.p23.omega.exam.ExamDesk
import com.fot.core.p23.omega.exam.ExamLine
import com.fot.core.p23.omega.exam.ExamOutcome
import com.fot.core.p23.omega.exam.ExamQuestion
import com.fot.core.p23.omega.exam.ExamReport
import com.fot.core.p23.omega.exam.ExamVerdict
import com.fot.core.p23.omega.exam.ExamWords
import com.fot.core.p23.omega.exam.SignalScore
import com.fot.core.p23.omega.exam.Voters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** All prices and all reports are made for the tests. */
class ExamDeskTest {
    @get:Rule val folder = TemporaryFolder()

    private fun line(e: EngineId?, verdict: ExamVerdict, chance: Double) = ExamLine(e, verdict, ExamQuestion.SIDE, 500, 400, 0.1, if (verdict == ExamVerdict.WRONG_WAY) -0.1 else 0.1, chance, chance, 0.1, 0.0, "Made.")
    private fun report(symbol: String, vararg lines: ExamLine, signals: SignalScore = SignalScore(0, 0, 0, 0), synthetic: Boolean = false, rules: String = EngineExam.VERSION) =
        ExamReport(symbol, "1H", "feed", synthetic, 0, 1, 2, 10_000, 800, 12, null, lines.toList(), signals, rules)
    private fun market(symbol: String) = ReadMarket(symbol, "1H", "feed")

    @Test fun anEngineThatPointsTheWrongWayLosesItsVoiceAndTheOthersKeepIt() {
        val d = ExamDesk(null)
        assertTrue("nothing is known, so nobody is silent", d.judge(market("A")).muted.isEmpty())
        d.keep(report("A", line(EngineId.LEVELS, ExamVerdict.WRONG_WAY, 0.001), line(EngineId.STRUCTURE, ExamVerdict.HELPS, 0.001), line(EngineId.DELTA, ExamVerdict.NO_PROOF, 0.5)))
        assertEquals(setOf(EngineId.LEVELS), d.judge(market("A")).muted)
        assertTrue("another market keeps all voices", d.judge(market("B")).muted.isEmpty())
        d.choose(Voters.PROVEN)
        assertEquals(EngineId.entries.toSet() - EngineId.STRUCTURE, d.judge(market("A")).muted)
        assertEquals("without an exam nothing is proven", EngineId.entries.toSet(), d.judge(market("B")).muted)
    }

    @Test fun aFindingOfOneExamFadesWhenManyExamsFindNothing() {
        val d = ExamDesk(null)
        val lucky = SignalScore(100, 50, 50, 50, 0.3, 0.2, 0.0, 0.03)
        d.keep(report("A", line(EngineId.LEVELS, ExamVerdict.HELPS, 0.03), signals = lucky))
        assertEquals(ExamVerdict.HELPS, d.of(market("A"))!!.lines.single().verdict)
        assertTrue(d.of(market("A"))!!.signals.helps)
        repeat(9) { d.keep(report("M$it", line(EngineId.LEVELS, ExamVerdict.NO_PROOF, 0.9), signals = lucky.copy(chance = 0.9))) }
        val now = d.of(market("A"))!!
        assertEquals(ExamVerdict.NO_PROOF, now.lines.single().verdict)
        assertTrue(now.lines.single().corrected!! >= FalseDiscovery.LIMIT && "10 exams" in now.lines.single().why)
        assertFalse("ten markets, one of them lucky", now.signals.helps)
        assertEquals("the chance of this exam alone stays readable", 0.03, now.signals.chance!!, 0.0)
        d.keep(report("DEMO", line(EngineId.LEVELS, ExamVerdict.HELPS, 0.0001), synthetic = true))
        assertEquals("made prices prove nothing for real ones", now.lines, d.of(market("A"))!!.lines)
    }

    @Test fun examsAreKeptOverARestartOnePerMarket() {
        val file = File(folder.root, "exams.json")
        ExamDesk(file).apply { keep(report("A", line(EngineId.DELTA, ExamVerdict.NO_PROOF, 0.4))); keep(report("B")); keep(report("A", line(EngineId.DELTA, ExamVerdict.NO_PROOF, 0.6))); choose(Voters.PROVEN) }
        val again = ExamDesk(file)
        assertEquals(listOf("A", "B"), again.all().map { it.symbol })
        assertEquals(0.6, again.of(market("A"))!!.lines.single().chance!!, 0.0)
        assertEquals(Voters.PROVEN, again.voters())
        again.keep(report("C", rules = "exam-0"))
        assertNull("an exam with other rules says nothing about these", again.of(market("C")))
        file.writeText("{broken"); File(file.parentFile, file.name + ".bak1").delete(); File(file.parentFile, file.name + ".bak2").delete()
        assertTrue("a broken file is no reason to stop", ExamDesk(file).all().isEmpty())
    }

    @Test fun aSilentEngineIsNotHeardInTheReadingAndTheRulesHaveAnotherName() {
        val bars = MadeMarkets.walk(700, 3)
        val series = MadeMarkets.series(bars)
        val barMs = series.timeframe.minutes * 60_000L
        fun read(until: Int, muted: Set<EngineId>) = WorldModel.read(EngineInput.at(series.copy(candles = bars.take(until)), bars[until - 1].openTimeEpochMs + barMs, spreadPct = 0.0005, news = emptyList()), EngineRuntime(), muted, emptyList()) { false }
        val at = (320..640).first { read(it, emptySet()).first.idea != null }
        val (all, _) = read(at, emptySet())
        val loud = all.voices.flatMap { listOfNotNull(it.long, it.short) }.map { it.engine }.toSet()
        val (quiet, readings) = read(at, EngineId.entries.toSet())
        assertEquals(Verdict.WAIT, quiet.verdict)
        assertTrue("${quiet.voices}", quiet.voices.isEmpty() && quiet.idea == null)
        assertTrue("they still show what they found", readings.evidence.map { it.engine }.containsAll(loud))
        assertTrue(quiet.reasons.single(), "silent" in quiet.reasons.single())
        assertEquals(WorldModel.VERSION, all.rules)
        assertNotEquals(all.rules, quiet.rules)
        val one = loud.first()
        assertTrue(read(at, setOf(one)).first.voices.none { v -> listOfNotNull(v.long, v.short).any { it.engine == one } })

        val ledger = SignalLedger(null) { all.closedMs }
        val first = (ledger.offer(all, barMs) as SignalLedger.Offer.New).record
        assertEquals(WorldModel.VERSION, first.rules)
        assertNotEquals("other rules make another signal", first.id, (SignalLedger(null) { all.closedMs }.offer(all.copy(rules = WorldModel.rules(setOf(one))), barMs) as SignalLedger.Offer.New).record.id)
        assertEquals("not tested", ExamWords.standing(null, all)!!.short)
        assertNull("nothing to say about Wait", ExamWords.standing(null, quiet))
    }

    @Test fun aSideIsCalledUnprovenUntilItsSignalsHeld() {
        val bars = MadeMarkets.walk(700, 3)
        val series = MadeMarkets.series(bars)
        val barMs = series.timeframe.minutes * 60_000L
        val w = (320..640).firstNotNullOf { n -> WorldModel.read(EngineInput.at(series.copy(candles = bars.take(n)), bars[n - 1].openTimeEpochMs + barMs, spreadPct = 0.0005, news = emptyList()), EngineRuntime()).first.takeIf { it.idea != null } }
        val d = ExamDesk(null)
        val m = ReadMarket(w.symbol, w.timeframe, w.feedId)
        fun with(s: SignalScore): ExamWords.Standing {
            d.keep(ExamReport(m.symbol, m.timeframe, m.feedId, false, 0, 1, 2, 10_000, 800, 12, null, emptyList(), s))
            return ExamWords.standing(d.judge(m), w)!!
        }
        assertEquals("unproven", with(SignalScore(12, 6, 5, 7, 0.9, 0.8)).short)
        assertEquals("unproven", with(SignalScore(200, 100, 70, 130, 0.05, -0.2, 0.0, 0.3)).short)
        assertEquals("costs count", "unproven", with(SignalScore(200, 100, 90, 110, 0.25, -0.01, 0.0, 0.01)).short)
        with(SignalScore(200, 100, 90, 110, 0.4, 0.2, 0.0, 0.01)).let { assertTrue(it.text, it.proven && "no promise" in it.text) }
        assertEquals("fewer voices are other rules", "not tested", ExamWords.standing(d.judge(m), w.copy(rules = "world-1 without 3"))!!.short)
    }

    @Test fun theDeskReadsOnlyFinishedBarsUpToTheChart() {
        val bars = MadeMarkets.walk(6_400, 11)
        val series = MadeMarkets.series(bars.takeLast(300))
        val step = series.timeframe.minutes * 60_000L
        var asked = 0
        // The last bar still runs, and the source already has a bar that the chart does not show.
        val chart = series.copy(candles = series.candles.dropLast(1))
        val r = ExamDesk(null).run(chart, ExecutionCosts(), 6_300, chart.candles.last().openTimeEpochMs + step / 2, null, { null }, { s, n -> asked = n; assertEquals(chart.candles.size - 1, s.candles.size); bars }, { _, _ -> }, { false })
        assertEquals(6_300, asked)
        val report = (r as ExamOutcome.Done).report
        assertEquals("until the end of the last finished bar", chart.candles.last().openTimeEpochMs, report.toMs)
        assertEquals(6_300, report.bars)
        assertTrue(ExamDesk(null).run(series, ExecutionCosts(), 6_300, Long.MAX_VALUE, null, { null }, { s, _ -> s.candles }, { _, _ -> }, { false }) is ExamOutcome.Unavailable)
        assertTrue(ExamDesk(null).run(series, ExecutionCosts(), 6_300, Long.MAX_VALUE, null, { null }, { _, _ -> bars }, { _, _ -> }, { true }) is ExamOutcome.Stopped)
    }

    @Test fun aRoundTripPaysBothFeesTheSlippageAndTheSpread() {
        assertEquals(2 * (0.1 + 0.02) + 100 * 0.01 / 200, ExamDesk.roundTripPct(ExecutionCosts(spreadTicks = 1.0, tickSize = 0.01, slippagePct = 0.02, commissionPct = 0.1), 200.0), 1e-12)
    }

    @Test fun theCostsAreCountedAgainstTheWayToTheStop() {
        val idea = TradeIdea(Direction.SHORT, 200.0, 201.0, 196.0, 0)
        assertEquals("0.24 % of the price, 0.48 times the risk", ReadingWords.costs(idea, 0.24))
        assertNull("nothing is known", ReadingWords.costs(idea, 0.0))
        assertNull("no way to the stop", ReadingWords.costs(idea.copy(stop = 200.0), 0.24))
    }
}
