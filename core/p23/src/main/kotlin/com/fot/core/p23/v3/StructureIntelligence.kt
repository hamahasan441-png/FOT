package com.fot.core.p23.v3

import com.fot.core.model.Candle
import com.fot.core.p23.quant.MarketStructureAdapter
import com.fot.core.p23.quant.MarketStructureSnapshot
import com.fot.core.p23.quant.QuantDataQuality
import com.fot.core.p23.quant.StructureBias
import com.fot.core.strategy.smc.SmcDetector
import com.fot.core.strategy.smc.SmcKind
import com.fot.core.strategy.smc.SmcRuleCatalog

/**
 * Causal, point-in-time structure event contract. Event time is the source bar time; confirmation
 * time is the close time of the confirming bar. Only closed prefix bars at/before asOfIndex are read;
 * no future candle is accessed and no event is emitted before its confirmation bar.
 */
data class StructureEventContract(
    val id: String,
    val ruleId: String,
    val kind: SmcKind,
    val label: String,
    val direction: String,
    val eventTimestampMs: Long,
    val confirmationTimestampMs: Long,
    val sourceTimeframe: String,
    val confirmationStatus: String,
    val developing: Boolean = false,
    val repaintSafe: Boolean = true,
    val invalidationPrice: Double?,
    val invalidationRule: String,
    val evidence: List<String>,
    val confidenceSemantics: String = "Deterministic rule heuristic (uncalibrated); not probability of profit.",
    val dataQuality: QuantDataQuality,
    val zoneLow: Double? = null,
    val zoneHigh: Double? = null,
)

data class MultiTimeframeStructure(
    val asOfMs: Long,
    val asOfIndex: Int,
    val symbol: String,
    val timeframeLabel: String,
    val lower: MarketStructureSnapshot,
    val higher: MarketStructureSnapshot?,
    val alignment: String,
    val alignmentRule: String,
    val lowerBias: StructureBias,
    val higherBias: StructureBias?,
    val eventsLower: List<StructureEventContract>,
    val eventsHigher: List<StructureEventContract>,
    val higherTimeframeDevelopingUsed: Boolean = false,
    val dataQuality: QuantDataQuality,
    val note: String,
)

object StructureIntelligence {
    fun eventContracts(
        candles: List<Candle>,
        symbol: String,
        timeframeLabel: String,
        asOfIndex: Int? = null,
        dataQuality: QuantDataQuality = QuantDataQuality.UNKNOWN,
    ): List<StructureEventContract> {
        if (candles.isEmpty()) return emptyList()
        val idx = (asOfIndex ?: candles.lastIndex).coerceIn(0, candles.lastIndex)
        val prefix = candles.take(idx + 1)
        val barMs = if (candles.size >= 2) (candles[1].openTimeEpochMs - candles[0].openTimeEpochMs).coerceAtLeast(1L) else 60_000L
        return SmcDetector.detectAll(prefix)
            .filter { it.toIndex <= idx && it.fromIndex >= 0 && it.toIndex in prefix.indices }
            .map { e ->
                val rule = SmcRuleCatalog.ruleById(e.ruleId)
                val eventTs = prefix[e.fromIndex.coerceIn(0, prefix.lastIndex)].openTimeEpochMs
                val confirmTs = prefix[e.toIndex.coerceIn(0, prefix.lastIndex)].openTimeEpochMs + barMs
                StructureEventContract(
                    id = "${e.ruleId}:${e.kind.name}:${e.fromIndex}:${e.toIndex}:${e.direction.name}",
                    ruleId = e.ruleId,
                    kind = e.kind,
                    label = e.label,
                    direction = e.direction.name,
                    eventTimestampMs = eventTs,
                    confirmationTimestampMs = confirmTs,
                    sourceTimeframe = timeframeLabel,
                    confirmationStatus = e.status.name,
                    developing = false,
                    repaintSafe = true,
                    invalidationPrice = e.invalidationPrice,
                    invalidationRule = buildString {
                        append(rule?.invalidation ?: "Invalidated by rule ${e.ruleId}.")
                        e.invalidationPrice?.let { append(" Reference invalidation price=$it.") }
                    },
                    evidence = e.evidence + listOf("ruleId=${e.ruleId}", "confirmation=${e.status.name}", "symbol=$symbol"),
                    dataQuality = dataQuality,
                    zoneLow = e.zone.low,
                    zoneHigh = e.zone.high,
                )
            }
            .sortedWith(compareBy<StructureEventContract> { it.confirmationTimestampMs }.thenBy { it.id })
    }

