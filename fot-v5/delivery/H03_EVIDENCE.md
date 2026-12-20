# Evidence Report — H03 Tick and Trade-Level Historical Replay into Order-Flow Engines

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2`. Commit: the `feat(H03)` commit that adds this report.
- PR: the Wave 3 draft PR (#21).
- CI runs: listed in the PR body once they finish.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Where |
|---|---|---|
| 1. `EventReplayer`: timestamp order (ties by sequence, then `eventId`), sinks, play, pause, step(n), seek(time), speed | YES | NEW `core/p23/quant/replay/EventReplayer.kt`. Sources: `CatalogEventSource` (H01 event-level datasets over the columnar `RecordTable`; file order is the sequence, `eventId = datasetId#row`) and `ListEventSource` (sorted at construction). Transport: `play`, `pause`, `advance(elapsedWallMs)` (only while PLAYING, scaled by speed), `step(n)`, `seek(timeMs)`, `seekToPosition(n)`, `setSpeed` |
| 2. Capability gating before each engine; result attached to every output | YES | `CapabilityGate.decide(engine, capabilities)` → `CapabilityDecision(engine, quality, reason)`; `EventReplayer.output(sink)` returns `GatedOutput(decision, value)`. An UNAVAILABLE engine receives no events and returns no value. `ReplayLayerQuality` (GENUINE / INFERRED / APPROXIMATED / UNAVAILABLE) is the value C02's `LayerQuality` maps from |
| 3. Seek through checkpoints, never from the start | YES | A checkpoint every N applied events (default 10,000). When there are more than `maxCheckpoints` (default 256), every second one is dropped and N doubles. Seek restores the nearest checkpoint at or before the target and applies forward. `buildCheckpoints()` is an optional indexing pass |
| 4. Replay output equals batch processing | YES | NEW `EngineSinks.kt`. `FootprintSink`, `BigTradeSink`, `ProfileSink` and `LiquiditySink` each have a `batch(...)` path through the same `ReplayConversions`; parity tests compare them |
| 5. Replay available in the Institutional workspace | **NO**, deferred | See §8.1 |

**Capability gating table** (prompt §6.2; `CapabilityGate`):

| Engine | GENUINE | INFERRED | APPROXIMATED | UNAVAILABLE |
|---|---|---|---|---|
| Footprint | trades with sizes and provider aggressor side on every trade | trades with sizes, no side (tick rule: up-tick BUY, down-tick SELL, zero-tick keeps the previous side, first trade UNKNOWN) | quotes only: mid-price bars per timeframe, quote-count activity, through the labelled `approximateFromOhlcv` (no bid/ask volume, delta or imbalance) | anything else ("No trades or quotes in this dataset.", or "Trades without sizes and no quotes in this dataset.") |
| Big trade | trade sizes with side | trade sizes, side by tick rule | — | "No trade sizes in this dataset." |
| Profile | trade sizes: volume at each trade price | — | — | "No volume in this dataset." |
| Liquidity heat | captured order-book snapshots | — | — | "No order-book depth in this dataset." |

Catalog event datasets carry no book depth (H01 has no book rows), so liquidity heat from the catalog is always UNAVAILABLE. Book events are supported for in-memory sources, which is how liquidity parity is tested.

**Data contract (prompt §9).**
- `EngineSink<T>`: `accept(event)`, `snapshot()`, `restore(snapshot)`, `output()`.
- Checkpoints are in memory only.
- The footprint, big-trade and liquidity engines are batch engines. Their sinks keep an append-only primitive buffer (sequence, time, price, size, provided side, tick-rule side), and `output()` runs the unchanged engine over it.
- The profile sink is incremental. It uses `IncrementalProfileAccumulator`, which gains a deep `copy()` for checkpoints; its maths is unchanged.
- No other engine code changed.

## 3. Acceptance criteria
| # | Result | Evidence |
|---|---|---|
| 1 Parity for footprint, big trade, profile and liquidity | PASS | `EventReplayTest.eventByEventReplayEqualsBatchProcessingForEveryEngine`: 3,000 trades with side plus 40 book snapshots with a sequence reset. The path mixes steps, play/advance, pause, backward and forward seeks and a speed change; all four outputs equal batch. `quoteOnlyParityAndInferredSideParity` covers APPROXIMATED and INFERRED, and its seek order (1,234 → 10 → end) catches backward-then-forward restores |
| 2 Gating table covers all combinations; no GENUINE footprint without side | PASS | `capabilityGatingTableCoversEveryCombinationAndNeverGivesGenuineFootprintWithoutSide`: all 64 combinations of the six capability flags, with every reason non-blank |
| 3 Seek ≡ play | PASS | `seekingToAnyTimeYieldsTheSameStateAsPlayingToThatTime`: 15 targets, including before the first event and beyond the end. Position and all four outputs equal a replayer stepped one event at a time |
| 4 Throughput and seek benchmarks reported | PASS (JVM) | §6 |
| 5 Existing order-flow tests green; G01 diffs approved | PASS / N/A | `InstitutionalQuantEnginesTest` and the full suite are green (§4). No UI changed, so there are no G01 diffs |

