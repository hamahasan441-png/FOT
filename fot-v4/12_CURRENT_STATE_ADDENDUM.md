# 12 — V4 Current-State Addendum and Integration Hardening Report

Audit date/time: 2026-12-17T17:30:10Z (UTC).
Repository: `hamahasan441-png/FOT`.
Candidate branch: `integration/v4-main-hardening`.
Candidate code/test commit: `3335161a40aac2f000c86754433c00302e6cba05`.
Candidate integration merge commit: `e4b1414caeebeb7f19a3d6310ad4625bbfe62850` (parents `8bc81ce` and `cc3924`).
Documentation addendum commit: the tip of `integration/v4-main-hardening` after this file (see `git log -1`; code/test results in this document were observed on `3335161`).
Evidence paths: `fot-v4/00`–`11`, `fot-v4/12_CURRENT_STATE_ADDENDUM.md`, `fot-v4/visual/`, `tools/phase24/`, and local JUnit XML under `core/*/build/test-results/` and `app/build/test-results/`.
This is a dated addendum. Historical reports `00`–`11` remain preserved as written at their time; where they disagree with this file on branch/PR/CI or hardening status, this file and the dated addenda at the top of those files are authoritative.

## 1. Canonical repository state (verified via git and GitHub API)

- `main` = `8bc81ce437d8d450ff77b49df8372bc132569ac5` (PR #10 merge of `feat/v3-intelligence-evolution`; tree `764b8b692baa83f94a68287b96eba875a27c1ed0`, identical to V3 base `f409868ed207f11d948d95badf219948253da0e7`).
- `feat/v3-intelligence-evolution` = `cc392417922dc0827da91b280da35576477eae5f` (PR #11 merge commit; tree `6e3d5ec041e76a6f00336f4037983a0f388c5737`, identical to `dc54f31`).
- `feat/v4-agent-intelligence` (source) = `dc54f31630832171a339a5f9d18d1c42081b9c93`.
- `fix/p2-3-1-risk-gateway-jforex-hardening` = `98b4298c3a34bdb01d35c328df59eefdb693bb1f` (0 GitHub workflow runs observed).
- Merge base of `main` and V4 (`main`/`cc3924`) is `f409868ed207f11d948d95badf219948253da0e7`. `main` is 1 commit ahead and V4 is 5 commits ahead of that base; `main` has the same tree as `f409868` but is not a commit ancestor of `cc3924`.
- `git merge-tree --write-tree 8bc81ce cc3924` exited 0 with tree `6e3d5ec041e76a6f00336f4037983a0f388c5737`; the integration candidate merged `cc3924` into `8bc81ce` cleanly as `e4b1414` (41 files from V4, +7,927/-9 relative to `main`).

## 2. PR #11 verification

- PR #11: `https://github.com/hamahasan441-png/FOT/pull/11`, title "V4: institutional agent intelligence layer (W0–W15, research/paper only)".
- State: **merged** at `2026-12-17T15:42:38Z` by `hamahasan441-png`, into base **`feat/v3-intelligence-evolution`** (`f409868`), head `feat/v4-agent-intelligence` (`dc54f31`), merge commit `cc392417922dc0827da91b280da35576477eae5f`.
- Changed files: 41; additions 7,927; deletions 9; commits `f5a04fb`, `3635952`, `5644deb`, `ddc75f0`, `dc54f31`.
- Reviews: none; one CodeRabbit skipped comment because automatic review is disabled for non-default base branches.
- V4 is **not merged into `main`**. `main` remains `8bc81ce...`; V4 content reaches `main` only through the candidate branch `integration/v4-main-hardening` (local; not pushed and not merged to `main`).

## 3. CI status (GitHub Actions evidence)

Historical, verified from API:
- `main` `8bc81ce` push run `50085726133`: completed `success`.
- V4 code head `dc54f31` push run `50088779340`: completed `success`; PR-event run `50088791112`: completed `success`.
- Merge commit `cc3924` has **0 workflow runs** (workflow triggers push only on V4 branch and PRs only for open PR bases); the PR run evaluated head `dc54f31`.
- `98b4298` has 0 workflow runs.
- Historical docs `08`/`10`/`11` cite earlier runs `50086009108`/`50086017967` on `ddc75f0`; those are preserved but are not the final V4 head runs.
- Candidate commit `3335161` and the docs addendum are **not pushed**; CI on the exact candidate commit is **NOT_TESTED**. GitHub branch-protection API returned `401 Unauthorized` without auth; branch protection was not verified.

## 4. Implementation, configuration and connection states

- **IMPLEMENTED + CONFIGURED (local deterministic paths)**: V4 core/coordinator/risk audit/UI, paper-session summary timestamp bridge, tool registry canonical-JSON UTF-8 limit, specialist allowlist enforcement, facade tool entry point, guard/verifier scripts and CI workflow wiring.
- **CONNECTED (local runtime only)**: local tool registry/executor, local deterministic RiskEngine/RiskContextEvaluator/SimulationRiskContextModel, local paper engine, Robolectric/JVM tests. No external provider is connected.
- **VERIFIED (synthetic/paper/local)**: 88 `:core:p23` tests, 89 `:core:autonomous` tests and 14 targeted app unit/UI tests all pass on candidate code; guards/verifiers pass on the docs addendum commit (see section 6).
- **NOT_CONFIGURED / NOT_CONNECTED**: OpenRouter, deployed AI gateway, live Bitfinex, live Dukascopy, JForex SDK/live path, real VectorBT worker transport/parity, Android instrumentation worker, release signing/R8.
- **NOT_TESTED**: physical Android device/emulator, on-device performance/accessibility, live provider reconnection/order flow, candidate-commit CI, real provider cadence.
- **Policy-limited / external**: Dukascopy network and JForex live require license/EULA confirmation and authorized credentials; live broker/real-money execution is prohibited by design.
- **Synthetic/proxy distinction**: synthetic fixtures and simulation models are labeled `SIMULATION_MODEL`/`SYNTHETIC` and are never evidence of live market data. `HISTORICAL` is a historical-data label, not a live feed.

## 5. Hardening changes on candidate commit `3335161`

### Risk freshness (FIXED_AND_TESTED)
- Removed the universal 1-hour floor (`MAX_FRESHNESS_AGE_MS`) from `V4RiskContextResolver` and `SimulationRiskContextModel`.
- Added explicit `RiskFreshnessPolicy(barGraceMultiplier = 3, clockSkewToleranceMs = 5_000)`: market age = `3 × timeframe minutes` (1m → 180,000 ms; 5m → 900,000 ms; H1 → 10,800,000 ms; D1 → 259,200,000 ms).
- Added separate paper-account freshness: `RiskContext.maxAccountAgeMs` (additive default `null`), `PaperSessionSummary.asOfMs` (additive default `null`, populated from `PaperTradingEngine.lastProcessedTimeMs`), account labels `account.asOfMs`, `account.freshness.stale`, `account.freshness.futureTimestamp`, and market labels `freshnessWindow.stale` / `freshnessWindow.invalidOrder` / `dataFresh.false`.
- Future timestamps are tolerated up to 5,000 ms and rejected beyond it; missing timestamps, empty series, stale market data, stale account summary, and delayed/custom invalid providers produce `UNKNOWN` or `BLOCKED`, never `PASS`; precedence remains `BLOCKED > UNKNOWN > WARNING > PASS`.
- Historical/research semantics: `InstitutionalResearch`/replay uses point-in-time bar close as `asOfMs` (age 0) and historical `PaperTradingEngine.baseRiskInput(dataFresh = true)` is unchanged. Current paper-risk evaluation accepts `HISTORICAL` only with fresh timeframe-bounded timestamps; an explicit `DELAYED` feed status is rejected as `UNKNOWN`.
- Tests: `RiskFreshnessHardeningTest` (6 tests) covers fresh/stale 1m, fresh/stale 5m, H1, exact boundaries, missing timestamp, empty series, market/account future tolerance, missing/stale account summary, step-wired `PaperSessionSummary.asOfMs`, historical fresh/stale, delayed feed, custom provider stale/null/missing-account, and precedence with BLOCKED over UNKNOWN. Existing `RiskContextHardeningTest` and V4 risk tests pass.
- OPEN limitation: live provider cadence/heartbeat metadata is not present in `MarketSeries`; policy can only use timeframe and timestamps. A provider that serves delayed data as `HISTORICAL` without a freshness timestamp cannot be distinguished from current historical data beyond the timestamp window.

### Tool input byte limit (FIXED_AND_TESTED)
- Contract defines the limit in bytes; previous code compared UTF-16 `String.length`.
- Canonical serialization is deterministic JSON of the sorted input map (`{"key":"value",...}`); the limit is checked against the UTF-8 byte count of that exact serialized payload using a bounded `CharsetEncoder` counter (no payload-sized byte array).
- Stable error: `RESOURCE_LIMIT_INPUT` with message `Tool input exceeds N bytes.`; validated before `validateInput` and before executor submission; rejected payload is not logged (audit stores only hash and safe message). Malformed/unsafe serialization returns `INVALID_INPUT` instead of crashing.
- Tests in `ToolRegistryHardeningTest` (7 tests) cover ASCII, multibyte é, emoji, empty map, exact boundaries, JSON escaping (`a"b\c`), oversized rejection before executor, sensitive-payload redaction from failure/audit, and malformed Unicode safety.
- Compatibility note: `inputHash` and deterministic trace IDs now hash canonical JSON instead of the old `key=value|...` string. No external wire schema changed; audit/log hashes are deterministic but differ from pre-fix values.

### Tool allowlist and caller matrix (FIXED_AND_TESTED)
- `ToolExecutionContext.enforceAgentAllowlist` default changed from `false` to `true`; explicit `false` remains only as an explicit test/legacy fixture opt-out (used in custom-tool and legacy validation tests, never in production).
- `P23Facade.toolExecutor` is now `private`; public `P23Facade.invokeTool(call, context)` is the only facade entry point and always calls `toolRegistry.invoke(..., toolExecutor)`. All production callers use it; raw executor bypass is removed (verified by reflection in `V4AgentIntelligenceTest`).

| Caller | Type | Effective allowlist | Permission source | Reaches consequential action? | Authorization layer |
|---|---|---|---|---|---|
| `V4IntelligenceCoordinator.callTool` | production | explicit `true` | `skill.permissions` | Only `paper_trading_operator` can call `RequestPaperEntry` (simulated only) | Registry allowlist + permission + RiskEngine + paper enablement |
| `MasterTraderOrchestrator.runCycle` `GetMarketSnapshot` | production | explicit `true` | `data_quality_analyst` `MARKET_DATA_READ` | No | Registry |
| `MasterTraderOrchestrator.runCycle` `InspectRiskPolicy` | production | explicit `true` | `risk_analyst` `RISK_READ` | No | Registry |
| `MasterTraderOrchestrator.runCycle` `RequestPaperEntry` | production | explicit `true` | `paper_trading_operator` `PAPER_REQUEST`+`RISK_READ`+`MARKET_DATA_READ` | Simulated paper request only | Registry + deterministic RiskEngine + user paper enablement |
| `P23Facade.invokeTool` | production public entry | context default `true` | Caller-supplied explicit permissions | Only via registry + RiskEngine | Registry validation/allowlist/permissions/limits/timeout/audit |
| `P23Facade.toolRegistry` direct use (audit/capability/custom executor) | production inspection; tests | context default `true` | Caller-supplied | Cannot reach the real backend executor (private) | Registry; custom executor is caller-owned |
| `ToolRegistryHardeningTest` custom tools, `AgentToolRegistryTest` custom `SlowTestTool`, V4 explicit-legacy test | test-only | explicit `false` fixture | perms fixture | Executor is test stub only | Test fixture, no production path |

- New tests: default-deny disallowed specialist tool, explicit test-only opt-out, production `invokeTool` allowed/denied/unknown-model-tool/malformed-args/permission-denied paths, reflection check that raw executor getter is not public. Existing cancellation, timeout, saturation, late-mutation discard and interruption tests still pass.
- Compatibility/migration note: callers relying on the old implicit allowlist-disabled default must now pass explicit test-only `enforceAgentAllowlist = false` or a registered specialist ID/tool allowlist; `P23Facade.toolExecutor` callers must use `invokeTool`.

### Serialization and API compatibility
- `PaperSessionSummary.asOfMs: Long? = null` is additive at the end; old summaries without the field decode to `null` (fail closed for account freshness until a bar is processed). `PaperEngineSnapshot` schema is unchanged.
- `RiskContext.maxAccountAgeMs: Long? = null` is additive and serialized default `null`; older serialized contexts without it fail closed as `UNKNOWN` (`maxAccountAgeMs` missing) rather than passing.
- `P23Facade.toolExecutor` public property removed in favor of `invokeTool`; no production module outside `core/p23` accessed it after migration. No database migrations, no record deletion, no live execution capability added.

## 6. Test commands and results observed locally (candidate commit `3335161`)

Environment: Linux cloud VM; JDK `21.0.13.1+2` (Temurin); Gradle wrapper 8.14.9; Android SDK platform 36 and build-tools 36.0.0 (Gradle additionally installed build-tools 35.0.0); Python 3.12.3; Go not installed (Go adapter tests not run).

| Command | Working directory | Exit | Result |
|---|---|---:|---|
| `./gradlew :core:p23:test :core:autonomous:test --console=plain` | candidate worktree root | 0 | BUILD SUCCESSFUL 44s; `:core:p23` 14 classes / 88 tests (0 failures/errors/skipped); `:core:autonomous` 12 classes / 89 tests (0 failures/errors/skipped) |
| focused p23 classes (RiskFreshness, RiskContext, ToolRegistryHardening, AgentToolRegistry, V4AgentIntelligence, MasterTrader, InstitutionalStrategyResearch) | candidate worktree root | 0 | 49 tests, 0 failures/errors/skipped; BUILD SUCCESSFUL 32s |
| `./gradlew :core:p23:test --tests 'com.fot.core.p23.V4AgentIntelligenceTest' --console=plain` after reflection assertion | candidate worktree root | 0 | 19 tests pass; BUILD SUCCESSFUL 41s |
| `./gradlew :app:testDebugUnitTest --tests 'com.fot.app.P23ControllerTest' --tests 'com.fot.app.V4IntelligenceTest' --tests 'com.fot.app.P22ControllerTest' --console=plain` | candidate worktree root | 0 | BUILD SUCCESSFUL 2m14s; 14 tests (5+2+7), 0 failures/errors/skipped |
| guard/verifier commands (`python3 tools/phase{2,21,22,23,24}/scan_*.py` and `verify_artifacts.py`) | candidate worktree root | 0 | All exit 0: phase2 scan 6 passed/0 failed + verifier PASS; phase21 8/0 + PASS; phase22 7/0 + PASS; phase23 9/0 + PASS; phase24 scan 9/0 + verifier PASS (12 V4 docs, W0-W15 matrix, A-H report, single verdict, delivery record, screenshots, preserved artifacts) |
| `./gradlew :app:assembleDebug --console=plain` | candidate worktree root | 0 | BUILD SUCCESSFUL 1m54s; `app/build/outputs/apk/debug/app-debug.apk` built |

- New test classes/counts: `RiskFreshnessHardeningTest` 6, `V4AgentIntelligenceTest` 19 (was 18; allowlist test updated + production entrypoint test), `ToolRegistryHardeningTest` 7 (was 4), `AgentToolRegistryTest` 3, `MasterTraderTest` 4, `RiskContextHardeningTest` 2, `InstitutionalStrategyResearchTest` 8; `V3IntelligenceTest` 7 passed unchanged.
- Not run locally: full all-module app suite, Roborazzi recording, Android lint, Go Bitfinex tests (Go unavailable), Python service suites, physical device/emulator tests, release/R8. CI on candidate commit is not run.
- Confidence: high for synthetic/paper risk freshness, tool registry and allowlist behavior exercised by the commands above; limited for live-provider cadence, physical-device UI, release packaging, and remote candidate CI.

## 7. Documentation updates

- Historical files `fot-v4/00`–`11` remain in place. Dated top addenda in `01`, `02`, `04`, `08`, `09`, `10`, `11` and this new `12_CURRENT_STATE_ADDENDUM.md` record the current canonical state, corrected PR #11 destination, candidate branch/commits, test results, limitations and hardening status.
- `README.md` gains a dated V4 current-state note pointing here; earlier phase history is preserved unchanged.
- Historical verdict token in `10_FINAL_REPORT.md` (`CONDITIONALLY_COMPLETE`) is preserved as the W15 historical verdict; the addendum does not add another verdict token. Current candidate status is recorded with mission statuses in this file.

## 8. Rollback notes

- `main` and all original branches are untouched (`main` remains `8bc81ce`, `feat/v3-intelligence-evolution` `cc3924`, `feat/v4-agent-intelligence` `dc54f31`, `fix/p2-3-1...` `98b4298`).
- To abandon the candidate: do not merge `integration/v4-main-hardening`; delete the local candidate branch/worktree if not needed.
- To roll back remediation only: revert code commit `3335161` (or docs commit first), returning to integration merge `e4b1414` (tree equal to `cc3924` plus `main` history); revert `e4b1414` to return to `main` `8bc81ce`.
- No data migration or deletion occurred. If V4 memory/version records were created at runtime, back up `filesDir/p2.3/` and `filesDir/p2.2/` before reverting; stores are additive/defaulted.
- No live broker, real-money or production deployment path exists to roll back.
