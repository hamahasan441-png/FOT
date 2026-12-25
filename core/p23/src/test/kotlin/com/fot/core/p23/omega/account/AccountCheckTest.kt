package com.fot.core.p23.omega.account

import com.fot.core.autonomous.execution.AccountTerms
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.DatasetSourceResolver
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.ExchangeCalendar
import com.fot.core.p23.marketdata.MarketSessions
import com.fot.core.p23.marketdata.TradingSession
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.marketdata.quotes.QuoteArchive
import com.fot.core.p23.marketdata.quotes.QuoteManifest
import com.fot.core.p23.marketdata.quotes.RawQuote
import com.fot.core.p23.quant.replay.QuoteFills
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.QxResearchBridge
import com.fot.core.p23.qx.QxResearchIdea
import com.fot.core.p23.qx.QxResearchPreparation
import com.fot.core.p23.qx.QxResearchRequest
import com.fot.core.p23.qx.QxStrategyRecipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.ZoneId
import java.util.Random

/** A tested rule with the account of the owner. Gold trades from Sunday to Friday and is priced in dollars. */
class AccountCheckTest {
    @get:Rule val tmp = TemporaryFolder()
    private val step = 300_000L
    private val start = 1_600_000_200_000L
    private val catalog by lazy { FileDatasetCatalog(tmp.newFolder()) }
    private val bridge by lazy { QxResearchBridge(DatasetSourceResolver(CatalogSeriesProvider(catalog))) }

    /** The bids of the last bars of [gold], twelve for each bar. */
    private val bids = ArrayList<Pair<Long, Double>>()

    /** Prices that return to their mean, without bars while the market is closed. */
    private val gold: String by lazy {
        val random = Random(1)
        var price = 1_800.0
        import("XAUUSD", AssetClass.METAL, Timeframe.M5, InstrumentType.CFD, (0 until 12_000).map { start + it * step }.filterNot(MarketSessions::isFxWeekendClosure).map { ms ->
            val open = price; var high = price; var low = price
            repeat(12) { price += 0.5 * random.nextGaussian() - 0.003 * (price - 1_800.0); high = maxOf(high, price); low = minOf(low, price); bids += ms + it * step / 12 to price }
            "$ms,$open,$high,$low,$price,100"
        })
    }

    private fun import(name: String, asset: AssetClass, frame: Timeframe, type: InstrumentType, rows: List<String>): String {
        val request = CsvImportRequest(instrument = name, assetClass = asset, venue = "T", source = "test", licence = DatasetLicence.PUBLIC_TERMS, timeframe = frame,
            volumeSemantics = DatasetVolumeSemantics.TICK_COUNT, isSynthetic = false, instrumentType = type)
        return (CsvDatasetImporter(catalog).import(("timestamp,open,high,low,close,volume\n" + rows.joinToString("\n")).byteInputStream(), request) as ImportResult.Success).manifest.datasetId
    }

    private fun prepared(): QxResearchPreparation.Ready {
        val m = catalog.get(gold)!!
        val last = m.timeRangeUtc.lastEventMs
        val r = QxResearchRequest(DatasetSource.Catalog(gold, m.timeRangeUtc.firstEventMs, last), QxResearchIdea.ATR_STOP_COMPARISON, AssetClass.METAL,
            ExecutionCosts(spreadTicks = 1.0, tickSize = 0.01, slippagePct = 0.002), last + step, last + step, design = QxResearchBridge.CURRENT_DESIGN,
            aiDraft = QxAiDraft(gold, "XAUUSD", Timeframe.M5, "test/model", "audit", QxStrategyRecipe(QxRecipeFamily.LEVEL_BOUNCE, 20, 50, 14, 50, atrMultiple = 1.5, targetR = 2.0,
                hypothesis = "A support that holds is followed by a rise of the price.", alternative = "The rise is chance and the costs are larger.")))
        return bridge.prepare(r).let { it as? QxResearchPreparation.Ready ?: throw AssertionError("$it") }
    }

