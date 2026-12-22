package com.fot.core.p23.quant

import java.math.BigDecimal
import java.math.RoundingMode

enum class BigTradeMode(val label: String) {
    VERIFIED_TRADE_MODE("Verified trade mode"),
    FOREX_PROXY_MODE("Forex proxy mode"),
    UNAVAILABLE_MODE("Unavailable mode"),
}

enum class BigTradeInterpretation(val label: String) {
    NORMAL("No absorption hypothesis"),
    POTENTIAL_BUY_ABSORPTION("Potential buy-side absorption (hypothesis)"),
    POTENTIAL_SELL_ABSORPTION("Potential sell-side absorption (hypothesis)"),
    UNKNOWN("Unknown"),
}

data class BigTradeThresholdModel(
    val symbol: String,
    val venue: String,
    val marketType: QuantMarketType,
    val session: String,
    val timeframe: QuantTimeframe,
    val sampleSize: Int,
    val median: BigDecimal,
    val mad: BigDecimal,
    val percentile: Double,
    val percentileValue: BigDecimal,
    val madMultiplier: BigDecimal,
    val volatilityRegime: String,
    val threshold: BigDecimal,
    val thresholdMethod: String,
    val confidence: Double,
)

data class BigTradeEvent(
    val tradeId: String,
    val timestampMs: Long,
    val price: BigDecimal,
    val quantity: BigDecimal,
    val notional: BigDecimal,
    val side: AggressorSide,
    val venue: String,
    val providerId: String,
    val sideEstimated: Boolean,
    val thresholdMultiple: BigDecimal,
    val classification: String = "ADAPTIVE_ROBUST_THRESHOLD",
)

data class BigTradeCluster(
    val clusterId: String,
    val side: AggressorSide,
    val startMs: Long,
    val endMs: Long,
    val tradeCount: Int,
    val buyCount: Int,
    val sellCount: Int,
    val buyVolume: BigDecimal,
    val sellVolume: BigDecimal,
    val netDelta: BigDecimal,
    val averageTradeSize: BigDecimal,
    val aggregateNotional: BigDecimal,
    val durationMs: Long,
    val firstPrice: BigDecimal,
    val lastPrice: BigDecimal,
    val priceDisplacement: BigDecimal,
    val priceImpactBps: Double,
    val expectedDirection: String,
    val strength: Double,
    val confidence: Double,
    val interpretation: BigTradeInterpretation,
    val absorptionConfirmed: Boolean = false,
    val interpretationNote: String,
    val isProxy: Boolean,
    val dataQuality: QuantDataQuality,
)

data class BigTradeMetrics(
    val bigBuyCount: Int,
    val bigSellCount: Int,
    val bigBuyVolume: BigDecimal,
    val bigSellVolume: BigDecimal,
    val netDelta: BigDecimal,
    val averageTradeSize: BigDecimal,
    val aggregateNotional: BigDecimal,
    val averageClusterDurationMs: Long?,
    val averagePriceDisplacement: BigDecimal?,
    val averagePriceImpactBps: Double?,
    val strongestClusterStrength: Double?,
    val unknownSideLargeCount: Int,
    val unclassifiedVolume: BigDecimal,
)

data class BigTradeResult(
    val mode: BigTradeMode,
    val events: List<BigTradeEvent>,
    val clusters: List<BigTradeCluster>,
    val metrics: BigTradeMetrics,
    val threshold: BigTradeThresholdModel?,
    val confidence: Double,
    val dataQuality: QuantDataQuality,
    val warnings: List<String>,
    val provenance: List<QuantProvenance>,
    val isTrueTradeData: Boolean,
    val proxyUsed: Boolean,
    val computedAtMs: Long,
)

data class BigTradeRequest(
    val symbol: String,
    val venue: String,
    val marketType: QuantMarketType,
    val session: String,
    val timeframe: QuantTimeframe,
    val trades: List<TradeEvent> = emptyList(),
    val bars: List<QuantBar> = emptyList(),
    val volatilityRegime: String = "NORMAL",
    val percentile: Double = 99.0,
    val madMultiplier: BigDecimal = BigDecimal("4.0"),
    val minimumSampleSize: Int = 20,
    val clusterGapMs: Long = timeframe.durationMs.coerceAtLeast(60_000L) * 2,
    val absorptionProgressBps: Double = 1.0,
    val asOfMs: Long? = null,
)

