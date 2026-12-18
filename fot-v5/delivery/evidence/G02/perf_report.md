# FOT G02 Performance Report — EMULATOR — NOT ACCEPTANCE

## Environment

| Field | Value |
|---|---|
| type | Android |
| label | EMULATOR — NOT ACCEPTANCE |
| deviceModel | Android SDK built for x86_64 |
| device | emu64x |
| apiLevel | 35 |
| buildType | benchmark |
| osBuildType | userdebug |
| emulator | True |
| compilationMode | run-from-apk |
| cpuCoreCount | 2 |
| memTotalBytes | 2593685504 |
| fingerprint | Android/sdk_phone64_x86_64/emu64x:15/AE3A.240806.019/12368160:userdebug/test-keys |

## Results (schema v1)

| Journey | Metric | Unit | P50 | P90 | P95 | P99 | Samples |
|---|---|---|---:|---:|---:|---:|---:|
| backtest_lab_run | frameDurationCpuMs | ms | 59.3633715 | 78.60160030000002 | 82.54087455000001 | 86.34295250999999 | 110 |
| backtest_lab_run | frameOverrunMs | ms | 59.640840999999995 | 84.14381370000001 | 90.55388450000001 | 101.21433669999998 | 110 |
| backtest_lab_run | frameCount | unitless | 11.0 | 12.1 | 12.55 | 12.91 | 10 |
| warm_start | timeToInitialDisplayMs | ms | 885.5973 | 1460.4158 | 1593.3742 | 1699.7409 | 10 |
| cold_start | timeToInitialDisplayMs | ms | 1738.0428 | 1921.1956 | 2021.8629 | 2102.3968 | 10 |
| terminal_pan_zoom | frameDurationCpuMs | ms | 38.026489 | 80.13159819999998 | 95.27109129999998 | 145.16027842 | 6739 |
| terminal_pan_zoom | frameOverrunMs | ms | 26.16973 | 78.77543599999998 | 106.27935739999995 | 173.4297831 | 6739 |
| terminal_pan_zoom | FotChartDrawCount | unitless | 700.0 | 700.0 | 700.0 | 700.0 | 10 |
| terminal_pan_zoom | FotChartDrawSumMs | ms | 966.2232 | 1181.8942 | 1332.722 | 1453.3842 | 10 |
| terminal_pan_zoom | frameCount | unitless | 673.5 | 678.5 | 680.75 | 682.55 | 10 |
| workspace_switch | frameDurationCpuMs | ms | 108.784958 | 202.78159270000015 | 226.70570349999997 | 300.30507946 | 302 |
| workspace_switch | frameOverrunMs | ms | 140.3926255 | 250.71036930000002 | 302.72104664999995 | 389.26942908 | 302 |
| workspace_switch | frameCount | unitless | 28.5 | 36.2 | 37.1 | 37.82 | 10 |

## Budgets (report-only; reference device class: mid-range phone)

| Scenario | Journey | Metric | Stat | Observed | Threshold | Status |
|---|---|---|---|---:|---:|---|
| chart_pan_zoom_600_bars | terminal_pan_zoom | frameDurationCpuMs | P50 | 38.026489 | 8 | EXCEEDED |
| chart_pan_zoom_600_bars | terminal_pan_zoom | frameDurationCpuMs | P90 | 80.13159819999998 | 12 | EXCEEDED |
| chart_pan_zoom_600_bars | terminal_pan_zoom | frameDurationCpuMs | P99 | 145.16027842 | 20 | EXCEEDED |
| chart_pan_zoom_600_bars | terminal_pan_zoom | frameOverrunMs | P95 | 106.27935739999995 | 0 | EXCEEDED |
| chart_pan_zoom_600_bars | terminal_pan_zoom | jankyFramesPct | value | — | 5 | NOT MEASURED |
| frozen_frames | * | frozenFrames | count | — | 0 | NOT MEASURED |
| footprint_replay_10m | not_measured_by_g02 | frameDurationCpuMs | P90 | — | 12 | NOT MEASURED |
| footprint_replay_10m | not_measured_by_g02 | memoryGrowthPct | value | — | 10 | NOT MEASURED |
| cold_start_to_terminal | cold_start | timeToInitialDisplayMs | P50 | 1738.0428 | 1500 | EXCEEDED |
| cold_start_to_terminal | cold_start | timeToFullDisplayMs | P50 | — | 2500 | NOT MEASURED |
| navigation_between_groups | workspace_switch | timeToFirstContentMs | P50 | — | 300 | NOT MEASURED |
| open_1m_bar_dataset | not_measured_by_g02 | timeToFirstFrameMs | P50 | — | 2000 | NOT MEASURED |
| peak_memory | not_measured_by_g02 | peakPssMb | value | — | 350 | NOT MEASURED |
| import_1m_m1_rows | not_measured_by_g02 | importWallTimeS | value | — | 120 | NOT MEASURED |
| steady_state_draw | not_measured_by_g02 | allocationsPerFrame | count | — | 0 | NOT MEASURED |
| ten_min_replay_report_only | not_measured_by_g02 | batteryDrainPct | value | — | — | REPORT ONLY (no threshold) |
| ten_min_replay_report_only | not_measured_by_g02 | thermalStatus | value | — | — | REPORT ONLY (no threshold) |

## Notes

- Report-only: budget misses are reported and never fail the build.
- Source files: build/tmp/device-bench-runs/backtest/com.fot.benchmark-benchmarkData.json, build/tmp/device-bench-runs/remaining/com.fot.benchmark-benchmarkData.json, build/tmp/device-bench-runs/workspace/com.fot.benchmark-benchmarkData.json
