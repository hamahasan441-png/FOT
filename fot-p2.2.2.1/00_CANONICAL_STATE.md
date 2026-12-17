# FOT P2.2.2.1 — Canonical State Recovery

Date: 2026-12-16 (UTC)
Repository: https://github.com/hamahasan441-png/FOT
Audit branch: `audit/p2-2-2-1-final-acceptance`

## 1. Verified GitHub state

These values were fetched from the live GitHub repository before any change. Previous delivery reports were not used as proof.

| Item | Value | Status |
|---|---|---|
| Default branch | `main` | VERIFIED |
| `main` SHA | `2f1f26eef188b9e62f0ac0dc35135ba260f22419` | VERIFIED |
| Target PR | PR #6, https://github.com/hamahasan441-png/FOT/pull/6 | VERIFIED |
| PR #6 state | open, `merged=false`, `auto_merge=null` | VERIFIED |
| PR #6 head SHA | `bf39abff9f984775a1483019c0848ae1ec69974d` | VERIFIED |
| PR #6 base SHA | `2f1f26eef188b9e62f0ac0dc35135ba260f22419` (`main`) | VERIFIED |
| PR #6 mergeability | `mergeable=true`, `mergeable_state=clean`, no conflicts | VERIFIED |
| PR #6 commits | 1 commit (`bf39abff9f984775a1483019c0848ae1ec69974d`) | VERIFIED |
| PR #6 reviews | 0 review submissions | VERIFIED |
| PR #6 review threads / comments | 0 review comments; 1 bot comment (CodeRabbit auto-summary) | VERIFIED |
| PR #6 CI run | Run `49893596809`, conclusion `success` | VERIFIED |
| Other open PRs | None at the time of recovery | VERIFIED |
| Branch drift | None. `main` and PR #6 match the reported baseline/head. | VERIFIED |
| Competing file changes | No other PR or commit changed the audited P2.2.2 files since the previous audit. | VERIFIED |

CI link: https://github.com/hamahasan441-png/FOT/actions/runs/49893596809

## 2. Audit branch state

- The audit branch `audit/p2-2-2-1-final-acceptance` was created from PR #6 head `bf39abff9f984775a1483019c0848ae1ec69974d`.
- PR #6 branch `audit/p2-2-2-final-integration-closure` was not overwritten and was not force-pushed.
- All P2.2.2.1 code and evidence changes were uncommitted in the working tree during the audit. The final commit SHA, PR URL and CI run for this branch are recorded in `11_DELIVERY_RECORD.md`.
- PR #6 remains open. The new PR explains that it supersedes PR #6 and preserves PR #6 history.
- No existing source, test, template, drawing, signal, paper history, setting or historical delivery file was deleted.

## 3. Scope and environment

- Target: independent final acceptance and controlled stabilization of P2.2.2.
- No P2.3 work, no live brokerage, no real-money trading, no external AI provider, no new market-data provider, no duplicate execution engine.
- Runtime/build environment: JDK 21 (`/tmp/tools/jdk21`), Android SDK (`/tmp/tools/android-sdk`), Android Emulator 37.3.10.0 with API 30 `default/x86_64` system image, Android SDK Platform-Tools 37.0.3, Gradle 8.14.9.
- The emulator was not present at the start of the audit. It was installed later for Phase 6 device validation; see `06_DEVICE_VALIDATION.md` for the real device facts and results.
- Dependency scanner: OSV-Scanner v2.7.1, downloaded for this audit. See `05_SECURITY_AND_DEPENDENCY_AUDIT.md`.

## 4. Evidence files added in this phase

- `fot-p2.2.2.1/dependency_inventory_app_runtime.txt`: app + chartbench runtime external coordinates (81).
- `fot-p2.2.2.1/dependency_inventory_all_resolved.txt`: all resolved configurations and build plugins (584 lines: 573 external, 11 internal).
- `fot-p2.2.2.1/sbom_app_runtime.cdx.json`: CycloneDX 1.6 SBOM for the runtime set (80 components; one PURL parse warning is recorded in `05_SECURITY_AND_DEPENDENCY_AUDIT.md`).
- `fot-p2.2.2.1/osv_runtime_results.json`: OSV runtime scan result.
- `fot-p2.2.2.1/osv_all_resolved_results.json`: OSV full resolved-configuration scan result.
- `fot-p2.2.2.1/device_evidence/`: 32 PNG screenshots made on the booted Android emulator. Final APK screenshots are `14`–`32`; `09` shows the navigation fix on the intermediate build; `01`–`08` and `10`–`12` are from the earlier pre-fix build; `13` records the P2221-10 crash before the fix.

## 5. Status summary

| Area | Status |
|---|---|
| Canonical GitHub state | VERIFIED |
| Baseline PR #6 history and reviews | VERIFIED |
| Audit branch based on exact PR #6 head | VERIFIED |
| Device validation | COMPLETED ON ANDROID 11 API 30 EMULATOR (software GPU; no physical device). Two device defects found and fixed. Direct device UI risk rejection not observed; see `06_DEVICE_VALIDATION.md`. |
| Automated verification | 458 tests passed (0 failed, 0 errors, 0 skipped); 7 guard/verifier scripts passed; `git diff --check` clean; debug build succeeded; lint 0 errors / 29 warnings. See `09_FIXES_AND_REGRESSION_EVIDENCE.md`. |
| Security and dependencies | App runtime OSV scan: 81 packages, 0 vulnerabilities. Full-toolchain scan: 573 packages, 107 advisory records in 17 build/test-tooling packages, no runtime overlap. See `05_SECURITY_AND_DEPENDENCY_AUDIT.md`. |
| Final verdict | READY FOR HUMAN REVIEW (see `10_FINAL_ACCEPTANCE_REPORT.md`). Human review has **not** been recorded on GitHub; PR remains unmerged. |
| Final commit, PR and CI | Recorded in `11_DELIVERY_RECORD.md` after delivery. |
