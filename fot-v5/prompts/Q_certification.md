# Track Q — Certification Prompts

Issue each prompt as: Global Preamble (`09 §3`) + prompt (re-baselined per `09 §4`) + Evidence Report (`09 §5`).
Baseline: commit `b61b08d`, 2026-12-18. QA framework: `10_QA_FRAMEWORK.md`.

Certification packages produce **evidence**, not features. A certification row is PASS only when someone ran it on the stated environment and recorded the result. Q01 and Q02 need physical devices (V5-DEC-05). Without them, their rows stay **NOT TESTED** and the release gate (Q03, Q04) cannot pass. That is the correct outcome, not a failure to work around.

---

## Q01 — Accessibility Certification

**Track** Q · **Depends on** all W packages · **Owner decisions** V5-DEC-05 (device lab) · **Size** M

### 1. Task objective
Certify that every one of the 30 workspaces meets the accessibility criteria in `10 §5`: screen reader, touch targets, contrast, 200% font scale, keyboard and switch navigation, and reduced motion. Each result is recorded per workspace with the environment it was tested in.

### 2. Product context
Directive §3 (accessibility in every state), §9 (accessibility verification). Audit `01 §8`. Roadmap `08` Q01.

### 3. Existing architecture
- `AccessibilityAndStatesTest.kt` (app tests); chart `contentDescription` semantics block and table alternative in shell B (`03 §3`).
- `FotDimensions.touchTarget` 48dp vs `FotInstitutionalTokens` 44dp (`01 §5`), unified by D01 and D02.
- `tools/v5/contrast_check.py` (static token contrast).
- Reduce Motion plumbing (D05); `ANIMATOR_DURATION_SCALE` check (`InstitutionalTerminalScreen.kt:128`).

### 4. Relevant files and modules
`app/src/test/java/com/fot/app/AccessibilityAndStatesTest.kt`, **NEW** `app/src/test/.../A11yMatrixTest.kt`, **NEW** `app/src/androidTest/...` (Espresso/Compose UI test with `AccessibilityChecks.enable()` for device runs), `tools/v5/contrast_check.py`, **NEW** `fot-v5/certification/a11y/<workspace>.md` records.

### 5. Current implementation evidence
```
grep -c "@Test" app/src/test/java/com/fot/app/AccessibilityAndStatesTest.kt
python3 tools/v5/contrast_check.py; echo "rc=$?"        # RESULT: PASS for unified roles at baseline
grep -rn "AccessibilityChecks" app/src | head            # no match: no automated a11y checks on device
ls app/src/androidTest 2>/dev/null || echo "no androidTest source set"
```

### 6. Exact scope
1. **Automated (JVM/Robolectric)**, per workspace and state:
   - touch-target size ≥ 48dp for every clickable node (semantics tree walk);
   - every actionable node has a label;
   - no text below the `06 §2` minimum at font scale 1.0;
   - layout survives font scale 2.0 without clipping primary actions (bounds test);
   - focus order is defined.
2. **Automated (device)**: `androidTest` suite with `AccessibilityChecks.enable()` over each workspace's main state (runs only with a device or emulator; emulator results are recorded as emulator).
3. **Contrast**: `contrast_check.py` extended to the final tokens plus a screenshot-sampling check on G01 baselines for text over chart backgrounds.
4. **Manual on device** (V5-DEC-05): a TalkBack walk-through of each workspace's primary task, switch access on three representative workspaces, and external keyboard navigation on a large-screen device. Each is recorded in a per-workspace certification record (template `10 §7`).
5. **Reduced motion**: with animator scale 0, no animation runs except progress indicators (test plus manual check).

### 7. Required behaviour
Findings are recorded and either fixed in this package (small fixes only: labels, sizes, order) or filed as defects that block that workspace's certification (larger fixes go back to the owning W package).

### 8. UI/UX requirements
Fixes use tokens and shared components only. No visual redesign in this package.

### 9. Data and API contracts
Certification record format per `10 §7` (Markdown with a YAML front-matter block: workspace, build, device, OS, tester, date, results).

### 10. Security requirements
Global invariants; TalkBack labels must not announce synthetic data as live (check per workspace).

### 11. Performance requirements
N/A beyond the existing budgets; the a11y suite runtime is reported.

### 12. Dependencies
All W packages; V5-DEC-05 for device rows.

