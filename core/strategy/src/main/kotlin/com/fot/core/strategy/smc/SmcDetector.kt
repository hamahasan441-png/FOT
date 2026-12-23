package com.fot.core.strategy.smc

import com.fot.core.common.format.PriceFormatter
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class SmcSwing(val index: Int, val price: Double, val isHigh: Boolean)

/**
 * Deterministic ICT/SMC detectors over OHLC candles.
 *
 * These detectors are transparent, rule-based heuristics (see [SmcRuleCatalog] for the exact
 * text of each rule). They do not identify institutional intent, do not use order-book, tick
 * or volume data, and never assert that a subjective pattern is an objective fact. Every
 * result is flagged `isHeuristic = true` and carries its confirmation status and invalidation.
 */
object SmcDetector {
    const val DEFAULT_SWING_LOOKBACK = 2
    const val MAX_EVENT_AGE_BARS = 100
    private const val ATR_PERIOD = 14
    private const val MAX_CONTEXT_RANGE_BARS = 60

    private data class BreakCandidate(val swing: SmcSwing, val breakIndex: Int, val isBullish: Boolean)
    private data class DisplacementBar(val index: Int, val direction: Direction, val body: Double, val atr: Double)
    private data class FvgEvent(
        val thirdIndex: Int,
        val zone: PriceZone,
        val bullish: Boolean,
        val status: ConfirmationStatus,
        val touchIndex: Int?,
        val invalidationIndex: Int?,
    )

    fun detectAll(candles: List<Candle>): List<SmcEvidence> {
        if (candles.isEmpty()) return emptyList()
        val all = ArrayList<SmcEvidence>()
        all.addAll(detectStructure(candles))
        all.addAll(detectLiquidity(candles))
        all.addAll(detectZones(candles))
        all.addAll(detectContext(candles))
        return all.sortedWith(compareBy({ it.toIndex }, { it.fromIndex }, { it.kind.ordinal }))
    }

    fun detect(candles: List<Candle>, kinds: Set<SmcKind>): List<SmcEvidence> =
        detectAll(candles).filter { it.kind in kinds }

    // ---------------------------------------------------------------- structure

    fun findSwings(candles: List<Candle>, lookback: Int = DEFAULT_SWING_LOOKBACK): List<SmcSwing> {
        if (lookback < 1 || candles.size < lookback * 2 + 1) return emptyList()
        val out = ArrayList<SmcSwing>()
        for (i in lookback until candles.size - lookback) {
            val h = candles[i].high
            val l = candles[i].low
            var isHigh = true
            var isLow = true
            for (k in 1..lookback) {
                if (candles[i - k].high >= h || candles[i + k].high >= h) isHigh = false
                if (candles[i - k].low <= l || candles[i + k].low <= l) isLow = false
            }
            if (isHigh) out.add(SmcSwing(i, h, true))
            if (isLow) out.add(SmcSwing(i, l, false))
        }
        return out
    }

