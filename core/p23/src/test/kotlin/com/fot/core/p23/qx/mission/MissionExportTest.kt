package com.fot.core.p23.qx.mission

import com.fot.core.p23.qx.QxPlanResult
import com.fot.core.p23.qx.QxReplayResult
import com.fot.core.p23.v4.protocol.ResearchProtocol
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

class MissionExportTest {
    @get:Rule val temp = TemporaryFolder()

    private fun TestPhone.export(replay: (String, () -> Boolean) -> QxReplayResult = { id, stop ->
        when (val r = plans.restore(id)) { is QxPlanResult.Ready -> bridge.replay(r.prepared, ResearchProtocol.experiment(experiments, id), true, stop); else -> QxReplayResult.Unavailable("The plan is not available.") }
    }) = MissionExport(missions, runner::searched, catalog::get, { ResearchProtocol.experiment(experiments, it) }, { 7L }, replay)

    private fun files(bytes: ByteArray): Map<String, ByteArray> = ZipInputStream(bytes.inputStream()).use { z -> generateSequence { z.nextEntry }.associate { it.name to z.readBytes() } }
    private fun rows(file: ByteArray?) = String(file!!).trimEnd('\n').lines().map(::cells)
    private fun cells(line: String): List<String> {
        val out = ArrayList<String>()
        val now = StringBuilder()
        var quoted = false
        for ((i, c) in line.withIndex()) when {
            c == '"' -> { if (quoted || i == 0 || line[i - 1] != '"') quoted = !quoted else { now.append('"'); quoted = true } }
            c == ',' && !quoted -> { out += now.toString(); now.setLength(0) }
            else -> now.append(c)
        }
        return out + now.toString()
    }

    @Test fun theFileHoldsEveryTradeAndTheSameTestGivesTheSameFileAgain() {
        val phone = TestPhone(temp.newFolder())
        phone.import(6_000, pull = 0.003, seed = 5)
        val m = phone.run(phone.create("Gold M5: find a strategy", MissionBudget(maxCandidates = 2, searchTrials = 40)).id)
        assertEquals("${m.message} ${m.log.lastOrNull()}", MissionState.COMPLETE, m.state)
        val tested = m.candidates.filter { it.state == CandidateState.TESTED }
        assertTrue(tested.isNotEmpty())

        val out = ByteArrayOutputStream()
        val said = ArrayList<String>()
        val done = phone.export().write(m.id, out, said::add) { false } as ExportResult.Done
        val files = files(out.toByteArray())
        assertEquals(done.manifest, Json.decodeFromString(ExportManifest.serializer(), String(files.getValue(MissionExport.MANIFEST))))
        assertEquals("every file is in the list", files.keys - MissionExport.MANIFEST, done.manifest.files.keys)
        for ((name, hash) in done.manifest.files) assertEquals(name, hash, MessageDigest.getInstance("SHA-256").digest(files.getValue(name)).joinToString("") { "%02x".format(it) })
        assertEquals(m, Json.decodeFromString(ResearchMission.serializer(), String(files.getValue("mission.json"))))
        assertEquals(m.report, String(files.getValue("report.md")))
        assertEquals("every try, also the bad ones", phone.runner.searched(m.id).sumOf { it.trials.size }, rows(files["tries.csv"]).size - 1)
        assertEquals(tested.map { it.number to Rerun.SAME }, done.manifest.reruns.map { it.rule to it.result })
        for (c in tested) {
            val trades = rows(files["rule-${c.number}/trades.csv"])
            val head = trades.first()
            assertTrue("each row has every column", trades.all { it.size == head.size })
            fun of(row: List<String>, name: String) = row[head.indexOf(name)]
            val counted = trades.drop(1).filter { of(it, "counted") == "true" }
            assertEquals("rule ${c.number}", c.trades, counted.size)
            if (counted.isNotEmpty()) assertEquals(c.expectancyR!!, counted.map { of(it, "r").toDouble() }.average(), 1e-9)
            for (t in trades.drop(1)) assertEquals("each cost is counted once", of(t, "net").toDouble(), of(t, "gross").toDouble() - listOf("commission", "spread", "slippage", "swap").sumOf { of(t, it).toDouble() }, 1e-6)
            for (t in trades.drop(1)) {
                val times = listOf("signal_bar_utc", "confirmed_utc", "order_utc", "entry_utc", "exit_utc").map { java.time.Instant.parse(of(t, it)) }
                assertEquals("each step has its own time, in order: $times", times.sorted(), times)
                assertEquals("a signal is known when its bar closed", 5 * 60L, times[1].epochSecond - times[0].epochSecond)
            }
            assertEquals("${counted.size} in", rows(files["rule-${c.number}/numbers.csv"])[1][1].substringBefore(" of").substringBeforeLast(" "))
            // The capital of a window ends where its result says.
            val capital = rows(files["rule-${c.number}/equity.csv"]).drop(1).groupBy { it[0] }
            for (w in rows(files["rule-${c.number}/windows.csv"]).drop(1)) {
                val curve = capital.getValue(w[0]).map { it[2].toDouble() }
                assertEquals("window ${w[0]}", w[7].toDouble(), (curve.last() / START - 1) * 100, 1e-6)
                assertEquals("one row for each bar", w[2] to w[3], capital.getValue(w[0]).let { it.first()[1] to it.last()[1] })
            }
        }
        assertTrue("the prices of the market stay on the phone: ${files.keys}", files.keys.none { "bars" in it || "candles" in it || "records" in it })
        val again = ByteArrayOutputStream().also { phone.open().export().write(m.id, it, { }) { false } }
        assertTrue("the same research gives the same file, byte for byte", out.toByteArray().contentEquals(again.toByteArray()))
        assertTrue(said.toString(), said.any { it.startsWith("Computing the trades of rule") })
    }

    @Test fun aFileThatWasStoppedOrHasNoTradesSaysSo() {
        val phone = TestPhone(temp.newFolder())
        phone.import(6_000, pull = 0.003, seed = 5)
        val m = phone.run(phone.create("Gold M5: find a trend rule", MissionBudget(maxCandidates = 1)).id)
        val plan = m.candidates.first { it.state == CandidateState.TESTED }
        val stopped = phone.export().write(m.id, ByteArrayOutputStream(), { }) { true }
        assertTrue("$stopped", stopped is ExportResult.Stopped)
        val out = ByteArrayOutputStream()
        val done = phone.export { _, _ -> QxReplayResult.Unavailable("The data of this plan has changed.") }.write(m.id, out, { }) { false } as ExportResult.Done
        assertEquals(RuleRerun(plan.number, plan.planId!!, Rerun.NOT_POSSIBLE, 0, "The data of this plan has changed."), done.manifest.reruns.first())
        assertFalse("no empty list of trades that looks like a result", files(out.toByteArray()).keys.any { it.endsWith("trades.csv") })
        assertTrue(phone.export().write("no-mission", ByteArrayOutputStream(), { }) { false } is ExportResult.Stopped)
    }

    @Test fun aTextCannotBecomeAFormulaOrBreakARow() {
        assertEquals("'=1+1", MissionExport.cell("=1+1"))
        assertEquals("'@cmd", MissionExport.cell("@cmd"))
        assertEquals("\"a, \"\"b\"\" c\"", MissionExport.cell("a, \"b\"\nc"))
        assertEquals("-1.5", MissionExport.cell(-1.5))
        assertEquals("", MissionExport.cell(null))
    }

    private companion object { const val START = 100_000.0 }
}
