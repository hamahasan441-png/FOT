package com.fot.core.p23.agent.knowledge

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.regime.RegimeLabel
import com.fot.core.autonomous.regime.RegimeModel
import com.fot.core.autonomous.regime.RegimeModels
import com.fot.core.autonomous.regime.RegimeVocabulary
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.p23.agent.ResearchMemoryEntry
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.DataFeedMode
import com.fot.core.p23.marketdata.DataQualityState
import kotlinx.serialization.Serializable
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.max

/*
 * V5 R06 Knowledge Applicability (`fot-v5/07 §6`). Live intelligence asks which validated
 * historical knowledge applies to the current market context and how far outside its evidence the
 * context lies. The service is read-only toward tiers: `recordObservation` only appends T7
 * evidence to a T5/T6 claim. Similarity is a documented context-match score in 0..1; it is not
 * a probability and it never reaches the Risk Engine.
 */

/** The market context a query or an observation refers to. [volatilityPercentile] is 0..100. */
@Serializable
data class MarketContextFingerprint(
    val instrument: String,
    val assetClass: AssetClass = AssetClass.UNKNOWN,
    val timeframe: String,
    val regime: RegimeLabel,
    /** Percentile of the current volatility against the series' own history; null = unknown. */
    val volatilityPercentile: Double?,
    val session: String?,
    val dataQuality: DataQualityState,
    val feedMode: DataFeedMode,
    val asOfMs: Long,
    /** `id@version` of the regime model that produced [regime]. */
    val regimeModel: String = RegimeModels.DEFAULT.tag,
) {
    /** Stable hash of every field; recorded with observations. */
    fun canonicalHash(): String = Hashing.sha256(
        listOf(instrument.uppercase(), assetClass.name, timeframe, regime.name, volatilityPercentile?.toString() ?: "-", session ?: "-", dataQuality.name, feedMode.name, asOfMs, regimeModel).joinToString("|"),
    )
}

/**
 * The context range a claim's evidence covers. Recorded with the claim (R04 writes it); claims
 * without it are treated as out of distribution, because the range cannot be checked.
 */
@Serializable
data class ClaimEvidenceContext(
    val instrument: String,
    val assetClass: AssetClass = AssetClass.UNKNOWN,
    val timeframe: String,
    /** Evidence sample count (trades or bars, per [sampleUnit]) in each regime the evidence covers. */
    val regimeSamples: Map<RegimeLabel, Int> = emptyMap(),
    val volatilityPercentileMin: Double? = null,
    val volatilityPercentileMax: Double? = null,
    val sessions: List<String> = emptyList(),
    val sampleUnit: String = "trades",
    val regimeModel: String = RegimeModels.DEFAULT.tag,
    /** Close of the last bar that the evidence read; null = not recorded. Earlier research must not see the claim. */
    val dataToMs: Long? = null,
)

@Serializable
enum class ObservationOutcome { SUPPORTS, CONTRADICTS, NEUTRAL }

/** One ranked result. [similarity] is "context similarity", never a probability. */
data class ApplicableKnowledge(
    val claimId: String,
    val tier: KnowledgeTier,
    val statement: String,
    val similarity: Double,
    val similarityParts: Map<String, Double>,
    val sampleSizeInSimilarContexts: Int,
    val outOfDistribution: Boolean,
    val reasons: List<String>,
    val dataQualityFlagged: Boolean,
    val syntheticContext: Boolean,
    val revalidationSuggested: Boolean,
)

/** What live intelligence saw against a claim. Appended as T7 evidence; never changes the tier. */
data class ObservationReport(
    val context: MarketContextFingerprint,
    val outcome: ObservationOutcome,
    val evidenceRef: String,
    val atMs: Long,
    val note: String = "",
)

sealed interface ObservationResult {
    data class Recorded(val entry: ResearchMemoryEntry) : ObservationResult
    /** The same evidence, context and outcome were already recorded; nothing was appended. */
    data class Duplicate(val entry: ResearchMemoryEntry) : ObservationResult
    data class Rejected(val code: String, val message: String) : ObservationResult
}

