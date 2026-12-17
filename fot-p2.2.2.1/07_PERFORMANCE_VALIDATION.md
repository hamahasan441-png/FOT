# FOT P2.2.2.1 — Performance Validation

Date: 2026-12-16
Branch: `audit/p2-2-2-1-final-acceptance`
Base: `bf39abff9f984775a1483019c0848ae1ec69974d`

## 1. Environment and limits

All measurements below come from the Android 11 API 30 x86_64 emulator described in `06_DEVICE_VALIDATION.md`. The emulator used SwiftShader software rendering, 2 virtual cores and 1536 MB RAM. It is not a physical phone and has no hardware GPU. These numbers show behavior and rough magnitude on this emulator; they do not prove physical-device frame rate, battery or thermal behavior. No baseline benchmark or speedup claim is made. Raw command output is saved in `device_evidence/device_perf_final.txt`.

## 2. Measurements

| Metric | Value | How measured | Interpretation |
|---|---|---|---|
| Cold launch (final APK) | `TotalTime: 7812 ms`, `WaitTime: 7849 ms`, `LaunchState: COLD` | `adb shell am start -W -n com.fot.app/.MainActivity` after `force-stop` | Slow cold start on this software emulator. Startup still performs synchronous initialization (`DEV-03` accepted limitation). |
| Other cold launches during audit | `6467 ms` / `6475 ms` WaitTime; `7219 ms` / `7280 ms` WaitTime | Same command | Range about 6.5–7.8 s on the emulator. |
| Hot start | `WaitTime: 836 ms`, `LaunchState: HOT` | Home, then `am start -W` brings existing task to front | Fast task resume once the process is alive. |
| Memory after cold start | `TOTAL PSS: 123,158 KB` (~120.3 MiB); `TOTAL RSS: 234,560 KB` (~229.1 MiB); Java Heap PSS 15,756 KB; Native Heap PSS 18,380 KB | `adb shell dumpsys meminfo com.fot.app` after 5 s idle | Single-point measurement only. No leak/soak test was done. |
| Frame timing after interaction | 35 frames; 35 janky (100%); 50th 150 ms; 90th 650 ms; 95th 1250 ms; 99th 1250 ms; missed vsync 23; slow UI thread 29; slow bitmap uploads 3; slow issue draw commands 35; high input latency 0 | `dumpsys gfxinfo com.fot.app reset`, then 10 chart pan swipes and tab taps, then `dumpsys gfxinfo` | **Not acceptance-grade.** The software-rendered emulator misses real-time frame deadlines. It shows chart/tab interaction renders frames and does not hang; it does not prove smoothness on a real device. |
| Paper `Run to end` | 239 bars processed in about 7.8 s wall clock (first snapshot write seen at 1260 ms, file stable at 7808 ms) | Tap `Run to end`, poll `stat` of `paper_session_eurusd_1h.json` every 0.5 s from host | About 33 ms per bar on this emulator, with a full JSON snapshot write per bar (`DEV-02`). UI stayed responsive; result message updated to `Processed 239 simulated bar(s)`. |
| Paper session file size | 2,063 bytes at bar 1; 78,658 bytes after 239 bars | `run-as com.fot.app cat` / local copy size | Snapshot grows with decisions, orders, fills, trades, journal, audit and 240-point equity curve. Full-file write per bar remains an accepted scaling limit. |
| Backtest Lab result latency | Message observed by UI dump poll at 4.4 s after tap | Tap `Run Backtest Lab`, poll UIAutomator XML about once per second | Coarse upper bound because each UI dump adds overhead. Work runs off the main thread; no ANR or crash. |
| Walk-forward result latency | Message observed by UI dump poll at 4.4 s after tap | Tap `Run Walk-Forward`, same poll | Coarse upper bound. Returned `INCONCLUSIVE` honestly; no ANR or crash. |
| Template evaluation | Completed off-main; message `Evaluated 5 templates. Recommended: none.` | Device UI check | Not timed precisely. |
| Chart Replay step / exit | Banner and bar count updated within the 2 s wait after each tap | UIAutomator dumps | Functional check only; no per-frame timing claim. |

## 3. Mechanisms reviewed

- **Background research actions:** `AutonomousController.publish` posts Compose state updates to the main looper when a worker calls it. `QuantOsScreen` uses an `AtomicBoolean` `compareAndSet` busy guard so a second UI action is rejected while one runs (P2221-08 fixed and tested).
- **Paper persistence:** `PaperTradingEngine` writes a full JSON snapshot on every processed bar through the snapshot callback (`DEV-02`). On device, 239 bars took about 7.8 s with a 2 KB to 79 KB file. This is acceptable for a synthetic demo session, but long sessions and slow storage can cause disk growth and latency.
- **Startup:** application initialization is synchronous (`DEV-03`). Cold start on the software emulator took 6.5–7.8 s.
- **Legacy chart panel actions:** Live Chart backtest/walk-forward actions still call blocking controller functions on the main thread (accepted limitation). Quant OS actions are off-main.
- **Caches and histories:** no eviction limit was added for template history or in-memory experiment/WFO caches (accepted limitation). No memory-growth conclusion is drawn from the single PSS point.

## 4. Not measured / open

- Physical-device cold/warm start, frame timing, Jank, memory pressure, thermals and battery.
- Long-duration soak, repeated paper sessions, large watchlists or large imported datasets.
- Process-death behavior during an in-flight snapshot write.
- Release build startup and R8 performance.
- A before/after benchmark against the PR #6 baseline.

## 5. Conclusion

The emulator run completed all tested actions with no crash or ANR. Quant OS actions update UI state on the main thread while work runs on a worker; paper run-to-end and research actions completed within seconds on this slow software emulator. Frame timing on the emulator is poor (100% janky in the collected sample) and is not valid proof of real-device performance. Physical-device performance validation remains open for human review.
