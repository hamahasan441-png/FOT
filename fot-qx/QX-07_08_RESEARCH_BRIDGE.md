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
