package com.fot.core.p23.quant

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.max

enum class FootprintMode(val label: String) {
    BID_ASK("Bid x Ask"),
    DELTA("Delta"),
    VOLUME("Volume"),
    IMBALANCE("Imbalance"),
    COMBINED("Combined"),
    STACKED_IMBALANCE("Stacked imbalance"),
    SESSION("Session"),
    HISTORICAL("Historical"),
}

enum class ImbalanceMethod(val label: String) {
    HORIZONTAL("Horizontal (same price)"),
    DIAGONAL_ONE_TICK("Diagonal (one tick)"),
    DIAGONAL_TWO_TICKS("Diagonal (two ticks)"),
}

/**
 * Instrument-aware footprint settings. There is no single universal imbalance ratio: callers
 * should start from [FootprintSettingsLibrary.forMarket] and override per instrument/session.
 */
data class FootprintSettings(
    val tickSize: BigDecimal,
    val imbalanceRatio: BigDecimal,
    val minImbalanceVolume: BigDecimal,
    val minSampleSize: Int,
    val stackedMinLevels: Int = 3,
    val method: ImbalanceMethod = ImbalanceMethod.DIAGONAL_ONE_TICK,
    val maxLateMs: Long = 0L,
    val maxLevelsPerBar: Int = 80,
    val quantityStep: BigDecimal? = null,
    val allowOhlcvApproximation: Boolean = false,
    /** Price steps in one row. A market with a small step has thousands of prices in one bar. */
    val rowTicks: Int = 1,
) {
    /** Height of one row. Each row is named by its lowest price. */
    val rowSize: BigDecimal get() = if (rowTicks == 1) tickSize else tickSize.multiply(BigDecimal(rowTicks))

    init {
        require(tickSize > BigDecimal.ZERO) { "tickSize must be positive" }
        require(imbalanceRatio > BigDecimal.ONE) { "imbalanceRatio must be > 1" }
        require(minImbalanceVolume >= BigDecimal.ZERO) { "minImbalanceVolume must be non-negative" }
        require(minSampleSize >= 1) { "minSampleSize must be at least 1" }
        require(stackedMinLevels >= 2) { "stackedMinLevels must be at least 2" }
        require(maxLevelsPerBar >= 3) { "maxLevelsPerBar must be at least 3" }
        require(rowTicks >= 1) { "rowTicks must be at least 1" }
        quantityStep?.let { require(it > BigDecimal.ZERO) { "quantityStep must be positive" } }
    }
}

object FootprintSettingsLibrary {
    fun forMarket(market: QuantMarketType, tickSize: BigDecimal, venue: String? = null): FootprintSettings =
        when (market) {
            QuantMarketType.FOREX -> FootprintSettings(
                tickSize = tickSize,
                imbalanceRatio = BigDecimal("3.0"),
                minImbalanceVolume = BigDecimal("5"),
                minSampleSize = 2,
                stackedMinLevels = 3,
                method = ImbalanceMethod.DIAGONAL_ONE_TICK,
                quantityStep = null,
                allowOhlcvApproximation = false,
            )
            QuantMarketType.CRYPTO -> FootprintSettings(
                tickSize = tickSize,
                // Venue order-flow norms differ: a conservative default when venue is unknown,
                // lower for deep liquid venues and higher for thin venues.
                imbalanceRatio = when {
                    venue == null -> BigDecimal("4.0")
                    venue.contains("bitfinex", ignoreCase = true) -> BigDecimal("3.5")
                    else -> BigDecimal("4.0")
                },
                minImbalanceVolume = BigDecimal("0.01"),
                minSampleSize = 2,
                stackedMinLevels = 3,
                method = ImbalanceMethod.DIAGONAL_ONE_TICK,
                quantityStep = null,
                allowOhlcvApproximation = false,
            )
        }
}

data class FootprintLevel(
    val price: BigDecimal,
    val bidVolume: BigDecimal,
    val askVolume: BigDecimal,
    val unknownVolume: BigDecimal,
    val totalVolume: BigDecimal,
    val delta: BigDecimal,
    val tradeCount: Int,
    val bidTradeCount: Int,
    val askTradeCount: Int,
    val unknownTradeCount: Int,
    val buySellRatio: BigDecimal?,
    val relativeVolume: BigDecimal,
    val buyImbalanceRatio: BigDecimal?,
    val sellImbalanceRatio: BigDecimal?,
    val buyImbalance: Boolean,
    val sellImbalance: Boolean,
    val stackedBuy: Boolean,
    val stackedSell: Boolean,
    val isPoc: Boolean,
)

data class ImbalanceSignal(
    val barStartMs: Long,
    val price: BigDecimal,
    val side: AggressorSide,
    val ratio: BigDecimal?,
    val ratioInfinite: Boolean,
    val volume: BigDecimal,
    val comparedVolume: BigDecimal,
    val method: ImbalanceMethod,
    val minVolumePassed: Boolean,
    val samplePassed: Boolean,
    val consecutiveCount: Int,
    val stacked: Boolean,
    val failed: Boolean = false,
    val reversed: Boolean = false,
)

data class StackedImbalance(
    val barStartMs: Long,
    val side: AggressorSide,
    val startPrice: BigDecimal,
    val endPrice: BigDecimal,
    val levelCount: Int,
    val failed: Boolean = false,
    val reversed: Boolean = false,
)

