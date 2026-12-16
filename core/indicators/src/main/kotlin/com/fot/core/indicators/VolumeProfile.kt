package com.fot.core.indicators

import com.fot.core.model.Candle

/**
 * Volume Profile computed from OHLCV candles only.
 *
 * IMPORTANT LIMITATION: candle volume is distributed uniformly across each candle's high-low
 * range. This is an approximation. It is NOT tick data, NOT bid/ask volume and NOT an order-book
 * reconstruction. It must never be labelled as centralized-exchange volume or real order flow.
 */
object VolumeProfileCalculator {
    const val APPROXIMATION_NOTE: String =
        "OHLCV approximation: each candle's volume is spread uniformly across its high-low range; " +
            "not tick, bid/ask or order-book data."

    fun compute(
        candles: List<Candle>,
        fromIndex: Int = 0,
        toIndex: Int = candles.lastIndex,
        bins: Int = 24,
        valueAreaPercent: Double = 70.0,
        anchorIndex: Int? = null,
    ): VolumeProfileResult {
        val safeBins = bins.coerceIn(1, 500)
        val pct = if (valueAreaPercent.isFinite()) valueAreaPercent.coerceIn(1.0, 100.0) else 70.0
        val validFrom = fromIndex.coerceAtLeast(0)
        val validTo = toIndex.coerceAtMost(candles.lastIndex)
        if (candles.isEmpty() || validFrom > validTo) {
            return VolumeProfileResult(emptyList(), null, null, null, 0.0, pct, anchorIndex, APPROXIMATION_NOTE)
        }

        var minLow = Double.MAX_VALUE
        var maxHigh = -Double.MAX_VALUE
        for (i in validFrom..validTo) {
            val c = candles[i]
            if (!c.low.isFinite() || !c.high.isFinite() || c.high < c.low) continue
            if (c.low < minLow) minLow = c.low
            if (c.high > maxHigh) maxHigh = c.high
        }
        if (minLow > maxHigh || !minLow.isFinite() || !maxHigh.isFinite()) {
            return VolumeProfileResult(emptyList(), null, null, null, 0.0, pct, anchorIndex, APPROXIMATION_NOTE)
        }

        val lo = minLow
        val hi = if (maxHigh > minLow) maxHigh else minLow + 1e-12
        val width = (hi - lo) / safeBins
        val binVol = DoubleArray(safeBins)
        var totalVolume = 0.0

        for (i in validFrom..validTo) {
            val c = candles[i]
            val v = c.volume
            if (!v.isFinite() || v <= 0.0 || !c.low.isFinite() || !c.high.isFinite()) continue
            totalVolume += v
            val cLow = c.low.coerceIn(lo, hi)
            val cHigh = c.high.coerceIn(lo, hi)
            val span = cHigh - cLow
            if (span <= 0.0) {
                val idx = ((cLow - lo) / width).toInt().coerceIn(0, safeBins - 1)
                binVol[idx] += v
            } else {
                for (b in 0 until safeBins) {
                    val bLow = lo + b * width
                    val bHigh = bLow + width
                    val overlap = minOf(cHigh, bHigh) - maxOf(cLow, bLow)
                    if (overlap > 0.0) binVol[b] += v * (overlap / span)
                }
            }
        }

        val binsOut = (0 until safeBins).map { b ->
            VolumeProfileBin(lo + b * width, lo + (b + 1) * width, binVol[b])
        }
        val assignedTotal = binVol.sum()
        if (assignedTotal <= 0.0 || !assignedTotal.isFinite()) {
            return VolumeProfileResult(binsOut, null, null, null, 0.0, pct, anchorIndex, APPROXIMATION_NOTE)
        }

        // Point of control: largest bin; ties resolve to the lower price (deterministic).
        var pocIdx = 0
        for (b in 1 until safeBins) {
            if (binVol[b] > binVol[pocIdx]) pocIdx = b
        }

        // Value area: expand from POC toward the adjacent bin with more volume (ties -> lower).
        var lowIdx = pocIdx
        var highIdx = pocIdx
        var acc = binVol[pocIdx]
        val target = assignedTotal * pct / 100.0
        while (acc < target && (lowIdx > 0 || highIdx < safeBins - 1)) {
            val lowerVol = if (lowIdx > 0) binVol[lowIdx - 1] else -1.0
            val upperVol = if (highIdx < safeBins - 1) binVol[highIdx + 1] else -1.0
            if (lowIdx > 0 && lowerVol >= upperVol) {
                lowIdx -= 1
                acc += binVol[lowIdx]
            } else if (highIdx < safeBins - 1) {
                highIdx += 1
                acc += binVol[highIdx]
            } else {
                break
            }
        }

        val poc = lo + (pocIdx + 0.5) * width
        val vah = lo + (highIdx + 1) * width
        val valLow = lo + lowIdx * width

        return VolumeProfileResult(
            bins = binsOut,
            pointOfControl = poc,
            valueAreaHigh = vah,
            valueAreaLow = valLow,
            totalVolume = totalVolume,
            valueAreaPercent = pct,
            anchorIndex = anchorIndex,
            approximationNote = APPROXIMATION_NOTE,
        )
    }
}
