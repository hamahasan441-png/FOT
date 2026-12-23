package com.fot.core.p23.quant

import com.fot.core.autonomous.execution.SignalModel
import com.fot.core.autonomous.execution.ExecutionConfig
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.ExecutionStatus
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.MetricsCalculator
import com.fot.core.autonomous.execution.MetricsSnapshot
import com.fot.core.autonomous.execution.SharedExecutionEngine
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.execution.StrategySignal
import com.fot.core.autonomous.execution.TrainTestFoldPlanner
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.model.asOneBar
import com.fot.core.p23.risk.MarketContract
import com.fot.core.p23.risk.SimulationRiskContextModel
import com.fot.core.strategy.dsl.RuleOperator
import com.fot.core.strategy.dsl.Rules
import com.fot.core.strategy.model.MarketDataNeed
import com.fot.core.strategy.model.RiskRequirements
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyCategory
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.StrategyLifecycle
import com.fot.core.strategy.model.TargetRule
import java.math.BigDecimal
import java.security.MessageDigest

enum class BacktestVariant(val code: String, val label: String, val description: String) {
    A_PROFILE_A("A", "Profile A only", "Active-session developing profile bias with structure confirmation only."),
    B_PROFILE_B("B", "Profile B only", "Adaptive reference profile bias with structure confirmation only."),
    C_DUAL_HVN("C", "Dual HVN", "Profile A/B confluence, POC alignment and structure; no order-flow or Big Trade."),
    D_BIG_TRADE_ONLY("D", "Big Trade only (naive baseline)", "Naive Big Trade baseline for ablation measurement only. Big Buy/Sell alone never triggers the adaptive strategy."),
    E_DUAL_HVN_BIG_TRADE("E", "Dual HVN + Big Trade", "Dual-HVN confluence, structure and aligned Big Trade direction."),
    F_FULL_FOOTPRINT_FLOW_STRUCTURE("F", "Full Footprint + Order Flow + Market Structure", "Genuine trade-event footprint, provider-verified delta/CVD and structure. Unavailable without genuine trade data."),
    G_ADAPTIVE_FULL("G", "Adaptive full strategy", "AdaptiveDualHvnBigTradeStrategy with deterministic Risk Engine final veto."),
}

data class InstitutionalReplayDataset(
    val series: MarketSeries,
    val symbol: String,
    val marketType: QuantMarketType,
    val quantTimeframe: QuantTimeframe,
    val tickSize: BigDecimal,
    val sessionDefinition: SessionDefinition,
    val profileConfig: ProfileConfig = ProfileConfig(),
    val adaptiveConfig: AdaptiveProfileConfig = AdaptiveProfileConfig(),
    val footprintSettings: FootprintSettings = FootprintSettingsLibrary.forMarket(marketType, tickSize),
    val marketStructureLookbackBars: Int = 0,
    val quantBarsOverride: List<QuantBar>? = null,
    val trades: List<TradeEvent> = emptyList(),
    val bookSnapshots: List<BookSnapshot> = emptyList(),
    val dataNotes: List<String> = emptyList(),
    val contract: MarketContract? = SimulationRiskContextModel.contractFor(symbol),
) {
    val quantBars: List<QuantBar> by lazy { quantBarsOverride ?: barsFromSeries(series, symbol) }
    val isSynthetic: Boolean get() = series.isSynthetic
    val timeframe: Timeframe get() = series.timeframe
}

fun barsFromSeries(series: MarketSeries, symbol: String): List<QuantBar> {
    val tfMs = series.timeframe.minutes * 60_000L
    val provenance = QuantProvenance(
        providerId = series.feedId, venue = "series", feedId = series.feedId,
        sourceKind = if (series.isSynthetic) SourceKind.SYNTHETIC_FIXTURE else SourceKind.EXCHANGE_OHLCV,
        isSynthetic = series.isSynthetic,
        volumeSemantics = if (series.isSynthetic) VolumeSemantics.SYNTHETIC_VOLUME else VolumeSemantics.OHLCV_BAR_VOLUME,
        capturedAtMs = series.candles.lastOrNull()?.openTimeEpochMs ?: 0L,
        quality = if (series.isSynthetic) QuantDataQuality.DEGRADED else QuantDataQuality.GOOD,
        licenseLabel = series.feedLabel,
        notes = series.dataWarnings + listOf(series.volumeSemantics),
    )
    return series.candles.map { c ->
        QuantBar(
            openTimeMs = c.openTimeEpochMs, closeTimeMs = c.openTimeEpochMs + tfMs,
            open = BigDecimal.valueOf(c.open), high = BigDecimal.valueOf(c.high), low = BigDecimal.valueOf(c.low),
            close = BigDecimal.valueOf(c.close), volume = BigDecimal.valueOf(c.volume),
            instrument = symbol, provenance = provenance, boughtVolume = c.boughtVolume?.let(BigDecimal::valueOf),
        )
    }
}

fun quantTimeframeFor(tf: Timeframe, fallback: QuantTimeframe = QuantTimeframe.H1): QuantTimeframe =
    QuantTimeframe.entries.firstOrNull { it.minutes == tf.minutes && it != QuantTimeframe.CUSTOM } ?: fallback

data class BarInstitutionalContext(
    val index: Int,
    val asOfMs: Long,
    val close: BigDecimal,
    val profileA: VolumeProfile?,
    val adaptive: AdaptiveProfileResult?,
    val profileB: VolumeProfile?,
    val confluence: ProfileConfluence?,
    val footprint: FootprintResult?,
    val orderFlow: OrderFlowReport?,
    val bigTrade: BigTradeResult?,
    val structure: MarketStructureSnapshot,
    val htfStructure: MarketStructureSnapshot?,
    val decision: StrategyDecision?,
)

