package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.backup.AppBackup
import com.fot.core.p23.backup.BackupResult
import com.fot.core.p23.backup.RestoreOutcome
import com.fot.core.p23.marketdata.catalog.ChartDatasets
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Generated prices and metadata only. Alias and archive identity exercise the real-file branch. */
class MissionExposureTest {
    @get:Rule val temp = TemporaryFolder()
    private val first = TestPhone.start
    private val step = TestPhone.step
    private val split = first + 700 * step
    private val end = first + 1000 * step
    private val data = MissionData("fixture", "fixture-fingerprint", "XAUUSD", AssetClass.METAL,
        Timeframe.M5, ExecutionCosts(), first, end - step, split - step, 700, split, 300)
    private fun mission(d: MissionData = data) =
        ResearchMission(UUID.randomUUID().toString(), first, ResearchGoal.parse("Study XAUUSD on M5"), MissionBudget(),
            data = d, datasetId = d.datasetId, state = MissionState.RUNNING)

    private fun open(m: ResearchMission) = m.copy(holdout = HoldoutUse(1, m.data!!.instrument, split, end - step))

    @Test fun reservationAndResultCannotBeErasedOrChangedByAStaleWriter() {
        val dir = temp.newFolder()
        val a = MissionStore(dir)
        val b = MissionStore(dir)
        val before = mission()
        a.save(before)
        val opened = open(before)
        b.save(opened)
        assertThrows(IllegalStateException::class.java) { a.save(before) }
        assertThrows(IllegalStateException::class.java) { a.save(opened.copy(holdout = opened.holdout!!.copy(candidate = 2))) }
        val completed = opened.copy(holdout = opened.holdout!!.copy(outcome = HoldoutOutcome.UNCERTAIN, reason = "interrupted"))
        b.save(completed)
        assertThrows(IllegalStateException::class.java) { a.save(opened) }
        assertThrows(IllegalStateException::class.java) { a.save(completed.copy(holdout = completed.holdout!!.copy(outcome = HoldoutOutcome.CONFIRMED))) }
        assertEquals(completed, a.load(before.id))
        assertEquals(1, a.exposure.records()!!.count { it.kind == PriceAccess.FINAL })
        assertEquals(1, a.all()!!.size)
    }

    @Test fun twoControllersRacingToReserveEquivalentPricesHaveAtMostOneAdmission() {
        val root = temp.newFolder()
        val firstRequest = mission()
        val secondRequest = mission(data.copy(instrument = "XAU/USD", datasetId = "renamed", fingerprint = "extended"))
        val requests = listOf(firstRequest, secondRequest)
        requests.forEach { MissionStore(root).save(it) }
        val workers = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        try {
            val tasks = requests.map { m -> workers.submit<Boolean> {
                check(start.await(5, TimeUnit.SECONDS))
                runCatching { MissionStore(root).save(open(m)) }.isSuccess
            } }
            start.countDown()
            assertEquals(1, tasks.count { it.get(10, TimeUnit.SECONDS) })
            val all = MissionStore(root).all()!!
            assertEquals(1, all.count { it.holdout != null })
            val another = mission(data.copy(instrument = "UNRELATED", datasetId = "new", fingerprint = "new"))
            MissionStore(root).save(open(another))
        } finally { start.countDown(); workers.shutdownNow() }
    }

    @Test fun importedChartLimitsBlindClaimsAcrossAliasesTimeframesAndContent() {
        val p = TestPhone(temp.newFolder())
        val id = p.import(1000, 0.001, 12L)
        val d = p.catalog.get(id)!!
        val chart = (ChartDatasets.load(p.catalog, id, first + 850 * step) { Long.MAX_VALUE } as ProviderResult.Success).value
        assertTrue(p.missions.viewed(chart, d))
        assertTrue(p.open().missions.viewed(chart, d))
        assertEquals(1, p.missions.exposure.records()!!.size)
        val exposure = SeenData(p.catalog, p.memory, p.plans, p.missions)
        val another = p.import(800, 0.01, 34L, name = "GOLD", timeframe = Timeframe.H1)
        assertEquals(first + 851 * step, exposure.until("GOLD", another))
        assertEquals(first + 851 * step, exposure.until("Renamed", id))
        assertEquals(0L, exposure.until("EURUSD"))
        val synthetic = p.import(1500, 0.002, 43L, synthetic = true)
        val fixture = (ChartDatasets.load(p.catalog, synthetic) { Long.MAX_VALUE } as ProviderResult.Success).value
        assertTrue(p.missions.viewed(fixture, p.catalog.get(synthetic)!!))
        assertEquals(1, p.missions.exposure.records()!!.size)
        assertThrows(IllegalStateException::class.java) { p.missions.save(open(mission())) }
    }

