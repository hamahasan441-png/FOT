# Evidence Report — G03 Static Enforcement of Tokens and Lint Scope

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2`. Commits: `408718b` (G03), `16a85c8` (proof literal), `eae12e7` (workflow fix), revert of the proof, then this report.
- PR: #18 (draft).
- CI runs (copied from GitHub):
  - `50421729623` (pull_request) and `50421725465` (push) on `16a85c8`: **failure** at the phase 2.3 guard scan (`docs-and-workflow – workflow missing feat/p2-3-quant-ai-market-data-infrastructure`). My `"**"` push trigger had replaced the historical branch list; fixed in `eae12e7` (§8.1).
  - `50421914403` (pull_request) and `50421910044` (push) on `eae12e7`, proof literal still present: **failure** at "V5 static checks", as intended (§3, acceptance 2).
  - Runs on the final head are listed in the PR body once they finish.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Where |
|---|---|---|
| 1. `scan_tokens.py`: per-file counts of literal `.sp`, literal `.dp` (excluding `0.dp`, hairline `1.dp`), `Color(0x`, `screenWidthDp`, `FontFamily.SansSerif\|Monospace` in `feature/*` and `core/designsystem` outside theme files | YES | `tools/v5/scan_tokens.py`. Comments and string literals are blanked before counting; `src/test`, `build/` and `core/designsystem/.../theme/` are not scanned; CRLF normalised |
| 2. Allowlist JSON from current counts; fail on increase or new file; pass and print reductions | YES | `tools/v5/token_allowlist.json` (schema `{version: 1, files: {path: {sp, dp, color, screenWidthDp, systemFont}}}`), written by `--update`. Deleted allowlisted files are ignored with a note. Reductions print with a hint to ratchet |
| 3. Lint for all Android library modules in CI | YES | CI runs `./gradlew lintDebug --continue` (13 Android modules: app, chartbench spike, core database/designsystem/security, 8 features), then `tools/v5/lint_summary.py` prints per-module counts and fails on any Error. Lint reports are uploaded |
| 4. `contrast_check.py` and `scan_tokens.py` in CI | YES | New step "V5 static checks" right after the guard scans: scanner unit tests, token scan, contrast check |
| 5. CI push triggers include all branches | YES | `push.branches: ["**", …historical names]` (§8.1) |

## 3. Acceptance criteria
| # | Result | Evidence |
|---|---|---|
| 1 Scanner and allowlist committed and run in CI | PASS | Committed in `408718b`; the "V5 static checks" step ran in runs 50421914403 / 50421910044 (scanner tests `Ran 9 tests … OK`, then the scan) |
| 2 Proof run: adding a literal size fails CI (run ID recorded), then reverted | PASS | `16a85c8` added `private val G03ProofLiteralSize = 9.sp` to `DatasetPicker.kt`. Run **50421914403** (and push run 50421910044) failed at "V5 static checks" with `INCREASE feature/autonomous/src/main/java/com/fot/feature/autonomous/DatasetPicker.kt: sp 8 -> 9 (+1). Use a type token (FotTheme.tokens.type.* / MaterialTheme.typography.*) instead.` and `RESULT: FAIL (1 violation increase(s))`. Reverted in the commit after `eae12e7` |
| 3 Lint runs for every Android module; current lint errors = 0 (warnings counted and reported) | PASS | Local `./gradlew lintDebug --continue` + `lint_summary.py`: 13 modules, **0 errors, 38 warnings, 23 hints** (app 28 warnings; designsystem 3; feature:autonomous 4 + 3 hints; chartbench 3 + 1; hints in intelligence 7, workspace 8, research 2, settings 1, virtual 1). Two pre-existing errors were fixed to reach 0 (§8.2) |
| 4 Contrast check runs in CI and passes | PASS | Part of "V5 static checks"; locally `RESULT: PASS` |

## 4. Tests
- New: `tools/v5/test_scan_tokens.py` (9): every kind counted and `0.dp`/`1.dp` allowed; comments and strings ignored; increase fails naming file and token; decrease passes and prints the reduction; new file fails; deleted allowlisted file ignored; test, generated and theme sources not scanned; CRLF counts the same; allowlist schema.
- Existing tests modified: none.
- Commands (this container):
  - `python3 -m unittest discover -s tools/v5 -p 'test_*.py'`: 9 tests OK.
  - `python3 tools/v5/scan_tokens.py`: PASS, scanned in 0.3–0.5 s (budget 10 s).
  - Full CI unit-test command (with the two lint fixes): BUILD SUCCESSFUL in 15m 2s; 1,502 tests, 0 failures, 6 skipped.
  - `:app:verifyRoborazziDebug`: only the 24 known D05 diffs before the D05 baselines were committed; the `Box` change is pixel-identical.
  - Guard scans, `verify_artifacts.py` (all phases) and `validate_p1.py`: PASS after `eae12e7`.

**Initial allowlist totals:** 33 files; `sp` 440, `dp` 676, `color` 0, `screenWidthDp` 0, `systemFont` 3. By module (all kinds): feature:autonomous 537, feature:workspace 390, core:designsystem (outside theme) 120, feature:intelligence 33, feature:settings 21, feature:marketwatch 7, feature:virtual 6, feature:dashboard 3, feature:research 2.

## 5. Visual evidence
None required. The only UI-source change (`BoxWithConstraints` → `Box` in the Institutional Terminal) produced no screenshot diff.

## 6. Performance evidence
Token scan: 0.27–0.48 s locally over 33 flagged files (all feature and designsystem sources scanned). Lint on every module adds the per-module lint tasks to the CI job; CI duration was not measured separately.

## 7. Guard scans
- Phase 2–2.4 scans, `verify_artifacts.py` (all phases), `fot-p1/tools/validate_p1.py`: PASS.
- `tools/v5/contrast_check.py`: PASS. `tools/v5/scan_tokens.py`: PASS.

## 8. Deviations and open items
1. **Push trigger keeps the historical names.** The phase 2.3 guard scan asserts that the workflow names `feat/p2-3-quant-ai-market-data-infrastructure`. The trigger is `"**"` plus the historical names, which `"**"` already covers. The scan was not changed. My first push failed this scan (runs 50421729623 / 50421725465) because I ran the guard scans before editing the workflow.
2. **Two pre-existing lint errors fixed** (they were never linted, because CI ran only `:app:lintDebug`):
   - `core:security` `FileInstallIdentityStateStore.write` used `java.nio.file.Files.move` / `StandardCopyOption` / `File.toPath` (API 26) with `minSdk 24`, a crash on Android 7.x. It now uses `File.renameTo` (the same atomic `rename(2)` on Android, replacing the target), with a copy fallback that mirrors the old non-atomic fallback. `SecurityFoundationTest` passes.
   - `feature:autonomous` `UnusedBoxWithConstraintsScope` in `InstitutionalTerminalScreen` (the scope was unused): now `Box`, pixel-identical.
3. **Every push now runs CI twice on PR branches** (a push run and a pull_request run, in different concurrency groups). This is the cost of scope item 5.
4. `benchmark` (a `com.android.test` module) and the JVM modules have no `lintDebug` task; they are not counted in the 13.
5. No literal was migrated (prompt §18); D02 ratchets the allowlist down.

## 9. Honesty statement
- No live execution path added: yes (CI and tooling; the `InstallIdentity` fix keeps the same atomic-write semantics).
- No synthetic data labelled live: yes.
- Results above are from commands and CI runs actually observed.