data class ReplayStepReport(
    val index: Int,
    val asOfMs: Long,
    val quantTimeframe: QuantTimeframe,
    val profileA: VolumeProfile?,
    val adaptiveProfile: AdaptiveProfileResult?,
    val profileB: VolumeProfile?,
    val confluence: ProfileConfluence?,
    val footprint: FootprintResult?,
    val orderFlow: OrderFlowReport?,
    val bigTrade: BigTradeResult?,
    val structure: MarketStructureSnapshot,
    val dom: DomAnalytics?,
    val heatmap: LiquidityHeatmapResult?,
    val decision: StrategyDecision?,
    val timeSales: TimeSalesResult?,
    val dataModeNotes: List<String>,
    val lookAheadGuard: Boolean = true,
)

data class InstitutionalBacktestReport(
    val variant: BacktestVariant,
    val status: String,
    val errors: List<String>,
    val metrics: MetricsSnapshot?,
    val trades: List<SimulatedTrade>,
    val equityCurve: List<Double>,
    val decisionCount: Int,
    val signalCount: Int,
    val evaluatedBars: Int,
    val warnings: List<String>,
    val limitations: List<String>,
    val configHash: String,
    val dataFingerprint: String,
    val lookAheadGuard: Boolean,
    val pointInTimeData: Boolean,
    val syntheticOnly: Boolean,
    val dataMode: String,
    val entryPaperDecisions: Int,
    val waitDecisions: Int,
    val abstainDecisions: Int,
    val exitDecisions: Int,
)

data class AblationRow(
    val variant: BacktestVariant,
    val status: String,
    val tradeCount: Int,
    val netReturnPct: Double?,
    val maxDrawdownPct: Double?,
    val profitFactor: Double?,
    val expectancyR: Double?,
    val entryPaperDecisions: Int,
    val note: String,
)

data class AblationReport(
    val rows: List<AblationRow>,
    val verdict: String,
    val verdictNote: String,
    val warnings: List<String>,
    val configuration: String,
)

data class WalkForwardFoldReport(
    val fold: Int,
    val trainStart: Int,
    val trainEnd: Int,
    val testStart: Int,
    val testEnd: Int,
    val selectedValueAreaPct: Double,
    val trainTrades: Int,
    val trainNetReturnPct: Double?,
    val testTrades: Int,
    val testNetReturnPct: Double?,
    val testMaxDrawdownPct: Double?,
    val testProfitFactor: Double?,
    val status: String,
)

data class InstitutionalWalkForwardReport(
    val variant: BacktestVariant,
    val folds: List<WalkForwardFoldReport>,
    val totalTestTrades: Int,
    val compoundedTestReturnPct: Double?,
    val verdict: String,
    val verdictNote: String,
    val limitations: List<String>,
    val pointInTimeOos: Boolean,
)

object InstitutionalReplayEngine {
    /**
     * Point-in-time replay step at [index]. Only data at or before the close of bar [index] is
     * passed to engines. Footprint and Big Trade are labelled honestly: trade events produce
     * genuine analytics, OHLCV fallback is explicitly labelled approximation/proxy/unavailable.
     */
    fun replayStep(dataset: InstitutionalReplayDataset, index: Int, previousAdaptiveState: AdaptiveSelectionState? = null): ReplayStepReport {
        val ctx = buildContext(dataset, index, previousAdaptiveState)
        val asOf = ctx.asOfMs
        val dom = dataset.bookSnapshots.filter { it.timestampMs <= asOf }.maxByOrNull { it.timestampMs }?.let { snap ->
            DomAnalyticsEngine.analyze(snap, DomConfig(tickSize = dataset.tickSize), asOf)
        }
        val heatmap = LiquidityHeatmapEngine.build(
            capturedSnapshots = dataset.bookSnapshots.filter { it.timestampMs <= asOf },
            trades = dataset.trades.filter { it.timestampMs <= asOf },
            config = HeatmapConfig(tickSize = dataset.tickSize),
        )
        val visibleTrades = dataset.trades.filter { it.timestampMs <= asOf }.sortedBy { it.timestampMs }
        val feed = TimeSalesFeed()
        val bigIds = ctx.bigTrade?.events?.map { "${it.providerId}|${it.venue}|${it.tradeId}" }?.toSet() ?: emptySet()
        val ts = if (visibleTrades.isEmpty()) null else {
            feed.setBigTradeIds(bigIds)
            feed.ingest(visibleTrades, asOf)
        }
        return ReplayStepReport(
            index = ctx.index, asOfMs = asOf, quantTimeframe = dataset.quantTimeframe,
            profileA = ctx.profileA, adaptiveProfile = ctx.adaptive, profileB = ctx.profileB, confluence = ctx.confluence,
            footprint = ctx.footprint, orderFlow = ctx.orderFlow, bigTrade = ctx.bigTrade, structure = ctx.structure,
            dom = dom, heatmap = heatmap, decision = ctx.decision, timeSales = ts,
            dataModeNotes = replayDataNotes(dataset, ctx),
        )
    }

    internal fun replayDataNotes(dataset: InstitutionalReplayDataset, ctx: BarInstitutionalContext): List<String> = buildList {
        addAll(dataset.dataNotes)
        if (dataset.series.isSynthetic) add("Synthetic fixture series: research/replay mechanics only, not market data.")
        val fp = ctx.footprint
        when {
            fp == null -> add("Footprint: UNAVAILABLE.")
            fp.barSidesStated -> add("Footprint: OHLCV approximation (not genuine Bid x Ask); delta/CVD from the buy volume that the exchange states for every bar.")
            fp.approximationUsed -> add("Footprint: OHLCV approximation (not genuine Bid x Ask); delta/CVD unavailable.")
            else -> add("Footprint: genuine trade-event aggregation from ${fp.acceptedEventCount} event(s), quality ${fp.quality.label}.")
        }
        ctx.bigTrade?.let { add("Big Trade mode: ${it.mode.label} (${it.warnings.firstOrNull() ?: "see warnings"}).") }
        add("DOM: ${if (ctx.index >= 0 && dataset.bookSnapshots.any { it.timestampMs <= ctx.asOfMs && it.isUsable }) "observed snapshot data available where synchronized/fresh" else "UNAVAILABLE - no captured synchronized book snapshot"}.")
        add("Heatmap: ${if (dataset.bookSnapshots.any { it.timestampMs <= ctx.asOfMs && it.isUsable }) "built only from captured book snapshots" else "historical heatmap UNAVAILABLE - not reconstructed from candles"}.")
        add("Risk context: SIMULATION_MODEL only (paper simulation account/costs/spec); not live account or venue data.")
    }

