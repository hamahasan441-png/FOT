package com.fot.core.p23.marketdata.fetch

import com.fot.core.p23.marketdata.DataQualityState

/*
 * Phase 04 feed call policy for remote market-data providers. Three small, pure, clock-driven
 * rules that a live or historical adapter can call before and after a request:
 *
 *  - [FeedRateLimiter]: token bucket, never more than the allowed request rate.
 *  - [FeedRetryPolicy]: bounded exponential backoff, and a server Retry-After value is honoured.
 *  - [StaleFeedPolicy]: classifies the age of the last event as fresh, delayed, stale, clock-skewed
 *    or missing.
 *
 * Nothing here opens a socket, spawns a thread or reads the wall clock. The caller passes the time.
 */

sealed interface RateLimitDecision {
    /** A request slot was taken. */
    data object Allowed : RateLimitDecision
    /** No slot now; try again after [retryAfterMs] milliseconds. */
    data class Wait(val retryAfterMs: Long) : RateLimitDecision
}

/**
 * Token bucket: up to [burst] requests at once, refilled at [maxRequests] per [windowMs].
 * The bucket starts full. A clock that goes backwards does not add tokens.
 */
class FeedRateLimiter(
    private val maxRequests: Int,
    private val windowMs: Long,
    private val burst: Int = maxRequests,
) {
    init {
        require(maxRequests > 0) { "maxRequests must be positive" }
        require(windowMs > 0L) { "windowMs must be positive" }
        require(burst > 0) { "burst must be positive" }
    }

    private val refillPerMs: Double = maxRequests.toDouble() / windowMs.toDouble()
    private var tokens: Double = burst.toDouble()
    private var lastRefillMs: Long? = null

    fun tryAcquire(nowMs: Long): RateLimitDecision {
        val last = lastRefillMs
        if (last == null) {
            lastRefillMs = nowMs
        } else if (nowMs > last) {
            tokens = minOf(burst.toDouble(), tokens + (nowMs - last) * refillPerMs)
            lastRefillMs = nowMs
        }
        if (tokens >= 1.0) {
            tokens -= 1.0
            return RateLimitDecision.Allowed
        }
        val waitMs = kotlin.math.ceil((1.0 - tokens) / refillPerMs).toLong().coerceAtLeast(1L)
        return RateLimitDecision.Wait(waitMs)
    }
}

sealed interface RetryDecision {
    /** Wait [delayMs] from now, then try again at [nextAttemptAtMs]. */
    data class Retry(val delayMs: Long, val nextAttemptAtMs: Long) : RetryDecision
    /** No attempts left; report the failure. */
    data class GiveUp(val attempts: Int) : RetryDecision
}

/**
 * Bounded exponential retry for a failed call. [failedAttempt] is 1 for the first failure.
 * Delay = base × multiplier^(failedAttempt - 1), capped at [maxDelayMs]. A server Retry-After
 * value is honoured when it is longer, capped at 24 hours. No random jitter: the result is
 * deterministic and testable.
 */
class FeedRetryPolicy(
    private val maxAttempts: Int = 3,
    private val baseDelayMs: Long = 1_000L,
    private val maxDelayMs: Long = 60_000L,
    private val multiplier: Double = 2.0,
) {
    init {
        require(maxAttempts >= 1) { "maxAttempts must be >= 1" }
        require(baseDelayMs > 0L) { "baseDelayMs must be positive" }
        require(maxDelayMs >= baseDelayMs) { "maxDelayMs must be >= baseDelayMs" }
        require(multiplier.isFinite() && multiplier >= 1.0) { "multiplier must be >= 1" }
    }

    fun onFailure(failedAttempt: Int, nowMs: Long, retryAfterMs: Long? = null): RetryDecision {
        require(failedAttempt >= 1) { "failedAttempt must be >= 1" }
        if (failedAttempt >= maxAttempts) return RetryDecision.GiveUp(failedAttempt)
        val raw = baseDelayMs.toDouble() * Math.pow(multiplier, (failedAttempt - 1).toDouble())
        var delayMs = raw.takeIf { it.isFinite() && it < maxDelayMs.toDouble() }?.toLong()?.coerceAtLeast(1L) ?: maxDelayMs
        if (retryAfterMs != null) delayMs = maxOf(delayMs, retryAfterMs.coerceIn(0L, MAX_RETRY_AFTER_MS))
        return RetryDecision.Retry(delayMs = delayMs, nextAttemptAtMs = nowMs + delayMs)
    }

    companion object {
        const val MAX_RETRY_AFTER_MS: Long = 24L * 60L * 60L * 1_000L
    }
}

/** Freshness of a feed, with the data-quality state it maps to. */
enum class FeedFreshness(val quality: DataQualityState) {
    FRESH(DataQualityState.VALID),
    DELAYED(DataQualityState.DELAYED),
    STALE(DataQualityState.STALE),
    /** The last event time is later than now; the clock or the feed timestamp is wrong. */
    CLOCK_SKEW(DataQualityState.CLOCK_SKEW),
    /** No event has arrived yet. */
    NO_DATA(DataQualityState.DISCONNECTED),
}

/**
 * Age rule for the last event of a feed: at most [delayedAfterMs] is fresh, at most [staleAfterMs]
 * is delayed, more is stale. Both limits are inclusive ("at most").
 */
class StaleFeedPolicy(
    val staleAfterMs: Long = 60_000L,
    val delayedAfterMs: Long? = staleAfterMs / 2,
) {
    init {
        require(staleAfterMs > 0L) { "staleAfterMs must be positive" }
        require(delayedAfterMs == null || (delayedAfterMs >= 0L && delayedAfterMs <= staleAfterMs)) {
            "delayedAfterMs must be null or between 0 and staleAfterMs"
        }
    }

    fun classify(lastEventAtMs: Long?, nowMs: Long): FeedFreshness {
        if (lastEventAtMs == null) return FeedFreshness.NO_DATA
        if (lastEventAtMs > nowMs) return FeedFreshness.CLOCK_SKEW
        val age = nowMs - lastEventAtMs
        if (age > staleAfterMs) return FeedFreshness.STALE
        if (delayedAfterMs != null && age > delayedAfterMs) return FeedFreshness.DELAYED
        return FeedFreshness.FRESH
    }
}
