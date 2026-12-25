package com.fot.core.p23

import com.fot.core.autonomous.event.InstrumentSpec
import com.fot.core.p23.marketdata.quotes.QuoteArchive
import com.fot.core.p23.marketdata.quotes.QuoteManifest
import com.fot.core.p23.marketdata.quotes.QuoteSave
import com.fot.core.p23.marketdata.quotes.RawQuote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import kotlin.random.Random

/** All quotes are made for the test. */
class QuoteArchiveTest {
    @get:Rule val folder = TemporaryFolder()
    private val day = 86_400_000L
    private val head = QuoteManifest("XAUUSD", "test-files", "Test bank", 1_000, "made for a test", synthetic = true, sourceSha256 = setOf("aa"))
    private data class Q(val at: Long, val bid: Long, val ask: Long, val bs: Float, val asz: Float)

    private fun quotes(days: LongRange, seed: Int = 1): List<Q> {
        val r = Random(seed)
        var p = 2_000_000L
        return days.flatMap { d -> (0 until 3_000).map { d * day + it * 20_000L + r.nextInt(20_000) } }.map { at -> p += r.nextInt(-300, 301); Q(at, p, p + r.nextInt(100, 900), r.nextFloat() * 5, r.nextFloat() * 5) }
    }

    private fun save(a: QuoteArchive, all: List<Q>, m: QuoteManifest = head, cancelled: () -> Boolean = { false }): QuoteSave = a.open(m, cancelled).use { w ->
        for (q in all) { w.covers(Math.floorDiv(q.at, 3_600_000L) * 3_600_000L); if (!w.add(RawQuote(q.at, q.bid, q.ask, q.bs, q.asz))) break }
        w.finish()
    }

    private fun load(a: QuoteArchive, m: QuoteManifest, from: Long = 0, to: Long = Long.MAX_VALUE) = ArrayList<Q>().also { out -> a.read(m, from, to) { out += Q(it.atMs, it.bid, it.ask, it.bidSize, it.askSize); true } }

    @Test fun `every quote comes back as it was`() {
        val a = QuoteArchive(folder.root)
        val all = quotes(100L..104L)
        val saved = save(a, all) as QuoteSave.Saved
        assertEquals(5, saved.newDays)
        assertEquals(15_000L, saved.manifest.quotes)
        assertEquals(all, load(a, a.manifest("XAUUSD", "test-files")!!))
        assertEquals(all.filter { it.at in 101 * day + 500 until 103 * day + 77_000 }, load(a, saved.manifest, 101 * day + 500, 103 * day + 77_000))
        assertTrue("it is smaller than the ${all.size * 20} bytes of the source", saved.manifest.bytes < all.size * 20)
        assertEquals((0..16).toSet(), saved.manifest.chunks.first().hours)
        assertEquals(emptyList<Long>(), a.damaged(saved.manifest))
    }

    @Test fun `the same day twice is kept once, and other numbers for it are refused`() {
        val a = QuoteArchive(folder.root)
        save(a, quotes(100L..102L))
        val again = save(a, quotes(100L..102L), head.copy(sourceSha256 = setOf("bb"))) as QuoteSave.Saved
        assertEquals(0 to 3, again.newDays to again.keptDays)
        val before = a.manifest("XAUUSD", "test-files")
        assertEquals("QUOTES_DIFFER", (save(a, quotes(102L..103L, seed = 9)) as QuoteSave.Refused).code)
        assertEquals(before, a.manifest("XAUUSD", "test-files"))
        assertEquals("QUOTES_DIFFER", (save(a, quotes(110L..110L), head.copy(scale = 100)) as QuoteSave.Refused).code)
    }

    @Test fun `an import that stops leaves whole days, and the next one goes on`() {
        val a = QuoteArchive(folder.root)
        val all = quotes(100L..104L)
        var asked = 0
        assertEquals("CANCELLED", (save(a, all) { ++asked > 2 } as QuoteSave.Refused).code)
        assertEquals(listOf(100L, 101L), a.manifest("XAUUSD", "test-files")!!.chunks.map { it.day })
        // The app ended in the middle of a day.
        a.open(head).also { w -> all.take(500).forEach { w.add(RawQuote(it.at, it.bid, it.ask)) } }
        assertEquals(listOf(100L, 101L), a.manifest("XAUUSD", "test-files")!!.chunks.map { it.day })
        val rest = save(a, all) as QuoteSave.Saved
        assertEquals(3 to 2, rest.newDays to rest.keptDays)
        assertEquals(all, load(a, rest.manifest))
        assertTrue(File(folder.root, "XAUUSD/TEST-FILES").listFiles()!!.none { it.name.endsWith(".part") })
    }

    @Test fun `a changed file is found and not read`() {
        val a = QuoteArchive(folder.root)
        val m = (save(a, quotes(100L..102L)) as QuoteSave.Saved).manifest
        val file = File(folder.root, "XAUUSD/TEST-FILES/101.quotes")
        file.writeBytes(file.readBytes().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
        assertEquals(listOf(101L), a.damaged(m))
        assertThrows(IOException::class.java) { load(a, m) }
        assertEquals(3_000, load(a, m, 102 * day).size)
    }

    @Test fun `quotes that go back in time or cross are refused`() {
        val a = QuoteArchive(folder.root)
        fun refused(vararg q: RawQuote) = a.open(head).use { w -> q.all { w.add(it) }; w.finish() } as QuoteSave.Refused
        assertEquals("QUOTES_INVALID", refused(RawQuote(5 * day + 10, 10, 11), RawQuote(5 * day + 9, 10, 11)).code)
        assertEquals("QUOTES_INVALID", refused(RawQuote(5 * day, 12, 11)).code)
        assertNull(a.manifest("XAUUSD", "test-files"))
    }

    @Test fun `the limit for storage holds over all markets`() {
        val size = (save(QuoteArchive(folder.newFolder()), quotes(100L..100L)) as QuoteSave.Saved).manifest.bytes
        val a = QuoteArchive(folder.newFolder(), maxBytes = size * 5 / 2)
        assertTrue(save(a, quotes(100L..100L), head.copy(instrument = "XAGUSD")) is QuoteSave.Saved)
        assertEquals("QUOTES_FULL", (save(a, quotes(100L..104L)) as QuoteSave.Refused).code)
        assertEquals(1, a.manifest("XAUUSD", "test-files")!!.chunks.size)
        assertEquals(2, a.all().size)
        assertTrue(a.delete("XAGUSD", "test-files"))
        assertEquals(listOf("XAUUSD"), a.all().map { it.instrument })
    }

    @Test fun `the event engine gets the same prices`() {
        val a = QuoteArchive(folder.root)
        val all = quotes(100L..101L)
        val m = (save(a, all) as QuoteSave.Saved).manifest
        val ticks = a.ticks(m, InstrumentSpec("XAUUSD", BigDecimal("0.001"), BigDecimal("0.01")), 0, Long.MAX_VALUE).toList()
        assertEquals(all.map { Triple(it.at * 1_000, it.bid, it.ask) }, ticks.map { Triple(it.eventUs, it.bid, it.ask) })
        assertEquals((1L..6_000L).toList(), ticks.map { it.sequence })
    }
}