    internal fun buildContext(dataset: InstitutionalReplayDataset, index: Int, previousAdaptiveState: AdaptiveSelectionState?): BarInstitutionalContext {
        val bars = dataset.quantBars
        val safeIndex = index.coerceIn(0, bars.lastIndex.coerceAtLeast(0))
        if (bars.isEmpty()) {
            val emptyStruct = MarketStructureAdapter.snapshot(emptyList(), dataset.symbol, dataset.timeframe.label)
            return BarInstitutionalContext(safeIndex, 0L, BigDecimal.ZERO, null, null, null, null, null, null, null, emptyStruct, null, null)
        }
        val asOfMs = bars[safeIndex].closeTimeMs
        val visibleBars = bars.filter { it.closeTimeMs <= asOfMs }
        val visibleTrades = dataset.trades.filter { it.timestampMs <= asOfMs }.sortedBy { it.timestampMs }
        val previousProfile = if (safeIndex > 0) null else null

        // Profile A: active session / developing profile, point-in-time.
        val profileA = VolumeProfileEngine.developingProfile(
            bars = visibleBars, trades = visibleTrades, sessionDefinition = dataset.sessionDefinition,
            config = dataset.profileConfig, nowMs = asOfMs, symbol = dataset.symbol, previous = previousProfile,
        )
        // Profile B: adaptive composite/reference with hysteresis state passed through replay.
        val adaptiveConfig = dataset.adaptiveConfig.copy(profile = dataset.profileConfig)
        val adaptive = VolumeProfileEngine.adaptiveReference(
            bars = visibleBars, trades = visibleTrades, sessionDefinition = dataset.sessionDefinition,
            symbol = dataset.symbol, config = adaptiveConfig, nowMs = asOfMs, previousState = previousAdaptiveState,
        )
        val profileB = adaptive.profile

        // Footprint: genuine when trades exist, otherwise labelled OHLCV approximation in VOLUME mode.
        val footprint = if (visibleTrades.isNotEmpty()) {
            FootprintEngine.compute(visibleTrades, dataset.footprintSettings, dataset.quantTimeframe, FootprintMode.COMBINED, asOfMs = asOfMs)
        } else {
            val settings = dataset.footprintSettings.copy(allowOhlcvApproximation = true)
            FootprintEngine.approximateFromOhlcv(visibleBars, settings, FootprintMode.VOLUME, asOfMs = asOfMs)
        }
        val orderFlow = OrderFlowAnalytics.analyze(footprint, OrderFlowConfig(), emptyMap(), visibleTrades)

        // Big Trade: genuine trades with provider sides, bank proxy for Forex, unavailable where unsupported.
        val bigTrade = if (visibleTrades.isNotEmpty()) {
            BigTradeEngine.compute(
                BigTradeRequest(
                    symbol = dataset.symbol, venue = visibleTrades.last().venue, marketType = dataset.marketType,
                    session = dataset.sessionDefinition.name, timeframe = dataset.quantTimeframe,
                    trades = visibleTrades, bars = emptyList(), asOfMs = asOfMs,
                    clusterGapMs = dataset.quantTimeframe.durationMs.coerceAtLeast(60_000L) * 2,
                ),
            )
        } else {
            BigTradeEngine.compute(
                BigTradeRequest(
                    symbol = dataset.symbol, venue = dataset.series.feedId, marketType = dataset.marketType,
                    session = dataset.sessionDefinition.name, timeframe = dataset.quantTimeframe,
                    bars = visibleBars, asOfMs = asOfMs,
                    clusterGapMs = dataset.quantTimeframe.durationMs.coerceAtLeast(60_000L) * 2,
                ),
            )
        }

        // Structure: reuse existing SmcDetector through adapter, no repainting.
        val structure = MarketStructureAdapter.snapshot(dataset.series.candles, dataset.symbol, dataset.timeframe.label, asOfIndex = safeIndex)
        val htf = higherTimeframeSnapshot(dataset.series.candles.take(safeIndex + 1), dataset.symbol, dataset.timeframe.label)
        val confluence = if (profileB != null) VolumeProfileEngine.computeConfluence(profileA, profileB, ConfluenceConfig(), dataset.tickSize, directionSign(structure.bias)) else null

        // Strategy decision (G). Risk context is explicit SIMULATION_MODEL for the point-in-time prefix.
        val prefixSeries = dataset.series.copy(candles = dataset.series.candles.take(safeIndex + 1), regimeByIndex = dataset.series.regimeByIndex?.take(safeIndex + 1))
        val riskContext = SimulationRiskContextModel.contextFor(dataset.symbol, prefixSeries, asOfMs, dataset.contract)
        val decision = AdaptiveDualHvnBigTradeStrategy.evaluate(
            AdaptiveStrategyInput(
                symbol = dataset.symbol, marketType = dataset.marketType, timeframe = dataset.quantTimeframe, asOfMs = asOfMs,
                bars = visibleBars, profileA = profileA, profileB = profileB, confluence = confluence,
                footprint = footprint, orderFlow = orderFlow, bigTrade = bigTrade,
                structure = structure, higherTimeframeStructure = htf, regime = regimeAt(dataset.series, safeIndex),
                riskContext = riskContext,
            ),
        )
        return BarInstitutionalContext(safeIndex, asOfMs, bars[safeIndex].close, profileA, adaptive, profileB, confluence, footprint, orderFlow, bigTrade, structure, htf, decision)
    }

