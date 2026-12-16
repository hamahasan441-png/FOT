# FOT P2.2.1 — Delivery Record

Date: 2026-12-16
Repository: `hamahasan441-png/FOT`

## 1. Git and PR

- Canonical starting `main`: `345c6a36c176e97bbbc50b44d35f283039329eca` (merge commit of PR #4; tree `6509c22335441e0f0c441a6da22ff3c8e8e10dff`).
- P2.2 PR: https://github.com/hamahasan441-png/FOT/pull/4 — merged; no human reviews recorded; one bot comment.
- Main CI at start: run [49852742473](https://github.com/hamahasan441-png/FOT/actions/runs/49852742473) — `success`.
- Hardening branch: `fix/p2-2-1-integration-hardening`.
- Hardening initial commit: `21cfc4bff3b967f60cedcf6655e72c0a4e9105ab`.
- Independent-review follow-up code commit: `49424c82a11291112d51a0e5fd15b13fe7551828` (final code commit; 18 files, 132 insertions, 30 deletions; required footer included).
- Hardening PR: https://github.com/hamahasan441-png/FOT/pull/5 (open, not merged automatically; no human review recorded yet).
- Merge state: open, not merged automatically.
- Delivery record follow-up commit: `9b35967b7c98b2d7aeee669887f53e4237efe8b3` (docs only); PR CI run [49866570551](https://github.com/hamahasan441-png/FOT/actions/runs/49866570551) — **`success`**.

## 2. CI

- PR CI run for `21cfc4b`: [49859917480](https://github.com/hamahasan441-png/FOT/actions/runs/49859917480) — `failure`. Actual cause: test step failed because Robolectric could not fetch `org.robolectric:android-all-instrumented:16-robolectric-13921718-i7` from Maven Central (HTTP 429 rate limit on `repo1.maven.org`); 15 app Robolectric tests failed to initialize before assertions ran. Build APKs and guard steps passed. Not a product-test failure.
- PR CI run for final code commit `49424c8`: [49865297217](https://github.com/hamahasan441-png/FOT/actions/runs/49865297217) — **`success`**. All steps passed: Phase 2/2.1/2.2 guard scans; debug APK builds; unit/Room/outbox/API/security/core/navigation tests (all modules); Roborazzi screenshot recording; Android lint; artifact upload. Job: [153660719955](https://github.com/hamahasan441-png/FOT/actions/runs/49865297217/job/153660719955).
- PR CI run for delivery-record commit `9b35967`: [49866570551](https://github.com/hamahasan441-png/FOT/actions/runs/49866570551) — **`success`**.
- Local verification on final code commit: 426 tests, 0 failures, 0 errors, 0 skipped; lint 0 errors / 29 warnings; debug APKs assemble; Phase 2/2.1/2.2 guards and artifact verifiers PASS.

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
