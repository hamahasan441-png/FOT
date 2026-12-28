package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.stats.TrialMarket
import com.fot.core.model.AssetClass
import com.fot.core.model.OtherBar
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.omega.MadeMarkets
import com.fot.core.p23.omega.dna.DnaBench
import com.fot.core.p23.omega.dna.DnaScore
import com.fot.core.p23.omega.dna.DnaTrial
import com.fot.core.p23.omega.dna.Gene
import com.fot.core.p23.omega.dna.GeneKind
import com.fot.core.p23.omega.dna.SearchEnd
import com.fot.core.p23.omega.dna.SearchMethod
import com.fot.core.p23.omega.dna.Sides
import com.fot.core.p23.omega.dna.StrategyDna
import com.fot.core.p23.qx.QxRecipeCompiler
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.QxResearchBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StrategyTournamentTest {
    @get:Rule val folder = TemporaryFolder()

    private fun score(robust: Double, id: Long) =
        DnaScore(30, 0.1, 2.0, robust, emptyList(), 3.0, 1.1, 0.2, 4.0, id)

    @Test fun weakSplitCopiesAndSmallSamplesCannotWin() {
        val dna = StrategyDna(Sides.LONG, Gene(GeneKind.CHANNEL_BREAK))
        fun row(n: Int, first: Double, later: Double) = DnaTrial(n, dna, SearchMethod.DISCOVER,
            score = score(first, n.toLong()), later = score(later, n.toLong()))
        val best = row(2, 1.2, 1.1)
        val rows = listOf(row(1, 10.0, 0.1), best.copy(number = 3), best,
            row(4, 4.0, 4.0).copy(later = score(4.0, 4).copy(trades = 29)),
            row(5, 4.0, -0.5), row(6, 8.0, 2.0).copy(score = null),
            row(7, 5.0, 5.0).copy(score = score(5.0, 7).copy(meanR = 0.0)),
            row(8, Double.NaN, 5.0), row(9, 1.2, 1.1))
        val table = StrategyTournament.table(rows)
        assertEquals(listOf(2, 9, 1), table.ranked.map { it.trial.number })
        assertEquals(6, table.excluded.size)
        assertTrue(StrategyTournament.table(table.excluded.drop(1).map { it.first.trial }).ranked.isEmpty())
        assertTrue(StrategyTournament.table(rows, "Range").ranked.isEmpty())
    }

    @Test fun allTwoHundredUseTheSameCostedEngineAndResumeWithoutRepeating() {
        val bars = MadeMarkets.walk(3_000).map { it.copy(tradedValue = it.volume * it.close, other = OtherBar(it.high, it.low, it.close)) }
        val series = MadeMarkets.series(bars).copy(volumeSemantics = DatasetVolumeSemantics.EXCHANGE.label)
        val bench = DnaBench(series, ExecutionCosts(slippagePct = 0.01, commissionPct = 0.02), AssetClass.CRYPTO)
        val starts = StrategyTournament.roster(series)
        assertEquals(200, starts.size)
        assertEquals(200, starts.distinctBy { it.dna.key() }.size)
        val tried = mutableListOf<Int>()
        val partial = StrategyTournament.run(bench, starts, emptyList(), 3,
            { if (tried.size == 5) SearchEnd.CANCELLED else null }) { tried += it.number }
        assertEquals(SearchEnd.CANCELLED, partial.end)
        assertTrue(partial.chosen.isEmpty())
        val timed = StrategyTournament.run(bench, starts, partial.trials, 3, { SearchEnd.TIME }) { error("over time") }
        assertTrue(timed.chosen.isEmpty())
        val full = StrategyTournament.run(bench, starts, partial.trials, 3, { null }) { tried += it.number }
        assertEquals((1..200).toList(), tried)
        assertEquals(SearchEnd.BUDGET, full.end)
        assertTrue(full.trials.all { it.score != null && it.later != null })
        assertEquals(StrategyTournament.table(full.trials).ranked.take(3).map { it.trial }, full.chosen)
        val example = full.trials.first { it.score!!.trades > 0 && it.later!!.trades > 0 }
        assertEquals(bench.search(example.dna), example.score)
        assertEquals(bench.later(example.dna), example.later)
        val groups = StrategyTournament.contexts(full.trials)
        assertTrue(groups.toString(), groups.containsAll(listOf("Trend", "Range", "London 08–17", "New York 08–17", "Tokyo 09–17")))
        val london = full.trials.first { "London 08–17" in it.firstContexts }
        val fills = bench.trades(london.dna, DnaBench.WARM_UP, bench.searchTo)!!
        val local = fills.filter {
            java.time.Instant.ofEpochMilli(bars[it.entryIndex].openTimeEpochMs).atZone(java.time.ZoneId.of("Europe/London")).hour in 8..16
        }
        assertEquals(DnaBench.score(local, DnaBench.WARM_UP, bench.searchTo), london.firstContexts["London 08–17"])
    }

    @Test fun aTournamentIsOptInBudgetedAndSavedWithItsOwnDevelopmentRange() {
        val phone = TestPhone(folder.newFolder())
        val id = phone.import(9_000, pull = 0.01, seed = 4)
        val form = MissionForm(id, TestPhone.start, TestPhone.start + TestPhone.step * 9_000, tournament = true)
        assertTrue(phone.runner.create(form) is MissionRunner.Created.Refused)
        val budget = MissionBudget(maxCandidates = 1, searchTrials = 200)
        assertTrue(phone.runner.create(form.copy(budget = budget.copy(aiProposals = 1))) is MissionRunner.Created.Refused)
        val created = phone.runner.create(form.copy(budget = budget)) as MissionRunner.Created.Saved
        val mission = phone.run(created.mission.id)
        assertEquals(mission.message, MissionState.COMPLETE, mission.state)
        assertTrue(mission.tournament && mission.baseline!!.intact)
        assertTrue(mission.report.contains("Strategy tournament"))
        assertTrue(mission.baseline!!.code.any { it.startsWith(StrategyTournament.VERSION) })
        assertFalse(mission.canSuggest)
        val saved = phone.open().runner.searched(mission.id).single()
        assertEquals(SearchEnd.BUDGET, saved.end)
        assertTrue(saved.trials.size in 1..199)
        assertTrue(saved.trials.none { it.origin == "school.v1.spreadpair" })
        assertEquals(2, saved.trials.count { it.origin == "school.v1.path" })
        assertTrue(StrategyTournament.contexts(saved.trials).isNotEmpty())
        assertEquals(1, saved.chosen.size)
        assertEquals(1, phone.plansRun)
        assertEquals(saved.trials.size, mission.candidates.single().draft.comparedSignals)
        assertEquals(StrategyTournament.table(saved.trials).ranked.take(1).map { it.trial.number }, saved.chosen)
        assertEquals(saved.chosen.map { saved.trials[it - 1].dna }, mission.candidates.map { it.draft.recipe.dna })
        val data = mission.data!!
        assertTrue(data.developmentToMs < data.holdoutFromMs)
        assertEquals(data.developmentToMs, mission.baseline!!.toMs)
        val attempts = phone.trials.count(QxRecipeCompiler.strategyId(QxRecipeFamily.DNA), QxResearchBridge.hypothesisId(id, QxRecipeFamily.DNA),
            TrialMarket("XAUUSD", "5M", data.fromMs, data.developmentToMs))
        assertTrue(attempts.verified && attempts.trials >= saved.trials.size)

        // Change only the reserved tail on a second installation. All development results must be identical.
        val changed = TestPhone(folder.newFolder())
        val boundary = ((data.holdoutFromMs - TestPhone.start) / TestPhone.step).toInt()
        assertTrue(boundary in 1 until 9_000)
        val different = changed.import(9_000, pull = 0.01, seed = 4, calmFrom = boundary, falls = true)
        val repeat = changed.runner.create(form.copy(datasetId = different, budget = budget)) as MissionRunner.Created.Saved
        val other = changed.run(repeat.mission.id)
        assertEquals(other.message, MissionState.COMPLETE, other.state)
        assertTrue(data.fingerprint != other.data!!.fingerprint)
        val second = changed.runner.searched(other.id).single()
        assertTrue("The holdout affected a development result", saved.trials == second.trials)
        assertEquals(saved.chosen, second.chosen)
    }
}