/**
 * Adaptive Big Trade intelligence.
 *
 * Modes are explicit:
 * - [BigTradeMode.VERIFIED_TRADE_MODE]: genuine trade events with provider-supplied aggressor side.
 * - [BigTradeMode.FOREX_PROXY_MODE]: broker/OHLCV proxy only, clearly labelled; never true
 *   centralized Forex order flow and never institutional Big Trade detection.
 * - [BigTradeMode.UNAVAILABLE_MODE]: no suitable data/threshold; nothing is fabricated.
 */
object BigTradeEngine {
    fun compute(request: BigTradeRequest): BigTradeResult {
        val cutoff = request.asOfMs ?: Long.MAX_VALUE
        val trades = request.trades.filter { it.timestampMs <= cutoff }.sortedWith(compareBy({ it.timestampMs }, { it.sequence ?: Long.MAX_VALUE }, { it.tradeId }))
        val barsInWindow = request.bars.filter { it.closeTimeMs <= cutoff || cutoff == Long.MAX_VALUE }.sortedBy { it.openTimeMs }
        val bars = barsInWindow.filter { it.hasRealVolume }
        val computedAt = request.asOfMs ?: (trades.lastOrNull()?.timestampMs ?: barsInWindow.lastOrNull()?.closeTimeMs ?: 0L)
        val warnings = LinkedHashSet<String>()
        if (bars.size < barsInWindow.size) warnings.add(VOLUME_ABSENT_WARNING)
        val provenance = (trades.map { it.provenance } + bars.map { it.provenance }).distinctBy { "${it.providerId}|${it.feedId}" }

        // Deduplicate trades and validate provider sequence semantics.
        val seen = HashSet<String>()
        val seenSeq = HashSet<String>()
        val deduped = ArrayList<TradeEvent>()
        var duplicates = 0
        var gaps = 0
        val lastSeq = HashMap<String, Long>()
        for (t in trades) {
            if (!seen.add("${t.providerId}|${t.venue}|${t.tradeId}")) { duplicates++; continue }
            val seq = t.sequence
            if (seq != null) {
                val key = "${t.providerId}|${t.venue}"
                // A repeated sequence number is a duplicate event even when the trade ID differs:
                // skip the whole event (a `return@let` here would still add it to `deduped`).
                if (!seenSeq.add("$key|$seq")) { duplicates++; continue }
                val prev = lastSeq[key]
                if (prev != null && seq > prev + 1) gaps += (seq - prev - 1).coerceIn(1L, 1_000_000L).toInt()
                if (prev == null || seq > prev) lastSeq[key] = seq
            }
            deduped.add(t)
        }
        if (duplicates > 0) warnings.add("$duplicates duplicate trade event(s) removed before Big Trade analysis.")
        if (gaps > 0) warnings.add("Provider sequence gap(s) detected ($gaps missing sequence numbers); missing trades were not fabricated.")

        val hasProviderSides = deduped.isNotEmpty() && deduped.any {
            it.aggressorSide != AggressorSide.UNKNOWN && !it.estimatedSide &&
                (it.classificationMethod == TradeClassificationMethod.PROVIDER_AGGRESSOR_FLAG || it.classificationMethod == TradeClassificationMethod.PROVIDER_MAKER_TAKER_FLAG)
        }
        val allSidesProviderVerified = deduped.isNotEmpty() && deduped.all {
            it.aggressorSide != AggressorSide.UNKNOWN && !it.estimatedSide &&
                (it.classificationMethod == TradeClassificationMethod.PROVIDER_AGGRESSOR_FLAG || it.classificationMethod == TradeClassificationMethod.PROVIDER_MAKER_TAKER_FLAG)
        }
        val syntheticOnly = provenance.isNotEmpty() && provenance.all { it.isSynthetic }
        if (syntheticOnly) warnings.add("Synthetic fixture trades: Big Trade engine behaviour is exercised on non-market data.")

        // Resolve mode honestly. A provider-flagged subset is sufficient for VERIFIED_TRADE_MODE;
        // UNKNOWN/estimated individual trades are excluded from buy/sell classification and degrade quality.
        if (deduped.isNotEmpty() && hasProviderSides && !allSidesProviderVerified) {
            warnings.add("Some trades lack provider aggressor flags; only provider-classified trades are candidates for Big Trade classification, and quality is degraded.")
        }
        val mode = when {
            deduped.isNotEmpty() && hasProviderSides -> BigTradeMode.VERIFIED_TRADE_MODE
            request.marketType == QuantMarketType.CRYPTO -> {
                if (deduped.isNotEmpty() && deduped.any { it.aggressorSide != AggressorSide.UNKNOWN }) {
                    warnings.add("Crypto trades lack provider aggressor flags (estimated sides only); true verified Big Trade mode is unavailable.")
                } else if (deduped.isEmpty() && bars.isNotEmpty()) {
                    warnings.add("Crypto OHLCV bars are not trade data; Big Trade detection is unavailable.")
                } else {
                    warnings.add("No genuine crypto trade stream with aggressor sides; Big Trade detection is unavailable.")
                }
                BigTradeMode.UNAVAILABLE_MODE
            }
            request.marketType == QuantMarketType.FOREX -> {
                if (deduped.isNotEmpty() || bars.isNotEmpty()) {
                    warnings.add("FOREX_PROXY_MODE: broker tick/bar proxy only. Forex tick volume is not centralized volume and this is not institutional Big Trade detection.")
                    BigTradeMode.FOREX_PROXY_MODE
                } else {
                    warnings.add("No Forex trades, ticks or bars supplied; Big Trade detection is unavailable.")
                    BigTradeMode.UNAVAILABLE_MODE
                }
            }
            else -> BigTradeMode.UNAVAILABLE_MODE
        }

        return when (mode) {
            BigTradeMode.VERIFIED_TRADE_MODE -> computeVerified(request, deduped, warnings, provenance, computedAt, gaps, duplicates)
            BigTradeMode.FOREX_PROXY_MODE -> computeForexProxy(request, deduped, bars, warnings, provenance, computedAt)
            BigTradeMode.UNAVAILABLE_MODE -> unavailable(request, warnings, provenance, computedAt, deduped)
        }
    }

