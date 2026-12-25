package com.fot.core.marketdata

import com.fot.core.model.Candle
import com.fot.core.model.DataFreshness
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import kotlin.math.abs

/** A candle that passed validation and keeps its feed identity and provider timestamp. */
data class NormalizedCandle(
    val feedId: String,
    val instrumentId: InstrumentId,
    val timeframe: Timeframe,
    val candle: Candle,
    val providerTimestampMs: Long,
    val receivedAtMs: Long,
)

sealed interface NormalizationResult {
    data class Accepted(val normalized: NormalizedCandle) : NormalizationResult
    data class Rejected(val code: String, val reason: String) : NormalizationResult
}

/** Validates OHLC invariants and timestamp sanity. Never repairs or silently changes values. */
class MarketDataNormalizer {
    fun normalize(
        feed: FeedIdentity,
        instrumentId: InstrumentId,
        timeframe: Timeframe,
        candle: Candle,
        providerTimestampMs: Long,
        receivedAtMs: Long,
    ): NormalizationResult {
        val values = listOf(candle.open, candle.high, candle.low, candle.close, candle.volume)
        if (values.any { it.isNaN() || it.isInfinite() }) {
            return NormalizationResult.Rejected("NON_FINITE_VALUE", "Candle contains NaN or infinite values")
        }
        if (candle.open <= 0.0 || candle.high <= 0.0 || candle.low <= 0.0 || candle.close <= 0.0) {
            return NormalizationResult.Rejected("NON_POSITIVE_PRICE", "OHLC prices must be positive")
        }
        if (candle.high < maxOf(candle.open, candle.close)) {
            return NormalizationResult.Rejected("HIGH_BELOW_BODY", "high must be >= max(open, close)")
        }
        if (candle.low > minOf(candle.open, candle.close)) {
            return NormalizationResult.Rejected("LOW_ABOVE_BODY", "low must be <= min(open, close)")
        }
        if (candle.high < candle.low) {
            return NormalizationResult.Rejected("HIGH_BELOW_LOW", "high must be >= low")
        }
        if (candle.volume < 0.0) {
            return NormalizationResult.Rejected("NEGATIVE_VOLUME", "volume must be >= 0")
        }
        if (candle.openTimeEpochMs <= 0L) {
            return NormalizationResult.Rejected("INVALID_OPEN_TIME", "openTimeEpochMs must be a positive UTC epoch")
        }
        if (providerTimestampMs <= 0L) {
            return NormalizationResult.Rejected("INVALID_PROVIDER_TIMESTAMP", "providerTimestampMs must be positive")
        }
        val stepMs = timeframe.minutes * 60_000L
        if (candle.openTimeEpochMs % stepMs != 0L) {
            return NormalizationResult.Rejected("UNALIGNED_OPEN_TIME", "openTime is not aligned to the timeframe grid")
        }
        return NormalizationResult.Accepted(
            NormalizedCandle(
                feedId = feed.feedId,
                instrumentId = instrumentId,
                timeframe = timeframe,
                candle = candle,
                providerTimestampMs = providerTimestampMs,
                receivedAtMs = receivedAtMs,
            ),
        )
    }
}

enum class TimestampIssue(val label: String) {
    NON_POSITIVE_TIMESTAMP("Non-positive timestamp"),
    FUTURE_PROVIDER_TIMESTAMP("Provider timestamp is in the future"),
    CLOCK_SKEW_EXCEEDED("Clock skew between provider and local clock exceeds the threshold"),
    OUT_OF_ORDER("Provider timestamp is older than the previous event"),
}

data class TimestampReport(
    val accepted: Boolean,
    val clockSkewMs: Long,
    val issues: List<TimestampIssue>,
) {
    val blockingIssues: List<TimestampIssue>
        get() = issues.filter { it != TimestampIssue.CLOCK_SKEW_EXCEEDED }
}

/**
 * Validates provider timestamps against the local clock and the previous event.
 * Clock skew is reported; future timestamps, non-positive timestamps and out-of-order events
 * are blocking.
 */