/** Review flag derived from a claim's observations. It never edits the tier (R07 consumes it). */
enum class ClaimReviewFlag { NONE, REVALIDATION_SUGGESTED }

/** Versioned applicability policy. [contradictionThreshold] contradictions that outnumber supports flag a claim. */
data class ApplicabilityPolicy(
    val version: String = "fot-applicability-1",
    val contradictionThreshold: Int = 3,
    val maxLimit: Int = 100,
)

interface KnowledgeApplicabilityService {
    /** T4–T6 claims ranked by context similarity, with out-of-distribution flags. */
    fun applicable(context: MarketContextFingerprint, limit: Int = 10): List<ApplicableKnowledge>

    /** Appends T7 evidence to a T5/T6 claim. Never upgrades or downgrades it. */
    fun recordObservation(claimId: String, observation: ObservationReport): ObservationResult

    fun reviewFlag(claimId: String): ClaimReviewFlag
}

/**
 * Context similarity: a weighted sum of five field matches, each in 0..1, rounded to 4 decimals.
 *
 * | Part | Weight | 1.0 | Partial | 0.0 |
 * |---|---|---|---|---|
 * | instrument | 0.30 | same symbol | 0.5: same known asset class | otherwise or unknown |
 * | timeframe | 0.15 | same timeframe | — | otherwise |
 * | regime | 0.30 | current regime is in the evidence | 0.5: claim records no regime | regime unseen or UNKNOWN |
 * | volatility | 0.15 | percentile inside the evidence interval | 1 − distance/25 percentile points | unknown on either side |
 * | session | 0.10 | session in the evidence sessions | — | otherwise or unknown |
 *
 * Deterministic: the same context and claim always give the same value.
 */
object ContextSimilarity {
    const val LABEL = "context similarity"
    val WEIGHTS: Map<String, Double> = linkedMapOf("instrument" to 0.30, "timeframe" to 0.15, "regime" to 0.30, "volatility" to 0.15, "session" to 0.10)
    const val VOLATILITY_FALLOFF_POINTS = 25.0

    data class Claim(
        val instrument: String,
        val assetClass: AssetClass,
        val timeframe: String,
        val regimes: Set<RegimeLabel>,
        val volMin: Double?,
        val volMax: Double?,
        val sessions: Set<String>,
    )

    fun claimOf(entry: ResearchMemoryEntry): Claim {
        val ec = entry.evidenceContext
        val regimes = ec?.regimeSamples?.filterValues { it > 0 }?.keys ?: listOfNotNull(parseRegime(entry.regime)).toSet()
        return Claim(
            instrument = ec?.instrument?.ifBlank { null } ?: entry.symbol,
            assetClass = ec?.assetClass ?: AssetClass.UNKNOWN,
            timeframe = ec?.timeframe?.ifBlank { null } ?: entry.timeframe,
            regimes = regimes,
            volMin = ec?.volatilityPercentileMin,
            volMax = ec?.volatilityPercentileMax,
            sessions = ec?.sessions.orEmpty().map { it.uppercase() }.toSet(),
        )
    }

    /** Canonical label of a stored regime string, or null when blank or not a known label. */
    fun parseRegime(stored: String): RegimeLabel? {
        if (stored.isBlank()) return null
        val canonical = RegimeLabel.fromId(stored.trim().uppercase())
        if (canonical != RegimeLabel.UNKNOWN) return canonical
        return RegimeVocabulary.fromAdxEma(stored.trim().uppercase()).takeIf { it != RegimeLabel.UNKNOWN }
    }

    private data class Parts(
        val instrument: Double, val timeframe: Double, val regime: Double, val volatility: Double, val session: Double,
    ) {
        fun asMap(): Map<String, Double> = linkedMapOf(
            "instrument" to instrument, "timeframe" to timeframe, "regime" to regime,
            "volatility" to volatility, "session" to session,
        )

        fun score(): Double {
            val raw = WEIGHTS.getValue("instrument") * instrument + WEIGHTS.getValue("timeframe") * timeframe +
                WEIGHTS.getValue("regime") * regime + WEIGHTS.getValue("volatility") * volatility +
                WEIGHTS.getValue("session") * session
            return Math.round(raw.coerceIn(0.0, 1.0) * 10_000.0) / 10_000.0
        }
    }