data class FootprintBar(
    val startMs: Long,
    val endMs: Long,
    val instrument: String,
    val timeframeLabel: String,
    val levels: List<FootprintLevel>,
    val pocPrice: BigDecimal?,
    val totalVolume: BigDecimal,
    val bidVolume: BigDecimal,
    val askVolume: BigDecimal,
    val unknownVolume: BigDecimal,
    val delta: BigDecimal,
    val tradeCount: Int,
    val lastTradePrice: BigDecimal?,
    val approximation: Boolean,
    val approximationNote: String?,
    val settings: FootprintSettings,
    val imbalances: List<ImbalanceSignal>,
    val stackedImbalances: List<StackedImbalance>,
    val provenance: List<QuantProvenance>,
    val warnings: List<String>,
    /** The exchange states how much of the bar buyers and sellers took. The split over prices may still be unknown. */
    val sidesStated: Boolean = false,
    /** Range of the bar when [levels] do not reach over all of it. */
    val high: BigDecimal? = null,
    val low: BigDecimal? = null,
)

data class FootprintResult(
    val mode: FootprintMode,
    val bars: List<FootprintBar>,
    val quality: QuantDataQuality,
    val approximationUsed: Boolean,
    val unavailableFields: Set<String>,
    val warnings: List<String>,
    val inputEventCount: Int,
    val acceptedEventCount: Int,
    val duplicateCount: Int,
    val outOfOrderCount: Int,
    val lateCount: Int,
    val invalidCount: Int,
    val unknownSideCount: Int,
    val sequenceGapCount: Int,
    val reconnectionEvents: Int,
    val settings: FootprintSettings,
    val computedAtMs: Long,
    /** True only when at least one accepted trade, no synthetic event, and every accepted event has a provider-verified side. */
    val trueFootprint: Boolean = false,
    /** Why [isTrueFootprint] is false, or null when it is true. */
    val trueFootprintReason: String? = null,
) {
    /** Buy and sell volume of every bar is stated by the exchange, although it is not known at which price it traded. */
    val barSidesStated: Boolean get() = approximationUsed && bars.isNotEmpty() && bars.all { it.sidesStated }

    /** Mode-specific display values; price is always retained to preserve the ladder. */
    fun primaryValue(level: FootprintLevel, displayMode: FootprintMode = mode): BigDecimal = when (displayMode) {
        FootprintMode.BID_ASK, FootprintMode.SESSION, FootprintMode.HISTORICAL -> level.totalVolume
        FootprintMode.DELTA, FootprintMode.STACKED_IMBALANCE -> level.delta
        FootprintMode.VOLUME -> level.totalVolume
        FootprintMode.IMBALANCE -> level.delta
        FootprintMode.COMBINED -> level.delta
    }

    /**
     * Genuine footprint status. OHLCV approximation is not a footprint, an empty result has no
     * footprint, synthetic fixtures are not market data, and inferred/estimated aggressor sides
     * (or unknown sides) are not a true bid x ask split.
     */
    val isTrueFootprint: Boolean get() = trueFootprint
}

/**
 * Genuine footprint engine built from trade events. It never invents bid/ask volume from candles;
 * OHLCV approximation is a separate, explicitly labelled fallback with no aggressor-side claim.
 */
object FootprintEngine {
    private enum class Ingest { ACCEPTED, DUPLICATE, LATE, INVALID }

