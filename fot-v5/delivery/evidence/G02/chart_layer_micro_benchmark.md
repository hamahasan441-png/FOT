# FOT G02 JVM Chart-Layer Micro-Benchmark — JVM — NOT ACCEPTANCE

- **Journey:** chart layer construction at 600 visible bars (`InstitutionalChartLayerBuilder.build`)
- **Warmup / measured iterations:** 30 / 30
- **Layer:** levels=20, footprints=40, markers=8, cvd=0, vwap=600, heatBands=0

## Environment

| Field | Value |
|---|---|
| type | JVM |
| label | JVM — NOT ACCEPTANCE |
| emulator | false |
| deviceModel | — |
| apiLevel | — |
| buildType | JVM |
| javaVersion | 21.0.13.1 |
| javaVendor | Eclipse Adoptium |
| os | Linux 7.0.0-38-generic |
| arch | amd64 |
| availableProcessors | 4 |

## Results (report-only; no threshold enforced)

| Journey | Metric | Unit | P50 | P90 | P95 | P99 | Samples |
|---|---|---|---:|---:|---:|---:|---:|
| chart_layer_build_600_bars | time_ms | ms | 0.3141 | 0.3655 | 0.4071 | 0.4885 | 30 |
| chart_layer_build_600_bars | allocated_bytes | bytes | 95624.0000 | 95624.0000 | 95624.0000 | 95624.0000 | 30 |
| chart_layer_build_600_bars | allocation_count | objects | 2832.0000 | 3093.6000 | 3178.8000 | 3246.9600 | 5 |

## Notes

- JVM measurement only; not device, emulator or release-build performance evidence.
- time_ms and allocated_bytes: in-process per-iteration samples (warmup=30, measured=30); allocated_bytes uses com.sun.management.ThreadMXBean.getThreadAllocatedBytes.
- allocation_count: child JVM with -XX:-UseTLAB, JFR ObjectAllocationInNewTLAB + ObjectAllocationOutsideTLAB event count per layer build (iterations=5).
- Report-only: no timing or allocation threshold is enforced here.