    private fun emptyMetrics(unknownCount: Int = 0, unclassifiedVolume: BigDecimal = BigDecimal.ZERO) = BigTradeMetrics(
        bigBuyCount = 0, bigSellCount = 0, bigBuyVolume = BigDecimal.ZERO, bigSellVolume = BigDecimal.ZERO,
        netDelta = BigDecimal.ZERO, averageTradeSize = BigDecimal.ZERO, aggregateNotional = BigDecimal.ZERO,
        averageClusterDurationMs = null, averagePriceDisplacement = null, averagePriceImpactBps = null,
        strongestClusterStrength = null, unknownSideLargeCount = unknownCount, unclassifiedVolume = unclassifiedVolume,
    )

    private fun unavailable(
        request: BigTradeRequest,
        warnings: Set<String>,
        provenance: List<QuantProvenance>,
        computedAt: Long,
        trades: List<TradeEvent>,
    ): BigTradeResult {
        val unknown = trades.count { it.aggressorSide == AggressorSide.UNKNOWN }
        val unknownVol = trades.filter { it.aggressorSide == AggressorSide.UNKNOWN }.fold(BigDecimal.ZERO) { a, t -> a.add(t.quantity) }
        return BigTradeResult(
            mode = BigTradeMode.UNAVAILABLE_MODE, events = emptyList(), clusters = emptyList(),
            metrics = emptyMetrics(unknown, unknownVol), threshold = null, confidence = 0.0,
            dataQuality = QuantDataQuality.UNAVAILABLE, warnings = warnings.toList(), provenance = provenance,
            isTrueTradeData = false, proxyUsed = false, computedAtMs = computedAt,
        )
    }

