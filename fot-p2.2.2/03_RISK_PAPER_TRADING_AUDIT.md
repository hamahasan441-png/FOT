# P2.2.2 — Risk and Paper Trading Audit

Date: 2026-12-16
Base: `main` at `2f1f26eef188b9e62f0ac0dc35135ba260f22419` (PR #5 / P2.2.1 merge)
Branch: `audit/p2-2-2-final-integration-closure`
Method: source inspection of the files below. No code or tests were changed by this audit. No Gradle test was run by this audit. Test results must come from the P2.2.2 test run.

## Files inspected

- `core/autonomous/src/main/kotlin/com/fot/core/autonomous/ai/RiskEngine.kt`
- `core/autonomous/src/main/kotlin/com/fot/core/autonomous/paper/PaperTradingEngine.kt`
- `core/autonomous/src/main/kotlin/com/fot/core/autonomous/execution/SharedExecutionEngine.kt`
- `core/autonomous/src/main/kotlin/com/fot/core/autonomous/execution/ExecutionModels.kt`
- `core/autonomous/src/main/kotlin/com/fot/core/autonomous/orchestration/AutonomousOrchestrator.kt`
- `core/autonomous/src/main/kotlin/com/fot/core/autonomous/evolution/StrategyVersionStore.kt`
- `core/strategy/src/main/kotlin/com/fot/core/strategy/model/StrategyModels.kt`
- `core/strategy/src/main/kotlin/com/fot/core/strategy/builder/StrategyValidator.kt`
- `core/autonomous/src/main/kotlin/com/fot/core/autonomous/storage/JsonFileStore.kt`
- `core/autonomous/src/test/kotlin/com/fot/core/autonomous/{HardeningRiskTest,PaperHardeningTest,PaperTradingTest,CrossEngineParityTest,AiLearningTest}.kt`
- `feature/autonomous/src/main/java/com/fot/feature/autonomous/AutonomousController.kt`
- `feature/autonomous/src/main/java/com/fot/feature/autonomous/QuantScreens2.kt`

## Summary verdict

Current P2.2.1 implementation is mostly sound. UNKNOWN and WARNING handling is strict. RiskEngine is independent from AI. Two verified defects and one required migration risk must be fixed in P2.2.2:

| ID | Severity | Finding | Status |
|---|---|---|---|
| R-01 | High | Default `maxExposurePct = 1000.0` allows 10x notional leverage in new paper sessions. | VERIFIED DEFECT |
| R-02 | High | Bumping `PaperRiskPolicy.CURRENT_VERSION` without a legacy decode/migration path would discard saved P2.2.1 paper sessions as unreadable. | VERIFIED DESIGN RISK (blocking for the R-01 fix) |
| R-03 | Medium | Partial-fill remainder double-counts the existing position exposure and uses a full-size recommended quantity as an add-on. A valid add-on is cancelled. Existing test encodes the wrong result. | VERIFIED DEFECT |
| R-04 | Medium | `promotedDefinitionSnapshot` stamps the current `RiskEngine.POLICY_VERSION` at read time, not the policy version used for the stored risk evidence. | VERIFIED DEFECT (on policy version bump) |
| R-05 | Low | AI `FINAL_DECISION_ENGINE` says `ENTER_SIMULATED_PAPER_WITH_WARNING` for WARNING without checking `allowWarningEntries`. It is advisory only and cannot execute or bypass BLOCKED. | VERIFIED ADVISORY GAP |
| R-06 | Low | Paper snapshot has no explicit account identifier. The local simulated account is single-account only. | VERIFIED GAP |
| R-07 | Low | Restore validation does not check `pendingEntry.state`, pending direction/bracket, or that `pendingExit` has an open position. | VERIFIED GAP |

## 20-point verification matrix

| # | Check | Result | Evidence |
|---|---|---|---|
| 1 | Position sizing | VERIFIED, except R-03 | `RiskEngine.kt:145-166` sizes fixed-fractional risk budget / stop distance. `PaperTradingEngine.kt:983-1013` sets `intendedQty = min(order.quantity, recommendedQuantity)`. Filled quantity drives trade risk. Partial remainder sizing has R-03. |
| 2 | Risk per trade | VERIFIED | `RiskEngine.kt:145-166` checks requested size risk against `equity * riskPct / 100`; `riskPct = min(policy.maxRiskPerTradePctCap, strategy.maxRiskPerTradePercent)` (`PaperTradingEngine.kt:445`). `SimulatedTrade.initialRiskAmount` uses filled quantity. |
| 3 | Maximum exposure | DEFECT R-01, R-03 | `RiskEngine.kt:25` and `PaperTradingEngine.kt:39` default to 1000%. `RiskEngine.kt:169-177` computes exposure = open exposure + quantity * entry, blocks above limit, warns above 80% of limit. Paper remainder double-counts exposure at `PaperTradingEngine.kt:662,672`. |
| 4 | Daily loss limit | VERIFIED | `PaperTradingEngine.kt:604-607` resets daily start equity on day change. `RiskEngine.kt:204-214` blocks at `dailyPnlPct <= -maxDailyLossPct`, warns at 80% of limit, and returns UNKNOWN for invalid policy. |
| 5 | Maximum drawdown | VERIFIED | `PaperTradingEngine.kt:1442-1459` tracks high-water mark and drawdown. `RiskEngine.kt:215-226` blocks at limit, warns at 80%, returns UNKNOWN for invalid policy. |
| 6 | Commission | VERIFIED | `ExecutionModels.kt:78` `commissionPerTrade + commissionPerUnit * qty`. Entry and exit charge commission per fill (`SharedExecutionEngine.kt:185`, `306`; `PaperTradingEngine.kt:1109`). Estimated commission is passed to RiskEngine (`PaperTradingEngine.kt:1420`). |
| 7 | Spread | VERIFIED | `ExecutionModels.kt:42-57` pays half spread adversely. Cost breakdown is recorded per fill. Estimated spread is passed to RiskEngine (`PaperTradingEngine.kt:1417`). |
| 8 | Slippage | VERIFIED | `ExecutionModels.kt:42-57` applies adverse slippage on entry and exit. Estimated slippage is passed to RiskEngine (`PaperTradingEngine.kt:1418`). |
| 9 | Partial fills | DEFECT R-03 | Volume fraction is deterministic (`PaperTradingEngine.kt:1463-1467`). Partial stop/target exit schedules the remainder at the next bar open. Partial entry remainder cancels or blocks on wrong exposure math (R-03). |
| 10 | Stop-loss execution | VERIFIED | `PaperTradingEngine.kt:700-742` uses stop-first on ambiguous bars, gap-open price when open is beyond stop, flags `ambiguousIntrabar`, and schedules partial remainder. |
| 11 | Take-profit execution | VERIFIED | `PaperTradingEngine.kt:732-761` mirrors stop logic for target and partial remainder. |
| 12 | Remaining quantities | VERIFIED, subject to R-03 | `PaperOpenPosition.remainingUnfilled` is reduced by `addEntryFill` (`PaperTradingEngine.kt:1122-1140`). Snapshot restore checks quantity <= intended and unfilled <= intended (`PaperTradingEngine.kt:1384-1386`). |
| 13 | Pending orders | VERIFIED, Low gap R-07 | Pending entry/exit are processed only at/after due bar. Cancel survives restart (`PaperHardeningTest.kt:300-379`). Restore does not validate order state/bracket (R-07). |
| 14 | Restart and recovery | VERIFIED, blocking migration risk R-02 | Snapshot persists pause, pending entry/exit, position, account, decisions, orders, fills, trades, journal, audit, policy, costs, management. Atomic JSON write uses temp file + rename (`JsonFileStore.kt:43-66`). Decode error falls back to fresh session (`JsonFileStore.kt:25-39`). |
| 15 | Snapshot integrity | VERIFIED, Low gaps R-06/R-07 | `validateRestoredSnapshot` (`PaperTradingEngine.kt:1352-1396`) checks schema, strategy, symbol/timeframe, template, data source, initial equity, costs, position management, policy, ranges, account identities, HWM, daily-start equity, counters, duplicate IDs, equity curve, closed trades, open position/exposure, pending entry fields. |
| 16 | Strategy and template binding | VERIFIED | Restore rejects strategy id/version and template id/version mismatch (`PaperTradingEngine.kt:1355,1357`). Decisions, orders, fills, trades carry strategy and template identifiers. |
| 17 | Account identity consistency | PARTIAL / GAP R-06 | No `accountId` exists. Local simulated account only. Restore binds initialEquity, symbol/timeframe, strategy, template, costs, position management and risk policy. |
| 18 | Risk policy version consistency | DEFECT R-04 (plus R-02) | Risk evaluations and paper decisions use `RiskEngine.POLICY_VERSION` and `riskPolicy.version` (`RiskEngine.kt:54,70`; `PaperTradingEngine.kt:92,1336`). `RiskValidationRecord` is produced with current version (`StrategyVersionStore.kt:367`), but old evidence is relabelled on read (R-04). |
| 19 | UNKNOWN behavior | VERIFIED | Missing/invalid symbol, direction, prices, equity, policy thresholds, costs, feed, freshness, exposure, daily/drawdown inputs produce UNKNOWN or BLOCKED. Precedence is BLOCKED > UNKNOWN > WARNING > PASS (`RiskEngine.kt:229-234`). `approvedForSimulatedPaper` is true only for PASS (`RiskEngine.kt:60`). Paper engine blocks UNKNOWN/WARNING/BLOCKED (`PaperTradingEngine.kt:663-674,862-863,991-993`). Tests `HardeningRiskTest.invalid_policy_thresholds_never_pass`, `AiLearningTest` cover this. |
| 20 | WARNING entry authorization | VERIFIED in engine; advisory gap R-05 in AI | `RiskEvaluation.approvedForSimulatedPaper` is false for WARNING. `PaperRiskPolicy.allowWarningEntries` defaults false (`PaperTradingEngine.kt:42,49`). Paper engine blocks WARNING unless policy opts in. AI role output is advisory; PaperTradingEngine never reads AI output. AI maps BLOCKED to `AVOID_BLOCKED` and UNKNOWN to `WAIT_UNKNOWN_RISK` (`AiEngine.kt:185-191`). |

## Verified findings

### R-01 — High: New-session exposure default is too permissive

- File and line: `core/autonomous/src/main/kotlin/com/fot/core/autonomous/ai/RiskEngine.kt:25`; `core/autonomous/src/main/kotlin/com/fot/core/autonomous/paper/PaperTradingEngine.kt:39, comment line 38`.
- Current behavior: `RiskInput.maxExposurePct = 1000.0` and `PaperRiskPolicy.maxExposurePct = 1000.0`. Exposure is `(openExposure + qty * entry) / equity * 100`. A 1000% limit permits 10 times equity notional. At 1% risk and a 0.1% stop, risk sizing itself creates a 10x-equity position and RiskEngine returns PASS at exactly 1000%. A 10% adverse move can remove the whole account.
- Root cause: P2.2 documented 1000% as a single-symbol research default. It is not a safe general paper-trading default.
- Impact: New simulated sessions can open very high leverage. The limit is a hard reject gate, not a position-size cap, so the engine does not reduce size to fit the limit.
- Proposed correction: Change the new-session default to `maxExposurePct = 100.0` (100% of equity, no leverage) in both `PaperRiskPolicy` and `RiskInput`. Keep it configurable per caller. Keep the existing 80% warning threshold and `allowWarningEntries = false`, so default new entries need exposure <= 80% of equity to be PASS and are blocked when exposure exceeds 80% (WARNING without opt-in) or 100% (BLOCKED). Bump `RiskEngine.POLICY_VERSION` to `fot-risk-engine-2.2.2` and `PaperRiskPolicy.CURRENT_VERSION` to `fot-paper-risk-policy-2.2.2` (see R-02).
- Test: `new_session_defaults_to_conservative_exposure_limit` asserts both default limits are 100.0, policy version is 2.2.2, exposure 120% is BLOCKED, exposure 90% is WARNING and not approved by default. Update `HardeningRiskTest` default assertion from 1000.0 to 100.0.

### R-02 — High: Legacy snapshot decode breaks on a policy version bump

- File and line: `PaperTradingEngine.kt:51` (`require(version == CURRENT_VERSION)`), `PaperTradingEngine.kt:54`; `JsonFileStore.kt:25-39` (decode error -> warning + fallback/fresh state); `PaperTradingEngine.kt:1352-1361` (restore validation); `AutonomousController.kt:407-430` (controller passes default policy; displays engine warning, starts fresh if restore rejected).
- Current behavior: `PaperEngineSnapshot.riskPolicy` stores the full `PaperRiskPolicy`, including `version = "fot-paper-risk-policy-2.2.1"`. If `CURRENT_VERSION` changes to 2.2.2, the kotlinx.serialization constructor for an old snapshot throws in the `init` block. `JsonFileStore.load` catches the error and returns a fresh fallback. The engine then starts a new session and the saved paper history is not loaded.
- Root cause: Version check is strict at construction time, but there is no legacy migration path. The controller always constructs the engine with the default policy, so even an accepted legacy policy would fail `s.riskPolicy != riskPolicy` unless migrated.
- Impact: Saving new default exposure and bumping policy version without migration destroys the user's saved simulated session state (position, fills, decisions, journal, equity curve).
- Proposed correction (required with R-01):
  1. Add `const val LEGACY_VERSION = "fot-paper-risk-policy-2.2.1"` and allow `version == CURRENT_VERSION || version == LEGACY_VERSION` in `PaperRiskPolicy.init`. Reject unknown labels as before. New policies use the current version by default.
  2. Add explicit migration helper, for example `fun migrate(saved: PaperRiskPolicy?): PaperRiskPolicy`. Rules:
     - `saved == null` (pre-P2.2.1 snapshot): use current default policy. Record a migration audit entry. Warn if current exposure exceeds the new limit.
     - `saved.version == LEGACY_VERSION` and thresholds equal the old 2.2.1 defaults (`5.0, 2.0, 10.0, 1000.0, 1.5, false`): migrate to current default `maxExposurePct = 100.0`, keep other values, set current version. Record an audit entry that states the old and new limits. This is an explicit migration, not a silent change.
     - `saved.version == LEGACY_VERSION` with custom thresholds: keep all thresholds unchanged, set current version, record an audit entry that states "custom thresholds preserved". Do not apply the new 100% default to a custom saved policy.
  3. In `AutonomousController.startOrLoadPaperSession`, restore with the migrated saved policy from the loaded snapshot (when the snapshot matches symbol/timeframe) instead of always using a fresh default policy, so custom saved policies also restore.
  4. When the restored session has open exposure above the effective policy limit (`account.openExposure / equity * 100 > effectivePolicy.maxExposurePct`), do not change the position or any history. Add an engine warning and an audit entry. Keep the existing RiskEngine checks on new entries and partial-fill remainders; add an explicit entry gate using the effective policy so new entries stay blocked until exposure is compliant. Exits must still work.
  5. Persist the migrated policy on the next normal save. Do not bump snapshot `schemaVersion`; added audit entries are backward compatible. Keep old snapshot fields. Do not delete decisions, fills, journal or equity curve.
- Tests:
  - `legacy_default_policy_snapshot_migrates_to_100_and_preserves_history`: load/restore a 2.2.1 snapshot with old default policy and an open position; assert policy becomes 2.2.2 / 100%, `nextBarIndex`, decisions, orders, fills, position, journal and equity curve are unchanged, and a MIGRATION audit entry exists.
  - `legacy_session_above_new_limit_warns_blocks_new_entries_and_keeps_position`: snapshot with open exposure > 100% of equity; restore; assert warning text, unchanged position/history, new entry/pending remainder blocked with BLOCKED or WARNING state, and exit still allowed.
  - `custom_legacy_policy_is_preserved`: snapshot with `maxExposurePct = 500.0` and legacy version; assert 500.0 is preserved, version normalized, migration audit records "custom thresholds preserved".
  - Keep `restore_rejects_semantically_corrupt_or_mismatched_snapshots` passing; add unknown policy version (`"fot-paper-risk-policy-1.0.0"`) rejection.
  - Update `PaperHardeningTest.paper_risk_policy_version_is_recorded_and_restored` expected `CURRENT_VERSION` (2.2.2).

### R-03 — Medium: Partial-fill remainder double-counts existing exposure

- File and line: `PaperTradingEngine.kt:660-674` (base check line 662; final check line 672).
- Current behavior: `existingExposure = abs(pos.quantity * bar.open)`. `baseEval` passes `requestedQuantity = null` and `existingExposure`, so RiskEngine uses `qty = recommendedQuantity` (a full new position) and computes exposure as `existing + recommended * price`. The final check passes `requestedQuantity = pos.quantity + addQty` and `existingExposure`, so RiskEngine computes `existing + (pos.quantity + addQty) * price`. Both count the existing position quantity twice relative to the resulting total position.
- Reproduction: Run the existing `PaperHardeningTest.partial_fill_remainder_counts_existing_exposure` scenario. At bar 6, 50% of 188.679245 units fills at 106 (94.3396 units, 10,000 notional = 10% of 100,000 equity). At bar 7 open 106, the remainder 94.3396 units would make total exposure 188.6792 * 106 = 20,000 (20.0%) and total risk 1000 (1.0%). With `maxExposurePct = 25.0` and `allowWarningEntries = true`, the engine cancels the remainder with state BLOCKED. Root cause is the exposure double count.
- Impact: Valid partial-fill remainders are cancelled. The existing P2.2.1 test asserts the wrong outcome. Risk stays safe, but executions and parity with shared engine differ. The shared execution kernel does not have this check, so paper parity can differ when partial fills and a tight exposure limit are combined.
- Proposed correction: In the remainder branch, treat `pos.quantity + addQty` as the total resulting quantity. Do not pass both existing quantity exposure and total requested quantity to RiskEngine. Minimal change:
  - Compute `budgetQty = baseEval.recommendedQuantity` from a risk evaluation with `requestedQuantity = pos.quantity, existingExposure = 0.0` (or derive from current equity/riskPct/riskPerUnit via existing helper). Keep `remainingBudgetQty = (budgetQty - pos.quantity).coerceAtLeast(0.0)`.
  - Call the final evaluation with `requestedQuantity = pos.quantity + addQty` and `existingExposure = 0.0`, because this single-position paper engine has no other open exposure and RiskEngine adds `requestedQuantity * entry` to open exposure. This makes total exposure and total stop risk correct. If future multi-position support exists, add only other-position exposure to `openExposure`.
  - Keep the same PASS/WARNING/BLOCKED/UNKNOWN gates and `allowWarningEntries` handling.
- Tests:
  - Replace the 25% expectation with `partial_fill_remainder_within_total_exposure_fills`: limit 25%, actual total exposure 20%, allowWarningEntries=true -> second fill occurs, order FILLED, position quantity = intendedQty, riskState PASS.
  - Add `partial_fill_remainder_blocked_when_total_exposure_exceeds_limit`: same scenario with `maxExposurePct = 15.0` -> remainder cancelled with BLOCKED, quantity stays 94.3396, history intact.
  - Add `partial_fill_remainder_warning_respects_allow_warning_entries`: limit 22% (20% total > 80% of 22% = 17.6%) -> cancelled with WARNING when `allowWarningEntries = false`, fills when true.
  - Add parity assertion that partial remainder filled with the limit above 20% matches SharedExecutionEngine trade economics.

### R-04 — Medium: Risk validation policy version is stamped at read time

- File and line: `StrategyVersionStore.kt:367` in `promotedDefinitionSnapshot`.
- Current behavior: `RiskValidationRecord(passed = true, policyVersion = RiskEngine.POLICY_VERSION, ...)` is rebuilt from stored `EvidenceRef` whenever the promoted snapshot is read. `EvidenceRef` stores no policy version. Existing evidence created under `fot-risk-engine-2.2.1` will be labelled `fot-risk-engine-2.2.2` after the R-01 bump.
- Root cause: Policy version is not captured in the evidence record.
- Impact: Promoted definition reports claim a newer risk policy than the policy that produced the evidence. Promotion integrity and audit traceability are weakened.
- Proposed correction: Add backward-compatible `val policyVersion: String? = null` to `EvidenceRef`; set it for `RISK_VALIDATION` evidence in `ContinuousLearningPipeline`. In `promotedDefinitionSnapshot`, use `risk.policyVersion ?: policyFromReproducibleRef(risk.reproducibleRef) ?: RiskEngine.POLICY_VERSION`. For old records whose `reproducibleRef` starts with `risk://fot-risk-engine-.../`, preserve that version rather than relabelling. Keep `StrategyValidator.canPromote` non-blank check. Update test fixture expectations only for new evidence.
- Test: `risk_validation_evidence_preserves_policy_version_across_policy_bump`: create/load a promoted version with risk evidence under an older version string; call `promotedDefinitionSnapshot`; assert `riskValidation.policyVersion` equals the old evidence version, not the current constant. Add a new-evidence test asserting current version.

### R-05 — Low: AI advisory label ignores strict WARNING policy

- File and line: `AiEngine.kt:185-190` (`riskState == "WARNING" -> "ENTER_SIMULATED_PAPER_WITH_WARNING"`).
- Current behavior: The AI Final Decision Engine returns an "ENTER" summary for WARNING even when `PaperRiskPolicy.allowWarningEntries = false`. PaperTradingEngine never consumes this output, so it cannot open a position or bypass BLOCKED. BLOCKED maps to `AVOID_BLOCKED` and UNKNOWN maps to `WAIT_UNKNOWN_RISK`.
- Root cause: AI payload has no `allow_warning_entries` policy input. The label describes an engine policy choice that the AI does not control.
- Impact: A reviewer or UI could misread the AI summary as authorization for a warning entry. There is no execution impact.
- Proposed correction: Rename/label to a non-authorizing summary such as `WARNING_REQUIRES_POLICY_OPT_IN`, or require a supplied policy flag `allow_warning_entries=true` before using the enter wording. Update `AiLearningTest` assertion to the corrected non-authorizing label. Do not change BLOCKED/UNKNOWN behavior.
- Test: `ai_warning_summary_never_authorizes_entry_without_policy_opt_in`; also assert BLOCKED + APPROVE still returns `AVOID_BLOCKED` and UNKNOWN + APPROVE still returns `WAIT_UNKNOWN_RISK`.

### R-06 — Low: No explicit paper account identity

- File and line: `PaperTradingEngine.kt:243-257` (`PaperAccountState`); `PaperTradingEngine.kt:273-312` (`PaperEngineSnapshot`).
- Current behavior: Snapshot has no account ID. There is one local simulated account; restore binds initial equity, symbol/timeframe, strategy, template, costs, management and policy.
- Impact: No current multi-account mix-up exists. Future multi-account use could attach a saved session to another local profile if all binding fields match.
- Proposed correction (optional, backward compatible): add `val accountId: String = "local-paper"` to snapshot and validate it on restore. Do not change existing saved files; default applies.
- Test: `restore_rejects_account_identity_mismatch` if added.

### R-07 — Low: Pending order/exit restore validation gaps

- File and line: `PaperTradingEngine.kt:1390-1395`.
- Current behavior: `pendingEntry` checks only finite positive quantity and finite positive prices; it does not require state `PENDING`/`PARTIALLY_FILLED`, non-neutral direction, or valid stop/target bracket. `pendingExit` does not require an open position.
- Impact: Only affects corrupt/tampered snapshot files. Fill path re-validates bracket and cancels invalid orders, so no unsafe trade occurs. Pending exit without position is ignored.
- Proposed correction: reject `pendingEntry.state` values `FILLED/CANCELLED/REJECTED`, require direction LONG/SHORT, require stop < entry < target for LONG or target < entry < stop for SHORT, and require `pendingExit` position != null if pending exit exists.
- Test: add corrupt snapshot cases to `restore_rejects_semantically_corrupt_or_mismatched_snapshots`.

## Exposure policy semantics (actual use)

- `RiskInput.maxExposurePct` is a ceiling in percent of current account equity. Exposure = `openExposure + requestedOrRecommendedQuantity * entryPrice`.
- RiskEngine evaluates MAX_EXPOSURE only when `hasCore` and sizing is valid. `> limit` is BLOCKED. `> 0.8 * limit` is WARNING. Otherwise PASS.
- PaperTradingEngine passes `riskPolicy.maxExposurePct` into every risk evaluation (`PaperTradingEngine.kt:1433`).
- Exposure does not cap position size. RiskEngine returns `recommendedQuantity` from risk budget only. If that size exceeds the exposure limit, the order is blocked/cancelled. This is conservative.
- With new defaults (`maxExposurePct = 100.0`, `allowWarningEntries = false`): 0..80% exposure is PASS; >80% and <=100% is WARNING and blocks new entries by default; >100% is BLOCKED. Callers can opt in to WARNING entries or set another positive finite limit.
- Warning/block must never change an existing position. For restored sessions above the new limit: preserve position, fills, decisions, equity curve, journal and audit; show warning; block new entries; allow exits and risk-reducing actions.

## Migration record requirement

Every migrated session must contain an audit entry with category `MIGRATION` and a message that states:
- old policy version and new policy version;
- old and new `maxExposurePct`;
- whether thresholds were migrated from the legacy default or preserved as custom;
- whether current open exposure exceeds the new limit (and that positions/history were not changed).

The migration must not delete or rewrite decisions, orders, fills, closed trades, journal entries or equity points. `warnings` must be non-empty when the restored exposure exceeds the new limit so the controller message and Paper Trading screen show it.

## Untested by this audit

- No Gradle test run was executed by this audit. The findings are code-verified. Regression tests must be implemented and run in Phase J / Phase C.
- No device or emulator exists. On-device paper trading UX is NOT TESTED.
- No live broker, live data or external AI provider exists. These remain NOT CONFIGURED by design.

## P2.2.2 closure status (Phase J)

| ID | Closure status | Implemented behavior and test evidence |
|---|---|---|
| R-01 | FIXED | New default `maxExposurePct = 100.0` in `PaperRiskPolicy` and `RiskInput`; versions bumped to `fot-paper-risk-policy-2.2.2` and `fot-risk-engine-2.2.2`. Recommended new-entry quantity is capped below 80% of the exposure limit when risk-budget size would breach the limit; explicit requested quantities keep strict WARNING/BLOCKED checks. Tests: `HardeningRiskTest.new_session_defaults_to_100_percent_exposure_and_legacy_policy_migrates_explicitly`, `recommended_quantity_is_capped_to_fit_exposure_policy_while_explicit_quantity_keeps_strict_checks`; `P22ControllerTest` paper test passes with new default. |
| R-02 | FIXED | `PaperRiskPolicy.LEGACY_VERSION` accepted at decode; `PaperRiskPolicy.migrate` migrates the legacy 1000% default to 100%, preserves custom legacy thresholds, writes an explicit `MIGRATION` audit entry; null policy uses current fallback. Restored over-limit session keeps position/history, adds warning and audit, and blocks new entries/pending remainders while exits stay allowed. Tests in `PaperHardeningTest`: legacy snapshot migration, custom legacy preservation, over-limit restore warning and remainder block, corrupt snapshot rejection. |
| R-03 | FIXED | Partial-fill remainder pre-check and final check use total resulting quantity with `existingExposure = 0.0`; allowed case fills and matches `SharedExecutionEngine`; 15% limit blocks remainder; 22% limit respects WARNING policy. Tests in `PaperHardeningTest`. |
| R-04 | FIXED | `EvidenceRef.policyVersion` records the version used; `promotedDefinitionSnapshot` preserves stored version or parses `risk://fot-risk-engine-.../` and only falls back to current version when absent. Test: `AiLearningTest.promoted_snapshot_preserves_evidence_risk_policy_version`. |
| R-05 | FIXED | AI WARNING advisory label changed to `WARNING_REQUIRES_POLICY_OPT_IN`. BLOCKED and UNKNOWN mappings unchanged. Tests in `AiLearningTest`. |
| R-06 | FIXED | `PaperEngineSnapshot.accountId` defaults to `local-paper`; blank identity is rejected on restore. Tests in `PaperHardeningTest`. |
| R-07 | FIXED | Restore rejects invalid pending order state/direction/bracket and pending exit without an open position. Tests in `PaperHardeningTest`. |

Matrix note: item 3 (maximum exposure) now uses a safer default and configurable policy with explicit legacy migration. Item 18 policy version consistency is fixed by R-02/R-04. All 85 `core/autonomous` tests and 125 `app` tests passed in the fresh Phase C run (`02_CI_TEST_EVIDENCE.md`). Device validation remains NOT TESTED — BLOCKED.