    fun compute(
        events: List<TradeEvent>,
        settings: FootprintSettings,
        timeframe: QuantTimeframe,
        mode: FootprintMode = FootprintMode.COMBINED,
        asOfMs: Long? = null,
        reconnectionTimestampsMs: Set<Long> = emptySet(),
        barMsOverride: Long? = null,
    ): FootprintResult {
        require(settings.tickSize > BigDecimal.ZERO)
        val barMs = barMsOverride ?: timeframe.durationMs
        if (barMs <= 0L) {
            return FootprintResult(
                mode = mode, bars = emptyList(), quality = QuantDataQuality.UNKNOWN,
                approximationUsed = false, unavailableFields = emptySet(),
                warnings = listOf("Custom interval requires an explicit barMsOverride (> 0)."),
                inputEventCount = events.size, acceptedEventCount = 0, duplicateCount = 0, outOfOrderCount = 0,
                lateCount = 0, invalidCount = 0, unknownSideCount = 0, sequenceGapCount = 0,
                reconnectionEvents = 0, settings = settings, computedAtMs = asOfMs ?: 0L,
                trueFootprint = false, trueFootprintReason = TRUE_FOOTPRINT_INVALID_INTERVAL,
            )
        }
        val cutoff = asOfMs ?: Long.MAX_VALUE
        var acceptedSynthetic = false
        var acceptedEstimatedSide = 0
        val seenIds = HashSet<String>()
        val seenSequences = HashMap<String, MutableSet<Long>>()
        var duplicates = 0
        var outOfOrder = 0
        var late = 0
        var invalid = 0
        var unknownSide = 0
        var gapCount = 0
        var reconnections = 0
        var maxArrivalTs = Long.MIN_VALUE
        val grouped = java.util.TreeMap<Long, MutableList<TradeEvent>>()
        var accepted = 0
        val warnings = LinkedHashSet<String>()

        // Count out-of-order/late events and provider sequence gaps in arrival order.
        val lastSequence = HashMap<String, Long>()
        val seenArrivalIds = HashSet<String>()
        for (event in events) {
            if (event.timestampMs > cutoff) continue
            val arrivalKey = "${event.providerId}|${event.venue}|${event.tradeId}"
            if (!seenArrivalIds.add(arrivalKey)) continue // retransmitted duplicate is not a new sequence gap source
            val s = event.sequence
            if (s != null) {
                val seqKey = "${event.providerId}|${event.venue}"
                val prev = lastSequence[seqKey]
                if (prev != null && s > prev + 1) {
                    val missing = (s - prev - 1).coerceIn(1L, 1_000_000L).toInt()
                    gapCount += missing
                    warnings.add("Provider sequence gap detected for $seqKey (${prev + 1}..${s - 1}); missing trades were not fabricated.")
                }
                if (prev == null || s > prev) lastSequence[seqKey] = s
            }
            if (event.timestampMs < maxArrivalTs) {
                outOfOrder++
                if (settings.maxLateMs > 0L && event.timestampMs + settings.maxLateMs < maxArrivalTs) late++
            }
            maxArrivalTs = max(maxArrivalTs, event.timestampMs)
        }
        // Deterministic input order preserves provider sequence checks while handling late trades.
        val ordered = events.sortedWith(compareBy({ it.timestampMs }, { it.sequence ?: Long.MAX_VALUE }, { it.tradeId }))
        for (event in ordered) {
            if (event.timestampMs > cutoff) continue
            val idKey = "${event.providerId}|${event.venue}|${event.tradeId}"
            val seqKey = "${event.providerId}|${event.venue}"
            if (!seenIds.add(idKey)) {
                duplicates++
                continue
            }
            val seq = event.sequence
            if (seq != null) {
                val seqs = seenSequences.getOrPut(seqKey) { HashSet() }
                if (!seqs.add(seq)) {
                    duplicates++
                    continue
                }
            }
            if (event.provenance.isSynthetic) warnings.add("Synthetic trade event included; not live market data.")
            if (reconnectionTimestampsMs.any { kotlin.math.abs(it - event.timestampMs) <= barMs }) reconnections++
            if (!QuantMath.isOnTick(event.price, settings.tickSize)) {
                invalid++
                warnings.add("Rejected trade ${event.tradeId}: price ${event.price} is not on tick ${settings.tickSize}.")
                continue
            }
            if (event.provenance.isSynthetic) acceptedSynthetic = true
            val inferredSide = event.estimatedSide || event.classificationMethod == TradeClassificationMethod.ESTIMATED_UP_TICK || event.classificationMethod == TradeClassificationMethod.ESTIMATED_QUOTE_RULE
            if (inferredSide) acceptedEstimatedSide++
            if (event.aggressorSide == AggressorSide.UNKNOWN) unknownSide++
            val barStart = Math.floorDiv(event.timestampMs, barMs) * barMs
            val barEnd = barStart + barMs
            if (event.timestampMs < barStart || event.timestampMs >= barEnd) {
                invalid++
                continue
            }
            grouped.getOrPut(barStart) { ArrayList() }.add(event)
            accepted++
        }
        val rawBars = grouped.map { (barStart, barEvents) ->
            buildBar(barStart, barMs, barEvents, settings, timeframe)
        }
        val withImbalances = annotateImbalances(rawBars, settings)
        val quality = when {
            accepted == 0 -> QuantDataQuality.UNAVAILABLE
            duplicates > 0 || invalid > 0 || gapCount > 0 || late > 0 || unknownSide > 0 -> QuantDataQuality.DEGRADED
            else -> QuantDataQuality.GOOD
        }
        if (unknownSide > 0) warnings.add("$unknownSide trade(s) had UNKNOWN aggressor side and were excluded from bid/ask delta (kept as unknown volume).")
        val trueFootprintReason = when {
            accepted == 0 -> TRUE_FOOTPRINT_NO_TRADES
            acceptedSynthetic -> TRUE_FOOTPRINT_SYNTHETIC
            acceptedEstimatedSide > 0 -> TRUE_FOOTPRINT_INFERRED_SIDE
            unknownSide > 0 -> TRUE_FOOTPRINT_UNKNOWN_SIDE
            else -> null
        }
        val trueFootprint = trueFootprintReason == null
        if (!trueFootprint && accepted > 0) {
            warnings.add("Not a true executed-trade footprint ($trueFootprintReason): bid/ask split is not provider-verified market data.")
        }
        return FootprintResult(
            mode = mode,
            bars = withImbalances,
            quality = quality,
            approximationUsed = false,
            unavailableFields = emptySet(),
            warnings = warnings.toList(),
            inputEventCount = events.size,
            acceptedEventCount = accepted,
            duplicateCount = duplicates,
            outOfOrderCount = outOfOrder,
            lateCount = late,
            invalidCount = invalid,
            unknownSideCount = unknownSide,
            sequenceGapCount = gapCount,
            reconnectionEvents = reconnections,
            settings = settings,
            computedAtMs = cutoff.takeIf { it != Long.MAX_VALUE } ?: (rawBars.lastOrNull()?.endMs ?: 0L),
            trueFootprint = trueFootprint,
            trueFootprintReason = trueFootprintReason,
        )
    }

