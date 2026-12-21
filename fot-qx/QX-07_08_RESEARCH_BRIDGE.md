# QX-07/08 — Initial research protocol bridge

Base main: 58fdf6a61459f02f473f16aec5b5f9a2596719a5. PR #26 merged. PR #28 remains independently under review; this branch is based on main and does not depend on its unmerged files.

## Source delivered
- QxResearchBridge prepares one of two existing rule-based hypotheses: ATR stop comparison or structure/momentum versus EMA-reclaim baseline. Uses the existing hypothesis templates, strategy factory, walk-forward planner and 15-step ResearchProtocol; not yet AI-generated discovery.
- Explicit catalog range, non-synthetic data with declared licence, asset class, explicit nonzero friction, fixed seed and freeze timestamp. At most 20,000 development bars and at least 800. Reject invalid OHLC, overlapping candles, mismatched source identity/fingerprint or reserved boundary crossings.
- Development range only. User-specified reserved boundary is written into the frozen hypothesis hash; no reserved bars are sent to the protocol. This does not certify that the reserved data was never previously accessed, and the catalog may load the complete underlying file to resolve a range. A protected final holdout, full-year processing and a separate leakage audit remain future work.
- ResearchProtocol has an optional expectedDatasetFingerprint. Default null preserves existing spec hash calculation; opt-in research pins the range hash and recomputes it before execution. Mismatch aborts before experiment definition or backtest.
- Bridge delegates to caller's existing protocol instance with one experiment and a 120-second cooperative time budget checked by the existing protocol between steps; not a hard execution deadline. No duplicate store. The existing protocol can verify recomputed committed steps when supplied a persistent ProtocolRunStore; this branch does not add process-death UI, exact-step resume, durable Android wiring or automatic promotion.
- Four new planner tests and one protocol integration test authored, not claimed passing. No new QX registry wiring count: this core bridge is not yet attached to Master Brain or Android UI.

## Remaining
Complete CI and audit, connect UI and canonical persistent protocol store without colliding with PR #25, add user hypothesis and validated DSL generation, actual source/fee validation, independent final holdout and full research acceptance. No broker orders or profit guarantee.

## Follow-up — CI repair and Android research controls

- Previous PR #29 run 50731298900 built APKs but failed at app:testDebugUnitTest: 41 tests, 31 failures with Robolectric MavenArtifactFetcher/HttpURLConnection. PR #25 showed the same failure class. This indicates dependency retrieval, not proof of all application tests passing. The exact upstream HTTP cause is not established by the available log.
- Configure Robolectric runtime SDK repository to the canonical Maven Central endpoint (https://repo.maven.apache.org/maven2), retain TLS/checksums; add Gradle --continue to the existing all-module test step so independent test tasks still run. No skipped tests, no screenshot test restoration. Latest repair requires fresh CI.
- QxFrozenPlanStore persists immutable request + specification/dataset fingerprints in separate integrity-checked files, restores via re-preparation and rejects data/config mismatch. Existing protocol step records, experiment store, research memory and strategy versions remain authoritative. One additional test covers reopening/rejection.
- Android opt-in frozen research panel in V4 Intelligence uses explicit catalog selection, dates (UTC epoch ms), cost inputs and two existing ideas. Freeze/save, select stored hash, run/verify-resume and cooperative pause at next protocol boundary; shows returned step results. Controller uses existing experiment, memory, strategy version and catalog stores, plus the protocol's native step and trial stores. No auto-promotion or real orders.
- Limitations: no exact-step continuation (protocol reconstructs/re-verifies prior steps), no guaranteed background work or live intermediate progress, no final holdout certification, no AI-generated strategies, no real device validation. The new UI and latest tests are authored, not yet certified. Stored plans are local to the app. No registry wiring count increased. No merge performed.