    private fun regimeAt(series: MarketSeries, index: Int): String = series.regimeByIndex?.getOrNull(index) ?: "UNKNOWN"

    private fun directionSign(bias: StructureBias): Int = when (bias) { StructureBias.BULLISH -> 1; StructureBias.BEARISH -> -1; else -> 0 }

    /** Resamples closed candles into a higher timeframe using only complete groups; no partial HTF bar is used. */
    internal fun higherTimeframeSnapshot(prefix: List<Candle>, symbol: String, lowerLabel: String, factor: Int = 4): MarketStructureSnapshot? {
        if (prefix.size < factor * 4) return null
        val completeGroups = prefix.size / factor
        val htfCandles = (0 until completeGroups).map { g ->
            prefix.subList(g * factor, (g + 1) * factor).asOneBar()
        }
        return MarketStructureAdapter.snapshot(htfCandles, symbol, "HTF x$factor ($lowerLabel)", asOfIndex = htfCandles.lastIndex)
    }
}

/**
 * Point-in-time signals of one dataset, shared by the runs of one research job. Every run of every
 * variant and fold walks the same bars from the first one, and the context of a bar does not depend
 * on the variant, so each context is built once per profile setting. The signals of all variants are
 * kept, not the contexts, which hold whole profiles.
 *
 * The look-ahead guard still gets what it needs: the signals of a shortened dataset are always
 * computed from that shortened dataset ([prefix]), never read from the full one.
 */
class InstitutionalSignalCache(internal val dataset: InstitutionalReplayDataset) {
    private data class Key(val profile: ProfileConfig, val adaptive: AdaptiveProfileConfig, val size: Int)
    private val timelines = HashMap<Key, SignalTimeline>()

    /** Bar contexts built so far (for tests and diagnostics). */
    var contextsBuilt: Long = 0
        private set

    internal fun full(ds: InstitutionalReplayDataset): SignalTimeline = timeline(ds, ds.quantBars.size)

    /** Signals of [ds] as if it ended after [size] bars. */
    internal fun prefix(ds: InstitutionalReplayDataset, size: Int): SignalTimeline = timeline(ds, size)

    private fun timeline(ds: InstitutionalReplayDataset, size: Int): SignalTimeline = timelines.getOrPut(Key(ds.profileConfig, ds.adaptiveConfig, size)) {
        val bars = dataset.quantBars
        SignalTimeline(
            if (size == bars.size) ds.copy(quantBarsOverride = bars)
            else ds.copy(series = ds.series.copy(candles = ds.series.candles.subList(0, size)), quantBarsOverride = bars.subList(0, size)),
        ) { contextsBuilt++ }
    }
}

/** Signals and decisions of [ds] from bar 1 onward, extended on demand; hysteresis state is carried forward. */
internal class SignalTimeline(private val ds: InstitutionalReplayDataset, private val onContext: () -> Unit) {
    private val signals = BacktestVariant.entries.map { ArrayList<StrategySignal>() }
    private val actions = ArrayList<StrategyAction?>()
    private var state: AdaptiveSelectionState? = null

    private fun advanceTo(index: Int) {
        while (actions.size < index) {
            val ctx = InstitutionalReplayEngine.buildContext(ds, actions.size + 1, state)
            onContext()
            state = ctx.adaptive?.state
            BacktestVariant.entries.forEach { v -> signals[v.ordinal].add(InstitutionalBacktester.signalFor(v, ds, ctx)) }
            actions.add(ctx.decision?.action)
        }
    }

    /** Signal of [variant] at bar [index], which starts at 1. */
    fun signal(variant: BacktestVariant, index: Int): StrategySignal { advanceTo(index); return signals[variant.ordinal][index - 1] }

    /** Decision at bar [index], or null when the strategy made none. */
    fun action(index: Int): StrategyAction? { advanceTo(index); return actions[index - 1] }
}

object InstitutionalBacktester {
    const val ENGINE_VERSION = "FOT-P2.3.1-institutional-backtest/2"
    private const val MAX_SIGNAL_BARS = 240

    /** Signals the institutional builder produces when the dataset ends after [size] bars (look-ahead check). */
    private fun prefixSignals(cache: InstitutionalSignalCache, ds: InstitutionalReplayDataset, variant: BacktestVariant, size: Int, effectiveStart: Int, evalEndInclusive: Int): List<StrategySignal> {
        val candles = ds.series.candles
        val timeline = cache.prefix(ds, size)
        val out = MutableList(size) { i -> StrategySignal(index = i, timeMs = candles[i].openTimeEpochMs) }
        for (i in effectiveStart..minOf(size - 1, evalEndInclusive)) out[i] = timeline.signal(variant, i)
        return out
    }