### 13. Edge cases
Chart canvas (needs a table alternative or summary on every chart workspace); dialogs and sheets trapping focus correctly; dynamic content announcements (risk state change announced politely, veto announced assertively); landscape phone at 2.0× font.

### 14. Failure behaviour
Any failed criterion makes that workspace's a11y status FAIL until fixed; NOT TESTED where no device was available. Never PASS by omission.

### 15. Testing requirements
`A11yMatrixTest` (all workspaces × states); device `androidTest` suite; existing `AccessibilityAndStatesTest` green.

### 16. Visual verification requirements
G01 baselines at font 2.0 for every workspace's primary state reviewed for clipping; screenshot evidence attached to records.

### 17. Acceptance criteria
1. `A11yMatrixTest` passes for all 30 workspaces on JVM/Robolectric.
2. Every workspace has a certification record with JVM rows filled in and device rows filled in or NOT TESTED with reason.
3. Contrast check passes for final tokens and sampled baselines.
4. TalkBack walk-through recorded for all 30 workspaces (device), or Q01 is reported as incomplete.

### 18. Explicit exclusions
No redesign; no new features; no performance work.

### 19. Documentation updates
`01 §8` statuses; `10` results index; delivery record.

### 20. Final evidence report
Per `09 §5`, with links to the 30 certification records.

---

## Q02 — Device and Performance Certification

**Track** Q · **Depends on** G02, C03, all W packages · **Owner decisions** V5-DEC-05 (device lab) · **Size** M

### 1. Task objective
Measure frame time, jank, memory, CPU, start-up and large-dataset behaviour on physical reference devices, against the budgets in `10 §4`, using the G02 harness. Record each measurement with device, build and method.

### 2. Product context
Directive §5 ("Never claim smooth rendering without measurement"), §8 (responsive on every device class), §9 (performance verification). Audit `03 §4` (all device rows NOT TESTED). Roadmap `08` Q02.

### 3. Existing architecture
- G02: `:benchmark` Macrobenchmark module, JankStats in debug, baseline-profile generator, frame and memory probes.
- Existing JVM throughput figures (`fot-p2.3.1/13`) and emulator timing (`fot-p2.2.2.1/07`, non-acceptance).
- `InstitutionalPerformanceProbe` (`core/p23/quant/InstitutionalPerformanceProbe.kt`).

### 4. Relevant files and modules
`benchmark/` (from G02), `core/p23/.../InstitutionalPerformanceProbe.kt`, **NEW** `fot-v5/certification/perf/<device>-<build>.json` (G02 report schema v1) and a summary Markdown.

### 5. Current implementation evidence
```
ls benchmark 2>/dev/null || echo "no benchmark module (G02 not merged at baseline)"
grep -n "benchmark\|baselineprofile\|jankstats" -i gradle/libs.versions.toml      # none at baseline
```

### 6. Exact scope
1. Reference devices per V5-DEC-05 (proposed default: one low-end phone with 3–4 GB RAM, one mid-range phone, one tablet or foldable, one large-screen or desktop-windowing device).
2. Scenarios (Macrobenchmark): cold start to terminal; chart pan and zoom at 600 bars; footprint workspace replay; Backtest Lab results with 100,000-point equity; Historical Intelligence Center with 500 datasets; Event Center with 1,000 events; navigation across groups.
3. Metrics: frame-time P50/P90/P95/P99, jank %, frozen frames, memory peak and after-GC, CPU time per frame, start-up TTID and TTFD; battery and thermal on a 10-minute replay run (where the device supports it).
4. Compare against `10 §4` budgets; every miss is a defect assigned to its owning package.
5. Baseline profile generated and its effect measured (with and without).

### 7. Required behaviour
Each scenario reports numbers or NOT TESTED. No scenario reports a qualitative label without a number.

### 8. UI/UX requirements
N/A.

### 9. Data and API contracts
G02 report schema v1 (device model, OS, build SHA, scenario, iterations, metrics, environment notes).

### 10. Security requirements
Benchmarks run on the release-like variant with synthetic or owner-provided datasets only; no secrets in reports.

### 11. Performance requirements
This package *measures* the budgets in `10 §4`; it does not set them.

### 12. Dependencies
G02, C03, all W packages; V5-DEC-05.

