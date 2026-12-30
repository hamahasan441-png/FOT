package com.fot.core.p23.marketdata.live.jforex

import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FeedRateLimiter
import com.fot.core.p23.marketdata.fetch.FetchResponse
import com.fot.core.p23.marketdata.live.JForexBridgeSource
import com.fot.core.p23.marketdata.live.LiveMarketFeed
import com.fot.core.p23.marketdata.live.LiveSeriesId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.zip.ZipFile

class JForexInAppCoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val hour = 3_600_000L

    /** A made-up bank: EURUSD and gold, a bar every hour, closed at no time. */
    private inner class Bank : BankMarket {
        var now = 1_797_413_400_000L
        override var state = BankMarket.State.CONNECTED
        override val demo = true
        override fun serverTime() = now
        override fun find(symbol: String) = all().firstOrNull { it.symbol == symbol } ?: throw BankMarket.Refused.unknown(symbol)
        override fun all() = listOf(BankMarket.Listing("EURUSD", "EUR/USD", "FOREX", "EUR", "USD", 5), BankMarket.Listing("XAUUSD", "XAU/USD", "METAL", "XAU", "USD", 3))
        override fun bars(symbol: String, minutes: Int, limit: Int, since: Long?, until: Long?): BankMarket.Bars {
            find(symbol)
            val step = minutes * 60_000L
            val running = now / step * step
            val first = since?.let { (it + step - 1) / step * step } ?: (running - limit * step)
            val closed = generateSequence(first) { it + step }.takeWhile { it < running }.take(limit).map { BankMarket.Bar(it, 1.1, 1.2, 1.0, 1.15, 2.0) }.toList()
            return BankMarket.Bars(closed, BankMarket.Bar(running, 1.15, 1.16, 1.14, 1.155, 0.5), BankMarket.Quote(1.155, 1.1552, now), now)
        }
    }

    private val bank = Bank()
    private var loggedIn: BankMarket? = bank
    private val source = JForexBridgeSource(InAppBridgeTransport { loggedIn }, { bank.now }) { JForexBridgeSource.IN_APP_CODE }

    private fun <T> ProviderResult<T>.ok(): T = (this as ProviderResult.Success).value

    @Test
    fun `the source reads the sdk inside the app like the bridge`() {
        assertTrue(source.status().ok().demo)
        assertEquals(listOf("EURUSD", "XAUUSD"), source.instruments().ok().map { it.symbol })
        val gold = source.lookup("XAUUSD").ok()
        assertEquals(AssetClass.METAL, gold.assetClass)
        assertEquals(0.001, gold.tickSize, 0.0)
        val feed = LiveMarketFeed(source, { bank.now }, FeedRateLimiter(100, 1_000L), historyBars = 50)
        val state = feed.step(listOf(LiveSeriesId(gold, Timeframe.H1))).updates.single()
        assertEquals("LIVE", state.snapshot.statusBadge)
        assertEquals(50, state.snapshot.candles.size)
        assertEquals(1.155 to 1.1552, state.bid!! to state.ask!!)
        val bars = source.barsSince(gold, Timeframe.H1, bank.now / hour * hour - 5 * hour, 100).ok()
        assertEquals(5, bars.size)
    }

    @Test
    fun `without a login and for a wrong question a reason is given`() {
        loggedIn = null
        assertEquals("NOT_CONNECTED", (source.status() as ProviderResult.Failure).code)
        loggedIn = bank
        assertEquals("UNKNOWN_SYMBOL", (source.lookup("NOPE") as ProviderResult.Failure).code)
        val t = InAppBridgeTransport { bank }
        fun status(path: String) = t.execute(com.fot.core.p23.marketdata.fetch.FetchRequest(JForexBridgeSource.ADDRESS + path)).status
        assertEquals(400, status("/v1/bars?symbol=EURUSD&minutes=7"))
        assertEquals(400, status("/v1/bars?symbol=EURUSD&minutes=60&limit=0"))
        assertEquals(400, status("/v1/bars?symbol=EUR%2FUSD&minutes=60"))
        assertEquals(404, status("/v1/orders"))
        assertThrows(IllegalArgumentException::class.java) { t.execute(com.fot.core.p23.marketdata.fetch.FetchRequest("https://example.org/v1/status")) }
    }

    @Test
    fun `the lock of the app is the lock of the bridge and names allowed sources only`() {
        val bridge = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "services/jforex_bridge/sdk.lock") }.first { it.isFile }
        assertEquals(bridge.readText(), javaClass.getResource("/jforex/sdk.lock")!!.readText())
        assertEquals(46, JForexSdk.LOCKED.size)
        assertTrue(JForexSdk.LOCKED.none { it.name.startsWith("ecj-") })
        listOf("ab https://www.dukascopy.com/x.jar", "${"a".repeat(64)} https://example.org/x.jar", "${"a".repeat(64)} https://www.dukascopy.com/client/jforexlib/publicrepo/../x.sh")
            .forEach { assertThrows(it, IllegalArgumentException::class.java) { JForexSdk.parse(it) } }
    }

    @Test
    fun `a downloaded file is kept only when it is the locked one`() {
        val good = "good".toByteArray()
        val bad = "evil".toByteArray()
        fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
        val files = listOf(SdkFile(JForexSdk.MAVEN_CENTRAL + "a/a.jar", sha(good)), SdkFile(JForexSdk.BANK_REPOSITORY + "b/b.jar", sha(good)))
        var answers = mapOf(files[0].url to good, files[1].url to bad)
        val transport = DownloadTransport { r -> answers[r.url]?.let { FetchResponse(200, null, null, null, it.inputStream()) } ?: FetchResponse(429, null, null, null, ByteArray(0).inputStream()) }
        val sdk = JForexSdk(tmp.root, transport, files)
        val failed = runCatching { sdk.install() }.exceptionOrNull()!!
        assertTrue(failed.message!!, "b.jar is not the expected file" in failed.message!!)
        assertTrue(File(tmp.root, "a.jar").isFile)
        assertFalse(File(tmp.root, "b.jar").exists())
        assertFalse(sdk.installed)
        answers = emptyMap()
        assertTrue(runCatching { sdk.install() }.exceptionOrNull()!!.message!!.contains("Wait some minutes"))
        answers = mapOf(files[1].url to good)
        sdk.install()
        assertTrue(sdk.installed)
        assertEquals(listOf("a.jar", "b.jar"), tmp.root.list()!!.sorted())
        // Same length as the locked file. The valid second jar must not be fetched.
        File(tmp.root, "a.jar").writeBytes(bad)
        answers = mapOf(files[0].url to good)
        sdk.install()
        assertTrue(sdk.jars.all { it.readBytes().contentEquals(good) })
    }

    @Test
    fun `d8 turns a jar into android code once`() {
        val jar = tmp.newFile("small.jar")
        val name = BankMarket.Listing::class.java.name.replace('.', '/') + ".class"
        JarOutputStream(jar.outputStream()).use { out ->
            out.putNextEntry(JarEntry(name)); out.write(javaClass.classLoader.getResourceAsStream(name)!!.readBytes()); out.closeEntry()
        }
        val out = tmp.newFolder("dex")
        val dexed = JForexDexer.dex(listOf(jar), out).single()
        ZipFile(dexed).use { assertTrue(it.getEntry("classes.dex") != null) }
        assertFalse("android loads only code it cannot change", java.nio.file.attribute.PosixFilePermission.OWNER_WRITE in java.nio.file.Files.getPosixFilePermissions(dexed.toPath()))
        val made = dexed.lastModified()
        Thread.sleep(20)
        JForexDexer.dex(listOf(jar), out)
        assertEquals(made, dexed.lastModified())
    }
}