    private fun buildBar(
        barStart: Long,
        barMs: Long,
        events: List<TradeEvent>,
        settings: FootprintSettings,
        timeframe: QuantTimeframe,
    ): FootprintBar {
        data class MutableLevel(
            var bid: BigDecimal = BigDecimal.ZERO,
            var ask: BigDecimal = BigDecimal.ZERO,
            var unknown: BigDecimal = BigDecimal.ZERO,
            var bidCount: Int = 0,
            var askCount: Int = 0,
            var unknownCount: Int = 0,
        )

        val map = HashMap<BigDecimal, MutableLevel>()
        var warningSet = LinkedHashSet<String>()
        for (e in events) {
            val qty = settings.quantityStep?.let { step ->
                e.quantity.divide(step, 0, RoundingMode.HALF_UP).multiply(step)
            } ?: e.quantity
            if (qty <= BigDecimal.ZERO) {
                warningSet.add("Trade ${e.tradeId} normalized to zero quantity and was ignored.")
                continue
            }
            val lvl = map.getOrPut(if (settings.rowTicks == 1) e.price else QuantMath.floorToTick(e.price, settings.rowSize)) { MutableLevel() }
            when (e.aggressorSide) {
                AggressorSide.BUY -> { lvl.ask = lvl.ask.add(qty); lvl.askCount++ }
                AggressorSide.SELL -> { lvl.bid = lvl.bid.add(qty); lvl.bidCount++ }
                AggressorSide.UNKNOWN -> { lvl.unknown = lvl.unknown.add(qty); lvl.unknownCount++ }
            }
        }
        if (map.size > settings.maxLevelsPerBar) {
            warningSet.add("Bar has ${map.size} price levels; capped at maxLevelsPerBar=${settings.maxLevelsPerBar}. Volume outside the displayed range stays in bar totals.")
        }
        val sortedPrices = map.keys.sortedDescending()
        val shownPrices = sortedPrices.take(settings.maxLevelsPerBar)
        val totalVolumeAll = map.values.fold(BigDecimal.ZERO) { acc, l -> acc.add(l.bid).add(l.ask).add(l.unknown) }
        val avgLevelVol = if (map.isEmpty()) BigDecimal.ZERO else totalVolumeAll.divide(BigDecimal(map.size), QuantMath.MC)
        val maxVol = map.values.maxOfOrNull { it.bid.add(it.ask).add(it.unknown) } ?: BigDecimal.ZERO
        val pocPrice = if (map.isEmpty()) null else map.entries.sortedWith(
            compareByDescending<Map.Entry<BigDecimal, MutableLevel>> { it.value.bid.add(it.value.ask).add(it.value.unknown) }.thenBy { it.key },
        ).first().key

        val provisional = shownPrices.map { price ->
            val l = map.getValue(price)
            val total = l.bid.add(l.ask).add(l.unknown)
            val ratio = if (l.bid > BigDecimal.ZERO && l.ask > BigDecimal.ZERO) QuantMath.ratio(l.ask, l.bid) else null
            FootprintLevel(
                price = price,
                bidVolume = l.bid,
                askVolume = l.ask,
                unknownVolume = l.unknown,
                totalVolume = total,
                delta = l.ask.subtract(l.bid),
                tradeCount = l.bidCount + l.askCount + l.unknownCount,
                bidTradeCount = l.bidCount,
                askTradeCount = l.askCount,
                unknownTradeCount = l.unknownCount,
                buySellRatio = ratio,
                relativeVolume = if (avgLevelVol > BigDecimal.ZERO) QuantMath.ratio(total, avgLevelVol) else BigDecimal.ZERO,
                buyImbalanceRatio = null,
                sellImbalanceRatio = null,
                buyImbalance = false,
                sellImbalance = false,
                stackedBuy = false,
                stackedSell = false,
                isPoc = pocPrice != null && price.compareTo(pocPrice) == 0,
            )
        }

        val signals = ArrayList<ImbalanceSignal>()
        val flagsBuy = BooleanArray(provisional.size)
        val flagsSell = BooleanArray(provisional.size)
        val buyRatios = arrayOfNulls<BigDecimal>(provisional.size)
        val sellRatios = arrayOfNulls<BigDecimal>(provisional.size)
        val offset = when (settings.method) {
            ImbalanceMethod.HORIZONTAL -> 0
            ImbalanceMethod.DIAGONAL_ONE_TICK -> 1
            ImbalanceMethod.DIAGONAL_TWO_TICKS -> 2
        }
        for (i in provisional.indices) {
            val level = provisional[i]
            val buyCmp: FootprintLevel? = if (offset == 0) level else provisional.getOrNull(i + offset)
            val sellCmp: FootprintLevel? = if (offset == 0) level else provisional.getOrNull(i - offset)
            val buyOk: Triple<Boolean, BigDecimal?, Boolean>
            val sellOk: Triple<Boolean, BigDecimal?, Boolean>
            if (offset == 0) {
                val (buy, sell) = horizontalImbalance(level.bidVolume, level.askVolume, level.bidTradeCount, level.askTradeCount, settings)
                val bRatio = when { level.bidVolume > BigDecimal.ZERO && level.askVolume > BigDecimal.ZERO -> QuantMath.ratio(level.askVolume, level.bidVolume); level.askVolume >= settings.minImbalanceVolume && level.askTradeCount >= settings.minSampleSize && level.askVolume > BigDecimal.ZERO -> null; else -> null }
                val sRatio = when { level.bidVolume > BigDecimal.ZERO && level.askVolume > BigDecimal.ZERO -> QuantMath.ratio(level.bidVolume, level.askVolume); else -> null }
                buyOk = Triple(buy, bRatio, buy && level.bidVolume <= BigDecimal.ZERO)
                sellOk = Triple(sell, sRatio, sell && level.askVolume <= BigDecimal.ZERO)
            } else {
                buyOk = evaluateDiagonalImbalance(level.askVolume, level.askTradeCount, buyCmp?.bidVolume, settings, buyCmp?.price, level.price)
                sellOk = evaluateDiagonalImbalance(level.bidVolume, level.bidTradeCount, sellCmp?.askVolume, settings, sellCmp?.price, level.price)
            }
            if (buyOk.first) {
                flagsBuy[i] = true
                buyRatios[i] = buyOk.second
                signals.add(
                    ImbalanceSignal(
                        barStartMs = barStart, price = level.price, side = AggressorSide.BUY, ratio = buyOk.second,
                        ratioInfinite = buyOk.third, volume = level.askVolume,
                        comparedVolume = buyCmp?.bidVolume ?: BigDecimal.ZERO, method = settings.method,
                        minVolumePassed = true, samplePassed = true, consecutiveCount = 1, stacked = false,
                    ),
                )
            }
            if (sellOk.first) {
                flagsSell[i] = true
                sellRatios[i] = sellOk.second
                signals.add(
                    ImbalanceSignal(
                        barStartMs = barStart, price = level.price, side = AggressorSide.SELL, ratio = sellOk.second,
                        ratioInfinite = sellOk.third, volume = level.bidVolume,
                        comparedVolume = sellCmp?.askVolume ?: BigDecimal.ZERO, method = settings.method,
                        minVolumePassed = true, samplePassed = true, consecutiveCount = 1, stacked = false,
                    ),
                )
            }
        }

        // Compute consecutive counts and stacked marks for signals.
        val buyRun = IntArray(provisional.size)
        val sellRun = IntArray(provisional.size)
        for (i in provisional.indices) {
            if (flagsBuy[i]) buyRun[i] = 1 + if (i > 0 && flagsBuy[i - 1] && provisional[i - 1].price.subtract(provisional[i].price).compareTo(settings.rowSize) == 0) buyRun[i - 1] else 0
            if (flagsSell[i]) sellRun[i] = 1 + if (i > 0 && flagsSell[i - 1] && provisional[i - 1].price.subtract(provisional[i].price).compareTo(settings.rowSize) == 0) sellRun[i - 1] else 0
        }
        val stackedBuy = BooleanArray(provisional.size)
        val stackedSell = BooleanArray(provisional.size)
        for (i in provisional.indices) {
            if (buyRun[i] >= settings.stackedMinLevels) for (k in i - buyRun[i] + 1..i) stackedBuy[k] = true
            if (sellRun[i] >= settings.stackedMinLevels) for (k in i - sellRun[i] + 1..i) stackedSell[k] = true
        }
        val finalSignals = signals.map { s ->
            val idx = provisional.indexOfFirst { it.price.compareTo(s.price) == 0 }
            val count = when (s.side) { AggressorSide.BUY -> buyRun.getOrElse(idx) { 1 }; AggressorSide.SELL -> sellRun.getOrElse(idx) { 1 }; else -> 1 }
            s.copy(consecutiveCount = count, stacked = count >= settings.stackedMinLevels)
        }
        val stackedSummaries = buildList {
            var i = 0
            while (i < provisional.size) {
                val isBuy = stackedBuy[i]
                val isSell = stackedSell[i]
                if (!isBuy && !isSell) { i++; continue }
                val side = if (isBuy) AggressorSide.BUY else AggressorSide.SELL
                val arr = if (isBuy) stackedBuy else stackedSell
                var j = i
                while (j + 1 < provisional.size && arr[j + 1] && provisional[j].price.subtract(provisional[j + 1].price).compareTo(settings.rowSize) == 0) j++
                add(
                    StackedImbalance(
                        barStartMs = barStart, side = side,
                        startPrice = provisional[j].price, endPrice = provisional[i].price,
                        levelCount = j - i + 1,
                    ),
                )
                i = j + 1
            }
        }

        val levels = provisional.mapIndexed { i, l ->
            l.copy(
                buyImbalanceRatio = buyRatios[i],
                sellImbalanceRatio = sellRatios[i],
                buyImbalance = flagsBuy[i],
                sellImbalance = flagsSell[i],
                stackedBuy = stackedBuy[i],
                stackedSell = stackedSell[i],
                isPoc = pocPrice != null && l.price.compareTo(pocPrice) == 0,
            )
        }
        // Bar totals include every trade in the bar, including levels hidden by maxLevelsPerBar.
        val allBid = map.values.fold(BigDecimal.ZERO) { a, l -> a.add(l.bid) }
        val allAsk = map.values.fold(BigDecimal.ZERO) { a, l -> a.add(l.ask) }
        val allUnknown = map.values.fold(BigDecimal.ZERO) { a, l -> a.add(l.unknown) }
        val barProvenance = events.map { it.provenance }.distinctBy { "${it.providerId}|${it.feedId}" }
        return FootprintBar(
            startMs = barStart, endMs = barStart + barMs, instrument = events.first().instrument,
            timeframeLabel = timeframe.label, levels = levels, pocPrice = pocPrice,
            totalVolume = allBid.add(allAsk).add(allUnknown), bidVolume = allBid, askVolume = allAsk,
            unknownVolume = allUnknown, delta = allAsk.subtract(allBid), tradeCount = events.size,
            lastTradePrice = events.maxWithOrNull(compareBy<TradeEvent> { it.timestampMs }.thenBy { it.sequence ?: Long.MIN_VALUE })?.price,
            approximation = false, approximationNote = null, settings = settings,
            imbalances = finalSignals, stackedImbalances = stackedSummaries,
            provenance = barProvenance, warnings = warningSet.toList(),
            high = events.maxOf { it.price }, low = events.minOf { it.price },
        )
    }