### 13. Edge cases
Thermal throttling (report device temperature and discard runs that start hot); background apps (devices cleaned per protocol); variable refresh rates (report the display rate); foldable posture changes mid-run.

### 14. Failure behaviour
A run that cannot complete is recorded as FAILED with the reason. Missing devices mean NOT TESTED. Emulator runs may be attached as informational, labelled non-acceptance.

### 15. Testing requirements
Macrobenchmark suites from G02 run on each reference device (≥ 10 iterations per scenario).

### 16. Visual verification requirements
N/A (Perfetto traces attached for any budget miss).

### 17. Acceptance criteria
1. Every scenario × device has numbers or NOT TESTED with reason.
2. Every budget miss has a filed defect against its package.
3. Baseline profile effect measured.
4. Results committed in schema v1 and summarized.

### 18. Explicit exclusions
No optimization work inside this package (defects go back to owning packages), except trivial configuration (for example enabling the baseline profile).

### 19. Documentation updates
`03 §4` table rows replaced with measured values; `10` results index; delivery record.

### 20. Final evidence report
Per `09 §5`, with the JSON reports and summary.

---

## Q03 — Release Readiness

**Track** Q · **Depends on** Q02 · **Owner decisions** owner signing keys · **Size** M

### 1. Task objective
Produce a release build that is minified, signed by the owner, ships the baseline profile, and has a refreshed SBOM and vulnerability scan, with every product invariant still holding in the release variant.

### 2. Product context
Audit `03 §4` (R8/minify NOT CONFIGURED). The existing SBOM and OSV audit are in `fot-p2.2.2.1` (`sbom_app_runtime.cdx.json`, `05_SECURITY_AND_DEPENDENCY_AUDIT.md`). Roadmap `08` Q03.

### 3. Existing architecture
`app/build.gradle.kts` release block with `isMinifyEnabled = false` (`:24-25`); no release signing configuration; CI builds debug APKs only (`.github/workflows/android-ci.yml`).

### 4. Relevant files and modules
`app/build.gradle.kts`, `app/proguard-rules.pro` (create if missing), `.github/workflows/android-ci.yml`, **NEW** `fot-v5/certification/release/` (SBOM, OSV report, release checklist).

### 5. Current implementation evidence
```
sed -n 20,30p app/build.gradle.kts                  # isMinifyEnabled = false
grep -n "signingConfig" app/build.gradle.kts        # no match
ls fot-p2.2.2.1/sbom_app_runtime.cdx.json
```

### 6. Exact scope
1. Enable R8 (`isMinifyEnabled = true`, `isShrinkResources = true`) with keep rules for `kotlinx.serialization` models and reflection-dependent code. Run the full test suite against the release variant where possible (`testReleaseUnitTest`).
2. Signing: a configuration that reads keystore path and passwords from environment or local properties only (never committed). The owner supplies keys; CI builds an unsigned release artifact unless secrets are configured by the owner.
3. Ship the baseline profile from G02.
4. Refresh the CycloneDX SBOM and run OSV-Scanner on the runtime set; record results; any runtime vulnerability blocks release until triaged.
5. Release invariant checks: the guard scans and a release-variant test assert no live-execution symbols, no debug-only fixtures in primary navigation, and provenance labels present.
6. Release checklist document.

