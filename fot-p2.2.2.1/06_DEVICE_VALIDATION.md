# FOT P2.2.2.1 — Device Validation

Date: 2026-12-16
Branch: `audit/p2-2-2-1-final-acceptance`
Base: `bf39abff9f984775a1483019c0848ae1ec69974d`

## 1. Test environment

| Item | Value |
|---|---|
| Device | Android Emulator 37.3.10.0, AVD `fot_api30` |
| System image | Android 11 (API 30), `default/x86_64` |
| Display | 1080x1920, density 420, window config `w411dp h659dp 420dpi` |
| Emulator flags | `-no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot -memory 1536 -cores 2` |
| Model reported by Android | `Android SDK built for x86_64` |
| App under test | `com.fot.app` debug build, `.MainActivity` |
| Installed APK | Pulled `base.apk`: 25,408,650 bytes; SHA-256 `e5b5b5f2eab5b5d6264a55618269d43104d7975d0a9bebbc50c66ed91eca06dc` |
| Local APK match | `app/build/outputs/apk/debug/app-debug.apk` has the same size and SHA-256 |
| Test driver | `adb` input, UIAutomator XML dumps, screenshots, `run-as com.fot.app` reads, `dumpsys` |

This is an emulator, not a physical phone. It uses software rendering. Performance numbers from this run are recorded in `07_PERFORMANCE_VALIDATION.md` and are not physical-device acceptance numbers.

## 2. Device-discovered defects

| ID | Finding | Reproduction | Fix | Verification |
|---|---|---|---|---|
| P2221-09 | Bottom-bar `Workspace` tab stayed on the More screen after visiting More. | Launch app, open More, tap Workspace tab. | `FotApp.kt`: `navigateTop` pops back to the existing `TERMINAL_ROUTE` entry for Workspace; fallback uses `launchSingleTop`. | New test `NavigationAndShellTest.bottomBarWorkspaceReturnsToTerminalAfterMoreHub` failed before the fix and passed after. Emulator: More -> Workspace returned to chart with Workspace selected (`device_evidence/09_nav_fixed_workspace.png`). |
| P2221-10 | Opening Quant OS from Workspace mode on a short phone crashed with `IllegalArgumentException: Cannot coerce value to an empty range: maximum -2.0 is less than minimum 8.0.` at `ChartPaneView.kt:743` (`drawLabel`). Crash log: `device_evidence/crash_quantos_prefix.txt`. | On final pre-fix APK, open Quant OS while Workspace mode is active on the 411dp x 659dp window. | `ChartPaneView.kt`: draw guard for zero/negative Canvas size; `drawLabel` returns when size is too small and clamps `maxY` to 8f. `ChartTerminalScreen.kt`: adaptive compact panel height `(maxHeight - 120.dp).coerceIn(0.dp, 210.dp)`; hide panel below 48.dp when height is insufficient. | New `SmallHeightChartRenderTest`: `zeroHeightChartPaneDrawsWithoutCrash` and `quantOsWorkspaceModeOnShortPhoneKeepsChartHeightAndDrawsWithoutCrash`. The second test reproduced the exact crash before the fix and passed after. Final APK opened Quant OS in Workspace on the emulator with no crash (`device_evidence/15_quant_os_focus.png`, `16_quant_os_workspace.png`). |

An earlier device build before these two fixes produced screenshots `01`–`08` and `10`–`12` and the crash in `13_quant_os.png`. Screenshot `09` records the navigation fix on the intermediate build. Screenshots `14`–`32` were captured with the final APK (`e5b5b5f2...`).

## 3. Scenario results

