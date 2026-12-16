# FOT P1 diagrams

Mermaid source files for the required D03-D09 diagrams. They are implementation references and design communication aids, not substitutes for UI mockups (see the design artifact / D07).

| File | Diagram | Primary deliverable |
|---|---|---|
| `00_system_context.mmd` | System context and trust/egress boundary | D03 |
| `01_product_ia.mmd` | Product information architecture | D07, prompt 9.4 |
| `02_navigation_map.mmd` | Navigation map across 25 required screens | D07 |
| `03_workspace_layout.mmd` | Main workspace regions, larger-screen layout | D07 |
| `04_phone_tablet_layouts.mmd` | Mobile and tablet/foldable layout comparison | D07 |
| `05_ai_agent_interaction.mmd` | AI agent interaction and deterministic boundary | D04 |
| `06_data_flow.mmd` | End-to-end data flow | D03, D09 |
| `07_signal_lifecycle.mmd` | Signal lifecycle state machine | D05 |
| `08_virtual_order_state_machine.mmd` | Virtual order/position state machine | D05 |
| `09_broker_architecture.mmd` | Broker integration architecture and no-live boundary | D03, D08, D10 |
| `10_risk_authorization.mmd` | Risk authorization gates and veto | D05, D10 |
| `11_strategy_evolution.mmd` | Controlled strategy evolution | D05, D04 |
| `12_decision_replay.mmd` | Historical decision replay with as-of barrier | D04, D05 |
| `13_erd.mmd` | Entity relationship overview | D09 |

Validation: Mermaid CLI was not available at authoring time, so the `.mmd` sources were checked by syntax review only and were not rendered in P1. Render and inspect them when a Mermaid tool is available (for example `npx @mermaid-js/mermaid-cli -i <file> -o <file>.svg`).
