# D14 — Traceability Matrix

| Field | Value |
|---|---|
| Deliverable | D14 — Traceability Matrix |
| Date | 2026-12-15 |
| Canonical machine-readable matrix | `registers/traceability_matrix.csv` |
| Requirements register | `registers/requirements_register.csv` (245 requirements) |
| Cross-check result | **245 / 245 mapped**; **0 unresolved design-section references** at P1 closure (validated mechanically against D01–D15 headings) |

> **Meaning of MAPPED:** The requirement has a named design section, subsystem owner, integration entry (or explicit `None`), test mapping, and roadmap phase. MAPPED means the blueprint addresses it; it does **not** mean software is implemented or tested. Every row maps to a design document; the two D15 references (FND-008 → §15.1, MIE-015 → §15.3) resolve in the D15 completeness review.

## 14.1 Coverage summary

### Status distribution

| Status | Count |
|---|---:|
| ASSUMPTION | 2 |
| BLOCKED | 1 |
| CONFIRMED | 234 |
| EXTERNAL DEPENDENCY | 1 |
| RECOMMENDED | 4 |
| UNDECIDED | 3 |
| **Total** | **245** |

### Primary roadmap phase distribution

Single-phase requirements are counted under their phase. Requirements registered against several phases (ranges or lists) are counted once under “Multi-phase / cross-phase”; the matrix column keeps the registered wording.

| Phase | Requirements |
|---|---:|
| Phase 1 | 15 |
| Phase 2 | 9 |
| Phase 3 | 21 |
| Phase 4 | 16 |
| Phase 5 | 21 |
| Phase 6 | 9 |
| Phase 7 | 28 |
| Phase 8 | 10 |
| Phase 9 | 13 |
| Phase 10 | 19 |
| Phase 11 | 11 |
| Phase 12 | 11 |
| Phase 13 | 13 |
| Phase 14 | 18 |
| Multi-phase / cross-phase | 31 |
| **Total** | **245** |

### Cross-check

| Value | Count |
|---|---:|
| MAPPED | 245 |

### Requirements per subsystem

| Subsystem | Count |
|---|---:|
| AI Cognitive System | 14 |
| Broker Integration System | 10 |
| Chart & Visual Intelligence | 39 |
| Data Architecture | 6 |
| Decision Intelligence Engine | 10 |
| Foundation & Product Scope | 8 |
| Integration Governance | 5 |
| Market Data Engine | 19 |
| Market Intelligence Engine | 15 |
| Memory, Learning & Audit | 12 |
| Platform & Architecture | 13 |
| Quant Research Engine | 13 |
| Risk Intelligence Engine | 12 |
| Security, Reliability & Operations | 15 |
| Signal Provider System | 12 |
| Strategy Intelligence Engine | 10 |
| Testing & Acceptance | 5 |
| Virtual Trading Engine | 15 |
| Workspace & UX | 12 |

### 14.1.1 How to read the mappings

| Column | Meaning |
|---|---|
| Requirement ID | Stable ID in D02/D14 (`FND-001`…). Subsystem prefixes: FND Foundation, MDE Market Data Engine, MIE Market Intelligence Engine, CHT Chart & Visual Intelligence, STR Strategy Intelligence Engine, QRE Quant Research Engine, AIC AI Cognitive System, DIN Decision Intelligence Engine, RSK Risk Intelligence Engine, SIG Signal Provider System, VTE Virtual Trading Engine, BRK Broker Integration System, MLA Memory/Learning/Audit, UXS UX & Product Flows, PLT Platform/Android, SRO Security/Reliability/Operations, INT Integration, TST Testing, DAT Data Architecture. |
| Status | Requirement classification from D02: CONFIRMED, RECOMMENDED, UNDECIDED, ASSUMPTION, EXTERNAL DEPENDENCY, BLOCKED. Undecided items map to D13 decisions; blocked items map to the blockage record. |
| Design section(s) | Deliverable section(s) that address the requirement (D01–D15). `D06 §6.2` refers to the 36 capability entries `CHT-001..CHT-036`; the matching CHT requirement names the exact capability. `D15 §15.1` covers classification discipline and `D15 §15.3` records the blocked user-specific ICT labels. |
| Integration(s) | INT IDs from D08 that support the requirement, or `None` when no external integration is needed. |
| Test(s) | Test category (T-*) and mandatory acceptance scenario (AT-*) IDs from D11. All 25 test categories used by the matrix (including T-SYNC, T-OBS, T-PROD) are defined in D11 §11.2. |
| Roadmap phase | First phase where the requirement is built/tested, as registered. Values can name multiple phases, ranges, or `(blocked)`/`(pending)` notes; the summary groups these under “Multi-phase / cross-phase”. |
| Cross-check | `MAPPED` if a design owner and test exist; unresolved items remain flagged in their status and D13. |

## 14.2 Requirement-to-design-to-test-to-phase matrix