| # | Scenario | Observed result | Evidence | Status |
|---|---|---|---|---|
| 1 | Install and cold launch | `adb install -r` succeeded. Final cold launch `Status: ok`, `LaunchState: COLD`, `TotalTime: 7812 ms`, `WaitTime: 7849 ms`. MainActivity resumed. No crash. | `14_main_after_chart_fix.png`, `device_evidence/device_perf_final.txt` | PASS |
| 2 | Startup chart rendering | Chart terminal rendered with synthetic demo feed, 240 bars / 110 visible, bottom navigation visible. | `01_startup.png` (earlier build; final build verified in scenario 14+) | PASS |
| 3 | Bottom navigation and More hub | Bottom tabs switch. More hub shows the canonical list and scrolls. Workspace tab returns to chart after More (P2221-09). | `07_more_hub.png`, `09_nav_fixed_workspace.png` | PASS |
| 4 | Focus / Workspace mode | Main chart Focus and Workspace modes switch. Final build renders chart in both modes. | `02_workspace_mode.png` (earlier build), `14_main_after_chart_fix.png` | PASS |
| 5 | Chart crosshair, pan, zoom | Tap shows crosshair inspector. Swipe pan moved visible start index 127 -> 131. Zoom-out twice changed visible bars 110 -> 171. | `03_chart_crosshair.png`, `05_chart_panned.png`, `06_zoom_out.png` (earlier build; same chart code) | PASS |
| 6 | Quant OS navigation and mode | Toolbar horizontal scroll reveals Quant OS. Quant OS opens. Focus and Workspace mode selection work on the short phone without the P2221-10 crash. | `10`–`12` toolbar, `15_quant_os_focus.png`, `16_quant_os_workspace.png` | PASS |
| 7 | Template Studio | Shows 5 built-ins, 0 user templates, 0 drafts, active `Clean Price Action`. `Evaluate templates` completed off-main with message `Evaluated 5 templates. Recommended: none.` No built-in was removed. | `18_template_studio.png`, `19_template_studio_eval.png` | PASS (evaluation and preservation); custom user template save/apply/undo was not exercised on device |
| 8 | Paper Trading — start and step | `Start / Load session` reported no saved session for EURUSD 1H and started a fresh simulated session. `Step 1 bar` produced message `Bar 0 processed.` File `files/fot/p2.2/paper_session_eurusd_1h.json` was created (1,737 bytes). | `21_paper_started.png`, `22_paper_step1.png` | PASS |
| 9 | Paper Trading — pause | `Pause` reported `Autonomous paper trading paused by user. No bars are processed while paused.` Saved snapshot: `paused=true`, `nextBarIndex=1`, `audit=1`, `equityCurve=1`, `riskPolicy.maxExposurePct=100.0`, `riskPolicy.version=fot-paper-risk-policy-2.2.2` (`device_evidence/paper_session_paused_before_restart.json`). | `23_paper_paused.png` | PASS |
| 10 | Process death and restore | `am force-stop` then cold launch (7,219 ms in this run). Quant OS view state reset to Live Chart (DEV-04). Opening Paper Trading showed `No paper session loaded...`. `Start / Load session` restored: `Restored simulated paper session at bar 1 (EURUSD 1H).` Saved snapshot remained `paused=true`, `nextBarIndex=1`, `audit=1`, `equityCurve=1`. | `24_recreate_paper_before_load.png`, `25_paper_restored_after_recreate.png` | PASS |
| 11 | Paper Trading — resume and run to end | `Resume` set `paused=false`. `Run to end` processed 239 simulated bars and reported `Processed 239 simulated bar(s). Equity=99729.13. Simulated only.` File-stat polling observed first write at 1260 ms and stable state at 7808 ms. Final snapshot: `nextBarIndex=240`, `decisions=8`, `orders=4`, `fills=8`, `closedTrades=4`, `equityCurve=240`, `audit=30`, `journal=4` (`device_evidence/paper_session_final_after_run.json`). All 8 decisions had `riskStatus=PASS`; entries 4 and exits 4. No crash. | `26_paper_run_to_end.png` | PASS |
| 12 | Paper Trading — risk rejection | The default synthetic strategy run produced only `PASS` decisions on the device. A `BLOCKED` or `WARNING` rejection was **not** produced by the device UI flow; the UI has no risk-threshold editor. Risk rejection is verified by JVM tests (`HardeningRiskTest`, `PaperTradingTest`) only. | Automated tests in `02_RISK_AND_PAPER_ACCEPTANCE.md`; device JSON `device_evidence/paper_session_final_after_run.json` | PARTIAL — not observed on device |
| 13 | Backtest Lab | `Run Backtest Lab` produced `Backtest Lab run lab_e7de07fdc2f3: status=OK, trades=4.` Result appeared within the coarse 4.4 s UI poll. No crash. | `27_backtest_lab.png`, `28_backtest_lab_result.png` | PASS |
| 14 | Walk-forward | `Run Walk-Forward` produced `Walk-forward verdict: INCONCLUSIVE. Not enough folds/trades met the minimum sample rules to accept or reject the candidate...` Result appeared within the coarse 4.4 s UI poll. No crash and no false acceptance. | `29_walkforward_result.png` | PASS |
| 15 | Chart Replay | Toggle on: `REPLAY 215/240 · future bars hidden`, chart shows 215 bars and last close 1.08561. Step forward: 216/240, last close 1.08565. Step back: 215/240, last close 1.08561. Exit replay: banner gone, chart shows 240 bars and last close 1.08405. No crash. | `30_replay_on.png`, `31_replay_step_forward.png`, `32_replay_exited.png` | PASS |
| 16 | Crash buffer | `adb logcat -d -b crash` was empty after each final scenario check. | Command logs in session | PASS |

## 4. Not covered on device

- No physical Android device was used. GPU frame timing, thermals, real touch latency and vendor Android skins were not validated.
- Custom user-template creation, apply, history and undo were not exercised on the emulator. Automated tests cover those paths.
- No `BLOCKED`/`WARNING` paper risk rejection was triggered on the device UI (scenario 12).
- Screen rotation, multi-window, process-death during active file write, low-memory kill, and long-duration soak were not tested.
- Live brokerage, real-money execution and external AI provider flows do not exist by design.
- Release build behavior was not tested (debug builds only).

## 5. Conclusion

Core device flows completed on the Android 11 API 30 emulator with the final APK: launch, navigation, chart interaction, modes, Quant OS, Template Studio evaluation, Paper Trading start/step/pause/restart-restore/resume/run, Backtest Lab, walk-forward, and chart Replay. Two real device defects were found, fixed, regression-tested and re-verified. The default device paper run did not trigger a risk rejection; that item remains covered by automated tests only.