    private fun answer(q: AccountQuestion, rate: String? = null) = bridge.account(prepared(), q, catalog, rate).let { (it as? AccountResult.Ready)?.answer ?: throw AssertionError((it as AccountResult.Unavailable).reason) }

    @Test fun aSmallAccountCannotTakeEveryTrade() {
        // One lot of gold is 100 ounces, and the smallest order is one ounce.
        val terms = AccountTerms("USD", "USD", unitsPerLot = 100.0, lotStep = 0.01, minLots = 0.01, marginPct = 5.0)
        val small = answer(AccountQuestion(150.0, 1.0, terms))
        val large = answer(AccountQuestion(1_000_000.0, 1.0, terms))
        assertTrue("${small.use}", small.use.tooSmall > 0 && small.use.opened + small.use.tooSmall <= small.use.asked)
        assertEquals("the large account takes them all", 0, large.use.tooSmall)
        assertEquals(large.freeTrades, large.use.opened)
        assertEquals("rounding hardly matters for it", large.freeReturnPct, large.netReturnPct, 0.5)
        val needed = small.neededCapital!!
        assertTrue("$needed", needed > 150.0)
        assertEquals("what is needed depends on the rule and not on the capital", needed, large.neededCapital!!, needed * 1e-9)
        // With a little more nothing is too small, except after losses.
        val enough = answer(AccountQuestion(needed * 1.5, 1.0, terms))
        assertTrue("${enough.use}", enough.use.tooSmall <= small.use.tooSmall / 4)
        val lines = small.lines()
        assertTrue(lines.joinToString("\n"), lines[0].startsWith("150 USD would have become ") && lines.any { "too small for the smallest order. From about" in it })
        assertEquals(small.netReturnPct, (small.endCapital / 150.0 - 1) * 100, 1e-6)
    }

    @Test fun anotherCurrencyNeedsItsRate() {
        val q = AccountQuestion(10_000.0, 1.0, AccountTerms("EUR", "USD", marginPct = 1.0))
        val none = bridge.account(prepared(), q, catalog, null) as AccountResult.Unavailable
        assertTrue(none.reason, "exchange rate from USD to EUR" in none.reason)
        val hour = 3_600_000L
        val first = start - 40 * 24 * hour
        val euro = import("EURUSD", AssetClass.FX, Timeframe.H1, InstrumentType.CFD, (0 until 3_000).map { val p = 1.25 + 0.0001 * (it % 50); "${first + it * hour},$p,$p,$p,$p,1" })
        assertEquals(listOf(euro), AccountFacts.rateDatasets(catalog, "USD", "EUR").map { it.datasetId })
        assertEquals(emptyList<String>(), AccountFacts.rateDatasets(catalog, "USD", "GBP").map { it.datasetId })
        val rates = AccountFacts.rates(catalog, euro, "USD", "EUR", start, start + 1_000 * step)!!
        assertEquals("a dollar is less than a euro", 1 / 1.25, rates.at(start)!!, 0.01)
        assertNull(AccountFacts.rates(catalog, euro, "USD", "GBP", start, start + step))
        val eur = answer(q, euro)
        val usd = answer(AccountQuestion(10_000.0 * 1.25, 1.0, AccountTerms("USD", "USD", marginPct = 1.0)))
        assertEquals(usd.use.opened, eur.use.opened)
        assertEquals("the rate hardly moved", usd.netReturnPct, eur.netReturnPct, 1.0)
    }

    @Test fun nothingStaysOpenOverTheWeekendWhenTheOwnerWantsThat() {
        val terms = AccountTerms("USD", "USD", marginPct = 1.0)
        assertEquals(0, answer(AccountQuestion(10_000.0, 1.0, terms)).endedAtClose)
        val flat = answer(AccountQuestion(10_000.0, 1.0, terms.copy(flatBeforeClose = true)))
        assertTrue("${flat.endedAtClose} ${flat.use.atClose}", flat.endedAtClose + flat.use.atClose > 0)
    }

