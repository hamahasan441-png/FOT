package com.fot.core.intelligence

import com.fot.core.common.format.PriceFormatter
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.RiskVerdict
import com.fot.core.model.SignalDecision
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Deterministic, local, chart-native market-intelligence engine (Phase 2.1 demo).
 *
 * This is NOT an AI model and makes no provider/network calls (D13-06 / D13-07 remain UNDECIDED).
 * It applies explicit, documented rules to candles and indicator series and emits the structured
 * [MarketAnalysis] contract: three competing scenarios (bullish, bearish, sideways/no-trade),
 * evidence tied to candle indices and price levels, traceable chart overlays, honest role statuses
 * and a deterministic risk decision that keeps veto authority.
 *
 * Hard rules:
 * - No lookahead: every value at bar i uses only candles 0..i; swing confirmation requires a later
 *   bar and is only reported once that bar exists.
 * - No forced signals: in demo mode the final decision is never ENTER; it is WAIT or NO_DECISION.
 * - Win probability is always null (no calibration evidence/sample). Confidence scores are
 *   uncalibrated 0..100 rule scores and are never presented as probabilities.
 * - No randomness and no wall-clock access: outputs are deterministic for a given request.
 */
class DeterministicIntelligenceEngine : MarketIntelligencePort {

    override fun analyze(request: IntelligenceRequest): MarketAnalysis {
        val candles = request.candles
        val n = candles.size
        val tfMinutes = request.timeframeMinutes.coerceAtLeast(1)
        val tfMs = tfMinutes * 60_000L
        val generatedAt = request.generatedAtEpochMs
        val lastIndex = (n - 1).coerceAtLeast(0)
        val analysisId = request.analysisId?.takeIf { it.isNotBlank() }
            ?: "AIA-${sanitize(request.instrumentSymbol)}-${sanitize(request.timeframeLabel)}-$n-${candles.lastOrNull()?.openTimeEpochMs ?: 0L}"
        val expiresAt = generatedAt + 6 * tfMs
        val provenance = AnalysisProvenance(
            analysisId = analysisId,
            engineId = ENGINE_ID,
            engineVersion = ENGINE_VERSION,
            providerLabel = ENGINE_PROVIDER_LABEL,
            isAiModelOutput = false,
            isSyntheticInput = request.isSyntheticInput,
            generatedAtEpochMs = generatedAt,
            feedId = request.feedId,
            feedSourceLabel = request.feedSourceLabel,
            instrumentSymbol = request.instrumentSymbol,
            timeframeLabel = request.timeframeLabel,
            candleStartIndex = 0,
            candleEndIndex = lastIndex,
            candleStartTimeMs = candles.firstOrNull()?.openTimeEpochMs ?: 0L,
            candleEndTimeMs = candles.lastOrNull()?.openTimeEpochMs ?: 0L,
            strategyVersion = request.strategyVersion,
        )
        val integrityOk = validateCandles(candles)
        if (n < MIN_BARS_FOR_ANALYSIS || !integrityOk) {
            return notEvaluatedAnalysis(request, provenance, integrityOk, expiresAt)
        }
        return evaluatedAnalysis(request, provenance, expiresAt)
    }

    // ---------------------------------------------------------------------------------------------
    // Sufficient + valid data path
    // ---------------------------------------------------------------------------------------------

