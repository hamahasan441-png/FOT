# FOT — P1 Product Foundation, System Blueprint & Integration Master Plan

**Status: P1 COMPLETE FOR OWNER REVIEW — NOT APPROVED — PHASE 2 NOT AUTHORIZED**

FOT is an adaptive, AI-assisted quantitative market-intelligence and signal platform. It is **not** a live trading bot. No real-money order execution exists anywhere in the design. Broker mode and broker provider remain **UNDECIDED**.

## Start here

| Document | Contents |
|---|---|
| [P1 handoff and index](fot-p1/16_P1_HANDOFF_AND_INDEX.md) | Executive summary, all deliverables, traceability, decisions, risks, unverified items, next action |
| [D15 — Independent completeness review](fot-p1/15_D15_Independent_Completeness_Review.md) | Review scorecard, closure log, 22-question final gate, verdict |
| [D01 — Product vision and scope](fot-p1/01_D01_Product_Vision_and_Scope.md) | Product boundary, users, outcomes, no-live rule, assumptions |
| [D02 — Requirements register](fot-p1/02_D02_Requirements_Register.md) | 245 requirements with status, owner, design/test/phase links |
| [D03 — System architecture](fot-p1/03_D03_System_Architecture.md) | Subsystems, interfaces, deployment, offline-first design |
| [D04 — AI cognitive architecture](fot-p1/04_D04_AI_Cognitive_Architecture.md) | 14 AI roles, routing, validation, critic, fallbacks |
| [D05 — Trading intelligence specification](fot-p1/05_D05_Trading_Intelligence_Specification.md) | Signal lifecycle, TradePlan, risk gates, virtual orders, replay |
| [D06 — Institutional chart specification](fot-p1/06_D06_Institutional_Chart_Specification.md) | 36 chart capabilities, renderer-neutral contracts |
| [D07 — UX/UI design specification](fot-p1/07_D07_UX_UI_Design_Specification.md) | 25 screen specs, navigation, states, accessibility, visual identity |
| [D08 — Integration master plan](fot-p1/08_D08_Integration_Master_Plan.md) | 33 integrations × 20 fields, provider research, licences |
| [D09 — Data architecture](fot-p1/09_D09_Data_Architecture.md) | 32 entities, provenance, retention, backup, replay |
| [D10 — Security and reliability](fot-p1/10_D10_Security_and_Reliability_Specification.md) | Six-layer no-live enforcement, credentials, egress, kill switches |
| [D11 — Testing and acceptance](fot-p1/11_D11_Testing_and_Acceptance_Plan.md) | 26 acceptance scenarios, test taxonomy, NFR targets |
| [D12 — Implementation roadmap](fot-p1/12_D12_Implementation_Roadmap.md) | 14 phases, exit gates, dependency order |
| [D13 — Unresolved decisions](fot-p1/13_D13_Unresolved_Decisions_Register.md) | 20 UNDECIDED items with options and recommendations (not approved) |
| [D14 — Traceability matrix](fot-p1/14_D14_Traceability_Matrix.md) | 245/245 requirements mapped; reverse coverage checks |

## Registers and diagrams

- [Requirements register](fot-p1/registers/requirements_register.csv) · [JSON](fot-p1/registers/requirements.json)
- [Traceability matrix](fot-p1/registers/traceability_matrix.csv)
- [Screens](fot-p1/registers/screens.json) · [Chart capabilities](fot-p1/registers/chart_capabilities.json) · [Entities](fot-p1/registers/entities.json) · [Integrations](fot-p1/registers/integration_inventory.json) · [Test scenarios](fot-p1/registers/test_scenarios.json) · [Decisions](fot-p1/registers/decision_register.json)
- [Register summary](fot-p1/registers/register_summary.md)
- [Diagram sources](fot-p1/diagrams/README.md) — 14 Mermaid files plus README

## Visual design

**FOT — UI System and Workspace Mockups** — [open design artifact](/#artifact=01a27c1a-f69e-7401-9e66-d3a5c83b3a44)

Nine editable boards: visual identity, components and states, phone SCR-01, tablet SCR-02, phone SCR-02 Plan tab, phone SCR-06, phone SCR-07, tablet SCR-17, tablet SCR-22. The other 19 screens have full written specifications in D07 but no artboards yet. The artifact was read structurally; it was **not rendered to an image** in P1, so visual quality and device fit are not verified.

## Counts at P1 closure

| Item | Count |
|---|---:|
| Requirements | 245 (CONFIRMED 234, RECOMMENDED 4, UNDECIDED 3, ASSUMPTION 2, EXTERNAL DEPENDENCY 1, BLOCKED 1) |
| Acceptance scenarios | 26 |
| Unresolved decisions | 20 (all UNDECIDED) |
| Screens | 25 |
| Chart capabilities | 36 |
| Data entities | 32 |
| Integrations | 33 × 20 fields |
| Roadmap phases | 14 |
| Traceability | 245/245 mapped; 0 invalid design-section references |

## Next action

The owner must review D01–D15, answer or explicitly defer the 20 D13 decisions, and provide the blocked ICT/pattern definitions. Phase 2 starts only after written approval. See the [handoff](fot-p1/16_P1_HANDOFF_AND_INDEX.md) for the review checklist and the full list of unverified items.
