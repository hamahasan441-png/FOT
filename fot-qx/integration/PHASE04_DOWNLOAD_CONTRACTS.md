# Phase 04 increment — safe dataset download and bounded ZIP extraction

Status: library capability delivered with JVM unit tests. It is **not** wired to the
Android UI yet, and no live network download was run in this milestone.

## What was added

### `ResumableDownloader` (`core/p23/.../marketdata/fetch/ResumableDownloader.kt`)

Owner-requested dataset files are fetched directly over HTTPS into a local file that the
existing `CsvDatasetImporter` accepts.

- **HTTPS only.** The URL is parsed with OkHttp `HttpUrl`. Cleartext, malformed, credential-bearing
  and host-less URLs are rejected before any transport call. Redirects are not followed
  (`HTTP_302` and other 3xx codes are returned as failures).
- **Resume.** Data is written to `<destination>.part`. Resume state
  (`<destination>.part.state.json`) stores the canonical URL and a strong `ETag` (weak ETags are
  ignored) or `Last-Modified`. A later call sends `Range: bytes=<n>-` with `If-Range` when a
  validator exists. HTTP 206 is accepted only when `Content-Range` starts at the existing byte
  offset. HTTP 200 restarts cleanly from zero. HTTP 416 discards the partial file and retries
  once without `Range`. A partial file without matching state is discarded, never trusted.
- **Integrity.** SHA-256 is computed while streaming (including the already written partial
  bytes on resume). A mismatch fails with `CHECKSUM_MISMATCH` and removes the partial file.
  A completed, verified file replaces the destination atomically (temp `.part` moved with
  `ATOMIC_MOVE` + `REPLACE_EXISTING`, with a replace-move/rename fallback).
- **Bounds and cancellation.** `maxBytes` is enforced while reading, never from
  `Content-Length` alone. A cancelled callback is checked before every chunk; cancellation
  returns `CANCELLED` with `resumable = true` and keeps the partial file for a later resume.
  A network read error returns `INTERRUPTED` with `resumable = true`.
- **Transport seam.** `DownloadTransport` is a one-method interface. `OkHttpDownloadTransport`
  is the production transport: no redirects, no automatic retries, `Accept-Encoding: identity`
  so byte offsets and hashes stay exact, and it independently refuses non-HTTPS URLs. Unit
  tests use an in-memory fake; no test opens a socket.

Failure codes: `INVALID_URL`, `INSECURE_URL`, `INVALID_LIMITS`, `INVALID_CHECKSUM`,
`NETWORK_ERROR`, `INTERRUPTED`, `CANCELLED`, `RANGE_MISMATCH`, `TOO_LARGE`,
`CHECKSUM_MISMATCH`, `STORAGE_ERROR`, `HTTP_<status>`.

### `BoundedZipExtractor` (`core/p23/.../marketdata/fetch/BoundedZipExtractor.kt`)

- Refuses non-ZIP input (magic check) and corrupt archives.
- Refuses absolute paths, drive letters, backslashes, NUL bytes, `.` / `..` segments and any
  entry whose canonical target leaves the destination folder (also after parent creation, so
  a pre-existing symlink cannot redirect a write). Directory entries are skipped, never
  created as links.
- Enforces `maxEntries`, `maxEntryBytes`, `maxTotalBytes` and a declared compression-ratio
  limit while streaming. Any rejection deletes every file written by that call.
- Result: `Extracted(files, bytes)` with `/`-separated relative paths, or
  `Rejected(code, message)` (`PATH_TRAVERSAL`, `TOO_MANY_ENTRIES`, `ENTRY_TOO_LARGE`,
  `TOTAL_TOO_LARGE`, `COMPRESSION_RATIO`, `ZIP_INVALID`, `ZIP_READ_ERROR`, `INVALID_LIMITS`,
  `PATH_CONFLICT`, `STORAGE_ERROR`).

### `CsvImportRequest.sourceChecksumSha256`

