# FOT P2.2.1 — Delivery Record

Date: 2026-12-16
Repository: `hamahasan441-png/FOT`

## 1. Git and PR

- Canonical starting `main`: `345c6a36c176e97bbbc50b44d35f283039329eca` (merge commit of PR #4; tree `6509c22335441e0f0c441a6da22ff3c8e8e10dff`).
- P2.2 PR: https://github.com/hamahasan441-png/FOT/pull/4 — merged; no human reviews recorded; one bot comment.
- Main CI at start: run [49852742473](https://github.com/hamahasan441-png/FOT/actions/runs/49852742473) — `success`.
- Hardening branch: `fix/p2-2-1-integration-hardening`.
- Final commit SHA: recorded after commit (see PR).
- Hardening PR: recorded after PR creation (see PR link in README / final report).
- Merge state: open, not merged automatically.

## 2. CI

- PR CI run URL and conclusion: recorded after CI completion.
- Local verification: 426 tests, 0 failures; lint 0 errors / 29 warnings; debug APKs assemble; Phase 2/2.1/2.2 guards and artifact verifiers PASS.

## 3. Artifacts

- `app/build/outputs/apk/debug/app-debug.apk` (24 MB).
- `spike/chartbench/build/outputs/apk/debug/chartbench-debug.apk` (13 MB).
- Test reports: `app/build/reports/tests/testDebugUnitTest/`, `core/*/build/reports/tests/`.
- Lint report: `app/build/reports/lint-results-debug.html` (0 errors, 29 warnings).

## 4. Rollback

- Revert the hardening commit(s) on `fix/p2-2-1-integration-hardening` or close the PR; `main` is untouched.
- P2.2 historical reports in `fot-p2.2/` were not rewritten; P2.2.1 adds `fot-p2.2.1/` reports and clearly marked addenda.

## 5. Safety statement

No real-money trading, brokerage order execution or automatic live financial transactions exist in this build. Synthetic data is never labelled LIVE. External AI provider is NOT CONFIGURED. All 20 D13 decisions remain UNDECIDED. No credentials or secrets are stored in the repository or APK. No P2.3 work was started.