| ID | Requirement (short) | Status | Subsystem | Design section(s) | Integration(s) | Test(s) | Phase | Cross-check |
|---|---|---|---|---|---|---|---|---|
| FND-001 | Product category | CONFIRMED | Foundation & Product Scope | D01 §1.1-1.3; D03 §3.1 | None | T-PROD; AT-19 | Phase 1 | MAPPED |
| FND-002 | Integrated twelve-subsystem scope | CONFIRMED | Foundation & Product Scope | D03 §3.3; D14 §14.2 | None | T-REG; AT-19 | Phases 1-14 | MAPPED |
| FND-003 | No live execution | CONFIRMED | Foundation & Product Scope | D01 §1.3; D05 §5.8; D10 §10.3 | INT-BRK-01..05 | T-SEC; T-PROD; AT-19 | Phases 1, 9, 11, 14 | MAPPED |
| FND-004 | Multi-asset architecture | CONFIRMED | Foundation & Product Scope | D01 §1.2; D03 §3.3; D08 §8.2-8.3 | INT-HIST-01..05; INT-LIVE-01..03 | T-CON; AT-01 | Phases 3, 8 | MAPPED |
| FND-005 | Full lifecycle objective | CONFIRMED | Foundation & Product Scope | D01 §1.2; D05 §5.1-5.9; D07 §7.4 | None | T-REG; AT-19 | Phases 1-13 | MAPPED |
| FND-006 | Android primary platform | CONFIRMED | Foundation & Product Scope | D03 §3.4; D07 §7.4 | None | T-UI; T-PERF | Phases 2, 4 | MAPPED |
| FND-007 | No mandatory in-app login | CONFIRMED | Foundation & Product Scope | D07 §7.4; D10 §10.2 | INT-SEC-01; INT-SEC-02 | T-SEC; AT-17 | Phases 1, 14 | MAPPED |
| FND-008 | Classification discipline | CONFIRMED | Foundation & Product Scope | D02 §2.1; D13 §13.1; D15 §15.1 | None | T-REG | Phase 1 | MAPPED |
| MDE-001 | Historical OHLCV ingestion | CONFIRMED | Market Data Engine | D03 §3.3; D05 §5.1; D08 §8.2 | INT-HIST-01..05 | T-INT; T-DQ; AT-01 | Phase 3 | MAPPED |
| MDE-002 | Live OHLCV ingestion | CONFIRMED | Market Data Engine | D03 §3.3; D08 §8.3 | INT-LIVE-01..03 | T-INT; T-DQ; AT-02 | Phase 3 | MAPPED |
| MDE-003 | Tick data where available | CONFIRMED | Market Data Engine | D05 §5.1; D08 §8.2-8.3 | INT-HIST-01; INT-LIVE-03 | T-DQ; AT-01 | Phase 3 | MAPPED |
| MDE-004 | Bid/Ask data where available | CONFIRMED | Market Data Engine | D05 §5.1; D06 §6.2 | INT-HIST-01; INT-LIVE-01..03 | T-DQ; AT-01 | Phase 3 | MAPPED |
| MDE-005 | Spread tracking | CONFIRMED | Market Data Engine | D05 §5.5; D06 §6.2 | INT-LIVE-01..03 | T-DQ; AT-01; AT-10 | Phase 3 | MAPPED |
| MDE-006 | Multiple timeframes and instruments | CONFIRMED | Market Data Engine | D05 §5.1; D06 §6.2 | INT-HIST-01..05 | T-DQ; AT-01 | Phase 3 | MAPPED |
| MDE-007 | Provider adapter architecture | CONFIRMED | Market Data Engine | D03 §3.8; D08 §8.1 | INT-HIST-01..05; INT-LIVE-01..03 | T-CON; T-INT | Phase 3 | MAPPED |
| MDE-008 | Normalization, UTC, and sessions | CONFIRMED | Market Data Engine | D05 §5.1; D09 §9.5 | None | T-DQ; T-UNIT; AT-01 | Phase 3 | MAPPED |
| MDE-009 | Duplicate, missing-candle, and gap detection | CONFIRMED | Market Data Engine | D05 §5.1; D09 §9.4; D10 §10.6 | None | T-DQ; AT-03 | Phase 3 | MAPPED |
| MDE-010 | Out-of-order handling | CONFIRMED | Market Data Engine | D05 §5.1; D09 §9.4-9.5 | None | T-DQ; T-UNIT; AT-01 | Phase 3 | MAPPED |
| MDE-011 | Reconnection and recovery | CONFIRMED | Market Data Engine | D03 §3.9; D10 §10.6 | INT-LIVE-01..03 | T-REC; AT-02 | Phase 3 | MAPPED |
| MDE-012 | Data provenance record | CONFIRMED | Market Data Engine | D05 §5.1; D09 §9.2-9.4 | INT-HIST-01..05; INT-LIVE-01..03 | T-DQ; T-CON; AT-01 | Phase 3 | MAPPED |
| MDE-013 | No silent feed mixing | CONFIRMED | Market Data Engine | D06 §6.1; D07 §7.4 | None | T-UI; T-DQ; AT-01 | Phase 4 | MAPPED |
| MDE-014 | Data quality scoring and visibility | CONFIRMED | Market Data Engine | D05 §5.1; D06 §6.2; D10 §10.6 | None | T-DQ; T-UI; T-OFF; AT-01; AT-22 | Phases 3, 4 | MAPPED |
| MDE-015 | Persistence, import/export, synchronization | CONFIRMED | Market Data Engine | D09 §9.4-9.6; D08 §8.9 | INT-PRS-01; INT-PRS-02 | T-SYNC; T-REC; AT-24 | Phase 3 | MAPPED |
| MDE-016 | Retention and restart recovery | CONFIRMED | Market Data Engine | D09 §9.6; D10 §10.6 | INT-PRS-01; INT-PRS-02 | T-REC; AT-23; AT-24 | Phase 3 | MAPPED |
| MDE-017 | Dukascopy conditional adapter | EXTERNAL DEPENDENCY | Market Data Engine | D08 §8.2; D13 D13-04 | INT-HIST-01 | T-CON; T-DQ; AT-01 | Phase 3 | MAPPED |
| MDE-018 | Multi-provider live-data research | CONFIRMED | Market Data Engine | D08 §8.3; D13 D13-03 | INT-LIVE-01..03 | T-CON; AT-01 | Phase 3 | MAPPED |
| MIE-001 | Market structure, trend, range | CONFIRMED | Market Intelligence Engine | D05 §5.1-5.2 | None | T-QNT; T-REG | Phase 5 | MAPPED |
| MIE-002 | Volatility analysis | CONFIRMED | Market Intelligence Engine | D05 §5.2 | None | T-QNT | Phase 5 | MAPPED |
| MIE-003 | Liquidity, support/resistance, supply/demand | CONFIRMED | Market Intelligence Engine | D05 §5.1-5.2; D06 §6.2 | None | T-QNT; AT-07 | Phase 5 | MAPPED |
| MIE-004 | Price action and candlestick behavior | CONFIRMED | Market Intelligence Engine | D05 §5.1-5.2 | None | T-QNT | Phase 5 | MAPPED |
| MIE-005 | Session behavior | CONFIRMED | Market Intelligence Engine | D05 §5.2; D09 §9.5 | None | T-QNT; T-DQ | Phase 5 | MAPPED |
| MIE-006 | Multi-timeframe alignment | CONFIRMED | Market Intelligence Engine | D05 §5.2; D05 §5.11 | None | T-BT; AT-21 | Phase 5 | MAPPED |
| MIE-007 | Market regime classification | CONFIRMED | Market Intelligence Engine | D05 §5.2; D05 §5.10 | None | T-QNT; AT-07 | Phase 5 | MAPPED |
| MIE-008 | Cross-asset and macro context | CONFIRMED | Market Intelligence Engine | D05 §5.2; D08 §8.2-8.3 | None | T-QNT; AT-01 | Phase 5 | MAPPED |
| MIE-009 | Volume and order-flow guardrails | CONFIRMED | Market Intelligence Engine | D05 §5.2; D06 §6.2 | None | T-DQ; T-AI; AT-01 | Phase 5 | MAPPED |
| MIE-010 | Regime-conditional method applicability | CONFIRMED | Market Intelligence Engine | D05 §5.2; D04 §4.2 | None | T-QNT; T-ORCH; AT-07 | Phase 5 | MAPPED |
| MIE-011 | Relationship intelligence and configurable ICT/SMC | CONFIRMED | Market Intelligence Engine | D05 §5.1-5.2; D13 D13-14..16 | None | T-QNT; T-REG; AT-07 | Phase 5 | MAPPED |
| MIE-012 | Competing hypotheses | CONFIRMED | Market Intelligence Engine | D04 §4.4; D05 §5.4 | INT-AI-01..06 | T-ORCH; T-AI; AT-07 | Phase 7 | MAPPED |
| MIE-013 | No forced trade | CONFIRMED | Market Intelligence Engine | D04 §4.3-4.5; D05 §5.4 | None | T-ORCH; AT-07 | Phase 7 | MAPPED |
| MIE-014 | Drift and structural-change detection | CONFIRMED | Market Intelligence Engine | D05 §5.10; D04 §4.9 | None | T-QNT; T-REG; AT-25 | Phases 5, 13 | MAPPED |
| MIE-015 | User-specific ICT labels blocked | BLOCKED | Market Intelligence Engine | D13 D13-15, D13-16; D15 §15.3 | None | T-REG | Phase 5 (blocked) | MAPPED |
| CHT-001 | Candlesticks / OHLC | CONFIRMED | Chart & Visual Intelligence | D06 §6.2 | None | T-UI; T-DQ; AT-01 | Phase 4 | MAPPED |
| CHT-002 | Tick & Bid/Ask | CONFIRMED | Chart & Visual Intelligence | D06 §6.2 | INT-HIST-01; INT-LIVE-01..03 | T-UI; T-DQ; AT-01 | Phase 4 | MAPPED |
| CHT-003 | Multi-Asset Data | CONFIRMED | Chart & Visual Intelligence | D06 §6.2 | None | T-UI; T-CON | Phase 4 | MAPPED |
| CHT-004 | Market Sessions & Calendar | CONFIRMED | Chart & Visual Intelligence | D06 §6.2 | None | T-UI; T-DQ | Phase 4 | MAPPED |
| CHT-005 | Data Quality Overlay | CONFIRMED | Chart & Visual Intelligence | D06 §6.2 | None | T-UI; T-OFF; AT-01; AT-22 | Phase 4 | MAPPED |
| CHT-006 | Corporate Actions / Futures Rolls | CONFIRMED | Chart & Visual Intelligence | D06 §6.2; D09 §9.2 | None | T-DQ; T-BT; AT-01 | Phase 4 | MAPPED |
| CHT-007 | Indicators & Custom Formulas | CONFIRMED | Chart & Visual Intelligence | D06 §6.2; D13 D13-10 | None | T-QNT; T-UNIT; T-REG | Phase 4 | MAPPED |
| CHT-008 | Trendlines & Channels | CONFIRMED | Chart & Visual Intelligence | D06 §6.2 | None | T-UI; T-REC; T-SYNC | Phase 4 | MAPPED |
| CHT-009 | Fibonacci Tools | CONFIRMED | Chart & Visual Intelligence | D06 §6.2 | None | T-UI; T-UNIT | Phase 4 | MAPPED |
| CHT-010 | Support / Resistance | CONFIRMED | Chart & Visual Intelligence | D06 §6.2 | None | T-QNT; T-UI; AT-07 | Phase 5 | MAPPED |
| CHT-011 | Pattern Recognition | CONFIRMED | Chart & Visual Intelligence | D06 §6.2 | None | T-QNT; AT-07 | Phase 5 | MAPPED |
| CHT-012 | ICT / SMC | CONFIRMED | Chart & Visual Intelligence | D06 §6.2; D13 D13-14..16 | None | T-QNT; T-REG; AT-07 | Phase 5 | MAPPED |
| CHT-013 | Liquidity & Order Flow | CONFIRMED | Chart & Visual Intelligence | D06 §6.2 | INT-LIVE-03 | T-DQ; T-UI; AT-01 | Phase 5 | MAPPED |
| CHT-014 | Market / Volume Profile | CONFIRMED | Chart & Visual Intelligence | D06 §6.2 | None | T-QNT; T-DQ; AT-01 | Phase 5 | MAPPED |
| CHT-015 | Auction Market Theory | CONFIRMED | Chart & Visual Intelligence | D06 §6.2; D05 §5.1 | None | T-QNT; T-REG | Phase 5 | MAPPED |
| CHT-016 | Volatility & Statistics | CONFIRMED | Chart & Visual Intelligence | D06 §6.2 | None | T-QNT; T-UI | Phase 5 | MAPPED |
| CHT-017 | Cross-Asset Analysis | CONFIRMED | Chart & Visual Intelligence | D06 §6.2 | None | T-QNT; T-UI | Phase 5 | MAPPED |
| CHT-018 | Market Microstructure | CONFIRMED | Chart & Visual Intelligence | D06 §6.2 | INT-HIST-01; INT-LIVE-01..03 | T-DQ; T-UI | Phase 5 | MAPPED |
| CHT-019 | AI Chart Analysis | CONFIRMED | Chart & Visual Intelligence | D06 §6.2; D04 §4.1 | INT-AI-01..06 | T-AI; T-UI; AT-08 | Phase 7 | MAPPED |
| CHT-020 | Scenario Comparison | CONFIRMED | Chart & Visual Intelligence | D06 §6.2; D04 §4.4 | INT-AI-01..06 | T-UI; T-ORCH; AT-07 | Phase 7 | MAPPED |
| CHT-021 | Evidence & Invalidation | CONFIRMED | Chart & Visual Intelligence | D06 §6.2; D05 §5.4 | None | T-UI; T-REG | Phase 7 | MAPPED |
| CHT-022 | Strategy Overlays | CONFIRMED | Chart & Visual Intelligence | D06 §6.2 | None | T-UI; T-REG; AT-25 | Phase 6 | MAPPED |
| CHT-023 | Backtest Visualization | CONFIRMED | Chart & Visual Intelligence | D06 §6.2; D11 §11.2 | None | T-BT; T-UI; AT-21 | Phase 12 | MAPPED |
| CHT-024 | Decision Replay | CONFIRMED | Chart & Visual Intelligence | D06 §6.2; D05 §5.12; D10 §10.6 | None | T-BT; T-UI; AT-20; AT-21 | Phase 13 | MAPPED |
| CHT-025 | Orders & Fills | CONFIRMED | Chart & Visual Intelligence | D06 §6.2; D05 §5.7 | None | T-VO; T-UI; AT-11 | Phase 10 | MAPPED |
| CHT-026 | Entry / SL / TP | CONFIRMED | Chart & Visual Intelligence | D06 §6.2 | None | T-UI; T-VO; AT-12; AT-13; AT-14 | Phase 9 | MAPPED |
| CHT-027 | Slippage & Costs | CONFIRMED | Chart & Visual Intelligence | D06 §6.2; D05 §5.7 | None | T-VO; T-QNT; AT-11 | Phase 10 | MAPPED |
| CHT-028 | Position Sizing | CONFIRMED | Chart & Visual Intelligence | D06 §6.2; D05 §5.5 | None | T-QNT; T-UI; AT-10 | Phase 9 | MAPPED |
| CHT-029 | Portfolio Exposure | CONFIRMED | Chart & Visual Intelligence | D06 §6.2; D05 §5.5 | None | T-UI; T-VO; AT-10 | Phase 10 | MAPPED |
| CHT-030 | Risk Heatmap | CONFIRMED | Chart & Visual Intelligence | D06 §6.2 | None | T-UI; T-VO; AT-10 | Phase 9 | MAPPED |
| CHT-031 | Multi-Chart Layouts | CONFIRMED | Chart & Visual Intelligence | D06 §6.2; D07 §7.4 | None | T-UI; T-PERF | Phase 4 | MAPPED |
| CHT-032 | Drawing Persistence | CONFIRMED | Chart & Visual Intelligence | D06 §6.2; D09 §9.6 | INT-PRS-01; INT-PRS-02 | T-SYNC; T-REC; AT-22; AT-24 | Phase 4 | MAPPED |
| CHT-033 | Replay & Historical Archive | CONFIRMED | Chart & Visual Intelligence | D06 §6.2; D05 §5.12 | None | T-BT; T-REG; AT-04; AT-20 | Phase 13 | MAPPED |
| CHT-034 | Offline Mode & Sync | CONFIRMED | Chart & Visual Intelligence | D06 §6.2; D10 §10.7 | INT-PRS-01 | T-OFF; AT-22 | Phase 14 | MAPPED |
| CHT-035 | Export / Backup | CONFIRMED | Chart & Visual Intelligence | D06 §6.2; D09 §9.6 | INT-PRS-02 | T-SYNC; T-SEC; AT-24 | Phase 14 | MAPPED |
| CHT-036 | Audit & Version History | CONFIRMED | Chart & Visual Intelligence | D06 §6.2; D09 §9.4 | None | T-REG; T-UI; AT-25 | Phase 14 | MAPPED |
| CHT-037 | Structured data is truth | CONFIRMED | Chart & Visual Intelligence | D06 §6.1; D04 §4.1 | INT-AI-01..06 | T-AI; T-UI; AT-08 | Phase 7 | MAPPED |
| CHT-038 | Renderer neutrality for truth rules | CONFIRMED | Chart & Visual Intelligence | D06 §6.1; D03 §3.7 | None | T-CON; T-UI | Phase 4 | MAPPED |
| STR-001 | Modular strategy framework | CONFIRMED | Strategy Intelligence Engine | D05 §5.3; D09 §9.2 | None | T-UNIT; T-REG; AT-25 | Phase 6 | MAPPED |
| STR-002 | Applicability and regime fit | CONFIRMED | Strategy Intelligence Engine | D05 §5.3 | None | T-QNT; AT-07; AT-25 | Phase 6 | MAPPED |
| STR-003 | Explain selection/rejection/disable | CONFIRMED | Strategy Intelligence Engine | D05 §5.3; D04 §4.2 | None | T-ORCH; T-UI; AT-07 | Phase 6 | MAPPED |
| STR-004 | Candidate comparison and performance | CONFIRMED | Strategy Intelligence Engine | D05 §5.3; D05 §5.11 | None | T-BT; T-QNT | Phases 6, 12 | MAPPED |
| STR-005 | Deterioration and reliability tracking | CONFIRMED | Strategy Intelligence Engine | D05 §5.3; D05 §5.10 | None | T-REG; AT-25 | Phase 6 | MAPPED |
| STR-006 | Conflict detection | CONFIRMED | Strategy Intelligence Engine | D05 §5.3-5.4; D04 §4.5 | None | T-ORCH; AT-07 | Phase 6 | MAPPED |
| STR-007 | Production vs candidate versions | CONFIRMED | Strategy Intelligence Engine | D05 §5.3, §5.9; D13 | None | T-REG; AT-25 | Phase 6 | MAPPED |
| STR-008 | Strategy families | CONFIRMED | Strategy Intelligence Engine | D05 §5.3 | None | T-QNT; T-REG | Phase 6 | MAPPED |
| STR-009 | Controlled evolution lifecycle | CONFIRMED | Strategy Intelligence Engine | D05 §5.9; D12 | None | T-BT; T-REG; AT-25 | Phases 6, 12, 13 | MAPPED |
| STR-010 | No unreviewed production changes | CONFIRMED | Strategy Intelligence Engine | D05 §5.9; D04 §4.2 | None | T-ORCH; T-SEC; AT-19; AT-25 | Phase 6 | MAPPED |
| QRE-001 | Independent research environment | CONFIRMED | Quant Research Engine | D03 §3.6; D05 §5.11 | None | T-BT; T-QNT | Phase 12 | MAPPED |
| QRE-002 | Event-driven simulation | CONFIRMED | Quant Research Engine | D05 §5.11 | None | T-BT; AT-21 | Phase 12 | MAPPED |
| QRE-003 | Walk-forward and out-of-sample testing | CONFIRMED | Quant Research Engine | D05 §5.11 | None | T-BT; AT-21 | Phase 12 | MAPPED |
| QRE-004 | Sensitivity, Monte Carlo, statistics | CONFIRMED | Quant Research Engine | D05 §5.11 | None | T-QNT; T-BT | Phase 12 | MAPPED |
| QRE-005 | Core performance analytics | CONFIRMED | Quant Research Engine | D05 §5.11 | None | T-QNT; T-BT | Phase 12 | MAPPED |
| QRE-006 | Segment comparison | CONFIRMED | Quant Research Engine | D05 §5.11 | None | T-QNT; T-BT | Phase 12 | MAPPED |
| QRE-007 | Transaction cost modelling | CONFIRMED | Quant Research Engine | D05 §5.7, §5.11 | None | T-BT; T-VO; AT-11 | Phases 10, 12 | MAPPED |
| QRE-008 | Realistic fill and risk controls | CONFIRMED | Quant Research Engine | D05 §5.7, §5.11 | None | T-BT; T-VO; AT-15 | Phases 10, 12 | MAPPED |
| QRE-009 | Look-ahead and leakage prevention | CONFIRMED | Quant Research Engine | D05 §5.11; D10 §10.6 | None | T-BT; AT-21 | Phase 12 | MAPPED |
| QRE-010 | Survivorship bias handling | CONFIRMED | Quant Research Engine | D05 §5.11; D09 §9.4 | None | T-BT; T-DQ | Phase 12 | MAPPED |
| QRE-011 | No repainting or timestamp misalignment | CONFIRMED | Quant Research Engine | D05 §5.11; D06 §6.1 | None | T-BT; T-REG; AT-21 | Phase 12 | MAPPED |
| QRE-012 | Overfitting controls | CONFIRMED | Quant Research Engine | D05 §5.11; D05 §5.9 | None | T-BT; AT-25 | Phase 12 | MAPPED |
| QRE-013 | Known-at decision verification | CONFIRMED | Quant Research Engine | D05 §5.11-5.12; D09 §9.5 | None | T-BT; T-REG; AT-20; AT-21 | Phases 12, 13 | MAPPED |
| AIC-001 | Coordinated multi-agent architecture | CONFIRMED | AI Cognitive System | D04 §4.1-4.3; D03 §3.3 | INT-AI-01..06 | T-ORCH; T-AI; AT-07 | Phase 7 | MAPPED |
| AIC-002 | Fourteen agent roles defined | CONFIRMED | AI Cognitive System | D04 §4.2 | None | T-ORCH; T-REG | Phase 7 | MAPPED |
| AIC-003 | Responsibility placement | CONFIRMED | AI Cognitive System | D04 §4.1-4.2 | INT-AI-01..06 | T-ORCH; T-AI; T-PERF | Phase 7 | MAPPED |
| AIC-004 | No redundant agents | CONFIRMED | AI Cognitive System | D04 §4.2, §4.9 | None | T-ORCH; T-PERF | Phase 7 | MAPPED |
| AIC-005 | Model router | CONFIRMED | AI Cognitive System | D04 §4.6; D08 §8.5 | INT-AI-01..06 | T-ORCH; T-AI; T-PERF | Phase 7 | MAPPED |
| AIC-006 | Task classes | CONFIRMED | AI Cognitive System | D04 §4.6 | None | T-AI; T-ORCH | Phase 7 | MAPPED |
| AIC-007 | Local-first and selective escalation | CONFIRMED | AI Cognitive System | D04 §4.6, §4.8; D03 §3.4 | INT-AI-06 | T-ORCH; T-PERF; AT-08 | Phase 7 | MAPPED |
| AIC-008 | Cost and rate control | CONFIRMED | AI Cognitive System | D04 §4.8; D10 §10.6 | INT-AI-01..05 | T-AI; T-PERF; AT-08 | Phase 7 | MAPPED |
| AIC-009 | No fabricated answers on provider failure | CONFIRMED | AI Cognitive System | D04 §4.7, §4.10; D10 §10.6 | INT-AI-01..06 | T-AI; AT-08; AT-09 | Phase 7 | MAPPED |
| AIC-010 | Structured output contracts | CONFIRMED | AI Cognitive System | D04 §4.7; D04 §4.2 | INT-AI-01..06 | T-AI; T-CON; AT-09 | Phase 7 | MAPPED |
| AIC-011 | Chart-image AI is supplementary | CONFIRMED | AI Cognitive System | D04 §4.1; D06 §6.1 | INT-AI-01..06 | T-AI; AT-08 | Phase 7 | MAPPED |
| AIC-012 | Self-questioning and adversarial review | CONFIRMED | AI Cognitive System | D04 §4.5; D05 §5.4 | INT-AI-01..06 | T-ORCH; T-AI; AT-07 | Phase 7 | MAPPED |
| AIC-013 | AI provider and model diversity | CONFIRMED | AI Cognitive System | D04 §4.6; D08 §8.5 | INT-AI-01..06 | T-CON; T-AI; AT-08 | Phase 7 | MAPPED |
| AIC-014 | Risk Intelligence is deterministic | CONFIRMED | AI Cognitive System | D04 §4.2; D05 §5.5 | None | T-VO; AT-10 | Phase 7 | MAPPED |
| DIN-001 | Structured outcomes | CONFIRMED | Decision Intelligence Engine | D04 §4.3; D05 §5.4 | None | T-ORCH; T-UNIT; AT-07 | Phase 7 | MAPPED |
| DIN-002 | Complete decision payload | CONFIRMED | Decision Intelligence Engine | D05 §5.4; D05 §5.5.5; D09 §9.2 | None | T-CON; T-ORCH; T-UI | Phases 7, 9 | MAPPED |
| DIN-003 | Separate confidence components | CONFIRMED | Decision Intelligence Engine | D05 §5.4; D07 §7.5 | None | T-UNIT; T-UI; AT-07 | Phase 7 | MAPPED |
| DIN-004 | Probability calibration rule | CONFIRMED | Decision Intelligence Engine | D05 §5.4; D05 §5.11 | None | T-QNT; T-UI; AT-07 | Phases 7, 12 | MAPPED |
| DIN-005 | Deterministic decision policy | CONFIRMED | Decision Intelligence Engine | D04 §4.3; D05 §5.4 | INT-AI-01..06 | T-ORCH; T-REG; AT-07 | Phase 7 | MAPPED |
| DIN-006 | Decision versioning | CONFIRMED | Decision Intelligence Engine | D05 §5.12; D09 §9.4 | None | T-REG; AT-20; AT-26 | Phase 13 | MAPPED |
| DIN-007 | Binding risk veto | CONFIRMED | Decision Intelligence Engine | D04 §4.3; D05 §5.5 | None | T-VO; AT-10 | Phases 7, 9 | MAPPED |
| DIN-008 | No forced trade on conflict | CONFIRMED | Decision Intelligence Engine | D04 §4.3-4.5; D05 §5.4 | None | T-ORCH; AT-07 | Phase 7 | MAPPED |
| DIN-009 | Decision explanation | CONFIRMED | Decision Intelligence Engine | D04 §4.5; D05 §5.4 | INT-AI-01..06 | T-UI; T-ORCH; AT-07 | Phase 7 | MAPPED |
| DIN-010 | Insufficient data cannot become ENTER | CONFIRMED | Decision Intelligence Engine | D05 §5.4; D05 §5.5 | None | T-DQ; T-ORCH; AT-01 | Phase 7 | MAPPED |
| RSK-001 | Deterministic independent risk engine | CONFIRMED | Risk Intelligence Engine | D05 §5.5; D04 §4.2 | None | T-UNIT; T-VO; AT-10 | Phase 9 | MAPPED |
| RSK-002 | Per-trade, daily-loss, drawdown limits | CONFIRMED | Risk Intelligence Engine | D05 §5.5 | None | T-VO; AT-10 | Phase 9 | MAPPED |
| RSK-003 | Portfolio and correlated exposure | CONFIRMED | Risk Intelligence Engine | D05 §5.5 | None | T-VO; AT-10 | Phase 9 | MAPPED |
| RSK-004 | Sizing, stop, and reward/risk checks | CONFIRMED | Risk Intelligence Engine | D05 §5.5; D05 §5.7 | None | T-UNIT; T-VO; AT-10 | Phase 9 | MAPPED |
| RSK-005 | Spread, freshness, duplicate checks | CONFIRMED | Risk Intelligence Engine | D05 §5.5, §5.7 | None | T-VO; AT-10; AT-16 | Phase 9 | MAPPED |
| RSK-006 | Trading conditions, sessions, news, account limits | CONFIRMED | Risk Intelligence Engine | D05 §5.5; D08 §8.2 | None | T-VO; AT-10 | Phase 9 | MAPPED |
| RSK-007 | Four-state risk outcome | CONFIRMED | Risk Intelligence Engine | D05 §5.5; D07 §7.5 | None | T-UNIT; T-VO; AT-10 | Phase 9 | MAPPED |
| RSK-008 | Veto authority | CONFIRMED | Risk Intelligence Engine | D05 §5.5-5.6; D07 §7.5 | None | T-VO; T-UI; AT-10 | Phase 9 | MAPPED |
| RSK-009 | Risk policy versioning and audit | CONFIRMED | Risk Intelligence Engine | D05 §5.5; D09 §9.4 | None | T-REG; T-VO; AT-10 | Phase 9 | MAPPED |
| RSK-010 | Two-gate risk flow | CONFIRMED | Risk Intelligence Engine | D05 §5.5-5.7 | None | T-VO; AT-10; AT-11 | Phases 9, 10 | MAPPED |
| RSK-011 | Simulated-trading kill switch | CONFIRMED | Risk Intelligence Engine | D10 §10.8; D07 §7.5 | None | T-OBS; T-VO; AT-10 | Phase 14 | MAPPED |
| RSK-012 | WARNING handling policy | CONFIRMED | Risk Intelligence Engine | D05 §5.5-5.6; D13 D13-20 | None | T-VO; T-UI; AT-10 | Phase 9 | MAPPED |
| SIG-001 | Signal lifecycle | CONFIRMED | Signal Provider System | D05 §5.6; D06 §6.2 | None | T-VO; T-REG; AT-04..AT-06 | Phase 8 | MAPPED |
| SIG-002 | Signal statuses | CONFIRMED | Signal Provider System | D05 §5.6; D09 §9.2 | None | T-UNIT; T-VO; AT-05; AT-06 | Phase 8 | MAPPED |
| SIG-003 | Preliminary vs confirmed vs expired vs invalidated | CONFIRMED | Signal Provider System | D05 §5.6; D07 §7.5 | None | T-UNIT; T-VO; AT-05; AT-06 | Phase 8 | MAPPED |
| SIG-004 | Immutable publication and amendments | CONFIRMED | Signal Provider System | D05 §5.6; D09 §9.4 | None | T-REG; AT-04; AT-05 | Phase 8 | MAPPED |
| SIG-005 | Immutable reproducible history | CONFIRMED | Signal Provider System | D05 §5.6, §5.12; D09 §9.2 | None | T-REG; T-BT; AT-04 | Phases 8, 13 | MAPPED |
| SIG-006 | Original chart location persistence | CONFIRMED | Signal Provider System | D05 §5.6; D06 §6.2 | None | T-UI; T-REC; AT-04 | Phase 8 | MAPPED |
| SIG-007 | No recalculation over old signals | CONFIRMED | Signal Provider System | D05 §5.6; D05 §5.9 | None | T-REG; AT-04; AT-25 | Phase 8 | MAPPED |
| SIG-008 | Duplicate signal prevention | CONFIRMED | Signal Provider System | D05 §5.6; D10 §10.6 | None | T-VO; AT-16 | Phase 8 | MAPPED |
| SIG-009 | Expiration and invalidation rules | CONFIRMED | Signal Provider System | D05 §5.6 | None | T-UNIT; T-VO; AT-05; AT-06 | Phase 8 | MAPPED |
| SIG-010 | Signal performance and replay | CONFIRMED | Signal Provider System | D05 §5.6, §5.12 | None | T-BT; T-UI; AT-20 | Phases 8, 13 | MAPPED |
| SIG-011 | Signal notifications and filtering | CONFIRMED | Signal Provider System | D05 §5.6; D08 §8.8 | INT-NOT-01; INT-NOT-02 | T-INT; T-UI; AT-05 | Phase 8 | MAPPED |
| SIG-012 | Subscriptions/delivery channels | UNDECIDED | Signal Provider System | D13 D13-12; D08 §8.8 | INT-NOT-01; INT-NOT-02 | T-UI | Phase 8 | MAPPED |
| VTE-001 | Mandatory local virtual engine | CONFIRMED | Virtual Trading Engine | D05 §5.5.5; D05 §5.7-5.8; D03 §3.3 | None | T-VO; AT-11; AT-18 | Phase 10 | MAPPED |
| VTE-002 | Order types | CONFIRMED | Virtual Trading Engine | D05 §5.7 | None | T-VO; AT-11; AT-12 | Phase 10 | MAPPED |
| VTE-003 | Brackets, exits, and adjustments | CONFIRMED | Virtual Trading Engine | D05 §5.7 | None | T-VO; AT-12..AT-14 | Phase 10 | MAPPED |
| VTE-004 | Partial fills and costs | CONFIRMED | Virtual Trading Engine | D05 §5.7; D08 §8.2 | None | T-VO; AT-11; AT-12 | Phase 10 | MAPPED |
| VTE-005 | Order state machine | CONFIRMED | Virtual Trading Engine | D05 §5.7; D03 §3.8 | None | T-UNIT; T-VO; AT-11 | Phase 10 | MAPPED |
| VTE-006 | Declared price source and fill model | CONFIRMED | Virtual Trading Engine | D05 §5.7; D09 §9.4 | None | T-VO; T-REG; AT-11; AT-15 | Phase 10 | MAPPED |
| VTE-007 | Ambiguous intrabar handling | CONFIRMED | Virtual Trading Engine | D05 §5.7; D11 §11.3 | None | T-VO; AT-15 | Phase 10 | MAPPED |
| VTE-008 | Simulated vs broker labels | CONFIRMED | Virtual Trading Engine | D05 §5.7-5.8; D09 §9.2 | None | T-VO; T-UI; AT-18 | Phase 10 | MAPPED |
| VTE-009 | Virtual account model | CONFIRMED | Virtual Trading Engine | D05 §5.7; D13 D13-19 | None | T-VO; T-REG | Phase 10 | MAPPED |
| VTE-010 | Idempotent virtual orders | CONFIRMED | Virtual Trading Engine | D05 §5.7; D10 §10.6 | None | T-VO; AT-16 | Phase 10 | MAPPED |
| VTE-011 | Position management and pending expiry | CONFIRMED | Virtual Trading Engine | D05 §5.7 | None | T-VO; AT-12..AT-14 | Phase 10 | MAPPED |
| VTE-012 | Trade history and ledger | CONFIRMED | Virtual Trading Engine | D05 §5.7; D09 §9.2 | None | T-VO; T-QNT; AT-11 | Phase 10 | MAPPED |
| VTE-013 | Deterministic replayability | CONFIRMED | Virtual Trading Engine | D05 §5.7; D09 §9.4 | None | T-VO; T-REG; AT-20 | Phase 10 | MAPPED |
| VTE-014 | Offline queue revalidation | CONFIRMED | Virtual Trading Engine | D05 §5.7; D10 §10.7 | None | T-OFF; T-VO; AT-22 | Phase 10 | MAPPED |
| VTE-015 | Initial paper-account parameters | UNDECIDED | Virtual Trading Engine | D13 D13-19, D13-20 | None | T-VO | Phase 10 (pending) | MAPPED |
| BRK-001 | Provider-neutral adapter architecture | CONFIRMED | Broker Integration System | D03 §3.8; D08 §8.4; D09 §9.2 | INT-BRK-01..05 | T-BRK; T-CON | Phase 11 | MAPPED |
| BRK-002 | Three integration modes kept distinct | CONFIRMED | Broker Integration System | D05 §5.8; D07 §7.5; D10 §10.3 | INT-BRK-01..05 | T-BRK; AT-17; AT-18 | Phase 11 | MAPPED |
| BRK-003 | Declared broker capabilities | CONFIRMED | Broker Integration System | D08 §8.4; D09 §9.2 | INT-BRK-01..05 | T-CON; T-BRK; AT-17 | Phase 11 | MAPPED |
| BRK-004 | Read-only enforcement | CONFIRMED | Broker Integration System | D05 §5.8; D10 §10.3 | INT-BRK-01..05 | T-SEC; T-BRK; AT-17 | Phase 11 | MAPPED |
| BRK-005 | Demo isolation and labels | CONFIRMED | Broker Integration System | D05 §5.8; D10 §10.3 | INT-BRK-01..05 | T-SEC; T-BRK; AT-18; AT-19 | Phase 11 | MAPPED |
| BRK-006 | Configurable activation policy; modes undecided | CONFIRMED | Broker Integration System | D05 §5.8; D13 D13-01, D13-02 | INT-BRK-01..05 | T-BRK; AT-17; AT-18 | Phase 11 | MAPPED |
| BRK-007 | No live broker endpoints or credentials | CONFIRMED | Broker Integration System | D05 §5.8; D10 §10.3; D08 §8.4 | INT-BRK-01..05 | T-SEC; AT-19 | Phases 1, 11, 14 | MAPPED |
| BRK-008 | Connection and rate-limit handling | CONFIRMED | Broker Integration System | D08 §8.4; D10 §10.6 | INT-BRK-01..05 | T-BRK; T-REC | Phase 11 | MAPPED |
| BRK-009 | Commercial data and display rights gate | CONFIRMED | Broker Integration System | D08 §8.2-8.4; D13 D13-03, D13-04 | INT-BRK-01..05 | T-CON; AT-17 | Phase 11 | MAPPED |
| BRK-010 | Backend-mediated broker secrets | CONFIRMED | Broker Integration System | D10 §10.2; D03 §3.5 | INT-BRK-01..05; INT-SEC-01 | T-SEC; AT-17 | Phase 11 | MAPPED |
| MLA-001 | Persistent memory scope | CONFIRMED | Memory, Learning & Audit | D03 §3.3; D05 §5.9; D09 §9.2 | INT-PRS-02 | T-SYNC; T-REG; AT-24 | Phase 13 | MAPPED |
| MLA-002 | Episodic, semantic, strategy memory | CONFIRMED | Memory, Learning & Audit | D05 §5.9; D09 §9.2 | None | T-UNIT; T-REG | Phase 13 | MAPPED |
| MLA-003 | Decision quality separate from outcome | CONFIRMED | Memory, Learning & Audit | D05 §5.9; D09 §9.2 | None | T-UNIT; T-ORCH; AT-04 | Phase 13 | MAPPED |
| MLA-004 | Process-based learning | CONFIRMED | Memory, Learning & Audit | D05 §5.9; D04 §4.2 | None | T-QNT; T-REG | Phase 13 | MAPPED |
| MLA-005 | No historical rewriting | CONFIRMED | Memory, Learning & Audit | D05 §5.9; D09 §9.4; D10 §10.6 | None | T-REG; T-SEC; AT-04; AT-20 | Phase 13 | MAPPED |
| MLA-006 | AI traceability | CONFIRMED | Memory, Learning & Audit | D04 §4.7; D09 §9.2 | INT-AI-01..06 | T-AI; T-REG; AT-26 | Phase 7 | MAPPED |
| MLA-007 | Semantic memory promotion gate | CONFIRMED | Memory, Learning & Audit | D05 §5.9; D04 §4.9 | None | T-QNT; T-REG | Phase 13 | MAPPED |
| MLA-008 | Strategy memory and rollback | CONFIRMED | Memory, Learning & Audit | D05 §5.9; D09 §9.2 | None | T-REG; AT-25 | Phase 13 | MAPPED |
| MLA-009 | User adjustment history | CONFIRMED | Memory, Learning & Audit | D05 §5.9; D09 §9.2 | None | T-SYNC; T-REG | Phase 13 | MAPPED |
| MLA-010 | Performance and experiment history | CONFIRMED | Memory, Learning & Audit | D05 §5.9, §5.11; D09 §9.2 | None | T-BT; T-REG | Phase 13 | MAPPED |
| MLA-011 | Tamper-evident audit log | CONFIRMED | Memory, Learning & Audit | D10 §10.6; D09 §9.4 | None | T-SEC; T-REG; AT-20 | Phase 13 | MAPPED |
| MLA-012 | Memory governance and deletion | CONFIRMED | Memory, Learning & Audit | D09 §9.6; D10 §10.9 | None | T-SEC; T-SYNC | Phase 14 | MAPPED |
| UXS-001 | Full trading workspace chain | CONFIRMED | Workspace & UX | D07 §7.4; D05 §5.1-5.9 | None | T-UI; AT-07; AT-11 | Phase 4 | MAPPED |
| UXS-002 | Six workspace regions | CONFIRMED | Workspace & UX | D07 §7.4 | None | T-UI; T-PERF | Phase 4 | MAPPED |
| UXS-003 | Phone layout specified | CONFIRMED | Workspace & UX | D07 §7.4; D07 §7.5 | None | T-UI; T-OFF | Phase 2 | MAPPED |
| UXS-004 | Larger-screen layout specified | CONFIRMED | Workspace & UX | D07 §7.4 | None | T-UI; T-PERF | Phase 2 | MAPPED |
| UXS-005 | 25 screen specifications | CONFIRMED | Workspace & UX | D07 §7.5 | None | T-UI; T-OFF | Phase 2 | MAPPED |
| UXS-006 | Design system components | CONFIRMED | Workspace & UX | D07 §7.2; D07 §7.6 | None | T-UI; T-REG | Phase 2 | MAPPED |
| UXS-007 | Visual identity and accessibility | CONFIRMED | Workspace & UX | D07 §7.1, §7.6 | None | T-UI; T-SEC | Phase 2 | MAPPED |
| UXS-008 | Actual visual and diagram artifacts | CONFIRMED | Workspace & UX | D07 §7.7; D07 §7.4; design artifact | None | T-REG; T-UI | Phase 1-2 | MAPPED |
| UXS-009 | Screen state coverage | CONFIRMED | Workspace & UX | D07 §7.5-7.6; D10 §10.7 | None | T-UI; T-OFF; AT-22 | Phase 2 | MAPPED |
| UXS-010 | Human review gate | CONFIRMED | Workspace & UX | D07 §7.4-7.5; D05 §5.5.5; D05 §5.7 | None | T-UI; T-VO; AT-11; AT-18 | Phase 10 | MAPPED |
| UXS-011 | Accessible interaction | CONFIRMED | Workspace & UX | D07 §7.6; D06 §6.4 | None | T-UI; T-SEC | Phase 2 | MAPPED |
| UXS-012 | No implied broker protection | CONFIRMED | Workspace & UX | D07 §7.4-7.6; D05 §5.8 | None | T-UI; AT-18; AT-19 | Phase 4 | MAPPED |
| PLT-001 | Android baseline evaluation | CONFIRMED | Platform & Architecture | D03 §3.4; D08 §8.9 | INT-PRS-01 | T-PERF; T-UI; T-OFF | Phase 2 | MAPPED |
| PLT-002 | Backend responsibility split | CONFIRMED | Platform & Architecture | D03 §3.5; D03 §3.10 | None | T-PERF; T-SEC | Phase 1 | MAPPED |
| PLT-003 | Quant engine architecture | CONFIRMED | Platform & Architecture | D03 §3.6; D08 §8.7 | INT-QNT-01; INT-QNT-02 | T-BT; T-QNT; T-PERF | Phase 1 | MAPPED |
| PLT-004 | Chart renderer comparison | CONFIRMED | Platform & Architecture | D03 §3.7; D08 §8.6; D13 D13-05 | INT-CHT-01..04 | T-PERF; T-UI | Phases 1-2 | MAPPED |
| PLT-005 | Explicit integration boundaries | CONFIRMED | Platform & Architecture | D03 §3.8; D04 §4.7 | None | T-CON; T-INT; T-REG | Phase 1 | MAPPED |
| PLT-006 | Offline-first Android architecture | CONFIRMED | Platform & Architecture | D03 §3.4; D10 §10.7 | INT-PRS-01 | T-OFF; T-UI; AT-22 | Phase 2 | MAPPED |
| PLT-007 | Backend-mediated secure access | CONFIRMED | Platform & Architecture | D03 §3.5; D10 §10.2 | INT-SEC-01 | T-SEC; AT-17 | Phase 1 | MAPPED |
| PLT-008 | Mature open-source evaluation | CONFIRMED | Platform & Architecture | D08 §8.1; D08 §8.5-8.7 | None | T-CON; T-SEC | Phase 1 | MAPPED |
| PLT-009 | Justified dependencies only | CONFIRMED | Platform & Architecture | D08 §8.1, §8.12 | None | T-REG | Phase 1 | MAPPED |
| PLT-010 | Deployment complexity assessment | CONFIRMED | Platform & Architecture | D03 §3.2, §3.5, §3.10; D12 | None | T-OBS; T-PERF | Phase 1 | MAPPED |
| SRO-001 | API key and broker credential protection | CONFIRMED | Security, Reliability & Operations | D10 §10.2; D08 §8.11 | INT-SEC-01; INT-SEC-02 | T-SEC; AT-17 | Phases 1, 14 | MAPPED |
| SRO-002 | Keystore, encrypted storage, rotation | CONFIRMED | Security, Reliability & Operations | D10 §10.2-10.4 | INT-SEC-01; INT-PRS-01 | T-SEC; T-REC; AT-23 | Phase 14 | MAPPED |
| SRO-003 | Transport and boundary controls | CONFIRMED | Security, Reliability & Operations | D10 §10.3-10.5 | INT-SEC-01; INT-SEC-02 | T-SEC; T-CON | Phase 14 | MAPPED |
| SRO-004 | Dependency, update, backup, deletion, reporting | CONFIRMED | Security, Reliability & Operations | D10 §10.4-10.9 | INT-OBS-01; INT-OBS-02 | T-SEC; T-REC; AT-24 | Phase 14 | MAPPED |
| SRO-005 | Data-feed health and stale-data detection | CONFIRMED | Security, Reliability & Operations | D10 §10.6; D05 §5.1 | None | T-DQ; T-OBS; T-REC; AT-02 | Phases 3, 14 | MAPPED |
| SRO-006 | AI provider failure detection | CONFIRMED | Security, Reliability & Operations | D04 §4.8, §4.10; D10 §10.6 | INT-AI-01..06 | T-AI; T-ORCH; AT-08; AT-09 | Phase 14 | MAPPED |
| SRO-007 | Broker connection health | CONFIRMED | Security, Reliability & Operations | D10 §10.6; D08 §8.4 | INT-BRK-01..05 | T-BRK; T-OBS; AT-17 | Phase 11 | MAPPED |
| SRO-008 | Background task recovery | CONFIRMED | Security, Reliability & Operations | D03 §3.4; D10 §10.6 | INT-PRS-01 | T-REC; T-OFF; AT-23 | Phase 14 | MAPPED |
| SRO-009 | Database integrity and duplicate prevention | CONFIRMED | Security, Reliability & Operations | D10 §10.6; D09 §9.4 | None | T-SYNC; T-REC; AT-16; AT-23 | Phase 14 | MAPPED |
| SRO-010 | Clock and timestamp consistency | CONFIRMED | Security, Reliability & Operations | D09 §9.5; D10 §10.6 | None | T-DQ; T-BT; AT-21 | Phase 3 | MAPPED |
| SRO-011 | Crash recovery | CONFIRMED | Security, Reliability & Operations | D10 §10.6; D09 §9.6 | None | T-REC; AT-23 | Phase 14 | MAPPED |
| SRO-012 | Offline behavior matrix | CONFIRMED | Security, Reliability & Operations | D10 §10.7; D07 §7.6 | INT-PRS-01 | T-OFF; T-UI; AT-22 | Phase 14 | MAPPED |
| SRO-013 | Operational kill switches | CONFIRMED | Security, Reliability & Operations | D10 §10.8; D07 §7.5 | None | T-OBS; T-SEC; AT-10 | Phase 14 | MAPPED |
| SRO-014 | Store and privacy compliance | CONFIRMED | Security, Reliability & Operations | D10 §10.9; D07 §7.6 | None | T-UI; T-SEC; AT-19 | Phase 14 | MAPPED |
| INT-001 | Historical-data integration evaluation | CONFIRMED | Integration Governance | D08 §8.2; D08 §8.12 | INT-HIST-01..05 | T-CON; AT-01 | Phase 3 | MAPPED |
| INT-002 | Live-data integration evaluation | CONFIRMED | Integration Governance | D08 §8.3; D08 §8.12 | INT-LIVE-01..03 | T-CON; AT-01; AT-02 | Phase 3 | MAPPED |
| INT-003 | Broker integration evaluation | CONFIRMED | Integration Governance | D08 §8.4; D08 §8.12 | INT-BRK-01..05 | T-BRK; AT-17; AT-18 | Phase 11 | MAPPED |
| INT-004 | AI provider evaluation | CONFIRMED | Integration Governance | D08 §8.5; D08 §8.12 | INT-AI-01..06 | T-AI; T-CON; AT-08 | Phase 7 | MAPPED |
| INT-005 | Complete 20-field integration inventory | CONFIRMED | Integration Governance | D08 §8.12; registers/integration_inventory.csv | All INT-* | T-CON; T-REG | Phase 1 | MAPPED |
| TST-001 | Testing strategy coverage | CONFIRMED | Testing & Acceptance | D11 §11.1-11.2 | None | All T-* | Phases 2-14 | MAPPED |
| TST-002 | Twenty-six mandatory acceptance scenarios | CONFIRMED | Testing & Acceptance | D11 §11.3 | None | AT-01..AT-26 | Phases 3-14 | MAPPED |
| TST-003 | Measurable acceptance criteria | CONFIRMED | Testing & Acceptance | D11 §11.4-11.5; D14 §14.2 | None | All T-* | All phases | MAPPED |
| TST-004 | Integrity regression suite | CONFIRMED | Testing & Acceptance | D11 §11.2, §11.4 | None | T-REG; AT-04; AT-19; AT-20; AT-25; AT-26 | Phase 14 | MAPPED |
| TST-005 | Phase quality gates | CONFIRMED | Testing & Acceptance | D12 §12.4; D11 §11.5 | None | T-REG | All phases | MAPPED |
| DAT-001 | Initial entity model | CONFIRMED | Data Architecture | D09 §9.2; registers/entities.csv | None | T-SYNC; T-REG | Phase 1 | MAPPED |
| DAT-002 | UTC time model | CONFIRMED | Data Architecture | D09 §9.5 | None | T-DQ; T-UNIT | Phase 3 | MAPPED |
| DAT-003 | Migrations and backups | CONFIRMED | Data Architecture | D09 §9.6; D10 §10.6 | None | T-SYNC; T-REC; AT-23; AT-24 | Phase 14 | MAPPED |
| DAT-004 | Immutability and versioning | CONFIRMED | Data Architecture | D09 §9.4; D05 §5.9 | None | T-REG; AT-04; AT-20 | Phase 1-13 | MAPPED |
| DAT-005 | Provenance and lineage | CONFIRMED | Data Architecture | D09 §9.4; D04 §4.7 | None | T-DQ; T-REG; AT-26 | Phase 3-13 | MAPPED |
| DAT-006 | Retention and deletion policy | UNDECIDED | Data Architecture | D09 §9.6; D13 D13-18 | None | T-SYNC; T-SEC | Phase 14 (pending) | MAPPED |
| PLT-011 | Modular-monolith-first backend | RECOMMENDED | Platform & Architecture | D03 §3.5, §3.10 | INT-PRS-02 | T-PERF; T-OBS | Phase 1 | MAPPED |
| PLT-012 | Kotlin Android + Python core/quant baseline | RECOMMENDED | Platform & Architecture | D03 §3.4-3.6; D08 §8.7 | INT-QNT-01; INT-QNT-02 | T-CON; T-QNT; T-PERF | Phase 1 | MAPPED |
| CHT-039 | Renderer evaluation spike before commitment | RECOMMENDED | Chart & Visual Intelligence | D03 §3.7; D08 §8.6; D13 D13-05 | INT-CHT-01..04 | T-PERF; T-UI | Phases 1-2 | MAPPED |
| SRO-015 | Backend-centric credential model | RECOMMENDED | Security, Reliability & Operations | D10 §10.2; D03 §3.5 | INT-SEC-01; INT-SEC-02 | T-SEC; AT-17; AT-23 | Phase 1 | MAPPED |
| PLT-013 | Backend availability assumption | ASSUMPTION | Platform & Architecture | D03 §3.2; D10 §10.7 | INT-PRS-02 | T-OFF; AT-22 | Phase 1 | MAPPED |
| MDE-019 | Provider timestamp normalization assumption | ASSUMPTION | Market Data Engine | D08 §8.2-8.3; D09 §9.5 | INT-HIST-01..05; INT-LIVE-01..03 | T-CON; T-DQ | Phase 3 | MAPPED |

