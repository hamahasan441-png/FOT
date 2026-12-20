package com.fot.core.p23.quant

import java.math.BigDecimal

data class PerformanceMeasurement(
    val name: String,
    val operations: Int,
    val elapsedMs: Double,
    val operationsPerSecond: Double,
    val note: String,
    val measuredOn: String = "JVM synthetic benchmark (not device/emulator)",
)

data class InstitutionalPerformanceReport(
    val measurements: List<PerformanceMeasurement>,
    val footprintEventsProcessed: Int,
    val incrementalUpdates: Int,
    val boundedStructures: List<String>,
    val optimizationNotes: List<String>,
    val disclaimer: String,
)

/**
 * Bounded synthetic benchmark of the institutional engines. Results are measured at runtime on
 * the current JVM only; they are not Android device frame-time or live-feed latency evidence.
 */
object InstitutionalPerformanceProbe {
    fun run(
        eventCount: Int = 20_000,
        incrementalSteps: Int = 300,
        candleCount: Int = 300,
    ): InstitutionalPerformanceReport {
        require(eventCount in 100..200_000) { "eventCount must be in 100..200000" }
        require(incrementalSteps in 10..5_000)
        require(candleCount in 60..2_000)

        val tick = BigDecimal("0.5")
        val start = 1_797_292_800_000L
        val provenance = QuantProvenance(
            providerId = "probe", venue = "probe-exchange", feedId = "synthetic-probe",
            sourceKind = SourceKind.SYNTHETIC_FIXTURE, isSynthetic = true, volumeSemantics = VolumeSemantics.SYNTHETIC_VOLUME,
            capturedAtMs = start, quality = QuantDataQuality.DEGRADED, licenseLabel = "Synthetic benchmark data",
            notes = listOf("Generated in-memory for performance measurement only."),
        )
        val basePrice = 100.0
        val events = ArrayList<TradeEvent>(eventCount)
        for (i in 0 until eventCount) {
            val step = (Math.sin(i / 37.0) * 40).toInt() + ((i * 7) % 11) - 5
            val price = BigDecimal.valueOf((basePrice + step * 0.5)).setScale(2, java.math.RoundingMode.HALF_UP).max(tick)
            // Ensure exact tick alignment (base 100.0 / 0.5 grid).
            val aligned = QuantMath.quantize(price, tick)
            val sideIndex = i % 20
            val side = when { sideIndex < 9 -> AggressorSide.BUY; sideIndex < 18 -> AggressorSide.SELL; else -> AggressorSide.UNKNOWN }
            val qty = BigDecimal.valueOf(0.1 + ((i * 13) % 50) / 10.0)
            events.add(
                TradeEvent(
                    tradeId = "probe-$i", sequence = i.toLong() + 1, timestampMs = start + i * 25L,
                    price = aligned, quantity = qty, instrument = "PROBEUSD", venue = "probe-exchange", providerId = "probe",
                    aggressorSide = side,
                    classificationMethod = if (side == AggressorSide.UNKNOWN) TradeClassificationMethod.UNKNOWN else TradeClassificationMethod.PROVIDER_AGGRESSOR_FLAG,
                    estimatedSide = false, provenance = provenance,
                ),
            )
        }
        val settings = FootprintSettingsLibrary.forMarket(QuantMarketType.CRYPTO, tick)
        val t0 = System.nanoTime()
        val footprint = FootprintEngine.compute(events, settings, QuantTimeframe.M1, FootprintMode.COMBINED, asOfMs = start + eventCount * 25L)
        val footprintMs = (System.nanoTime() - t0) / 1_000_000.0

        val t1 = System.nanoTime()
        val orderFlow = OrderFlowAnalytics.analyze(footprint, OrderFlowConfig())
        val flowMs = (System.nanoTime() - t1) / 1_000_000.0

        val t2 = System.nanoTime()
        val bigTrade = BigTradeEngine.compute(
            BigTradeRequest(
                symbol = "PROBEUSD", venue = "probe-exchange", marketType = QuantMarketType.CRYPTO,
                session = "probe", timeframe = QuantTimeframe.M1, trades = events, asOfMs = start + eventCount * 25L,
            ),
        )
        val bigTradeMs = (System.nanoTime() - t2) / 1_000_000.0

        // Incremental profile updates: maintain bounded buckets with one new bar per step.
        val bars = ArrayList<QuantBar>(candleCount)
        for (i in 0 until candleCount) {
            val open = basePrice + Math.sin(i / 8.0) * 2.0
            val close = open + Math.sin(i / 3.0) * 0.4
            bars.add(
                QuantBar(
                    openTimeMs = start + i * 60_000L, closeTimeMs = start + (i + 1) * 60_000L,
                    open = BigDecimal.valueOf(open).setScale(3, java.math.RoundingMode.HALF_UP),
                    high = BigDecimal.valueOf(maxOf(open, close) + 0.3).setScale(3, java.math.RoundingMode.HALF_UP),
                    low = BigDecimal.valueOf(minOf(open, close) - 0.3).setScale(3, java.math.RoundingMode.HALF_UP),
                    close = BigDecimal.valueOf(close).setScale(3, java.math.RoundingMode.HALF_UP),
                    volume = BigDecimal.valueOf(100.0 + (i % 17) * 4.5), instrument = "PROBEUSD", provenance = provenance,
                ),
            )
        }
        val acc = IncrementalProfileAccumulator(
            ProfileConfig(valueAreaPct = 70.0, bucketTicks = 1, distribution = VolumeDistributionMethod.OHLCV_UNIFORM_RANGE),
            tick = BigDecimal("0.001"),
        )
        val t3 = System.nanoTime()
        var updates = 0
        for (step in 0 until incrementalSteps) {
            acc.addBar(bars[step % bars.size])
            acc.snapshot()
            updates++
        }
        val incrementalMs = (System.nanoTime() - t3) / 1_000_000.0

        val measurements = listOf(
            PerformanceMeasurement(
                "Footprint aggregation", footprint.acceptedEventCount, footprintMs,
                footprint.acceptedEventCount / (footprintMs / 1000.0).coerceAtLeast(1e-9),
                "Processed ${eventCount} synthetic events into ${footprint.bars.size} bars; 2 unknown-side buckets tested, duplicates rejected.",
            ),
            PerformanceMeasurement(
                "Order-flow analytics", footprint.bars.size, flowMs,
                footprint.bars.size / (flowMs / 1000.0).coerceAtLeast(1e-9),
                "Delta, CVD, absorption hypotheses, sweeps and impact over footprint bars; bounded windows.",
            ),
            PerformanceMeasurement(
                "Big Trade adaptive threshold + clustering", events.size, bigTradeMs,
                events.size / (bigTradeMs / 1000.0).coerceAtLeast(1e-9),
                "Median/MAD/percentile threshold fit, dedupe and sequence validation, trade clustering.",
            ),
            PerformanceMeasurement(
                "Incremental profile update + snapshot", updates, incrementalMs,
                updates / (incrementalMs / 1000.0).coerceAtLeast(1e-9),
                "Adds one bar to bounded buckets and recomputes POC/value area from bucket totals; no full-history rescan.",
            ),
        )
        return InstitutionalPerformanceReport(
            measurements = measurements,
            footprintEventsProcessed = footprint.acceptedEventCount,
            incrementalUpdates = updates,
            boundedStructures = listOf(
                "Footprint dedupe sets bounded by input batch; per-bar levels capped at maxLevelsPerBar (80 default), excess volume retained in bar totals.",
                "Profile buckets bounded by maxBuckets (480 default) at snapshot; value area computed from aggregate buckets.",
                "Time & Sales feed bounded (2,000 rows displayed, 5,000 paused buffer), DOM levels capped (12 default), heatmap frames capped (500 default).",
                "Adaptive selection audit log bounded to last 80 entries; replay/backtest signal window capped at last 240 bars.",
                "Order-flow rolling windows and heatmap changes bounded by configured frames/levels.",
            ),
            optimizationNotes = listOf(
                "Profile POC/value area/incremental snapshot computed from bucket totals rather than rescanning all bars on every tick.",
                "Footprint groups events once per bar and computes imbalance passes linearly over sorted price levels.",
                "Big Trade threshold fit uses sorted median/MAD/percentile once per request; clustering is a single linear pass.",
                "Order-flow indicators use one pass over footprint bars with rolling sums; ATR uses bounded trailing windows.",
            ),
            disclaimer = "Measured at JVM runtime in this environment using synthetic data. Not device, emulator, live-feed or release-build performance evidence.",
        )
    }
}