    fun detectStructure(candles: List<Candle>, swingLookback: Int = DEFAULT_SWING_LOOKBACK): List<SmcEvidence> {
        val out = ArrayList<SmcEvidence>()
        val swings = findSwings(candles, swingLookback)
        if (swings.isEmpty()) return out
        var prevHigh: SmcSwing? = null
        var prevLow: SmcSwing? = null
        var lastLowPrice: Double? = null
        var lastHighPrice: Double? = null

        for (s in swings) {
            if (s.isHigh) {
                val prev = prevHigh
                if (prev != null) {
                    val higher = s.price > prev.price
                    val label = if (higher) "Higher high (HH)" else "Lower high (LH)"
                    out.add(
                        makeEvidence(
                            kind = SmcKind.SWING_STRUCTURE,
                            direction = if (higher) Direction.LONG else Direction.SHORT,
                            fromIndex = prev.index,
                            toIndex = min(candles.lastIndex, s.index + swingLookback),
                            zone = PriceZone(s.price, s.price),
                            status = ConfirmationStatus.CONFIRMED,
                            invalidationPrice = lastLowPrice,
                            priceLevels = listOf(prev.price, s.price),
                            evidenceText = listOf(
                                "$label at bar ${s.index} (${fmt(s.price)}) versus previous swing high at bar ${prev.index} (${fmt(prev.price)})",
                                "Pivot confirmed only after $swingLookback bars to the right",
                            ),
                            suffix = "H${s.index}",
                        ),
                    )
                }
                prevHigh = s
                lastHighPrice = s.price
            } else {
                val prev = prevLow
                if (prev != null) {
                    val higher = s.price > prev.price
                    val label = if (higher) "Higher low (HL)" else "Lower low (LL)"
                    out.add(
                        makeEvidence(
                            kind = SmcKind.SWING_STRUCTURE,
                            direction = if (higher) Direction.LONG else Direction.SHORT,
                            fromIndex = prev.index,
                            toIndex = min(candles.lastIndex, s.index + swingLookback),
                            zone = PriceZone(s.price, s.price),
                            status = ConfirmationStatus.CONFIRMED,
                            invalidationPrice = lastHighPrice,
                            priceLevels = listOf(prev.price, s.price),
                            evidenceText = listOf(
                                "$label at bar ${s.index} (${fmt(s.price)}) versus previous swing low at bar ${prev.index} (${fmt(prev.price)})",
                                "Pivot confirmed only after $swingLookback bars to the right",
                            ),
                            suffix = "L${s.index}",
                        ),
                    )
                }
                prevLow = s
                lastLowPrice = s.price
            }
        }

        // Break events: first close beyond a confirmed pivot (or within 100 bars after confirmation).
        val candidates = ArrayList<BreakCandidate>()
        for (s in swings) {
            val earliest = s.index + swingLookback + 1
            if (earliest > candles.lastIndex) continue
            val latest = min(candles.lastIndex, earliest + MAX_EVENT_AGE_BARS)
            for (j in earliest..latest) {
                val close = candles[j].close
                if (s.isHigh) {
                    if (close > s.price) {
                        candidates.add(BreakCandidate(s, j, true))
                        break
                    }
                } else {
                    if (close < s.price) {
                        candidates.add(BreakCandidate(s, j, false))
                        break
                    }
                }
            }
        }
        candidates.sortWith(compareBy({ it.breakIndex }, { it.swing.index }))

        var trend = 0 // 1 = bullish structure, -1 = bearish structure, 0 = not established
        for (candidate in candidates) {
            val againstTrend = trend != 0 && ((candidate.isBullish && trend < 0) || (!candidate.isBullish && trend > 0))
            val kind = if (againstTrend) SmcKind.CHOCH else SmcKind.BOS
            val direction = if (candidate.isBullish) Direction.LONG else Direction.SHORT
            val breakClose = candles[candidate.breakIndex].close
            val oppositeSwing = if (candidate.isBullish) {
                swings.lastOrNull { !it.isHigh && it.index < candidate.breakIndex }
            } else {
                swings.lastOrNull { it.isHigh && it.index < candidate.breakIndex }
            }
            val invalidation = oppositeSwing?.price
            val zone = PriceZone(min(candidate.swing.price, breakClose), max(candidate.swing.price, breakClose))
            out.add(
                makeEvidence(
                    kind = kind,
                    direction = direction,
                    fromIndex = candidate.swing.index,
                    toIndex = candidate.breakIndex,
                    zone = zone,
                    status = ConfirmationStatus.CONFIRMED,
                    invalidationPrice = invalidation,
                    priceLevels = listOf(candidate.swing.price, breakClose),
                    evidenceText = listOf(
                        "Close ${fmt(breakClose)} broke the ${if (candidate.isBullish) "swing high" else "swing low"} ${fmt(candidate.swing.price)} from bar ${candidate.swing.index}",
                        "Prior structure trend: ${trendLabel(trend)}",
                    ),
                    suffix = "S${candidate.swing.index}B${candidate.breakIndex}",
                ),
            )
            val atr = atrBefore(candles, candidate.breakIndex, ATR_PERIOD)
            val body = abs(breakClose - candles[candidate.breakIndex].open)
            if (atr != null && atr > 0.0 && body >= 1.0 * atr) {
                out.add(
                    makeEvidence(
                        kind = SmcKind.MSS,
                        direction = direction,
                        fromIndex = candidate.swing.index,
                        toIndex = candidate.breakIndex,
                        zone = zone,
                        status = ConfirmationStatus.CONFIRMED,
                        invalidationPrice = invalidation,
                        priceLevels = listOf(candidate.swing.price, breakClose),
                        evidenceText = listOf(
                            "Break bar body ${fmt(body)} is at least 1.0 x prior ATR(14) ${fmt(atr)}",
                            "Close broke the structural level ${fmt(candidate.swing.price)}",
                        ),
                        suffix = "S${candidate.swing.index}B${candidate.breakIndex}",
                    ),
                )
            }
            trend = if (candidate.isBullish) 1 else -1
        }
        return out
    }

    // ---------------------------------------------------------------- liquidity

