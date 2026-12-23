package com.fot.core.p23

import com.fot.core.indicators.factor.FactorEngine
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.indicators.factor.FactorSyntaxException
import com.fot.core.marketdata.HistoryRequest
import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.knowledge.KnowledgePackStore
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetFileImporter
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchResponse
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.qx.QxAiDiscovery
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.core.p23.qx.chat.ChatRouter
import com.fot.core.p23.qx.mission.ResearchGoal
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.LZMAOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Damaged files, answers and texts. Whatever arrives, FOT either refuses it with a reason or keeps only what is
 * valid. Nothing here may throw. A failure names the number of its case.
 */
class UntrustedInputPropertiesTest {
    @get:Rule val temp = TemporaryFolder()

    /** Changes, removes, repeats or adds a few pieces. */
    private fun damage(good: ByteArray, r: Random): ByteArray {
        var b = good
        repeat(1 + r.nextInt(4)) {
            if (b.isEmpty()) return b
            val at = r.nextInt(b.size)
            val length = minOf(b.size - at, 1 + r.nextInt(if (r.nextBoolean()) 3 else 60))
            b = when (r.nextInt(6)) {
                0 -> b.copyOf().also { it[at] = r.nextInt(256).toByte() }
                1 -> b.copyOf().also { it[at] = "0123456789-+.,eE\"[]{}\n;NaN"[r.nextInt(26)].code.toByte() }
                2 -> b.copyOfRange(0, at) + b.copyOfRange(at + length, b.size)
                3 -> b.copyOfRange(0, at + length) + b.copyOfRange(at, b.size)
                4 -> b.copyOf(at)
                else -> b.copyOfRange(0, at) + ByteArray(length) { r.nextInt(256).toByte() } + b.copyOfRange(at, b.size)
            }
        }
        return b
    }

    private fun assertValid(name: String, bars: List<Candle>) {
        for (c in bars) {
            assertTrue("$name $c", listOf(c.open, c.high, c.low, c.close, c.volume).all { it.isFinite() } && c.low > 0 && c.volume >= 0)
            assertTrue("$name $c", c.high >= maxOf(c.open, c.close) && c.low <= minOf(c.open, c.close))
        }
        assertTrue("$name is not in order", bars.zipWithNext().all { (a, b) -> a.openTimeEpochMs < b.openTimeEpochMs })
    }

    private fun prices(n: Int, r: Random): List<Candle> {
        var p = 100.0
        return List(n) { i ->
            val o = p
            p *= 1 + 0.01 * r.nextGaussian()
            Candle(START + i * HOUR, o, maxOf(o, p) * 1.002, minOf(o, p) * 0.998, p, 10.0 + r.nextInt(90))
        }
    }

    private fun lzma(write: DataOutputStream.() -> Unit): ByteArray {
        val raw = ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()
        return ByteArrayOutputStream().also { out -> LZMAOutputStream(out, LZMA2Options(1), raw.size.toLong()).use { it.write(raw) } }.toByteArray()
    }

