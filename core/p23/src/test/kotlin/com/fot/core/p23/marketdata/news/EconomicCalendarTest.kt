package com.fot.core.p23.marketdata.news

import java.time.Instant
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** All notices here are invented for the test. These are not a dataset of actual releases. */
class EconomicCalendarTest {
    @get:Rule val folder = TemporaryFolder()
    private val file get() = folder.root.resolve("history.json")
    private fun open() = EconomicCalendar(file) { 1234L }
    private fun time(iso: String) = Instant.parse(iso).toEpochMilli()
    private fun import(vararg rows: String) =
        open().importCsv((EconomicCalendar.HEADER + "\n" + rows.joinToString("\n")).byteInputStream())
    private val first = "1,cpi,CPI,1,America/New_York,2024-03-08T08:30-05:00,2024-03-01T10:00Z,2024-03-08T13:02Z,fixture,SCHEDULED"
    private val changed = "1,cpi,CPI,2,America/New_York,2024-03-11T08:30-04:00,2024-03-08T13:04Z,2024-03-08T13:05Z,fixture,SCHEDULED"

    @Test fun delayedKnowledgeAndARescheduleNeverRewriteWhatWasKnown() {
        val added = import(first)
        assertEquals(1, added.added)
        assertEquals(0, import(first).added)
        val before = added.edition
        val second = import(changed)
        assertNotEquals(before.digest, second.edition.digest)
        assertEquals(64, before.fileHash.length)
        val book = open().snapshot()!!
        assertEquals(2, book.edition.rows)
        assertNull(book.asOf("cpi", time("2024-03-08T13:01:59Z")))
        assertTrue(book.near(time("2024-03-08T13:01:59Z")).isEmpty())
        assertEquals(1, book.near(time("2024-03-08T13:02:00Z")).single().revision)
        assertEquals(1, book.near(time("2024-03-08T13:04:59Z")).single().revision)
        assertTrue(book.near(time("2024-03-08T13:05:00Z")).isEmpty())
        assertEquals(2, book.near(time("2024-03-11T12:00:00Z")).single().revision)
        assertEquals(2, book.near(time("2024-03-11T12:45:00Z")).single().revision)
        assertTrue(book.near(time("2024-03-11T12:45:01Z")).isEmpty())
        val pinned = open().snapshot(before.digest)!!
        assertEquals(1, pinned.near(time("2024-03-08T13:30:00Z")).single().revision)
        assertTrue(pinned.near(time("2024-03-11T12:30:00Z")).isEmpty())
        assertNull(open().snapshot("unknown"))
        import(changed.replace("CPI,2", "CPI,3").replace("08T13:05Z", "11T12:15Z").replace("SCHEDULED", "CANCELLED"))
        val latest = open().snapshot()!!
        assertEquals(1, latest.near(time("2024-03-11T12:14:59Z")).size)
        assertTrue(latest.near(time("2024-03-11T12:15:00Z")).isEmpty())
    }

    @Test fun eventKindsAreExplicitAndManualRemindersHaveNoHistoricalKnownAt() {
        val owner = NewsList(folder.root.resolve("manual.json")) { 999L }
        owner.add("2024-03-08 13:30", "USD", "Manual")
        assertNull(owner.history.snapshot())
        val rows = ReleaseKind.entries.map { first.replace("cpi,CPI", "id-$it,$it") }
        val added = import(*rows.toTypedArray())
        assertEquals(3, added.added)
        val known = open().snapshot()!!.near(time("2024-03-08T13:30:00Z"))
        assertEquals(ReleaseKind.entries.toSet(), known.map { it.kind }.toSet())
        assertTrue(known.all { it.source == "fixture" && it.zone == "America/New_York" })
    }

    @Test fun repeatedAutumnWallTimeMeansTwoDifferentUtcInstants() {
        val early = first.replace("03-08T08:30-05:00", "11-03T01:30-04:00")
        val late = early.replace("cpi,CPI", "jobs,EMPLOYMENT").replace("-04:00", "-05:00")
        import(early, late)
        val calendar = open().snapshot()!!
        assertEquals("cpi", calendar.near(time("2024-11-03T05:30:00Z")).single().id)
        assertEquals("jobs", calendar.near(time("2024-11-03T06:30:00Z")).single().id)
        assertTrue(calendar.near(time("2024-11-03T05:46:00Z")).isEmpty())
    }

    @Test fun twoImportsOfOneRevisionAppendOnlyOnce() {
        val original = import(first).edition
        val gate = java.util.concurrent.CountDownLatch(1)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val attempts = List(2) { pool.submit<Int> { gate.await(); import(changed).added } }
            gate.countDown()
            assertEquals(listOf(0, 1), attempts.map { it.get(10, java.util.concurrent.TimeUnit.SECONDS) }.sorted())
            assertEquals(2, open().snapshot()!!.edition.rows)
            assertEquals(original, open().snapshot(original.digest)!!.edition)
        } finally {
            gate.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun rejectPartialOversizedCorruptAndInvalidOffsetsAtomically() {
        val current = import(first).edition
        val old = file.readBytes()
        for (invalid in listOf(
            changed.replace("-04:00", "-05:00"), changed.replace("-04:00", ""),
            changed.replace("03-11T08:30", "03-10T02:30"), changed.replace("08T13:04Z", "08T14:00Z"),
            changed.replace("08T13:04Z", ""), changed.replace("08T13:05Z", ""),
            changed.replace("CPI,2", "CPI,3"), changed.replace("fixture", ""), changed.replace("America/New_York", "EST"),
            changed.replace("CPI", "GDP"), changed.replace("1,cpi", "2,cpi"), first.replace("fixture", "edit")
        )) {
            assertThrows(IllegalArgumentException::class.java) { import(first.replace("cpi,CPI", "other,FOMC"), invalid) }
            assertArrayEquals(old, file.readBytes())
        }
        assertThrows(IllegalArgumentException::class.java) { open().importCsv(ByteArray(NewsList.MAX_BYTES + 1).inputStream()) }
        assertThrows(Exception::class.java) { open().importCsv(byteArrayOf(-1, -2).inputStream()) }
        assertEquals(current, open().snapshot()!!.edition)
        import(changed)
        file.writeText("{}")
        assertThrows(IllegalStateException::class.java) { open().snapshot() }
        assertThrows(IllegalStateException::class.java) { import(first) }
    }
}