    fun detectLiquidity(candles: List<Candle>): List<SmcEvidence> {
        val out = ArrayList<SmcEvidence>()
        val swings = findSwings(candles)
        if (swings.isEmpty()) return out

        // Liquidity sweeps: wick beyond a confirmed pivot, close back inside.
        for (s in swings) {
            val earliest = s.index + DEFAULT_SWING_LOOKBACK + 1
            if (earliest > candles.lastIndex) continue
            val latest = min(candles.lastIndex, earliest + MAX_EVENT_AGE_BARS)
            if (s.isHigh) {
                for (j in earliest..latest) {
                    val bar = candles[j]
                    if (bar.close > s.price) break // level broken, not swept
                    if (bar.high > s.price && bar.close < s.price) {
                        out.add(
                            makeEvidence(
                                kind = SmcKind.LIQUIDITY_SWEEP,
                                direction = Direction.SHORT,
                                fromIndex = s.index,
                                toIndex = j,
                                zone = PriceZone(s.price, bar.high),
                                status = ConfirmationStatus.CONFIRMED,
                                invalidationPrice = bar.high,
                                priceLevels = listOf(s.price, bar.high, bar.close),
                                evidenceText = listOf(
                                    "Buy-side sweep: bar $j high ${fmt(bar.high)} exceeded swing high ${fmt(s.price)} from bar ${s.index}, close ${fmt(bar.close)} returned below the level",
                                    "Sweep bar index $j (extreme ${fmt(bar.high)})",
                                ),
                                suffix = "SH${s.index}-$j",
                            ),
                        )
                        break
                    }
                }
            } else {
                for (j in earliest..latest) {
                    val bar = candles[j]
                    if (bar.close < s.price) break
                    if (bar.low < s.price && bar.close > s.price) {
                        out.add(
                            makeEvidence(
                                kind = SmcKind.LIQUIDITY_SWEEP,
                                direction = Direction.LONG,
                                fromIndex = s.index,
                                toIndex = j,
                                zone = PriceZone(bar.low, s.price),
                                status = ConfirmationStatus.CONFIRMED,
                                invalidationPrice = bar.low,
                                priceLevels = listOf(s.price, bar.low, bar.close),
                                evidenceText = listOf(
                                    "Sell-side sweep: bar $j low ${fmt(bar.low)} undercut swing low ${fmt(s.price)} from bar ${s.index}, close ${fmt(bar.close)} returned above the level",
                                    "Sweep bar index $j (extreme ${fmt(bar.low)})",
                                ),
                                suffix = "SL${s.index}-$j",
                            ),
                        )
                        break
                    }
                }
            }
        }

        // Equal highs / equal lows: consecutive same-side pivots within 5 bps.
        val highs = swings.filter { it.isHigh }
        val lows = swings.filter { !it.isHigh }
        fun equalPairs(list: List<SmcSwing>, isHigh: Boolean) {
            for (k in 1 until list.size) {
                val a = list[k - 1]
                val b = list[k]
                val avg = (a.price + b.price) / 2.0
                val tolerance = avg * 0.0005
                if (abs(a.price - b.price) <= tolerance) {
                    out.add(
                        makeEvidence(
                            kind = SmcKind.EQUAL_HIGHS_LOWS,
                            direction = Direction.NEUTRAL,
                            fromIndex = a.index,
                            toIndex = min(candles.lastIndex, b.index + DEFAULT_SWING_LOOKBACK),
                            zone = PriceZone(min(a.price, b.price), max(a.price, b.price)),
                            status = ConfirmationStatus.CONFIRMED,
                            invalidationPrice = null,
                            priceLevels = listOf(a.price, b.price),
                            evidenceText = listOf(
                                "Equal ${if (isHigh) "highs" else "lows"}: ${fmt(a.price)} (bar ${a.index}) and ${fmt(b.price)} (bar ${b.index}) differ by ${fmt(abs(a.price - b.price))} <= 5 bps tolerance ${fmt(tolerance)}",
                                "Liquidity pool observation only; not a trade signal",
                            ),
                            suffix = (if (isHigh) "EH" else "EL") + "${a.index}-${b.index}",
                        ),
                    )
                }
            }
        }
        equalPairs(highs, true)
        equalPairs(lows, false)

        // Inducement: minor pivot before a major pivot, between the last opposite major pivot and the major pivot.
        val majorSwings = findSwings(candles, 5)
        val minorSwings = findSwings(candles, 1)
        val majorHighs = majorSwings.filter { it.isHigh }
        val majorLows = majorSwings.filter { !it.isHigh }
        val lastMajorHigh = majorHighs.lastOrNull()
        val lastMajorLow = majorLows.lastOrNull()
        val lastBarHigh = candles.maxOf { it.high }
        val lastBarLow = candles.minOf { it.low }
        if (lastMajorHigh != null && lastMajorLow != null) {
            if (lastMajorLow.index < lastMajorHigh.index) {
                val minorHigh = minorSwings.lastOrNull {
                    it.isHigh && it.index > lastMajorLow.index && it.index < lastMajorHigh.index &&
                        it.price < lastMajorHigh.price
                }
                if (minorHigh != null && lastBarHigh <= lastMajorHigh.price) {
                    out.add(
                        makeEvidence(
                            kind = SmcKind.INDUCEMENT,
                            direction = Direction.NEUTRAL,
                            fromIndex = minorHigh.index,
                            toIndex = min(candles.lastIndex, lastMajorHigh.index + 5),
                            zone = PriceZone(minorHigh.price, minorHigh.price),
                            status = ConfirmationStatus.PROVISIONAL,
                            invalidationPrice = lastMajorHigh.price,
                            priceLevels = listOf(minorHigh.price, lastMajorHigh.price),
                            evidenceText = listOf(
                                "Minor swing high ${fmt(minorHigh.price)} at bar ${minorHigh.index} sits below major swing high ${fmt(lastMajorHigh.price)} at bar ${lastMajorHigh.index}",
                                "Upside inducement before the major liquidity level; heuristic only",
                            ),
                            suffix = "IH${minorHigh.index}-${lastMajorHigh.index}",
                        ),
                    )
                }
            } else if (lastMajorHigh.index < lastMajorLow.index) {
                val minorLow = minorSwings.lastOrNull {
                    !it.isHigh && it.index > lastMajorHigh.index && it.index < lastMajorLow.index &&
                        it.price > lastMajorLow.price
                }
                if (minorLow != null && lastBarLow >= lastMajorLow.price) {
                    out.add(
                        makeEvidence(
                            kind = SmcKind.INDUCEMENT,
                            direction = Direction.NEUTRAL,
                            fromIndex = minorLow.index,
                            toIndex = min(candles.lastIndex, lastMajorLow.index + 5),
                            zone = PriceZone(minorLow.price, minorLow.price),
                            status = ConfirmationStatus.PROVISIONAL,
                            invalidationPrice = lastMajorLow.price,
                            priceLevels = listOf(minorLow.price, lastMajorLow.price),
                            evidenceText = listOf(
                                "Minor swing low ${fmt(minorLow.price)} at bar ${minorLow.index} sits above major swing low ${fmt(lastMajorLow.price)} at bar ${lastMajorLow.index}",
                                "Downside inducement before the major liquidity level; heuristic only",
                            ),
                            suffix = "IL${minorLow.index}-${lastMajorLow.index}",
                        ),
                    )
                }
            }
        }
        return out
    }