class TimestampValidator(
    private val maxClockSkewMs: Long = 5 * 60_000L,
    private val maxFutureToleranceMs: Long = 60_000L,
) {
    fun validate(
        providerTimestampMs: Long,
        localReceivedAtMs: Long,
        previousProviderTimestampMs: Long? = null,
    ): TimestampReport {
        val issues = ArrayList<TimestampIssue>()
        val skew = providerTimestampMs - localReceivedAtMs
        if (providerTimestampMs <= 0L) issues.add(TimestampIssue.NON_POSITIVE_TIMESTAMP)
        if (providerTimestampMs > localReceivedAtMs + maxFutureToleranceMs) issues.add(TimestampIssue.FUTURE_PROVIDER_TIMESTAMP)
        if (abs(skew) > maxClockSkewMs) issues.add(TimestampIssue.CLOCK_SKEW_EXCEEDED)
        if (previousProviderTimestampMs != null && providerTimestampMs < previousProviderTimestampMs) {
            issues.add(TimestampIssue.OUT_OF_ORDER)
        }
        val accepted = issues.none {
            it == TimestampIssue.NON_POSITIVE_TIMESTAMP ||
                it == TimestampIssue.FUTURE_PROVIDER_TIMESTAMP ||
                it == TimestampIssue.OUT_OF_ORDER
        }
        return TimestampReport(accepted = accepted, clockSkewMs = skew, issues = issues)
    }
}

enum class DuplicateClassification { NEW, DUPLICATE_IDENTICAL, CONFLICT }

/** Duplicate/conflict classification for one series (feed + instrument + timeframe + open time). */
class DuplicateDetector {
    fun classify(existing: Candle?, incoming: Candle): DuplicateClassification {
        if (existing == null) return DuplicateClassification.NEW
        if (existing.openTimeEpochMs != incoming.openTimeEpochMs) return DuplicateClassification.NEW
        return if (candlesIdentical(existing, incoming)) {
            DuplicateClassification.DUPLICATE_IDENTICAL
        } else {
            DuplicateClassification.CONFLICT
        }
    }

    fun candlesIdentical(a: Candle, b: Candle): Boolean =
        a.openTimeEpochMs == b.openTimeEpochMs &&
            a.open == b.open && a.high == b.high && a.low == b.low && a.close == b.close && a.volume == b.volume
}

data class GapRange(
    val afterOpenTimeMs: Long,
    val beforeOpenTimeMs: Long,
    val missingBars: Int,
)

data class GapReport(
    val gaps: List<GapRange>,
    val missingCount: Int,
) {
    val hasGaps: Boolean get() = gaps.isNotEmpty()
}

/**
 * Detects missing candle intervals against the timeframe grid. Expects unique, ordered candles. A bar that would have
 * opened while the market is [closed] is not missing.
 */
class GapDetector(private val closed: (Long) -> Boolean = { false }) {
    fun detect(candles: List<Candle>, timeframe: Timeframe): GapReport {
        if (candles.size < 2) return GapReport(emptyList(), 0)
        val stepMs = timeframe.minutes * 60_000L
        val gaps = ArrayList<GapRange>()
        var missing = 0
        for (i in 1 until candles.size) {
            val prev = candles[i - 1].openTimeEpochMs
            val next = candles[i].openTimeEpochMs
            val diff = next - prev
            if (diff > stepMs && diff % stepMs == 0L) {
                val missingBars = (prev + stepMs until next step stepMs).count { !closed(it) }
                if (missingBars > 0) {
                    gaps.add(GapRange(afterOpenTimeMs = prev, beforeOpenTimeMs = next, missingBars = missingBars))
                    missing += missingBars
                }
            }
        }
        return GapReport(gaps, missing)
    }
}

sealed interface MergeResult {
    data class Merged(
        val candles: List<Candle>,
        val duplicatesIgnored: Int,
        val conflictsQuarantined: List<Candle>,
    ) : MergeResult

    data class FeedMismatch(val historyFeedId: String, val liveFeedId: String) : MergeResult
}