    private fun evaluatedAnalysis(
        request: IntelligenceRequest,
        provenance: AnalysisProvenance,
        expiresAt: Long,
    ): MarketAnalysis {
        val candles = request.candles
        val n = candles.size
        val lastIndex = n - 1
        val analysisId = provenance.analysisId
        val generatedAt = provenance.generatedAtEpochMs
        val closes = candles.map { it.close }
        val highs = candles.map { it.high }
        val lows = candles.map { it.low }
        val volumes = candles.map { it.volume }
        val hasVolume = volumes.any { it.isFinite() && it > 0.0 }
        val close = candles.last().close
        val lastHigh = candles.last().high
        val lastLow = candles.last().low

        // Local deterministic fallbacks (documented simple formulas) in case registry output is unavailable.
        val localEma12 = localEma(closes, 12)
        val localEma26 = localEma(closes, 26)
        val localEma50 = localEma(closes, 50)
        val localSma20 = localSma(closes, 20)
        val localRsiSeries = localRsi(closes, 14)
        val localAtrSeries = localAtr(candles, 14)
        val localObvSeries = localObv(candles)

        // Indicator engine series (registry defaults; no parameter overrides are assumed).
        val regRsi = registrySeries(candles, "rsi", "rsi")
        val regMacdHist = registrySeries(candles, "macd", "histogram")
        val regAtr = registrySeries(candles, "atr", "atr")
        val regAdx = registrySeries(candles, "adx", "adx")
        val regPlusDi = registrySeries(candles, "adx", "plus_di")
        val regMinusDi = registrySeries(candles, "adx", "minus_di")
        val regBbUpper = registrySeries(candles, "bollinger", "upper")
        val regBbLower = registrySeries(candles, "bollinger", "lower")
        val regBbMiddle = registrySeries(candles, "bollinger", "middle")
        val regObv = registrySeries(candles, "obv", "obv")
        val regSupertrendDir = registrySeries(candles, "supertrend", "direction")
        val regDonchianUpper = registrySeries(candles, "donchian", "upper")
        val regDonchianLower = registrySeries(candles, "donchian", "lower")

        fun lastValue(series: List<Double?>): Double? = series.lastOrNull()?.takeIf { it.isFinite() }

        val rsiVal = lastValue(regRsi) ?: lastValue(localRsiSeries)
        val macdHistVal = lastValue(regMacdHist) ?: localMacdHistogram(closes).lastOrNull()?.takeIf { it.isFinite() }
        val localAtrLast = lastValue(localAtrSeries)
        val rawAtr = lastValue(regAtr) ?: localAtrLast ?: (lastHigh - lastLow).coerceAtLeast(close * 0.0001)
        val atr = if (rawAtr.isFinite() && rawAtr > 0.0) rawAtr else max(close * 0.002, 1e-9)
        val atrPct = if (close > 0.0) atr / close * 100.0 else 0.0
        val adxVal = lastValue(regAdx)
        val plusDiVal = lastValue(regPlusDi)
        val minusDiVal = lastValue(regMinusDi)
        val bbUpper = lastValue(regBbUpper)
        val bbLower = lastValue(regBbLower)
        val bbMiddle = lastValue(regBbMiddle)
        val obvSeries = if (regObv.size == n && lastValue(regObv) != null) regObv else localObvSeries
        val obvLast = lastValue(obvSeries)
        val stDir = lastValue(regSupertrendDir)

        val ema12Last = lastValue(localEma12) ?: close
        val ema26Last = lastValue(localEma26) ?: close
        val ema50Last = lastValue(localEma50) ?: close
        val sma20Last = lastValue(localSma20) ?: close

        val recentHighs = highs.takeLast(min(20, n))
        val recentLows = lows.takeLast(min(20, n))
        val rangeLow = recentLows.min().coerceAtLeast(1e-9)
        val rangeHigh = recentHighs.max()
        val donchianUpperVal = (lastValue(regDonchianUpper) ?: rangeHigh).coerceAtLeast(rangeLow)
        val donchianLowerVal = (lastValue(regDonchianLower) ?: rangeLow).coerceAtLeast(1e-9).coerceAtMost(donchianUpperVal)

        // Confirmed swing points: 2-bar fractal; only indices <= n-3 can be confirmed (needs later bars).
        val swingHighs = ArrayList<Swing>()
        val swingLows = ArrayList<Swing>()
        val lookback = 2
        for (i in lookback until n - lookback) {
            val h = candles[i].high
            val l = candles[i].low
            var isHigh = true
            var isLow = true
            for (k in 1..lookback) {
                if (candles[i - k].high >= h || candles[i + k].high >= h) isHigh = false
                if (candles[i - k].low <= l || candles[i + k].low <= l) isLow = false
            }
            if (isHigh) swingHighs += Swing(i, h)
            if (isLow) swingLows += Swing(i, l)
        }
        val lastHighSwing = swingHighs.lastOrNull()
        val prevHighSwing = swingHighs.dropLast(1).lastOrNull()
        val lastLowSwing = swingLows.lastOrNull()
        val prevLowSwing = swingLows.dropLast(1).lastOrNull()
        val hh = lastHighSwing != null && prevHighSwing != null && lastHighSwing.price > prevHighSwing.price
        val lh = lastHighSwing != null && prevHighSwing != null && lastHighSwing.price < prevHighSwing.price
        val hl = lastLowSwing != null && prevLowSwing != null && lastLowSwing.price > prevLowSwing.price
        val ll = lastLowSwing != null && prevLowSwing != null && lastLowSwing.price < prevLowSwing.price

        val structureBias = when {
            hh && hl -> ScenarioKind.BULLISH
            lh && ll -> ScenarioKind.BEARISH
            else -> ScenarioKind.SIDEWAYS_NO_TRADE
        }

        // Deterministic trend/momentum rule scoring (0..100 each side, uncalibrated heuristic points).
        var bullScore = 0.0
        var bearScore = 0.0
        if (close > ema26Last) bullScore += 15.0 else if (close < ema26Last) bearScore += 15.0
        if (ema12Last > ema26Last) bullScore += 15.0 else if (ema12Last < ema26Last) bearScore += 15.0
        if (close > ema50Last) bullScore += 10.0 else if (close < ema50Last) bearScore += 10.0
        if (adxVal != null && plusDiVal != null && minusDiVal != null && adxVal >= 20.0) {
            if (plusDiVal > minusDiVal) bullScore += 15.0 else if (minusDiVal > plusDiVal) bearScore += 15.0
        }
        if (macdHistVal != null) {
            if (macdHistVal > 0.0) bullScore += 10.0 else if (macdHistVal < 0.0) bearScore += 10.0
        }
        if (stDir != null) {
            if (stDir > 0.0) bullScore += 10.0 else if (stDir < 0.0) bearScore += 10.0
        }
        if (rsiVal != null) {
            if (rsiVal > 55.0) bullScore += 10.0 else if (rsiVal < 45.0) bearScore += 10.0
        }
        if (hh) bullScore += 7.0
        if (hl) bullScore += 8.0
        if (lh) bearScore += 7.0
        if (ll) bearScore += 8.0
        bullScore = bullScore.coerceIn(0.0, 100.0)
        bearScore = bearScore.coerceIn(0.0, 100.0)

        val dominant = when {
            bullScore >= 60.0 && bullScore >= bearScore + 10.0 -> ScenarioKind.BULLISH
            bearScore >= 60.0 && bearScore >= bullScore + 10.0 -> ScenarioKind.BEARISH
            else -> ScenarioKind.SIDEWAYS_NO_TRADE
        }
        val conflicting = abs(bullScore - bearScore) < 10.0 ||
            (dominant == ScenarioKind.SIDEWAYS_NO_TRADE && max(bullScore, bearScore) >= 50.0)
        val overbought = rsiVal != null && rsiVal >= 70.0
        val oversold = rsiVal != null && rsiVal <= 30.0

        val regime = when {
            adxVal != null -> when {
                adxVal >= 25.0 -> "Trending"
                adxVal < 18.0 -> "Range / low directional strength"
                else -> "Transitional"
            }
            abs(ema12Last - ema26Last) > 0.75 * atr -> "Trending (EMA separation heuristic)"
            else -> "Range / transitional (EMA separation heuristic)"
        }
        val regimeConfidenceLabel = "Rule classification only · uncalibrated (no probabilistic calibration)"

        // Degenerate (zero-range / zero-ATR) series: no bracket is constructed, so no entry is proposed.
        val degenerate = rangeHigh - rangeLow <= 0.0 || atrPct <= 0.0
        val bullSetup = if (degenerate) null else buildLongSetup(close, atr)
        val bearSetup = if (degenerate) null else buildShortSetup(close, atr)
        val selectedKind = when {
            dominant == ScenarioKind.BULLISH && bullSetup != null -> ScenarioKind.BULLISH
            dominant == ScenarioKind.BEARISH && bearSetup != null -> ScenarioKind.BEARISH
            else -> ScenarioKind.SIDEWAYS_NO_TRADE
        }
        val sidewaysScore = (100.0 - max(bullScore, bearScore)).coerceIn(0.0, 100.0)

        // Deterministic risk decision (veto authority; UNKNOWN/BLOCKED veto; WARNING does not veto).
        val highVolatility = atrPct > 6.0
        val riskReasons = ArrayList<String>()
        val riskVerdict = when {
            degenerate -> {
                riskReasons += "Degenerate volatility: recent 20-bar range or ATR is zero."
                RiskVerdict.WARNING
            }
            conflicting -> {
                riskReasons += "Directional evidence is weak or conflicting (bull ${fmtScore(bullScore)}/100 vs bear ${fmtScore(bearScore)}/100)."
                RiskVerdict.WARNING
            }
            highVolatility -> {
                riskReasons += "High volatility: ATR is ${fmt(atrPct)}% of price (rule warning threshold 6%)."
                RiskVerdict.WARNING
            }
            else -> {
                riskReasons += "Deterministic risk checks passed for a demo analysis: valid OHLC, $n bars, ATR ${fmt(atrPct)}% of price, and no directional conflict."
                RiskVerdict.PASS
            }
        }
        if (conflicting && riskVerdict != RiskVerdict.WARNING) {
            riskReasons += "Directional evidence is weak or conflicting (bull ${fmtScore(bullScore)}/100 vs bear ${fmtScore(bearScore)}/100)."
        }
        if (highVolatility && riskReasons.none { it.startsWith("High volatility") }) {
            riskReasons += "High volatility: ATR is ${fmt(atrPct)}% of price (rule warning threshold 6%)."
        }
        if (degenerate && riskReasons.none { it.startsWith("Degenerate") }) {
            riskReasons += "Degenerate volatility: recent 20-bar range or ATR is zero."
        }
        riskReasons += "Phase 2.1 demo mode: no licensed live feed, no calibrated validation and no human approval; output is not live-actionable."
        val riskDecision = RiskVetoDecision(
            verdict = riskVerdict,
            reasons = riskReasons,
            policyVersion = RISK_POLICY_VERSION,
            hasVetoAuthority = true,
            vetoed = riskVerdict == RiskVerdict.BLOCKED || riskVerdict == RiskVerdict.UNKNOWN,
        )

        val dataQualityScore = (55.0 + (n.coerceAtMost(200) / 200.0) * 30.0 + (if (hasVolume) 5.0 else 0.0) + 10.0)
            .coerceIn(0.0, 100.0)

        // Volume / OBV statistics (synthetic fixture volume; never described as exchange volume).
        val avgVol20 = if (hasVolume) volumes.takeLast(20).average() else 0.0
        val lastVol = volumes.lastOrNull()?.takeIf { it.isFinite() } ?: 0.0
        val relativeVolume = if (avgVol20 > 0.0) lastVol / avgVol20 else 0.0
        val obvLookbackIndex = (lastIndex - 5).coerceAtLeast(0)
        val obvSlope: Double? = if (obvLast != null) {
            val prev = obvSeries.getOrNull(obvLookbackIndex)?.takeIf { it.isFinite() }
            if (prev != null) obvLast - prev else null
        } else {
            null
        }

        // ---- Evidence ---------------------------------------------------------------------------
        val evidence = ArrayList<EvidenceRef>()

        val trendClaim = "Close ${fmt(close)} vs EMA12 ${fmt(ema12Last)}, EMA26 ${fmt(ema26Last)}, EMA50 ${fmt(ema50Last)}; " +
            "EMA12 ${if (ema12Last >= ema26Last) "above" else "below"} EMA26; MACD histogram ${macdHistVal?.let { fmt(it) } ?: "n/a"}. " +
            "Rule scores: bull ${fmtScore(bullScore)}/100, bear ${fmtScore(bearScore)}/100 (uncalibrated heuristic points)."
        val trendScenario = when (dominant) {
            ScenarioKind.BULLISH -> ScenarioKind.BULLISH
            ScenarioKind.BEARISH -> ScenarioKind.BEARISH
            else -> ScenarioKind.SIDEWAYS_NO_TRADE
        }
        evidence += EvidenceRef(
            id = EV_TREND,
            roleId = AiRoleId.TREND_MOMENTUM_ANALYST,
            claim = trendClaim,
            kind = EvidenceKind.SUPPORT,
            candleIndices = listOf(lastIndex),
            priceLevels = listOf(close),
            indicatorRefs = listOf("ema(12/26/50)", "macd.histogram(12,26,9)"),
            supportsScenario = trendScenario,
        )

        val rsiText = rsiVal?.let { fmt(it) } ?: "n/a"
        val macdText = macdHistVal?.let { fmt(it) } ?: "n/a"
        val momentumBase = "RSI $rsiText; MACD histogram $macdText; ADX ${adxVal?.let { fmt(it) } ?: "n/a"}."
        val momentumBull = (rsiVal != null && rsiVal > 55.0) || (macdHistVal != null && macdHistVal > 0.0)
        val momentumBear = (rsiVal != null && rsiVal < 45.0) || (macdHistVal != null && macdHistVal < 0.0)
        val momentumKind: EvidenceKind
        val momentumScenario: ScenarioKind
        val momentumClaim: String
        when {
            dominant == ScenarioKind.BULLISH && overbought -> {
                momentumKind = EvidenceKind.CONTRADICT
                momentumScenario = ScenarioKind.BULLISH
                momentumClaim = "$momentumBase RSI is at/above 70 (overbought), a pullback risk against the bullish case."
            }
            dominant == ScenarioKind.BEARISH && oversold -> {
                momentumKind = EvidenceKind.CONTRADICT
                momentumScenario = ScenarioKind.BEARISH
                momentumClaim = "$momentumBase RSI is at/below 30 (oversold), a bounce risk against the bearish case."
            }
            dominant == ScenarioKind.BULLISH && momentumBear -> {
                momentumKind = EvidenceKind.CONTRADICT
                momentumScenario = ScenarioKind.BULLISH
                momentumClaim = "$momentumBase Momentum does not confirm the bullish bias."
            }
            dominant == ScenarioKind.BEARISH && momentumBull -> {
                momentumKind = EvidenceKind.CONTRADICT
                momentumScenario = ScenarioKind.BEARISH
                momentumClaim = "$momentumBase Momentum does not confirm the bearish bias."
            }
            dominant == ScenarioKind.BULLISH -> {
                momentumKind = EvidenceKind.SUPPORT
                momentumScenario = ScenarioKind.BULLISH
                momentumClaim = "$momentumBase Momentum supports the bullish bias."
            }
            dominant == ScenarioKind.BEARISH -> {
                momentumKind = EvidenceKind.SUPPORT
                momentumScenario = ScenarioKind.BEARISH
                momentumClaim = "$momentumBase Momentum supports the bearish bias."
            }
            else -> {
                momentumKind = EvidenceKind.SUPPORT
                momentumScenario = ScenarioKind.SIDEWAYS_NO_TRADE
                momentumClaim = "$momentumBase Momentum is mixed or neutral; no directional confirmation."
            }
        }
        evidence += EvidenceRef(
            id = EV_MOMENTUM,
            roleId = AiRoleId.TREND_MOMENTUM_ANALYST,
            claim = momentumClaim,
            kind = momentumKind,
            candleIndices = listOf(lastIndex),
            // RSI/MACD/ADX are indicator values, not price levels; keep priceLevels empty.
            priceLevels = emptyList(),
            indicatorRefs = listOf("rsi(14)", "macd.histogram(12,26,9)", "adx(14)"),
            supportsScenario = momentumScenario,
        )

        val structureLabels = ArrayList<String>()
        if (hh) structureLabels += "HH"
        if (hl) structureLabels += "HL"
        if (lh) structureLabels += "LH"
        if (ll) structureLabels += "LL"
        val structureIndices = listOfNotNull(
            prevHighSwing?.index, lastHighSwing?.index, prevLowSwing?.index, lastLowSwing?.index,
        ).distinct().sorted().ifEmpty { listOf(lastIndex) }
        val structureClaim = if (structureLabels.isEmpty()) {
            "No confirmed 2-bar swing structure in the candle range (swings need later-bar confirmation); last close ${fmt(close)}."
        } else {
            "Confirmed 2-bar swing structure: ${structureLabels.joinToString("/")}; last swing high ${lastHighSwing?.let { fmt(it.price) } ?: "n/a"}, last swing low ${lastLowSwing?.let { fmt(it.price) } ?: "n/a"}."
        }
        evidence += EvidenceRef(
            id = EV_STRUCTURE,
            roleId = AiRoleId.MARKET_STRUCTURE_ANALYST,
            claim = structureClaim,
            kind = EvidenceKind.SUPPORT,
            candleIndices = structureIndices,
            priceLevels = listOfNotNull(lastHighSwing?.price, lastLowSwing?.price),
            indicatorRefs = emptyList(),
            supportsScenario = structureBias,
        )

        val bbWidthPct = if (bbUpper != null && bbLower != null && bbMiddle != null && bbMiddle > 0.0) {
            (bbUpper - bbLower) / bbMiddle * 100.0
        } else {
            null
        }
        val volatilityKind = if (highVolatility) EvidenceKind.CONTRADICT else EvidenceKind.SUPPORT
        val volatilityScenario = if (selectedKind == ScenarioKind.SIDEWAYS_NO_TRADE) ScenarioKind.SIDEWAYS_NO_TRADE else selectedKind
        val volatilityClaim = "ATR ${fmt(atr)} (${fmt(atrPct)}% of price); Bollinger width ${bbWidthPct?.let { fmt(it) + "%" } ?: "n/a"}; stop buffers use 0.75x ATR."
        evidence += EvidenceRef(
            id = EV_VOLATILITY,
            roleId = AiRoleId.VOLATILITY_ANALYST,
            claim = volatilityClaim,
            kind = volatilityKind,
            candleIndices = listOf(lastIndex),
            priceLevels = listOf(atr),
            indicatorRefs = listOf("atr(14)", "bollinger"),
            supportsScenario = volatilityScenario,
        )

        var volumeClaim: String? = null
        var volumeScenario: ScenarioKind? = null
        if (hasVolume) {
            volumeScenario = when {
                (obvSlope ?: 0.0) > 0.0 && relativeVolume >= 1.0 -> ScenarioKind.BULLISH
                (obvSlope ?: 0.0) < 0.0 && relativeVolume >= 1.0 -> ScenarioKind.BEARISH
                (obvSlope ?: 0.0) > 0.0 -> ScenarioKind.BULLISH
                (obvSlope ?: 0.0) < 0.0 -> ScenarioKind.BEARISH
                else -> ScenarioKind.SIDEWAYS_NO_TRADE
            }
            volumeClaim = "Relative volume ${fmt(relativeVolume)}x the 20-bar average; OBV 5-bar change ${obvSlope?.let { fmt(it) } ?: "n/a"}. " +
                "Volume semantics: synthetic fixture volume — not centralized exchange volume."
            evidence += EvidenceRef(
                id = EV_VOLUME,
                roleId = AiRoleId.VOLUME_FLOW_ANALYST,
                claim = volumeClaim,
                kind = EvidenceKind.SUPPORT,
                candleIndices = listOf(obvLookbackIndex, lastIndex).distinct(),
                priceLevels = listOf(close),
                indicatorRefs = listOf("volume", "obv"),
                supportsScenario = volumeScenario,
            )
        }

        val riskScenario = if (selectedKind == ScenarioKind.SIDEWAYS_NO_TRADE) ScenarioKind.SIDEWAYS_NO_TRADE else selectedKind
        val riskClaim = "Risk verdict ${riskVerdict.label}: ${riskReasons.first()}"
        evidence += EvidenceRef(
            id = EV_RISK,
            roleId = AiRoleId.RISK_INTELLIGENCE,
            claim = riskClaim,
            kind = if (riskVerdict == RiskVerdict.PASS) EvidenceKind.SUPPORT else EvidenceKind.CONTRADICT,
            candleIndices = listOf(lastIndex),
            priceLevels = listOf(close),
            indicatorRefs = emptyList(),
            supportsScenario = riskScenario,
        )

        val contrarianScenario = riskScenario
        val contrarianKind = if (selectedKind == ScenarioKind.SIDEWAYS_NO_TRADE) EvidenceKind.SUPPORT else EvidenceKind.CONTRADICT
        val contrarianClaim = when (selectedKind) {
            ScenarioKind.BULLISH -> "Adversarial critique: opposite bearish rule score is ${fmtScore(bearScore)}/100; overbought=$overbought; no out-of-sample validation exists, so bullish confidence is uncalibrated."
            ScenarioKind.BEARISH -> "Adversarial critique: opposite bullish rule score is ${fmtScore(bullScore)}/100; oversold=$oversold; no out-of-sample validation exists, so bearish confidence is uncalibrated."
            ScenarioKind.SIDEWAYS_NO_TRADE -> "Adversarial critique: directional scores bull ${fmtScore(bullScore)}/100 vs bear ${fmtScore(bearScore)}/100 are not decisive (difference ${fmtScore(abs(bullScore - bearScore))}/100); supports a no-trade stance."
        }
        evidence += EvidenceRef(
            id = EV_CONTRARIAN,
            roleId = AiRoleId.ADVERSARIAL_CRITIC,
            claim = contrarianClaim,
            kind = contrarianKind,
            candleIndices = listOf(lastIndex),
            priceLevels = emptyList(),
            indicatorRefs = emptyList(),
            supportsScenario = contrarianScenario,
        )

        evidence += EvidenceRef(
            id = EV_MISSING_MACRO,
            roleId = AiRoleId.MACRO_CONTEXT_ANALYST,
            claim = "Economic calendar and macro data feed are NOT_CONFIGURED; event risk is unknown.",
            kind = EvidenceKind.MISSING,
            candleIndices = emptyList(),
            priceLevels = emptyList(),
            indicatorRefs = emptyList(),
            supportsScenario = null,
        )
        evidence += EvidenceRef(
            id = EV_MISSING_CROSS,
            roleId = AiRoleId.CROSS_ASSET_ANALYST,
            claim = "No aligned cross-asset feed was supplied; correlation and relative-strength context is unavailable.",
            kind = EvidenceKind.MISSING,
            candleIndices = emptyList(),
            priceLevels = emptyList(),
            indicatorRefs = emptyList(),
            supportsScenario = null,
        )
        evidence += EvidenceRef(
            id = EV_DATA,
            roleId = AiRoleId.QUANT_STATISTICIAN,
            claim = "Data quality ${fmt1(dataQualityScore)}/100 across $n bars; OHLC integrity passed; calibration sample size is 0, so win probability is withheld.",
            kind = EvidenceKind.SUPPORT,
            candleIndices = listOf(lastIndex),
            priceLevels = emptyList(),
            indicatorRefs = emptyList(),
            supportsScenario = null,
        )

        fun supporting(kind: ScenarioKind): List<String> =
            evidence.filter { it.kind == EvidenceKind.SUPPORT && (it.supportsScenario == kind || it.supportsScenario == null) }
                .map { it.id }.plus(EV_DATA).distinct()

        fun contradicting(kind: ScenarioKind): List<String> =
            evidence.filter { it.kind != EvidenceKind.SUPPORT && (it.supportsScenario == kind || it.supportsScenario == null) }
                .map { it.id }.distinct()

        // ---- Scenarios --------------------------------------------------------------------------
        val bullInvalidationLevel = (bullSetup?.stopLoss ?: max(close - 1.5 * atr, close * 0.01)).coerceAtLeast(1e-9)
        val bearInvalidationLevel = (bearSetup?.stopLoss ?: (close + 1.5 * atr)).coerceAtLeast(1e-9)
        val sidewaysInvalidationLevel = (donchianUpperVal).coerceAtLeast(1e-9)

        val bullEntryText = bullSetup?.let { "Entry zone ${fmt(it.entryZone.lower)}–${fmt(it.entryZone.upper)}, stop ${fmt(it.stopLoss)}, TP1 ${fmt(it.targetPrices[0])}, TP2 ${fmt(it.targetPrices[1])}." }
            ?: "No valid long entry bracket could be constructed; no entry is proposed."
        val bullThesis = "Bullish scenario: close ${fmt(close)} vs EMA12 ${fmt(ema12Last)} / EMA26 ${fmt(ema26Last)}; rule score ${fmtScore(bullScore)}/100. $bullEntryText"
        val bullTriggers = if (bullSetup != null) listOf(
            "Bullish alignment holds while price stays above EMA26 ${fmt(ema26Last)}.",
            "Pullback entry zone ${fmt(bullSetup.entryZone.lower)}–${fmt(bullSetup.entryZone.upper)} with a close back above the zone.",
            "Confirmation requires a close above nearest resistance ${fmt(resistanceLevel(swingHighs, donchianUpperVal, rangeHigh, close))}.",
        ) else listOf("No long trigger: bracket geometry unavailable.")

        val bearEntryText = bearSetup?.let { "Entry zone ${fmt(it.entryZone.lower)}–${fmt(it.entryZone.upper)}, stop ${fmt(it.stopLoss)}, TP1 ${fmt(it.targetPrices[0])}, TP2 ${fmt(it.targetPrices[1])}." }
            ?: "No valid short entry bracket could be constructed; no entry is proposed."
        val bearThesis = "Bearish scenario: close ${fmt(close)} vs EMA12 ${fmt(ema12Last)} / EMA26 ${fmt(ema26Last)}; rule score ${fmtScore(bearScore)}/100. $bearEntryText"
        val bearTriggers = if (bearSetup != null) listOf(
            "Bearish alignment holds while price stays below EMA26 ${fmt(ema26Last)}.",
            "Rally entry zone ${fmt(bearSetup.entryZone.lower)}–${fmt(bearSetup.entryZone.upper)} with a close back below the zone.",
            "Confirmation requires a close below nearest support ${fmt(supportLevel(swingLows, donchianLowerVal, rangeLow, close))}.",
        ) else listOf("No short trigger: bracket geometry unavailable.")

        val sidewaysThesis = "Sideways / no-trade scenario: bull score ${fmtScore(bullScore)}/100 vs bear score ${fmtScore(bearScore)}/100; " +
            "recent 20-bar range ${fmt(rangeLow)}–${fmt(rangeHigh)}; ADX ${adxVal?.let { fmt(it) } ?: "n/a"}. A sustained close outside the range invalidates the range view."
        val sidewaysTriggers = listOf(
            "A sustained close above ${fmt(rangeHigh)} would invalidate the no-trade stance.",
            "A sustained close below ${fmt(rangeLow)} would invalidate the no-trade stance.",
        )

        fun scenario(
            kind: ScenarioKind,
            thesis: String,
            triggers: List<String>,
            setup: BracketSetup?,
            invalidation: InvalidationCondition,
            score: Double,
            noTrade: Boolean,
            rrNote: String,
        ): Scenario = Scenario(
            kind = kind,
            thesis = thesis,
            triggerConditions = triggers,
            supportingEvidenceIds = supporting(kind),
            contradictingEvidenceIds = contradicting(kind),
            invalidation = invalidation,
            entryZone = setup?.entryZone,
            stopLoss = setup?.stopLoss,
            takeProfitZones = setup?.targetZones ?: emptyList(),
            riskRewardNote = rrNote,
            directionalConfidence = score.coerceIn(0.0, 100.0),
            setupQuality = (if (noTrade) score * 0.5 else score).coerceIn(0.0, 100.0),
            estimatedWinProbability = null,
            expiresAtEpochMs = expiresAt,
            noTradeRecommended = noTrade,
        )

        val bullScenario = scenario(
            kind = ScenarioKind.BULLISH,
            thesis = bullThesis,
            triggers = bullTriggers,
            setup = bullSetup,
            invalidation = InvalidationCondition(
                description = "Bullish scenario invalidated by a candle close below ${fmt(bullInvalidationLevel)}.",
                priceLevel = bullInvalidationLevel,
                candleIndexRule = "Close below invalidation level on the analysis timeframe.",
                confirmedByClose = true,
            ),
            score = bullScore,
            noTrade = bullSetup == null || bullScore < 60.0,
            rrNote = bullSetup?.let { "Risk ${fmt(it.riskPerUnit)} per unit; TP1 at 1.5R, TP2 at 2.5R. Rule-based levels; no costs, slippage or fills are modelled." }
                ?: "No bracket: risk/reward not computed.",
        )
        val bearScenario = scenario(
            kind = ScenarioKind.BEARISH,
            thesis = bearThesis,
            triggers = bearTriggers,
            setup = bearSetup,
            invalidation = InvalidationCondition(
                description = "Bearish scenario invalidated by a candle close above ${fmt(bearInvalidationLevel)}.",
                priceLevel = bearInvalidationLevel,
                candleIndexRule = "Close above invalidation level on the analysis timeframe.",
                confirmedByClose = true,
            ),
            score = bearScore,
            noTrade = bearSetup == null || bearScore < 60.0,
            rrNote = bearSetup?.let { "Risk ${fmt(it.riskPerUnit)} per unit; TP1 at 1.5R, TP2 at 2.5R. Rule-based levels; no costs, slippage or fills are modelled." }
                ?: "No bracket: risk/reward not computed.",
        )
        val sidewaysScenario = scenario(
            kind = ScenarioKind.SIDEWAYS_NO_TRADE,
            thesis = sidewaysThesis,
            triggers = sidewaysTriggers,
            setup = null,
            invalidation = InvalidationCondition(
                description = "No-trade stance invalidated by a sustained close outside the range ${fmt(rangeLow)}–${fmt(rangeHigh)}.",
                priceLevel = sidewaysInvalidationLevel,
                candleIndexRule = "Close outside the 20-bar range on the analysis timeframe.",
                confirmedByClose = true,
            ),
            score = sidewaysScore,
            noTrade = true,
            rrNote = "No trade bracket: range boundaries ${fmt(rangeLow)}–${fmt(rangeHigh)}; no entry proposed.",
        )
        val hypotheses = listOf(bullScenario, bearScenario, sidewaysScenario)

        // ---- Chart-native overlays --------------------------------------------------------------
        val overlays = ArrayList<ChartAnnotation>()
        val fromIdx = (lastIndex - 19).coerceAtLeast(0)
        val toIdx = lastIndex
        val floorPrice = max(close * 0.02, 1e-9)

        fun region(kind: ScenarioKind, zone: PriceZone, scenario: Scenario, idSuffix: String) {
            overlays += ScenarioRegion(
                id = "AI-REGION-$idSuffix",
                analysisId = analysisId,
                scenarioKind = kind,
                layer = AiLayer.SCENARIO_REGIONS,
                fromIndex = fromIdx,
                toIndex = toIdx,
                priceZone = zone,
                label = "${kind.label} zone",
                confidenceLabel = "Rule score ${fmtScore(scenario.directionalConfidence ?: 0.0)}/100 · uncalibrated",
                evidenceIds = scenario.supportingEvidenceIds.ifEmpty { listOf(EV_DATA) },
                expirationEpochMs = expiresAt,
            )
        }
        region(ScenarioKind.BULLISH, bullSetup?.entryZone ?: PriceZone(max(close - 0.5 * atr, floorPrice), max(close, floorPrice + 1e-9)), bullScenario, "BULLISH")
        region(ScenarioKind.BEARISH, bearSetup?.entryZone ?: PriceZone(close, close + 0.5 * atr), bearScenario, "BEARISH")
        region(ScenarioKind.SIDEWAYS_NO_TRADE, PriceZone(rangeLow, rangeHigh), sidewaysScenario, "SIDEWAYS")

        val selectedScenario = hypotheses.first { it.kind == selectedKind }
        val selectedSetup = if (selectedKind == ScenarioKind.BULLISH) bullSetup else if (selectedKind == ScenarioKind.BEARISH) bearSetup else null
        val selectedEvidenceIds = selectedScenario.supportingEvidenceIds.ifEmpty { listOf(EV_DATA) }
        if (selectedSetup != null) {
            overlays += LevelMark(
                id = "AI-ENTRY",
                analysisId = analysisId,
                levelKind = LevelKind.ENTRY,
                layer = AiLayer.ENTRY_ZONES,
                price = selectedSetup.entryMid,
                fromIndex = fromIdx,
                toIndex = toIdx,
                label = "Entry zone ${fmt(selectedSetup.entryZone.lower)}–${fmt(selectedSetup.entryZone.upper)} (demo rule)",
                scenarioKind = selectedKind,
                evidenceIds = selectedEvidenceIds,
                expirationEpochMs = expiresAt,
            )
            overlays += LevelMark(
                id = "AI-STOP",
                analysisId = analysisId,
                levelKind = LevelKind.STOP_LOSS,
                layer = AiLayer.STOP_LOSS,
                price = selectedSetup.stopLoss,
                fromIndex = fromIdx,
                toIndex = toIdx,
                label = "Stop loss (0.75x ATR buffer)",
                scenarioKind = selectedKind,
                evidenceIds = selectedEvidenceIds,
                expirationEpochMs = expiresAt,
            )
            selectedSetup.targetPrices.forEachIndexed { idx, price ->
                overlays += LevelMark(
                    id = "AI-TP${idx + 1}",
                    analysisId = analysisId,
                    levelKind = LevelKind.TAKE_PROFIT,
                    layer = AiLayer.TAKE_PROFIT,
                    price = price,
                    fromIndex = fromIdx,
                    toIndex = toIdx,
                    label = if (idx == 0) "TP1 · 1.5R" else "TP2 · 2.5R",
                    scenarioKind = selectedKind,
                    evidenceIds = selectedEvidenceIds,
                    expirationEpochMs = expiresAt,
                )
            }
        }
        if (selectedKind == ScenarioKind.SIDEWAYS_NO_TRADE || selectedSetup != null) {
            val invalidationPrice = (selectedScenario.invalidation.priceLevel ?: sidewaysInvalidationLevel).coerceAtLeast(1e-9)
            overlays += LevelMark(
                id = "AI-INVALIDATION",
                analysisId = analysisId,
                levelKind = LevelKind.INVALIDATION,
                layer = AiLayer.INVALIDATION,
                price = invalidationPrice,
                fromIndex = fromIdx,
                toIndex = toIdx,
                label = if (selectedKind == ScenarioKind.SIDEWAYS_NO_TRADE) {
                    "Range invalidation — close outside ${fmt(rangeLow)}–${fmt(rangeHigh)}"
                } else {
                    "Invalidation — close ${if (selectedKind == ScenarioKind.BULLISH) "below" else "above"} ${fmt(invalidationPrice)}"
                },
                scenarioKind = selectedKind,
                evidenceIds = selectedEvidenceIds,
                expirationEpochMs = expiresAt,
            )
        }

        val supportPrice = supportLevel(swingLows, donchianLowerVal, rangeLow, close).coerceAtLeast(1e-9)
        val resistancePrice = resistanceLevel(swingHighs, donchianUpperVal, rangeHigh, close).coerceAtLeast(1e-9)
        val keyEvidence = if (evidence.any { it.id == EV_STRUCTURE }) listOf(EV_STRUCTURE) else listOf(EV_DATA)
        overlays += LevelMark(
            id = "AI-SUPPORT",
            analysisId = analysisId,
            levelKind = LevelKind.SUPPORT,
            layer = AiLayer.KEY_LEVELS,
            price = supportPrice,
            fromIndex = fromIdx,
            toIndex = toIdx,
            label = "Support ${fmt(supportPrice)}",
            scenarioKind = null,
            evidenceIds = keyEvidence,
            expirationEpochMs = expiresAt,
        )
        overlays += LevelMark(
            id = "AI-RESISTANCE",
            analysisId = analysisId,
            levelKind = LevelKind.RESISTANCE,
            layer = AiLayer.KEY_LEVELS,
            price = resistancePrice,
            fromIndex = fromIdx,
            toIndex = toIdx,
            label = "Resistance ${fmt(resistancePrice)}",
            scenarioKind = null,
            evidenceIds = keyEvidence,
            expirationEpochMs = expiresAt,
        )
        val buySideLiquidity = max(max(resistancePrice, rangeHigh), donchianUpperVal)
        val sellSideLiquidity = min(min(supportPrice, rangeLow), donchianLowerVal).coerceAtLeast(1e-9)
        if (buySideLiquidity > close && buySideLiquidity.isFinite()) {
            overlays += LevelMark(
                id = "AI-LIQUIDITY-UP",
                analysisId = analysisId,
                levelKind = LevelKind.LIQUIDITY_TARGET,
                layer = AiLayer.LIQUIDITY_TARGETS,
                price = buySideLiquidity,
                fromIndex = fromIdx,
                toIndex = toIdx,
                label = "Buy-side liquidity target ${fmt(buySideLiquidity)}",
                scenarioKind = null,
                evidenceIds = keyEvidence,
                expirationEpochMs = expiresAt,
            )
        }
        if (sellSideLiquidity < close && sellSideLiquidity > 0.0) {
            overlays += LevelMark(
                id = "AI-LIQUIDITY-DOWN",
                analysisId = analysisId,
                levelKind = LevelKind.LIQUIDITY_TARGET,
                layer = AiLayer.LIQUIDITY_TARGETS,
                price = sellSideLiquidity,
                fromIndex = fromIdx,
                toIndex = toIdx,
                label = "Sell-side liquidity target ${fmt(sellSideLiquidity)}",
                scenarioKind = null,
                evidenceIds = keyEvidence,
                expirationEpochMs = expiresAt,
            )
        }

        // Pattern heuristic overlays (provisional/confirmed explicitly labelled).
        val patterns = ArrayList<PatternMarker>()
        val patternEvidence = if (evidence.any { it.id == EV_STRUCTURE }) listOf(EV_STRUCTURE, EV_DATA) else listOf(EV_DATA)
        val fvgCandidates = ArrayList<Triple<Int, PatternMarker, Boolean>>()
        for (i in 2..lastIndex) {
            val c0 = candles[i - 2]
            val c2 = candles[i]
            val bullGap = c2.low > c0.high
            val bearGap = c2.high < c0.low
            if (!bullGap && !bearGap) continue
            val zone = if (bullGap) PriceZone(c0.high, c2.low) else PriceZone(c2.high, c0.low)
            if (!zone.lower.isFinite() || !zone.upper.isFinite() || zone.lower <= 0.0 || zone.lower >= zone.upper) continue
            val confirmed = i < lastIndex
            val dir = if (bullGap) Direction.LONG else Direction.SHORT
            val marker = PatternMarker(
                id = "AI-PAT-FVG-$i",
                analysisId = analysisId,
                layer = AiLayer.PATTERNS,
                patternKind = PatternKind.FVG,
                direction = dir,
                fromIndex = i - 2,
                toIndex = i,
                priceZone = zone,
                label = "${if (bullGap) "Bullish" else "Bearish"} FVG candidate ${fmt(zone.lower)}–${fmt(zone.upper)} (heuristic; ${if (confirmed) "later bar present" else "provisional — awaits later-bar confirmation"})",
                confirmed = confirmed,
                evidenceIds = patternEvidence,
                expirationEpochMs = expiresAt,
            )
            fvgCandidates += Triple(i, marker, true)
        }
        fvgCandidates.takeLast(2).forEach { patterns += it.second }

        val recent10High = highs.takeLast(min(10, n)).max()
        val recent10Low = lows.takeLast(min(10, n)).min().coerceAtLeast(1e-9)
        if (recent10High - recent10Low <= atr * 1.2 && recent10High > recent10Low && lastIndex >= 9) {
            patterns += PatternMarker(
                id = "AI-PAT-CONSOLIDATION",
                analysisId = analysisId,
                layer = AiLayer.PATTERNS,
                patternKind = PatternKind.CONSOLIDATION,
                direction = Direction.NEUTRAL,
                fromIndex = lastIndex - 9,
                toIndex = lastIndex,
                priceZone = PriceZone(recent10Low, recent10High),
                label = "Tight 10-bar range ${fmt(recent10Low)}–${fmt(recent10High)} (range ${fmt(recent10High - recent10Low)} <= 1.2x ATR ${fmt(atr)}; heuristic)",
                confirmed = false,
                evidenceIds = (listOf(EV_VOLATILITY) + patternEvidence).distinct(),
                expirationEpochMs = expiresAt,
            )
        }
        val pullbackFrom = (lastIndex - 5).coerceAtLeast(0)
        if (selectedKind == ScenarioKind.BULLISH && lastLow <= ema12Last + 0.25 * atr && close > ema12Last) {
            val lower = max(min(lastLow, ema12Last), 1e-9)
            val upper = max(lastLow, ema12Last) + 0.25 * atr
            if (lower <= upper) {
                patterns += PatternMarker(
                    id = "AI-PAT-PULLBACK",
                    analysisId = analysisId,
                    layer = AiLayer.PATTERNS,
                    patternKind = PatternKind.TREND_PULLBACK,
                    direction = Direction.LONG,
                    fromIndex = pullbackFrom,
                    toIndex = lastIndex,
                    priceZone = PriceZone(lower, upper),
                    label = "Bullish pullback near EMA12 ${fmt(ema12Last)} with close ${fmt(close)} reclaimed (heuristic)",
                    confirmed = true,
                    evidenceIds = (listOf(EV_TREND, EV_STRUCTURE)).distinct(),
                    expirationEpochMs = expiresAt,
                )
            }
        } else if (selectedKind == ScenarioKind.BEARISH && lastHigh >= ema12Last - 0.25 * atr && close < ema12Last) {
            val lower = (min(lastHigh, ema12Last) - 0.25 * atr).coerceAtLeast(1e-9)
            val upper = max(lastHigh, ema12Last)
            if (lower <= upper) {
                patterns += PatternMarker(
                    id = "AI-PAT-PULLBACK",
                    analysisId = analysisId,
                    layer = AiLayer.PATTERNS,
                    patternKind = PatternKind.TREND_PULLBACK,
                    direction = Direction.SHORT,
                    fromIndex = pullbackFrom,
                    toIndex = lastIndex,
                    priceZone = PriceZone(lower, upper),
                    label = "Bearish pullback near EMA12 ${fmt(ema12Last)} with close ${fmt(close)} rejected (heuristic)",
                    confirmed = true,
                    evidenceIds = (listOf(EV_TREND, EV_STRUCTURE)).distinct(),
                    expirationEpochMs = expiresAt,
                )
            }
        }

        evidence.filter { it.candleIndices.isNotEmpty() }.forEach { ev ->
            val idx = ev.candleIndices.last().coerceIn(0, lastIndex)
            val price = candles[idx].close.takeIf { it.isFinite() && it > 0.0 } ?: close
            overlays += EvidenceMarker(
                id = "AI-EV-MARKER-${ev.id}",
                analysisId = analysisId,
                layer = AiLayer.EVIDENCE_MARKERS,
                candleIndex = idx,
                price = price,
                roleId = ev.roleId,
                label = ev.claim.take(120),
                kind = ev.kind,
                evidenceId = ev.id,
                expirationEpochMs = expiresAt,
            )
        }
        overlays += patterns

        val patternConfidence = if (patterns.isNotEmpty()) 55.0 else null
        val directionalConfidence = when (selectedKind) {
            ScenarioKind.BULLISH -> bullScore
            ScenarioKind.BEARISH -> bearScore
            ScenarioKind.SIDEWAYS_NO_TRADE -> sidewaysScore
        }
        val setupQuality = when (selectedKind) {
            ScenarioKind.BULLISH -> if (bullScenario.noTradeRecommended) bullScore * 0.5 else bullScore
            ScenarioKind.BEARISH -> if (bearScenario.noTradeRecommended) bearScore * 0.5 else bearScore
            ScenarioKind.SIDEWAYS_NO_TRADE -> sidewaysScore
        }
        val confidence = ConfidenceSet(
            patternConfidence = patternConfidence,
            directionalConfidence = directionalConfidence.coerceIn(0.0, 100.0),
            setupQuality = setupQuality.coerceIn(0.0, 100.0),
            estimatedWinProbability = null,
            dataQuality = dataQualityScore,
            modelConfidence = null,
        )

        // ---- Final decision (never ENTER in Phase 2.1 demo mode) --------------------------------
        val finalDecision: SignalDecision
        val finalDecisionReason: String
        when {
            riskDecision.vetoed -> {
                finalDecision = SignalDecision.NO_DECISION
                finalDecisionReason = "No decision: risk verdict ${riskVerdict.label} vetoes action. ${riskReasons.first()}"
            }
            selectedKind == ScenarioKind.SIDEWAYS_NO_TRADE -> {
                finalDecision = SignalDecision.WAIT
                finalDecisionReason = "Wait / no-trade: bull rule score ${fmtScore(bullScore)}/100 vs bear ${fmtScore(bearScore)}/100 is not decisive or no valid bracket exists. Deterministic demo rules only; not live-actionable."
            }
            else -> {
                finalDecision = SignalDecision.WAIT
                val bias = if (selectedKind == ScenarioKind.BULLISH) "bullish" else "bearish"
                val score = if (selectedKind == ScenarioKind.BULLISH) bullScore else bearScore
                finalDecisionReason = "Wait for confirmation: rules indicate a $bias bias (${fmtScore(score)}/100), but win probability is uncalibrated, risk verdict is ${riskVerdict.label} and the Phase 2.1 engine is demo-only and not live-actionable."
            }
        }

        // ---- Role runs (every one of the 17 roles gets an honest status) ------------------------
        val executed = LinkedHashMap<AiRoleId, Pair<String, List<String>>>()
        val skipped = LinkedHashMap<AiRoleId, String>()
        val notConfigured = LinkedHashMap<AiRoleId, String>(externalNotConfigured)

        executed[AiRoleId.CHIEF_INTELLIGENCE_ORCHESTRATOR] =
            "Orchestrated 17 bounded roles: deterministic local rule roles ran with no AI model; unconfigured roles are marked NOT_CONFIGURED and directional output is held at WAIT/NO_DECISION because the engine is demo-only and uncalibrated." to listOf(EV_DATA)
        executed[AiRoleId.MARKET_PERCEPTION] =
            "Last close ${fmt(close)}; $n-bar range ${fmt(rangeLow)}–${fmt(rangeHigh)}; regime: $regime." to listOf(EV_TREND, EV_VOLATILITY)
        executed[AiRoleId.MARKET_REGIME_ANALYST] =
            "Regime: $regime (rule classification, uncalibrated)." to listOf(EV_TREND, EV_VOLATILITY)
        executed[AiRoleId.MARKET_STRUCTURE_ANALYST] = structureClaim to listOf(EV_STRUCTURE)
        executed[AiRoleId.ICT_SMC_ANALYST] = (
            if (fvgCandidates.isNotEmpty()) {
                "Detected ${fvgCandidates.size} FVG candidate(s) as rule-based heuristics (provisional unless a later bar exists). These are not objective facts and not D13-15/16-approved definitions."
            } else {
                "No qualified heuristic ICT/SMC setup in the candle range; no overlay was invented."
            }
            ) to (if (fvgCandidates.isNotEmpty()) patternEvidence else listOf(EV_STRUCTURE))
        val patternSummary: String = if (patterns.isNotEmpty()) {
            val names = patterns.joinToString(", ") { it.patternKind.name }
            val confidenceText = if (patternConfidence != null) fmtScore(patternConfidence) + "/100 (uncalibrated)" else "n/a"
            "Pattern candidates: ${patterns.size} ($names); pattern confidence $confidenceText."
        } else {
            "Pattern candidates: 0; none detected, pattern confidence withheld."
        }
        executed[AiRoleId.PATTERN_INTELLIGENCE] = patternSummary to listOf(EV_DATA)
        executed[AiRoleId.TREND_MOMENTUM_ANALYST] = trendClaim to listOf(EV_TREND, EV_MOMENTUM)
        executed[AiRoleId.VOLATILITY_ANALYST] = volatilityClaim to listOf(EV_VOLATILITY)
        if (hasVolume) {
            executed[AiRoleId.VOLUME_FLOW_ANALYST] = (volumeClaim ?: "Volume data present.") to listOf(EV_VOLUME)
        } else {
            skipped[AiRoleId.VOLUME_FLOW_ANALYST] = "Skipped: feed has no volume data; order flow/delta/footprint is NOT AVAILABLE from OHLC alone."
        }
        executed[AiRoleId.QUANT_STATISTICIAN] =
            "Data quality ${fmt1(dataQualityScore)}/100 across $n bars; OHLC integrity passed; calibration sample size 0 — win probability withheld." to listOf(EV_DATA)
        executed[AiRoleId.RISK_INTELLIGENCE] = riskClaim to listOf(EV_RISK)
        executed[AiRoleId.ADVERSARIAL_CRITIC] = contrarianClaim to listOf(EV_CONTRARIAN)
        executed[AiRoleId.FINAL_DECISION_ENGINE] = finalDecisionReason to listOf(EV_RISK)
        if (!request.strategyVersion.isNullOrBlank()) {
            executed[AiRoleId.STRATEGY_RESEARCHER] =
                "Attached strategy version ${request.strategyVersion}; this engine reports rule alignment only and makes no performance or out-of-sample claim." to listOf(EV_TREND)
        } else {
            notConfigured[AiRoleId.STRATEGY_RESEARCHER] =
                "NOT_CONFIGURED: no strategy version is bound to this analysis; no strategy validation is claimed."
        }

        val roleRuns = buildRoleRuns(executed, skipped, notConfigured)

        val warnings = ArrayList<String>()
        warnings += "Deterministic demo rule engine ($ENGINE_PROVIDER_LABEL): no AI model or AI provider was called (D13-06/D13-07 UNDECIDED)."
        warnings += "Not financial advice. Output is not live-actionable; live trading is not implemented."
        warnings += "Estimated win probability withheld: no calibration evidence or sample exists."
        warnings += "Macro/calendar and cross-asset context are NOT_CONFIGURED."
        if (request.isSyntheticInput) {
            warnings += "Input candles are synthetic/demo data from feed '${request.feedId}' (${request.feedSourceLabel}); this is not a live market feed."
        }
        if (hasVolume) warnings += "Volume semantics: synthetic fixture volume; never treated as centralized exchange volume."
        if (highVolatility) warnings += "Volatility warning: ATR is ${fmt(atrPct)}% of price."
        if (conflicting) warnings += "Directional conflict: bull ${fmtScore(bullScore)}/100 vs bear ${fmtScore(bearScore)}/100."
        if (request.strategyVersion.isNullOrBlank()) warnings += "No strategy version bound; strategy validation and out-of-sample evidence are not claimed."

        return MarketAnalysis(
            analysisId = analysisId,
            provenance = provenance,
            regime = regime,
            regimeConfidenceLabel = regimeConfidenceLabel,
            hypotheses = hypotheses,
            selectedScenarioKind = selectedKind,
            overlays = overlays,
            evidence = evidence,
            roleRuns = roleRuns,
            riskDecision = riskDecision,
            finalDecision = finalDecision,
            finalDecisionReason = finalDecisionReason,
            actionableForLiveTrading = false,
            dataQualityScore = dataQualityScore,
            confidence = confidence,
            warnings = warnings,
            layerVisibility = AiLayer.entries.associateWith { true },
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Insufficient / invalid data path
    // ---------------------------------------------------------------------------------------------

    private fun notEvaluatedAnalysis(
        request: IntelligenceRequest,
        provenance: AnalysisProvenance,
        integrityOk: Boolean,
        expiresAt: Long,
    ): MarketAnalysis {
        val analysisId = provenance.analysisId
        val reason = if (!integrityOk) {
            "Data integrity check failed: non-finite, non-positive or inconsistent OHLC values."
        } else {
            "Insufficient history: ${request.candles.size} bars; at least $MIN_BARS_FOR_ANALYSIS valid bars are required."
        }
        val evId = EV_INSUFFICIENT
        val evidence = listOf(
            EvidenceRef(
                id = evId,
                roleId = AiRoleId.QUANT_STATISTICIAN,
                claim = reason,
                kind = EvidenceKind.MISSING,
                candleIndices = emptyList(),
                priceLevels = emptyList(),
                indicatorRefs = emptyList(),
                supportsScenario = ScenarioKind.SIDEWAYS_NO_TRADE,
            )
        )
        val invalidation = InvalidationCondition(
            description = "No invalidation level: the analysis was not evaluated.",
            priceLevel = null,
            candleIndexRule = "Not evaluated",
            confirmedByClose = false,
        )
        fun neutralScenario(kind: ScenarioKind, thesis: String) = Scenario(
            kind = kind,
            thesis = thesis,
            triggerConditions = emptyList(),
            supportingEvidenceIds = emptyList(),
            contradictingEvidenceIds = listOf(evId),
            invalidation = invalidation,
            entryZone = null,
            stopLoss = null,
            takeProfitZones = emptyList(),
            riskRewardNote = "Not evaluated",
            directionalConfidence = null,
            setupQuality = null,
            estimatedWinProbability = null,
            expiresAtEpochMs = expiresAt,
            noTradeRecommended = true,
        )
        val hypotheses = listOf(
            neutralScenario(ScenarioKind.BULLISH, "Bullish setup not evaluated: $reason"),
            neutralScenario(ScenarioKind.BEARISH, "Bearish setup not evaluated: $reason"),
            neutralScenario(ScenarioKind.SIDEWAYS_NO_TRADE, "No-trade: $reason"),
        )
        val verdict = if (integrityOk) RiskVerdict.UNKNOWN else RiskVerdict.BLOCKED
        val riskDecision = RiskVetoDecision(
            verdict = verdict,
            reasons = listOf(
                reason,
                "Risk Engine retains veto authority; ${verdict.label} never counts as PASS and blocks any directional decision.",
            ),
            policyVersion = RISK_POLICY_VERSION,
            hasVetoAuthority = true,
            vetoed = true,
        )
        val finalReason = "No decision: $reason Risk verdict ${verdict.label}. The deterministic demo engine never emits live-actionable entries."
        val executed = LinkedHashMap<AiRoleId, Pair<String, List<String>>>()
        executed[AiRoleId.CHIEF_INTELLIGENCE_ORCHESTRATOR] = "Orchestrated 17 bounded roles: mandatory data check failed; directional analysis withheld." to listOf(evId)
        executed[AiRoleId.QUANT_STATISTICIAN] = reason to listOf(evId)
        executed[AiRoleId.RISK_INTELLIGENCE] = "Risk verdict ${verdict.label}: $reason" to listOf(evId)
        executed[AiRoleId.ADVERSARIAL_CRITIC] = "Critique: no evidence exists to argue for any scenario; a directional conclusion is withheld." to listOf(evId)
        executed[AiRoleId.FINAL_DECISION_ENGINE] = finalReason to listOf(evId)
        val notConfigured = LinkedHashMap<AiRoleId, String>(externalNotConfigured)
        if (!request.strategyVersion.isNullOrBlank()) {
            executed[AiRoleId.STRATEGY_RESEARCHER] = "Strategy version ${request.strategyVersion} attached, but analysis not evaluated because mandatory data is missing." to listOf(evId)
        } else {
            notConfigured[AiRoleId.STRATEGY_RESEARCHER] = "NOT_CONFIGURED: no strategy version is bound; no strategy validation is claimed."
        }
        val skipped = LinkedHashMap<AiRoleId, String>()
        AiRoleId.entries.forEach { role ->
            if (!executed.containsKey(role) && !notConfigured.containsKey(role)) {
                skipped[role] = "Skipped: $reason"
            }
        }
        val roleRuns = buildRoleRuns(executed, skipped, notConfigured)
        val warnings = ArrayList<String>()
        warnings += "Deterministic demo rule engine ($ENGINE_PROVIDER_LABEL): no AI model or AI provider was called (D13-06/D13-07 UNDECIDED)."
        warnings += "Not financial advice. Output is not live-actionable; live trading is not implemented."
        warnings += reason
        warnings += "Estimated win probability withheld: no calibration evidence or sample exists."

        return MarketAnalysis(
            analysisId = analysisId,
            provenance = provenance,
            regime = "Not evaluated — insufficient or invalid data",
            regimeConfidenceLabel = "Not evaluated",
            hypotheses = hypotheses,
            selectedScenarioKind = ScenarioKind.SIDEWAYS_NO_TRADE,
            overlays = emptyList(),
            evidence = evidence,
            roleRuns = roleRuns,
            riskDecision = riskDecision,
            finalDecision = SignalDecision.NO_DECISION,
            finalDecisionReason = finalReason,
            actionableForLiveTrading = false,
            dataQualityScore = 0.0,
            confidence = ConfidenceSet(
                patternConfidence = null,
                directionalConfidence = null,
                setupQuality = null,
                estimatedWinProbability = null,
                dataQuality = 0.0,
                modelConfidence = null,
            ),
            warnings = warnings,
            layerVisibility = AiLayer.entries.associateWith { true },
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Shared helpers
    // ---------------------------------------------------------------------------------------------

    private fun buildRoleRuns(
        executed: Map<AiRoleId, Pair<String, List<String>>>,
        skipped: Map<AiRoleId, String>,
        notConfigured: Map<AiRoleId, String>,
    ): List<RoleRunResult> = AiRoleId.entries.map { role ->
        when {
            executed.containsKey(role) -> {
                val (summary, refs) = executed.getValue(role)
                RoleRunResult(role, RoleRunStatus.RAN_RULES, ENGINE_PROVIDER_LABEL, summary, refs)
            }
            notConfigured.containsKey(role) -> RoleRunResult(
                roleId = role,
                status = RoleRunStatus.NOT_CONFIGURED,
                providerLabel = NOT_CONFIGURED_PROVIDER_LABEL,
                outputSummary = notConfigured.getValue(role),
                evidenceRefs = emptyList(),
            )
            else -> RoleRunResult(
                roleId = role,
                status = RoleRunStatus.SKIPPED_NO_DATA,
                providerLabel = ENGINE_PROVIDER_LABEL,
                outputSummary = skipped[role] ?: "Skipped: required input data is not available.",
                evidenceRefs = emptyList(),
            )
        }
    }

    private fun validateCandles(candles: List<Candle>): Boolean {
        var prevTime = Long.MIN_VALUE
        for (c in candles) {
            if (!c.openTimeEpochMs.isFiniteTime() || c.openTimeEpochMs <= 0L) return false
            if (c.openTimeEpochMs <= prevTime) return false
            prevTime = c.openTimeEpochMs
            if (!c.open.isFinite() || !c.high.isFinite() || !c.low.isFinite() || !c.close.isFinite() || !c.volume.isFinite()) return false
            if (c.open <= 0.0 || c.high <= 0.0 || c.low <= 0.0 || c.close <= 0.0) return false
            if (c.volume < 0.0) return false
            if (c.high < max(c.open, c.close) || c.low > min(c.open, c.close) || c.high < c.low) return false
        }
        return true
    }

    private fun Long.isFiniteTime(): Boolean = this != Long.MIN_VALUE && this != Long.MAX_VALUE

    private fun registrySeries(candles: List<Candle>, id: String, key: String): List<Double?> {
        return runCatching {
            val defaults = IndicatorRegistry.defaultParams(id)
            val result = IndicatorRegistry.compute(id, IndicatorInput(candles, defaults))
            result?.output(key)?.takeIf { it.size == candles.size }
        }.getOrNull() ?: emptyList()
    }

    private fun localSma(values: List<Double>, period: Int): List<Double?> {
        if (values.isEmpty()) return emptyList()
        val out = ArrayList<Double?>(values.size)
        var sum = 0.0
        for (i in values.indices) {
            sum += values[i]
            if (i >= period) sum -= values[i - period]
            out.add(if (i >= period - 1) sum / period else null)
        }
        return out
    }

    private fun localEma(values: List<Double>, period: Int): List<Double?> {
        if (values.isEmpty()) return emptyList()
        val k = 2.0 / (period + 1)
        val out = ArrayList<Double?>(values.size)
        var prev = values.first()
        for (i in values.indices) {
            prev = if (i == 0) values[i] else values[i] * k + prev * (1 - k)
            out.add(if (i >= period - 1) prev else null)
        }
        return out
    }

    private fun rawEma(values: List<Double>, period: Int): List<Double> {
        if (values.isEmpty()) return emptyList()
        val k = 2.0 / (period + 1)
        val out = ArrayList<Double>(values.size)
        var prev = values.first()
        for (i in values.indices) {
            prev = if (i == 0) values[i] else values[i] * k + prev * (1 - k)
            out.add(prev)
        }
        return out
    }

    private fun localMacdHistogram(closes: List<Double>): List<Double?> {
        if (closes.isEmpty()) return emptyList()
        val fast = rawEma(closes, 12)
        val slow = rawEma(closes, 26)
        val macd = closes.indices.map { fast[it] - slow[it] }
        val signal = rawEma(macd, 9)
        return closes.indices.map { macd[it] - signal[it] }
    }

    private fun localRsi(closes: List<Double>, period: Int): List<Double?> {
        if (closes.isEmpty()) return emptyList()
        val out = ArrayList<Double?>(closes.size)
        var avgGain = 0.0
        var avgLoss = 0.0
        for (i in closes.indices) {
            if (i == 0) {
                out.add(null)
                continue
            }
            val change = closes[i] - closes[i - 1]
            val gain = max(change, 0.0)
            val loss = max(-change, 0.0)
            if (i <= period) {
                avgGain += gain / period
                avgLoss += loss / period
                out.add(if (i == period) rsiFrom(avgGain, avgLoss) else null)
            } else {
                avgGain = (avgGain * (period - 1) + gain) / period
                avgLoss = (avgLoss * (period - 1) + loss) / period
                out.add(rsiFrom(avgGain, avgLoss))
            }
        }
        return out
    }

    private fun rsiFrom(avgGain: Double, avgLoss: Double): Double =
        if (avgLoss == 0.0) {
            if (avgGain == 0.0) 50.0 else 100.0
        } else {
            100.0 - 100.0 / (1.0 + avgGain / avgLoss)
        }

    private fun localAtr(candles: List<Candle>, period: Int): List<Double?> {
        if (candles.isEmpty()) return emptyList()
        val trs = ArrayList<Double>(candles.size)
        for (i in candles.indices) {
            val c = candles[i]
            val tr = if (i == 0) {
                c.high - c.low
            } else {
                max(c.high - c.low, max(abs(c.high - candles[i - 1].close), abs(c.low - candles[i - 1].close)))
            }
            trs.add(if (tr.isFinite()) tr else 0.0)
        }
        val out = ArrayList<Double?>(candles.size)
        var atr: Double? = null
        var sum = 0.0
        for (i in trs.indices) {
            if (i < period) {
                sum += trs[i]
                if (i == period - 1) {
                    atr = sum / period
                    out.add(atr)
                } else {
                    out.add(null)
                }
            } else {
                val prev = atr ?: trs[i]
                atr = (prev * (period - 1) + trs[i]) / period
                out.add(atr)
            }
        }
        return out
    }

    private fun localObv(candles: List<Candle>): List<Double?> {
        if (candles.isEmpty()) return emptyList()
        val out = ArrayList<Double?>(candles.size)
        var running = 0.0
        for (i in candles.indices) {
            if (i > 0) {
                val vol = if (candles[i].volume.isFinite()) candles[i].volume else 0.0
                running += when {
                    candles[i].close > candles[i - 1].close -> vol
                    candles[i].close < candles[i - 1].close -> -vol
                    else -> 0.0
                }
            }
            out.add(running)
        }
        return out
    }

    // Support/resistance helpers relative to the latest close are used in levels and triggers.
    private fun resistanceLevel(swingHighs: List<Swing>, donchianUpper: Double, rangeHigh: Double, close: Double): Double {
        val above = swingHighs.map { it.price }.filter { it > close }
        return above.minOrNull() ?: max(donchianUpper, rangeHigh)
    }

    private fun supportLevel(swingLows: List<Swing>, donchianLower: Double, rangeLow: Double, close: Double): Double {
        val below = swingLows.map { it.price }.filter { it < close }
        return below.maxOrNull() ?: min(donchianLower, rangeLow)
    }

    private fun buildLongSetup(close: Double, atr: Double): BracketSetup? {
        if (!close.isFinite() || close <= 0.0) return null
        val a = if (atr.isFinite() && atr > 0.0) atr else close * 0.002
        val floor = max(close * 0.02, 1e-9)
        val eLo = max(close - 0.75 * a, floor)
        val eHi = close - 0.25 * a
        if (!eLo.isFinite() || !eHi.isFinite() || eHi < eLo) return null
        val mid = (eLo + eHi) / 2.0
        val stop = max(eLo - 0.75 * a, floor * 0.5)
        if (stop >= eLo) return null
        val risk = mid - stop
        if (!risk.isFinite() || risk <= 0.0) return null
        val tp1 = mid + 1.5 * risk
        val tp2 = mid + 2.5 * risk
        if (!tp1.isFinite() || !tp2.isFinite()) return null
        val zones = ArrayList<PriceZone>(2)
        for (tp in listOf(tp1, tp2)) {
            val gap = tp - eHi
            if (gap <= 0.0) return null
            val w = min(a * 0.05, gap * 0.25).coerceAtLeast(tp * 1e-6)
            val lower = max(tp - w, tp * 0.5)
            val upper = tp + w
            if (lower <= eHi || lower > upper) return null
            zones += PriceZone(lower, upper)
        }
        return BracketSetup(
            entryZone = PriceZone(eLo, eHi),
            entryMid = mid,
            stopLoss = stop,
            targetPrices = listOf(tp1, tp2),
            targetZones = zones,
            riskPerUnit = risk,
            direction = ScenarioKind.BULLISH,
        )
    }

    private fun buildShortSetup(close: Double, atr: Double): BracketSetup? {
        if (!close.isFinite() || close <= 0.0) return null
        val a = if (atr.isFinite() && atr > 0.0) atr else close * 0.002
        val floor = max(close * 0.02, 1e-9)
        val eLo = close + 0.25 * a
        val eHi = min(close + 0.75 * a, close * 50.0)
        if (!eLo.isFinite() || !eHi.isFinite() || eHi < eLo) return null
        val mid = (eLo + eHi) / 2.0
        val stop = eHi + 0.75 * a
        if (!stop.isFinite() || stop <= eHi) return null
        val risk = stop - mid
        if (!risk.isFinite() || risk <= 0.0) return null
        val tp1 = mid - 1.5 * risk
        val tp2 = mid - 2.5 * risk
        if (!tp1.isFinite() || !tp2.isFinite()) return null
        if (tp1 <= floor || tp2 <= floor) return null
        val zones = ArrayList<PriceZone>(2)
        for (tp in listOf(tp1, tp2)) {
            if (tp <= 0.0 || tp >= eLo) return null
            val gap = eLo - tp
            val w = min(a * 0.05, gap * 0.25).coerceAtLeast(tp * 1e-6)
            val lower = tp - w
            val upper = tp + w
            if (lower <= 0.0 || upper >= eLo || lower > upper) return null
            zones += PriceZone(lower, upper)
        }
        return BracketSetup(
            entryZone = PriceZone(eLo, eHi),
            entryMid = mid,
            stopLoss = stop,
            targetPrices = listOf(tp1, tp2),
            targetZones = zones,
            riskPerUnit = risk,
            direction = ScenarioKind.BEARISH,
        )
    }

    private fun sanitize(text: String): String = text.map { ch ->
        if (ch.isLetterOrDigit() || ch == '_' || ch == '-') ch else '_'
    }.joinToString("").ifBlank { "NA" }

    private fun fmt(value: Double): String {
        if (!value.isFinite()) return "n/a"
        val magnitude = abs(value)
        val decimals = when {
            magnitude >= 1000.0 -> 2
            magnitude >= 10.0 -> 3
            magnitude >= 1.0 -> 4
            else -> return PriceFormatter.text(value)
        }
        return String.format(Locale.US, "%.${decimals}f", value)
    }

    private fun fmtScore(value: Double): String = String.format(Locale.US, "%.0f", value)

    private fun fmt1(value: Double): String = String.format(Locale.US, "%.1f", value)

    private data class Swing(val index: Int, val price: Double)

    private data class BracketSetup(
        val entryZone: PriceZone,
        val entryMid: Double,
        val stopLoss: Double,
        val targetPrices: List<Double>,
        val targetZones: List<PriceZone>,
        val riskPerUnit: Double,
        val direction: ScenarioKind,
    )

    companion object {
        const val MIN_BARS_FOR_ANALYSIS = 30
        const val ENGINE_ID = "fot.local.deterministic-rules"
        const val ENGINE_VERSION = "0.1.0"
        const val ENGINE_PROVIDER_LABEL = "LOCAL_DETERMINISTIC_RULES v0.1 — no AI model or provider call"
        const val NOT_CONFIGURED_PROVIDER_LABEL = "NOT_CONFIGURED — no external provider or model call (D13-06/D13-07 UNDECIDED)"
        const val RISK_POLICY_VERSION = "FOT-RISK-DEMO-0.1"

        private const val EV_DATA = "EV-DATA"
        private const val EV_TREND = "EV-TREND"
        private const val EV_MOMENTUM = "EV-MOMENTUM"
        private const val EV_STRUCTURE = "EV-STRUCTURE"
        private const val EV_VOLATILITY = "EV-VOLATILITY"
        private const val EV_VOLUME = "EV-VOLUME"
        private const val EV_CONTRARIAN = "EV-CONTRARIAN"
        private const val EV_RISK = "EV-RISK"
        private const val EV_MISSING_MACRO = "EV-MISSING-MACRO"
        private const val EV_MISSING_CROSS = "EV-MISSING-CROSS"
        private const val EV_INSUFFICIENT = "EV-INSUFFICIENT"

        private val externalNotConfigured: Map<AiRoleId, String> = mapOf(
            AiRoleId.MACRO_CONTEXT_ANALYST to "NOT_CONFIGURED: no economic calendar or macro data provider is approved (D13 decisions open); event risk is unknown.",
            AiRoleId.CROSS_ASSET_ANALYST to "NOT_CONFIGURED: no aligned cross-asset feed was supplied; correlation and relative-strength context is unavailable.",
            AiRoleId.LEARNING_INTELLIGENCE to "NOT_CONFIGURED: no calibration or learning memory store exists; win probability and learned confidence adjustments are withheld.",
        )
    }
}
