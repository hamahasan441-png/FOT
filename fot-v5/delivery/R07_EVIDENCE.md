# Evidence Report — R07 Adaptive Strategy Intelligence and Optimizer Governance

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2`. Commit: the `feat(C03, R07)` commit that adds this report.
- PR: a new draft PR (opened with this commit; #24 is merged).
- Owner decisions:
  - V5-DEC-07 (DECIDED): (1a) owner-only additions to the allowlist, in a versioned policy file; (2c) a typed phrase for promotion, and a two-step confirm with consequence text for rollback. Both are implemented as decided.
  - The allowlist is not widened: it still holds `valueAreaPct` only.
  - V5-DEC-08: no screenshots or baselines.

## 2. Scope delivered
| Scope item | Done? | Where |
|---|---|---|
| 1. Degradation monitor (CUSUM vs OOS baseline) | YES | NEW `core/autonomous/.../evolution/DegradationMonitor.kt` (§2.1) |
| 2. Regime-shift flag `REGIME_UNFAMILIAR` | YES | `StrategyReviewSignals.regimeSignal` (§2.1) |
| 3. Stability surface stored with the version; FRAGILE fails gate SENSITIVITY | YES | `StrategyVersionRecord.stabilitySurface`; `PromotionEvidence.stabilitySurface` in `V4Evolution.kt` (§2.2) |
| 4. Recommendation pipeline (flag → draft candidate) | YES, with a deviation | `V4ReviewCandidateFactory.startReview`; "Start review" in the Strategy Lab (§2.3, §8.1) |
| 5. Human confirmation token | YES | NEW `core/autonomous/.../evolution/HumanConfirmation.kt`; NEW `feature/autonomous/.../HumanConfirmationDialog.kt` (§2.4) |
| 6. Rollback UI entry | YES | Strategy Lab version list: "Roll back to this version" → reason → two-step confirm (§2.5) |
| 7. Optimizer governance (versioned policy file) | YES | NEW `core/p23/src/main/resources/policy/optimizer_allowlist.json`, NEW `core/p23/.../v4/OptimizerPolicy.kt` (§2.6) |
| 8. Tests asserting no silent modification | YES | `R07GovernanceTest`, `R07OptimizerPolicyTest` (§4) |

### 2.1 Degradation monitor and regime flag
- **Policy** `fot-degradation-policy-0.1-PROVISIONAL`: minimum 30 baseline trades, minimum 5 paper trades, slack k = 0.5 σ, threshold h = 4.0 σ, minimum 10 OOS trades per regime.
- **Statistic.** Lower one-sided CUSUM on paper-forward R-multiples: `S = max(0, S + (μ − k) − x)`, with μ and σ from the version's OOS baseline (`OosBaseline`, stored with the version). `DEGRADATION_SUSPECTED` when S > h after at least 5 paper trades.
- **INACTIVE with a reason, never a pass,** when: there is no baseline; the baseline has fewer than 30 trades; the baseline has zero spread; an input is non-finite (monitoring then stops for that run).
- **Read-only.** The monitor holds no store, engine or controller. It returns a state and flags; it never disables, edits, promotes or rolls back. `update(r)` is allocation-free O(1).
- **Regime.** `REGIME_UNFAMILIAR` when the current regime label (the paper engine's last decision, R05) has fewer than 10 OOS trades in the baseline's per-regime counts.

### 2.2 Parameter stability
- `StrategyVersionRecord` gains `oosBaseline` and `stabilitySurface` (nullable), set once through `attachResearchMetadata` (write-once: `BASELINE_ALREADY_SET`, `SURFACE_ALREADY_SET`; an invalid baseline is `BASELINE_INVALID`).
- `FRAGILE_PARAMETERS` is a review flag, and a FRAGILE surface in `PromotionEvidence` fails gate SENSITIVITY with the R02 reason. A stable surface does not by itself pass the gate: the sensitivity grid is still required.

### 2.3 Recommendation pipeline
- "Start review" (shown only when a flag exists) calls `V4ReviewCandidateFactory.startReview`. It creates a DRAFT child version whose change summary lists every flag with its evidence and states that the R04 protocol, all 12 gates and human approval are required.
- Refusals: no signal (`NO_SIGNAL`), same or blank version (`NEW_VERSION_REQUIRED`), version exists (`VERSION_EXISTS_IMMUTABLE`).
- The active version is never touched. Nothing advances past DRAFT on its own.

### 2.4 Human confirmation token
- `HumanConfirmation(tokenId, actorLabel, phraseTyped, atMs, purpose ∈ {PROMOTE, ROLLBACK}, targetVersionId)`.
  - Private constructor. The only factory, `HumanConfirmation.issue`, is marked `@ConfirmationDialogOnly`, a `@RequiresOptIn(level = ERROR)` marker: any call without an explicit opt-in fails compilation.
  - In main code, the only opt-in is `HumanConfirmationDialog.kt` (`HumanConfirmationPanel`).
  - Rules: PROMOTE requires the typed phrase `PROMOTE` (case-sensitive); ROLLBACK requires two confirmed steps. Otherwise `issue` returns `null`.
  - Not `@Serializable`: it cannot be decoded from tool, AI or file input. Version history stores a `ConfirmationRecord` (token id, purpose, actor, target, time), which cannot be turned back into a token.
- `promoteApprovedVersion(versionId, HumanConfirmation, nowMs)` and `rollbackTo(strategyId, targetVersionId, reason, HumanConfirmation, nowMs, warnings)` require the token. Both are `@Synchronized`, so promote and rollback cannot interleave.
  - Checks: purpose (`CONFIRMATION_PURPOSE_MISMATCH`), target (`CONFIRMATION_TARGET_MISMATCH`), single use (`CONFIRMATION_REUSED`; consumed token ids are rebuilt on load).
  - Promotion refuses archived versions; rollback refuses archived targets (`TARGET_ARCHIVED`) and the active version.
  - Any error leaves the active version unchanged; the controller shows it (`governance_error`).
- The `String` overload of `promoteApprovedVersion` is `@Deprecated` and marked `@LegacyPhraseConfirmation` (opt-in ERROR). Only `AiLearningTest` opts in.
- `AutonomousController.approveOrPromote` no longer promotes. On a HUMAN_APPROVAL version it opens the confirmation panel with consequence text. The pending confirmation is not persisted, so process death cancels it.

### 2.5 Rollback UI
- Each promoted, non-active, non-archived version has "Roll back to this version" (destructive style).
- The panel shows the consequence ("Rolling back makes X the active version … and stops using Y. Versions are not deleted …") and warnings for ledger claims about the target that are invalidated (allowed with confirmation, as the prompt says).
- Step 1 is disabled until a reason is entered. Step 2 repeats the consequence (polite live region) with Back and a destructive "Confirm rollback". Confirm has no default focus.
- The rollback record stores the reason, the confirmation record and the warnings. Rollback history shows "confirmed by".

### 2.6 Optimizer governance
- Policy file `policy/optimizer_allowlist.json`: `schemaVersion` 1, `policyVersion` `fot-optimizer-allowlist-1`, one entry `valueAreaPct` (min 1.0, max 99.0, step 0.5, rationale, approvedBy, approvedAt 2026-12-20).
- `OptimizerPolicy.parse` validates the whole document: schema, version, finite bounds with min ≤ max, positive step, rationale and approval fields, no duplicates. An invalid document is never partially applied.
- `BoundedStrategyOptimizer.run(..., policyLoad = OptimizerPolicy.bundled())`:
  - policy unavailable → `REJECTED_POLICY_UNAVAILABLE`, 0 evaluations;
  - key not in the policy → error `PARAMETER_NOT_ALLOWED (UNAPPROVED_PARAMETER): …`, status `REJECTED_UNAPPROVED_PARAMETER` (kept, because the existing V4 test asserts it), 0 evaluations;
  - range outside the policy bounds → `PARAMETER_OUT_OF_POLICY_BOUNDS`, `REJECTED_INVALID_SPEC`.
- The report records `policyVersion`. The hard-coded `allowedKeys` is gone.

### 2.7 Version store schema
- `StrategyVersionStoreFile.SCHEMA_VERSION = 2` (schemas 1..2 readable). The new fields are optional, so a v1 file loads unchanged. Before the first write over a v1 file the store keeps `<file>.v1-bak`. Tested (`R07GovernanceTest`, schema-1 migration).

## 3. Acceptance criteria
| Criterion | Status | Evidence |
|---|---|---|
| 1. The monitor emits flags and never mutates a version | PASS | `R07GovernanceTest.monitorAndSignalsNeverMutateVersions` (store contents and file bytes unchanged; all three flags raised; no store/engine/controller field) |
| 2. Promote and rollback require `HumanConfirmation`; no production code passes a code-supplied phrase | PASS | `R07GovernanceTest` token, promote and rollback tests; grep below |
| 3. Rollback reachable from the UI with confirmation | PASS | `R07GovernanceUiTest.rollbackNeedsAReasonAndTwoStepsThenChangesTheActiveVersion` |
| 4. The optimizer refuses keys outside the versioned policy | PASS | `R07OptimizerPolicyTest.unlistedParameterIsRefusedWithParameterNotAllowed` |
| 5. No R07 path can promote or roll back without a human | PASS | reflection test (no non-synthetic public constructor, no serializer, `issue` annotated, entry points take the token); source scan (only the dialog opts in; the agent package never names the token); `AgentToolRegistry` methods neither take nor return it |
| 6. Existing tests and guard scans green | PASS | §4, §7 |

**Grep proving no code-supplied confirmation remains** (run in this container, main sources only):
```
$ grep -rn --include=*.kt "\.rollbackTo(\|\.promoteApprovedVersion(" core feature app | grep -v /test/
feature/autonomous/.../AutonomousController.kt:902:        val result = versionStore.promoteApprovedVersion(versionId, confirmation, nowMs())
feature/autonomous/.../AutonomousController.kt:933:        val result = versionStore.rollbackTo(strategyId, targetVersionId, reason, confirmation, nowMs(), warnings = pending?.warnings.orEmpty())