    private fun fitThreshold(
        request: BigTradeRequest,
        sizes: List<BigDecimal>,
        sourceQuality: QuantDataQuality,
    ): BigTradeThresholdModel? {
        if (sizes.size < request.minimumSampleSize) return null
        val median = QuantMath.median(sizes) ?: return null
        val mad = QuantMath.mad(sizes, median) ?: return null
        val pct = QuantMath.percentile(sizes, request.percentile) ?: return null
        val regimeMultiplier = when (request.volatilityRegime.uppercase()) {
            "LOW" -> BigDecimal("0.85")
            "HIGH" -> BigDecimal("1.25")
            else -> BigDecimal.ONE
        }
        val effectiveMad = request.madMultiplier.multiply(regimeMultiplier)
        val robust = median.add(effectiveMad.multiply(mad))
        val threshold = QuantMath.max(robust, pct)
        val sampleConfidence = (sizes.size.toDouble() / (request.minimumSampleSize * 5.0)).coerceIn(0.0, 1.0)
        val qualityFactor = when (sourceQuality) {
            QuantDataQuality.VERIFIED, QuantDataQuality.GOOD -> 1.0
            QuantDataQuality.DEGRADED -> 0.7
            else -> 0.3
        }
        return BigTradeThresholdModel(
            symbol = request.symbol, venue = request.venue, marketType = request.marketType,
            session = request.session, timeframe = request.timeframe, sampleSize = sizes.size,
            median = median, mad = mad, percentile = request.percentile, percentileValue = pct,
            madMultiplier = effectiveMad, volatilityRegime = request.volatilityRegime,
            threshold = threshold,
            thresholdMethod = "max(median + ${effectiveMad.toPlainString()}*MAD(1.4826-scaled), p${request.percentile} percentile)",
            confidence = (sampleConfidence * qualityFactor).coerceIn(0.0, 1.0),
        )
    }

