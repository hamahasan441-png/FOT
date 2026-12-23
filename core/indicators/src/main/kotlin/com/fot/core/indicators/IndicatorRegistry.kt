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
        RealizedVolatilityIndicator, VolatilityPercentileIndicator, StdDevBandsIndicator, ChoppinessIndicator,
        // Volume
        VolumeIndicator, VolumeSmaIndicator, VolumeDeltaIndicator, ObvIndicator, AdLineIndicator, CmfIndicator, VwapIndicator,
        AnchoredVwapIndicator, VolumeProfileIndicator, FixedRangeVolumeProfileIndicator, SessionVolumeProfileIndicator,
        // Statistical
        ZScoreIndicator, RollingMeanIndicator, RollingStdDevIndicator, RollingCorrelationIndicator,
        RollingBetaIndicator, RegressionChannelIndicator, LinRegSlopeIndicator, PercentileRankIndicator,
        AtrNormalizedMovementIndicator, VolatilityAdjustedMomentumIndicator, ReturnDistributionIndicator,
        DrawdownIndicator, RegimeStatisticsIndicator,
    )

    private val byId: Map<String, Indicator> = all.associateBy { it.metadata.id }

    fun ids(): List<String> = all.map { it.metadata.id }

    fun get(id: String): Indicator? = byId[id]

    fun compute(id: String, input: IndicatorInput): IndicatorResult? = byId[id]?.calculate(input)

    fun require(id: String): Indicator =
        byId[id] ?: throw IllegalArgumentException("Unknown indicator id: $id")

    fun defaultParams(id: String): Map<String, Double> =
        byId[id]?.metadata?.sanitizedParams(emptyMap()) ?: emptyMap()

    fun sanitizeParams(id: String, requested: Map<String, Double>): Map<String, Double> =
        byId[id]?.metadata?.sanitizedParams(requested) ?: emptyMap()
}
