package com.fot.core.p23.omega.orders

import com.fot.core.model.Instrument
import com.fot.core.p23.marketdata.DataProvenance
import com.fot.core.p23.marketdata.MarketSessions
import com.fot.core.p23.marketdata.events.ContractSpec
import com.fot.core.p23.marketdata.events.EventHead
import com.fot.core.p23.marketdata.events.InstrumentKind
import com.fot.core.p23.marketdata.events.Quote
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.JForexBridgeSource
import com.fot.core.p23.marketdata.live.LiveOffer
import com.fot.core.p23.marketdata.live.LiveSources
import java.math.BigDecimal

/** The live markets of the owner in the form that orders need. */
object OrderMarkets {
    /** Null for a demo market and while the exchange was not asked for its smallest amount. Then nothing can be ordered. */
    fun contract(i: Instrument): ContractSpec? {
        val lot = i.lot
        return when {
            i.demoOnly -> null
            // The bank does not say here which amounts it takes. A paper order can have any.
            LiveSources.isJForex(i) -> ContractSpec(i.symbol, i.symbol.removePrefix(JForexBridgeSource.PREFIX), "Dukascopy", InstrumentKind.CFD, i.tickSize, 1.0, i.quoteCurrency,
                sessionId = MarketSessions.FX_WEEKEND_ID, source = JForexBridgeSource.FEED_ID, readAtMs = 0L)
            lot == null -> null
            else -> ContractSpec(i.symbol, i.symbol, "Binance spot", InstrumentKind.SPOT, i.tickSize, 1.0, i.quoteCurrency, lot.step, lot.min, lot.max, source = BinanceSpotProvider.FEED_ID, readAtMs = lot.readAtMs)
        }
    }

    /** The fee that is assumed for one fill, in percent. */
    fun feePct(i: Instrument): Double = LiveSources.assumedFeePct(LiveSources.identity(i).feedId)

    /** [offer] as an event at [nowMs]. Its age is counted back from now, so a wrong clock of the phone does not make it younger. */
    fun quote(i: Instrument, offer: LiveOffer, nowMs: Long): Quote {
        val feed = LiveSources.identity(i)
        val source = DataProvenance(feed.feedId, feed.feedId, i.symbol, "live", feed.licenseLabel, nowMs)
        return Quote(EventHead(feed.feedId, feed.displayName, i.symbol, nowMs - offer.ageMs, nowMs, provenance = source), BigDecimal(offer.bid.toString()), BigDecimal(offer.ask.toString()))
    }
}