## 14.3 Reverse coverage checks

### 14.3.1 Subsystems → requirements

| Subsystem | Requirements | IDs (first–last) | Primary tests | Phases (as registered) |
|---|---:|---|---|---|
| AI Cognitive System | 14 | AIC-001–AIC-014 | T-ORCH, T-AI, AT-07, T-REG, T-PERF, AT-08, AT-09, T-CON… | Phase 7 |
| Broker Integration System | 10 | BRK-001–BRK-010 | T-BRK, T-CON, AT-17, AT-18, T-SEC, AT-19, T-REC | Phase 11, Phases 1, 11, 14 |
| Chart & Visual Intelligence | 39 | CHT-001–CHT-039 | T-UI, T-DQ, AT-01, T-CON, T-OFF, AT-22, T-BT, T-QNT… | Phase 4, Phase 5, Phase 7, Phase 6, Phase 12, Phase 13, Phase 10, Phase 9, Phase 14, Phases 1-2 |
| Data Architecture | 6 | DAT-001–DAT-006 | T-SYNC, T-REG, T-DQ, T-UNIT, T-REC, AT-23, AT-24, AT-04… | Phase 1, Phase 3, Phase 14, Phase 1-13, Phase 3-13, Phase 14 (pending) |
| Decision Intelligence Engine | 10 | DIN-001–DIN-010 | T-ORCH, T-UNIT, AT-07, T-CON, T-UI, T-QNT, T-REG, AT-20… | Phase 7, Phases 7, 9, Phases 7, 12, Phase 13 |
| Foundation & Product Scope | 8 | FND-001–FND-008 | T-PROD, AT-19, T-REG, T-SEC, T-CON, AT-01, T-UI, T-PERF… | Phase 1, Phases 1-14, Phases 1, 9, 11, 14, Phases 3, 8, Phases 1-13, Phases 2, 4, Phases 1, 14 |
| Integration Governance | 5 | INT-001–INT-005 | T-CON, AT-01, AT-02, T-BRK, AT-17, AT-18, T-AI, AT-08… | Phase 3, Phase 11, Phase 7, Phase 1 |
| Market Data Engine | 19 | MDE-001–MDE-019 | T-INT, T-DQ, AT-01, AT-02, AT-10, T-CON, T-UNIT, AT-03… | Phase 3, Phase 4, Phases 3, 4 |
| Market Intelligence Engine | 15 | MIE-001–MIE-015 | T-QNT, T-REG, AT-07, T-DQ, T-BT, AT-21, AT-01, T-AI… | Phase 5, Phase 7, Phases 5, 13, Phase 5 (blocked) |
| Memory, Learning & Audit | 12 | MLA-001–MLA-012 | T-SYNC, T-REG, AT-24, T-UNIT, T-ORCH, AT-04, T-QNT, T-SEC… | Phase 13, Phase 7, Phase 14 |
| Platform & Architecture | 13 | PLT-001–PLT-013 | T-PERF, T-UI, T-OFF, T-SEC, T-BT, T-QNT, T-CON, T-INT… | Phase 2, Phase 1, Phases 1-2 |
| Quant Research Engine | 13 | QRE-001–QRE-013 | T-BT, T-QNT, AT-21, T-VO, AT-11, AT-15, T-DQ, T-REG… | Phase 12, Phases 10, 12, Phases 12, 13 |
| Risk Intelligence Engine | 12 | RSK-001–RSK-012 | T-UNIT, T-VO, AT-10, AT-16, T-UI, T-REG, AT-11, T-OBS | Phase 9, Phases 9, 10, Phase 14 |
| Security, Reliability & Operations | 15 | SRO-001–SRO-015 | T-SEC, AT-17, T-REC, AT-23, T-CON, AT-24, T-DQ, T-OBS… | Phases 1, 14, Phase 14, Phases 3, 14, Phase 11, Phase 3, Phase 1 |
| Signal Provider System | 12 | SIG-001–SIG-012 | T-VO, T-REG, AT-04..AT-06, T-UNIT, AT-05, AT-06, AT-04, T-BT… | Phase 8, Phases 8, 13 |
| Strategy Intelligence Engine | 10 | STR-001–STR-010 | T-UNIT, T-REG, AT-25, T-QNT, AT-07, T-ORCH, T-UI, T-BT… | Phase 6, Phases 6, 12, Phases 6, 12, 13 |
| Testing & Acceptance | 5 | TST-001–TST-005 | All T-*, AT-01..AT-26, T-REG, AT-04, AT-19, AT-20, AT-25, AT-26 | Phases 2-14, Phases 3-14, All phases, Phase 14 |
| Virtual Trading Engine | 15 | VTE-001–VTE-015 | T-VO, AT-11, AT-18, AT-12, AT-12..AT-14, T-UNIT, T-REG, AT-15… | Phase 10, Phase 10 (pending) |
| Workspace & UX | 12 | UXS-001–UXS-012 | T-UI, AT-07, AT-11, T-PERF, T-OFF, T-REG, T-SEC, AT-22… | Phase 4, Phase 2, Phase 1-2, Phase 10 |

