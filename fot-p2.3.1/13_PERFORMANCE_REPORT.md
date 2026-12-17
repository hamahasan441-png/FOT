# Performance Report

## Measured runtime (actual, JVM, this VM)

Command: `./gradlew :core:p23:test --offline --tests 'com.fot.core.p23.InstitutionalStrategyResearchTest.performanceProbeMeasuresActualRuntimeAndReportsBoundedStructures' --info`

`InstitutionalPerformanceProbe.run(eventCount=20_000, incrementalSteps=300, candleCount=300)` measured on the JVM (not a device/emulator):

| Measurement | Operations | Elapsed | Throughput |
|---|---|---|---|
| Footprint aggregation (20k synthetic events, 2 unknown-side buckets, dupes rejected) | 20,000 events | 144.93 ms | 138,002 events/s |
| Order-flow analytics (per footprint result) | 9 bars | 10.82 ms | 832 bars/s |
| Big Trade adaptive threshold + clustering | 20,000 events | 91.56 ms | 218,431 events/s |
| Incremental profile update + snapshot | 300 steps | 227.59 ms | 1,318 updates/s |

Disclaimer: these are JVM synthetic benchmark numbers; they are NOT Android device frame-time, GPU rendering or live-feed latency evidence.

## Bounded structures and optimizations

- Footprint/event buffers are bounded by bar window and `maxLevelsPerBar`; `TimeSalesFeed` has bounded row buffer (default 2,000) and bounded paused buffer (5,000).
- Big Trade uses a bounded rolling distribution window; trades deduplicated via bounded sets; cluster gap bounded.
- DOM levels bounded by `maxLevels`; heatmap frames/changes/walls bounded; `DomBookTracker` keeps bounded depth.
- Replay step is cached by instrument/timeframe/index/template/revision; chart layer built from the same point-in-time step; `FotChartPane` draws overlays inside the existing canvas with capped visible cells (10 bars × 12 levels genuine; 4 levels approximation), 8 structure markers, 24 markers max and no per-frame full-history engine recomputation when state is unchanged.
- `IncrementalProfileAccumulator` keeps bucket maps bounded and updates incrementally (one bar per step); the 300-step JVM figure reflects repeated snapshot construction in the probe, not on-device frame time.
- Research runs (`runResearchBlocking`) execute off the main thread via `Dispatchers.Default` in the UI; the performance probe in the UI uses smaller counts (4,000 events / 120 steps / 200 candles).

## Not measured

- Android device frame rate, jank, memory RSS, CPU usage, battery and high-frequency live event rates are NOT TESTED (no emulator/device, no live feed).
- Release APK size observed: `app-release-unsigned.apk` 17 MB; debug APK 25 MB (this build only).