    // ---------------------------------------------------------------- zones

    fun detectZones(candles: List<Candle>): List<SmcEvidence> {
        val out = ArrayList<SmcEvidence>()
        if (candles.size < 3) return out
        val displacements = findDisplacements(candles)
        displacements.takeLast(20).forEach { d ->
            val bar = candles[d.index]
            val bullish = d.direction == Direction.LONG
            out.add(
                makeEvidence(
                    kind = SmcKind.DISPLACEMENT,
                    direction = d.direction,
                    fromIndex = d.index,
                    toIndex = d.index,
                    zone = PriceZone(min(bar.open, bar.close), max(bar.open, bar.close)),
                    status = ConfirmationStatus.CONFIRMED,
                    invalidationPrice = if (bullish) bar.low else bar.high,
                    priceLevels = listOf(bar.open, bar.close),
                    evidenceText = listOf(
                        "Body ${fmt(d.body)} >= 1.5 x prior ATR(14) ${fmt(d.atr)} (ratio ${fmt(d.body / d.atr)})",
                        "Bar ${d.index} ${d.direction.name.lowercase(Locale.US)} displacement",
                    ),
                    suffix = "D${d.index}",
                ),
            )
        }
        out.addAll(detectOrderBlocksAndDerivatives(candles, displacements))
        out.addAll(detectFairValueGaps(candles))
        return out
    }

    private fun findDisplacements(candles: List<Candle>): List<DisplacementBar> {
        val out = ArrayList<DisplacementBar>()
        for (i in 1 until candles.size) {
            val atr = atrBefore(candles, i, ATR_PERIOD) ?: continue
            if (atr <= 0.0) continue
            val body = abs(candles[i].close - candles[i].open)
            if (body >= 1.5 * atr) {
                out.add(DisplacementBar(i, if (candles[i].close >= candles[i].open) Direction.LONG else Direction.SHORT, body, atr))
            }
        }
        return out
    }

