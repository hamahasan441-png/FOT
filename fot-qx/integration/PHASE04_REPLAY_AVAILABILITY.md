# Phase 04 increment — replay identity and availability time

Status: library change delivered with JVM unit tests. Not wired to a UI.

> The as-of behaviour below was changed later: the replay no longer stops at the first unavailable
> event, and unknown availability is withheld. See
> [PHASE03_POINT_IN_TIME_REPAIRS.md](PHASE03_POINT_IN_TIME_REPAIRS.md).

## What was added

### Replay identity (`quant/replay/EventReplayer.kt`)

`ReplayIdentity` has two new trailing fields with defaults:

- `instrumentType: InstrumentType = InstrumentType.UNKNOWN`
- `sourceRevision: String? = null`

`CatalogEventSource.of` copies both values from the dataset manifest. Existing constructors
with six arguments still compile and keep the defaults.

`ReplayConversions.provenance` adds a `Source revision: …` note when the identity has a
revision. An identity without a revision produces the same provenance notes as before.

### Event availability time

- The `ReplayEvent` interface has `availableAtMs: Long?`, default `null`. `ReplayTrade`,
  `ReplayQuote` and `ReplayBook` accept it as a trailing constructor field with default `null`,
  so existing event constructors are unchanged. Catalog rows do not store availability time
  yet, so catalog replay events keep `null`; no time is guessed.
- `EventReplayer` has a new optional `asOfMs: Long? = null` parameter. When it is set, the
  replay is point-in-time: an event is applied only when its `availableAtMs` (or its event
  time when availability is `null`) is at or before `asOfMs`. The replay stops before the
  first event that is not yet available. This is a knowledge horizon, not an error: state
  stays `PAUSED` (or `READY` / `PLAYING`), `error` stays `null`, and `seek`, `step` and
  `advance` cannot pass the horizon. With `asOfMs = null` the replay behaves exactly as
  before.
- An event whose `availableAtMs` is earlier than its event time is impossible. Replay stops
  at that event with `ReplayError.Corrupt` and the message states the availability time and
  the event time. Seeking back before that event clears the stop, like other corrupt events.

## Tests

New `core/p23/src/test/kotlin/com/fot/core/p23/ReplayAvailabilityIdentityTest.kt` (6 tests):

1. A catalog replay source carries `FUTURES` and the source revision from the manifest;
   catalog events have no availability time; provenance notes include the revision.
2. Provenance notes stay unchanged when the identity has no revision.
3. An `asOfMs` cap stops before an unavailable event; cap equality is allowed; no cap
   applies every event.
4. Events without availability use their event time against the cap.
5. Availability before the event time gives `ReplayError.Corrupt`; seeking back clears it.
6. Availability applies to quotes as well; an unavailable quote keeps the replay `READY`.

Existing `EventReplayTest` (parity, gating, seek, checkpoints, failure behaviour) still
passes unchanged.

Commands and results in this workspace:

| Check | Result |
|---|---|
| `./gradlew :core:p23:test --tests "com.fot.core.p23.ReplayAvailabilityIdentityTest" --tests "com.fot.core.p23.EventReplayTest"` | `BUILD SUCCESSFUL`, exit 0; 17 tests, 1 skipped benchmark, 0 failures |
| `./gradlew :core:p23:test` | `BUILD SUCCESSFUL`, exit 0; 355 tests, 7 skipped, 0 failures |
| `python3 tools/phase2/scan_phase2.py` … `tools/phase24/scan_phase24.py` | PASS (6, 8, 7, 9, 9 checks; 0 failed) |

## Remaining Phase 04 work

- The CSV import and the catalog record file gained an optional availability-time column
  in a later increment (see [PHASE04_AVAILABILITY_COLUMN.md](PHASE04_AVAILABILITY_COLUMN.md)).
  Rows without a value still have `availableAtMs = null`.
- No UI control to set `asOfMs` or to show replay identity metadata.
- An explicit exchange calendar (sessions, holidays, early closes) was added for gap
  detection later (see [PHASE04_EXCHANGE_CALENDAR.md](PHASE04_EXCHANGE_CALENDAR.md));
  intraday break handling is still not covered.
- A pure feed call policy exists for rate limits, reconnects and stale feeds (see
  [PHASE04_FEED_CALL_POLICY.md](PHASE04_FEED_CALL_POLICY.md)); no live adapter uses it yet.
- Corporate-action adjustment status was added in a later increment (see
  [PHASE04_CORPORATE_ACTIONS.md](PHASE04_CORPORATE_ACTIONS.md)).
- No device or instrumentation test.