    private fun measure(context: MarketContextFingerprint, claim: Claim): Parts {
        val instrument = when {
            claim.instrument.isNotBlank() && claim.instrument.equals(context.instrument, ignoreCase = true) -> 1.0
            claim.assetClass != AssetClass.UNKNOWN && claim.assetClass == context.assetClass -> 0.5
            else -> 0.0
        }
        val timeframe = if (claim.timeframe.isNotBlank() && claim.timeframe.equals(context.timeframe, ignoreCase = true)) 1.0 else 0.0
        val regime = when {
            context.regime == RegimeLabel.UNKNOWN -> 0.0
            claim.regimes.isEmpty() -> 0.5
            context.regime in claim.regimes -> 1.0
            else -> 0.0
        }
        val v = context.volatilityPercentile
        val volatility = if (v == null || claim.volMin == null || claim.volMax == null) 0.0 else {
            val distance = when {
                v < claim.volMin -> claim.volMin - v
                v > claim.volMax -> v - claim.volMax
                else -> 0.0
            }
            (1.0 - distance / VOLATILITY_FALLOFF_POINTS).coerceIn(0.0, 1.0)
        }
        val session = if (context.session != null && context.session.uppercase() in claim.sessions) 1.0 else 0.0
        return Parts(instrument, timeframe, regime, volatility, session)
    }

    fun parts(context: MarketContextFingerprint, claim: Claim): Map<String, Double> = measure(context, claim).asMap()

    fun score(parts: Map<String, Double>): Double = Parts(
        parts["instrument"] ?: 0.0, parts["timeframe"] ?: 0.0, parts["regime"] ?: 0.0,
        parts["volatility"] ?: 0.0, parts["session"] ?: 0.0,
    ).score()

    fun of(context: MarketContextFingerprint, entry: ResearchMemoryEntry): Double = measure(context, claimOf(entry)).score()
}

/** Out-of-distribution test: the context lies outside the claim's recorded evidence range. */
object OutOfDistribution {
    data class Verdict(val outOfDistribution: Boolean, val reasons: List<String>)

    fun check(context: MarketContextFingerprint, entry: ResearchMemoryEntry): Verdict {
        val ec = entry.evidenceContext
        val claim = ContextSimilarity.claimOf(entry)
        val ood = ArrayList<String>()
        val notes = ArrayList<String>()
        if (ec == null) ood.add("Evidence range not recorded for this claim; the context cannot be confirmed inside it.")
        if (context.regime == RegimeLabel.UNKNOWN) {
            ood.add("Current regime is UNKNOWN.")
        } else if (claim.regimes.isNotEmpty() && context.regime !in claim.regimes) {
            ood.add("Regime ${context.regime.name} is not in the claim's evidence (${claim.regimes.joinToString { it.name }}).")
        }
        if (ec?.volatilityPercentileMin != null && ec.volatilityPercentileMax != null) {
            val v = context.volatilityPercentile
            when {
                v == null -> ood.add("Current volatility percentile is unavailable.")
                v < ec.volatilityPercentileMin || v > ec.volatilityPercentileMax ->
                    ood.add("Volatility percentile ${fmt(v)} is outside the evidence interval ${fmt(ec.volatilityPercentileMin)}–${fmt(ec.volatilityPercentileMax)}.")
            }
        }
        if (claim.assetClass != AssetClass.UNKNOWN && context.assetClass != AssetClass.UNKNOWN && claim.assetClass != context.assetClass) {
            ood.add("Instrument class ${context.assetClass.name} differs from the evidence (${claim.assetClass.name}).")
        } else if (claim.instrument.isNotBlank() && !claim.instrument.equals(context.instrument, ignoreCase = true)) {
            notes.add("Different instrument (${claim.instrument}) than ${context.instrument}.")
        }
        if (claim.timeframe.isNotBlank() && !claim.timeframe.equals(context.timeframe, ignoreCase = true)) {
            notes.add("Evidence timeframe ${claim.timeframe}; context ${context.timeframe}.")
        }
        if (ec != null && context.regimeModel != ec.regimeModel) notes.add("Regime model ${context.regimeModel} differs from the evidence model ${ec.regimeModel}.")
        return Verdict(ood.isNotEmpty(), ood + notes)
    }