/**
 * Merges history and live candles for the SAME feed identity only.
 * Different feed ids are refused (no silent feed blending). Conflicting duplicates keep the
 * existing candle and quarantine the new one.
 */
class HistoricalLiveMerger(private val duplicateDetector: DuplicateDetector = DuplicateDetector()) {
    fun merge(
        historyFeedId: String,
        history: List<Candle>,
        liveFeedId: String,
        live: List<Candle>,
    ): MergeResult {
        if (historyFeedId != liveFeedId) return MergeResult.FeedMismatch(historyFeedId, liveFeedId)
        val byTime = LinkedHashMap<Long, Candle>()
        history.sortedBy { it.openTimeEpochMs }.forEach { byTime[it.openTimeEpochMs] = it }
        var duplicates = 0
        val quarantined = ArrayList<Candle>()
        live.sortedBy { it.openTimeEpochMs }.forEach { incoming ->
            val existing = byTime[incoming.openTimeEpochMs]
            when (duplicateDetector.classify(existing, incoming)) {
                DuplicateClassification.NEW -> byTime[incoming.openTimeEpochMs] = incoming
                DuplicateClassification.DUPLICATE_IDENTICAL -> duplicates++
                DuplicateClassification.CONFLICT -> quarantined.add(incoming)
            }
        }
        return MergeResult.Merged(
            candles = byTime.values.sortedBy { it.openTimeEpochMs },
            duplicatesIgnored = duplicates,
            conflictsQuarantined = quarantined,
        )
    }
}

/**
 * Freshness thresholds expressed in bar durations. [settleMs] is the time a feed takes to hand on a bar that
 * just ended: until then the bar before it is still the newest one there can be.
 */
class FreshnessEvaluator(
    private val freshBars: Double = 1.0,
    private val delayedBars: Double = 3.0,
    private val settleMs: Long = 0L,
) {
    fun evaluate(
        identity: FeedIdentity,
        lastCandleOpenTimeMs: Long?,
        timeframe: Timeframe,
        nowMs: Long,
        hasData: Boolean,
    ): DataFreshness {
        if (identity.sourceKind == DataSourceKind.NOT_CONFIGURED) return DataFreshness.UNAVAILABLE
        if (!hasData || lastCandleOpenTimeMs == null) return DataFreshness.UNAVAILABLE
        if (identity.sourceKind == DataSourceKind.SYNTHETIC_DEMO) {
            // Synthetic fixture freshness is evaluated only relative to the fixture; it is never "live".
            return DataFreshness.FRESH
        }
        val barMs = timeframe.minutes * 60_000L
        val closeTime = lastCandleOpenTimeMs + barMs
        val age = nowMs - closeTime
        val base = when {
            age <= freshBars * barMs + settleMs -> DataFreshness.FRESH
            age <= delayedBars * barMs -> DataFreshness.DELAYED
            else -> DataFreshness.STALE
        }
        return if (identity.sourceKind == DataSourceKind.DELAYED_LICENSED && base == DataFreshness.FRESH) {
            DataFreshness.DELAYED
        } else {
            base
        }
    }

    fun freshnessLabel(identity: FeedIdentity, freshness: DataFreshness): String = when (identity.sourceKind) {
        DataSourceKind.SYNTHETIC_DEMO -> "Synthetic fixture freshness (not live market data)"
        DataSourceKind.NOT_CONFIGURED -> "Unavailable — live market data is NOT CONFIGURED"
        DataSourceKind.DELAYED_LICENSED -> "${freshness.label} licensed delayed feed"
        DataSourceKind.IMPORTED_FILE -> "History, not updated"
        DataSourceKind.LIVE_LICENSED -> if (identity.isSynthetic) "Synthetic fixture freshness (not live market data)" else "${freshness.label} licensed feed"
    }
}

data class QuarantinedCandle(
    val key: SeriesKey,
    val candle: Candle,
    val reason: String,
    val existing: Candle?,
)