### 14.3.2 Mandatory acceptance scenarios → requirements

Every AT-01..AT-26 is defined in D11 with preconditions, input, expected behavior, failure behavior, evidence, and pass/fail criteria. The scenario index in D11 §11.3 lists primary requirement groups; the table below carries the full scenario→requirement references from the canonical register.

| Scenario | Name | Requirements (from D11 scenario register) |
|---|---|---|
| AT-01 | Market Data Integrity | MDE-001..MDE-016, CHT-001..CHT-005, SRO-005, INT-001, INT-002 |
| AT-02 | Feed Disconnection and Recovery | MDE-002, MDE-011, MDE-014, SRO-005, CHT-005 |
| AT-03 | Duplicate Candle Detection | MDE-009, MDE-010, MDE-012 |
| AT-04 | Historical Signal Persistence | SIG-004..SIG-007, SIG-010, MLA-005, DAT-004, TST-004 |
| AT-05 | Signal Expiration | SIG-001..SIG-003, SIG-009, RSK-010, VTE-014 |
| AT-06 | Signal Invalidation | SIG-002, SIG-003, SIG-009, DIN-002, AT-21 |
| AT-07 | Conflicting Agent Opinions | MIE-012, MIE-013, AIC-001..AIC-004, AIC-012, DIN-001, DIN-008, STR-006 |
| AT-08 | AI Provider Failure | AIC-005..AIC-009, AIC-013, SRO-006, D10 §10.6 |
| AT-09 | Invalid AI Structured Output | AIC-009, AIC-010, DIN-005, SRO-006 |
| AT-10 | Risk Engine Veto | RSK-001..RSK-012, DIN-007, AIC-014 |
| AT-11 | Virtual Order Creation | VTE-001..VTE-006, VTE-009..VTE-012, UXS-010, CHT-025..CHT-028 |
| AT-12 | Virtual Partial Fill | VTE-003, VTE-004, VTE-005, VTE-011, QRE-007, QRE-008 |
| AT-13 | Virtual Stop-loss | VTE-003..VTE-007, VTE-011, VTE-012, RSK-004 |
| AT-14 | Virtual Take-profit | VTE-003, VTE-005, VTE-011, VTE-012, CHT-026 |
| AT-15 | Ambiguous Intrabar Execution | VTE-006, VTE-007, QRE-008, QRE-011 |
| AT-16 | Duplicate Virtual Order Prevention | RSK-005, SIG-008, VTE-010, SRO-009 |
| AT-17 | Broker Read-only Capability Enforcement | BRK-001..BRK-004, BRK-006, BRK-008..BRK-010, SRO-001, SRO-007 |
| AT-18 | Demo Integration Isolation | BRK-002, BRK-005, BRK-006, VTE-008, UXS-010, UXS-012 |
| AT-19 | No Live Execution Boundary | FND-003, BRK-005, BRK-007, SRO-001, SRO-003, TST-004 |
| AT-20 | Historical Decision Replay | CHT-024, DIN-006, QRE-013, SIG-005, SRO-010, TST-004 |
| AT-21 | No Look-ahead Bias | MIE-006, QRE-003, QRE-009..QRE-013, SRO-010 |
| AT-22 | Offline Workspace | CHT-034, MDE-014, SRO-012, UXS-009, VTE-014 |
| AT-23 | Database Recovery | MDE-016, SRO-008, SRO-009, SRO-011, DAT-003 |
| AT-24 | Backup and Restore | CHT-035, MDE-015, MLA-011, SRO-004, DAT-003 |
| AT-25 | Strategy Version Integrity | STR-001..STR-010, MIE-014, MLA-008, DAT-004, TST-004 |
| AT-26 | AI Model Version Traceability | MLA-006, DIN-006, AIC-010, AIC-013, SRO-006, TST-004 |

