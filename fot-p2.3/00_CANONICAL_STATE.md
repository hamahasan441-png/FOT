# FOT P2.3 — Canonical State Record

Date: 2026-12-17. Status labels in this document and all P2.3 documents are evidence-based: VERIFIED, IMPLEMENTED, CONFIGURED, CONNECTED, NOT CONFIGURED, NOT TESTED, BLOCKED, ACCEPTED LIMITATION.

## 1. Canonical repository baseline

| Item | Value | Evidence |
|---|---|---|
| Repository | `https://github.com/hamahasan441-png/FOT` | owner-provided repository |
| Target branch | `main` | owner instruction |
| Verified base SHA | `ad678c6ef0246329771e20c169286623e477367a` | local `git log -3` on 2026-12-17: `ad678c6 Merge pull request #7 from hamahasan441-png/audit/p2-2-2-1-final-acceptance` |
| Phase branch | `feat/p2-3-quant-ai-market-data-infrastructure` | created from the verified base SHA; no force-push |
| Prior PR #6 merge | `f5961b8` (`Merge pull request #6 from hamahasan441-png/audit/p2-2-2-final-integration-closure`) | local `git log` at baseline |
| Post-merge main CI after PR #7 | run `49982400577` — success | recorded baseline evidence from the prior delivery record; no new main commit existed at branch start |
| Open PRs at baseline | none for P2.2.x; PR #7 merged | PR #4 (P2.2), #5 (P2.2.1), #6 (P2.2.2 closure) and #7 (P2.2.2.1 acceptance) are merged history |
| P2.2.2.1 delivery | `fot-p2.2.2.1/10_FINAL_ACCEPTANCE_REPORT.md`, `fot-p2.2.2.1/11_DELIVERY_RECORD.md` | inspected and preserved |
| D13 decisions | 20/20 remain UNDECIDED (`fot-p1/registers/decision_register.json`) | verified by `tools/phase22/scan_phase22.py` |

No later `main` commit existed when the branch was created. The base tree was clean before P2.3 work. Historical P1, P2, P2.1, P2.2, P2.2.1, P2.2.2 and P2.2.2.1 files remain in place.

## 2. Source tree and module graph at baseline

- Android app: `:app` (Compose, Robolectric unit/UI tests, Roborazzi screenshots, lint). Existing phases use `:core:designsystem`, `:core:model`, `:core:common`, `:core:network`, `:core:marketdata`, `:core:charts`, `:core:indicators`, `:core:strategy`, `:core:intelligence`, `:core:autonomous`, `:feature:workspace`, `:feature:autonomous` and other feature modules.
- P2.3 adds `:core:p23` (pure Kotlin JVM) and `:services:gateway` (Kotlin/JVM application, JDK HttpServer + OkHttp) to `settings.gradle.kts`. `:feature:autonomous` and `:app` depend on `:core:p23`.
- Standalone service directories: `services/dukascopy_ingestor` (Python stdlib), `services/vectorbt_worker` (Python stdlib mock; optional VectorBT 1.2.2 runtime), `services/bitfinex_adapter` (Go 1.24 module).
- No backend service existed before P2.3. The smallest supported boundary added is the gateway service plus isolated workers/adapters; the Android app stays usable without them.

## 3. Build and runtime constraints

| Component | Version / constraint |
|---|---|
| Java / JDK | 21 local build JDK; Kotlin JVM targets Java 17 |
| Kotlin | 2.2.21; KSP 2.2.21-2.0.5 |
| Android Gradle Plugin | 8.13.2 |
| Android SDK | compile/target platform 36; build-tools 36.0.0 |
| Compose | BOM 2025.12.01 |
| kotlinx.serialization | 1.9.0 |
| OkHttp | 4.12.0 |
| JUnit | 4.13.2 (JVM/Android unit tests); Robolectric 4.16.1 |
| Coroutines | 1.10.2 |
| Python (local) | 3.12.3; services use stdlib first |
| Go (local) | 1.24.6; `go.mod` requires Go 1.24 |

## 4. Baseline limitations (unchanged or carried into P2.3)

- No live market data, no broker execution, no real-money trading and no live trading SDK exist in FOT. This remains true in P2.3.
- External AI was NOT CONFIGURED in P2.2. P2.3 implements the server-side gateway and client contracts, but no live OpenRouter key, live gateway deployment or live model call is configured or verified.
- Dukascopy network historical data and JForex SDK/live access are BLOCKED pending written license/EULA confirmation and authorized credentials. Offline BI5 ingestion is IMPLEMENTED and tested.
- Bitfinex adapter is IMPLEMENTED and mock-tested; live Bitfinex connectivity is NOT CONFIGURED and NOT TESTED.
- VectorBT community edition is optional. Real-mode parity is INCONCLUSIVE; no VectorBT result is trusted for strategy promotion.
- Device/emulator validation and performance benchmarking were not run in this environment (NOT TESTED).
- All 20 D13 decisions remain UNDECIDED. Human review and merge of the P2.3 PR are required.

## 5. P2.3 delivery state

P2.3 is delivered for review on branch `feat/p2-3-quant-ai-market-data-infrastructure` via PR [#8](https://github.com/hamahasan441-png/FOT/pull/8) (open, not merged, auto-merge disabled, no human approval claimed). Initial implementation commit `d23e01c1bee731d6d77d2852647e57dd48333090`; guard-scan placeholder fix commit `474d9e3dd919b633b1fa00ccc09c952147823221`. GitHub CI runs on `474d9e3` succeeded: PR run [49997971104](https://github.com/hamahasan441-png/FOT/actions/runs/49997971104) and push run [49997964020](https://github.com/hamahasan441-png/FOT/actions/runs/49997964020). The initial run failed only on the Phase 2 endpoint guard, which flagged a concrete placeholder URL in `P23Screens.kt`; the placeholder was removed and no runtime endpoint rule changed. Full evidence is in `12_DELIVERY_RECORD.md`.