    fun runVariant(
        dataset: InstitutionalReplayDataset,
        variant: BacktestVariant,
        rangeStart: Int = 1,
        rangeEnd: Int? = null,
        costs: ExecutionCosts = ExecutionCosts(),
        initialEquity: Double = 100_000.0,
        profileConfigOverride: ProfileConfig? = null,
        adaptiveConfigOverride: AdaptiveProfileConfig? = null,
        /** V5 H02: replaces the institutional signal builder (research hook); checked for look-ahead like the default. */
        signalModel: SignalModel? = null,
        /** Pass one cache to every run on the same dataset so the bar contexts are built once. */
        cache: InstitutionalSignalCache = InstitutionalSignalCache(dataset),
    ): InstitutionalBacktestReport {
        require(cache.dataset === dataset) { "The signal cache belongs to another dataset." }
        val ds = if (profileConfigOverride != null || adaptiveConfigOverride != null) {
            dataset.copy(
                profileConfig = profileConfigOverride ?: dataset.profileConfig,
                adaptiveConfig = (adaptiveConfigOverride ?: dataset.adaptiveConfig).copy(profile = profileConfigOverride ?: dataset.profileConfig),
            )
        } else dataset
        val bars = ds.quantBars
        val candles = ds.series.candles
        val lastIndex = candles.lastIndex
        val warnings = LinkedHashSet<String>()
        val limitations = LinkedHashSet<String>()
        val endExclusive = (rangeEnd ?: candles.size).coerceIn(0, candles.size)
        if (bars.size != candles.size || bars.isEmpty() || endExclusive <= 1) {
            return InstitutionalBacktestReport(
                variant, ExecutionStatus.INSUFFICIENT_DATA.name, listOf("Bar series missing/empty or not enough bars after warm-up."),
                null, emptyList(), emptyList(), 0, 0, 0, listOf("Insufficient bars for backtest."), listOf("No trades evaluated."),
                hashConfig(ds, variant, costs), fingerprint(candles), true, true, ds.isSynthetic, dataModeLabel(ds), 0, 0, 0, 0,
            )
        }
        val effectiveStart = maxOf(rangeStart.coerceAtLeast(1), lastIndex - MAX_SIGNAL_BARS + 1)
        if (effectiveStart > rangeStart) warnings.add("Evaluation window capped to last $MAX_SIGNAL_BARS bars (point-in-time warmup history retained).")
        val evalEndInclusive = minOf(endExclusive - 1, lastIndex)
        if (evalEndInclusive <= effectiveStart) {
            warnings.add("Not enough bars after warm-up for trading signals.")
        }
        val signals: MutableList<StrategySignal> = signalModel?.signals(candles)?.toMutableList()
            ?: MutableList(candles.size) { i -> StrategySignal(index = i, timeMs = candles[i].openTimeEpochMs) }
        val timeline = cache.full(ds)
        var entryDecisions = 0; var waitDecisions = 0; var abstainDecisions = 0; var exitDecisions = 0; var signalCount = 0; var decisionCount = 0

        // Build point-in-time contexts sequentially from bar 1 up to the evaluation end so hysteresis has causal history.
        for (i in 1..minOf(lastIndex - 1, evalEndInclusive)) {
            val action = timeline.action(i)
            if (action != null) {
                decisionCount++
                when (action) {
                    StrategyAction.ENTER_PAPER -> entryDecisions++
                    StrategyAction.WAIT -> waitDecisions++
                    StrategyAction.ABSTAIN -> abstainDecisions++
                    StrategyAction.EXIT_PAPER -> exitDecisions++
                    StrategyAction.CANCEL -> Unit
                }
            }
            if (i < effectiveStart || signalModel != null) continue
            val sig = timeline.signal(variant, i)
            signals[i] = sig
            if (sig.longEntry || sig.shortEntry || sig.exitLong || sig.exitShort) signalCount++
        }
        // Ensure signals before rangeStart are false (no out-of-range entries).
        for (i in 0 until minOf(effectiveStart, signals.size)) {
            signals[i] = StrategySignal(index = i, timeMs = candles[i].openTimeEpochMs)
        }

        val definition = baseStrategyDefinition(variant)
        val config = ExecutionConfig(
            initialEquity = initialEquity, costs = ds.series.withPublicationLag(costs), startIndex = effectiveStart, endIndex = evalEndInclusive,
            warmUpBars = 0, riskPerTradePct = 1.0, strategyId = definition.id, strategyVersion = definition.version,
        )
        // V5 H02: the guard re-runs the signal builder on truncated datasets (bars 0..i) and compares bar i.
        val causalModel = signalModel ?: SignalModel { prefix -> prefixSignals(cache, ds, variant, prefix.size, effectiveStart, evalEndInclusive) }
        val result = SharedExecutionEngine(
            strategy = definition, candles = candles, symbol = ds.symbol, timeframeLabel = ds.timeframe.label,
            config = config, timeframe = ds.timeframe, signals = signals, signalModel = causalModel,
        ).run()
        if (result.status == ExecutionStatus.LOOK_AHEAD_DETECTED) {
            return InstitutionalBacktestReport(
                variant, result.status.name, result.errors, null, emptyList(), emptyList(), 0, 0, 0,
                listOf("Run aborted: ${result.errors.joinToString("; ")}"), listOf("No trades evaluated: look-ahead detected."),
                hashConfig(ds, variant, costs), fingerprint(candles), true, true, ds.isSynthetic, dataModeLabel(ds), 0, 0, 0, 0,
            )
        }

        limitations.add("Shared execution kernel semantics: next-bar entry after close-confirmed signal, explicit costs, stop-first intrabar ambiguity policy.")
        limitations.add("OHLCV backtest signals are confirmed at bar close and filled on the next bar open; no future data enters profiles, structure or decisions.")
        if (ds.isSynthetic) limitations.add("Synthetic fixture series: all metrics are research diagnostics only and cannot support live-performance claims.")
        if (variant == BacktestVariant.F_FULL_FOOTPRINT_FLOW_STRUCTURE && ds.trades.isEmpty()) {
            limitations.add("Variant F requires genuine trade-event footprint/order flow. Dataset has no trade events, so no signals are generated (INCONCLUSIVE/UNAVAILABLE, never fabricated).")
        }
        if (variant == BacktestVariant.D_BIG_TRADE_ONLY) limitations.add("Variant D is a naive Big Trade baseline for ablation only. The adaptive strategy itself never enters on Big Buy/Sell alone.")
        if (ds.bigTradeProxy()) limitations.add("Forex datasets without trade events use FOREX_PROXY_MODE from OHLCV/tick volume; not centralized Forex order flow and not verified Big Trade data.")
        if (DsUsesOhlcvProfile(ds)) limitations.add("Volume profiles use OHLCV uniform-range approximation when no trade events are present; not trade-by-trade volume.")
        if (result.trades.any { it.ambiguousIntrabar }) warnings.add("At least one trade had stop and target in the same bar; shared execution applied stop-first policy and flagged ambiguousIntrabar.")
        if (result.status != ExecutionStatus.OK) {
            warnings.addAll(result.errors)
            return InstitutionalBacktestReport(
                variant, result.status.name, result.errors, null, emptyList(), result.equityCurve, decisionCount, signalCount,
                result.barsEvaluated, warnings.toList(), limitations.toList(), hashConfig(ds, variant, costs), fingerprint(candles),
                true, true, ds.isSynthetic, dataModeLabel(ds), entryDecisions, waitDecisions, abstainDecisions, exitDecisions,
            )
        }
        val metrics = MetricsCalculator.compute(
            initialEquity = initialEquity, trades = result.trades, equityCurve = result.equityCurve,
            barsEvaluated = result.barsEvaluated, barsInMarket = result.barsInMarket, timeframeMinutes = ds.timeframe.minutes,
        )
        if (metrics.sampleSize < 10) warnings.add("Small sample (${metrics.sampleSize} trades): performance is INCONCLUSIVE.")
        return InstitutionalBacktestReport(
            variant = variant, status = "OK", errors = emptyList(), metrics = metrics, trades = result.trades,
            equityCurve = result.equityCurve, decisionCount = decisionCount, signalCount = signalCount,
            evaluatedBars = result.barsEvaluated, warnings = warnings.toList(), limitations = limitations.toList(),
            configHash = hashConfig(ds, variant, costs), dataFingerprint = fingerprint(candles), lookAheadGuard = true,
            pointInTimeData = true, syntheticOnly = ds.isSynthetic, dataMode = dataModeLabel(ds),
            entryPaperDecisions = entryDecisions, waitDecisions = waitDecisions, abstainDecisions = abstainDecisions, exitDecisions = exitDecisions,
        )
    }

