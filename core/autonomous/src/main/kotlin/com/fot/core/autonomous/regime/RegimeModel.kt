package com.fot.core.autonomous.regime

import com.fot.core.autonomous.execution.RegimeClassifier
import com.fot.core.common.noted
import com.fot.core.model.Candle
import kotlinx.serialization.Serializable

/*
 * V5 R05 regime engine consolidation (`fot-v5/02 §5`, `07 §4` step 7). One versioned classifier
 * interface and one canonical vocabulary, so "performance by regime" means the same thing in
 * Backtest Lab, walk-forward, the observer and the V4 intelligence layer.
 */

/**
 * Canonical regime vocabulary: the nine `RegimeCategoryV4` values. Every model maps its native
 * labels into it (see [RegimeVocabulary]). [UNKNOWN] is used for warm-up bars and indicator
 * failure; a label is never guessed.
 */
@Serializable
enum class RegimeLabel {
    TRENDING_UP, TRENDING_DOWN, RANGE, HIGH_VOLATILITY, LOW_VOLATILITY, BREAKOUT, BREAKDOWN, TRANSITION, UNKNOWN;

    companion object {
        /** Parses a stored label; anything unrecognised (or null) is [UNKNOWN], never a guess. */
        fun fromId(id: String?): RegimeLabel = entries.firstOrNull { it.name == id } ?: UNKNOWN
    }
}

/**
 * A regime classifier. Implementations must be causal: the label at [index] depends only on
 * `candles[0..index]` (point-in-time). [tag] (`id@version`) is recorded on every regime-tagged
 * artefact.
 */
interface RegimeModel {
    val id: String
    val version: Int
    /** The canonical labels this model can emit. */
    val vocabulary: List<RegimeLabel>
    val tag: String get() = "$id@$version"

    /** The label of bar [index], reading only `candles[0..index]`. */
    fun classify(candles: List<Candle>, index: Int): RegimeLabel

    /** Labels for every bar. Must equal `classify(candles, i)` for each `i` (tested). */
    fun classifyAll(candles: List<Candle>): List<RegimeLabel> = candles.indices.map { classify(candles, it) }
}

/** Native → canonical mapping tables, one per model vocabulary (documented in `02 §5`). */
object RegimeVocabulary {
    /** ADX/EMA classifier (`RegimeClassifier`) labels. Every native label has a canonical twin. */
    val ADX_EMA: Map<String, RegimeLabel> = linkedMapOf(
        RegimeClassifier.TRENDING_UP to RegimeLabel.TRENDING_UP,
        RegimeClassifier.TRENDING_DOWN to RegimeLabel.TRENDING_DOWN,
        RegimeClassifier.RANGE to RegimeLabel.RANGE,
        RegimeClassifier.TRANSITION to RegimeLabel.TRANSITION,
        RegimeClassifier.UNKNOWN to RegimeLabel.UNKNOWN,
    )

    fun fromAdxEma(native: String?): RegimeLabel = ADX_EMA[native] ?: RegimeLabel.UNKNOWN
}

/**
 * The causal ADX(14) / EMA(20) / EMA(50) classifier used by Backtest Lab, walk-forward, paper
 * trading and the observer, behind the [RegimeModel] interface. Its output is exactly
 * `RegimeClassifier.classifySeries` mapped through [RegimeVocabulary.ADX_EMA] (parity test). The
 * thresholds (ADX ≥ 20 trend, < 18 range, the 18–20 band is TRANSITION: the hysteresis) are
 * documented and unchanged.
 */
object AdxEmaRegimeModel : RegimeModel {
    override val id: String = "fot-adx-ema"
    override val version: Int = 1
    override val vocabulary: List<RegimeLabel> = RegimeVocabulary.ADX_EMA.values.toList()

    override fun classify(candles: List<Candle>, index: Int): RegimeLabel {
        if (index !in candles.indices) return RegimeLabel.UNKNOWN
        val native = runCatching { RegimeClassifier.classifySeries(candles.subList(0, index + 1)).lastOrNull() }.noted("State of the market").getOrNull()
        return RegimeVocabulary.fromAdxEma(native)
    }

    override fun classifyAll(candles: List<Candle>): List<RegimeLabel> =
        runCatching { RegimeClassifier.classifySeries(candles).map(RegimeVocabulary::fromAdxEma) }.noted("State of the market")
            .getOrElse { List(candles.size) { RegimeLabel.UNKNOWN } }

    /** Native string labels (what `SimulatedTrade.entryRegime` stores), unchanged. */
    fun classifyNative(candles: List<Candle>): List<String> = RegimeClassifier.classifySeries(candles)
}

/** Registry of the regime models; the default is the one Backtest Lab uses. */
object RegimeModels {
    val DEFAULT: RegimeModel = AdxEmaRegimeModel
    private val registered = linkedMapOf<String, RegimeModel>(AdxEmaRegimeModel.tag to AdxEmaRegimeModel)

    fun register(model: RegimeModel) {
        registered[model.tag] = model
    }

    fun byTag(tag: String?): RegimeModel? = tag?.let { registered[it] }

    fun all(): List<RegimeModel> = registered.values.toList()
}
