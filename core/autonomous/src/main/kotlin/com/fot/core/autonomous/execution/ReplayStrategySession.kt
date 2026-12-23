package com.fot.core.autonomous.execution

import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.strategy.model.StrategyDefinition
import kotlinx.serialization.Serializable
import java.util.Locale

enum class ReplaySpeed(val multiplier: Double, val label: String) {
    QUARTER(0.25, "0.25x"),
    HALF(0.5, "0.5x"),
    NORMAL(1.0, "1x"),
    FAST(2.0, "2x"),
    FASTER(4.0, "4x"),
    MAX(8.0, "8x");

    /** UI autoplay interval; speed only changes presentation cadence, never calculations. */
    val intervalMs: Long get() = when (this) {
        QUARTER -> 2400L
        HALF -> 1200L
        NORMAL -> 700L
        FAST -> 350L
        FASTER -> 170L
        MAX -> 80L
    }

    companion object {
        fun fromMultiplier(m: Double): ReplaySpeed = entries.minByOrNull { kotlin.math.abs(it.multiplier - m) } ?: NORMAL
    }
}

@Serializable
data class ReplayEvent(
    val id: String,
    val index: Int,
    val timeMs: Long,
    val category: String,
    val title: String,
    val detail: String,
    val price: Double? = null,
    val tradeId: String? = null,
    val objective: Boolean = true,
)

data class ReplayTradeExplanation(
    val tradeId: String,
    val direction: String,
    val entryIndex: Int,
    val exitIndex: Int,
    val entryPrice: Double,
    val exitPrice: Double,
    val stopPrice: Double,
    val targetPrice: Double,
    val netPnl: Double,
    val rMultiple: Double,
    val exitReason: String,
    val ambiguousIntrabar: Boolean,
    val intrabarAssumption: String,
    val steps: List<String>,
    val fillExplanations: List<String>,
    val entryContext: Map<String, String>,
    val entryReason: String,
    val exitDetail: String,
)

data class ReplaySnapshot(
    val symbol: String,
    val timeframeLabel: String,
    val feedLabel: String,
    val dataIsSynthetic: Boolean,
    val strategyId: String,
    val strategyVersion: String,
    val templateId: String,
    val templateName: String,
    val chartIndicators: List<String>,
    val currentIndex: Int,
    val currentTimeMs: Long,
    val totalBars: Int,
    val minIndex: Int,
    val isPaused: Boolean,
    val isAtEnd: Boolean,
    val speed: ReplaySpeed,
    val signalAtCurrentBar: StrategySignal?,
    val signalExplanation: String,
    val annotations: List<BarAnnotation>,
    val trades: List<SimulatedTrade>,
    val openPosition: OpenPositionSnapshot?,
    val equityCurve: List<Double>,
    val currentEquity: Double,
    val timeline: List<ReplayEvent>,
    val status: ExecutionStatus,
    val errors: List<String>,
    val lookAheadGuard: Boolean = true,
    val pointInTimeData: Boolean = true,
    val intrabarNote: String = SharedExecutionResult.INTRABAR_NOTE,
    val syntheticResearchOnly: Boolean,
)

/**
 * Historical candle replay driven by the same causal evaluator and execution kernel as the Backtest
 * Lab. Every snapshot evaluates only the prefix [startIndex..currentIndex] with
 * `forceCloseAtEnd = false`; future candles are never supplied to the prefix run, so trades,
 * annotations, open-position state and the timeline cannot contain future information.
 */