    /**
     * Builds lower + higher timeframe structure from closed data only. Higher timeframe bars use
     * complete lower-timeframe groups only; a partial/developing HTF bar is never used.
     */
    fun multiTimeframe(
        candles: List<Candle>,
        symbol: String,
        timeframeLabel: String,
        asOfIndex: Int? = null,
        dataQuality: QuantDataQuality = QuantDataQuality.UNKNOWN,
        higherFactor: Int = 4,
    ): MultiTimeframeStructure {
        if (candles.isEmpty()) {
            val empty = MarketStructureAdapter.snapshot(emptyList(), symbol, timeframeLabel)
            return MultiTimeframeStructure(
                asOfMs = 0L, asOfIndex = -1, symbol = symbol, timeframeLabel = timeframeLabel,
                lower = empty, higher = null, alignment = "INSUFFICIENT",
                alignmentRule = "No candles; no alignment computed.",
                lowerBias = StructureBias.UNKNOWN, higherBias = null,
                eventsLower = emptyList(), eventsHigher = emptyList(), dataQuality = dataQuality,
                note = "Empty candle series.",
            )
        }
        val idx = (asOfIndex ?: candles.lastIndex).coerceIn(0, candles.lastIndex)
        val prefix = candles.take(idx + 1)
        val lower = MarketStructureAdapter.snapshot(candles, symbol, timeframeLabel, asOfIndex = idx)
        val factor = higherFactor.coerceAtLeast(2)
        val groups = prefix.size / factor
        val htfCandles = if (groups > 0) {
            (0 until groups).map { g ->
                val group = prefix.subList(g * factor, (g + 1) * factor)
                Candle(
                    openTimeEpochMs = group.first().openTimeEpochMs,
                    open = group.first().open,
                    high = group.maxOf { it.high },
                    low = group.minOf { it.low },
                    close = group.last().close,
                    volume = group.sumOf { it.volume },
                )
            }
        } else emptyList()
        val htfUsable = prefix.size >= factor * 4 && htfCandles.isNotEmpty()
        val higher = if (htfUsable) {
            MarketStructureAdapter.snapshot(htfCandles, symbol, "HTF x$factor ($timeframeLabel)", asOfIndex = htfCandles.lastIndex)
        } else null
        val lowerBias = lower.bias
        val higherBias = higher?.bias
        val alignment = when {
            higher == null || higherBias == null || higherBias == StructureBias.UNKNOWN -> "INSUFFICIENT"
            lowerBias == StructureBias.UNKNOWN || lowerBias == StructureBias.NEUTRAL -> "INSUFFICIENT"
            higherBias == lowerBias -> "ALIGNED_${lowerBias.name}"
            else -> "CONFLICTING"
        }
        val asOfMs = prefix.last().openTimeEpochMs
        val rule = "Higher-timeframe candles are built only from complete $timeframeLabel x$factor groups ending at or before the last closed bar (index $idx); partial/developing HTF bars are excluded. Alignment requires non-neutral, non-unknown bias on both timeframes."
        return MultiTimeframeStructure(
            asOfMs = asOfMs,
            asOfIndex = idx,
            symbol = symbol,
            timeframeLabel = timeframeLabel,
            lower = lower,
            higher = higher,
            alignment = alignment,
            alignmentRule = rule,
            lowerBias = lowerBias,
            higherBias = higherBias,
            eventsLower = eventContracts(prefix, symbol, timeframeLabel, asOfIndex = prefix.lastIndex, dataQuality = dataQuality),
            eventsHigher = if (htfUsable) eventContracts(htfCandles, symbol, "HTF x$factor ($timeframeLabel)", asOfIndex = htfCandles.lastIndex, dataQuality = dataQuality) else emptyList(),
            higherTimeframeDevelopingUsed = false,
            dataQuality = dataQuality,
            note = "${lower.note} Point-in-time only; events carry event and confirmation timestamps; PROVISIONAL marks unconfirmed setups, never repainted history.",
        )
    }
}