    private val diagonalExpectedTicks = mapOf(
        ImbalanceMethod.DIAGONAL_ONE_TICK to 1,
        ImbalanceMethod.DIAGONAL_TWO_TICKS to 2,
    )

    /**
     * Diagonal imbalance: primary side at price P versus opposite side at the configured tick
     * offset. For BUY imbalance compare ask(P) with bid(P - n*tick); for SELL imbalance compare
     * bid(P) with ask(P + n*tick). Callers pass the candidate compared price and current price.
     */
    private fun evaluateDiagonalImbalance(
        primary: BigDecimal,
        primaryCount: Int,
        compared: BigDecimal?,
        settings: FootprintSettings,
        comparedPrice: BigDecimal?,
        currentPrice: BigDecimal,
    ): Triple<Boolean, BigDecimal?, Boolean> {
        if (compared == null || comparedPrice == null) return Triple(false, null, false)
        val ticks = diagonalExpectedTicks[settings.method] ?: return Triple(false, null, false)
        val expectedGap = settings.rowSize.multiply(BigDecimal(ticks))
        if (currentPrice.subtract(comparedPrice).abs().compareTo(expectedGap) != 0) return Triple(false, null, false)
        if (primary < settings.minImbalanceVolume) return Triple(false, null, false)
        if (primaryCount < settings.minSampleSize) return Triple(false, null, false)
        if (compared <= BigDecimal.ZERO) return Triple(true, null, true)
        val ratio = QuantMath.ratio(primary, compared)
        return Triple(ratio >= settings.imbalanceRatio, ratio, false)
    }