    @Test fun theSameTradesCostWhatTheSavedQuotesSay() {
        val plan = prepared()
        val none = bridge.quotes(plan, QuoteFills(QuoteArchive(tmp.newFolder()))) as QuoteFills.Answer.Unavailable
        assertTrue(none.reason, "No bid and ask are saved for XAUUSD" in none.reason)
        fun filled(spread: Double): QuoteFills.Answer.Ready {
            val archive = QuoteArchive(tmp.newFolder())
            archive.open(QuoteManifest("XAUUSD", "file", "Dukascopy", 1_000, "USER", synthetic = false)).use { w ->
                for ((h, group) in bids.takeLast(36_000).groupBy { it.first / 3_600_000 * 3_600_000 }) {
                    w.covers(h)
                    for ((ms, bid) in group) assertTrue(w.add(RawQuote(ms, (bid * 1_000).toLong(), ((bid + spread) * 1_000).toLong())))
                }
                w.finish()
            }
            return bridge.quotes(plan, QuoteFills(archive)).let { it as? QuoteFills.Answer.Ready ?: throw AssertionError((it as QuoteFills.Answer.Unavailable).reason) }
        }
        val tight = filled(0.0)
        val wide = filled(1.0)
        assertTrue("${tight.study.event.size} trades", tight.study.event.size >= 5)
        assertTrue("no reserved bar is read", tight.toMs <= plan.reservedFromMs)
        assertTrue("${wide.quoteNetPct} < ${tight.quoteNetPct}", wide.quoteNetPct < tight.quoteNetPct)
        assertEquals("the test assumes the same costs in both", tight.barNetPct, wide.barNetPct, 0.0)
        val lines = QuoteCheck.lines(wide)
        assertTrue(lines.joinToString("\n"), lines.any { it.startsWith("An entry was ") && "worse" in it } && lines.any { "saved quotes of file" in it })
    }

    @Test fun theNameOfAnInstrumentSaysItsCurrencyOrNothing() {
        assertEquals(listOf("USD", "USDT", "JPY", "USD", "BTC"), listOf("XAUUSD", "BINANCE:BTCUSDT", "USD/JPY", "DUKASCOPY:EURUSD", "ETHBTC").map(AccountFacts::quoteCurrency))
        assertNull(AccountFacts.quoteCurrency("US500"))
        assertNull(AccountFacts.quoteCurrency("USD"))
    }

    @Test fun hoursComeFromTheDatasetAndAreNotGuessed() {
        val fx = AccountFacts.hours(catalog.get(gold)!!)!!
        val newYork = ZoneId.of("America/New_York")
        fun at(day: String, hour: Int) = LocalDate.parse(day).atTime(hour, 0).atZone(newYork).toInstant().toEpochMilli()
        assertEquals("the next close is Friday at 17:00", at("2024-03-08", 17), fx.nextClose(at("2024-03-05", 9)))
        assertEquals("also when the clocks change before it", at("2024-03-15", 17), fx.nextClose(at("2024-03-10", 18)))
        assertTrue(fx.closed(at("2024-03-09", 9)) && !fx.closed(at("2024-03-08", 16)))
        val m = catalog.get(gold)!!
        assertNull(AccountFacts.hours(m.copy(assetClass = AssetClass.CRYPTO)))
        val calendar = ExchangeCalendar("NYSE", newYork, listOf(TradingSession(570, 960)), holidays = setOf(LocalDate.parse("2024-03-06")))
        assertEquals(calendar, ExchangeCalendar.of(calendar.info()))
        val stock = AccountFacts.hours(m.copy(assetClass = AssetClass.EQUITY, sessionCalendar = calendar.info()))!!
        assertEquals("NYSE", stock.id)
        assertTrue("a holiday", stock.closed(at("2024-03-06", 12)))
        assertEquals(at("2024-03-07", 16), stock.nextClose(at("2024-03-06", 12)))
        assertNull("a broken record is no calendar", ExchangeCalendar.of(calendar.info().copy(timeZone = "Nowhere/Town")))
    }
}
