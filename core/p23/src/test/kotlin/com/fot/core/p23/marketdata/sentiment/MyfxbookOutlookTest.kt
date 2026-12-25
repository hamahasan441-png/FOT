package com.fot.core.p23.marketdata.sentiment

import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** The site is made for the test, in the form that published clients of its interface show. */
class MyfxbookOutlookTest {
    @get:Rule val tmp = TemporaryFolder()
    private val hour = 3_600_000L
    private var now = 1_800_000_000_000L
    private val asked = ArrayList<String>()
    private var answer: () -> FetchResponse = { ok(outlook(1142.58, 905.47)) }

    private class Keeper(var kept: String? = null) : SessionKeeper {
        override fun read() = kept
        override fun save(session: String): Boolean { kept = session; return true }
        override fun clear(): Boolean { kept = null; return true }
    }

    private fun ok(text: String, status: Int = 200) = FetchResponse(status, null, null, null, text.byteInputStream())
    private fun row(name: String, short: Double, long: Double, shortPct: Int = (100 * short / (short + long)).toInt(), longPct: Int = (100 * long / (short + long)).toInt()) =
        """{"name":"$name","shortPercentage":$shortPct,"longPercentage":$longPct,"shortVolume":$short,"longVolume":$long,"longPositions":2932,"shortPositions":3888,"totalPositions":2048,"avgShortPrice":1.3808,"avgLongPrice":1.4097}"""
    private fun outlook(short: Double, long: Double, vararg more: String) = """{"error":false,"message":"","symbols":[${(listOf(row("EURUSD", short, long)) + more).joinToString()}],"general":{"demoAccountsPercentage":43}}"""

    private fun site(keeper: SessionKeeper, file: File? = null) = MyfxbookOutlook(file, {
        DownloadTransport { r ->
            asked += r.url
            when (r.url.substringBefore('?').substringAfterLast('/')) {
                "login.json" -> ok(if ("right" in r.url) """{"error":false,"message":"","session":"DSL07vu14QxHWErTIAFrH40"}""" else """{"error":true,"message":"Wrong email\u0007 / password."}""")
                "logout.json" -> ok("""{"error":false,"message":""}""")
                else -> answer()
            }
        }
    }, keeper, { now })

    @Test fun `the password is sent once and only the session is kept`() {
        val file = File(tmp.newFolder(), MyfxbookOutlook.FILE_NAME)
        val keeper = Keeper()
        val s = site(keeper, file)
        assertEquals("Sign in to Myfxbook first.", s.load("EURUSD"))
        assertTrue("nothing is asked before", asked.isEmpty())
        assertEquals("Myfxbook said: Wrong email / password.", s.signIn("made@example.invalid", "wrong"))
        assertNull(keeper.kept)
        assertNull(s.signIn("made@example.invalid", "right&password=x y"))
        assertEquals("https://www.myfxbook.com/api/login.json?email=made%40example.invalid&password=right%26password%3Dx+y", asked.last())
        assertEquals("DSL07vu14QxHWErTIAFrH40", keeper.kept)
        assertNull(s.load("EUR/USD"))
        assertEquals("https://www.myfxbook.com/api/get-community-outlook.json?session=DSL07vu14QxHWErTIAFrH40", asked.last())
        val saved = file.readText()
        assertFalse(saved, "right" in saved || "DSL07" in saved || "example" in saved)
        assertNull(s.signOut())
        assertNull(keeper.kept)
        assertTrue(asked.last().contains("/logout.json?session=DSL07"))
        assertEquals("what was asked for stays", 1, site(keeper, file).known("EURUSD").size)
        assertTrue(s.forget())
        assertTrue(site(keeper, file).known("EURUSD").isEmpty())
    }

    @Test fun `the share comes from the lots and counts from the moment when the phone had it`() {
        val s = site(Keeper("session-of-the-test"))
        assertNull(s.load("EURUSD"))
        val got = s.known("EURUSD").single()
        assertEquals(100 * 905.47 / (905.47 + 1142.58), got.longPct, 1e-9)
        assertEquals(100.0, got.longPct + got.shortPct, 1e-9)
        assertEquals(6820L, got.positions)
        assertEquals(now, got.knownMs)
        assertTrue("before that nobody knew it", s.known("EURUSD", now - 1).isEmpty())
        now += MyfxbookOutlook.OLD_MS
        assertEquals(1, s.known("EURUSD").size)
        assertTrue("an old crowd says nothing about now", s.known("EURUSD", now + 1).isEmpty())
    }