    /** Horizontal same-level imbalance evaluation (used by [evaluateLevelImbalance] and tests). */
    fun horizontalImbalance(
        bidVolume: BigDecimal,
        askVolume: BigDecimal,
        bidCount: Int,
        askCount: Int,
        settings: FootprintSettings,
    ): Pair<Boolean, Boolean> {
        fun ok(primary: BigDecimal, primaryCount: Int, compared: BigDecimal): Boolean {
            if (primary < settings.minImbalanceVolume || primaryCount < settings.minSampleSize) return false
            if (compared <= BigDecimal.ZERO) return true
            return QuantMath.ratio(primary, compared) >= settings.imbalanceRatio
        }
        return ok(askVolume, askCount, bidVolume) to ok(bidVolume, bidCount, askVolume)
    }

    /**
     * Correct horizontal evaluation override: for HORIZONTAL settings, each level is compared to
     * the opposite side at the same price. Diagonal compares across adjacent price levels.
     */
    private fun annotateImbalances(bars: List<FootprintBar>, settings: FootprintSettings): List<FootprintBar> {
        val adjusted = bars.map { bar ->
            if (settings.method != ImbalanceMethod.HORIZONTAL) bar
            else {
                val newSignals = ArrayList<ImbalanceSignal>()
                val levels = bar.levels.map { level ->
                    val (buy, sell) = horizontalImbalance(
                        level.bidVolume, level.askVolume, level.bidTradeCount, level.askTradeCount, settings,
                    )
                    val buyRatio = if (level.bidVolume > BigDecimal.ZERO && level.askVolume > BigDecimal.ZERO) QuantMath.ratio(level.askVolume, level.bidVolume) else null
                    val sellRatio = if (level.askVolume > BigDecimal.ZERO && level.bidVolume > BigDecimal.ZERO) QuantMath.ratio(level.bidVolume, level.askVolume) else null
                    if (buy) newSignals.add(
                        ImbalanceSignal(bar.startMs, level.price, AggressorSide.BUY, buyRatio, level.bidVolume <= BigDecimal.ZERO, level.askVolume, level.bidVolume, settings.method, true, true, 1, false),
                    )
                    if (sell) newSignals.add(
                        ImbalanceSignal(bar.startMs, level.price, AggressorSide.SELL, sellRatio, level.askVolume <= BigDecimal.ZERO, level.bidVolume, level.askVolume, settings.method, true, true, 1, false),
                    )
                    level.copy(
                        buyImbalance = buy, sellImbalance = sell,
                        buyImbalanceRatio = buyRatio, sellImbalanceRatio = sellRatio,
                    )
                }
                val sb = BooleanArray(levels.size)
                val ss = BooleanArray(levels.size)
                for (i in levels.indices) {
                    if (levels[i].buyImbalance) {
                        var n = 1
                        var k = i
                        while (k > 0 && levels[k - 1].buyImbalance && levels[k - 1].price.subtract(levels[k].price).compareTo(settings.rowSize) == 0) { n++; k-- }
                        if (n >= settings.stackedMinLevels) for (x in k..k + n - 1) sb[x] = true
                    }
                    if (levels[i].sellImbalance) {
                        var n = 1
                        var k = i
                        while (k > 0 && levels[k - 1].sellImbalance && levels[k - 1].price.subtract(levels[k].price).compareTo(settings.rowSize) == 0) { n++; k-- }
                        if (n >= settings.stackedMinLevels) for (x in k..k + n - 1) ss[x] = true
                    }
                }
                val finalLevels = levels.mapIndexed { i, l -> l.copy(stackedBuy = sb[i], stackedSell = ss[i]) }
                val summaries = buildList {
                    var i = 0
                    while (i < finalLevels.size) {
                        val buy = sb[i]; val sell = ss[i]
                        if (!buy && !sell) { i++; continue }
                        val arr = if (buy) sb else ss
                        val side = if (buy) AggressorSide.BUY else AggressorSide.SELL
                        var j = i
                        while (j + 1 < finalLevels.size && arr[j + 1] && finalLevels[j].price.subtract(finalLevels[j + 1].price).compareTo(settings.rowSize) == 0) j++
                        add(StackedImbalance(bar.startMs, side, finalLevels[j].price, finalLevels[i].price, j - i + 1))
                        i = j + 1
                    }
                }
                val cnt = { s: ImbalanceSignal -> finalLevels.firstOrNull { it.price.compareTo(s.price) == 0 }?.let { l -> if (s.side == AggressorSide.BUY) (if (l.stackedBuy) settings.stackedMinLevels else 1) else (if (l.stackedSell) settings.stackedMinLevels else 1) } ?: 1 }
                val finalSignals = newSignals.map { it.copy(stacked = (if (it.side == AggressorSide.BUY) finalLevels.firstOrNull { l -> l.price.compareTo(it.price) == 0 }?.stackedBuy else finalLevels.firstOrNull { l -> l.price.compareTo(it.price) == 0 }?.stackedSell) == true, consecutiveCount = cnt(it)) }
                bar.copy(levels = finalLevels, imbalances = finalSignals, stackedImbalances = summaries)
            }
        }
        return annotateFailureAndReversal(adjusted, settings)
    }

