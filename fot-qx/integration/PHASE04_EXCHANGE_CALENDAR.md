# Phase 04 increment — exchange session and holiday calendar for gap detection

Status: library, catalog and import change delivered with JVM unit tests. No UI field for a
calendar and no holiday list is bundled.

## What was added

### `ExchangeCalendar` (`marketdata/ExchangeCalendar.kt`)

- `TradingSession(openMinute, closeMinute)`: one session in exchange-local time, minutes from
  local midnight; `closeMinute` is exclusive. An overnight session must be split at local
  midnight.
- `ExchangeCalendar(id, timeZone, sessions, tradingDays, holidays, earlyCloses,
  holidaySource)`:
  - A timestamp is open only on a trading day, not on a listed holiday, and inside a session
    window in the calendar's time zone.
  - `earlyCloses` maps an exchange-local date to its shorter session list.
  - `isOpenAt(timestampMs)` and `isExpectedClosure(timestampMs)` do the check.
  - Holidays and early closes are **caller-supplied** with a `holidaySource` label. No real
    exchange calendar is bundled and no holiday is guessed.
  - Construction refuses a blank id or source, empty sessions or trading days, an early-close
    day with no sessions, a date that is both a holiday and an early close, and an invalid
    session window.

### Import and gap detection (`CsvDatasetImporter.kt`, `DatasetSemanticsGuard.kt`)

- `CsvImportRequest` has a new optional `sessionCalendar: ExchangeCalendar? = null`.
- For bar data the importer passes `calendar::isExpectedClosure` to
  `DataQualityValidator.validateSeries`. Missing bar slots in holidays, weekends, non-trading
  hours and after an early close count as `expectedClosureBars`, not as gaps. A missing bar
  inside an open session is still a gap (`GAP_DETECTED`). Without a calendar the existing
  FX-style weekend rule stays in place; nothing changes for existing imports.
- Guard codes:
  - `CALENDAR_TIMEZONE_MISMATCH`: the calendar time zone must match `timezoneOfSession`
    (declare the exchange zone, for example `America/New_York`).
  - `SYNTHETIC_SESSION_CALENDAR`: synthetic data cannot claim an exchange session.
- The importer adds a quality-report issue that names the calendar id and holiday source.
- `DatasetManifest` has a new trailing field `sessionCalendar: SessionCalendarInfo? = null`
  (additive, schema version stays `1`) with id, time zone, sessions, trading days, holiday
  dates, early closes and holiday source. Old manifests decode with `null`.

Limits: gap detection still needs bar timestamps aligned to the timeframe (the existing
validator rule). Bars present outside a session are not rejected. Intraday breaks (for
example a lunch break) need a split `TradingSession` list; there is no per-day intraday break
model. Calendar data is not part of the dataset ID or fingerprint.

## Import screen (`feature/autonomous/DatasetImportSection.kt`)

- New "Corporate-action adjustment" chips (`NOT_APPLICABLE`, `UNADJUSTED`, `ADJUSTED`,
  `UNKNOWN`), passed to `buildDatasetImportRequest(...)` and shown in the result panel.
- `buildDatasetImportRequest` now sets `AssetClass.EQUITY` when `instrumentType = EQUITY`
  (before, only `BTC`/`ETH` → `CRYPTO`, everything else → `FX`).
- The Choose CSV button is disabled when the metadata would fail the guard: non-synthetic
  equity needs `ADJUSTED` or `UNADJUSTED`; synthetic data cannot use `ADJUSTED`/`UNADJUSTED`.
  A short hint explains each case. The screen was not viewed on a device.

## Tests

New `core/p23/src/test/kotlin/com/fot/core/p23/marketdata/ExchangeCalendarGapTest.kt`
(3 tests):

1. Sessions, weekends, a holiday, an early close, time-zone conversion and invalid settings.
2. `validateSeries` with the calendar excludes 52 holiday/overnight/early-close slots, keeps
   a missing open bar and a whole missing trading day as gaps, and flags gaps without the
   calendar.
3. Importer applies the calendar, stores the summary in the manifest (JSON round trip and old
   JSON without the field), reports open-session gaps, rejects a time-zone mismatch with
   `CALENDAR_TIMEZONE_MISMATCH` and synthetic use with `SYNTHETIC_SESSION_CALENDAR`.

`DatasetImportRequestTest` has one new test (5 total): `EQUITY` maps to `AssetClass.EQUITY`,
`UNKNOWN`/`NOT_APPLICABLE` are rejected by the guard for non-synthetic equity,
`ADJUSTED`/`UNADJUSTED` pass, and synthetic data cannot claim a real treatment.

Commands and results in this workspace:

| Check | Result |
|---|---|
| `./gradlew :core:p23:test --tests "com.fot.core.p23.marketdata.ExchangeCalendarGapTest" --tests "com.fot.core.p23.marketdata.DatasetSemanticsGuardTest" --tests "com.fot.core.p23.marketdata.CorporateActionAdjustmentTest"` | `BUILD SUCCESSFUL`, exit 0; 14 tests, 0 failures |
| `./gradlew :feature:autonomous:compileDebugKotlin :feature:autonomous:testDebugUnitTest` | `BUILD SUCCESSFUL`, exit 0; 5 tests, 0 failures |
| `./gradlew :core:p23:test` | `BUILD SUCCESSFUL`, exit 0; 373 tests, 7 skipped, 0 failures |
| `python3 tools/phase2/scan_phase2.py` … `tools/phase24/scan_phase24.py` | PASS (6, 8, 7, 9, 9 checks; 0 failed) |

## Remaining Phase 04 work

- No import screen field for a session calendar; only code callers can pass one.
- No bundled holiday calendar (by design) and no intraday-break schedule per day.
- No live or streaming adapter calls the feed call policy yet.
- No device or instrumentation test; the screen was not viewed.
