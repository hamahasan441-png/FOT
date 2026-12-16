# FOT P2.2.2.1 — Final Acceptance Report

Date: 2026-12-16
Audited base: PR #6 head `bf39abff9f984775a1483019c0848ae1ec69974d` (`main` at `2f1f26eef188b9e62f0ac0dc35135ba260f22419`)
Audit branch: `audit/p2-2-2-1-final-acceptance`

## Final verdict

# READY FOR HUMAN REVIEW

This verdict means the independent acceptance checks are complete and no verified high or critical defect remains open. It does **not** mean approved, merged or accepted by a human. GitHub has 0 human reviews for PR #6; the new audit PR has no human review. No auto-merge is enabled.

## 1. What was done

- Recovered canonical GitHub state for `main`, PR #6 and PR #6 CI; based the audit branch on the exact PR #6 head without overwriting the PR #6 branch.
- Reviewed the changed P2.2.2 source and tests independently.
- Verified risk, paper trading, templates, persistence, parity, security, dependencies, device behavior, performance and integrity controls.
- Fixed 10 defects (P2221-01 through P2221-10), each with a regression test and smallest safe fix. Two defects were found by real Android emulator validation.
- Added 12 acceptance documents and device evidence under `fot-p2.2.2.1/`.
- No P2.3 work, no live brokerage, no real-money path, no external AI provider, no new market-data provider, no duplicate execution engine and no destructive migration were added.

## 2. Verification summary

| Area | Result | Evidence |
|---|---|---|
| Independent code review | 8 defects fixed and tested; accepted limitations recorded | `01_INDEPENDENT_CODE_REVIEW.md` |
| Risk and paper acceptance | Risk gates, migration audit, partial fills, exposure, drawdown, session switch and persistence warnings verified; device paper flow passed start/step/pause/restart/resume/run | `02_RISK_AND_PAPER_ACCEPTANCE.md`, `06_DEVICE_VALIDATION.md` |
| Template and data integrity | Corrupt quarantine, newer-schema write blocking, import cap, delete resurrection guard, atomic install identity and rollback verified | `03_TEMPLATE_AND_DATA_INTEGRITY.md` |
| Execution/replay parity | Backtest, walk-forward, replay core and paper closed-trade economics match; intentional differences documented | `04_EXECUTION_REPLAY_PARITY.md` |
| Security and dependencies | Manifest, TLS, backup exclusions, exported components and APK secret scan clean. Runtime OSV: 81 packages, 0 vulnerabilities. Full toolchain: 17 non-runtime tooling packages with advisories. | `05_SECURITY_AND_DEPENDENCY_AUDIT.md` |
| Device validation | Android 11 API 30 x86_64 emulator, final APK SHA-256 `e5b5b5f2...`: launch, navigation, chart, modes, Quant OS, Template Studio evaluation, paper, restart/restore, Backtest Lab, walk-forward and Replay passed with no crash. Two defects fixed and re-verified. | `06_DEVICE_VALIDATION.md`, `device_evidence/` |
| Performance | Emulator measurements only; cold start 7.8 s, hot start 0.84 s, PSS 123 MB, paper 239 bars about 7.8 s; 100% janky frames on software rendering. No physical-device performance claim. | `07_PERFORMANCE_VALIDATION.md` |
| Integrity Guardian | Rules, current controls, recovery matrix and human-authorization boundary documented. No standalone Guardian module added. | `08_INTEGRITY_GUARDIAN.md` |
| Fixes and regression | 10 defects fixed; **458 tests, 0 failed, 0 errors, 0 skipped**; 7 guard/verifier scripts pass; `git diff --check` clean; debug build succeeds; lint 0 errors / 29 warnings. | `09_FIXES_AND_REGRESSION_EVIDENCE.md` |
| Delivery | Branch, commit, PR, CI and PR #6 supersession record in delivery record | `11_DELIVERY_RECORD.md` |

## 3. Defects closed

P2221-01 template delete resurrection; P2221-02 corrupt store quarantine/schema block; P2221-03 legacy policy migration audit; P2221-04 risk amount for explicit quantity; P2221-05 newer template schema backup/block and import cap; P2221-06 atomic install identity; P2221-07 paper persistence warnings and safe session switch/reset; P2221-08 main-thread UI state publication; P2221-09 Workspace tab navigation after More; P2221-10 Quant OS short-height chart crash.

All 10 have regression tests. P2221-09 and P2221-10 were reproduced on the emulator before the fix and verified after.

## 4. Why this is not a conditional verdict

- **Device validation is not blocked.** Real emulator validation was executed and the required flows completed after fixes. Limits are recorded honestly: it is an emulator with software rendering, no physical device was used, and a direct device UI risk rejection did not occur in the default run (risk rejection is verified by JVM tests).
- **Security/dependency scan is not blocked.** The scan completed. The shipped app runtime set has 0 OSV vulnerabilities. The full-toolchain scan has advisories in 17 build/test-tooling packages with no runtime overlap; that is a recorded residual for human review, not an incomplete or blocked scan.
- **No verified high or critical defect remains open.** No open defect blocks human review.
- **Evidence is sufficient for the defined scope.** Physical-device performance and direct device risk-rejection observation are open items listed for human review; they are not hidden.

## 5. Residual items for human review

1. Full resolved toolchain advisories: 107 records (56 unique IDs) in 17 build/test-tooling packages; not in the 81-package app runtime set. No toolchain upgrade was attempted.
2. No physical-device validation, no physical frame-rate measurement, no long soak, and no release/R8 build validation.
3. Default device paper run produced only `PASS` decisions; direct `BLOCKED`/`WARNING` risk rejection was not observed on the device UI.
4. Accepted product limits: unbounded template history/drafts, per-bar full JSON snapshot (`DEV-02`), synchronous startup (`DEV-03`), transient Quant OS state lost on process recreation (`DEV-04`), chart replay indicators computed on full series, higher-timeframe missing-bar flags absent, SMC chart-only, Decision Replay placeholder, P2.1 template history/undo gaps (`TPL-01/02/05/06`), legacy Live Chart panel actions on main thread, stale `persistBlockedReason` fail-safe case, debug-only chartbench exported activity (SEC-01 Low).
5. No multi-thread stress test beyond the UI busy guard.

## 6. Human review and delivery

- Human review was not performed or simulated. No GitHub review was submitted.
- PR #6 stays open and preserved with its history; the new PR targets `main`, explains supersession and has auto-merge disabled.
- Final commit SHA, PR URL, CI run and final PR state are recorded in `11_DELIVERY_RECORD.md`.
