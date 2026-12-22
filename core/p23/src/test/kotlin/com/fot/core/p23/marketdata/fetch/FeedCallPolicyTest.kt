package com.fot.core.p23.marketdata.fetch

import com.fot.core.p23.marketdata.DataQualityState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedCallPolicyTest {
    @Test
    fun tokenBucketAllowsBurstThenWaitsForRefill() {
        // 60 requests per 60 s = one token per 1000 ms; burst of 2 starts full.
        val limiter = FeedRateLimiter(maxRequests = 60, windowMs = 60_000L, burst = 2)
        assertEquals(RateLimitDecision.Allowed, limiter.tryAcquire(0L))
        assertEquals(RateLimitDecision.Allowed, limiter.tryAcquire(0L))
        assertEquals(RateLimitDecision.Wait(1_000L), limiter.tryAcquire(0L))
        assertEquals(RateLimitDecision.Wait(500L), limiter.tryAcquire(500L))
        assertEquals(RateLimitDecision.Allowed, limiter.tryAcquire(1_000L))
        assertEquals(RateLimitDecision.Wait(1_000L), limiter.tryAcquire(1_000L))
        // A long idle period never fills above the burst.
        assertEquals(RateLimitDecision.Allowed, limiter.tryAcquire(1_000_000L))
        assertEquals(RateLimitDecision.Allowed, limiter.tryAcquire(1_000_000L))
        assertEquals(RateLimitDecision.Wait(1_000L), limiter.tryAcquire(1_000_000L))
    }

    @Test
    fun clockGoingBackwardsDoesNotRefillAndInvalidSettingsAreRefused() {
        val limiter = FeedRateLimiter(maxRequests = 1, windowMs = 1_000L)
        assertEquals(RateLimitDecision.Allowed, limiter.tryAcquire(10_000L))
        assertEquals(RateLimitDecision.Wait(1_000L), limiter.tryAcquire(5_000L))
        assertEquals(RateLimitDecision.Wait(1_000L), limiter.tryAcquire(5_000L))
        assertEquals(RateLimitDecision.Allowed, limiter.tryAcquire(11_000L))
        for (bad in listOf<() -> Unit>(
            { FeedRateLimiter(0, 1_000L) },
            { FeedRateLimiter(1, 0L) },
            { FeedRateLimiter(1, 1_000L, burst = 0) },
        )) {
            assertTrue(runCatching { bad() }.isFailure)
        }
    }

    @Test
    fun retryPolicyGivesBoundedExponentialBackoffAndHonoursRetryAfter() {
        val policy = FeedRetryPolicy(maxAttempts = 5, baseDelayMs = 1_000L, maxDelayMs = 5_000L, multiplier = 2.0)
        assertEquals(RetryDecision.Retry(1_000L, 11_000L), policy.onFailure(1, 10_000L))
        assertEquals(RetryDecision.Retry(2_000L, 12_000L), policy.onFailure(2, 10_000L))
        assertEquals(RetryDecision.Retry(4_000L, 14_000L), policy.onFailure(3, 10_000L))
        // 8000 capped at maxDelayMs.
        assertEquals(RetryDecision.Retry(5_000L, 15_000L), policy.onFailure(4, 10_000L))
        assertEquals(RetryDecision.GiveUp(5), policy.onFailure(5, 10_000L))
        // A longer server Retry-After wins; a shorter one does not shorten the backoff.
        assertEquals(RetryDecision.Retry(7_000L, 17_000L), policy.onFailure(1, 10_000L, retryAfterMs = 7_000L))
        assertEquals(RetryDecision.Retry(1_000L, 11_000L), policy.onFailure(1, 10_000L, retryAfterMs = 100L))
        // Retry-After is capped at 24 hours; negative values are treated as zero.
        val day = FeedRetryPolicy.MAX_RETRY_AFTER_MS
        assertEquals(RetryDecision.Retry(day, 10_000L + day), policy.onFailure(1, 10_000L, retryAfterMs = day * 100))
        assertEquals(RetryDecision.Retry(1_000L, 11_000L), policy.onFailure(1, 10_000L, retryAfterMs = -50L))
        // One attempt: the first failure is final.
        assertEquals(RetryDecision.GiveUp(1), FeedRetryPolicy(maxAttempts = 1).onFailure(1, 0L))
        for (bad in listOf<() -> Unit>(
            { FeedRetryPolicy(maxAttempts = 0) },
            { FeedRetryPolicy(baseDelayMs = 0L) },
            { FeedRetryPolicy(baseDelayMs = 2_000L, maxDelayMs = 1_000L) },
            { FeedRetryPolicy(multiplier = 0.5) },
            { FeedRetryPolicy(multiplier = Double.NaN) },
        )) {
            assertTrue(runCatching { bad() }.isFailure)
        }
    }

    @Test
    fun staleFeedPolicyClassifiesAgeAtInclusiveLimits() {
        val policy = StaleFeedPolicy(staleAfterMs = 60_000L, delayedAfterMs = 30_000L)
        assertEquals(FeedFreshness.NO_DATA, policy.classify(null, 1_000_000L))
        assertEquals(DataQualityState.DISCONNECTED, FeedFreshness.NO_DATA.quality)
        assertEquals(FeedFreshness.FRESH, policy.classify(1_000_000L, 1_000_000L))
        assertEquals(FeedFreshness.FRESH, policy.classify(1_000_000L, 1_030_000L))
        assertEquals(FeedFreshness.DELAYED, policy.classify(1_000_000L, 1_030_001L))
        assertEquals(FeedFreshness.DELAYED, policy.classify(1_000_000L, 1_060_000L))
        assertEquals(FeedFreshness.STALE, policy.classify(1_000_000L, 1_060_001L))
        assertEquals(FeedFreshness.CLOCK_SKEW, policy.classify(1_000_001L, 1_000_000L))
        assertEquals(DataQualityState.CLOCK_SKEW, FeedFreshness.CLOCK_SKEW.quality)
        // A policy without a delayed band goes straight from fresh to stale.
        val simple = StaleFeedPolicy(staleAfterMs = 1_000L, delayedAfterMs = null)
        assertEquals(FeedFreshness.FRESH, simple.classify(0L, 1_000L))
        assertEquals(FeedFreshness.STALE, simple.classify(0L, 1_001L))
        for (bad in listOf<() -> Unit>(
            { StaleFeedPolicy(staleAfterMs = 0L) },
            { StaleFeedPolicy(staleAfterMs = 1_000L, delayedAfterMs = -1L) },
            { StaleFeedPolicy(staleAfterMs = 1_000L, delayedAfterMs = 2_000L) },
        )) {
            assertTrue(runCatching { bad() }.isFailure)
        }
    }

    @Test
    fun rateLimitRetryAndFreshnessWorkTogetherWithAFakeClock() {
        val limiter = FeedRateLimiter(maxRequests = 2, windowMs = 10_000L, burst = 2)
        val retry = FeedRetryPolicy(maxAttempts = 3, baseDelayMs = 1_000L, maxDelayMs = 10_000L)
        val stale = StaleFeedPolicy(staleAfterMs = 60_000L, delayedAfterMs = 5_000L)
        var now = 0L
        var lastEventAt: Long? = null
        val events = ArrayList<String>()

        // First call succeeds and delivers an event.
        assertEquals(RateLimitDecision.Allowed, limiter.tryAcquire(now))
        lastEventAt = now
        events += "ok@0"
        assertEquals(FeedFreshness.FRESH, stale.classify(lastEventAt, now))

        // Second call fails with HTTP 429 and Retry-After 5 s; the retry delay honours it.
        now = 1_000L
        assertEquals(RateLimitDecision.Allowed, limiter.tryAcquire(now))
        val decision = retry.onFailure(1, now, retryAfterMs = 5_000L)
        assertEquals(RetryDecision.Retry(5_000L, 6_000L), decision)
        now = 6_000L
        // Six seconds after the last event: past the 5 s delayed limit, inside the 60 s stale limit.
        assertEquals(FeedFreshness.DELAYED, stale.classify(lastEventAt, now))
        // Two tokens were spent; 6 s of refill at one token per 5 s gives 1.2 tokens.
        assertEquals(RateLimitDecision.Allowed, limiter.tryAcquire(now))
        lastEventAt = now
        assertEquals(FeedFreshness.FRESH, stale.classify(lastEventAt, now))

        // Long outage: freshness turns stale and retries eventually give up.
        now += 61_000L
        assertEquals(FeedFreshness.STALE, stale.classify(lastEventAt, now))
        assertEquals(DataQualityState.STALE, stale.classify(lastEventAt, now).quality)
        assertEquals(RetryDecision.Retry(2_000L, now + 2_000L), retry.onFailure(2, now))
        assertEquals(RetryDecision.GiveUp(3), retry.onFailure(3, now + 2_000L))
        events += "gave-up@${now + 2_000L}"
        assertEquals(listOf("ok@0", "gave-up@69000"), events)
    }
}
