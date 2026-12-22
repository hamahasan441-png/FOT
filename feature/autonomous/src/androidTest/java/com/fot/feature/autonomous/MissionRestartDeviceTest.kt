package com.fot.feature.autonomous

import android.os.Bundle
import android.os.Debug
import androidx.test.platform.app.InstrumentationRegistry
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStep
import com.fot.core.p23.qx.mission.MissionStore
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

/**
 * One year of five-minute bars on real Android, in two processes. The first one ends while it tests a
 * rule; the second one goes on. Prices are made for this test. The measured numbers go to the output.
 */
class MissionRestartDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val dir = File(instrumentation.targetContext.filesDir, "mission-restart")
    private val missions = MissionStore(File(dir, "p2.2/qx-missions"))
    private val noModel: MissionModel = { _, _ -> QxDiscoveryResult.Blocked("no model") }

    private fun <T> main(work: () -> T): T {
        var out: Result<T>? = null
        instrumentation.runOnMainSync { out = runCatching(work) }
        return out!!.getOrThrow()
    }

    private fun controller() = main { AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true) }
    private fun say(name: String, value: Any) = instrumentation.sendStatus(0, Bundle().apply { putString("fot_$name", "$value") })

    private fun waitFor(minutes: Int, done: () -> Boolean) {
        val end = System.currentTimeMillis() + minutes * 60_000L
        while (!done()) { check(System.currentTimeMillis() < end) { "Too slow: ${missions.all()?.firstOrNull()?.let { "${it.state} ${it.nextStep}" }}" }; Thread.sleep(100) }
    }

    private fun prices(): String {
        val random = Random(1)
        var price = 1_000.0
        return buildString {
            append("timestamp,open,high,low,close,volume\n")
            for (i in 0 until BARS) {
                val open = price
                var high = price
                var low = price
                repeat(12) { price += 0.5 * random.nextGaussian() - 0.01 * (price - 1_000.0); high = maxOf(high, price); low = minOf(low, price) }
                append("${1_600_000_200_000L + i * 300_000L},$open,$high,$low,$price,100\n")
            }
        }
    }

    private fun prepare() {
        dir.deleteRecursively()
        val c = controller()
        val text = prices().toByteArray()
        var t = System.nanoTime()
        val got = c.importDataset({ text.inputStream() }, text.size.toLong(), CsvImportRequest(instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "T", source = "device test",
            licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.M5, volumeSemantics = DatasetVolumeSemantics.TICK_COUNT, isSynthetic = false, instrumentType = InstrumentType.CFD))
        assertTrue("$got", got is ImportResult.Success)
        say("import_ms", (System.nanoTime() - t) / 1_000_000)
        t = System.nanoTime()
        assertEquals(null, main { c.createMission("Gold M5: study support and resistance levels", MissionBudget(maxCandidates = 1), "", "", noModel) })
        // The plan is frozen, so the test of the rule runs now.
        waitFor(10) { missions.all()?.singleOrNull()?.candidates?.any { it.planId != null } == true }
        say("until_first_test_ms", (System.nanoTime() - t) / 1_000_000)
        Thread.sleep(500)
        assertEquals(MissionState.RUNNING, missions.all()!!.single().state)
    }

    private fun verify() {
        val before = missions.all()!!.single()
        assertEquals("the first process ended during the test", MissionState.RUNNING, before.state)
        assertEquals(MissionStep.TEST, before.nextStep)
        val c = controller()
        assertNotNull(readPhone(instrumentation.targetContext).batteryPercent)
        val t = System.nanoTime()
        val allocated = Debug.getRuntimeStat("art.gc.bytes-allocated").toLong()
        assertTrue(c.resumeMission(noModel))
        waitFor(15) { !c.missionActive }
        val m = missions.all()!!.single()
        assertEquals("${m.message}\n${m.report}", MissionState.COMPLETE, m.state)
        assertEquals("no step was done twice", MissionStep.entries, m.log.map { it.step })
        // The mission can know more rules than its budget tests. Only the one in test has a frozen plan.
        val plan = before.candidates.mapNotNull { it.planId }.single()
        val tested = m.candidates.filter { it.planId != null }.single()
        assertEquals("the same frozen plan", plan, tested.planId)
        assertTrue(m.report, tested.verdict.isNotEmpty())
        say("rest_of_mission_ms", (System.nanoTime() - t) / 1_000_000)
        say("allocated_mb", (Debug.getRuntimeStat("art.gc.bytes-allocated").toLong() - allocated) / 1_000_000)
        say("garbage_collections", "${Debug.getRuntimeStat("art.gc.gc-count")} blocking ${Debug.getRuntimeStat("art.gc.blocking-gc-count")}")
        say("largest_heap_mb", Runtime.getRuntime().maxMemory() / 1_000_000)
        say("result", "${tested.verdict} ${tested.trades} trades, holdout ${m.holdout?.outcome}")
        dir.deleteRecursively()
    }

    @Test fun aMissionGoesOnAfterItsProcessEnded() {
        when (InstrumentationRegistry.getArguments().getString("phase")) {
            "prepare" -> prepare()
            "verify" -> verify()
            else -> return // One process alone shows nothing.
        }
    }

    private companion object { const val BARS = 75_000 }
}