    private fun detectOrderBlocksAndDerivatives(
        candles: List<Candle>,
        displacements: List<DisplacementBar>,
    ): List<SmcEvidence> {
        val out = ArrayList<SmcEvidence>()
        val usedBlocks = HashSet<String>()
        val lastIndex = candles.lastIndex
        for (d in displacements.takeLast(40)) {
            val i = d.index
            val bullish = d.direction == Direction.LONG
            val lookbackStart = max(0, i - 10)
            var blockIndex = -1
            if (bullish) {
                for (j in i - 1 downTo lookbackStart) {
                    if (candles[j].close < candles[j].open) {
                        blockIndex = j
                        break
                    }
                }
            } else {
                for (j in i - 1 downTo lookbackStart) {
                    if (candles[j].close > candles[j].open) {
                        blockIndex = j
                        break
                    }
                }
            }
            if (blockIndex < 0) continue
            val key = "${if (bullish) "BULL" else "BEAR"}-$blockIndex"
            if (!usedBlocks.add(key)) continue
            val block = candles[blockIndex]
            val zone = PriceZone(block.low, block.high)
            var status = ConfirmationStatus.PROVISIONAL
            var touchIndex: Int? = null
            var invalidationIndex: Int? = null
            val scanEnd = min(lastIndex, i + MAX_EVENT_AGE_BARS)
            for (j in i + 1..scanEnd) {
                val bar = candles[j]
                if (bullish) {
                    if (bar.close < zone.low) {
                        status = ConfirmationStatus.INVALIDATED
                        invalidationIndex = j
                        break
                    }
                    if (bar.low <= zone.high && touchIndex == null) {
                        touchIndex = j
                        status = ConfirmationStatus.CONFIRMED
                    }
                } else {
                    if (bar.close > zone.high) {
                        status = ConfirmationStatus.INVALIDATED
                        invalidationIndex = j
                        break
                    }
                    if (bar.high >= zone.low && touchIndex == null) {
                        touchIndex = j
                        status = ConfirmationStatus.CONFIRMED
                    }
                }
            }
            out.add(
                makeEvidence(
                    kind = SmcKind.ORDER_BLOCK,
                    direction = d.direction,
                    fromIndex = blockIndex,
                    toIndex = i,
                    zone = zone,
                    status = status,
                    invalidationPrice = if (bullish) zone.low else zone.high,
                    priceLevels = listOf(zone.low, zone.high),
                    evidenceText = buildList {
                        add("Last ${if (bullish) "bearish" else "bullish"} candle at bar $blockIndex before displacement bar $i")
                        add("Displacement body ${fmt(d.body)} >= 1.5 x prior ATR(14) ${fmt(d.atr)}")
                        touchIndex?.let { add("First mitigation touch at bar $it") }
                        invalidationIndex?.let { add("Invalidated by close through the far side at bar $it") }
                        add("Status: ${status.label}")
                    },
                    suffix = key,
                ),
            )

            // Derived breaker / mitigation blocks only when the original block was invalidated.
            val invIdx = invalidationIndex ?: continue
            val derivedEnd = min(lastIndex, invIdx + MAX_EVENT_AGE_BARS)
            var breakerIndex: Int? = null
            var mitigationIndex: Int? = null
            for (j in invIdx + 1..derivedEnd) {
                val bar = candles[j]
                if (bullish) {
                    if (breakerIndex == null && bar.close > zone.high) breakerIndex = j
                    if (mitigationIndex == null && bar.high >= zone.low && bar.close < zone.low) mitigationIndex = j
                } else {
                    if (breakerIndex == null && bar.close < zone.low) breakerIndex = j
                    if (mitigationIndex == null && bar.low <= zone.high && bar.close > zone.high) mitigationIndex = j
                }
                if (breakerIndex != null && mitigationIndex != null) break
            }
            breakerIndex?.let { m ->
                out.add(
                    makeEvidence(
                        kind = SmcKind.BREAKER_BLOCK,
                        direction = d.direction,
                        fromIndex = blockIndex,
                        toIndex = m,
                        zone = zone,
                        status = ConfirmationStatus.CONFIRMED,
                        invalidationPrice = if (bullish) zone.low else zone.high,
                        priceLevels = listOf(zone.low, zone.high),
                        evidenceText = listOf(
                            "Block at bar $blockIndex was invalidated at bar $invIdx and reclaimed at bar $m (close ${fmt(candles[m].close)})",
                            "Reclassified as a ${if (bullish) "bullish" else "bearish"} breaker block",
                        ),
                        suffix = "BR$key",
                    ),
                )
            }
            mitigationIndex?.let { m ->
                val opposite = if (bullish) Direction.SHORT else Direction.LONG
                out.add(
                    makeEvidence(
                        kind = SmcKind.MITIGATION_BLOCK,
                        direction = opposite,
                        fromIndex = blockIndex,
                        toIndex = m,
                        zone = zone,
                        status = ConfirmationStatus.CONFIRMED,
                        invalidationPrice = if (bullish) zone.high else zone.low,
                        priceLevels = listOf(zone.low, zone.high),
                        evidenceText = listOf(
                            "Invalidated block at bar $blockIndex retested at bar $m and rejected (close ${fmt(candles[m].close)})",
                            "Acts as a ${if (bullish) "bearish" else "bullish"} mitigation block under the deterministic rule",
                        ),
                        suffix = "MT$key",
                    ),
                )
            }
        }
        return out
    }