    private fun fmt(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else String.format(java.util.Locale.ROOT, "%.1f", v)
}

/** The service over the R03 ledger. Read-only toward tiers. */
class LedgerKnowledgeApplicability(
    private val ledger: KnowledgeLedger,
    private val store: ResearchMemoryStore,
    val policy: ApplicabilityPolicy = ApplicabilityPolicy(),
) : KnowledgeApplicabilityService {

    private data class Match(val entry: ResearchMemoryEntry, val score: Double)

    private val bestFirst = compareByDescending<Match> { it.score }
        .thenByDescending { it.entry.tier!!.level }
        .thenBy { it.entry.id }

    override fun applicable(context: MarketContextFingerprint, limit: Int): List<ApplicableKnowledge> {
        val n = limit.coerceIn(1, policy.maxLimit)
        val qualityFlagged = context.dataQuality != DataQualityState.VALID && context.dataQuality != DataQualityState.SYNTHETIC
        val synthetic = context.feedMode == DataFeedMode.SYNTHETIC || context.dataQuality == DataQualityState.SYNTHETIC
        // Keep only the best n explanations. The lowest ranked entry sits at the head,
        // including tier and stable ID tie-breakers when a score is equal at the cutoff.
        val best = PriorityQueue(bestFirst.reversed())
        for (e in store.all()) {
            val tier = e.tier ?: continue
            // T4–T6 only: T1–T3 are not validated knowledge and T7 is an observation, not a claim tier.
            if (tier.level < KnowledgeTier.T4_BACKTEST_RESULT.level || tier == KnowledgeTier.T7_LIVE_OBSERVATION) continue
            if (e.isInvalidated) continue
            val score = ContextSimilarity.of(context, e)
            if (score <= 0.0) continue
            val candidate = Match(e, score)
            if (best.size == n) {
                if (bestFirst.compare(candidate, best.element()) >= 0) continue
                best.remove()
            }
            best.add(candidate)
        }
        return best.sortedWith(bestFirst).map { (e, score) ->
            // Build the labelled parts map only for entries that will be displayed.
            val parts = ContextSimilarity.parts(context, ContextSimilarity.claimOf(e))
            val ood = OutOfDistribution.check(context, e)
            val reasons = ArrayList(ood.reasons)
            if (qualityFlagged) reasons.add("Data quality ${context.dataQuality.label}: ${ContextSimilarity.LABEL} computed but flagged.")
            if (synthetic) reasons.add("Synthetic context: this describes a synthetic feed, not a market.")
            if (e.licenceCap != null) reasons.add("Claim capped at ${e.licenceCap.name}: ${e.ledgerNote.ifBlank { "synthetic or unverified dataset" }}")
            val flag = reviewFlagOf(e)
            if (flag == ClaimReviewFlag.REVALIDATION_SUGGESTED) reasons.add("Revalidation suggested: live contradictions outnumber supports.")
            ApplicableKnowledge(
                claimId = e.id, tier = e.tier!!, statement = e.statement, similarity = score, similarityParts = parts,
                sampleSizeInSimilarContexts = e.evidenceContext?.regimeSamples?.get(context.regime) ?: 0,
                outOfDistribution = ood.outOfDistribution, reasons = reasons, dataQualityFlagged = qualityFlagged,
                syntheticContext = synthetic, revalidationSuggested = flag == ClaimReviewFlag.REVALIDATION_SUGGESTED,
            )
        }
    }

    override fun recordObservation(claimId: String, observation: ObservationReport): ObservationResult {
        if (observation.evidenceRef.isBlank()) return ObservationResult.Rejected(KnowledgeLedger.EVIDENCE_REQUIRED, "An observation cites the evidence it rests on.")
        val entry = store.findById(claimId) ?: return ObservationResult.Rejected("UNKNOWN_CLAIM", "No claim $claimId.")
        val contextHash = observation.context.canonicalHash()
        val existing = entry.observations.firstOrNull {
            it.outcome == observation.outcome && it.contextHash == contextHash && it.evidenceIds == listOf(observation.evidenceRef)
        }
        if (existing != null) return ObservationResult.Duplicate(entry)
        val c = observation.context
        val text = observation.note.ifBlank {
            "${observation.outcome.name} in ${c.regime.name} ${c.instrument} ${c.timeframe} (${c.feedMode.name.lowercase()} feed, data ${c.dataQuality.label})."
        }
        return when (val r = ledger.attachObservation(claimId, text, observation.outcome, observation.context, listOf(observation.evidenceRef), observation.atMs)) {
            is LedgerResult.Accepted -> ObservationResult.Recorded(r.entry)
            is LedgerResult.Rejected -> ObservationResult.Rejected(r.code, r.message)
        }
    }

    override fun reviewFlag(claimId: String): ClaimReviewFlag = store.findById(claimId)?.let(::reviewFlagOf) ?: ClaimReviewFlag.NONE

    private fun reviewFlagOf(e: ResearchMemoryEntry): ClaimReviewFlag {
        val contradicts = e.observations.count { it.effectiveOutcome == ObservationOutcome.CONTRADICTS }
        val supports = e.observations.count { it.effectiveOutcome == ObservationOutcome.SUPPORTS }
        return if (contradicts >= policy.contradictionThreshold && contradicts > supports) ClaimReviewFlag.REVALIDATION_SUGGESTED else ClaimReviewFlag.NONE
    }
}

/** Builds fingerprints from a (replayed) series, point-in-time at bar [index]. */
object MarketContextFingerprints {
    const val VOLATILITY_WINDOW = 14
    const val VOLATILITY_LOOKBACK = 500

