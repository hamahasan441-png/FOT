package com.fot.core.fixtures

import com.fot.core.charts.SyntheticCandles
import com.fot.core.model.AgentRun
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.ConnectionState
import com.fot.core.model.DataFreshness
import com.fot.core.model.Direction
import com.fot.core.model.EvidenceItem
import com.fot.core.model.EvidenceKind
import com.fot.core.model.FeedStatus
import com.fot.core.model.Hypothesis
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.MarketStatus
import com.fot.core.model.Quote
import com.fot.core.model.RiskAssessmentRecord
import com.fot.core.model.RiskVerdict
import com.fot.core.model.SignalDecision
import com.fot.core.model.SignalStatus
import com.fot.core.model.SignalSummary
import com.fot.core.model.StrategySummary
import com.fot.core.model.Timeframe
import com.fot.core.model.TradePlanDraft
import com.fot.core.model.Venue
import com.fot.core.model.VirtualAccountSummary
import com.fot.core.model.VirtualOrderState
import com.fot.core.model.VirtualOrderSummary
import com.fot.core.model.VirtualPositionSummary
import com.fot.core.model.WatchlistRow

/**
 * Synthetic, deterministic demonstration fixtures for Phase 2.
 * These are NOT market data, NOT broker data and NOT performance results.
 * Every screen must show the DEMO / SYNTHETIC label wherever these values appear.
 */
object SyntheticFixtures {
    /** 2026-12-15T00:00:00Z. Fixed so screenshots and tests are reproducible. */
    const val AS_OF_EPOCH_MS: Long = 1_797_292_800_000L
    const val AS_OF_LABEL: String = "15 Dec 2026 · 00:00 UTC"
    const val DEMO_TAG: String = "DEMO · SYNTHETIC DATA"

    // Demo universe only. D13-17 (initial supported instruments) remains UNDECIDED.
    val eurusd = Instrument(InstrumentId("EURUSD"), "EUR/USD", "Euro / US Dollar", AssetClass.FX, "USD", 5, 0.00001)
    val xauusd = Instrument(InstrumentId("XAUUSD"), "XAU/USD", "Gold / US Dollar", AssetClass.METAL, "USD", 2, 0.01)
    val nas100 = Instrument(InstrumentId("NAS100"), "NAS100", "US Tech 100 (demo index)", AssetClass.INDEX, "USD", 1, 0.1)
    val btcusd = Instrument(InstrumentId("BTCUSD"), "BTC/USD", "Bitcoin / US Dollar (demo)", AssetClass.CRYPTO, "USD", 0, 0.5)
    val instruments: List<Instrument> = listOf(eurusd, xauusd, nas100, btcusd)
    val defaultInstrument: Instrument = eurusd

    private val baseQuotes: Map<InstrumentId, Quote> = mapOf(
        eurusd.id to Quote(eurusd.id, bid = 1.08352, ask = 1.08368, last = 1.08360, changePercent = 0.24, asOfEpochMs = AS_OF_EPOCH_MS, freshness = DataFreshness.FRESH),
        xauusd.id to Quote(xauusd.id, bid = 4312.10, ask = 4312.90, last = 4312.50, changePercent = 0.81, asOfEpochMs = AS_OF_EPOCH_MS, freshness = DataFreshness.FRESH),
        nas100.id to Quote(nas100.id, bid = 25184.5, ask = 25186.5, last = 25185.0, changePercent = 0.42, asOfEpochMs = AS_OF_EPOCH_MS, freshness = DataFreshness.DELAYED),
        btcusd.id to Quote(btcusd.id, bid = 86420.0, ask = 86440.0, last = 86430.0, changePercent = -1.12, asOfEpochMs = AS_OF_EPOCH_MS, freshness = DataFreshness.STALE),
    )

    fun quote(instrument: Instrument, freshness: DataFreshness? = null): Quote {
        val q = baseQuotes.getValue(instrument.id)
        return if (freshness == null) q else q.copy(freshness = freshness)
    }