$ grep -rn --include=*.kt "PROMOTE_CONFIRMATION" core feature app | grep -v /test/
core/autonomous/.../StrategyVersionStore.kt:363:            explicitConfirmation != PROMOTE_CONFIRMATION     (inside the deprecated, opt-in-only overload)
core/autonomous/.../StrategyVersionStore.kt:364:        ) return VersionStoreResult.Error("CONFIRMATION_REQUIRED", ...)
core/autonomous/.../StrategyVersionStore.kt:618:        const val PROMOTE_CONFIRMATION = "PROMOTE_APPROVED_VERSION"

$ grep -rn --include=*.kt "OptIn(ConfirmationDialogOnly::class)" core feature app | grep -v /test/
feature/autonomous/.../HumanConfirmationDialog.kt:47:@OptIn(ConfirmationDialogOnly::class)

$ grep -rn --include=*.kt "allowedKeys" core/p23/src/main
(no output)
```
Both callers pass the token that `HumanConfirmationPanel` issued; neither passes a phrase.

## 4. Tests
**New:**
- `core/autonomous/.../R07GovernanceTest.kt` (9): CUSUM known answer; INACTIVE reasons; never mutates; monitor benchmark; token reflection; dialog rules (phrase, steps); promote token rules (purpose, target, reuse, archived); rollback (reason, token, records, reload); schema-1 migration.
- `core/p23/.../R07OptimizerPolicyTest.kt` (7): bundled policy; `PARAMETER_NOT_ALLOWED`; out-of-bounds range; invalid documents and `REJECTED_POLICY_UNAVAILABLE`; FRAGILE fails SENSITIVITY; review candidate is a DRAFT and the active version is unchanged; source scan and `AgentToolRegistry` reflection.
- `app/.../R07GovernanceUiTest.kt` (3, Robolectric): rollback with reason and two steps; promotion needs the exact typed phrase and Cancel changes nothing; review flags with evidence and "Start review" creates only a draft.

**Updated, with the reason commented in each test:**
- `AiLearningTest`: file-level opt-in to `@LegacyPhraseConfirmation` (and `DEPRECATION` suppressed). It keeps testing the deprecated phrase overload until that overload is removed.
- `P22ControllerTest.continuousLearningCycleCreatesImmutableCandidateAndNeverAutoPromotes`: the second `approveOrPromote` now opens the confirmation panel; the test then promotes with a dialog-issued token.

**Results (run in this container):**
- R07 suites: `R07GovernanceTest` 9/0, `R07OptimizerPolicyTest` 7/0, `R07GovernanceUiTest` 3/0, `P22ControllerTest` 7/0, `AiLearningTest` 11/0.
- Existing `V4AgentIntelligenceTest`, `StrategyLifecycleTest` and `PaperTradingTest`: green in the full run.
- Full CI unit command (`testDebugUnitTest` plus the JVM module tests, as in CI), one run covering C03 and R07: **943 tests, 0 failures, 0 errors, 8 skipped**, totalled from the JUnit XML (release variant excluded). `core:common`, `core:model`, `core:indicators`, `core:network`, `core:database` and `core:security` test tasks were restored from the build cache of an earlier run in this container with identical inputs.

## 5. Visual evidence
None, per the owner's instruction (V5-DEC-08). The degradation notice, rollback dialog and promotion dialog baselines were not produced.

## 6. Performance evidence
- **Monitor update (JVM, this container):** `R07 monitor benchmark (JVM): updates=1000000 perUpdateNs=7.9`. Budget ≤ 1 ms per paper trade.
  - The first version formatted its state text on every update (914 ns). `update` now returns a status only, and the text is built when `state` is read.

## 7. Guard scans
All PASS: phase 2–2.4 scans; `verify_artifacts.py` (all phases); `fot-p1/tools/validate_p1.py`; `contrast_check.py`; `scan_shell.py`; the `tools/v5` unit tests (21); `scan_tokens.py` with the dp total unchanged at 645 (allowlist not regenerated).

Lint: `lintDebug` was re-run on `app`, `feature:workspace` and `feature:autonomous`. `lint_summary.py` over all 13 modules gives 0 errors, 38 warnings, 23 hints, unchanged from the baseline.

## 8. Deviations and open items
1. **Pipeline steps are recorded in the version history, not as KnowledgeLedger entries.** The review draft's change summary carries every flag and its evidence; state history, confirmation records and rollback records carry the rest. A ledger entry per step is not written; W03 can add it when the Strategy group is rebuilt.
2. **Token visibility is enforced by an opt-in marker, not by module visibility.** `HumanConfirmation` must live in `core/autonomous`, which the UI depends on, so its constructor cannot be internal to the UI module. The `@RequiresOptIn(level = ERROR)` marker makes any unmarked call a compile error, and the source-scan test pins the only opt-in in main code to the dialog.
3. **The dialog is an in-tree panel.** A text field inside a Material dialog window never reaches idle under Robolectric (see N05 §8.5), so the confirmation is an in-tree panel at the top of "Strategy Versions & Human Approval". It follows `06 §5.2`: consequence text, destructive style for rollback, no default focus on confirm.
4. **Monitor input comes from the paper engine of the active session only.** `paperForwardFor` reads the current paper snapshot when its strategy id matches; history across sessions is not aggregated yet.
5. **No OOS baseline is written automatically.** `attachResearchMetadata` exists and is tested, but no R04 run writes it yet. Until it does, the monitor shows INACTIVE with "No OOS baseline" for every version, as the prompt requires.
6. **Policy thresholds are provisional.** `fot-degradation-policy-0.1-PROVISIONAL` values are defaults, not calibrated.

7. **CI caught a read race; the store is now fully synchronized.** The first PR run failed `R07GovernanceUiTest` once: the test read the rollback history while the background action was still between setting the active pointer and appending the record, because the store's readers took no lock. Every public read and write of `StrategyVersionStore` is now `@Synchronized` (the lock is re-entrant), so a reader sees both changes or neither. The test also waits for the whole action. Re-run here: core:autonomous, the R07 suites and the P22 suites 206/0, and `R07GovernanceUiTest` three times in a row 3/0.

## 9. Honesty statement
- No automatic strategy change of any kind: the monitor only reports, and a review creates a draft.
- Promotion and rollback need a person: a typed phrase or two confirmed steps, a single-use token bound to the target, and a reason for rollback.
- The optimizer allowlist is not widened.
- No live or broker path was added. Results above are from commands actually run in this container.