    fun forBar(
        series: MarketSeries,
        index: Int,
        dataQuality: DataQualityState,
        assetClass: AssetClass = AssetClass.UNKNOWN,
        session: String? = null,
        regimeModel: RegimeModel = RegimeModels.DEFAULT,
    ): MarketContextFingerprint {
        val i = index.coerceIn(0, (series.candles.size - 1).coerceAtLeast(0))
        val regime = if (series.candles.isEmpty()) RegimeLabel.UNKNOWN else regimeModel.classify(series.candles, i)
        return MarketContextFingerprint(
            instrument = series.symbol,
            assetClass = assetClass,
            timeframe = series.timeframe.label,
            regime = regime,
            volatilityPercentile = volatilityPercentile(series.candles, i),
            session = session,
            dataQuality = dataQuality,
            feedMode = if (series.isSynthetic) DataFeedMode.SYNTHETIC else DataFeedMode.HISTORICAL,
            asOfMs = series.candles.getOrNull(i)?.openTimeEpochMs ?: 0L,
            regimeModel = regimeModel.tag,
        )
    }

    /**
     * Percentile (0..100) of the mean true range over the last [window] bars ending at [index],
     * against the same measure at every earlier bar within [lookback]. Reads only `candles[0..index]`.
     * Null until there are at least `2 × window` bars of history.
     */
    fun volatilityPercentile(candles: List<Candle>, index: Int, window: Int = VOLATILITY_WINDOW, lookback: Int = VOLATILITY_LOOKBACK): Double? {
        if (index !in candles.indices || index < 2 * window) return null
        val start = max(window, index - lookback)
        // Only the bars that are compared: the first mean ends at start.
        val first = start - window + 1
        val tr = DoubleArray(index - first + 1) {
            val k = first + it
            val c = candles[k]
            max(c.high - c.low, max(abs(c.high - candles[k - 1].close), abs(c.low - candles[k - 1].close)))
        }
        if (tr.any { !it.isFinite() }) return null
        fun meanAt(end: Int): Double { var s = 0.0; for (k in end - window + 1..end) s += tr[k - first]; return s / window }
        val current = meanAt(index)
        var below = 0
        var total = 0
        for (end in start until index) { total++; if (meanAt(end) <= current) below++ }
        if (total == 0) return null
        return Math.round(below * 1_000.0 / total) / 10.0
    }
}