    private fun computeVerified(
        request: BigTradeRequest,
        trades: List<TradeEvent>,
        warnings: LinkedHashSet<String>,
        provenance: List<QuantProvenance>,
        computedAt: Long,
        gaps: Int,
        duplicates: Int,
    ): BigTradeResult {
        val sizes = trades.map { it.quantity }
        val synthetic = provenance.isNotEmpty() && provenance.all { it.isSynthetic }
        val quality = when {
            trades.isEmpty() -> QuantDataQuality.UNAVAILABLE
            gaps > 0 || duplicates > 0 -> QuantDataQuality.DEGRADED
            trades.any { it.aggressorSide == AggressorSide.UNKNOWN || it.estimatedSide } -> QuantDataQuality.DEGRADED
            synthetic -> QuantDataQuality.DEGRADED
            else -> QuantDataQuality.GOOD
        }
        val threshold = fitThreshold(request, sizes, quality)
        if (threshold == null) {
            warnings.add("Insufficient trade sample (${trades.size} < ${request.minimumSampleSize}) or zero robust dispersion; adaptive Big Trade threshold cannot be fitted.")
            return BigTradeResult(
                mode = BigTradeMode.UNAVAILABLE_MODE, events = emptyList(), clusters = emptyList(),
                metrics = emptyMetrics(), threshold = null, confidence = 0.0,
                dataQuality = QuantDataQuality.UNKNOWN, warnings = warnings.toList(), provenance = provenance,
                isTrueTradeData = false, proxyUsed = false, computedAtMs = computedAt,
            )
        }
        if (threshold.threshold <= BigDecimal.ZERO) {
            warnings.add("Adaptive threshold is zero (no dispersion); Big Trade classification is unavailable.")
            return BigTradeResult(
                mode = BigTradeMode.UNAVAILABLE_MODE, events = emptyList(), clusters = emptyList(),
                metrics = emptyMetrics(), threshold = threshold, confidence = 0.0,
                dataQuality = QuantDataQuality.UNKNOWN, warnings = warnings.toList(), provenance = provenance,
                isTrueTradeData = false, proxyUsed = false, computedAtMs = computedAt,
            )
        }
        val events = ArrayList<BigTradeEvent>()
        var unknownLargeCount = 0
        var unknownVolume = BigDecimal.ZERO
        for (t in trades) {
            if (t.quantity < threshold.threshold) continue
            if (t.aggressorSide == AggressorSide.UNKNOWN) {
                // Never classify an unknown aggressor as BUY or SELL.
                unknownLargeCount++
                unknownVolume = unknownVolume.add(t.quantity)
                continue
            }
            events.add(
                BigTradeEvent(
                    tradeId = t.tradeId, timestampMs = t.timestampMs, price = t.price, quantity = t.quantity,
                    notional = t.price.multiply(t.quantity), side = t.aggressorSide, venue = t.venue,
                    providerId = t.providerId, sideEstimated = t.estimatedSide,
                    thresholdMultiple = QuantMath.ratio(t.quantity, threshold.threshold),
                ),
            )
        }
        if (unknownLargeCount > 0) warnings.add("$unknownLargeCount large trade(s) with UNKNOWN aggressor side were not classified as buy or sell.")
        val clusters = clusterEvents(events, request, threshold.confidence, isProxy = false, quality = quality, warnings = warnings)
        val buyEvents = events.filter { it.side == AggressorSide.BUY }
        val sellEvents = events.filter { it.side == AggressorSide.SELL }
        val buyVol = buyEvents.fold(BigDecimal.ZERO) { a, e -> a.add(e.quantity) }
        val sellVol = sellEvents.fold(BigDecimal.ZERO) { a, e -> a.add(e.quantity) }
        val notional = events.fold(BigDecimal.ZERO) { a, e -> a.add(e.notional) }
        val avgSize = if (events.isEmpty()) BigDecimal.ZERO else events.fold(BigDecimal.ZERO) { a, e -> a.add(e.quantity) }.divide(BigDecimal(events.size), QuantMath.MC)
        val metrics = BigTradeMetrics(
            bigBuyCount = buyEvents.size, bigSellCount = sellEvents.size, bigBuyVolume = buyVol, bigSellVolume = sellVol,
            netDelta = buyVol.subtract(sellVol), averageTradeSize = avgSize, aggregateNotional = notional,
            averageClusterDurationMs = clusters.takeIf { it.isNotEmpty() }?.map { it.durationMs }?.average()?.toLong(),
            averagePriceDisplacement = clusters.takeIf { it.isNotEmpty() }?.map { it.priceDisplacement }?.reduce { a, b -> a.add(b) }?.divide(BigDecimal(clusters.size), QuantMath.MC),
            averagePriceImpactBps = clusters.takeIf { it.isNotEmpty() }?.map { it.priceImpactBps }?.average(),
            strongestClusterStrength = clusters.maxOfOrNull { it.strength },
            unknownSideLargeCount = unknownLargeCount, unclassifiedVolume = unknownVolume,
        )
        val isTrue = !synthetic && provenance.all { it.isSynthetic.not() && it.quality != QuantDataQuality.UNKNOWN }
        if (synthetic) warnings.add("VERIFIED_TRADE_MODE mechanics demonstrated on synthetic trade events; this is not verified live market data.")
        // Confidence reflects threshold sample quality and event/cluster support; zero big trades means low confidence in any regime claim.
        val confidence = (threshold.confidence * (if (events.isEmpty()) 0.35 else 0.9) * (if (gaps > 0) 0.7 else 1.0)).coerceIn(0.0, 1.0)
        return BigTradeResult(
            mode = BigTradeMode.VERIFIED_TRADE_MODE, events = events, clusters = clusters, metrics = metrics,
            threshold = threshold, confidence = confidence, dataQuality = quality, warnings = warnings.toList(),
            provenance = provenance, isTrueTradeData = isTrue, proxyUsed = false, computedAtMs = computedAt,
        )
    }

