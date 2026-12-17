# FOT P2.3 — Vibe-Trading Architecture Review

Reference repository: `https://github.com/HKUDS/Vibe-Trading` (inspected 2026-12-17 via its public GitHub repository and `LICENSE` file).

## 1. License and reuse boundary

- Upstream license: MIT (`LICENSE`, "MIT License, Copyright (c) 2026 Vibe-Trading Contributors"; repository metadata reports MIT).
- No Vibe-Trading source code, prompts, data, dependencies, desktop/Electron frontend, Docker stack or broker-channel integration was copied into FOT.
- Only architectural patterns were studied and re-implemented independently in Kotlin for FOT. FOT remains a chart-first Android quant terminal with its own design system and storage. No Python agent framework dependency was added to FOT.
- Upstream disclaimer notes that broker-channel trading is experimental, not verified against a real broker and carries risk. FOT does not adopt any broker-channel or real-money execution capability.

## 2. Upstream architecture observed

| Area | Vibe-Trading pattern observed | FOT decision |
|---|---|---|
| Project architecture | Multi-surface research/trading agent workspace (CLI, API, desktop/frontend, tools, guides, wiki, schemas) | Keep FOT smaller: one Android app + bounded gateway + isolated workers/adapters. No desktop app or MCP server added |
| Agent orchestration | Orchestrated research workflows with tool-using agents and specialist roles | Adopt bounded orchestration only inside FOT's deterministic `MasterTraderOrchestrator` and existing `AutonomousOrchestrator`; no autonomous real-trade path |
| Tool registry | Tool contracts under `schema/tool_contracts/` with typed schemas | Adopt typed `AgentToolRegistry` with 24 fixed tools, permissions, validation, timeouts, resource limits and audit. No shell/SQL/code/file tools |
| Skills | Specialist roles with focused tool access | Adopt 9 FOT specialists with explicit responsibilities and least-privilege tool permissions; no redundant agents |
| Research projects and memory | Persistent research sessions and result tracking | Adopt immutable Run Cards and 4-category Research Memory inside FOT storage; reuse existing Hypothesis Engine and learning stores |
| Data loaders | Multiple external data sources | Reuse one canonical FOT market-data model; external loaders are adapters behind `MarketDataProvider`, never separate chart models |
| Backtesting workflows | Backtest/research loops with result tracking | Reuse FOT `SharedExecutionEngine`, Backtest Lab and Walk-Forward. VectorBT is optional comparison only; no auto-promotion |
| Security boundary | Local research agent with optional broker channels; user authorization expected | Stricter FOT rule: no live brokerage order submission, no real-money execution, no hidden credential collection, deterministic Risk Engine veto |

## 3. Patterns adopted in FOT (P2.3-W6)

- **Typed capability registry**: `core/p23/agent/ToolRegistry.kt` defines `AgentToolCall`, `AgentToolRegistry`, `ToolDescriptor`, `ToolPermission`, `ToolResourceLimits`, `ToolExecutionContext` and audit entries. Every call checks tool existence, permission, input schema/types/allowed values, input size, bar limits and timeout. Unknown tool, missing permission, invalid input, unknown data source, timeout and exception fail closed with typed `ToolResult.Failure` codes.
- **Skills as least-privilege specialists**: `AgentSkills.all` contains exactly 9 roles: `market_structure_researcher`, `quant_researcher`, `strategy_researcher`, `chart_intelligence_analyst`, `data_quality_analyst`, `risk_analyst`, `independent_critic`, `learning_researcher`, `paper_trading_operator`. Only `paper_trading_operator` can call simulated paper request tools. `SkillRegistryValidator` verifies skill/tool references.
- **Run Cards**: every research execution creates an immutable, hash-verified `ResearchRunCard` with run ID, question, dataset fingerprint, instrument/timeframe, data-source identity, strategy/template/engine versions, model identity, configuration hash, costs/assumptions, timestamps, result metrics, errors/warnings and reproducibility info. `RunCardBuilder.verify` detects tampering.
- **Research Memory**: separates VERIFIED_FINDING, REJECTED_HYPOTHESIS, INCONCLUSIVE_EXPERIMENT and UNTESTED_ASSUMPTION. A verified finding is rejected unless it references a stored, valid, COMPLETED Run Card and evidence refs.
- **Independent critic**: `MasterTraderOrchestrator` runs an independent adversarial critic gate (enabled by default) after the hypothesis experiment and before the deterministic Risk Engine. The critic cannot override risk veto.
- **Research workflow**: `BACKTEST → WALK-FORWARD → OUT-OF-SAMPLE → PAPER FORWARD TEST → ADVERSARIAL REVIEW`. Unsupported VectorBT features return UNSUPPORTED; unverified strategies are never promoted.

## 4. Deliberate differences and omissions

- No broker-channel integration, API-key collection, real-money order function or account management.
- No arbitrary code execution, shell tool, SQL tool or unrestricted file tool is exposed to an LLM.
- No multi-agent chat UI. Agent activity, Run Cards and reports appear inside the existing Quant OS design system under "Research & Data".
- No upstream code or license-bearing assets are bundled; the MIT notice above is recorded for provenance only.
- FOT keeps its own deterministic engines. Vibe-Trading is an architecture reference, not a runtime dependency.
