package com.fot.feature.autonomous

import com.fot.core.p23.qx.mission.MissionBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class MissionFormTest {
    @get:Rule val temp = TemporaryFolder()
    private val day = 86_400_000L
    /** 2024-01-01 in UTC. */
    private val start = 1_704_067_200_000L

    private fun source(id: String, market: String, timeframe: String, minutes: Int, days: Int, name: String = "file") = MissionSource(id, market, timeframe, minutes, name, days * 1_440L / minutes, start, start + days * day - minutes * 60_000L)
    private val gold5 = source("g5", "XAUUSD", "5m", 5, 400)
    private val gold60 = source("g60", "XAUUSD", "1h", 60, 400)
    private val other5 = source("g5b", "XAUUSD", "5m", 5, 30, "other file")
    private val coin = source("b", "BTCUSDT", "1h", 60, 100)
    private fun draft() = MissionDraft(listOf(gold5, gold60, other5, coin))

    @Test fun soraniLabelsKeepDateAndMemoryUnitsInSeparateLeftToRightRuns() {
        val dates = "2026-01-01 to 2026-12-31 UTC"
        val label = "پارێزراو ${levelLtr(dates)} · بیرگە ${levelLtr("20 MiB")}"
        assertEquals("پارێزراو " + '\u2066' + dates + '\u2069' + " · بیرگە " + '\u2066' + "20 MiB" + '\u2069', label)
        assertEquals("ئاستی " + '\u2066' + "XAUUSD M5" + '\u2069', "ئاستی ${levelLtr("XAUUSD M5")}")
    }

    @Test fun theChosenDaysAreReadFromTheFirstMomentToTheLastOne() {
        val d = draft()
        d.choose(gold5)
        d.firstDay = "2024-02-01"
        d.lastDay = "2024-02-29"
        val form = d.form(MissionBudget(), "")!!
        assertEquals("g5", form.datasetId)
        assertEquals(start + 31 * day, form.fromMs)
        assertEquals("the last day counts until its end", start + 60 * day - 1, form.toMs)
        assertEquals(29L, d.days)
        assertTrue("an idea is optional", d.ready && form.idea.isEmpty())
    }

    @Test fun customMinutesUseUtcAndIncludeTheEndMinute() {
        val d = draft()
        d.choose(gold5)
        d.lastDay = d.firstDay
        d.firstTime = "09:30"
        d.lastTime = "12:05"
        val form = d.form(MissionBudget(), "")!!
        assertEquals(start + 570 * 60_000L, form.fromMs)
        assertEquals(start + 726 * 60_000L - 1, form.toMs)
        d.lastTime = "09:29"
        assertFalse(d.ready)
        d.lastTime = "24:00"
        assertFalse(d.ready)
        assertNull(MissionDraft.utcMinute("2024-02-30", "08:00"))
        assertNull(MissionDraft.utcMinute("2024-02-29", "08:7"))
        d.period(90)
        assertTrue(d.ready && d.shows(90))
        assertEquals("00:00", d.firstTime)
        assertEquals("23:59", d.lastTime)
    }

    @Test fun aDayThatCannotBeReadIsSaidAndStartsNothing() {
        val d = draft()
        assertFalse("without data the text says what to look for", d.ready)
        d.idea = "Gold M5: find a trend rule"
        assertTrue(d.ready)
        assertNull("without data there is no form", d.form(MissionBudget(), ""))
        d.choose(gold5)
        for (bad in listOf("", "2024-13-01", "2023-02-29", "01.02.2024", "yesterday")) {
            d.firstDay = bad
            assertFalse(bad, d.ready)
            assertNotNull(bad, d.firstProblem)
            assertNull(bad, d.form(MissionBudget(), ""))
        }
        d.firstDay = "2024-06-01"
        d.lastDay = "2024-05-01"
        assertEquals("This is before the first day.", d.lastProblem)
        assertFalse(d.ready)
    }

    @Test fun noLaunchOutsideTheDatasetAndOneDayCountsAtTheBoundary() {
        val d = draft()
        d.choose(gold5)
        d.firstDay = "2023-12-01"
        d.lastDay = "2023-12-31"
        assertFalse(d.ready)
        assertNull(d.form(MissionBudget(), ""))
        d.lastDay = "2024-01-01"
        assertTrue(d.ready)
        assertEquals(1L, d.days)
        d.lastDay = "+999999999-01-01"
        assertFalse(d.ready)
        assertNull(d.form(MissionBudget(), ""))
    }

    @Test fun theChoicesFitEachOther() {
        val d = draft()
        assertEquals(listOf("BTCUSDT", "XAUUSD"), d.markets)
        d.chooseMarket("BTCUSDT")
        assertEquals(coin, d.source)
        d.chooseMarket("XAUUSD")
        assertEquals("the timeframe stays when the next market has it", gold60, d.source)
        assertEquals(listOf("5m", "1h"), d.timeframes.map { it.timeframe })
        d.choose(d.timeframes.first())
        assertEquals("two files of the same bars are a choice", listOf("file", "other file"), d.same.map { it.name })
        d.period(90)
        assertTrue(d.shows(90) && !d.shows(null))
        assertEquals(90L, d.days)
        d.choose(other5)
        d.period(365)
        assertEquals("a period never begins before the data", listOf("2024-01-01", "2024-01-30"), listOf(d.firstDay, d.lastDay))
    }

    @Test fun aNewDatasetKeepsWhatTheOwnerWrote() {
        val d = draft()
        d.choose(coin)
        d.firstDay = "2024-02-02"
        d.idea = "mine"
        d.offer(listOf(gold5, coin))
        assertEquals(listOf("2024-02-02", "mine", coin), listOf(d.firstDay, d.idea, d.source))
        d.offer(listOf(gold5))
        assertNull("the dataset is gone", d.source)
        assertEquals("mine", d.idea)
    }

    @Test fun theStorageIsCountedAgainOnlyAfterARestAndWithoutWhatHasItsOwnLimit() {
        val dir = temp.newFolder()
        File(dir, "a/b").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(100)) }
        File(dir, "sdk/jar").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(5_000)) }
        var now = 0L
        val s = StoredBytes(dir, setOf("sdk"), restMs = 10) { now }
        assertEquals(100L, s.bytes())
        File(dir, "c").writeBytes(ByteArray(7))
        now = 9
        assertEquals(100L, s.bytes())
        now = 10
        assertEquals(107L, s.bytes())
        assertEquals(0L, StoredBytes(File(dir, "none")).bytes())
    }

    /** The search asks for the bytes while the chat saves itself in the same folder. That stopped the mission. */
    @Test fun theStorageIsCountedWhileOtherFilesAreSaved() {
        val dir = temp.newFolder()
        File(dir, "mission.json").writeBytes(ByteArray(100))
        val over = AtomicBoolean()
        val savers = List(4) { n ->
            thread { while (!over.get()) File(dir, "$n.tmp").apply { writeBytes(ByteArray(1)) }.renameTo(File(dir, "$n.json")) }
        }
        try {
            val s = StoredBytes(dir, restMs = 0)
            repeat(20_000) { val n = s.bytes(); assertTrue("$n", n in 100L..108L) }
        } finally {
            over.set(true)
            savers.forEach { it.join() }
        }
    }
}
