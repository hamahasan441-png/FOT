package com.fot.core.autonomous.execution

import com.fot.core.marketdata.SeriesSnapshot
import com.fot.core.marketdata.VolumeSemantics
import com.fot.core.model.Candle

/** The bars of a feed for the engines, with everything the feed says about them. [bars] can be fewer, as in a replay. */
fun SeriesSnapshot.toMarketSeries(bars: List<Candle> = candles): MarketSeries = MarketSeries(
    symbol = instrumentId.value,
    timeframe = timeframe,
    candles = bars,
    feedId = feedIdentity.feedId,
    feedLabel = "${feedIdentity.displayName} ($sourceLabel)",
    isSynthetic = isSynthetic,
    volumeSemantics = volumeSemantics.label + if (volumeSemantics == VolumeSemantics.CENTRALIZED_EXCHANGE) "" else " - not exchange volume",
    volumeAvailable = volumeSemantics != VolumeSemantics.UNSUPPORTED,
    dataWarnings = buildList {
        if (isSynthetic) add("Synthetic demo fixture data. Never labelled LIVE; no live market-data provider is configured.")
        quality?.issues?.let { addAll(it.take(6)) }
    },
)