    @Test fun `it asks at most every fifteen minutes, also after a failure`() {
        val s = site(Keeper("session-of-the-test"))
        answer = { throw IOException("no address may be told") }
        assertEquals("Myfxbook could not be reached. Check the internet connection.", s.load("EURUSD"))
        assertTrue(s.load("EURUSD")!!.contains("at most every 15 minutes"))
        assertEquals(1, asked.size)
        now += MyfxbookOutlook.EVERY_MS
        answer = { ok("busy", 429) }
        assertTrue(s.load("EURUSD")!!.contains("one hour"))
        now += MyfxbookOutlook.EVERY_MS
        assertFalse(s.due)
        now += hour
        answer = { ok(outlook(1.0, 3.0)) }
        assertNull(s.load("EURUSD"))
        assertEquals(75.0, s.known("EURUSD").single().longPct, 1e-9)
        now += MyfxbookOutlook.EVERY_MS
        assertTrue(s.wants("EURUSD"))
        assertEquals("Myfxbook has no numbers for LTCUSDT.", s.load("LTCUSDT"))
        now += MyfxbookOutlook.EVERY_MS
        assertFalse("it does not ask again and again for a market that is not there", s.wants("LTCUSDT"))
    }

    @Test fun `a session that the site ended is deleted, and a check for browsers is not worked around`() {
        val keeper = Keeper("session-of-the-test")
        val s = site(keeper)
        answer = { ok("<html>Just a moment...</html>", 403) }
        assertTrue(s.load("EURUSD")!!.contains("does not go around"))
        assertEquals("the session may still be good", "session-of-the-test", keeper.kept)
        now += MyfxbookOutlook.EVERY_MS
        answer = { ok("""{"error":true,"message":"Invalid session."}""") }
        assertEquals("Myfxbook ended the session. Sign in again.", s.load("EURUSD"))
        assertNull(keeper.kept)
    }

    @Test fun `numbers that contradict each other are left out`() {
        val s = site(Keeper("session-of-the-test"))
        fun after(text: String): String? { now += MyfxbookOutlook.EVERY_MS; answer = { ok(text) }; return s.load("GBPUSD") }
        assertEquals("Myfxbook has no numbers for GBPUSD.", after(outlook(1.0, 1.0, row("GBPUSD", 10.0, 30.0, shortPct = 75, longPct = 25))))
        assertEquals("Myfxbook has no numbers for GBPUSD.", after(outlook(1.0, 1.0, row("GBPUSD", 10.0, 30.0, shortPct = 25, longPct = 30))))
        assertEquals("Myfxbook has no numbers for GBPUSD.", after(outlook(1.0, 1.0, """{"name":"GBPUSD","shortPercentage":-5,"longPercentage":105}""", "7")))
        for (bad in listOf("[]", "{}", """{"error":"maybe"}""", """{"error":false,"symbols":{}}""", "x")) assertEquals(bad, "The answer of Myfxbook could not be read.", after(bad))
        assertNull(after("""{"error":false,"symbols":[{"name":"GBPUSD","shortPercentage":44,"longPercentage":55}]}"""))
        assertEquals("the site cuts off the decimals", 55.0 / 99 * 100, s.known("GBPUSD").single().longPct, 1e-9)
        assertNull(s.known("GBPUSD").single().longLots)
    }

    @Test fun `one value an hour stays, and the newest is always there`() {
        val s = site(Keeper("session-of-the-test"))
        val start = now
        repeat(9) { i -> answer = { ok(outlook(10.0, 10.0 + i)) }; assertNull(s.load("EURUSD")); now += MyfxbookOutlook.EVERY_MS }
        assertEquals(listOf(0L, 60L, 120L), s.known("EURUSD").map { (it.knownMs - start) / 60_000 })
    }

    @Test fun `names of an exchange and of a broker find the market of the site`() {
        val names = setOf("BTCUSD", "EURUSD", "XAUUSD")
        assertEquals("BTCUSD", MyfxbookOutlook.nameIn(names, "BTCUSDT"))
        assertEquals("EURUSD", MyfxbookOutlook.nameIn(names, "JFOREX:EUR/USD"))
        assertEquals("XAUUSD", MyfxbookOutlook.nameIn(names, "XAUUSDm"))
        assertNull(MyfxbookOutlook.nameIn(names, "XAUEUR"))
    }
}