/**
 * Incremental Volume Profile accumulator: bars are added once; snapshot recomputes POC/value
 * area from bounded aggregate buckets (O(B)) rather than re-reading the whole bar history.
 */
class IncrementalProfileAccumulator(
    private val config: ProfileConfig,
    private val tick: BigDecimal,
    private val maxBucketCount: Int = config.maxBuckets,
) {
    private val buckets = java.util.TreeMap<BigDecimal, MutableBucket>()
    private var barCount = 0
    private var totalVolume = BigDecimal.ZERO
    private var sessionHigh: BigDecimal? = null
    private var sessionLow: BigDecimal? = null

    private data class MutableBucket(var volume: BigDecimal = BigDecimal.ZERO, var count: Int = 0)

    fun addBar(bar: QuantBar) {
        val width = tick.multiply(BigDecimal(config.bucketTicks))
        val lowTick = QuantMath.floorToTick(bar.low, width)
        val highTick = QuantMath.floorToTick(bar.high, width)
        val steps = highTick.subtract(lowTick).divide(width, 0, java.math.RoundingMode.HALF_UP).toInt().coerceAtLeast(0)
        val capped = steps.coerceAtMost(config.maxTicksPerBar - 1)
        val per = if (capped + 1 > 0) bar.volume.divide(BigDecimal(capped + 1), QuantMath.MC) else BigDecimal.ZERO
        for (i in 0..capped) {
            val key = lowTick.add(width.multiply(BigDecimal(i)))
            if (buckets.size >= maxBucketCount && !buckets.containsKey(key)) {
                // Bounded structure: fold overflow into nearest existing edge bucket instead of growing unbounded.
                val nearest = buckets.floorKey(key) ?: buckets.ceilingKey(key)
                if (nearest != null) {
                    val b = buckets.getValue(nearest)
                    b.volume = b.volume.add(per); b.count++
                }
            } else {
                val b = buckets.getOrPut(key) { MutableBucket() }
                b.volume = b.volume.add(per); b.count++
            }
        }
        totalVolume = totalVolume.add(bar.volume)
        sessionHigh = sessionHigh?.let { maxOf(it, bar.high) } ?: bar.high
        sessionLow = sessionLow?.let { minOf(it, bar.low) } ?: bar.low
        barCount++
    }

    fun bucketCount(): Int = buckets.size

    /** V5 H03: an independent deep copy (replay checkpoints). Bounded by [maxBucketCount]. */
    fun copy(): IncrementalProfileAccumulator = IncrementalProfileAccumulator(config, tick, maxBucketCount).also { c ->
        buckets.forEach { (k, b) -> c.buckets[k] = MutableBucket(b.volume, b.count) }
        c.barCount = barCount
        c.totalVolume = totalVolume
        c.sessionHigh = sessionHigh
        c.sessionLow = sessionLow
    }

    fun snapshot(): VolumeProfile {
        val entries = buckets.entries.toList()
        val pocKey = entries.maxWithOrNull(compareBy<Map.Entry<BigDecimal, MutableBucket>> { it.value.volume }.thenByDescending { it.key })?.key
        val width = tick.multiply(BigDecimal(config.bucketTicks))
        val total = entries.fold(BigDecimal.ZERO) { a, e -> a.add(e.value.volume) }
        var vah: BigDecimal? = null; var valLevel: BigDecimal? = null
        if (pocKey != null && entries.isNotEmpty()) {
            val idx = entries.indexOfFirst { it.key.compareTo(pocKey) == 0 }
            var lo = idx; var hi = idx
            var acc = entries[idx].value.volume
            val target = if (total > BigDecimal.ZERO) total.multiply(BigDecimal.valueOf(config.valueAreaPct / 100.0), QuantMath.MC) else BigDecimal.ZERO
            while (acc < target && (lo > 0 || hi < entries.lastIndex)) {
                val up = if (hi < entries.lastIndex) entries[hi + 1].value.volume else null
                val down = if (lo > 0) entries[lo - 1].value.volume else null
                when {
                    up == null && down == null -> break
                    up == null -> { lo--; acc = acc.add(entries[lo].value.volume) }
                    down == null -> { hi++; acc = acc.add(entries[hi].value.volume) }
                    up >= down -> { hi++; acc = acc.add(entries[hi].value.volume) }
                    else -> { lo--; acc = acc.add(entries[lo].value.volume) }
                }
            }
            valLevel = entries[lo].key
            vah = entries[hi].key.add(width)
        }
        val avg = if (entries.isEmpty()) BigDecimal.ZERO else total.divide(BigDecimal(entries.size), QuantMath.MC)
        val hvn = ArrayList<BigDecimal>(); val lvn = ArrayList<BigDecimal>()
        for (i in entries.indices) {
            val v = entries[i].value.volume
            val prev = if (i > 0) entries[i - 1].value.volume else null
            val next = if (i < entries.lastIndex) entries[i + 1].value.volume else null
            val peak = (prev == null || v >= prev) && (next == null || v >= next)
            val valley = (prev == null || v <= prev) && (next == null || v <= next)
            val mid = entries[i].key.add(width.divide(BigDecimal(2), QuantMath.MC))
            if (peak && avg > BigDecimal.ZERO && v.toDouble() >= avg.toDouble() * config.hvnThreshold) hvn.add(mid)
            if (valley && avg > BigDecimal.ZERO && v.toDouble() <= avg.toDouble() * config.lvnThreshold) lvn.add(mid)
        }
        val proxyBuckets = entries.map { e ->
            ProfileBucket(
                priceLow = e.key, priceHigh = e.key.add(width), mid = e.key.add(width.divide(BigDecimal(2), QuantMath.MC)),
                volume = e.value.volume, buyVolume = BigDecimal.ZERO, sellVolume = BigDecimal.ZERO, delta = BigDecimal.ZERO,
                tradeCount = e.value.count, approximation = true,
            )
        }
        val poc = pocKey?.add(width.divide(BigDecimal(2), QuantMath.MC))
        return VolumeProfile(
            profileId = QuantMath.stableId("incprof", barCount, total, poc), mode = ProfileMode.ACTIVE_SESSION_DEVELOPING,
            symbol = "INCREMENTAL", sessionId = null, sessionName = "Incremental session", windowId = "incremental-$barCount",
            windowLabel = "Incremental profile ($barCount bars)", windowStartMs = 0L, windowEndMs = 0L, computedAtMs = 0L,
            buckets = proxyBuckets, poc = poc, vah = vah, valLevel = valLevel, hvn = hvn, lvn = lvn, totalVolume = totalVolume,
            sessionHigh = sessionHigh, sessionLow = sessionLow, valueAreaPct = config.valueAreaPct, developing = true,
            approximation = true, approximationNote = "Incremental OHLCV range-distribution approximation; not trade-by-trade volume.",
            selectionReason = "Incremental accumulator", stabilityScore = 0.0, confidence = 0.0, previousSelectionId = null,
            proposedSelectionId = null, transition = TransitionState.STABLE, locked = false, manualOverride = false, version = barCount.toLong(),
            audit = emptyList(), migration = ProfileMigration(null, null, null, null, null, null, "UNKNOWN", ValueState.UNKNOWN, "Incremental snapshot."),
            provenance = emptyList(), warnings = emptyList(), config = config,
        )
    }
}