data class DataQualityReport(
    val feedId: String,
    val isSynthetic: Boolean,
    val sourceKind: DataSourceKind,
    val instrumentId: InstrumentId,
    val timeframe: Timeframe,
    val freshness: DataFreshness,
    val freshnessLabel: String,
    val missingCount: Int,
    val gaps: List<GapRange>,
    val duplicatesIgnored: Int,
    val conflictsQuarantined: Int,
    val clockSkewMs: Long?,
    val lastProviderTimestampMs: Long?,
    val checkedAtMs: Long,
    val volumeSemantics: VolumeSemantics,
    val issues: List<String>,
    val liveLabelAllowed: Boolean,
) {
    val hasBlockingIssues: Boolean get() = issues.isNotEmpty()
}

/** Evaluates freshness, gaps and issues into a single honest quality report. */
object DataQualityEvaluator {
    fun build(
        feed: FeedIdentity,
        capabilities: ProviderCapabilities,
        instrumentId: InstrumentId,
        timeframe: Timeframe,
        candles: List<Candle>,
        gapReport: GapReport,
        duplicatesIgnored: Int,
        conflictsQuarantined: Int,
        clockSkewMs: Long?,
        lastProviderTimestampMs: Long?,
        checkedAtMs: Long,
        connection: MarketConnectionState,
        freshnessEvaluator: FreshnessEvaluator = FreshnessEvaluator(),
    ): DataQualityReport {
        val freshness = freshnessEvaluator.evaluate(
            identity = feed,
            lastCandleOpenTimeMs = candles.lastOrNull()?.openTimeEpochMs,
            timeframe = timeframe,
            nowMs = checkedAtMs,
            hasData = candles.isNotEmpty(),
        )
        val issues = ArrayList<String>()
        if (feed.sourceKind == DataSourceKind.SYNTHETIC_DEMO) issues.add("SYNTHETIC_DEMO_DATA: deterministic fixture, not market data")
        if (feed.sourceKind == DataSourceKind.NOT_CONFIGURED) issues.add("LIVE_DATA_NOT_CONFIGURED")
        if (candles.isEmpty()) issues.add("NO_DATA")
        if (gapReport.hasGaps) issues.add("MISSING_BARS: ${gapReport.missingCount}")
        if (conflictsQuarantined > 0) issues.add("CONFLICTING_CANDLES_QUARANTINED: $conflictsQuarantined")
        if (duplicatesIgnored > 0) issues.add("DUPLICATES_IGNORED: $duplicatesIgnored")
        if (freshness == DataFreshness.STALE) issues.add("STALE_DATA")
        if (freshness == DataFreshness.DELAYED) issues.add("DELAYED_DATA")
        if (!connection.carriesLiveState) issues.add("NOT_CONNECTED_FOR_LIVE")
        val liveAllowed = feed.liveLabelAllowed(freshness, connection) &&
            hasNoLiveBlockingIssue(issues)
        return DataQualityReport(
            feedId = feed.feedId,
            isSynthetic = feed.isSynthetic,
            sourceKind = feed.sourceKind,
            instrumentId = instrumentId,
            timeframe = timeframe,
            freshness = freshness,
            freshnessLabel = freshnessEvaluator.freshnessLabel(feed, freshness),
            missingCount = gapReport.missingCount,
            gaps = gapReport.gaps,
            duplicatesIgnored = duplicatesIgnored,
            conflictsQuarantined = conflictsQuarantined,
            clockSkewMs = clockSkewMs,
            lastProviderTimestampMs = lastProviderTimestampMs,
            checkedAtMs = checkedAtMs,
            volumeSemantics = capabilities.volumeSemantics,
            issues = issues,
            liveLabelAllowed = liveAllowed,
        )
    }

    private fun hasNoLiveBlockingIssue(issues: List<String>): Boolean =
        issues.none {
            it.startsWith("SYNTHETIC_DEMO") || it.startsWith("NO_DATA") || it == "STALE_DATA" ||
                it == "DELAYED_DATA" || it == "LIVE_DATA_NOT_CONFIGURED" || it.startsWith("MISSING_BARS") ||
                it.startsWith("CONFLICTING_CANDLES")
        }
}

private val MarketConnectionState.carriesLiveState: Boolean
    get() = this == MarketConnectionState.CONNECTED