    fun watchlist(
        offline: Boolean = false,
        stale: Boolean = false,
    ): List<WatchlistRow> = listOf(
        WatchlistRow(eurusd, quote(eurusd).copy(freshness = if (offline || stale) DataFreshness.STALE else DataFreshness.FRESH), if (offline) MarketStatus.UNKNOWN else MarketStatus.OPEN, alertEnabled = true),
        WatchlistRow(xauusd, quote(xauusd).copy(freshness = if (offline || stale) DataFreshness.STALE else DataFreshness.FRESH), if (offline) MarketStatus.UNKNOWN else MarketStatus.OPEN, alertEnabled = true),
        WatchlistRow(nas100, quote(nas100).copy(freshness = if (offline) DataFreshness.UNAVAILABLE else DataFreshness.DELAYED), if (offline) MarketStatus.UNKNOWN else MarketStatus.OPEN, alertEnabled = false),
        WatchlistRow(btcusd, quote(btcusd).copy(freshness = if (offline) DataFreshness.STALE else DataFreshness.STALE), if (offline) MarketStatus.UNKNOWN else MarketStatus.OPEN, alertEnabled = false),
    )

    fun feedStatus(
        freshness: DataFreshness = DataFreshness.FRESH,
        connection: ConnectionState = ConnectionState.SYNTHETIC,
    ): FeedStatus = FeedStatus(
        feedName = "Synthetic demo feed",
        connection = connection,
        freshness = freshness,
        asOfLabel = AS_OF_LABEL,
        isSynthetic = true,
    )

    fun startPrice(instrument: Instrument): Double = when (instrument.id) {
        eurusd.id -> 1.0850
        xauusd.id -> 4_302.0
        nas100.id -> 25_140.0
        btcusd.id -> 86_900.0
        else -> 100.0
    }

    fun volatility(instrument: Instrument): Double = when (instrument.id) {
        eurusd.id -> 0.00045
        xauusd.id -> 0.00080
        nas100.id -> 0.00070
        btcusd.id -> 0.00160
        else -> 0.0009
    }

    fun candles(instrument: Instrument, timeframe: Timeframe, count: Int = 180): List<Candle> =
        SyntheticCandles.generate(
            count = count,
            timeframeMinutes = timeframe.minutes,
            startPrice = startPrice(instrument),
            seed = 1_000L + instrument.symbol.hashCode().toLong() * 17 + timeframe.minutes,
            volatilityPct = volatility(instrument),
        )

    fun signals(): List<SignalSummary> {
        val sig1 = SignalSummary(
            id = "SIG-DEMO-001",
            instrument = eurusd,
            timeframe = Timeframe.H1,
            decision = SignalDecision.ENTER,
            status = SignalStatus.ACTIVE,
            direction = Direction.LONG,
            confidenceLabel = "Uncalibrated heuristic · 62/100",
            confidenceScore = 62,
            confidenceIsCalibrated = false,
            strategyName = "Trend pullback (fixture)",
            strategyVersion = "v1.3.0-demo",
            publishedLabel = "15 Dec 2026 · 00:05 UTC",
            expiresLabel = "15 Dec 2026 · 06:00 UTC",
            risk = RiskVerdict.PASS,
            summary = "Synthetic setup: higher-low structure with momentum confirmation near the session reference level.",
        )
        val sig2 = SignalSummary(
            id = "SIG-DEMO-002",
            instrument = xauusd,
            timeframe = Timeframe.H4,
            decision = SignalDecision.WAIT,
            status = SignalStatus.ACTIVE,
            direction = Direction.LONG,
            confidenceLabel = "Uncalibrated heuristic · 54/100",
            confidenceScore = 54,
            confidenceIsCalibrated = false,
            strategyName = "Range expansion (fixture)",
            strategyVersion = "v0.9.2-demo",
            publishedLabel = "14 Dec 2026 · 20:10 UTC",
            expiresLabel = "16 Dec 2026 · 20:10 UTC",
            risk = RiskVerdict.WARNING,
            summary = "Synthetic setup: waits for a retest of the range edge before any entry is considered.",
        )
        val sig3 = SignalSummary(
            id = "SIG-DEMO-003",
            instrument = nas100,
            timeframe = Timeframe.M15,
            decision = SignalDecision.ENTER,
            status = SignalStatus.CANDIDATE,
            direction = Direction.LONG,
            confidenceLabel = "Not scored",
            confidenceScore = null,
            confidenceIsCalibrated = false,
            strategyName = "Opening drive (fixture)",
            strategyVersion = "v0.4.0-demo",
            publishedLabel = "Not published",
            expiresLabel = "Not set",
            preliminary = true,
            risk = RiskVerdict.UNKNOWN,
            summary = "Draft candidate. Awaits critic review and risk Gate 1 — neither is implemented in Phase 2.",
        )
        val sig4 = SignalSummary(
            id = "SIG-DEMO-004",
            instrument = btcusd,
            timeframe = Timeframe.H1,
            decision = SignalDecision.ENTER,
            status = SignalStatus.INVALIDATED,
            direction = Direction.SHORT,
            confidenceLabel = "Uncalibrated heuristic · 48/100",
            confidenceScore = 48,
            confidenceIsCalibrated = false,
            strategyName = "Range fade (fixture)",
            strategyVersion = "v1.0.1-demo",
            publishedLabel = "14 Dec 2026 · 11:30 UTC",
            expiresLabel = "15 Dec 2026 · 11:30 UTC",
            risk = RiskVerdict.BLOCKED,
            summary = "Invalidated in the demo series. Shown for review only; excluded from actionable counts.",
        )
        return listOf(sig1, sig2, sig3, sig4)
    }