### 14.3.3 Design sections → requirements

- D01 addresses FND scope/boundaries; D02 owns all requirement text; D03 addresses subsystem boundaries/contracts (FND/PLT/SRO/INT/DAT); D04 addresses AIC/DIN/MLA/Router; D05 addresses MIE/STR/QRE/RSK/SIG/VTE/DIN including the TradePlan contract in §5.5.5; D06 addresses all CHT-001..036; D07 addresses all 25 SCR screens and UX requirements; D08 addresses all 33 INT records; D09 addresses DAT/32 entities; D10 addresses SRO; D11 addresses TST/AT-01..26; D12 addresses implementation phases/exit gates; D13 addresses undecided/blocked decisions; D14 is this matrix; D15 reviews completeness.
- `registers/register_summary.md` and `tools/build_all_registers.py` output are the source for counts (245 requirements, 26 tests, 20 decisions, 25 screens, 36 chart capabilities, 32 entities, 33 integrations).
- The prompt §8.3 `TradePlan` fields are defined in D05 §5.5.5 and traced by DIN-002, UXS-010, and VTE-001. Prompt §8.1/8.2 workspace and lifecycle requirements are traced by UXS-001/002/010 and D07 §7.4.

### 14.3.4 Requirement status treatment

| Status | Count | Treatment in blueprint |
|---|---:|---|
| ASSUMPTION | 2 | Must be validated in the named phase; if falsified, record decision/requirement change before relying on it. |
| BLOCKED | 1 | Cannot be designed/implemented without user-supplied definitions (e.g., ICT Adventure/Madness D13-15). |
| CONFIRMED | 234 | Implemented as confirmed scope; no owner decision needed to treat as requirement. |
| EXTERNAL DEPENDENCY | 1 | Depends on third party (provider/broker/Play/licence); fallback/unavailability behavior required; validate at procurement. |
| RECOMMENDED | 4 | Architectural recommendation; requirement is satisfied by following the recommendation unless owner rejects it. Record rejection/change in D13/log. |
| UNDECIDED | 3 | Maps to a D13 decision ID. Feature remains abstained/disabled until owner records decision. |

