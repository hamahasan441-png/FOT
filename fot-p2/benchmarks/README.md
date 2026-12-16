# Phase 2 chart benchmark raw-results record

**Status: NOT TESTED on device/emulator.**

No Android emulator package, system image, AVD or physical device was available in the Phase 2 build environment (see `../07_CHART_RENDERER_SPIKE_REPORT.md` §2). Therefore no raw benchmark rows exist and no latency, memory or CPU numbers are reported. Do not treat any qualitative/static analysis in the spike report as a measured benchmark.

When a device or emulator is available, run:

```bash
adb install -r spike/chartbench/build/outputs/apk/debug/chartbench-debug.apk
adb shell am start -n com.fot.spike.chartbench/.ChartBenchActivity --ez autorun true
adb logcat -s FOT_CHARTBENCH
# or copy the raw JSONL written by the harness:
adb exec-out run-as com.fot.spike.chartbench cat files/bench_results.jsonl > fot-p2/benchmarks/raw_bench_results.jsonl
```

Expected raw file: one JSON object per line with `candidate`, `bars`, `dataGenMs`, `dataPrepMs`, `renderMs`, `toFirstFrameMs`, `panZoomMs`, `mainThreadCpuMs`, `javaHeapAfterMB`, `processPssAfterMB`, `notes`. Include device model, Android API level, build fingerprint and display refresh rate with the raw file. D13-05 remains UNDECIDED.