    fun signal(id: String): SignalSummary = signals().firstOrNull { it.id == id } ?: signals().first()

    fun evidence(signalId: String): List<EvidenceItem> = listOf(
        EvidenceItem("Market structure", "Demo series shows a higher low; evaluated on a closed 1H bar (fixture).", EvidenceKind.SUPPORT),
        EvidenceItem("Session behaviour", "Demo London session expanded after a quiet Asia range.", EvidenceKind.SUPPORT),
        EvidenceItem("Momentum divergence", "Demo momentum reading shows a lower high while price made a higher high.", EvidenceKind.CONTRADICT),
        EvidenceItem("News calendar", "Economic calendar feed is NOT_CONFIGURED; event risk is unknown.", EvidenceKind.MISSING),
        EvidenceItem("Invalidation level", "A 1H close below 1.08190 invalidates the demo long scenario.", EvidenceKind.INVALIDATION),
    )

    fun hypotheses(): List<Hypothesis> = listOf(
        Hypothesis("Bullish continuation", "Hold above the demo higher low; continuation toward the marked range high.", "Not calibrated · scenario only"),
        Hypothesis("Range sweep", "Sweep the range edge and fail back inside the range.", "Not calibrated · scenario only"),
        Hypothesis("No-trade", "Conflicting evidence or missing calendar data removes the edge.", "Always evaluated", isCalibrated = false, noTrade = true),
    )

    fun agentRuns(): List<AgentRun> = listOf(
        AgentRun("Structure analyst", "T1 deterministic", "Done", "14 ms", "fixture rules v0.2 · deterministic"),
        AgentRun("Hypothesis generator", "T2 statistical", "Done (fixture)", "48 ms", "fixture model · local"),
        AgentRun("Evidence critic", "T3 cloud review", "NOT_CONFIGURED", "—", "No AI provider configured (D13-06/D13-07)"),
        AgentRun("Risk reviewer", "Deterministic", "Not implemented", "—", "Risk Engine arrives in Phase 9"),
    )

    fun riskAssessment(signal: SignalSummary = signal("SIG-DEMO-001")): RiskAssessmentRecord = when (signal.risk) {
        RiskVerdict.PASS -> RiskAssessmentRecord(
            verdict = RiskVerdict.PASS,
            policyVersion = "SYNTHETIC-FIXTURE-v0",
            reasons = listOf("Fixture risk fixture only — not a real Gate 1/Gate 2 assessment.", "Data freshness is fresh in the demo fixture."),
            evaluatedLabel = AS_OF_LABEL,
            isFresh = true,
            usagePercent = 22,
        )
        RiskVerdict.WARNING -> RiskAssessmentRecord(
            verdict = RiskVerdict.WARNING,
            policyVersion = "SYNTHETIC-FIXTURE-v0",
            reasons = listOf("Fixture warning: entry requires a retest.", "Manual confirmation is required when the Risk Engine exists (Phase 9)."),
            evaluatedLabel = AS_OF_LABEL,
            isFresh = true,
            usagePercent = 38,
        )
        RiskVerdict.BLOCKED -> RiskAssessmentRecord(
            verdict = RiskVerdict.BLOCKED,
            policyVersion = "SYNTHETIC-FIXTURE-v0",
            reasons = listOf("Fixture block: signal is invalidated.", "BLOCKED cannot be overridden by the user or by AI."),
            evaluatedLabel = AS_OF_LABEL,
            isFresh = true,
            usagePercent = 0,
        )
        RiskVerdict.UNKNOWN -> RiskAssessmentRecord(
            verdict = RiskVerdict.UNKNOWN,
            policyVersion = "SYNTHETIC-FIXTURE-v0",
            reasons = listOf("Risk Engine not implemented in Phase 2.", "UNKNOWN never counts as PASS."),
            evaluatedLabel = AS_OF_LABEL,
            isFresh = false,
            usagePercent = null,
        )
    }