Unresolved/blocked/assumption register items remain visible in D02, D13, and D15; none are converted to approved by this matrix.

## 14.4 Known traceability limitations and review actions

| Limitation | Effect | Action before/at Phase 2 kickoff |
|---|---|---|
| Section references are document-level, not line anchors | A ref like D05 §5.5.5 identifies the subsection; semantic fit still needs human reading | Spot-check high-risk mappings (no-live boundary, risk veto, replay, broker, TradePlan) at phase kickoff; stable heading IDs can be added if docs convert to HTML |
| Test references are category/scenario-level for many requirements | Individual test case IDs do not exist yet | Expand each requirement into concrete test cases in Phase 2+ test plans; keep CSV updated |
| No implementation/evidence exists in P1 | `MAPPED` ≠ verified code | Create evidence links per requirement during implementation; D11/D12 phase gates require evidence |
| Blocked and undecided items cannot be fully designed | FOT-ICT Adventure/Madness (blocked), N-pattern definition, broker mode, chart renderer, etc. | Owner resolves D13/blocked definitions; only then close traceability items |
| Requirements discovered during implementation | Register gaps | Change-control process: add requirement IDs, classify, trace, test; never silently add scope |
| D12 phase labels may change | Roadmap references drift | Regenerate matrix (tools/build_registers.py, tools/build_d14.py) when D12 or requirement data changes; review in phase planning |
| D06/D07 renderer-neutral contracts may evolve after chart/UI phases | Design refs stay valid at section level but details change | Update D06/D07/register together and re-run section-reference check |

## 14.5 P1 acceptance criteria for D14

- All 245 requirements appear with design, subsystem, integration, test, and phase mappings.
- Unresolved/blocked/assumption items are visibly marked and linked to D13 or explicit dependency notes.
- Every mandatory acceptance scenario traces to requirements.
- Reverse checks by subsystem, test scenario, and status are present.
- The distinction between “mapped” and “implemented/tested” is explicit, and the phase summary counts single-phase vs multi-phase requirements without unnormalised labels.
