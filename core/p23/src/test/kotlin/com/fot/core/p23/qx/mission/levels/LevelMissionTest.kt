package com.fot.core.p23.qx.mission.levels

import com.fot.core.autonomous.live.LiveScene
import com.fot.core.autonomous.live.WindowPhase
import com.fot.core.autonomous.live.ResearchEventKind
import com.fot.core.autonomous.live.ResearchEvents
import com.fot.core.autonomous.live.ResearchProbe
import com.fot.core.p23.qx.mission.*
import com.fot.core.p23.v4.OptimizationCancellation
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import kotlinx.serialization.json.Json
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LevelMissionTest {
    @get:Rule val temp = TemporaryFolder()

    private fun form(phone: TestPhone, n: Int = 12_000, cost: Double = 0.02, seed: Long = 1337L): MissionForm {
        val id = phone.import(n, 0.002, seed, synthetic = true)
        val levels = LevelRequest(calendar = null, prices = LevelPrices.BID, latencyMs = 0,
            costs = LevelRequest().costs.copy(spreadTicks = 20.0, commissionPerUnit = cost), exploratory = true)
        return MissionForm(id, TestPhone.start, TestPhone.start + n * TestPhone.step - 1,
            "Study XAUUSD M5 bounce or break", MissionBudget(maxCandidates = 7), levels = levels, requestId = "turn-1")
    }

    private fun TestPhone.mission(f: MissionForm, by: String = "") = when (val result = runner.create(f, by)) {
        is MissionRunner.Created.Saved -> result.mission
        is MissionRunner.Created.Refused -> error(result.reason)
    }

    private fun TestPhone.export(id: String, output: ByteArrayOutputStream) =
        MissionExport(missions, runner::searched, catalog::get, { null }, { 42L }) { _, _ ->
            error("A level export may not evaluate a rule again")
        }.write(id, output, {}) { false }

    @Test fun oneOwnerStartAndOneLocalStudyAfterRestart() {
        val phone = TestPhone(temp.newFolder())
        val f = form(phone)
        val proposed = phone.mission(f, "Master AI")
        assertTrue(proposed.waitsForOwner)
        assertNull(proposed.data)
        assertNull(proposed.levelRun)
        assertTrue(proposed.log.isEmpty())
        assertEquals(proposed, phone.open().mission(f, "Master AI"))
        assertTrue(phone.runner.create(f.copy(idea = "Changed goal"), "Master AI") is MissionRunner.Created.Refused)
        val events = ResearchEvents(flowCapacity = 8_000, milestoneCapacity = 8_000)
        val done = ResearchProbe.within(events, proposed.id) { phone.run(proposed.id) }
        assertEquals(done.message, MissionState.COMPLETE, done.state)
        assertTrue(done.baseline!!.intact)
        assertEquals(done.reportHash, LevelReport.of(done.copy(usedMs = done.usedMs + 92_000)).second)
        val run = done.levelRun!!
        assertEquals(4, run.receipts.size)
        assertEquals(4, run.choices.size)
        assertTrue(run.choices.all { it.intact && it.trials.size == 7 })
        assertEquals(28, run.validation!!.trials)
        assertTrue(run.choices.all { it.equation?.valid == true && it.equation!!.validationEnds < it.window.test.from })
        assertTrue(run.plan.maximumTrials <= done.budget.searchTrials)
        assertTrue(run.choices.sumOf { it.equation!!.trials.size } + run.validation!!.trials <= done.budget.searchTrials)
        assertEquals(0, done.aiRequests)
        assertTrue(phone.asked.isEmpty())
        assertTrue(phone.memory.all().isEmpty())
        assertTrue(done.evidence.isNotEmpty())
        assertNull(done.holdout)
        assertNull(done.confirmedRule)
        assertTrue(run.plan.synthetic)
        val reopened = phone.open()
        assertEquals(done, reopened.run(done.id))
        val records = reopened.missions.levelRecords(done.id)
        assertEquals(1, reopened.missions.all()!!.size)
        assertTrue(records.flatMap { it.predictions }.isNotEmpty())
        assertTrue(records.all { it.mission == proposed.id && it.synthetic && it.receipt() in run.receipts })
        val shown = events.since(0)
        assertEquals(4, shown.count { it.kind == ResearchEventKind.WALK_FORWARD_WINDOW_FROZEN })
        assertTrue(shown.filter { it.market != null }.all { it.market!!.synthetic })
        assertTrue(shown.none { (it.toMs ?: 0) >= run.plan.schedule.reserve.from })
        assertTrue(shown.any { it.kind == ResearchEventKind.PATTERN_DETECTED })
        assertTrue(shown.any { it.kind == ResearchEventKind.BARS_TESTED })
        val scene = requireNotNull(LiveScene.after(null, shown))
        assertEquals(4, scene.windows.size)
        assertTrue(scene.windows.all { it.phase == WindowPhase.TESTED && it.count == 4 && it.unit == "R" })
        assertEquals(run.receipts.map { it.netR }, scene.windows.map { it.netR })
        assertEquals(run.plan.schedule.folds.map { it.test.from }, scene.windows.map { it.testFromMs })
        assertEquals(run.receipts.sumOf { it.trades }, scene.closed)
        assertEquals(run.receipts.sumOf { it.netR }, scene.totalR, 1e-8)
        val test = requireNotNull(scene.test)
        assertTrue(test.done && test.inRisk && test.drawdownR != null)
        assertEquals(test.bars, test.bar)
        assertEquals(run.receipts.last().netR, test.curve.last(), 1e-8)
        val record = records.first { it.ledgers.getValue("RECLAIM").trades.isNotEmpty() }
        val playback = LevelPlayback(reopened.missions.levelRecord(done.id, record.choice.index), LevelRule.RECLAIM, "XAUUSD")
        val frames = (0 until playback.count).map(playback::get)
        val ledger = record.ledgers.getValue("RECLAIM").trades
        assertEquals(ledger.map { it.entryMs }, frames.filter { it.kind == LevelPlayback.Kind.ENTRY }.map { it.marketMs })
        assertEquals(ledger.map { it.exitMs }, frames.filter { it.kind == LevelPlayback.Kind.EXIT }.map { it.marketMs })
        assertEquals(ledger.sumOf { it.r }, playback.equity(playback.count - 1).last(), 1e-8)
        assertTrue(frames.all { f -> f.drawings.all { it.seenUntilMs <= f.marketMs } && f.lastClosedOpen + TestPhone.step <= f.marketMs })
        assertTrue(frames.filter { it.kind != LevelPlayback.Kind.EXIT }.none { it.realizedR != null })
        assertThrows(IllegalArgumentException::class.java) { reopened.missions.levelRecord(done.id, records.size) }
        val bytes = ByteArrayOutputStream()
        val exported = reopened.export(done.id, bytes) as ExportResult.Done
        val files = ZipInputStream(bytes.toByteArray().inputStream()).use { z ->
            generateSequence { z.nextEntry }.associate { it.name to z.readBytes().decodeToString() }
        }
        assertEquals(done.report, files["report.md"])
        assertEquals(run.receipts.size, files.keys.count { it.endsWith("/record.json") })
        for (row in records) {
            val prefix = "levels/window-${row.choice.index + 1}"
            val path = "$prefix/record.json"
            assertEquals(row, Json.decodeFromString(LevelRecord.serializer(), files.getValue(path)))
            assertEquals(row.digest, exported.manifest.files.getValue(path))
            assertTrue(row.ledgers.keys.containsAll(LevelWalkForward.controls))
            val csv = files.getValue("$prefix/trades.csv").trimEnd().lines().drop(1).map { it.split(',') }
            assertEquals(row.ledgers.values.sumOf { it.trades.size }, csv.size)
            val chosen = csv.filter { it[3] == "true" }
            assertEquals(row.chosen.trades.map { it.exitMs }, chosen.map { it[9].toLong() })
            assertEquals(row.receipt().netR, chosen.sumOf { it[21].toDouble() }, 1e-10)
            assertTrue(csv.all { it[0] == done.id && it[1] == "true" })
        }
        val equity = files.getValue("levels/equity.csv").trimEnd().lines().drop(1)
        assertEquals(run.validation!!.selected.metrics.equity, equity.map { it.split(',')[2].toDouble() })
        assertEquals(scene.totalR, equity.last().split(',')[2].toDouble(), 1e-8)
    }

    @Test fun onlyClosedDevelopmentBarsAppearInTheLabAndPlayback() {
        val phone = TestPhone(temp.newFolder())
        val initial = phone.mission(form(phone, n = 6_000))
        assertNull(MissionMarket.through(initial, null))
        val done = phone.run(initial.id)
        val d = done.data!!
        val at = d.fromMs + 500 * TestPhone.step
        val live = done.copy(state = MissionState.RUNNING)
        val test = com.fot.core.autonomous.live.LiveTest("probe", "M5", d.fromMs, d.lastMs, 500, 1.0, atMs = at + 100)
        val through = MissionMarket.through(live, LiveScene(live.id, test = test))!!
        assertEquals(at - TestPhone.step, through)
        val chart = MissionMarket.read(phone.catalog, null, live, through, { Long.MAX_VALUE })
        assertEquals(d.datasetId, chart.datasetId)
        assertTrue(chart.at(d.timeframe).isSynthetic)
        assertEquals(500, chart.series.candles.size)
        assertEquals(through, chart.series.candles.last().openTimeEpochMs)
        assertEquals(d.developmentToMs, MissionMarket.through(done, null))
        assertThrows(IllegalStateException::class.java) {
            MissionMarket.read(phone.catalog, null, done, d.holdoutFromMs, { Long.MAX_VALUE })
        }
        assertThrows(IllegalStateException::class.java) { MissionMarket.read(phone.catalog, null, done, through, { null }) }
        assertThrows(IllegalStateException::class.java) { MissionMarket.read(phone.catalog, null, done, through, { through }) }
    }

    @Test fun calendarAnnotationsRespectTheApprovedEditionAndDoNotChangeDecisions() {
        val plain = TestPhone(temp.newFolder())
        val reference = plain.run(plain.mission(form(plain)).id)
        val rows = plain.missions.levelRecords(reference.id)
        val at = rows.flatMap { it.predictions }.first().predictedAt
        val t = java.time.Instant.ofEpochMilli(at)
        val header = com.fot.core.p23.marketdata.news.EconomicCalendar.HEADER
        val phone = TestPhone(temp.newFolder())
        val file = "$header\n1,release,FOMC,1,UTC,$t,$t,$t,fixture,SCHEDULED"
        val first = phone.calendar.importCsv(file.byteInputStream()).edition
        val f = form(phone)
        val initial = phone.mission(f.copy(levels = f.levels!!.copy(calendarDigest = first.digest)))
        val updated = t.plusSeconds(5)
        phone.calendar.importCsv("$header\n1,release,FOMC,2,UTC,$t,$updated,$updated,fixture,CANCELLED".byteInputStream())
        val done = phone.open().run(initial.id)
        assertEquals(done.message, MissionState.COMPLETE, done.state)
        val v = done.levelRun!!.validation!!
        val records = phone.missions.levelRecords(initial.id)
        assertEquals(first.digest, done.levelRun!!.plan.request.calendarDigest)
        assertEquals(rows.map { it.ledgers }, records.map { it.ledgers })
        assertEquals(rows.map { it.scores }, records.map { it.scores })
        assertTrue(v.newsCounts.getValue("FOMC") > 0)
        assertTrue(v.newsCounts.getValue("UNKNOWN") > 0)
        assertEquals(1, records.flatMap { it.predictions }.first { it.predictedAt == at }.calendar!!.single().revision)
        assertTrue(records.flatMap { it.predictions }.filter { it.predictedAt < at }.all { it.calendar!!.isEmpty() })
    }

    @Test fun importedSpotBranchWritesOneScopedFindingWithNoFutureKnowledge() {
        // Isolated fixture simulating owner import metadata. It never leaves this temporary
        // directory. The dedicated synthetic-flag test above checks market memory stays empty.
        val phone = TestPhone(temp.newFolder())
        val id = phone.import(6000, 0.002, 123L, name = "TESTUSD", asset = com.fot.core.model.AssetClass.CRYPTO)
        val levels = LevelRequest(calendar = null, exploratory = true, prices = LevelPrices.MID, latencyMs = 0,
            costs = LevelRequest().costs.copy(spreadTicks = 20.0))
        val f = MissionForm(id, TestPhone.start, TestPhone.start + 6000 * TestPhone.step - 1, "Study TESTUSD M5",
            MissionBudget(maxCandidates = 3), levels = levels, requestId = "fixture-test")
        val done = phone.run(phone.mission(f).id)
        assertEquals(done.message, MissionState.COMPLETE, done.state)
        val run = done.levelRun!!
        assertNull(done.holdout)
        val claim = phone.memory.all().single()
        assertEquals("mission:${done.id}", claim.runId)
        assertEquals(run.plan.fingerprint, claim.datasetFingerprint)
        assertEquals(run.plan.version, claim.strategyVersion)
        assertEquals(listOf(id), claim.datasetIds)
        assertTrue(claim.evidenceContext!!.dataToMs!! <= done.data!!.holdoutFromMs)
        assertEquals(com.fot.core.p23.agent.knowledge.KnowledgeTier.T2_STATISTICAL_DISCOVERY, claim.tier)
        assertTrue(run.receipts.all { "outer:${it.sha256}" in claim.evidenceRefs })
        val back = phone.open()
        assertEquals(done, back.run(done.id))
        assertTrue(LevelKnowledge.remember(done, back.memory) { 0L }.contains(claim.id))
        assertEquals(1, back.memory.all().size)
        assertTrue(LevelKnowledge.earlier(done.copy(id = "new"), back.memory).isEmpty())
    }

    @Test fun highFeesForceAbstentionAndDamagedEvidenceStopsReading() {
        val phone = TestPhone(temp.newFolder())
        val done = phone.run(phone.mission(form(phone, cost = 200.0)).id)
        assertEquals(done.message, MissionState.COMPLETE, done.state)
        val v = done.levelRun!!.validation!!
        assertFalse(v.passed)
        assertTrue(LevelKnowledge.diagnose(done.levelRun!!).any { it.issue == "Abstention" })
        assertTrue(v.comparisons.first { it.strategy == "RECLAIM" }.metrics.totalR < 0)
        assertEquals(0, v.selected.metrics.trades)
        assertNull(v.selected.metrics.perTradeR)
        assertNull(v.selected.metrics.profitFactor)
        assertNull(done.holdout)
        assertEquals(MissionEnding.INCONCLUSIVE, done.ending)
        val file = File(phone.dir, "missions/levels/${done.id}/fold-0.json")
        file.writeText("{}")
        assertThrows(IllegalStateException::class.java) { phone.open().missions.levelRecords(done.id) }
        assertFalse(file.exists())
        assertTrue(phone.open().export(done.id, ByteArrayOutputStream()) is ExportResult.Stopped)
    }

    @Test fun pauseBetweenSelectionAndEvaluationResumesOnlyTheFrozenDecision() {
        val phone = TestPhone(temp.newFolder())
        val f = form(phone)
        val mission = phone.mission(f)
        val token = OptimizationCancellation()
        val stopped = phone.run(mission.id, token) { if (it.levelRun?.choices?.size == 2) token.cancel() }
        assertEquals(stopped.message, MissionState.PAUSED, stopped.state)
        val before = stopped.levelRun!!
        assertEquals(1, before.receipts.size)
        val resumed = phone.open().run(mission.id)
        assertEquals(resumed.message, MissionState.COMPLETE, resumed.state)
        assertEquals(before.choices, resumed.levelRun!!.choices.take(2))
        val second = TestPhone(temp.newFolder())
        second.import(12_000, 0.002, 1337L, synthetic = true)
        second.missions.save(mission)
        val uninterrupted = second.run(mission.id)
        assertEquals(uninterrupted.levelRun, resumed.levelRun)
        assertEquals(uninterrupted.reportHash, resumed.reportHash)
        assertEquals(uninterrupted.evidence, resumed.evidence)
    }

    @Test fun concurrentCreatesAndWorkersCannotDuplicateAnyFold() {
        val phone = TestPhone(temp.newFolder())
        val f = form(phone, n = 6_000)
        val workers = Executors.newFixedThreadPool(2)
        val release = CountDownLatch(1)
        try {
            val ids = List(2) { workers.submit<String> { phone.open().mission(f).id } }.map { it.get(10, TimeUnit.SECONDS) }
            assertEquals(1, ids.distinct().size)
            val id = ids.first()
            val entered = CountDownLatch(1)
            val first = workers.submit<ResearchMission> {
                phone.run(id) { if (it.levelRun?.choices?.size == 1) { entered.countDown(); check(release.await(10, TimeUnit.SECONDS)) } }
            }
            assertTrue(entered.await(20, TimeUnit.SECONDS))
            val second = phone.open().run(id) { fail("A competing callback saved an update") }
            assertEquals(MissionState.RUNNING, second.state)
            release.countDown()
            val done = first.get(20, TimeUnit.SECONDS)
            assertEquals(done.message, MissionState.COMPLETE, done.state)
            assertEquals(4, done.levelRun!!.receipts.size)
        } finally { release.countDown(); workers.shutdownNow() }
    }

    @Test fun missingTicksShortHistoryAndUnapprovedChangesAreBlocked() {
        val phone = TestPhone(temp.newFolder())
        val short = form(phone, n = 1500)
        val m = phone.mission(short)
        val blocked = phone.run(m.id)
        assertEquals(blocked.message, MissionEnding.BLOCKED, blocked.ending)
        assertTrue("2,000" in blocked.message)
        assertNull(blocked.holdout)
        val noTicks = short.copy(levels = LevelRequest(calendar = null, exploratory = true), requestId = "turn-2")
        val missing = phone.run(phone.mission(noTicks).id)
        assertEquals(missing.message, MissionEnding.BLOCKED, missing.ending)
        assertTrue("bid/ask" in missing.message)
        assertTrue(phone.runner.create(short.copy(levels = short.levels!!.copy(exploratory = false))) is MissionRunner.Created.Refused)
        val stopped = phone.runner.cancel(m.id)!!
        assertEquals(MissionEnding.CANCELLED, phone.open().run(stopped.id).ending)
    }
}