    fun planDraft(signal: SignalSummary = signal("SIG-DEMO-001")): TradePlanDraft = when (signal.instrument.id) {
        xauusd.id -> TradePlanDraft(
            signalId = signal.id, instrument = xauusd, side = Direction.LONG,
            entry = 4312.50, stopLoss = 4294.00, takeProfit1 = 4340.00, takeProfit2 = 4362.00,
            riskReward = 1.49, riskPercent = 0.50, positionSizeLabel = "0.20 lots (indicative)",
            estimatedCostLabel = "≈ $1.40 spread + slippage (fixture)",
            isValidated = false, venue = Venue.FOT_VIRTUAL, dataFresh = true,
        )
        else -> TradePlanDraft(
            signalId = signal.id, instrument = signal.instrument, side = signal.direction,
            entry = 1.08420, stopLoss = 1.08190, takeProfit1 = 1.08760, takeProfit2 = 1.09010,
            riskReward = 1.48, riskPercent = 0.50, positionSizeLabel = "4,300 units (indicative)",
            estimatedCostLabel = "≈ $1.20 spread + slippage (fixture)",
            isValidated = false, venue = Venue.FOT_VIRTUAL, dataFresh = true,
        )
    }

    val virtualAccount = VirtualAccountSummary(
        id = "VACC-DEMO-USD",
        label = "FOT Virtual · Demo account (fixture)",
        venue = Venue.FOT_VIRTUAL,
        currency = "USD",
        balanceLabel = "$100,000.00",
        equityLabel = "$100,412.50",
        exposureLabel = "$12,480.00 notional",
        marginLabel = "$1,248.00",
        isSynthetic = true,
    )

    fun virtualOrders(): List<VirtualOrderSummary> = listOf(
        VirtualOrderSummary(
            id = "ORD-DEMO-1001", instrument = eurusd, side = Direction.LONG, type = "Limit (demo)",
            quantityLabel = "4,300 units", priceLabel = "1.08300", state = VirtualOrderState.PENDING,
            venue = Venue.FOT_VIRTUAL, createdLabel = "15 Dec 2026 · 00:08 UTC",
            note = "Queued offline fixture. Revalidation is required; orders never auto-execute after reconnect.",
        ),
        VirtualOrderSummary(
            id = "ORD-DEMO-1002", instrument = xauusd, side = Direction.LONG, type = "Market (demo)",
            quantityLabel = "0.20 lots", priceLabel = "4,288.40", state = VirtualOrderState.FILLED,
            venue = Venue.FOT_VIRTUAL, createdLabel = "14 Dec 2026 · 18:22 UTC",
            note = "Fixture fill model: adverse-first ambiguous intrabar rule shown in Phase 10.",
        ),
    )

    fun virtualPositions(): List<VirtualPositionSummary> = listOf(
        VirtualPositionSummary(
            id = "POS-DEMO-2001", instrument = xauusd, side = Direction.LONG, quantityLabel = "0.20 lots",
            entryLabel = "4,288.40", currentLabel = "4,312.50", pnlLabel = "+$482.00",
            pnlIsPositive = true, riskLabel = "SL 4,270.00 · TP 4,340.00 (fixture)", venue = Venue.FOT_VIRTUAL,
        ),
    )

    fun strategies(): List<StrategySummary> = listOf(
        StrategySummary("STRAT-DEMO-01", "Trend pullback (fixture)", "v1.3.0-demo", "Production (demo)", "Trend", "Trending · fixture", "Insufficient sample", "Synthetic fixture; not validated."),
        StrategySummary("STRAT-DEMO-02", "Range expansion (fixture)", "v0.9.2-demo", "Candidate", "Breakout", "Expansion · fixture", "Insufficient sample", "Synthetic fixture awaiting validation."),
        StrategySummary("STRAT-DEMO-03", "Range fade (fixture)", "v1.0.1-demo", "Disabled", "Mean reversion", "Range · fixture", "Not evaluated", "Disabled in demo: conflicting evidence.", conflicted = true),
    )
}
