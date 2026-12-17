# 13 — Post-Merge Risk Boundary Closure and Engineering Hardening

Date/time of record: 2026-12-17 (UTC).
Repository: `https://github.com/hamahasan441-png/FOT`.
Working branch: `freebuff/fe231914a2119a1df2e35e15`.
Starting HEAD / `main` HEAD: `fb66eed2745b289f5d9856e1cffc39b33e7f88e4`.
Working-tree state at phase zero: clean (no pre-existing uncommitted user changes).
Deliverable: code/test commit `81f2a0cd8759e49c37b4117f625be4f32c788617` pushed on branch `freebuff/fe231914a2119a1df2e35e15`; PR [#13](https://github.com/hamahasan441-png/FOT/pull/13) open against `main`. PR CI run [50155521972](https://github.com/hamahasan441-png/FOT/actions/runs/50155521972) (event `pull_request`, head `81f2a0cd8759e49c37b4117f625be4f32c788617`) completed `success` on 2026-12-17T21:04:47Z with every workflow step successful; this documentation commit follows that code commit and is verified by the same PR's next CI run.
This is a dated addendum. Historical files `fot-v4/00`–`12` and earlier phase records are preserved as written; where they disagree with this file, this file governs current state.

## 1. Canonical repository state (verified via git and GitHub API)

- `main` = `fb66eed2745b289f5d9856e1cffc39b33e7f88e4` (merge of PR #12). Verified from GitHub branch API and local `git rev-parse HEAD`.
- Branch `feat/v3-intelligence-evolution` = `cc392417922dc0827da91b280da35576477eae5f` (PR #11 merge commit; V4 source head `dc54f31630832171a339a5f9d18d1c42081b9c93`).
- PR #12: base `8bc81ce437d8d450ff77b49df8372bc132569ac5`, head `adeeb05df4f15eaf24b087145c6c7b9e107795f5`, merge commit `fb66eed2745b289f5d9856e1cffc39b33e7f88e4`. It merged `integration/v4-main-hardening` (V4 plus freshness/byte-limit/allowlist hardening) into `main`.
- PR [#13](https://github.com/hamahasan441-png/FOT/pull/13): open, base `main` (`fb66eed`), head `freebuff/fe231914a2119a1df2e35e15` (`81f2a0c` code commit, then this docs commit), 13 files. PR CI run [50155521972](https://github.com/hamahasan441-png/FOT/actions/runs/50155521972): `event=pull_request`, `head_sha=81f2a0cd8759e49c37b4117f625be4f32c788617`, job `154664258082` `Phase 2.2 build, tests and visual verification` completed `success` at `2026-12-17T21:04:47Z`; all 15 workflow steps plus post steps succeeded (guard scans/verifiers, Python tests, Go Bitfinex tests, debug APKs, all-module unit tests, Roborazzi screenshots, lint, artifact upload). This confirms the job status context is also emitted on `pull_request` events. Open pull requests before PR #13: 0.
- `main` workflow run [50124244093](https://github.com/hamahasan441-png/FOT/actions/runs/50124244093): `event=push`, `head_sha=fb66eed2745b289f5d9856e1cffc39b33e7f88e4`, `status=completed`, `conclusion=success`, run number 47, created `2026-12-17T18:17:49Z`, updated `2026-12-17T18:26:33Z`. Single check run `154554224404` named **`Phase 2.2 build, tests and visual verification`** completed `success` at `2026-12-17T18:26:32Z`. The mission lead reports all listed workflow stages completed; this addendum re-verified the run conclusion, head SHA and check-run name/conclusion from the API, not each step log.
- Branch protection on `main`: disabled. API showed `protected=false`, `protection.enabled=false`, `required_status_checks.enforcement_level="off"`, and zero active rules for the branch. No repository settings were changed.
- Phase-zero target file SHA-256 prefixes (before this work): `P23Facade.kt` `6137593e`, `ToolRegistry.kt` `00199aec`, `V4IntelligenceCoordinator.kt` `ef1e45d4`, `README.md` `626d0d28`. (`V4Risk.kt` and the test files were changed/created by this work; post-change SHA-256 values are listed in section 9.)

## 2. Scope of this hardening

Bounded, test-first closure of the post-merge gaps:

- **A** — one authoritative deterministic final risk gate at the `RequestPaperEntry` execution boundary.
- **B** — final risk evaluation and Risk Audit derived from one immutable snapshot.
- **C** — true bounded streaming canonical JSON encoding with UTF-8 byte limit in `ToolRegistry`.
- **D** — ToolRegistry caller, allowlist, timeout, cancellation, saturation and audit-outcome audit.
- **E** — README current-state correction and this addendum; historical records preserved.
- **F** — CI workflow and branch-protection review with evidence-based recommendation (no settings changes).

Not changed: strategy logic, optimizer, market-data providers, UI, dependencies, schemas/persistence contracts, broker/live paths. FOT remains research and simulated paper trading only; no live order or real-money path exists.

## 3. Workstream A — final paper-entry risk enforcement

**Before:** the `RequestPaperEntry` branch in `P23Facade` called legacy `evaluatePaperRisk(...)`. A caller could reach `RequestPaperEntry` without a V4 coordinator cycle, and the legacy path could pass without an active matching paper session or with stale/legacy context.

**After:** `P23Facade` routes `RequestPaperEntry` through `finalPaperEntryDecision(...)`:

1. Requires a live `ToolExecutionScope.current()` from `ToolRegistry` and `scope.requireActive()`; direct execution outside a bounded registry call throws (no silent bypass).
2. Reads `toolBackend.currentSeries()` and requires a non-null series whose symbol matches the request symbol (case-insensitive). A missing or mismatched series makes the context `null` → fail-closed `UNKNOWN` (no active account / missing evidence).
3. Resolves one fresh V4 dynamic context via `v4RiskContextFor(symbol, series, atMs)` (active paper session summary with timeframe-aware market freshness and account freshness, missing inputs stay `null`).
4. Builds one immutable `RiskEvaluationSnapshot(context, request, policy = RiskPolicyConfig(), evaluatedAtMs = atMs)` and evaluates it through `RiskDecisionBoundary.evaluate(snapshot)`. Request fields are exactly the parsed symbol, direction, entry, stopLoss, takeProfit and quantity that drive the gate.
5. Derives `effectiveState` and allows a simulated entry only when `effectiveState == RiskState.PASS` **and** `decision.allowsSimulatedEntry` (verified snapshot binding, verified precedence, exact PASS, no missing inputs/blockers). Otherwise returns `DENIED_RISK_ENGINE` with the state, reasons and audit fields. `WARNING` is never treated as PASS.
6. Only after a second `scope.requireActive()` re-check: if user paper trading is disabled returns `DENIED_PAPER_TRADING_DISABLED` (risk PASS does not override user enablement); otherwise calls `scope.mutate { recordAcceptedPaperEntry(audit) }` and returns `SIMULATED_PAPER_REQUEST_ACCEPTED` with the audit id, fingerprint, policy version, timestamp and `simulatedOnly=true`.

**No-side-effect proof:** `RequestPaperEntry` performs no ledger, position, balance, persistence, event or outbox mutation in this path; it returns a simulated intent decision. Its only state change is appending the bound `RiskAuditTrail` to the in-memory `acceptedPaperEntryAudits` list (synchronized, capped at 500), done only through `scope.mutate` after the final gate passed and the scope was re-checked active. Rejected/UNKNOWN/BLOCKED/disabled requests leave that list, paper engine summary, ledger, persistence and tool audit side effects unchanged (tests assert the accepted-audit list is unchanged and that no executor runs for rejected calls). `ToolRegistry` never retries `RequestPaperEntry` (`sideEffect=SIMULATED_PAPER_REQUEST`, `idempotent=false`, `maxRetries=0`), and a timed-out/cancelled call discards late output and cancels the scope before returning failure.

**TOCTOU / concurrency:** the context is read once immediately before the decision inside the execution call; the same snapshot feeds decision and audit. Cancellation is re-checked immediately before the record mutation via `ToolExecutionScope`. No second locking system was introduced; existing `ToolExecutionScope`/`ToolCancellation` is the concurrency pattern. The paper ledger itself is not mutated here, so there is no ledger TOCTOU window in this path; the real ledger remains owned by the existing `PaperTradingEngine`/controller.

**Compatibility:** response keys are preserved (`decision`, `riskState`, `reasons`, `simulatedOnly`) with additive audit/context keys (`riskAuditId`, `riskAuditFingerprint`, `riskAuditPolicyVersion`, `riskAuditEvaluatedAtMs`, `riskAuditSnapshotBound`, `contextComplete`, `contextSource`, `missingEvidence`, `assumptions`). Legacy `evaluatePaperRisk` remains for historical callers but is no longer used by the final `RequestPaperEntry` gate.

Tests: `PaperEntryRiskBoundaryTest` (17 tests) covers valid fresh paper PASS with exactly one accepted intent, BLOCKED, UNKNOWN, WARNING explicit policy, no active session, stale account summary, stale market series, future timestamps/clock skew, missing instrument/tick metadata, wrong symbol/session identity, invalid direction/entry/stop/target/quantity, direct invocation without scope, coordinator PASS then changed account/session before execution (final revalidation), AI/agent recommendation cannot override rejection, rejected entry leaves accepted audits/ledger/positions/balances unchanged, and accepted entry creates one intent with no duplicate under bounded retry/concurrency paths.

## 4. Workstream B — Risk Audit snapshot provenance

- New immutable `RiskEvaluationSnapshot(context, request, policy, evaluatedAtMs)` with pure `evaluate(): RiskContextEvaluation = RiskContextEvaluator.evaluate(context, request, policy)` and `auditFingerprint`.
- New `RiskDecisionBoundary.evaluate(snapshot, suppliedEvaluation = null, evaluationId = null): BoundRiskDecision` evaluates the snapshot once and builds the audit through `RiskAuditBuilder.buildBound(evaluation, snapshot, evaluationId)`. If a supplied evaluation is not exactly equal to the snapshot's deterministic evaluation, it is replaced by `invalidSnapshotEvaluation(...)`: state becomes `UNKNOWN`, a `RISK_AUDIT_BINDING` check with status `UNKNOWN` is added, reason/missing evidence `riskAudit.binding` are recorded, and `contextComplete/contextUsed` become `false`. Such a result can never allow an entry.
- `BoundRiskDecision.verifiedBinding` requires `audit.snapshotBound`, `audit.verifyBinding(snapshot)` and matching final state. `verifyBinding` checks bound flag, `evaluatedAtMs`, `policyVersion == RiskEngine.POLICY_VERSION`, `contextFingerprint == snapshot.auditFingerprint`, `requestFingerprint`, absence of an `UNKNOWN` `RISK_AUDIT_BINDING` check, and `verifyPrecedence()`.
- `RiskAuditTrail` gains additive fields with defaults: `requestFingerprint: String = ""` and `snapshotBound: Boolean = false`. Legacy `RiskAuditBuilder.build(...)` remains request-less (`snapshotBound=false`, empty request fingerprint) for historical compatibility and is not used by the final gate or coordinator.
- `requestFingerprint` is SHA-256 over the exact request fields: symbol, direction, entry, stopLoss, takeProfit, requestedQuantity.
- `RiskAuditBuilder.fingerprint(context, request, policy, atMs)` binds: `RiskEngine.POLICY_VERSION`, the full policy value, every risk-context decision field (symbol, simulationOnly; account id/equity/dailyPnlPct/currentDrawdownPct/openExposure/source/simulationOnly/asOfMs; instrument symbol/tickSize/quantityStep/min/max quantity/contractMultiplier/assetClass/quoteCurrency/source/verifiedAtMs; costModel tickSize/source/asOfMs/costs; feedStatus/dataSource/dataFresh/lastDataAtMs/evaluatedAtMs/maxDataAgeMs/maxAccountAgeMs), the request fingerprint, and the audit timestamp.
- `V4IntelligenceCoordinator` now keeps the earlier context only as `analysisRiskContext`; at `RISK_REVIEW` it calls `facade.evaluateV4PaperRiskSnapshot(...)` once and uses `finalRiskDecision.evaluation`, `finalRiskDecision.audit` and `finalRiskDecision.snapshot.context` for the final decision, evidence timestamp (`riskAudit.evaluatedAtMs`) and Run Card fields. `finishDataQualityAbstain` uses the same snapshot boundary. Binding/precedence failure degrades the coordinator's risk state to `UNKNOWN`.
- `P23Facade.evaluateV4PaperRisk(...)` now delegates to `evaluateV4PaperRiskSnapshot(...).evaluation`; `evaluateV4PaperRiskSnapshot` resolves the context exactly once.

Tests: `RiskAuditSnapshotConsistencyTest` (8 tests) covers same snapshot identity/value equality, account version change between earlier analysis and final evaluation, provider returning different data on successive calls (one snapshot used), policy version binding, deterministic/coherent timestamps, fingerprint change on every decision-critical input, fingerprint stability for identical canonical inputs, tampered/mismatched audit cannot verify or allow PASS, and legacy request-less audit/Run Card decoding compatibility.

## 5. Workstream C — bounded ToolRegistry JSON serialization

- Replaced the `Json.encodeToString` full-String path for tool inputs with `BoundedCanonicalJson.encodeSortedStringMap(input, maxInputBytes)` in `ToolRegistry.kt` (no new dependency; kotlinx `encodeToStream` was not used).
- Sorted keys; streamed JSON: `{`, `"key":`, `"value"`, `,`, `}`. Quoted strings escape `"`, `\`, `\b`, `\f`, `\n`, `\r`, `\t` and other characters `< 0x20` as `\u00xx`; non-ASCII is encoded directly as 1–4 byte UTF-8 sequences (3-byte BMP, 4-byte supplementary pairs).
- Unpaired UTF-16 surrogates are replaced explicitly with `?` (`0x3F`), matching the JVM UTF-8 encoder replacement behavior of the previous String-based path; this behavior is explicit and tested.
- `BoundedDigestSink` has a fixed 1,024-byte buffer plus a streaming SHA-256 `MessageDigest`; it counts actual UTF-8 bytes as emitted and throws an internal `InputLimitExceeded` on the first byte that would exceed `maxBytes`. Exceeded returns `BoundedInputEncoding.Exceeded` without retaining bytes; negative limit returns `Exceeded` (reject, not unlimited); limit `0` accepts only an empty payload if it fits (any `{` byte exceeds it).
- Maximum retained buffer is 1,024 bytes plus fixed SHA-256 state and key-sorting overhead proportional to the input key set only; no payload-sized JSON String or `ByteArray` is created for accepted or oversized inputs. The buffer is zeroed in `finally`. All serialization exceptions are caught and returned as `Invalid` (typed `INVALID_INPUT`), never a crash.
- Ordering in `invoke`: descriptor/unknown-tool → cancellation → allowlist/specialist → permission → `validateInput` → bar limits → data-source check → cancellation → bounded encoding → pool submission. Rejected/oversized inputs never submit to the executor.
- Audit hashing: early failures (unknown tool, authorization, validation, bar/data-source, cancellation before encoding) use the bounded sentinel `INPUT_NOT_ENCODED` hash; encoding rejection uses `RESOURCE_LIMIT_INPUT` / `UNSERIALIZABLE_INPUT` sentinels. Accepted inputs use the SHA-256 of the exact canonical UTF-8 bytes, and `traceId` is derived only after encoding when not supplied. For accepted inputs, bytes and digest match the previous sorted-map `Json.encodeToString` output (verified by tests).

Tests: `BoundedToolInputTest` (9) and existing extended `ToolRegistryHardeningTest` (7) cover ASCII exact limit and +1, 2-/3-/4-byte UTF-8, JSON escaping expansion, keys+values counting, empty map/strings, punctuation boundaries, limit 0/negative, malformed surrogates, very large input rejected without proportional retention, sink stopping at limit+1, byte/digest equality with kotlinx Json for accepted inputs, no executor/side effect on rejection, and exception cleanup without capacity leaks.

## 6. Workstream D — ToolRegistry caller/security audit

Production execution path: `P23Facade.toolExecutor` remains `private`; public `P23Facade.invokeTool(call, context)` is the only facade entry and always calls `toolRegistry.invoke(call, context, toolExecutor)`. `ToolExecutionContext.enforceAgentAllowlist` defaults to `true`. `V4IntelligenceCoordinator.callTool` and `MasterTraderOrchestrator` calls run with `enforceAgentAllowlist=true`; only `paper_trading_operator` has `RequestPaperEntry` allowlisted (`PAPER_REQUEST`, `RISK_READ`, `MARKET_DATA_READ`), and the specialist permission contract is checked before descriptor permission. Explicit `enforceAgentAllowlist=false` remains a test-fixture opt-out only (custom tools/legacy tests).

`invoke` re-checks cancellation before execution; passes a `ToolExecutionScope` into the worker; timeout cancels the cooperative scope **before** interrupting and returning `TIMEOUT`; cancellation discards late output; the executor is a bounded `ThreadPoolExecutor` with queue capacity; saturation returns typed `SATURATED` without execution; only idempotent `sideEffect=NONE` tools with `maxRetries` may retry, and retries are bounded by the same deadline; `RequestPaperEntry` is non-idempotent and never retried. Audit entries record distinct outcomes/categories: authorization/validation/resource rejection (`UNKNOWN_TOOL`, `UNKNOWN_SPECIALIST`, `TOOL_NOT_ALLOWED_FOR_SPECIALIST`, `PERMISSION_DENIED`, `INVALID_INPUT`, `RESOURCE_LIMIT_*`), `TIMEOUT`, `CANCELLED`, `SATURATED`, `TOOL_ERROR` (transient vs tool) and `SUCCESS`.

Tests: `ToolRegistryCallerSecurityTest` (4 tests) covers production caller allowlist bypass attempts (wrong specialist, unknown model agent, permission denial, empty allowlist), explicit test-only opt-out isolation, raw executor privacy/descriptor non-retry, deterministic timeout/cancellation/saturation outcomes, no late mutation (blocked worker was released only after timeout result; mutation rejected), and distinct audit status categories/outcomes. Existing `AgentToolRegistryTest`, `ToolRegistryHardeningTest`, `V4AgentIntelligenceTest` and `MasterTraderTest` remain green.

## 7. Workstream E — documentation

- `README.md` Phase 2.4 paragraph corrected: PR #11 merged into `feat/v3-intelligence-evolution` at `cc3924`; PR #12 merged into `main` at `fb66eed`; main CI run 50124244093 `success` on `fb66eed`; post-merge hardening is an uncommitted local diff on `freebuff/fe231914a2119a1df2e35e15` with candidate CI `NOT_PROVEN`; research/paper only; links to `12` (historical candidate state) and this `13` addendum.
- Historical `fot-v4/00`–`12` files are unchanged. This file is additive.
- `README.md` remains the concise current-state pointer; detailed evidence is here.

## 8. Workstream F — CI and branch-protection review

Observed `.github/workflows/android-ci.yml`:

- Triggers: `push` to `main` and a fixed list of legacy feature branches (`feat/p2-android-foundation-design-system`, `feat/p2-1-chart-first-quant-terminal`, `feat/p2-2-autonomous-quant-intelligence`, `feat/p2-3-quant-ai-market-data-infrastructure`, `feat/v4-agent-intelligence`); `pull_request` targeting `main` and `feat/v3-intelligence-evolution`; `workflow_dispatch`. The hardening branch name is not in the push list; opening a PR to `main` would trigger the workflow via `pull_request`.
- Permissions: `contents: read` (least privilege). Concurrency: group `android-ci-${{ github.ref }}`, `cancel-in-progress: false` (no in-progress cancellation). Timeout: `timeout-minutes: 60`. Artifact upload uses `if: always()` with `if-no-files-found: warn`; no explicit `retention-days` (repository default applies). Job name/status context: `Phase 2.2 build, tests and visual verification` (stable job `name`; observed in main check run `154554224404`).
- Steps cover guard scans/verifiers, Python service tests, Go Bitfinex adapter tests, debug APK builds, all-module Gradle tests, Roborazzi screenshot recording, Android lint and artifact upload. Failure in any step fails the job.

**Branch-protection recommendation (not applied; no admin auth and no operator authorization for settings changes):**

1. Require pull requests before merging to `main`; require conversation resolution; require at least 1 approval if a second reviewer is available, otherwise document solo-owner exception.
2. Require status check with the exact context **`Phase 2.2 build, tests and visual verification`**. Confirm on the next PR run that the same context is emitted for `pull_request` events (only main push evidence was available now; 0 open PRs).
3. Require branches to be up to date before merging (strict policy) so the tested merge result is current.
4. Block force pushes and branch deletion.
5. Consider `CODEOWNERS` for `.github/workflows/**` and `core/p23/src/main/kotlin/com/fot/core/p23/{P23Facade.kt,v4/**,agent/ToolRegistry.kt}`.
6. Optional workflow improvements: add `retention-days` to artifact upload; add hardening/integration branch patterns or rely on PR events; consider running `workflow_dispatch` verification on candidate commits.

## 9. Tests and verification (observed locally on the working tree above)

Environment: Linux cloud VM; Temurin JDK `21.0.13.1+2`; Gradle wrapper 8.14.9; Android SDK platform 36 / build-tools 36.0.0 at `/tmp/tools/android-sdk`; Python 3.12; Go not installed. Commands were run from repository root with `ANDROID_HOME`/`ANDROID_SDK_ROOT` set for Android tasks. No live broker, provider or network action was triggered.

| Command | Exit | Observed result |
|---|---:|---|
| `./gradlew :core:p23:test --console=plain` | 0 | BUILD SUCCESSFUL in 46s; 18 classes / **126 tests**, 0 failures, 0 errors, 0 skipped. New: `PaperEntryRiskBoundaryTest` 17, `RiskAuditSnapshotConsistencyTest` 8, `BoundedToolInputTest` 9, `ToolRegistryCallerSecurityTest` 4. XML: `core/p23/build/test-results/test/TEST-*.xml`. |
| `./gradlew :app:testDebugUnitTest --tests 'com.fot.app.P23ControllerTest' --tests 'com.fot.app.V4IntelligenceTest' --tests 'com.fot.app.P22ControllerTest' --console=plain` | 0 | BUILD SUCCESSFUL in 1m17s; 14 tests (7 + 5 + 2), 0 failures/errors/skipped. |
| `./gradlew :core:autonomous:test :core:p23:test :services:gateway:test :core:common:test :core:model:test :core:charts:test :core:indicators:test :core:strategy:test :core:marketdata:test :core:intelligence:test :core:fixtures:test :core:network:test --console=plain` | 0 | BUILD SUCCESSFUL in 1m18s; **418 tests** across 12 modules, 0 failures/errors/skipped: autonomous 89, p23 126, gateway 14, common 8, charts 28, indicators 20, strategy 54, marketdata 27, intelligence 38, network 14; model/fixtures have 0 tests. |
| `./gradlew :app:testDebugUnitTest --console=plain` (full app suite, first attempt combined with all-module invocation) | 1 | **168 tests completed, 2 failed**: `V4IntelligenceTest.v4SevenViewsExistInsideAiDestinationAndPopulateFromCycle` and `V4ScreenshotsTest.shot_v4CommandCenterPhone`, both `androidx.test.espresso.AppNotIdleException` ("Compose did not get idle after 1 attempts in 60 SECONDS") at Compose `setContent`. No assertion or product-state failure; both classes are unchanged by this work. |
| `./gradlew :app:testDebugUnitTest --tests 'com.fot.app.V4IntelligenceTest' --tests 'com.fot.app.V4ScreenshotsTest' --console=plain` | 0 | BUILD SUCCESSFUL in 48s; 4 tests (2 + 2), 0 failures/errors/skipped. |
| `./gradlew :app:testDebugUnitTest --console=plain` (full app suite retry) | 0 | BUILD SUCCESSFUL in 4m10s; 23 classes / **168 tests**, 0 failures/errors/skipped. |
| `./gradlew :app:assembleDebug :app:lintDebug --console=plain` | 0 | BUILD SUCCESSFUL in 4m23s; `app/build/outputs/apk/debug/app-debug.apk` built (25,917,406 bytes); lint report `0 errors, 29 warnings` (`app/build/reports/lint-results-debug.{html,txt,xml}`). |
| `./gradlew :app:recordRoborazziDebug --tests '*ScreenshotsTest*' --console=plain` | 0 | BUILD SUCCESSFUL in 2m54s; 8 screenshot test classes / **73 tests**, 0 failures/errors/skipped; 73 PNGs written to `app/build/outputs/roborazzi/`. Screenshot images were not manually reviewed in this pass. |
| Python: `(cd services/dukascopy_ingestor && python3 -m unittest discover -s tests)` and `(cd services/vectorbt_worker && python3 -m unittest discover -s tests)` | 0 | 11 tests OK (0.069s) and 7 tests OK (0.429s). No service code changed. |
| `python3 tools/phase2/scan_phase2.py` | 0 | PASS (6 passed, 0 failed). |
| `python3 tools/phase21/scan_phase21.py` | 0 | PASS (8 passed, 0 failed). |
| `python3 tools/phase22/scan_phase22.py` | 0 | PASS (7 passed, 0 failed). |
| `python3 tools/phase23/scan_phase23.py` | 0 | PASS (9 passed, 0 failed). |
| `python3 tools/phase24/scan_phase24.py` | 0 | PASS (9 passed, 0 failed). |
| `python3 tools/phase2/verify_artifacts.py` | 0 | PASS (0 failures). |
| `python3 tools/phase21/verify_artifacts.py` | 0 | PASS (0 failures). |
| `python3 tools/phase22/verify_artifacts.py` | 0 | PASS (10 P2.2 docs, 13 screenshots, README section and preserved artifacts). |
| `python3 tools/phase23/verify_artifacts.py` | 0 | PASS (13 P2.3 docs, README section, tools, preserved prior artifacts and service docs). |
| `python3 tools/phase24/verify_artifacts.py` | 0 | PASS (12 V4 docs, W0-W15 matrix, A-H final report, single verdict, delivery record, screenshots and preserved prior artifacts). |

All five scan/verifier pairs and the Roborazzi screenshot task were run after README and this file were written (the verifiers observe the updated README/addendum). Go adapter tests were **NOT_TESTED** locally (Go not installed); the Go Bitfinex adapter step ran and passed in PR CI run `50155521972`. Full CI-equivalent tasks ran locally as separate Gradle invocations; the remote PR CI run executed the whole workflow in one job and every step succeeded.

Post-change SHA-256 of changed/new files:

| File | SHA-256 |
|---|---|
| `core/p23/src/main/kotlin/com/fot/core/p23/v4/V4Risk.kt` | `57aa24372898a6a61ed7b154c5d657ac48ad984c1e5f8586fd6200fa201eb348` |
| `core/p23/src/main/kotlin/com/fot/core/p23/P23Facade.kt` | `d7482b0ad63a7cae02b2dbdc8ee9eff1706a642a468c7ab50ea381a2b908223f` |
| `core/p23/src/main/kotlin/com/fot/core/p23/v4/V4IntelligenceCoordinator.kt` | `1d91fac05efd4a255cd577425e471f4521a2865b4d466d39b5ba5d635f5ddc44` |
| `core/p23/src/main/kotlin/com/fot/core/p23/agent/ToolRegistry.kt` | `25063e502b08baf56d417a5d6e2a0f3758c7763f74a0a86b9f89b8c10aa36fe4` |
| `core/p23/src/test/kotlin/com/fot/core/p23/PaperEntryRiskBoundaryTest.kt` | `a988e1baf7ce78ac9645af8486b6560ae61f131c8d0039b11f58975e9ab23942` |
| `core/p23/src/test/kotlin/com/fot/core/p23/RiskAuditSnapshotConsistencyTest.kt` | `2a60134d61c4db3b87b5c53f3814c3be982699d1d7933bbe6534634bdd31dca9` |
| `core/p23/src/test/kotlin/com/fot/core/p23/BoundedToolInputTest.kt` | `e376181e7a5452db4e35882bdf72c09ebb420350c6bc3503b68857b70ae4dd02` |
| `core/p23/src/test/kotlin/com/fot/core/p23/ToolRegistryCallerSecurityTest.kt` | `f8fd06a75b7ffebc1776761d8f5cc0254bb5c41b86f633161cecabc1539d46ed` |
| `core/p23/src/test/kotlin/com/fot/core/p23/P23TestFixtures.kt` | `8db2661df690bee9a231e176265ef781594780bc7639deda4f3c10432a229590` |
| `core/p23/src/test/kotlin/com/fot/core/p23/MasterTraderTest.kt` | `401fc39855ef9f8e2a381748cc914a0a4b06e828a10be58ae4855e78c130f812` |
| `app/src/test/java/com/fot/app/P23ControllerTest.kt` | `6b8973a1a871cb3ecc011d16bcb3540866b8534c31732ee1c84d5134340c3ad4` |

(`README.md` and this addendum were updated after the table was captured; their differences are documentation-only.)

## 10. Security review findings and residual risks

| Property / threat | Evidence and control | Residual risk |
|---|---|---|
| Direct `RequestPaperEntry` invocation bypasses coordinator | Public `P23Facade.invokeTool` → registry → final `finalPaperEntryDecision` gate; direct executor is private; call requires active `ToolExecutionScope` | None known in production path; tests assert no-session → UNKNOWN |
| Stale/mismatched market or account context passes after earlier PASS | Final gate resolves fresh V4 context from active series + active matching paper session summary; mismatch → context null → UNKNOWN; test with changed session between cycles | Live provider cadence still only represented by timeframe/timestamps (carried from addendum 12) |
| Agent/LLM overrides deterministic veto | Risk state derived only from `RiskDecisionBoundary`; allowlist/permission enforced; non-PASS never reaches acceptance | None known |
| Audit describes different inputs than decision | One immutable snapshot; `buildBound`; `verifyBinding` checks context/request/policy/timestamp/binding check; tamper tests | Legacy request-less `RiskAuditBuilder.build` retained for compatibility (`snapshotBound=false`) and must not be used at an entry boundary |
| Oversized/escape-heavy JSON causes unbounded allocation | Streaming fixed 1 KiB buffer + SHA-256; abort at limit+1; validation before encoding; no executor submission on rejection | Key list sorting allocates a list of keys (bounded by upstream input map, not value bytes); malformed surrogates map to `?`, so distinct malformed inputs can share an accepted byte representation/hash |
| Timeout/cancellation late side effects | Cooperative `ToolExecutionScope` cancel before interrupt; `requireActive`/`mutate` re-check; late mutation test; non-idempotent paper entry never retried | Arbitrary third-party executors that ignore the scope contract could still mutate their own external state; production executors use the documented scope |
| Caller silently disables allowlist | Default `true`; explicit `false` confined to tests; production callers verified | Test fixtures using explicit opt-out must stay test-only |
| Full app suite Compose idle flake | First full run had 2 `AppNotIdleException` timeouts; both classes passed targeted (48s) and the full suite retry passed (168 tests) | UI test flake under resource contention is possible; candidate CI must confirm stability before enabling branch protection |

No live trading, broker, credential-collection, or real-money capability was introduced. No duplicate risk engine or parallel policy implementation was added.

## 11. NOT_CONFIGURED / NOT_TESTED / NOT_PROVEN

- **NOT_PROVEN:** CI on the documentation commit added after `81f2a0c` (observed in the PR's next CI run, not in this file); branch protection remains disabled (recommendation only). PR-event emission of the job status context is now confirmed by PR #13 run `50155521972`.
- **NOT_TESTED:** physical Android device/emulator tests; Android instrumentation tests; release build/R8; manual visual review of regenerated Roborazzi screenshots (task ran and passed 73 tests); Go Bitfinex adapter tests locally (Go not installed; unchanged code); full single CI workflow invocation end-to-end; on-device performance/accessibility.
- **NOT_CONFIGURED:** external AI gateway/OpenRouter, live Bitfinex, live Dukascopy, JForex live, real VectorBT worker transport/parity, broker/live execution. These remain as documented in `fot-v4/09_LIMITATIONS_AND_UNVERIFIED.md` and `fot-p2.3/11_LIMITATIONS_AND_NOT_CONFIGURED.md`.

## 12. Git status, rollback, next owner action

- Base: `fb66eed2745b289f5d9856e1cffc39b33e7f88e4` on `freebuff/fe231914a2119a1df2e35e15`; code/test commit `81f2a0cd8759e49c37b4117f625be4f32c788617` pushed, PR #13 open against `main`; `main` and all existing branches/tags were not modified.
- Deliverable: 13 files in PR #13 (4 production files, 3 core test files, 1 app test, `README.md`, 4 new test files, this addendum); 2,159 insertions, 96 deletions.
- Rollback: revert commit `81f2a0c` via a new revert commit on the branch/PR or close PR #13; no data migration or deletion occurred and no live system exists to roll back.
- **Next owner action:** review and merge PR #13 after the docs-commit CI run on the branch head is green; then enable the main branch-protection configuration in section 8, requiring exact status check `Phase 2.2 build, tests and visual verification` (now confirmed on both main push and PR events). If the Compose idle flake reappears in CI, treat it as a test-stability issue to investigate before enforcing the required check.