    fun runAblation(
        dataset: InstitutionalReplayDataset,
        variants: List<BacktestVariant> = BacktestVariant.entries,
        costs: ExecutionCosts = ExecutionCosts(),
        initialEquity: Double = 100_000.0,
        cache: InstitutionalSignalCache = InstitutionalSignalCache(dataset),
    ): AblationReport {
        val rows = variants.map { variant ->
            val report = runVariant(dataset, variant, costs = costs, initialEquity = initialEquity, cache = cache)
            val m = report.metrics
            val note = when {
                report.status != "OK" -> "Run status ${report.status}: ${report.errors.joinToString("; ")}"
                variant == BacktestVariant.F_FULL_FOOTPRINT_FLOW_STRUCTURE && dataset.trades.isEmpty() -> "No genuine trade events: footprint/order-flow variant unavailable (no fabricated signals)."
                (m?.sampleSize ?: 0) < 10 -> "Sample size ${m?.sampleSize ?: 0} < 10: INCONCLUSIVE."
                else -> "Research diagnostic only; compare on same series/costs/window."
            }
            AblationRow(
                variant = variant, status = report.status, tradeCount = m?.sampleSize ?: 0, netReturnPct = m?.netReturnPct,
                maxDrawdownPct = m?.maxDrawdownPct, profitFactor = m?.profitFactor, expectancyR = m?.expectancyR,
                entryPaperDecisions = report.entryPaperDecisions, note = note,
            )
        }
        val minTrades = rows.filter { it.variant != BacktestVariant.F_FULL_FOOTPRINT_FLOW_STRUCTURE || dataset.trades.isNotEmpty() }.minOfOrNull { it.tradeCount } ?: 0
        val verdict = if (dataset.isSynthetic || minTrades < 10) "INCONCLUSIVE" else "REVIEW_REQUIRED"
        val note = when (verdict) {
            "INCONCLUSIVE" -> "Ablation is INCONCLUSIVE: synthetic data and/or fewer than 10 trades in at least one required variant. No claim that one component improves performance."
            else -> "Non-synthetic sample with >=10 trades in each required variant: relative diagnostics only; no statistical significance or live-performance claim."
        }
        val warnings = buildList {
            if (dataset.trades.isEmpty()) add("No trade events supplied: Variant F is unavailable and Big Trade/profile modes fall back honestly (OHLCV approximation/proxy/unavailable).")
            if (dataset.isSynthetic) add("Synthetic fixture data: ablation is a mechanics test, not evidence of edge.")
        }
        return AblationReport(rows, verdict, note, warnings, "Shared execution costs=$costs; initialEquity=$initialEquity; point-in-time signals; 7 variants A-G.")
    }