    private fun detectFairValueGaps(candles: List<Candle>): List<SmcEvidence> {
        val out = ArrayList<SmcEvidence>()
        val lastIndex = candles.lastIndex
        val fvgs = ArrayList<FvgEvent>()
        for (i in 2..lastIndex) {
            val a = candles[i - 2]
            val c = candles[i]
            val bullish = c.low > a.high
            val bearish = c.high < a.low
            if (!bullish && !bearish) continue
            val zone = if (bullish) PriceZone(a.high, c.low) else PriceZone(c.high, a.low)
            var status = ConfirmationStatus.PROVISIONAL
            var touchIndex: Int? = null
            var invalidationIndex: Int? = null
            val scanEnd = min(lastIndex, i + MAX_EVENT_AGE_BARS)
            for (j in i + 1..scanEnd) {
                val bar = candles[j]
                if (bullish) {
                    if (bar.close < zone.low) {
                        status = ConfirmationStatus.INVALIDATED
                        invalidationIndex = j
                        break
                    }
                    if (bar.low <= zone.high && touchIndex == null) {
                        touchIndex = j
                        status = ConfirmationStatus.CONFIRMED
                    }
                } else {
                    if (bar.close > zone.high) {
                        status = ConfirmationStatus.INVALIDATED
                        invalidationIndex = j
                        break
                    }
                    if (bar.high >= zone.low && touchIndex == null) {
                        touchIndex = j
                        status = ConfirmationStatus.CONFIRMED
                    }
                }
            }
            fvgs.add(FvgEvent(i, zone, bullish, status, touchIndex, invalidationIndex))
        }
        val bullishFvgs = fvgs.filter { it.bullish }.takeLast(20)
        val bearishFvgs = fvgs.filter { !it.bullish }.takeLast(20)
        for (fvg in bullishFvgs + bearishFvgs) {
            val source = if (fvg.bullish) candles[fvg.thirdIndex - 2].high else candles[fvg.thirdIndex - 2].low
            val third = if (fvg.bullish) candles[fvg.thirdIndex].low else candles[fvg.thirdIndex].high
            out.add(
                makeEvidence(
                    kind = SmcKind.FAIR_VALUE_GAP,
                    direction = if (fvg.bullish) Direction.LONG else Direction.SHORT,
                    fromIndex = fvg.thirdIndex - 2,
                    toIndex = fvg.thirdIndex,
                    zone = fvg.zone,
                    status = fvg.status,
                    invalidationPrice = if (fvg.bullish) fvg.zone.low else fvg.zone.high,
                    priceLevels = listOf(fvg.zone.low, fvg.zone.high),
                    evidenceText = buildList {
                        add("${if (fvg.bullish) "Bullish" else "Bearish"} three-bar gap at bars ${fvg.thirdIndex - 2}..${fvg.thirdIndex}: boundary ${fmt(source)} / ${fmt(third)}")
                        add("Gap zone ${fmt(fvg.zone.low)} .. ${fmt(fvg.zone.high)} (width ${fmt(fvg.zone.width)})")
                        fvg.touchIndex?.let { add("First touch at bar $it") }
                        fvg.invalidationIndex?.let { add("Closed through at bar $it") }
                        add("Status: ${fvg.status.label}")
                    },
                    suffix = "${if (fvg.bullish) "BFVG" else "SFVG"}${fvg.thirdIndex}",
                ),
            )
            val inv = fvg.invalidationIndex
            if (inv != null) {
                out.add(
                    makeEvidence(
                        kind = SmcKind.INVERSION_FVG,
                        direction = if (fvg.bullish) Direction.SHORT else Direction.LONG,
                        fromIndex = fvg.thirdIndex - 2,
                        toIndex = inv,
                        zone = fvg.zone,
                        status = ConfirmationStatus.CONFIRMED,
                        invalidationPrice = if (fvg.bullish) fvg.zone.high else fvg.zone.low,
                        priceLevels = listOf(fvg.zone.low, fvg.zone.high, candles[inv].close),
                        evidenceText = listOf(
                            "Original ${if (fvg.bullish) "bullish" else "bearish"} FVG at bar ${fvg.thirdIndex} was closed through at bar $inv (close ${fmt(candles[inv].close)})",
                            "Zone ${fmt(fvg.zone.low)} .. ${fmt(fvg.zone.high)} is treated as a ${if (fvg.bullish) "bearish" else "bullish"} inversion FVG",
                        ),
                        suffix = "INV${fvg.thirdIndex}-$inv",
                    ),
                )
            }
        }
        return out
    }

    // ---------------------------------------------------------------- context