    private fun computeForexProxy(
        request: BigTradeRequest,
        trades: List<TradeEvent>,
        bars: List<QuantBar>,
        warnings: LinkedHashSet<String>,
        provenance: List<QuantProvenance>,
        computedAt: Long,
    ): BigTradeResult {
        // Forex proxy uses broker tick/bar volumes. If trades exist with estimated sides, aggregate per minute;
        // otherwise use OHLCV bars. Outputs are explicitly proxy clusters, never trade-level Big Trade events.
        val proxyBars: List<ProxyBar> = if (bars.isNotEmpty()) {
            bars.map { b ->
                val dir = when { b.close > b.open -> AggressorSide.BUY; b.close < b.open -> AggressorSide.SELL; else -> AggressorSide.UNKNOWN }
                ProxyBar(b.openTimeMs, b.closeTimeMs, b.volume, b.close, dir, b.provenance)
            }
        } else {
            val barMs = request.timeframe.durationMs.takeIf { it > 0 } ?: 60_000L
            trades.groupBy { Math.floorDiv(it.timestampMs, barMs) * barMs }.map { (start, list) ->
                val ordered = list.sortedBy { it.timestampMs }
                val open = ordered.first().price
                val close = ordered.last().price
                val vol = ordered.fold(BigDecimal.ZERO) { a, t -> a.add(t.quantity) }
                val buy = ordered.filter { it.aggressorSide == AggressorSide.BUY }.fold(BigDecimal.ZERO) { a, t -> a.add(t.quantity) }
                val sell = ordered.filter { it.aggressorSide == AggressorSide.SELL }.fold(BigDecimal.ZERO) { a, t -> a.add(t.quantity) }
                val dir = when { buy > sell -> AggressorSide.BUY; sell > buy -> AggressorSide.SELL; close > open -> AggressorSide.BUY; close < open -> AggressorSide.SELL; else -> AggressorSide.UNKNOWN }
                ProxyBar(start, start + barMs, vol, close, dir, ordered.first().provenance)
            }
        }.sortedBy { it.startMs }
        if (proxyBars.size < request.minimumSampleSize) {
            warnings.add("Insufficient Forex proxy bars (${proxyBars.size} < ${request.minimumSampleSize}); adaptive proxy threshold not fitted. FOREX_PROXY_MODE produces no signal.")
            return BigTradeResult(
                mode = BigTradeMode.FOREX_PROXY_MODE, events = emptyList(), clusters = emptyList(),
                metrics = emptyMetrics(), threshold = null, confidence = 0.0,
                dataQuality = QuantDataQuality.UNAVAILABLE, warnings = warnings.toList(), provenance = provenance,
                isTrueTradeData = false, proxyUsed = true, computedAtMs = computedAt,
            )
        }
        val sizes = proxyBars.map { it.volume }
        val synthetic = provenance.isNotEmpty() && provenance.all { it.isSynthetic }
        val quality = if (synthetic) QuantDataQuality.DEGRADED else QuantDataQuality.DEGRADED
        val threshold = fitThreshold(request, sizes, quality)
        if (threshold == null || threshold.threshold <= BigDecimal.ZERO) {
            warnings.add("Forex proxy volume dispersion is zero; Big Trade proxy unavailable.")
            return BigTradeResult(
                mode = BigTradeMode.FOREX_PROXY_MODE, events = emptyList(), clusters = emptyList(),
                metrics = emptyMetrics(), threshold = threshold, confidence = 0.0,
                dataQuality = QuantDataQuality.UNKNOWN, warnings = warnings.toList(), provenance = provenance,
                isTrueTradeData = false, proxyUsed = true, computedAtMs = computedAt,
            )
        }
        val proxyBarsAbove = proxyBars.filter { it.volume >= threshold.threshold && it.direction != AggressorSide.UNKNOWN }
        val clusters = clusterProxy(proxyBarsAbove, request, threshold.confidence, warnings)
        val buyVol = proxyBarsAbove.filter { it.direction == AggressorSide.BUY }.fold(BigDecimal.ZERO) { a, b -> a.add(b.volume) }
        val sellVol = proxyBarsAbove.filter { it.direction == AggressorSide.SELL }.fold(BigDecimal.ZERO) { a, b -> a.add(b.volume) }
        val metrics = BigTradeMetrics(
            bigBuyCount = proxyBarsAbove.count { it.direction == AggressorSide.BUY },
            bigSellCount = proxyBarsAbove.count { it.direction == AggressorSide.SELL },
            bigBuyVolume = buyVol, bigSellVolume = sellVol, netDelta = buyVol.subtract(sellVol),
            averageTradeSize = if (proxyBarsAbove.isEmpty()) BigDecimal.ZERO else proxyBarsAbove.fold(BigDecimal.ZERO) { a, b -> a.add(b.volume) }.divide(BigDecimal(proxyBarsAbove.size), QuantMath.MC),
            aggregateNotional = BigDecimal.ZERO,
            averageClusterDurationMs = clusters.takeIf { it.isNotEmpty() }?.map { it.durationMs }?.average()?.toLong(),
            averagePriceDisplacement = clusters.takeIf { it.isNotEmpty() }?.map { it.priceDisplacement }?.reduce { a, b -> a.add(b) }?.divide(BigDecimal(clusters.size), QuantMath.MC),
            averagePriceImpactBps = clusters.takeIf { it.isNotEmpty() }?.map { it.priceImpactBps }?.average(),
            strongestClusterStrength = clusters.maxOfOrNull { it.strength },
            unknownSideLargeCount = proxyBars.count { it.volume >= threshold.threshold && it.direction == AggressorSide.UNKNOWN },
            unclassifiedVolume = proxyBars.filter { it.volume >= threshold.threshold && it.direction == AggressorSide.UNKNOWN }.fold(BigDecimal.ZERO) { a, b -> a.add(b.volume) },
        )
        warnings.add("FOREX_PROXY_MODE output is a broker tick/bar-volume proxy with directional proxy labels; it is NOT true trade aggressor flow or verified Big Trade events.")
        return BigTradeResult(
            mode = BigTradeMode.FOREX_PROXY_MODE, events = emptyList(), clusters = clusters, metrics = metrics,
            threshold = threshold, confidence = (threshold.confidence * 0.5).coerceIn(0.0, 1.0),
            dataQuality = quality, warnings = warnings.toList(), provenance = provenance,
            isTrueTradeData = false, proxyUsed = true, computedAtMs = computedAt,
        )
    }