    fun runWalkForward(
        dataset: InstitutionalReplayDataset,
        variant: BacktestVariant = BacktestVariant.G_ADAPTIVE_FULL,
        costs: ExecutionCosts = ExecutionCosts(),
        initialEquity: Double = 100_000.0,
        trainBars: Int = 60,
        testBars: Int = 20,
        valueAreaGrid: List<Double> = listOf(68.0, 70.0, 72.0),
        cache: InstitutionalSignalCache = InstitutionalSignalCache(dataset),
    ): InstitutionalWalkForwardReport {
        val n = dataset.quantBars.size
        val folds = ArrayList<WalkForwardFoldReport>()
        if (n < trainBars + testBars + 2) {
            return InstitutionalWalkForwardReport(
                variant, emptyList(), 0, null, "INCONCLUSIVE",
                "Not enough bars (${n}) for train=$trainBars + test=$testBars walk-forward.", listOf("Insufficient data; no OOS claim."), true,
            )
        }
        // Fold boundaries come from the canonical planner (V5 R01). It returns inclusive indices;
        // runVariant takes an exclusive range end, hence the +1.
        for (plan in TrainTestFoldPlanner.rolling(n, trainBars, testBars, stepBars = testBars, firstBar = 1)) {
            val fold = plan.index
            val trainStart = plan.trainStart
            val trainEnd = plan.trainEnd + 1
            val testStart = plan.testStart
            val testEnd = plan.testEnd + 1
            var bestTa = valueAreaGrid.first(); var bestTrainReturn = Double.NEGATIVE_INFINITY; var bestTrainTrades = 0
            for (ta in valueAreaGrid) {
                val p = dataset.profileConfig.copy(valueAreaPct = ta)
                val rep = runVariant(dataset, variant, rangeStart = trainStart, rangeEnd = trainEnd, costs = costs, initialEquity = initialEquity, profileConfigOverride = p, cache = cache)
                val ret = rep.metrics?.netReturnPct ?: 0.0
                if (ret > bestTrainReturn) { bestTrainReturn = ret; bestTa = ta; bestTrainTrades = rep.metrics?.sampleSize ?: 0 }
            }
            val testProfile = dataset.profileConfig.copy(valueAreaPct = bestTa)
            val testRep = runVariant(dataset, variant, rangeStart = testStart, rangeEnd = testEnd, costs = costs, initialEquity = initialEquity, profileConfigOverride = testProfile, cache = cache)
            folds.add(
                WalkForwardFoldReport(
                    fold = fold, trainStart = trainStart, trainEnd = trainEnd, testStart = testStart, testEnd = testEnd,
                    selectedValueAreaPct = bestTa, trainTrades = bestTrainTrades,
                    trainNetReturnPct = bestTrainReturn.takeIf { bestTrainTrades > 0 }, testTrades = testRep.metrics?.sampleSize ?: 0,
                    testNetReturnPct = testRep.metrics?.netReturnPct, testMaxDrawdownPct = testRep.metrics?.maxDrawdownPct,
                    testProfitFactor = testRep.metrics?.profitFactor, status = testRep.status,
                ),
            )
        }
        val totalTrades = folds.sumOf { it.testTrades }
        val compounded = if (folds.isEmpty()) null else folds.fold(1.0) { acc, f -> acc * (1.0 + (f.testNetReturnPct ?: 0.0) / 100.0) }.let { (it - 1.0) * 100.0 }
        val verdict = when {
            dataset.isSynthetic && totalTrades >= 10 -> "INCONCLUSIVE"
            totalTrades < 10 -> "INCONCLUSIVE"
            compounded != null && compounded > 0.0 -> "RESEARCH_SUPPORTED_OOS"
            else -> "REJECTED_OOS"
        }
        val note = when (verdict) {
            "INCONCLUSIVE" -> "Synthetic data and/or fewer than 10 OOS trades: walk-forward is INCONCLUSIVE. No overfitting or edge claim."
            "RESEARCH_SUPPORTED_OOS" -> "OOS folds show >=10 trades and positive compounded net return on supplied data; not proof of live performance."
            else -> "OOS folds show >=10 trades and non-positive compounded net return; strategy rejected on this data."
        }
        val lossesViable = folds.count { it.testTrades > 0 }
        return InstitutionalWalkForwardReport(
            variant, folds, totalTrades, compounded, verdict, note,
            listOf(
                "Parameter selection uses only each fold's training window; test windows are evaluated strictly after training.",
                "Test windows advance by testBars (expanding-window folds overlap historical warmup but never future test data).",
                "Grid: valueAreaPct=$valueAreaGrid; small grid on synthetic/limited data cannot establish robustness.",
                "Folds with OOS trades: $lossesViable of ${folds.size}.",
            ),
            pointInTimeOos = true,
        )
    }

    private fun DsUsesOhlcvProfile(ds: InstitutionalReplayDataset): Boolean = ds.trades.isEmpty()

    private fun InstitutionalReplayDataset.bigTradeProxy(): Boolean = marketType == QuantMarketType.FOREX && trades.isEmpty()

    private fun dataModeLabel(ds: InstitutionalReplayDataset): String = if (ds.trades.isNotEmpty()) {
        "Trade-event dataset (${ds.trades.size} events); Big Trade mode depends on provider aggressor flags; footprint genuine when events are accepted."
    } else {
        "OHLCV-only dataset (no trade events): volume profiles use labelled approximation, footprint approximation in VOLUME mode (not Bid x Ask), delta/CVD unavailable, Big Trade ${if (ds.marketType == QuantMarketType.FOREX) "FOREX_PROXY_MODE" else "UNAVAILABLE_MODE"}."
    }

