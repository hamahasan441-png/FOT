# Phase 04 increment — import screen fields for venue, instrument type and source revision

Status: UI fields and request builder delivered; JVM unit tests and the Android compile pass.
The screen was not opened on a device or emulator, so the layout was not viewed.

## What was added

### Import screen (`feature/autonomous/.../DatasetImportSection.kt`)

The file-import screen now has three more inputs:

- **Venue** — text field, default `file`. Blank venue blocks the choose-file button.
- **Instrument type** — chips for every `InstrumentType` value (`SPOT`, `FUTURES`, `CFD`,
  `PERPETUAL`, `INDEX`, `EQUITY`, `SYNTHETIC`, `UNKNOWN`), default `UNKNOWN`. The choice is
  passed as selected and never guessed. When `FUTURES` is selected a short hint states that a
  futures-exchange venue requires `FUTURES` and that exchange volume is allowed only for
  futures.
- **Source revision (optional)** — text field limited to 128 characters; blank becomes `null`.

The request is built by a new pure function `buildDatasetImportRequest(...)`: it trims the
instrument (uppercased), venue and source revision, maps the data-kind chips to volume meaning
(`SYNTHETIC` for synthetic, `UNKNOWN` otherwise), sets `timeframe = null` for event-level data
and passes `instrumentType` and `sourceRevision` to `CsvImportRequest`. The existing
`DatasetSemanticsGuard` in the importer checks the request before the file is read.

The success panel now also shows the instrument type and venue, plus the source revision when
one was given. Test tags: `dataset_type_<TYPE>`, `dataset_venue`, `dataset_source_revision`.

No new `dp` or `sp` literals were added (the design-token allowlist entry for this file is
unchanged).

## Tests

New `feature/autonomous/src/test/java/com/fot/feature/autonomous/DatasetImportRequestTest.kt`
(4 JVM tests):

1. Trimmed fields and declared `FUTURES` type pass the guard.
2. Blank revision becomes `null`; event-level data has no timeframe; crypto symbol sets
   `AssetClass.CRYPTO`.
3. Synthetic choice sets synthetic volume and keeps the declared type.
4. `SPOT` on `COMEX` is rejected by the guard, and spot exchange volume is rejected with
   `SPOT_EXCHANGE_VOLUME`.

Commands and results in this workspace:

| Check | Result |
|---|---|
| `./gradlew :feature:autonomous:compileDebugKotlin :feature:autonomous:testDebugUnitTest` | `BUILD SUCCESSFUL`, exit 0; 4 tests, 0 failures |
| `python3 tools/phase2/scan_phase2.py` … `tools/phase24/scan_phase24.py` | PASS (6, 8, 7, 9, 9 checks; 0 failed) |

## Remaining Phase 04 work

- Replay events and `ReplayIdentity` gained availability time and source revision in a later
  increment (see [PHASE04_REPLAY_AVAILABILITY.md](PHASE04_REPLAY_AVAILABILITY.md)); no UI
  control for them yet.
- An explicit exchange calendar (sessions, holidays, early closes) was added for gap
  detection later (see [PHASE04_EXCHANGE_CALENDAR.md](PHASE04_EXCHANGE_CALENDAR.md));
  intraday break handling is still not covered. The screen also gained a corporate-action
  status field later (see [PHASE04_CORPORATE_ACTIONS.md](PHASE04_CORPORATE_ACTIONS.md)).
- A pure feed call policy exists for rate limits, reconnects and stale feeds (see
  [PHASE04_FEED_CALL_POLICY.md](PHASE04_FEED_CALL_POLICY.md)); no live adapter uses it yet.
- Corporate-action adjustment status was added in a later increment (see
  [PHASE04_CORPORATE_ACTIONS.md](PHASE04_CORPORATE_ACTIONS.md)); the screen now has a field
  for it and maps `EQUITY` to `AssetClass.EQUITY`.
- No device or instrumentation test; the screen was not viewed.