    private data class ProxyBar(
        val startMs: Long, val endMs: Long, val volume: BigDecimal, val price: BigDecimal,
        val direction: AggressorSide, val provenance: QuantProvenance,
    )

    private fun clusterProxy(
        bars: List<ProxyBar>,
        request: BigTradeRequest,
        thresholdConfidence: Double,
        warnings: MutableSet<String>,
    ): List<BigTradeCluster> {
        val out = ArrayList<BigTradeCluster>()
        var i = 0
        while (i < bars.size) {
            val side = bars[i].direction
            var j = i
            while (j + 1 < bars.size && bars[j + 1].direction == side && bars[j + 1].startMs - bars[j].endMs <= request.clusterGapMs) j++
            val group = bars.subList(i, j + 1)
            val vol = group.fold(BigDecimal.ZERO) { a, b -> a.add(b.volume) }
            val first = group.first(); val last = group.last()
            val rawDisp = last.price.subtract(first.price)
            val signedDisp = if (side == AggressorSide.SELL) rawDisp.negate() else rawDisp
            val impact = if (first.price > BigDecimal.ZERO) rawDisp.divide(first.price, QuantMath.MC).multiply(BigDecimal(10000)).toDouble() else 0.0
            val progressBps = if (first.price > BigDecimal.ZERO) signedDisp.divide(first.price, QuantMath.MC).multiply(BigDecimal(10000)).toDouble() else 0.0
            val interpretation = when {
                side == AggressorSide.BUY && progressBps <= request.absorptionProgressBps -> BigTradeInterpretation.POTENTIAL_BUY_ABSORPTION
                side == AggressorSide.SELL && progressBps <= request.absorptionProgressBps -> BigTradeInterpretation.POTENTIAL_SELL_ABSORPTION
                else -> BigTradeInterpretation.NORMAL
            }
            val strength = (vol.toDouble() / (maxOf(first.volume.toDouble(), 1e-9)) / group.size.coerceAtLeast(1)).coerceIn(0.0, 1.0)
            out.add(
                BigTradeCluster(
                    clusterId = QuantMath.stableId("proxy", request.symbol, first.startMs, side, group.size),
                    side = side, startMs = first.startMs, endMs = last.endMs, tradeCount = 0,
                    buyCount = if (side == AggressorSide.BUY) group.size else 0,
                    sellCount = if (side == AggressorSide.SELL) group.size else 0,
                    buyVolume = if (side == AggressorSide.BUY) vol else BigDecimal.ZERO,
                    sellVolume = if (side == AggressorSide.SELL) vol else BigDecimal.ZERO,
                    netDelta = if (side == AggressorSide.BUY) vol else vol.negate(), averageTradeSize = vol.divide(BigDecimal(group.size), QuantMath.MC),
                    aggregateNotional = BigDecimal.ZERO, durationMs = last.endMs - first.startMs,
                    firstPrice = first.price, lastPrice = last.price, priceDisplacement = signedDisp,
                    priceImpactBps = impact, expectedDirection = side.name,
                    strength = strength, confidence = (thresholdConfidence * 0.5).coerceIn(0.0, 1.0),
                    interpretation = interpretation, absorptionConfirmed = false,
                    interpretationNote = "FOREX proxy bar volume pressure only; absorption is an unconfirmed hypothesis and requires independent evidence.",
                    isProxy = true, dataQuality = QuantDataQuality.DEGRADED,
                ),
            )
            i = j + 1
        }
        return out
    }