    fun detectContext(candles: List<Candle>): List<SmcEvidence> {
        val out = ArrayList<SmcEvidence>()
        val n = candles.size
        if (n < 10) return out
        val windowStart = max(0, n - MAX_CONTEXT_RANGE_BARS)
        var rangeHigh = Double.NEGATIVE_INFINITY
        var rangeLow = Double.POSITIVE_INFINITY
        var highIndex = windowStart
        var lowIndex = windowStart
        for (i in windowStart until n) {
            if (candles[i].high > rangeHigh) {
                rangeHigh = candles[i].high
                highIndex = i
            }
            if (candles[i].low < rangeLow) {
                rangeLow = candles[i].low
                lowIndex = i
            }
        }
        val lastIndex = n - 1
        val range = rangeHigh - rangeLow
        if (range <= 0.0) return out
        val equilibrium = (rangeHigh + rangeLow) / 2.0
        val latestClose = candles[lastIndex].close

        out.add(
            makeEvidence(
                kind = SmcKind.DEALING_RANGE,
                direction = Direction.NEUTRAL,
                fromIndex = windowStart,
                toIndex = lastIndex,
                zone = PriceZone(rangeLow, rangeHigh),
                status = ConfirmationStatus.CONFIRMED,
                invalidationPrice = null,
                priceLevels = listOf(rangeLow, rangeHigh),
                evidenceText = listOf(
                    "Dealing range ${fmt(rangeLow)} .. ${fmt(rangeHigh)} over bars $windowStart..$lastIndex",
                    "Range high at bar $highIndex, range low at bar $lowIndex; equilibrium ${fmt(equilibrium)}",
                ),
                suffix = "DR$windowStart-$lastIndex",
            ),
        )

        val premium = latestClose > equilibrium
        val discount = latestClose < equilibrium
        when {
            premium -> out.add(
                makeEvidence(
                    kind = SmcKind.PREMIUM_DISCOUNT,
                    direction = Direction.SHORT,
                    fromIndex = windowStart,
                    toIndex = lastIndex,
                    zone = PriceZone(equilibrium, rangeHigh),
                    status = ConfirmationStatus.CONFIRMED,
                    invalidationPrice = rangeHigh,
                    priceLevels = listOf(rangeLow, equilibrium, rangeHigh, latestClose),
                    evidenceText = listOf(
                        "Latest close ${fmt(latestClose)} is above equilibrium ${fmt(equilibrium)}: PREMIUM context (short bias only)",
                        "Context observation; no trade is implied",
                    ),
                    suffix = "PD$lastIndex",
                ),
            )
            discount -> out.add(
                makeEvidence(
                    kind = SmcKind.PREMIUM_DISCOUNT,
                    direction = Direction.LONG,
                    fromIndex = windowStart,
                    toIndex = lastIndex,
                    zone = PriceZone(rangeLow, equilibrium),
                    status = ConfirmationStatus.CONFIRMED,
                    invalidationPrice = rangeLow,
                    priceLevels = listOf(rangeLow, equilibrium, rangeHigh, latestClose),
                    evidenceText = listOf(
                        "Latest close ${fmt(latestClose)} is below equilibrium ${fmt(equilibrium)}: DISCOUNT context (long bias only)",
                        "Context observation; no trade is implied",
                    ),
                    suffix = "PD$lastIndex",
                ),
            )
            else -> out.add(
                makeEvidence(
                    kind = SmcKind.PREMIUM_DISCOUNT,
                    direction = Direction.NEUTRAL,
                    fromIndex = windowStart,
                    toIndex = lastIndex,
                    zone = PriceZone(rangeLow, rangeHigh),
                    status = ConfirmationStatus.CONFIRMED,
                    invalidationPrice = null,
                    priceLevels = listOf(rangeLow, equilibrium, rangeHigh, latestClose),
                    evidenceText = listOf("Latest close ${fmt(latestClose)} equals equilibrium ${fmt(equilibrium)}"),
                    suffix = "PD$lastIndex",
                ),
            )
        }

        // OTE zone (62%-79% retracement of the dealing range).
        if (latestClose >= equilibrium) {
            val oteLow = rangeHigh - 0.79 * range
            val oteHigh = rangeHigh - 0.62 * range
            val last = candles[lastIndex]
            if (last.low <= oteHigh && last.high >= oteLow) {
                out.add(
                    makeEvidence(
                        kind = SmcKind.OTE,
                        direction = Direction.LONG,
                        fromIndex = windowStart,
                        toIndex = lastIndex,
                        zone = PriceZone(oteLow, oteHigh),
                        status = ConfirmationStatus.PROVISIONAL,
                        invalidationPrice = rangeLow,
                        priceLevels = listOf(oteLow, oteHigh, rangeHigh, rangeLow),
                        evidenceText = listOf(
                            "Bullish OTE zone ${fmt(oteLow)} .. ${fmt(oteHigh)} (62%-79% retracement of ${fmt(rangeLow)}..${fmt(rangeHigh)})",
                            "Latest bar ${lastIndex} overlaps the zone (high ${fmt(last.high)}, low ${fmt(last.low)}, close ${fmt(latestClose)})",
                            "Provisional only; needs separate structure confirmation",
                        ),
                        suffix = "OTE$lastIndex",
                    ),
                )
            }
        } else {
            val oteLow = rangeLow + 0.62 * range
            val oteHigh = rangeLow + 0.79 * range
            val last = candles[lastIndex]
            if (last.low <= oteHigh && last.high >= oteLow) {
                out.add(
                    makeEvidence(
                        kind = SmcKind.OTE,
                        direction = Direction.SHORT,
                        fromIndex = windowStart,
                        toIndex = lastIndex,
                        zone = PriceZone(oteLow, oteHigh),
                        status = ConfirmationStatus.PROVISIONAL,
                        invalidationPrice = rangeHigh,
                        priceLevels = listOf(oteLow, oteHigh, rangeHigh, rangeLow),
                        evidenceText = listOf(
                            "Bearish OTE zone ${fmt(oteLow)} .. ${fmt(oteHigh)} (62%-79% retracement of ${fmt(rangeLow)}..${fmt(rangeHigh)})",
                            "Latest bar $lastIndex overlaps the zone (high ${fmt(last.high)}, low ${fmt(last.low)}, close ${fmt(latestClose)})",
                            "Provisional only; needs separate structure confirmation",
                        ),
                        suffix = "OTE$lastIndex",
                    ),
                )
            }
        }

        // Session ranges from UTC open hours (synthetic context; no exchange calendar).
        val groups = ArrayList<Triple<String, IntRange, DoubleArray>>()
        var groupStart = 0
        var currentLabel = sessionLabel(utcHour(candles[0].openTimeEpochMs))
        for (i in 1..lastIndex) {
            val label = sessionLabel(utcHour(candles[i].openTimeEpochMs))
            if (label != currentLabel) {
                groups.add(Triple(currentLabel, groupStart..(i - 1), sessionHighLow(candles, groupStart, i - 1)))
                groupStart = i
                currentLabel = label
            }
        }
        // Last group is not emitted because it is not complete until the session changes.
        for ((label, rangeIndices, hl) in groups.takeLast(4)) {
            if (rangeIndices.last - rangeIndices.first + 1 < 2) continue
            out.add(
                makeEvidence(
                    kind = SmcKind.SESSION_SETUP,
                    direction = Direction.NEUTRAL,
                    fromIndex = rangeIndices.first,
                    toIndex = rangeIndices.last,
                    zone = PriceZone(hl[0], hl[1]),
                    status = ConfirmationStatus.CONFIRMED,
                    invalidationPrice = null,
                    priceLevels = listOf(hl[0], hl[1]),
                    evidenceText = listOf(
                        "UTC session $label range ${fmt(hl[0])} .. ${fmt(hl[1])} over ${rangeIndices.last - rangeIndices.first + 1} bars",
                        "Synthetic session context from UTC open hours; no exchange calendar or holiday data",
                    ),
                    suffix = "SS${rangeIndices.first}-${rangeIndices.last}",
                ),
            )
        }
        return out
    }