    private fun annotateFailureAndReversal(bars: List<FootprintBar>, settings: FootprintSettings): List<FootprintBar> {
        if (bars.size < 2) return bars
        val failedByBar = HashMap<Int, MutableSet<Pair<BigDecimal, AggressorSide>>>()
        val reversedByBar = HashMap<Int, MutableSet<StackedImbalance>>()
        for (i in 0 until bars.size - 1) {
            val bar = bars[i]
            val next = bars[i + 1]
            for (s in bar.imbalances) {
                val nextPrice = next.lastTradePrice
                val failed = nextPrice != null && when (s.side) {
                    AggressorSide.BUY -> nextPrice < s.price
                    AggressorSide.SELL -> nextPrice > s.price
                    AggressorSide.UNKNOWN -> false
                }
                if (failed) failedByBar.getOrPut(i) { HashSet() }.add(s.price to s.side)
            }
            for (stack in bar.stackedImbalances) {
                val oppositeNext = next.stackedImbalances.any { it.side != stack.side && it.side != AggressorSide.UNKNOWN }
                val deltaFlip = (stack.side == AggressorSide.BUY && next.delta < BigDecimal.ZERO) || (stack.side == AggressorSide.SELL && next.delta > BigDecimal.ZERO)
                if (oppositeNext || deltaFlip) reversedByBar.getOrPut(i) { HashSet() }.add(stack)
            }
        }
        return bars.mapIndexed { i, bar ->
            val failed = failedByBar[i] ?: emptySet()
            val reversed = reversedByBar[i] ?: emptySet()
            if (failed.isEmpty() && reversed.isEmpty()) bar
            else bar.copy(
                imbalances = bar.imbalances.map { s ->
                    s.copy(failed = (s.price to s.side) in failed, reversed = reversed.any { it.side == s.side && s.price >= it.startPrice && s.price <= it.endPrice })
                },
                stackedImbalances = bar.stackedImbalances.map { it.copy(failed = it in reversed, reversed = it in reversed) },
            )
        }
    }