### 7. Required behaviour
The release APK installs and passes a smoke run of the primary navigation (device, from Q02's lab) with no crash.

### 8. UI/UX requirements
N/A.

### 9. Data and API contracts
Persisted formats must load in the release variant (minification must not break serialization; migration tests run on the release variant).

### 10. Security requirements
No keys, passwords or keystores in the repository (secret scan in CI). Global invariant 1 verified in the release variant.

### 11. Performance requirements
Report APK size before and after R8; start-up comparison against Q02's debug-profile numbers.

### 12. Dependencies
Q02; owner signing keys.

### 13. Edge cases
R8 stripping serializers (detect with release-variant tests); reflection in tool registry; resources referenced only dynamically.

### 14. Failure behaviour
Any release-variant test failure blocks release. An unsigned build is labelled unsigned.

### 15. Testing requirements
`testReleaseUnitTest` where supported; release smoke test on a device; secret scan.

### 16. Visual verification requirements
G01 baselines recorded against the release variant for a representative subset; zero unexpected diffs.

### 17. Acceptance criteria
1. Release build minified, with no serialization failures (tests).
2. Signing reads secrets from the environment only (secret scan clean).
3. Baseline profile shipped.
4. SBOM and OSV refreshed; zero untriaged runtime vulnerabilities.
5. Release smoke run on device recorded, or NOT TESTED blocking release.

### 18. Explicit exclusions
No store submission; no feature changes.

### 19. Documentation updates
Release checklist; README build section; delivery record.

### 20. Final evidence report
Per `09 §5`, with SBOM and OSV outputs.

---

## Q04 — Screen Certification Records and Legacy Retirement

**Track** Q · **Depends on** Q01, Q02 · **Owner decisions** V5-DEC-03 (retire the 25-screen contract) · **Size** M

### 1. Task objective
Sign off all 30 workspaces with certification records covering functional, visual, responsive, accessibility, performance, error and integration verification. Then, with owner approval, retire legacy fixture screens and aliases whose replacements are certified.

### 2. Product context
Directive §9 (master QA), §11 (final standard). `05 §5` (what is removed). Roadmap `08` Q04.

### 3. Existing architecture
- The N01 destination catalog with legacy aliases.
- P2 fixture screens (`05 §5` list).
- `NavigationAndShellTest.kt:89-96` (25-screen assertion, changed by N01 after V5-DEC-03).
- The More hub (`FotApp.kt:386-415`).
- Quant OS chip shell (`QuantOsScreen.kt`).

### 4. Relevant files and modules
**NEW** `fot-v5/certification/screens/<nn>_<workspace>.md` (30 records); `app/.../FotApp.kt`; the legacy screen files listed in `05 §5`; the guard scans that reference legacy screens (`tools/phase2/scan_phase2.py` and later).

### 5. Current implementation evidence
```
grep -n "All 25 canonical screens" app/src/main/java/com/fot/app/FotApp.kt
grep -rn "QuantOsScreen(" app/src/main/java | head -2
ls fot-v5/certification/screens 2>/dev/null | wc -l       # 0 at baseline
```

### 6. Exact scope
1. A certification record per workspace (template `10 §7`): the `10 §3` matrix with every row PASS, FAIL or NOT TESTED, evidence links (tests, baselines, a11y record, perf report), open defects, and the owner's sign-off line.
2. Retirement, only for workspaces whose record is fully PASS (device rows included) and only after V5-DEC-03: remove the fixture screen from navigation; keep the legacy route as an alias for one release; move fixture composables to Demo previews if the owner wants them, otherwise delete them.
3. Update guard scans that assert legacy screens exist, so they assert the alias resolution instead. This is a stronger check, not a weaker one, and is documented in the evidence report.
4. Remove the More hub catalogue and the Quant OS chip shell once every destination they reach is certified.

### 7. Required behaviour
No working capability disappears: every removed surface's function is present in a certified workspace (traceability table in the evidence report).

### 8. UI/UX requirements
N/A beyond removal; navigation baselines updated.

### 9. Data and API contracts
Saved navigation state pointing to removed routes resolves through aliases (test).

### 10. Security requirements
Global invariants; removal must not drop any honesty label (guard scans).

### 11. Performance requirements
N/A.

### 12. Dependencies
Q01, Q02; V5-DEC-03.

### 13. Edge cases
A workspace with device rows NOT TESTED (not certifiable; its legacy surfaces stay); deep links from old exports; tests referencing removed composables (moved to Demo previews or updated with reasons).

### 14. Failure behaviour
Any uncertified workspace blocks retirement of the surfaces it replaces. Nothing is removed on partial evidence.

### 15. Testing requirements
Alias resolution tests; navigation tests; guard scans updated as described; full suite green.

### 16. Visual verification requirements
Navigation baselines after removal at Compact, Expanded and Large; zero diffs elsewhere.

### 17. Acceptance criteria
1. 30 certification records exist, each with every row filled in.
2. Legacy surfaces are retired only where the record is fully PASS and V5-DEC-03 is approved.
3. Traceability table shows no lost capability.
4. Guard scans assert alias resolution; CI green.

### 18. Explicit exclusions
No new features; no fixes beyond trivial ones (defects go back to owning packages).

### 19. Documentation updates
`05 §5` (what was removed); README; `fot-v5/README.md` status; delivery record.

### 20. Final evidence report
Per `09 §5`, with the certification index and the traceability table.
