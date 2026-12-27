# Android research and live data acceptance checks

Baseline for this pass is main at 067514e7, including #63 and #67. The earlier acceptance records cover individual builds. Repeat the checks below on the integrated revision.

| Phase | Observed on the baseline | Evidence needed to close the phase |
|---|---|---|
| P0 | Both branches changed MissionRunner. The merged runner contains broker history and the budgeted challenger. | Inspect the integrated diff and rerun Android CI and persistence. |
| P1 | An exception in a single provider read can discard the entire feed step. A failed clock sync can be retried before its delay. | Inject provider exceptions and clock failures. Keep unrelated symbols live. Keep DEF-048 open until the closing screen is exercised on Android. |
| P2 | The Android SDK adapter and its fallback are present. No successful bank login is recorded. | Connect a demo account, list instruments, compare timestamps and bid/ask to the bank, disconnect and reconnect. Do not send an order. |
| P3 | BrokerHistory holds all candles while importing and advances by the last item in the response. Cancellation on the last page can still save a dataset. | Exercise overlapping and conflicting pages, partial bars, cancellation, storage cleanup and market closures. |
| P4 | The mission reserves the final window and records a baseline. | Check boundaries, single use, reproducible resume, and test that the scored evidence changes only with development bars. |
| P5 | The AI can already receive development results. No paid provider is exercised by CI. | Check prompt boundaries, budgets and recovery with a stub. Verify one consented provider session separately. |
| P6 | Research evolves candidates and stores failures. A new idea currently needs another mission. | Trace new candidates to their sources. Enforce the single trial budget over search and refinement. |
| P7 | The chart renders replay and live layers. | Use only observed events and closed trades. Check zoom and pan during replay. |
| P8 | Lab opens from Research and has a Learning section. | Exercise a full mission, inspect evidence, pause and recover. |
| P9 | Panel navigation and status appear on the same screen. | Check interaction on compact and wide layouts, with reduced motion and accessibility text. |
| P10 | The app records frame times. There is no physical device measurement for this revision. | Run the same dataset on Eco, Balanced and OMEGA. Record frame times, peak memory, battery and thermal state on the same phone under the same load. |

For hardware checks, keep the revision, device, elapsed time, dataset ID and redacted diagnostic output together. Never include a key, login or account number in a test log.

## Changes ready for integrated verification

| Review | What changed |
|---|---|
| #68 | Isolate quote failures and honor the feed clock retry delay. |
| #69 | Ignore callbacks after a bank session changes and release failed automatic imports for retry. |
| #70 | Stream broker pages to a temporary file. Validate overlaps, filter unfinished bars and honor cancellation. |
| #71 | Persist the requested final reserve and reuse the original reservation on recovery. |
| #72 | Add an idea from the queue before the full tests. Model requests stay inside the approved budget. |
| #73 | Count search and refinement together, including guided seeds. |
| #74 | Review counted development windows in Compare, with candle and trade playback. |
| #75 | Show the verdict, learning and the equity history only up to the replay position. |
| #76 | Preview the requested split, validate overlap and support zoom and compact replay. |
| Integrated | Load search detail only on demand. Index replay trades once, reuse graph relationships and suspend visual polling when paused. |

These changes do not authorize a live order, certify a strategy, establish a provider connection or replace the physical device measurements above.