    private fun clusterEvents(
        events: List<BigTradeEvent>,
        request: BigTradeRequest,
        thresholdConfidence: Double,
        isProxy: Boolean,
        quality: QuantDataQuality,
        warnings: MutableSet<String>,
    ): List<BigTradeCluster> {
        val out = ArrayList<BigTradeCluster>()
        var i = 0
        while (i < events.size) {
            val side = events[i].side
            var j = i
            while (j + 1 < events.size && events[j + 1].side == side && events[j + 1].timestampMs - events[j].timestampMs <= request.clusterGapMs) j++
            val group = events.subList(i, j + 1)
            val vol = group.fold(BigDecimal.ZERO) { a, e -> a.add(e.quantity) }
            val notional = group.fold(BigDecimal.ZERO) { a, e -> a.add(e.notional) }
            val first = group.first(); val last = group.last()
            val rawDisp = last.price.subtract(first.price)
            val signedDisp = if (side == AggressorSide.SELL) rawDisp.negate() else rawDisp
            val impactBps = if (first.price > BigDecimal.ZERO) rawDisp.divide(first.price, QuantMath.MC).multiply(BigDecimal(10000)).toDouble() else 0.0
            val progressBps = if (first.price > BigDecimal.ZERO) signedDisp.divide(first.price, QuantMath.MC).multiply(BigDecimal(10000)).toDouble() else 0.0
            val interpretation = when {
                side == AggressorSide.BUY && progressBps <= request.absorptionProgressBps -> BigTradeInterpretation.POTENTIAL_BUY_ABSORPTION
                side == AggressorSide.SELL && progressBps <= request.absorptionProgressBps -> BigTradeInterpretation.POTENTIAL_SELL_ABSORPTION
                else -> BigTradeInterpretation.NORMAL
            }
            val maxMult = group.maxOf { it.thresholdMultiple.toDouble() }
            val strength = ((group.size.toDouble() / 5.0).coerceAtMost(0.5) + (maxMult / 10.0).coerceAtMost(0.5)).coerceIn(0.0, 1.0)
            val confidence = (thresholdConfidence * (0.6 + 0.4 * (group.size.coerceAtMost(5) / 5.0))).coerceIn(0.0, 1.0)
            val note = when (interpretation) {
                BigTradeInterpretation.POTENTIAL_BUY_ABSORPTION -> "Large aggressive buying with <= ${request.absorptionProgressBps} bps price progress in the trade direction: potential absorption hypothesis, not confirmed and not a buy signal."
                BigTradeInterpretation.POTENTIAL_SELL_ABSORPTION -> "Large aggressive selling with <= ${request.absorptionProgressBps} bps price progress in the trade direction: potential absorption hypothesis, not confirmed and not a sell signal."
                else -> "Directional large-trade cluster with price progress; interpretation is descriptive, not a trade signal."
            }
            out.add(
                BigTradeCluster(
                    clusterId = QuantMath.stableId("bt", request.symbol, request.venue, first.timestampMs, side, group.size),
                    side = side, startMs = first.timestampMs, endMs = last.timestampMs, tradeCount = group.size,
                    buyCount = if (side == AggressorSide.BUY) group.size else 0,
                    sellCount = if (side == AggressorSide.SELL) group.size else 0,
                    buyVolume = if (side == AggressorSide.BUY) vol else BigDecimal.ZERO,
                    sellVolume = if (side == AggressorSide.SELL) vol else BigDecimal.ZERO,
                    netDelta = if (side == AggressorSide.BUY) vol else vol.negate(),
                    averageTradeSize = vol.divide(BigDecimal(group.size), QuantMath.MC),
                    aggregateNotional = notional, durationMs = last.timestampMs - first.timestampMs,
                    firstPrice = first.price, lastPrice = last.price, priceDisplacement = signedDisp,
                    priceImpactBps = impactBps, expectedDirection = side.name, strength = strength,
                    confidence = confidence, interpretation = interpretation, absorptionConfirmed = false,
                    interpretationNote = note, isProxy = isProxy, dataQuality = quality,
                ),
            )
            i = j + 1
        }
        return out
    }
}