    private fun zip(files: Map<String, ByteArray>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> files.forEach { (name, bytes) -> z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() } }
    }.toByteArray()

    @Test fun aDamagedFileGivesValidBarsOrAReason() {
        val r = Random(1)
        val csv = ("timestamp,open,high,low,close,volume\n" + prices(60, r).joinToString("\n") { "${it.openTimeEpochMs},${it.open},${it.high},${it.low},${it.close},${it.volume}" }).toByteArray()
        fun ticks() = lzma { repeat(40) { i -> writeInt(i * 80_000); writeInt(2_000_300 + r.nextInt(500)); writeInt(2_000_000 + r.nextInt(300)); writeFloat(0.1f); writeFloat(0.2f) } }
        val hours = (10..13).associate { "XAUUSD/2024/00/03/${it}h_ticks.bi5" to ticks() }
        val dir = temp.newFolder()
        val outside = File(dir, "outside").apply { mkdirs() }
        val kinds = listOf<(Random) -> ByteArray>({ damage(csv, it) }, { damage(zip(mapOf("a.csv" to csv)), it) }, { zip(mapOf("a.csv" to damage(csv, it))) },
            { damage(zip(hours), it) }, { x -> zip(hours.mapValues { if (x.nextBoolean()) damage(it.value, x) else it.value }) })
        var kept = 0
        var refused = 0
        for (case in 1L..CASES) {
            val random = Random(case)
            val kind = random.nextInt(kinds.size)
            val bytes = kinds[kind](random)
            val catalog = FileDatasetCatalog(File(dir, "c$case"))
            val request = CsvImportRequest(instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "test", source = "test", licence = DatasetLicence.USER_ASSERTED_LICENSED,
                timeframe = if (kind < 3) Timeframe.H1 else Timeframe.M5, isSynthetic = false)
            when (val result = DatasetFileImporter(catalog, File(dir, "work")).import(bytes.inputStream(), request, bytes.size.toLong())) {
                is ImportResult.Success -> { kept++; assertValid("case $case", catalog.candles(result.manifest.datasetId)!!) }
                is ImportResult.Rejected -> { refused++; assertTrue("case $case has no reason", result.message.isNotBlank()); assertTrue("case $case left a dataset", catalog.list().isEmpty()) }
            }
            assertTrue("case $case left files", !File(dir, "work").exists() && outside.list()!!.isEmpty())
        }
        assertTrue("$kept kept, $refused refused", kept > CASES / 10 && refused > CASES / 10)
    }

    @Test fun aDamagedAnswerOfTheExchangeGivesValidBarsOrAReason() {
        val now = START + 100 * HOUR
        val good = prices(50, Random(2)).joinToString(",", "[", "]") { c ->
            """[${c.openTimeEpochMs},"${c.open}","${c.high}","${c.low}","${c.close}","${c.volume}",${c.openTimeEpochMs + HOUR - 1},"${c.volume * c.close}",10,"5","1","0"]"""
        }.toByteArray()
        val btc = Instrument(InstrumentId("BTCUSDT"), "BTCUSDT", "Bitcoin", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false)
        var kept = 0
        for (case in 1L..CASES * 5) {
            val random = Random(case)
            // A changed digit leaves the answer readable, so only the check of the bar can notice it.
            val digits = good.indices.filter { good[it] in '0'.code.toByte()..'9'.code.toByte() }
            val body = if (case % 2 == 0L) damage(good, random) else good.copyOf().also { it[digits[random.nextInt(digits.size)]] = ('0'.code + random.nextInt(10)).toByte() }
            val provider = BinanceSpotProvider(DownloadTransport { FetchResponse(200, null, null, null, body.inputStream()) }) { now }
            when (val got = provider.bars(HistoryRequest(btc, Timeframe.H1, 50))) {
                is ProviderResult.Success -> { kept++; assertValid("case $case", got.value.closed + listOfNotNull(got.value.open)) }
                is ProviderResult.Failure -> assertTrue(got.message.isNotBlank())
            }
        }
        assertTrue("$kept kept", kept > CASES / 5)
    }

    /** The text of a formula says all of it, and a formula reads no later bar. */
    @Test fun everyTextIsAFormulaWithOneMeaningOrIsRefused() {
        val library = FactorLibrary.all().map { it.expression.text }
        val bars = prices(300, Random(3))
        val full = FactorPanel.of("X", bars, true)
        val part = FactorPanel.of("X", bars.take(220), true)
        var accepted = 0
        for (case in 1L..CASES * 5) {
            val r = Random(case)
            val a = library[r.nextInt(library.size)]
            val b = library[r.nextInt(library.size)]
            val text = when (r.nextInt(4)) {
                0 -> "($a) ${"+-*/"[r.nextInt(4)]} ($b)"
                1 -> a.take(r.nextInt(a.length)) + b.drop(r.nextInt(b.length))
                2 -> "mean($a, ${1 + r.nextInt(30)})"
                else -> String(damage(a.toByteArray(), r), Charsets.UTF_8)
            }
            val formula = try { FactorExpression.parse(text) } catch (_: FactorSyntaxException) { continue }
            accepted++
            val again = FactorExpression.parse(formula.text)
            assertEquals("case $case", formula.text, again.text)
            assertEquals("case $case", formula.root, again.root)
            if (accepted % 5 != 0 || formula.missing(full.fields) != null) continue
            val whole = FactorEngine.evaluate(formula, full).single()
            assertArrayEquals("case $case: $text", FactorEngine.evaluate(formula, part).single(), whole.copyOf(220), 0.0)
        }
        assertTrue("$accepted accepted", accepted > CASES)
    }

    @Test fun anyAnswerOfAModelIsAValidRuleOrBlocked() {
        val good = """{"family":"FACTOR_SCORE","fastPeriod":20,"slowPeriod":50,"rsiPeriod":14,"rsiThreshold":50,"atrMultiple":1.5,"targetR":2.0,"hypothesis":"Bars that close near their high after a quiet period may continue in that direction.","alternative":"The effect may only reflect a rising market.","formula":"mean((close - low) / (high - low), 5)","scoreBars":60,"entryScore":1.0}"""
        fun parse(raw: String) = QxAiDiscovery.parseDraft("d", "BTCUSDT", Timeframe.H1, "m", "a", raw)
        assertTrue("the undamaged answer: ${parse(good)}", parse(good) is QxDiscoveryResult.Proposed)
        for (case in 1L..CASES * 10) when (val got = parse(String(damage(good.toByteArray(), Random(case)), Charsets.UTF_8))) {
            is QxDiscoveryResult.Proposed -> assertTrue("case $case", got.draft.recipe.errors().isEmpty())
            is QxDiscoveryResult.Blocked -> assertTrue("case $case", got.reason.isNotBlank())
        }
    }

    @Test fun aDamagedKnowledgePackIsRefusedOrValid() {
        val good = KnowledgePackStore::class.java.classLoader.let { KnowledgePackStore(null).builtIn }.let { pack -> kotlinx.serialization.json.Json.encodeToString(com.fot.core.p23.agent.knowledge.KnowledgePack.serializer(), pack.copy(id = "my_pack", items = pack.items.take(3))) }
        assertTrue(KnowledgePackStore(null).install(good).toString(), KnowledgePackStore(null).install(good) is KnowledgePackStore.Result.Installed)
        for (case in 1L..CASES) when (val got = KnowledgePackStore(null).install(String(damage(good.toByteArray(), Random(case)), Charsets.UTF_8))) {
            is KnowledgePackStore.Result.Installed -> assertTrue("case $case", got.pack.errors().isEmpty())
            is KnowledgePackStore.Result.Rejected -> assertTrue("case $case", got.message.isNotBlank())
            is KnowledgePackStore.Result.Unchanged -> Unit
        }
    }

    @Test fun anySentenceIsRead() {
        val words = "Research one year of Gold M5 data discover why support levels break or reverse and develop a robust strategy XAUUSD BTCUSDT 1H 5m 2024-01 2024-13 0 -1 999999999999999999999 ٥ ۵ توێژینەوە زێڕ یەک ساڵ بۆچی پشتگیری دەشکێت؟ نرخ ڕەوت from to until since last 3 months , . ; ( ) \" % \u200c \uD83D \u0000".split(' ')
        for (case in 1L..CASES * 20) {
            val r = Random(case)
            val text = List(r.nextInt(14)) { words[r.nextInt(words.size)] }.joinToString(if (r.nextInt(5) == 0) "" else " ")
            val goal = ResearchGoal.parse(text, listOf("XAUUSD", "BTCUSDT"))
            assertEquals("case $case", goal, ResearchGoal.parse(text, listOf("XAUUSD", "BTCUSDT")))
            ChatRouter.route(text, listOf("XAUUSD", "BTCUSDT"))
        }
    }

    private companion object {
        const val CASES = 400L
        const val HOUR = 3_600_000L
        const val START = 1_704_067_200_000L
    }
}
