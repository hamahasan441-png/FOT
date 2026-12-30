package com.fot.feature.autonomous

import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.MissionForm
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStore
import com.fot.core.p23.qx.mission.levels.LevelPrices
import com.fot.core.p23.qx.mission.levels.LevelRequest
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Three processes share only the installation's files. All prices are synthetic. */
class LevelRestartDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val dir = File(instrumentation.targetContext.filesDir, "level-restart")
    private val missions get() = MissionStore(File(dir, "p2.2/qx-missions"))
    private val calls = AtomicInteger()
    private val offline: MissionModel = { _, _ ->
        calls.incrementAndGet()
        error("Offline study requested a provider")
    }

    private fun <T> main(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    private fun controller() = main {
        AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 180_000
        while (!main(condition)) {
            check(SystemClock.elapsedRealtime() < deadline) { "Timed out, saved state ${missions.all()?.singleOrNull()?.state}" }
            SystemClock.sleep(25)
        }
    }

    private fun importBars(c: AutonomousController): String {
        val random = Random(1337)
        var price = 1000.0
        val csv = buildString {
            append("timestamp,open,high,low,close,volume\n")
            repeat(BARS) { index ->
                val open = price
                var high = price
                var low = price
                repeat(12) {
                    price += 0.5 * random.nextGaussian() - 0.002 * (price - 1000.0)
                    high = maxOf(high, price)
                    low = minOf(low, price)
                }
                append("${FIRST + index * STEP},$open,$high,$low,$price,100\n")
            }
        }
        val source = CsvImportRequest(
            instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "TEST", source = "synthetic fixture",
            licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.M5, volumeSemantics = DatasetVolumeSemantics.SYNTHETIC,
            isSynthetic = true, instrumentType = InstrumentType.SYNTHETIC,
        )
        val imported = CsvDatasetImporter(requireNotNull(c.datasetCatalog)).import(csv.byteInputStream(), source)
        check(imported is ImportResult.Success) { "Synthetic import failed" }
        return imported.manifest.datasetId
    }

    private fun prepare() {
        dir.deleteRecursively()
        val c = controller()
        val dataset = importBars(c)
        val chart = main { c.terminal.state.activePane() }
        main { c.chat.send(GOAL) }
        await { !c.chat.busy && c.chat.messages.lastOrNull()?.actions?.isNotEmpty() == true }
        val proposal = main { c.chat.messages.last() }
        assertTrue(main { c.chat.needsForm(proposal.actions.single()) })
        val question = main { c.chat.messages.single { it.id == proposal.answers } }
        assertTrue(missions.all()!!.isEmpty())
        val request = LevelRequest(calendar = null, prices = LevelPrices.BID, latencyMs = 0,
            costs = LevelRequest().costs.copy(spreadTicks = 20.0, commissionPerUnit = 0.02), exploratory = true)
        val form = MissionForm(dataset, FIRST, FIRST + BARS * STEP - 1, GOAL, MissionBudget(maxCandidates = 7),
            levels = request, requestId = proposal.researchId(), originalGoal = GOAL)
        val authorized = CountDownLatch(1)
        var problem: String? = null
        // The same reviewed form callback as the owner's Start Research action.
        main {
            c.authorize(offline, { it.create(form) }) { error ->
                problem = error
                if (error == null) c.chat.linked(question, proposal, requireNotNull(c.newestMission))
                authorized.countDown()
            }
        }
        assertTrue(authorized.await(60, TimeUnit.SECONDS))
        assertNull(problem)
        await { !c.missionActive || c.mission?.levelRun?.choices?.isNotEmpty() == true }
        main { c.pauseMission() }
        await { !c.missionActive && !c.missionRunning }
        val paused = missions.all()!!.single()
        assertEquals(paused.message, MissionState.PAUSED, paused.state)
        assertTrue(paused.levelRun!!.choices.all { it.intact } && paused.levelRun!!.choices.isNotEmpty())
        assertEquals(paused.id, main { c.chat.messages.last().missionId })
        assertEquals(chart, main { c.terminal.state.activePane() })
        assertNull(paused.holdout)
    }

    private fun resume() {
        val before = missions.all()!!.single()
        assertEquals(MissionState.PAUSED, before.state)
        val frozen = requireNotNull(before.levelRun)
        val c = controller()
        val chart = main { c.terminal.state.activePane() }
        assertTrue(main { c.continueMission(before.id, offline) })
        await { !c.missionActive && !c.missionRunning }
        val done = missions.all()!!.single()
        assertEquals(done.message, MissionState.COMPLETE, done.state)
        assertEquals(before.id, done.id)
        assertEquals(before.mandate, done.mandate)
        val run = requireNotNull(done.levelRun)
        assertEquals(frozen.plan, run.plan)
        assertEquals(frozen.choices, run.choices.take(frozen.choices.size))
        assertEquals(frozen.receipts, run.receipts.take(frozen.receipts.size))
        assertEquals(run.plan.schedule.folds.size, run.receipts.size)
        assertEquals(4, run.receipts.size)
        assertEquals(run.receipts, missions.levelRecords(done.id).map { it.receipt() })
        assertEquals(chart, main { c.terminal.state.activePane() })
        assertTrue(run.plan.synthetic)
        assertEquals(0, done.aiRequests)
        assertNull(done.holdout)
        assertNull(done.confirmedRule)
    }

    private fun evidence() {
        val saved = missions.all()!!.single()
        val c = controller()
        main { c.loadMissions() }
        await { c.missions.size == 1 }
        assertEquals(saved.id, main { c.chat.messages.last().missionId })
        main { c.chat.send("بەڵگەی توێژینەوە") }
        await { c.chat.messages.lastOrNull()?.let { it.missionId == saved.id && it.evidence.isNotEmpty() } == true }
        assertTrue("دەستکرد" in main { c.chat.messages.last().text })
        assertEquals(saved.reportHash, main { c.missions.single().reportHash })
        assertEquals(saved, missions.all()!!.single())
    }

    @Test fun offlineLevelStudySurvivesProcessRestarts() {
        val phase = InstrumentationRegistry.getArguments().getString("phase")
        assumeTrue("Requires the multi-process QX workflow", phase != null)
        assertEquals(1, Settings.Global.getInt(instrumentation.targetContext.contentResolver, Settings.Global.AIRPLANE_MODE_ON))
        val started = SystemClock.elapsedRealtime()
        val allocated = Debug.getRuntimeStat("art.gc.bytes-allocated").toLong()
        when (phase) {
            "prepare" -> prepare()
            "resume" -> resume()
            "evidence" -> evidence()
            else -> error("Unknown level study phase")
        }
        assertEquals(0, calls.get())
        instrumentation.sendStatus(0, Bundle().apply {
            putString("fot_level", "synthetic $phase OK")
            putLong("fot_level_elapsed_ms", SystemClock.elapsedRealtime() - started)
            putLong("fot_level_allocated_bytes", Debug.getRuntimeStat("art.gc.bytes-allocated").toLong() - allocated)
            putLong("fot_level_end_pss_kib", Debug.getPss())
        })
    }

    private companion object {
        const val BARS = 12_000
        const val STEP = 300_000L
        const val FIRST = 1_600_000_000_000L - 1_600_000_000_000L % STEP
        const val GOAL = "لەسەر گۆڵد XAUUSD بە M5 بپشکنە ئایا پێش گەیشتنی نرخ بە زۆنی پشتگیری یان بەرگری دەتوانین گەڕانەوە یان شکاندن پێشبینی بکەین. دواتر بپشکنە چاوەڕوانی پشتڕاستکردنەوە دوای خەرجییەکان سوودی هەیە یان نا."
    }
}