class ReplayStrategySession(
    private val strategy: StrategyDefinition,
    private val candles: List<Candle>,
    private val symbol: String,
    private val timeframeLabel: String,
    private val timeframe: Timeframe?,
    private val config: ExecutionConfig,
    val templateId: String = "builtin-quant-terminal",
    val templateName: String = "Quant Terminal",
    val chartIndicators: List<String> = strategy.indicatorDependencies.map { it.indicatorId },
    private val feedLabel: String = "Synthetic demo feed",
    private val dataIsSynthetic: Boolean = true,
    /** V5 H02: custom signal model (default: the strategy DSL); checked once for look-ahead. */
    signalModel: SignalModel? = null,
    /** V5 H02: provenance of [candles] when the replay was opened from a [DatasetSource]. */
    val provenance: DatasetProvenance? = null,
) {
    init {
        require(candles.isNotEmpty()) { "Replay requires at least one candle" }
    }

    companion object {
        /** Replay over a dataset resolved through [DatasetSourceResolver] (catalog or seeded synthetic). */
        fun fromDataset(strategy: StrategyDefinition, dataset: ResolvedDataset, config: ExecutionConfig, signalModel: SignalModel? = null): ReplayStrategySession =
            ReplayStrategySession(
                strategy = strategy,
                candles = dataset.series.candles,
                symbol = dataset.series.symbol,
                timeframeLabel = dataset.series.timeframe.label,
                timeframe = dataset.series.timeframe,
                config = config,
                feedLabel = dataset.provenance.label,
                dataIsSynthetic = dataset.provenance.isSynthetic,
                signalModel = signalModel,
                provenance = dataset.provenance,
            )
    }

    private val lastIndex = candles.lastIndex
    val minIndex: Int = minOf(lastIndex, maxOf(config.startIndex.coerceAtLeast(0), config.warmUpBars + 1))
    private val effectiveConfig: ExecutionConfig = config.copy(
        endIndex = null,
        forceCloseAtEnd = false,
        startIndex = config.startIndex.coerceAtLeast(0),
        entryRegimeByIndex = config.entryRegimeByIndex?.takeIf { it.size == candles.size } ?: RegimeClassifier.classifySeries(candles),
    )
    private val cache = LinkedHashMap<Int, SharedExecutionResult>()
    private val cacheLimit = 96

    var currentIndex: Int = minIndex.coerceIn(0, lastIndex)
        private set
    var isPaused: Boolean = true
        private set
    var speed: ReplaySpeed = ReplaySpeed.NORMAL
        private set

    fun start(): ReplaySnapshot {
        isPaused = false
        return snapshot()
    }

    fun pause() {
        isPaused = true
    }

    fun resume() {
        isPaused = false
    }

    fun togglePause(): Boolean {
        isPaused = !isPaused
        return isPaused
    }

    fun setSpeed(speed: ReplaySpeed) {
        this.speed = speed
    }

    fun setSpeed(multiplier: Double) {
        speed = ReplaySpeed.fromMultiplier(multiplier)
    }

    fun reset(): ReplaySnapshot {
        currentIndex = minIndex
        isPaused = true
        return snapshot()
    }

    fun stepForward(): Boolean {
        if (currentIndex >= lastIndex) return false
        currentIndex++
        return true
    }

    fun stepBackward(): Boolean {
        if (currentIndex <= minIndex) return false
        currentIndex--
        return true
    }

    fun seek(index: Int): Boolean {
        if (index < minIndex || index > lastIndex) return false
        currentIndex = index
        return true
    }

    fun seekToStart() {
        currentIndex = minIndex
    }

    fun seekToEnd() {
        currentIndex = lastIndex
    }

    /** Advances one bar when the session is playing; returns false when paused or at the end. */
    fun advanceIfPlaying(): Boolean = if (!isPaused) stepForward() else false

    /** Point-in-time evaluation of the strategy at the current bar only (never sees later bars). */
    fun evaluateCurrentBar(): StrategySignal =
        if (model is DslSignalModel) SharedStrategyEvaluator.evaluateAt(strategy, candles, currentIndex, effectiveConfig.applyRegimeRegimeToShorts)
        else model.signals(candles.subList(0, currentIndex + 1)).getOrElse(currentIndex) { StrategySignal(currentIndex, candles[currentIndex].openTimeEpochMs) }

    private val model: SignalModel = signalModel ?: DslSignalModel(strategy, config.applyRegimeRegimeToShorts)
    private val fullSignals: List<StrategySignal> by lazy { model.signals(candles) }

    /** V5 H02: checked once per session (not per step); non-null means every step reports LOOK_AHEAD_DETECTED. */
    val lookAheadViolation: LookAheadViolation? by lazy { PointInTimeGuard.verify(model, candles, minIndex, lastIndex, fullSignals) }

    private fun prefixAt(index: Int): SharedExecutionResult {
        cache[index]?.let { return it }
        // Signals are computed once on the full series; the kernel then uses bars 0..index only.
        val result = SharedExecutionEngine(
            strategy = strategy,
            candles = candles,
            symbol = symbol,
            timeframeLabel = timeframeLabel,
            config = effectiveConfig.copy(endIndex = index),
            timeframe = timeframe,
            signals = fullSignals,
            signalModel = if (lookAheadViolation != null) model else null,
        ).run()
        cache[index] = result
        while (cache.size > cacheLimit) {
            val oldest = cache.keys.first()
            cache.remove(oldest)
        }
        return result
    }

    fun snapshot(): ReplaySnapshot {
        val result = prefixAt(currentIndex)
        val signal = evaluateCurrentBar()
        val annotations = result.annotations.filter { it.index <= currentIndex }
        val regime = effectiveConfig.entryRegimeByIndex?.getOrNull(currentIndex) ?: "UNKNOWN"
        val explanation = buildString {
            append("Point-in-time evaluation at bar $currentIndex (${candles[currentIndex].openTimeEpochMs} ms), regime $regime. ")
            append(
                if (signal.longEntry) "Long entry rules matched at bar close. "
                else if (signal.shortEntry) "Short entry rules matched at bar close. "
                else "No entry rule matched. ",
            )
            if (signal.exitLong || signal.exitShort) append("Exit rules matched for an open position. ")
            if (signal.invalidationLong || signal.invalidationShort) append("Invalidation condition matched. ")
            append("Order execution, if any, starts at the next bar open plus latency.")
        }
        return ReplaySnapshot(
            symbol = symbol,
            timeframeLabel = timeframeLabel,
            feedLabel = feedLabel,
            dataIsSynthetic = dataIsSynthetic,
            strategyId = strategy.id,
            strategyVersion = strategy.version,
            templateId = templateId,
            templateName = templateName,
            chartIndicators = chartIndicators,
            currentIndex = currentIndex,
            currentTimeMs = candles[currentIndex].openTimeEpochMs,
            totalBars = candles.size,
            minIndex = minIndex,
            isPaused = isPaused,
            isAtEnd = currentIndex == lastIndex,
            speed = speed,
            signalAtCurrentBar = signal,
            signalExplanation = explanation,
            annotations = annotations,
            trades = result.trades,
            openPosition = result.openPosition,
            equityCurve = result.equityCurve,
            currentEquity = result.finalEquity,
            timeline = timelineFrom(annotations),
            status = result.status,
            errors = result.errors,
            syntheticResearchOnly = dataIsSynthetic,
        )
    }

    fun timeline(): List<ReplayEvent> = timelineFrom(prefixAt(currentIndex).annotations.filter { it.index <= currentIndex })

    private fun timelineFrom(annotations: List<BarAnnotation>): List<ReplayEvent> =
        annotations.filter { it.index <= currentIndex }.map { a ->
            ReplayEvent(
                id = a.id,
                index = a.index,
                timeMs = a.timeMs,
                category = a.type.name,
                title = a.label,
                detail = a.detail.ifBlank { defaultDetail(a) },
                price = a.price,
                tradeId = a.tradeId,
            )
        }

    private fun defaultDetail(a: BarAnnotation): String = when (a.type) {
        AnnotationType.ENTRY -> "Simulated entry filled at bar ${a.index}."
        AnnotationType.EXIT -> "Simulated exit filled at bar ${a.index}."
        AnnotationType.STOP_LOSS -> "Stop-loss condition touched at bar ${a.index}."
        AnnotationType.TAKE_PROFIT -> "Take-profit condition touched at bar ${a.index}."
        AnnotationType.PARTIAL_EXIT -> "Planned partial exit taken at bar ${a.index}."
        AnnotationType.STOP_MOVED -> "Protective stop updated at bar ${a.index}."
        AnnotationType.INVALIDATION -> "Strategy invalidation condition triggered at bar ${a.index}."
        AnnotationType.TIME_EXIT -> "Time-based exit triggered at bar ${a.index}."
        AnnotationType.STRATEGY_EVENT -> "Strategy event at bar ${a.index}."
    }

    fun tradeExplanations(): List<ReplayTradeExplanation> = prefixAt(currentIndex).trades.map { t ->
        val steps = ArrayList<String>()
        steps.add("1. Entry signal evaluated at bar ${t.entrySignalIndex} close using point-in-time candles only.")
        steps.add("2. Simulated entry filled at bar ${t.entryIndex} at ${fmt(t.entryPrice)} for quantity ${fmt(t.quantity)} (initial risk amount ${fmt(t.initialRiskAmount)}).")
        stepStrings(t, steps, "3.", "4.", "5.")
        steps.add("Costs: commission ${fmt(t.commission)}, spread ${fmt(t.spreadCost)}, slippage ${fmt(t.slippageCost)}, swap and funding ${fmt(t.swapCost)}; net PnL ${fmt(t.netPnl)} (${fmt(t.rMultiple)}R).")
        steps.add("Exit at bar ${t.exitIndex} (${t.exitReason}): ${t.exitDetail.ifBlank { "Simulated exit rule at ${fmt(t.exitPrice)}." }}")
        ReplayTradeExplanation(
            tradeId = t.id,
            direction = t.direction.name,
            entryIndex = t.entryIndex,
            exitIndex = t.exitIndex,
            entryPrice = t.entryPrice,
            exitPrice = t.exitPrice,
            stopPrice = t.finalStopPrice,
            targetPrice = t.targetPrice,
            netPnl = t.netPnl,
            rMultiple = t.rMultiple,
            exitReason = t.exitReason,
            ambiguousIntrabar = t.ambiguousIntrabar,
            intrabarAssumption = t.intrabarAssumption,
            steps = steps,
            fillExplanations = t.fills.map { f ->
                "Bar ${f.index} ${f.side} ${fmt(f.quantity)} @ ${fmt(f.price)} (${f.reason}, fill fraction ${fmt(f.fractionOfOrder)}; commission ${fmt(f.commission)})."
            },
            entryContext = t.entryContext,
            entryReason = t.entryReason,
            exitDetail = t.exitDetail,
        )
    }

    private fun stepStrings(t: SimulatedTrade, steps: MutableList<String>, a: String, b: String, c: String) {
        val afterEntry = t.fills.filter { it.side == "EXIT" }
        val partial = afterEntry.filter { it.reason == "PARTIAL_EXIT_AT_R" }
        steps.add("$a Protective stop ${fmt(t.initialStopPrice)}, target ${fmt(t.targetPrice)}; final stop ${fmt(t.finalStopPrice)}.")
        steps.add("$b Management events: " + if (t.partialExited) "planned partial exit executed (${partial.size} fill(s))." else "no planned partial exit.")
        steps.add("$c Unrealized excursion extremes from OHLC: MAE ${t.maeR?.let { fmt(it) + "R" } ?: "n/a"}, MFE ${t.mfeR?.let { fmt(it) + "R" } ?: "n/a"}; duration ${t.durationBars} bars; ambiguous intrabar = ${t.ambiguousIntrabar}.")
    }

    private fun fmt(v: Double): String = "%.4f".format(Locale.ROOT, v)
}