    @Test fun anExtendedFileReleasesOnlyDatesAfterTheLastReservedClose() {
        val p = TestPhone(temp.newFolder())
        val original = p.import(1000, 0.001, 12L)
        val extended = p.import(2000, 0.001, 12L)
        val earlier = data.copy(datasetId = original, fingerprint = p.catalog.get(original)!!.fingerprint)
        p.missions.save(mission(earlier))
        val plans = p.open().plans
        assertEquals(split, plans.developmentLimit(extended))
        assertEquals(split, plans.developmentLimitFrom(extended, end - 1))
        assertEquals(end, p.catalog.coverageEnd(original))
        assertEquals(Long.MAX_VALUE, plans.developmentLimitFrom(extended, end))
        val bars = com.fot.core.p23.qx.evolution.NewBars(p.catalog, plans::developmentLimit)
        val fresh = bars.after("XAUUSD", Timeframe.M5, end, 200, 30, emptySet(), boundedLimit = plans::developmentLimitFrom)!!
        assertEquals(0, fresh.first)
        assertEquals(end, fresh.series.candles.first().openTimeEpochMs)
        assertEquals(1000, fresh.series.candles.size)
        assertNull(bars.after("XAUUSD", Timeframe.M5, split, 200, 30, emptySet(), boundedLimit = plans::developmentLimitFrom))
        assertEquals(split, plans.developmentLimit(extended))
    }

    @Test fun missingOrCorruptHistoryBlocksFreshResearchEvenWithOlderCopies() {
        for (remove in listOf(true, false)) {
            val phone = TestPhone(temp.newFolder())
            val m = open(mission())
            phone.missions.save(m)
            phone.missions.save(m.copy(holdout = m.holdout!!.copy(outcome = HoldoutOutcome.NOT_CONFIRMED)))
            val file = File(phone.dir, "missions/price-access.json")
            assertTrue(File(file.path + ".bak1").isFile)
            if (remove) assertTrue(file.delete()) else file.writeText("{}")
            assertNull(phone.open().missions.all())
            assertNull(phone.open().missions.developmentLimit(data.datasetId))
            assertTrue(phone.open().runner.create("Study XAUUSD on M5", MissionBudget()) is MissionRunner.Created.Refused)
        }
    }

    @Test fun aDamagedIncomingHistoryCannotDestroyTheLastRollbackCopy() {
        val home = temp.newFolder()
        val folder = File(home, "fot/p2.2/qx-missions")
        val backup = AppBackup(home, 6, "fixture", freeBytes = { Long.MAX_VALUE })
        val m = mission()
        MissionStore(folder).save(m)
        val bytes = ByteArrayOutputStream().also { assertTrue(backup.write(it, false) is BackupResult.Done) }.toByteArray()
        val after = open(m)
        MissionStore(folder).save(after)
        fun prepare() {
            assertTrue(backup.prepare(bytes.inputStream()) is BackupResult.Done)
            assertTrue(backup.agree())
        }
        prepare()
        assertEquals(RestoreOutcome.RESTORED, backup.finish())
        val earlier = backup.earlierBytes()
        assertNotNull(earlier)
        prepare()
        File(home, "fot-restore/new/fot/p2.2/qx-missions/price-access.json").writeText("broken")
        assertEquals(RestoreOutcome.FAILED, backup.finish())
        assertEquals(earlier, backup.earlierBytes())
        assertEquals(m, MissionStore(folder).load(m.id))
        assertTrue(backup.goBack())
        assertEquals(RestoreOutcome.RESTORED, backup.finish())
        assertEquals(after, MissionStore(folder).load(m.id))
    }

    @Test fun restoringAnEarlierBackupDoesNotReopenTheReserveAndRollbackKeepsTheOriginal() {
        val home = temp.newFolder()
        val folder = File(home, "fot/p2.2/qx-missions")
        val backup = AppBackup(home, 6, "fixture", freeBytes = { Long.MAX_VALUE })
        val m = mission()
        MissionStore(folder).save(m)
        val bytes = ByteArrayOutputStream().also { assertTrue(backup.write(it, false) is BackupResult.Done) }.toByteArray()
        val after = open(m)
        MissionStore(folder).save(after)
        assertTrue(backup.prepare(bytes.inputStream()) is BackupResult.Done)
        assertTrue(backup.agree())
        assertEquals(RestoreOutcome.RESTORED, backup.finish())
        assertEquals(m, MissionStore(folder).load(m.id))
        assertThrows(IllegalStateException::class.java) { MissionStore(folder).save(open(m)) }
        assertThrows(IllegalStateException::class.java) { MissionStore(folder).save(open(mission())) }
        assertTrue(backup.goBack())
        assertEquals(RestoreOutcome.RESTORED, backup.finish())
        assertEquals(after, MissionStore(folder).load(m.id))
        assertEquals(1, MissionStore(folder).exposure.records()!!.count { it.kind == PriceAccess.FINAL })
    }
}