An optional field at the end of `CsvImportRequest` (default `null`, existing call sites
unchanged). When no ingestor sidecar supplies `checksumSha256`, a valid 64-hex value becomes
the manifest's `qualityReport.provenance.checksumSha256`. A malformed value is ignored and
never stored. The importer still has no network dependency.

## Tests

`core/p23/src/test/kotlin/com/fot/core/p23/marketdata/fetch/ResumableDownloaderTest.kt`
(10 tests):
fresh download with checksum and no temp leftovers; resume with `Range` + `If-Range`;
server ignoring the range; HTTP 416 retry; interrupted stream resumed to a verified file;
cancellation keeps the partial file and resume completes it; checksum mismatch and oversize
discard the partial file; invalid URL / checksum / limit and 302 redirect rejection (and the
OkHttp transport refuses cleartext without a network call); `Content-Range` mismatch;
verified download imported into the existing `FileDatasetCatalog` with its checksum recorded
and a malformed checksum ignored.

`core/p23/src/test/kotlin/com/fot/core/p23/marketdata/fetch/BoundedZipExtractorTest.kt`
(4 tests):
regular and nested extraction from stream and file; traversal, absolute, drive, backslash and
dot-segment names rejected with cleanup; entry-count, entry-size, total-size and invalid-limit
rejection; invalid archive rejection.

Commands run in this workspace:

| Check | Result |
|---|---|
| `./gradlew :core:p23:test --tests "com.fot.core.p23.marketdata.fetch.*"` | `BUILD SUCCESSFUL`, 14 tests, 0 failures |
| `python3 tools/phase2/scan_phase2.py` | PASS (6 passed, 0 failed), including TLS/endpoint rule |
| `./gradlew :core:marketdata:test :core:autonomous:test :core:p23:test` | `BUILD SUCCESSFUL`, exit 0; 528 tests, 8 skipped, 0 failures |
| `./gradlew :feature:autonomous:compileDebugKotlin` | `BUILD SUCCESSFUL`, exit 0 |
| `python3 tools/phase2/scan_phase2.py` … `tools/phase24/scan_phase24.py` | PASS (6, 8, 7, 9, 9 checks; 0 failed) |

### Full affected-module run

After this increment the three affected JVM modules report 528 tests, 8 skipped (opt-in
benchmarks), 0 failures. `ResumableDownloaderTest` has 10 tests and `BoundedZipExtractorTest`
has 4. The Android feature module still compiles against the updated `core:p23`.

## Limits and remaining Phase 04 work

- The Binance archive download uses `ResumableDownloader`, `BoundedZipExtractor` and the feed call
  policy since a later increment (see [PHASE04_BINANCE_ARCHIVE.md](PHASE04_BINANCE_ARCHIVE.md)).
- No live HTTPS server was contacted. `OkHttpDownloadTransport` was only checked for its
  URL guard; its streaming path is the same `FetchResponse` shape the fake transport returns.
- No instrumentation or physical-device test.
- Follow-up increment (see [PHASE04_SEMANTICS_SESSIONS.md](PHASE04_SEMANTICS_SESSIONS.md))
  adds the instrument/venue/volume semantics guard and the DST-aware FX weekend closure rule.
- Later Phase 04 increments added canonical availability time and source revision
  ([PHASE04_AVAILABILITY_PROVENANCE.md](PHASE04_AVAILABILITY_PROVENANCE.md)), import screen
  fields ([PHASE04_IMPORT_UI_FIELDS.md](PHASE04_IMPORT_UI_FIELDS.md)) and a pure feed call
  policy for rate limits and stale feeds ([PHASE04_FEED_CALL_POLICY.md](PHASE04_FEED_CALL_POLICY.md)).
- Phase 04 still needs: connecting the feed policy to live adapters. Corporate-action
  adjustment status and an explicit exchange calendar for gap detection were added later
  (see [PHASE04_CORPORATE_ACTIONS.md](PHASE04_CORPORATE_ACTIONS.md) and
  [PHASE04_EXCHANGE_CALENDAR.md](PHASE04_EXCHANGE_CALENDAR.md)).
