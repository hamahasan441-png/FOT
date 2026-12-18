# V5 Prompt Pack

39 implementation prompts, one per roadmap package (`../08_MASTER_ROADMAP.md`), each written to the 20-section standard in `../09_PROMPT_STANDARD.md`.

**To issue a prompt:** paste the Global Preamble (`09 §3`), then the package prompt with its §5 "Current implementation evidence" re-run on the target branch that day (`09 §4`), then the Evidence Report template (`09 §5`). Issue one package at a time; one package produces one pull request.

| File | Track | Packages |
|---|---|---|
| [G_governance_and_qa.md](G_governance_and_qa.md) | Governance and QA infrastructure | G01 visual regression gate · G02 performance harness · G03 static enforcement |
| [D_design_system.md](D_design_system.md) | Design system | D01 unified tokens · D02 identity and typography · D03 component library · D04 formatting layer · D05 adaptive layout |
| [N_navigation_and_ia.md](N_navigation_and_ia.md) | Navigation and IA | N01 destination registry · N02 app shell · N03 unified terminal · N04 command palette · N05 workspace persistence |
| [C_chart_instrument.md](C_chart_instrument.md) | Chart instrument | C01 renderer correctness and efficiency · C02 order-flow visual semantics · C03 overlays and level of detail |
| [H_historical_data.md](H_historical_data.md) | Historical data | H01 dataset catalog and import · H02 point-in-time access · H03 tick/trade replay |
| [R_research_and_learning.md](R_research_and_learning.md) | Research validity and learning | R01 consolidate engines · R02 statistics suite · R03 knowledge ledger · R04 protocol orchestrator · R05 regimes · R06 applicability · R07 adaptive strategy and governance |
| [W_workspaces.md](W_workspaces.md) | Workspaces | W01 research and historical · W02 backtest/WFO/MC · W03 strategy group · W04 history and performance · W05 AI command · W06 replay · W07 paper/portfolio/risk · W08 system group · W09 dashboard |
| [Q_certification.md](Q_certification.md) | Certification | Q01 accessibility · Q02 device performance · Q03 release readiness · Q04 screen certification and legacy retirement |

## Wave 0 (start immediately, no owner decision needed)

G01, G02, R01, H01. They have no dependencies on each other.

## Reading a prompt's header

`**Track** X · **Depends on** … · **Owner decisions** … · **Size** S/M/L`

- **Depends on**: packages that must be merged first.
- **Owner decisions**: entries in `../11_DECISIONS_REQUIRED.md`. If one is still open, the package uses that entry's recommended default, marks it PROVISIONAL, and avoids anything hard to reverse.
- **Size**: S ≈ 1–3 days, M ≈ 1–2 weeks, L ≈ 2–4 weeks (planning estimates).
