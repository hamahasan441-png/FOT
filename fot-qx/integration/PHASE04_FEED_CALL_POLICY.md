# Phase 04 increment — feed call policy (rate limit, retry, stale feed)

Status: pure library delivered with JVM unit tests. No live adapter is wired to it yet.

## What was added

New file `core/p23/src/main/kotlin/com/fot/core/p23/marketdata/fetch/FeedCallPolicy.kt`.
All classes take the time from the caller and use no socket, thread or wall clock.

### `FeedRateLimiter` (token bucket)

- Settings: `maxRequests` per `windowMs`, optional `burst` (default `maxRequests`).
- The bucket starts full and never refills above `burst`.
- `tryAcquire(nowMs)` returns `RateLimitDecision.Allowed` or
  `RateLimitDecision.Wait(retryAfterMs)`.
- A clock that moves backwards does not add tokens.
- Non-positive settings are refused at construction.

### `FeedRetryPolicy` (bounded backoff)

- Settings: `maxAttempts` (default 3), `baseDelayMs` (1000), `maxDelayMs` (60 000),
  `multiplier` (2.0).
- `onFailure(failedAttempt, nowMs, retryAfterMs = null)` returns
  `RetryDecision.Retry(delayMs, nextAttemptAtMs)` or `RetryDecision.GiveUp(attempts)`.
- Delay is `baseDelayMs × multiplier^(failedAttempt − 1)`, capped at `maxDelayMs`.
- A server `Retry-After` value is honoured when it is longer than the computed delay and
  capped at 24 hours. A shorter value never shortens the backoff.
- No random jitter: the result is deterministic and testable.
- Invalid settings (zero attempts, zero base, max below base, multiplier below 1 or NaN)
  are refused at construction.

### `StaleFeedPolicy` (freshness of the last event)

- Settings: `staleAfterMs` (default 60 000), `delayedAfterMs` (default `staleAfterMs / 2`,
  or `null` for no delayed band).
- `classify(lastEventAtMs, nowMs)` returns `FeedFreshness`:
  `FRESH` (age ≤ delayed limit), `DELAYED` (age ≤ stale limit), `STALE` (older),
  `CLOCK_SKEW` (event time later than now) or `NO_DATA` (no event yet).
- Each value maps to a `DataQualityState` (`VALID`, `DELAYED`, `STALE`, `CLOCK_SKEW`,
  `DISCONNECTED`). Both limits are inclusive ("at most").

## Tests

New `core/p23/src/test/kotlin/com/fot/core/p23/marketdata/fetch/FeedCallPolicyTest.kt`
(5 tests):

1. Burst, denial wait, refill and burst cap in the token bucket.
2. Clock moving backwards does not refill; bad limiter settings are refused.
3. Exponential backoff, cap, Retry-After precedence and 24-hour cap, give-up, bad settings.
4. Freshness boundaries (inclusive limits), no delayed band, clock skew, no data, bad settings.
5. A fake-clock scenario: success, HTTP 429 with Retry-After, delayed to fresh, long outage to
   stale, retries give up after the attempt limit.

Commands and results in this workspace:

| Check | Result |
|---|---|
| `./gradlew :core:p23:test --tests "com.fot.core.p23.marketdata.fetch.FeedCallPolicyTest"` | `BUILD SUCCESSFUL`, exit 0; 5 tests, 0 failures |
| `./gradlew :core:p23:test` | `BUILD SUCCESSFUL`, exit 0; 365 tests, 7 skipped, 0 failures |
| `python3 tools/phase2/scan_phase2.py` … `tools/phase24/scan_phase24.py` | PASS (6, 8, 7, 9, 9 checks; 0 failed) |

## Remaining Phase 04 work

- The rate limit and the retry policy are used by the Binance archive download (see
  [PHASE04_BINANCE_ARCHIVE.md](PHASE04_BINANCE_ARCHIVE.md)). The stale-feed rule has no caller yet.
- `JForexAdapter` and the gateway providers do not call these policies yet; no live provider
  request, reconnect loop or streaming stale-feed handling exists.
- An explicit exchange calendar (sessions, holidays, early closes) was added for gap
  detection later (see [PHASE04_EXCHANGE_CALENDAR.md](PHASE04_EXCHANGE_CALENDAR.md));
  intraday break handling is still not covered.
- Corporate-action adjustment status was added in a later increment (see
  [PHASE04_CORPORATE_ACTIONS.md](PHASE04_CORPORATE_ACTIONS.md)).
- No device or instrumentation test.