    /**
     * Explicit OHLCV fallback. This is NOT a Bid x Ask footprint: it distributes bar volume
     * uniformly across ticks in the bar range and leaves bid/ask/delta/imbalance unavailable.
     */
    fun approximateFromOhlcv(
        bars: List<QuantBar>,
        settings: FootprintSettings,
        mode: FootprintMode = FootprintMode.VOLUME,
        asOfMs: Long? = null,
    ): FootprintResult {
        if (!settings.allowOhlcvApproximation) {
            return FootprintResult(
                mode = mode, bars = emptyList(), quality = QuantDataQuality.UNAVAILABLE,
                approximationUsed = true, unavailableFields = setOf("bidVolume", "askVolume", "aggressorSide", "delta", "imbalance"),
                warnings = listOf("OHLCV fallback is disabled (allowOhlcvApproximation=false). True Bid x Ask footprint needs trade events."),
                inputEventCount = bars.size, acceptedEventCount = 0, duplicateCount = 0, outOfOrderCount = 0,
                lateCount = 0, invalidCount = 0, unknownSideCount = 0, sequenceGapCount = 0,
                reconnectionEvents = 0, settings = settings, computedAtMs = asOfMs ?: 0L,
                trueFootprint = false, trueFootprintReason = TRUE_FOOTPRINT_APPROXIMATION,
            )
        }
        val cutoff = asOfMs ?: Long.MAX_VALUE
        val inWindow = bars.filter { it.openTimeMs <= cutoff }
        val volumeAbsent = inWindow.count { !it.hasRealVolume }
        if (inWindow.isNotEmpty() && volumeAbsent == inWindow.size) {
            return FootprintResult(
                mode = mode, bars = emptyList(), quality = QuantDataQuality.UNAVAILABLE,
                approximationUsed = true, unavailableFields = setOf("totalVolume", "bidVolume", "askVolume", "aggressorSide", "delta", "imbalance"),
                warnings = listOf(VOLUME_ABSENT_WARNING),
                inputEventCount = bars.size, acceptedEventCount = 0, duplicateCount = 0, outOfOrderCount = 0,
                lateCount = 0, invalidCount = 0, unknownSideCount = 0, sequenceGapCount = 0,
                reconnectionEvents = 0, settings = settings, computedAtMs = asOfMs ?: 0L,
                trueFootprint = false, trueFootprintReason = TRUE_FOOTPRINT_APPROXIMATION,
            )
        }
        val usable = inWindow.filter { it.hasRealVolume }.sortedBy { it.openTimeMs }.takeLast(500)
        val out = usable.map { b ->
            val lowTick = QuantMath.floorToTick(b.low, settings.tickSize)
            val highTick = ceilToTick(b.high, settings.tickSize)
            val steps = highTick.subtract(lowTick).divide(settings.tickSize, 0, RoundingMode.HALF_UP).toInt().coerceAtLeast(1)
            val displaySteps = steps.coerceAtMost(settings.maxLevelsPerBar)
            val perLevel = if (b.volume <= BigDecimal.ZERO) BigDecimal.ZERO else b.volume.divide(BigDecimal(steps), QuantMath.MC)
            val levels = (0 until displaySteps).map { idx ->
                val price = highTick.subtract(settings.tickSize.multiply(BigDecimal(idx)))
                FootprintLevel(
                    price = price, bidVolume = BigDecimal.ZERO, askVolume = BigDecimal.ZERO, unknownVolume = perLevel,
                    totalVolume = perLevel, delta = BigDecimal.ZERO, tradeCount = 0, bidTradeCount = 0, askTradeCount = 0,
                    unknownTradeCount = 0, buySellRatio = null, relativeVolume = BigDecimal.ONE,
                    buyImbalanceRatio = null, sellImbalanceRatio = null, buyImbalance = false, sellImbalance = false,
                    stackedBuy = false, stackedSell = false, isPoc = idx == 0,
                )
            }
            val worst = if (steps > displaySteps) listOf("Bar range spans $steps ticks; display capped at $displaySteps levels and volume distribution is approximate.") else emptyList()
            val bought = b.boughtVolume?.min(b.volume)
            val sold = bought?.let { b.volume.subtract(it) }
            FootprintBar(
                startMs = b.openTimeMs, endMs = b.closeTimeMs, instrument = b.instrument, timeframeLabel = "OHLCV",
                levels = levels, pocPrice = levels.firstOrNull()?.price, totalVolume = b.volume,
                bidVolume = sold ?: BigDecimal.ZERO, askVolume = bought ?: BigDecimal.ZERO, unknownVolume = if (bought == null) b.volume else BigDecimal.ZERO,
                delta = if (bought == null) BigDecimal.ZERO else bought.subtract(sold), tradeCount = 0, lastTradePrice = b.close, approximation = true,
                approximationNote = "OHLCV approximation: volume spread uniformly across bar range. Not Bid x Ask footprint; " +
                    if (bought == null) "aggressor-side fields unavailable." else "the exchange states buy and sell volume for the whole bar only.",
                settings = settings, imbalances = emptyList(), stackedImbalances = emptyList(),
                provenance = listOf(b.provenance), warnings = worst, sidesStated = bought != null, high = b.high, low = b.low,
            )
        }
        val stated = out.isNotEmpty() && out.all { it.sidesStated }
        return FootprintResult(
            mode = mode, bars = out,
            quality = if (out.isEmpty()) QuantDataQuality.UNAVAILABLE else QuantDataQuality.DEGRADED,
            approximationUsed = true,
            unavailableFields = if (stated) setOf("imbalance", "tradeCount") else setOf("bidVolume", "askVolume", "aggressorSide", "delta", "imbalance", "tradeCount"),
            warnings = listOf(if (stated) "OHLCV approximation only: not genuine footprint data. Buy and sell volume are known for whole bars; the split over prices and imbalances are unavailable."
                else "OHLCV approximation only: not genuine footprint data. Bid x Ask, delta and imbalances are unavailable."),
            inputEventCount = bars.size, acceptedEventCount = out.size, duplicateCount = 0, outOfOrderCount = 0,
            lateCount = 0, invalidCount = 0, unknownSideCount = 0, sequenceGapCount = 0, reconnectionEvents = 0,
            settings = settings, computedAtMs = asOfMs ?: (out.lastOrNull()?.endMs ?: 0L),
            trueFootprint = false, trueFootprintReason = TRUE_FOOTPRINT_APPROXIMATION,
        )
    }

    const val TRUE_FOOTPRINT_APPROXIMATION = "OHLCV_APPROXIMATION"
    const val TRUE_FOOTPRINT_NO_TRADES = "NO_ACCEPTED_TRADES"
    const val TRUE_FOOTPRINT_SYNTHETIC = "SYNTHETIC_DATA"
    const val TRUE_FOOTPRINT_INFERRED_SIDE = "INFERRED_SIDE"
    const val TRUE_FOOTPRINT_UNKNOWN_SIDE = "UNKNOWN_SIDE"
    const val TRUE_FOOTPRINT_INVALID_INTERVAL = "INVALID_INTERVAL"
}

private fun ceilToTick(value: BigDecimal, tick: BigDecimal): BigDecimal =
    value.divide(tick, 0, RoundingMode.CEILING).multiply(tick)
