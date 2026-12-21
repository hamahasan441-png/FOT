# QX-01 — Initial runtime implementation evidence

**Status: PARTIAL / CODE WRITTEN / BUILD AND RUNTIME TESTS NOT YET VERIFIED.** This is a narrow opt-in implementation started at the owner's request, while the full QX-00 audit is still incomplete. It does not declare the QX-00 or QX-01 exit gate passed.

Baseline: main `5247b18f49f80fdde0851d0fa1968abc5f71b78b`. Reviewed source snapshot through `aa443bb0856b81671fa88d0f8117fd31f6117501`. PR #26 remains a draft. No merge or release.

## Delivered source
- `core/p23/.../qx/QxBrainRegistry.kt`: 67 stable role IDs, domain, execution mode, source-wiring status, acyclic evidence dependencies, targeted dependency closure. Mechanically checked against the existing JSON registry; exact match for all 67 IDs, names, domains, execution modes and evidence dependencies. Five initial role adapters: B00 Master (deterministic arbitration only), B01 closed-candle Price Action, B02 existing StructureAnalyzer, B56 existing deterministic RiskEngine, B64 existing DataQualityValidator and DatasetFingerprint. The other 62 are explicitly NOT_WIRED_TO_QX, not claims that legacy FOT lacks them.
- `QxContracts.kt`: serializable source/request/role/report contracts, explicit source declaration, quality and decision state. A result cannot authorize order execution or claim calibrated probability or verified provider status.
- `QxAnalysisEngine.kt`: bounded visible closed-candle prefix; existing quality and fingerprint checks; source restrictions; descriptive candle/structure evidence, no double-counted independent evidence; risk veto; WAIT/NO_DATA or research-only candidate. No model or broker calls.
- `feature/autonomous/.../QxAnalysisPreviewPanel.kt`: explicit action in the existing V4 AI Intelligence destination. Uses the active visible chart/replay prefix (up to 4096 bars), synthetic demo only; non-synthetic chart sources are conservatively unverified and blocked. Work dispatched off UI thread. Report includes snapshot time, source, quality, role state and fingerprint. No existing screen replaced.
- `QxFixedModelGateway.kt`: optional QX-02 boundary around existing gateway transport. Requires an exact manually selected model, sends no-fallback preference, rejects mismatched model/response or reported fallback. Not yet connected to the preview or provider settings, and not a direct Android provider connector.
- Two JUnit suites contain 12 tests covering registry, deterministic replay, serialized report, future/open candle exclusion, fingerprint mismatch, missing/invalid/duplicate/stale/unverified-live data, risk veto, direction conflict, absent-volume semantics and fixed model behavior. These are authored tests, not reported passing tests.

## Preservation and verification

GitHub tree comparison at the reviewed source snapshot: 883 baseline tracked paths; 882 unchanged (blob/mode/type), one modified, zero removed, 18 new. The only modified existing file is `feature/autonomous/src/main/java/com/fot/feature/autonomous/V4QuantScreens.kt`, with exactly one opt-in panel invocation and a blank line inserted; removing the insertion reproduces the original text exactly. No overlap with paths changed by open PR #25 at time of review.

The GitHub workflow is configured to run on branch pushes and PRs. CI was pending at the previous source commit; do not infer success. Local container could not resolve github.com to clone the repository. No full Gradle build or real Android/provider test was run here. Verify the latest workflow conclusion before approval.

Source preservation command for a full checkout:
```bash
python3 tools/qx/check_preservation.py --base 5247b18f49f80fdde0851d0fa1968abc5f71b78b --allow-modify feature/autonomous/src/main/java/com/fot/feature/autonomous/V4QuantScreens.kt
```

## Remaining work / limitations

- Complete full role-by-role source/test/UI audit and regression suite; record actual CI and device results. The narrow opt-in spike is not an approval of broader refactoring.
- The current preview is not a full chat/orchestrator, does not use imported catalog datasets in its UI, does not persist run reports, does not connect real provider data, and does not implement full autonomous discovery. Historical input can be supplied to the core request, but provider and licence assertions are not independently verified.
- QX-02 needs direct user-selected HTTPS provider integration with secure storage, UI, budget and actual configured provider verification; current fixed-model boundary is not a completed provider hub.
- QX-03 should connect the existing H01/H02/H03 dataset catalog and selected dataset to the preview, implement explicit source/rights/quality and calendar-aware gap rules, and preserve the existing no-fallback behavior.
- Before QX-04/QX-07 onward, complete checkpoint persistence and reuse existing MasterTrader and research protocol for the full execution DAG; no duplicate stores or engines.
- Final APK, release, actual live data, device performance and research validation remain unverified. No real-money orders or auto-promotion.
