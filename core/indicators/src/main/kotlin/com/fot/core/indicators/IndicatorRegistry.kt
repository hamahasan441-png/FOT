package com.fot.core.indicators

/**
 * Single registry of every indicator implemented by the FOT indicator engine.
 * All indicators are pure and causal: the value for bar i uses bars 0..i only.
 */
object IndicatorRegistry {
    val all: List<Indicator> = listOf(
        // Trend
        SmaIndicator, EmaIndicator, WmaIndicator, VwmaIndicator, HmaIndicator, DemaIndicator,
        TemaIndicator, KamaIndicator, SupertrendIndicator, IchimokuIndicator, PsarIndicator, AdxIndicator,
        SwingLevelsIndicator, LevelVisitIndicator,
        // Momentum
        RsiIndicator, StochasticIndicator, StochRsiIndicator, MacdIndicator, CciIndicator, RocIndicator,
        MomentumIndicator, WilliamsRIndicator, AwesomeOscillatorIndicator, TrixIndicator, MfiIndicator,
        // Volatility
        AtrIndicator, BollingerIndicator, KeltnerIndicator, DonchianIndicator, HistoricalVolatilityIndicator,
        RealizedVolatilityIndicator, VolatilityPercentileIndicator, ChoppinessIndicator,
        // Volume
        VolumeIndicator, VolumeSmaIndicator, VolumeDeltaIndicator, ObvIndicator, AdLineIndicator, CmfIndicator, VwapIndicator,
        AnchoredVwapIndicator, VolumeProfileIndicator, FixedRangeVolumeProfileIndicator, SessionVolumeProfileIndicator,
        // Statistical
        ZScoreIndicator, RollingStdDevIndicator, RollingCorrelationIndicator,
        RollingBetaIndicator, RegressionChannelIndicator, LinRegSlopeIndicator, PercentileRankIndicator,
        AtrNormalizedMovementIndicator, VolatilityAdjustedMomentumIndicator, ReturnDistributionIndicator,
        DrawdownIndicator, RegimeStatisticsIndicator, SessionClockIndicator, StructureShiftIndicator, OrderBlockIndicator,
    )

    /** Names of earlier versions for a calculation that has another one. Saved charts and rules go on using them, but no list shows them. */
    private val former: Map<String, FormerIndicator> = listOf(
        FormerIndicator("rolling_mean", "Rolling Mean", SmaIndicator, mapOf("mean" to "sma")),
        FormerIndicator("stddev_bands", "Standard Deviation Bands", BollingerIndicator, listOf("middle", "upper", "lower").associateWith { it }),
    ).associateBy { it.metadata.id }

    private val byId: Map<String, Indicator> = former + all.associateBy { it.metadata.id }

    fun ids(): List<String> = all.map { it.metadata.id }

    fun get(id: String): Indicator? = byId[id]

    /** Indicators that are another one with its start settings. `IndicatorQualityTest` compares the lines of all and finds no others. */
    val special: Map<String, String> = mapOf("volume_profile" to "fixed_range_volume_profile")

    /** The indicator and the line under which FOT lists what [id] and [line] calculate. */
    fun listed(id: String, line: String): Pair<String, String> = former[id]?.let { f -> f.now.metadata.id to (f.lines[line] ?: line) } ?: (id to line)

    /** Further names of what [id] calculates: earlier ones, and indicators that are [id] with its start settings. */
    fun otherNames(id: String): List<String> = former.values.filter { it.now.metadata.id == id }.map { it.metadata.name } + special.filterValues { it == id }.keys.map { byId.getValue(it).metadata.name }

    fun compute(id: String, input: IndicatorInput): IndicatorResult? = byId[id]?.calculate(input)

    fun require(id: String): Indicator =
        byId[id] ?: throw IllegalArgumentException("Unknown indicator id: $id")

    fun defaultParams(id: String): Map<String, Double> =
        byId[id]?.metadata?.sanitizedParams(emptyMap()) ?: emptyMap()

    fun sanitizeParams(id: String, requested: Map<String, Double>): Map<String, Double> =
        byId[id]?.metadata?.sanitizedParams(requested) ?: emptyMap()
}

/** [now] under its earlier name. [lines] gives the key of each line now for the key that it had. */
internal class FormerIndicator(id: String, name: String, val now: Indicator, val lines: Map<String, String>) : Indicator {
    override val metadata = now.metadata.copy(id = id, name = name, outputs = lines.map { (key, listed) -> spec(now.metadata, listed).copy(key = key) })
    override fun warmUp(params: Map<String, Double>): Int = now.warmUp(params)
    override fun calculate(input: IndicatorInput): IndicatorResult {
        val r = now.calculate(input)
        return r.copy(indicatorId = metadata.id, name = metadata.name, outputs = lines.map { (key, listed) -> r.outputs.first { it.key == listed }.copy(key = key) })
    }
}