    // ---------------------------------------------------------------- helpers

    private fun makeEvidence(
        kind: SmcKind,
        direction: Direction,
        fromIndex: Int,
        toIndex: Int,
        zone: PriceZone,
        status: ConfirmationStatus,
        invalidationPrice: Double?,
        priceLevels: List<Double>,
        evidenceText: List<String>,
        suffix: String,
    ): SmcEvidence {
        val rule = SmcRuleCatalog.forKind(kind)
        return SmcEvidence(
            id = "${rule.id}-${kind.name}-$fromIndex-$toIndex-$suffix",
            kind = kind,
            label = rule.name,
            direction = direction,
            fromIndex = fromIndex,
            toIndex = toIndex,
            zone = zone,
            priceLevels = priceLevels,
            status = status,
            invalidationPrice = invalidationPrice,
            ruleId = rule.id,
            ruleText = rule.ruleText,
            timeframeNote = rule.timeframeRequirement,
            evidence = evidenceText,
            isHeuristic = true,
            subjective = false,
        )
    }

    internal fun atrBefore(candles: List<Candle>, index: Int, period: Int = ATR_PERIOD): Double? {
        val end = index - 1
        val start = end - period + 1
        if (start < 0 || end >= candles.size || period <= 0) return null
        var sum = 0.0
        for (j in start..end) {
            val c = candles[j]
            val prevClose = if (j > 0) candles[j - 1].close else c.close
            val tr = max(c.high - c.low, max(abs(c.high - prevClose), abs(c.low - prevClose)))
            sum += tr
        }
        return sum / period
    }

    private fun sessionHighLow(candles: List<Candle>, from: Int, to: Int): DoubleArray {
        var high = Double.NEGATIVE_INFINITY
        var low = Double.POSITIVE_INFINITY
        for (i in from..to) {
            if (candles[i].high > high) high = candles[i].high
            if (candles[i].low < low) low = candles[i].low
        }
        return doubleArrayOf(low, high)
    }

    private fun utcHour(epochMs: Long): Int {
        val hours = epochMs / 3_600_000L
        val mod = hours % 24L
        return ((mod + 24L) % 24L).toInt()
    }

    private fun sessionLabel(hour: Int): String = when (hour) {
        in 0..6 -> "ASIA"
        in 7..11 -> "LONDON"
        in 12..15 -> "LONDON_NY_OVERLAP"
        in 16..20 -> "NEW_YORK"
        else -> "LATE"
    }

    private fun trendLabel(trend: Int): String = when (trend) {
        1 -> "bullish"
        -1 -> "bearish"
        else -> "not established"
    }

    private fun fmt(value: Double): String = PriceFormatter.text(value)
}