Prompt §7 behaviour:
- **Quote-only FX dataset.** `aQuoteOnlyFxCatalogDatasetReplaysWithApproximatedFootprintAndNoBigTrades` imports 3,000 quotes into a real `FileDatasetCatalog`. Footprint is APPROXIMATED with `approximationUsed`; big trade is UNAVAILABLE with "No trade sizes in this dataset." and no value; profile is UNAVAILABLE. A bar-level dataset is refused with `NOT_EVENT_LEVEL`.
- **Seek ≡ play.** Above.
- **Pause freezes.** `pausingFreezesEverythingAndSpeedScalesTheClock`: nothing moves before `play`. Five `advance` calls while paused change neither the position nor any output. At 10× speed, the same wall time covers at least 8× the events.

Edge cases (prompt §13 and §14):
- **Equal timestamps** order by sequence, then id.
- **Out of order:** `ReplayError.OutOfOrder` at that position. The catalog importer already rejects out-of-order files; the replayer asserts it again.
- **Corrupt event** (NaN price, or a row that is neither trade nor quote): `ReplayError.Corrupt` at that position. Seeking back clears the stop, and nothing past the corrupt event is ever applied.
- **Book sequence reset:** counted and reported in the liquidity output's warnings.
- **Zero-size trades:** skipped and counted (`zeroOrMissingSizeTrades`).
- **Mixed kinds:** trades, quotes and books in one stream.
- **Seek beyond the end:** lands on the end (ENDED).
- **Speed change during play.**
- **Engine exception:** stops only that sink. `aThrowingEngineStopsOnlyItsOwnSink` shows it becomes UNAVAILABLE with the reason, while the profile sink still equals batch.
- **Bounded checkpoints:** `checkpointsStayBoundedAndSeekNeverReplaysFromTheStartOnceCovered` keeps 8 checkpoints with a growing interval, and a seek replays at most one interval of events.
- **Gaps:** no special handling. The replay clock jumps over gaps, and `advance` applies nothing until the clock reaches the next event.

## 4. Tests
- NEW `core/p23/.../EventReplayTest.kt`: 11 tests, one of them the opt-in benchmark.
- No existing test modified.
- Full CI unit-test command (this container, `--continue`): BUILD SUCCESSFUL. JUnit XML totals excluding `testReleaseUnitTest`: **1,606 tests, 0 failures, 10 skipped**. R04 ended at 1,595 / 0 / 9, so this is +11 tests and +1 skip (the opt-in benchmark). `InstitutionalQuantEnginesTest` is included and green.

## 5. Visual evidence
N/A: no UI changed. The replay transport in the Institutional workspace, and its baselines for the three quality states, are deferred (§8.1).

## 6. Performance evidence
`FOT_BENCHMARK=1 ./gradlew :core:p23:test --tests '*EventReplayTest.benchmarkReplayThroughputAndSeek'` (JVM, synthetic trades with side):
- **Throughput, footprint + profile sinks, 1,000,000 events:** replay (accept) 864 ms = **1.16M events/s** (budget ≥ 100k/s). The final footprint and profile outputs over all 1M events take 2,845 ms, so end to end is **270k events/s**. The final-output cost is the existing batch footprint engine (`fot-p2.3.1/13` measured 138k events/s for it); replay adds little on top.
- **Seek, 10,000,000 events, profile sink:** an indexing pass (`buildCheckpoints`) takes 5,936 ms and leaves 201 checkpoints every 50,000 events. Then 20 random seeks: **median 15.6 ms, max 31.8 ms** (budget ≤ 500 ms).
- **Memory:** the footprint sink buffers about 34 bytes per trade, so 10M trades would need about 340 MB. The seek benchmark therefore uses the profile sink alone, whose checkpoints are bounded by `ProfileConfig.maxBuckets`. The test JVM heap is 512 MB.
- These are JVM numbers, not device evidence; Q02 owns device numbers.

## 7. Guard scans
All PASS:
- phase 2–2.4 scans (6/8/7/9/9 checks);
- `verify_artifacts.py` (all phases);
- `fot-p1/tools/validate_p1.py`;
- `contrast_check.py`, `scan_tokens.py`;
- the `tools/v5` unit tests.

Lint is not applicable: `core:p23` is a JVM module.

## 8. Deviations and open items
1. **No replay UI yet (scope item 5, §16).** The Institutional workspace transport and the baselines for the quote-only, trade-without-side and trade-with-side states belong with W06, which unifies the replay controls. They also depend on C02's legend. `InstitutionalTerminalController` is unchanged.
2. **First seek into uncovered territory applies events up to the target.** Checkpoints are laid down while moving forward. A first jump to the end of a 10M-event stream therefore costs one pass (about 6 s here), unless `buildCheckpoints()` ran at load. After that, every seek is checkpoint-bounded.
3. **A failed sink stays failed** for the rest of the session, including after a backward seek before the failure.
4. **Batch engines recompute on `output()`.** Footprint and big-trade outputs are computed on demand over the buffered prefix, not incrementally. An incremental footprint would change engine maths, which the prompt excludes.
5. **No real tick dataset is committed.** The tests use synthetic in-memory events and a synthetic quote CSV imported into a temporary catalog. Real data depends on what the owner imports (D13-04 governs network sources).

## 9. Honesty statement
- No live execution or network path added: yes. Replay reads catalog files or in-memory events only.
- Invariant 3 holds: a footprint is GENUINE only when every trade carries a provider aggressor side, and a test over all 64 combinations enforces it. Tick-rule sides are marked `estimatedSide = true` with `ESTIMATED_UP_TICK`.
- Missing data stays missing: UNAVAILABLE layers return no value and state the reason.
- Results above are from commands actually run in this container.