    internal fun signalFor(variant: BacktestVariant, ds: InstitutionalReplayDataset, ctx: BarInstitutionalContext): StrategySignal {
        val base = StrategySignal(index = ctx.index, timeMs = ds.series.candles.getOrNull(ctx.index)?.openTimeEpochMs ?: ctx.asOfMs)
        val close = ctx.close
        val structureBias = ctx.structure.bias
        val pa = ctx.profileA; val pb = ctx.profileB; val bt = ctx.bigTrade
        val flow = ctx.orderFlow
        fun directionalLong(entry: Boolean, exit: Boolean = false): StrategySignal = base.copy(longEntry = entry, shortEntry = false, exitLong = exit, exitShort = false, invalidationLong = exit)
        fun directionalShort(entry: Boolean, exit: Boolean = false): StrategySignal = base.copy(longEntry = false, shortEntry = entry, exitShort = exit, exitLong = false, invalidationShort = exit)
        return when (variant) {
            BacktestVariant.A_PROFILE_A -> {
                if (pa == null || pa.poc == null) base
                else if (structureBias == StructureBias.BULLISH && close > pa.poc && (pa.vah == null || close >= pa.poc) && (pa.valLevel == null || pa.vah != null)) directionalLong(true)
                else if (structureBias == StructureBias.BEARISH && close < pa.poc) directionalShort(true)
                else if (structureBias == StructureBias.BEARISH) directionalLong(false, true)
                else if (structureBias == StructureBias.BULLISH) directionalShort(false, true)
                else base
            }
            BacktestVariant.B_PROFILE_B -> {
                if (pb == null || pb.poc == null) base
                else if (structureBias == StructureBias.BULLISH && close > pb.poc) directionalLong(true)
                else if (structureBias == StructureBias.BEARISH && close < pb.poc) directionalShort(true)
                else base
            }
            BacktestVariant.C_DUAL_HVN -> {
                if (pa?.poc == null || pb?.poc == null || ctx.confluence == null) base
                else if (ctx.confluence.hasConfluence && structureBias == StructureBias.BULLISH && close > maxOf(pa.poc, pb.poc)) directionalLong(true)
                else if (ctx.confluence.hasConfluence && structureBias == StructureBias.BEARISH && close < minOf(pa.poc, pb.poc)) directionalShort(true)
                else base
            }
            BacktestVariant.D_BIG_TRADE_ONLY -> {
                if (bt == null) base
                else if (bt.metrics.bigBuyCount > 0 && bt.metrics.bigBuyVolume > bt.metrics.bigSellVolume) directionalLong(true)
                else if (bt.metrics.bigSellCount > 0 && bt.metrics.bigSellVolume > bt.metrics.bigBuyVolume) directionalShort(true)
                else base
            }
            BacktestVariant.E_DUAL_HVN_BIG_TRADE -> {
                if (pa?.poc == null || pb?.poc == null || ctx.confluence?.hasConfluence != true || bt == null) base
                else if (structureBias == StructureBias.BULLISH && close > maxOf(pa.poc, pb.poc) && bt.metrics.netDelta > BigDecimal.ZERO) directionalLong(true)
                else if (structureBias == StructureBias.BEARISH && close < minOf(pa.poc, pb.poc) && bt.metrics.netDelta < BigDecimal.ZERO) directionalShort(true)
                else base
            }
            BacktestVariant.F_FULL_FOOTPRINT_FLOW_STRUCTURE -> {
                val fps = ctx.footprint
                if (fps == null || fps.approximationUsed || flow == null || flow.classification != SideClassificationLabel.PROVIDER_VERIFIED || pa?.poc == null) base
                else if (structureBias == StructureBias.BULLISH && close > pa.poc && flow.cvd.sessionDelta > BigDecimal.ZERO && flow.aggression.netDelta > BigDecimal.ZERO) directionalLong(true)
                else if (structureBias == StructureBias.BEARISH && close < pa.poc && flow.cvd.sessionDelta < BigDecimal.ZERO && flow.aggression.netDelta < BigDecimal.ZERO) directionalShort(true)
                else base
            }
            BacktestVariant.G_ADAPTIVE_FULL -> {
                val d = ctx.decision ?: return base
                when (d.action) {
                    StrategyAction.ENTER_PAPER -> when (d.riskProposal?.direction) {
                        Direction.LONG -> directionalLong(true)
                        Direction.SHORT -> directionalShort(true)
                        else -> base
                    }
                    StrategyAction.EXIT_PAPER -> when (d.dominantScenario) {
                        ScenarioOutlook.BEARISH -> directionalLong(false, true)
                        ScenarioOutlook.BULLISH -> directionalShort(false, true)
                        else -> base
                    }
                    else -> base
                }
            }
        }
    }

    internal fun baseStrategyDefinition(variant: BacktestVariant): StrategyDefinition = StrategyDefinition(
        id = "fot_p231_${variant.name.lowercase()}",
        name = "Adaptive Dual-HVN + Big Trade Pro - ${variant.label}",
        description = "Institutional research ablation variant ${variant.code}: ${variant.description} Point-in-time signals; no live-money execution.",
        version = AdaptiveDualHvnBigTradeStrategy.STRATEGY_VERSION,
        category = StrategyCategory.STATISTICAL,
        lifecycle = StrategyLifecycle.DRAFT,
        supportedAssetClasses = setOf(AssetClass.FX, AssetClass.CRYPTO, AssetClass.INDEX, AssetClass.METAL),
        supportedTimeframes = Timeframe.entries.toSet(),
        requiredMarketData = setOf(MarketDataNeed.OHLC, MarketDataNeed.VOLUME),
        indicatorDependencies = emptyList(),
        entryRules = Rules.compare(Rules.constant(1.0), RuleOperator.GT, Rules.constant(0.0)),
        exitRules = Rules.compare(Rules.constant(1.0), RuleOperator.GT, Rules.constant(0.0)),
        stopRule = StopRule.Percent(0.5),
        targetRule = TargetRule.RiskReward(1.75),
        riskRequirements = RiskRequirements(maxRiskPerTradePercent = 1.0, maxOpenPositions = 1, maxDailyLossPercent = 2.0, minRiskReward = 1.5),
        parameters = emptyList(),
        regimeAssumptions = listOf("Ablation signals are explicit and point-in-time; regime filters are not applied beyond strategy rules."),
        regimeFilters = emptyList(),
        knownWeaknesses = listOf(
            "Brackets in shared execution use the configured StopRule/TargetRule; adaptive strategy proposals are diagnostics and may differ.",
            "Synthetic/limited data cannot establish statistical robustness; fees, spread and slippage are explicit model assumptions.",
        ),
        createdAtEpochMs = 1_797_292_800_000L,
    )

    private fun hashConfig(ds: InstitutionalReplayDataset, variant: BacktestVariant, costs: ExecutionCosts): String {
        val raw = "$ENGINE_VERSION|${variant.name}|${ds.symbol}|${ds.marketType}|${ds.quantTimeframe}|${ds.tickSize}|${ds.sessionDefinition.id}|${ds.profileConfig}|${ds.adaptiveConfig}|${ds.footprintSettings}|$costs|${ds.trades.size}|${ds.bookSnapshots.size}|${ds.isSynthetic}"
        return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
    }

    private fun fingerprint(candles: List<Candle>): String {
        val raw = candles.joinToString("|") { "${it.openTimeEpochMs},${it.open},${it.high},${it.low},${it.close},${it.volume}" }
        return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
    }
}
