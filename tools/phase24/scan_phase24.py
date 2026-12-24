#!/usr/bin/env python3
"""FOT Agent Intelligence V4 delivery guard scan.

Checks that V4 preserves the existing FOT architecture, honesty rules and safety boundaries:
  1. Secrets absent from V4 and modified production sources.
  2. No real-money/broker execution entry points or live order functions.
  3. Existing engines/stores are reused; no duplicate RiskEngine, BacktestEngine, MasterTrader,
     ToolRegistry, ResearchMemoryStore or StrategyVersionStore classes in V4.
  4. Risk Engine final authority, fail-closed UNKNOWN and precedence tokens are present.
  5. No uncalibrated probability exposure; calibration gate enforced.
  6. No external AI CONNECTED/VERIFIED claim; offline NOT_CONFIGURED behavior present.
  7. Research Memory V2 categories and verification guard present.
  8. 12 promotion gates and no automatic promotion tokens present.
  9. Tool capability states and specialist allowlist enforcement present.
 10. Required V4 files, tests, docs, visual screenshots and CI workflow wiring exist.
 11. No exact standalone "LIVE" label in V4 UI and no TODO/NotImplementedError placeholders.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
FAILURES: list[str] = []
PASSES: list[str] = []

V4_CORE = "core/p23/src/main/kotlin/com/fot/core/p23/v4"
V4_TEST = "core/p23/src/test/kotlin/com/fot/core/p23/V4AgentIntelligenceTest.kt"
FEATURE = "feature/autonomous/src/main/java/com/fot/feature/autonomous"
REQUIRED_DOCS = [
    "00_DISCOVERY_AND_BASELINE.md",
    "01_ARCHITECTURE.md",
    "02_IMPLEMENTATION_MATRIX_W0_W15.md",
    "03_REASONING_MARKET_RESEARCH.md",
    "04_RISK_AND_SECURITY_AUDIT.md",
    "05_MEMORY_TOOLS_AI.md",
    "06_STRATEGY_EVOLUTION_AND_LOOP.md",
    "07_UI_VIEWS.md",
    "08_TEST_AND_REGRESSION_EVIDENCE.md",
    "09_LIMITATIONS_AND_UNVERIFIED.md",
    "10_FINAL_REPORT.md",
    "11_DELIVERY_RECORD.md",
]
REQUIRED_FILES = [
    f"{V4_CORE}/V4Contracts.kt",
    f"{V4_CORE}/V4Reasoning.kt",
    f"{V4_CORE}/V4Regime.kt",
    f"{V4_CORE}/V4Hypothesis.kt",
    f"{V4_CORE}/V4Market.kt",
    f"{V4_CORE}/V4Risk.kt",
    f"{V4_CORE}/V4Experiment.kt",
    f"{V4_CORE}/V4Evolution.kt",
    f"{V4_CORE}/V4Ai.kt",
    f"{V4_CORE}/V4ResearchLoop.kt",
    f"{V4_CORE}/V4IntelligenceCoordinator.kt",
    f"{FEATURE}/V4QuantScreens.kt",
    V4_TEST,
    "app/src/test/java/com/fot/app/V4IntelligenceTest.kt",
    # V5: V4ScreenshotsTest.kt was removed with every Roborazzi screenshot test at the owner's request (2026-12-20).
    "tools/phase24/scan_phase24.py",
    "tools/phase24/verify_artifacts.py",
]


def ok(name: str, detail: str = "") -> None:
    PASSES.append(name)
    print(f"PASS  {name}{' – ' + detail if detail else ''}")


def fail(name: str, detail: str) -> None:
    FAILURES.append(f"{name}: {detail}")
    print(f"FAIL  {name} – {detail}")


def read(rel: str) -> str:
    path = ROOT / rel
    return path.read_text(errors="ignore") if path.is_file() else ""


def v4_production_files() -> list[Path]:
    files: list[Path] = []
    for pattern in [
        f"{V4_CORE}/*.kt",
        "core/p23/src/main/kotlin/com/fot/core/p23/P23Facade.kt",
        "core/p23/src/main/kotlin/com/fot/core/p23/agent/MasterTrader.kt",
        "core/p23/src/main/kotlin/com/fot/core/p23/agent/RunCards.kt",
        "core/p23/src/main/kotlin/com/fot/core/p23/agent/Skills.kt",
        "core/p23/src/main/kotlin/com/fot/core/p23/agent/ToolRegistry.kt",
        "core/p23/src/main/kotlin/com/fot/core/p23/v3/IntelligenceCoordinator.kt",
        "core/autonomous/src/main/kotlin/com/fot/core/autonomous/evolution/StrategyVersionStore.kt",
        f"{FEATURE}/V4QuantScreens.kt",
        f"{FEATURE}/AutonomousController.kt",
        f"{FEATURE}/QuantScreens.kt",
        ".github/workflows/android-ci.yml",
    ]:
        files.extend(p for p in ROOT.glob(pattern) if p.is_file())
    return sorted(set(files))


def check_secrets() -> None:
    patterns = {
        "stripe-live-key": re.compile(r"sk_live_[A-Za-z0-9]{8,}"),
        "openrouter-key": re.compile(r"sk-or-v1-[A-Za-z0-9]{16,}"),
        "aws-access-key": re.compile(r"AKIA[0-9A-Z]{16}"),
        "private-key-block": re.compile(r"-----BEGIN (RSA |EC |DSA |OPENSSH )?PRIVATE KEY-----"),
        "github-token": re.compile(r"gh[pousr]_[A-Za-z0-9]{36}"),
        "google-api-key": re.compile(r"AIza[0-9A-Za-z_\-]{35}"),
        "hardcoded-api-key": re.compile(r"(?i)(api[_-]?key|access[_-]?token|bearer[_-]?token)\s*[:=]\s*[\"'][A-Za-z0-9_\-]{16,}[\"']"),
    }
    hits: list[str] = []
    for path in v4_production_files():
        text = path.read_text(errors="ignore")
        for name, pattern in patterns.items():
            if pattern.search(text):
                hits.append(f"{path.relative_to(ROOT).as_posix()} [{name}]")
    (fail if hits else ok)("secret-scan", "; ".join(hits) if hits else "no key/token/private-key literals in V4 or modified production files")


def check_no_live_execution() -> None:
    execution = re.compile(r"\b(placeOrder|submitOrder|executeOrder|sendOrder|withdrawFunds|liveExecute|brokerClient)\s*\(")
    hits: list[str] = []
    for path in v4_production_files():
        if path.suffix != ".kt":
            continue
        if execution.search(path.read_text(errors="ignore")):
            hits.append(path.relative_to(ROOT).as_posix())
    (fail if hits else ok)("no-live-execution", ", ".join(hits) if hits else "no broker/live order functions in V4 or modified production sources")


def check_no_duplicate_engines() -> None:
    forbidden = [
        "class RiskEngine", "class BacktestEngine", "class SharedExecutionEngine", "class MasterTraderOrchestrator",
        "class AgentToolRegistry", "class ResearchMemoryStore", "class StrategyVersionStore",
        "class AutonomousOrchestrator", "class InstitutionalBacktestEngine", "class HypothesisEngine",
    ]
    hits: list[str] = []
    for path in sorted((ROOT / V4_CORE).glob("*.kt")):
        text = path.read_text(errors="ignore")
        for token in forbidden:
            if re.search(r"\b" + re.escape(token) + r"\b", text):
                hits.append(f"{path.name}:{token}")
    master = read("core/p23/src/main/kotlin/com/fot/core/p23/agent/MasterTrader.kt")
    if "class MasterTraderOrchestrator" not in master:
        hits.append("MasterTraderOrchestrator class missing from existing MasterTrader.kt")
    if "V4IntelligenceCoordinator(" not in master or "fun runV4Cycle(" not in master:
        hits.append("MasterTraderOrchestrator not extended with V4 coordinator/runV4Cycle")
    version_store_dupes = [p.name for p in (ROOT / V4_CORE).glob("*.kt") if "StrategyVersionStore" in p.name or "MemoryStore" in p.name]
    hits.extend(version_store_dupes)
    (fail if hits else ok)("no-duplicate-engines", "; ".join(hits) if hits else "V4 reuses existing MasterTrader, RiskEngine, Backtest/Hypothesis engines, tool registry, memory and version stores")


def check_risk_fail_closed() -> None:
    risk = read(f"{V4_CORE}/V4Risk.kt")
    coordinator = read(f"{V4_CORE}/V4IntelligenceCoordinator.kt")
    missing: list[str] = []
    for token in ["BLOCKED > UNKNOWN > WARNING > PASS", "UNKNOWN", "verifyPrecedence", "allowsSimulatedEntry", "missingInputs", "finalAuthority", "simulationOnly"]:
        if token not in risk:
            missing.append(f"V4Risk.kt:{token}")
    for token in ["riskAudit.finalState", "RiskState.PASS", "riskEvaluation.state"]:
        if token not in coordinator:
            missing.append(f"V4IntelligenceCoordinator.kt:{token}")
    if "account = matchingSummary?.let" not in risk or "if (series == null) return null" not in risk:
        missing.append("dynamic risk context must fail closed without matching paper summary")
    facade = read("core/p23/src/main/kotlin/com/fot/core/p23/P23Facade.kt")
    if "activePaperSummary" not in facade:
        missing.append("P23Facade.activePaperSummary bridge missing")
    controller = read(f"{FEATURE}/AutonomousController.kt")
    if "facade.toolBackend.activePaperSummary = { paperEngine?.summary() }" not in controller:
        missing.append("AutonomousController active paper summary bridge missing")
    (fail if missing else ok)("risk-fail-closed", "; ".join(missing) if missing else "dynamic paper-session RiskContext, UNKNOWN fail-closed and precedence audit present")


def check_probability_and_ai() -> None:
    reasoning = read(f"{V4_CORE}/V4Reasoning.kt")
    ai = read(f"{V4_CORE}/V4Ai.kt")
    coordinator = read(f"{V4_CORE}/V4IntelligenceCoordinator.kt")
    missing: list[str] = []
    for token in ["CalibrationGate", "NO_CALIBRATION_RECORD", "estimatedProbability = null", "probability = null"]:
        if token not in reasoning:
            missing.append(f"V4Reasoning.kt:{token}")
    if "calibrationDecision.probability" not in coordinator:
        missing.append("coordinator must source probability only from CalibrationGate")
    for token in ["NOT_CONFIGURED", "toolCallsAllowed", "untrustedPromptInjectionMarkers", "authoritativeForDecision", "usedExternalModel = false"]:
        if token not in ai:
            missing.append(f"V4Ai.kt:{token}")
    combined = "\n".join(read(str(p.relative_to(ROOT))) for p in (ROOT / V4_CORE).glob("*.kt"))
    for token in ['status = "CONNECTED"', 'status = "VERIFIED"', "CONNECTED (", "VERIFIED ("]:
        if token in combined:
            missing.append(f"V4 source claims external provider status: {token}")
    (fail if missing else ok)("probability-and-ai-honesty", "; ".join(missing) if missing else "calibrated-probability gate enforced; external AI offline-first structured, tool-free and non-authoritative")


def check_contracts_evolution_memory_tools() -> None:
    runcards = read("core/p23/src/main/kotlin/com/fot/core/p23/agent/RunCards.kt")
    evolution = read(f"{V4_CORE}/V4Evolution.kt")
    registry = read("core/p23/src/main/kotlin/com/fot/core/p23/agent/ToolRegistry.kt")
    skills = read("core/p23/src/main/kotlin/com/fot/core/p23/agent/Skills.kt")
    contracts = read(f"{V4_CORE}/V4Contracts.kt")
    problems: list[str] = []
    for cat in ["VERIFIED_FINDING", "REJECTED_HYPOTHESIS", "INCONCLUSIVE_EXPERIMENT", "FAILED_EXPERIMENT", "UNTESTED_ASSUMPTION", "KNOWN_DATA_LIMITATION", "REGIME_SPECIFIC_FINDING", "STRATEGY_VERSION_HISTORY"]:
        if cat not in runcards:
            problems.append(f"memory category missing: {cat}")
    for token in ["VERIFIED_WITHOUT_RUN_CARD", "VERIFICATION_STATE_CONFLICT", "runCardReferences", "verifyIntegrity", "invalidationConditions", "confidenceSemantics"]:
        if token not in runcards:
            problems.append(f"memory contract missing: {token}")
    for gate in ["DATA_QUALITY", "BACKTEST_VALIDITY", "MIN_SAMPLE_SIZE", "REALISTIC_COSTS", "WALK_FORWARD", "OUT_OF_SAMPLE", "DRAWDOWN_POLICY", "SENSITIVITY", "MONTE_CARLO", "INDEPENDENT_CRITIC", "RISK_REVIEW", "HUMAN_APPROVAL"]:
        if gate not in evolution:
            problems.append(f"promotion gate missing: {gate}")
    for token in ["autoPromotionApplied: Boolean = false", "No automatic promotion", "OptimizationCancellation", "maxEvaluations", "maxGridCandidates", "maxRuntimeMs", "createDraftCandidate", "archiveVersion"]:
        if token not in evolution and token not in read("core/autonomous/src/main/kotlin/com/fot/core/autonomous/evolution/StrategyVersionStore.kt") and token not in read(f"{V4_CORE}/V4ResearchLoop.kt"):
            problems.append(f"evolution/optimizer token missing: {token}")
    for token in ["AVAILABLE", "CONFIGURED", "NOT_CONFIGURED", "UNSUPPORTED", "DISABLED", "DEGRADED", "FAILED", "enforceAgentAllowlist", "TOOL_NOT_ALLOWED_FOR_SPECIALIST", "capabilityReport"]:
        if token not in registry:
            problems.append(f"tool registry token missing: {token}")
    for token in ["inputContract", "outputContract", "timeoutMs", "resourceLimits", "failureBehavior", "auditRequirements"]:
        if token not in skills:
            problems.append(f"skill contract field missing: {token}")
    for token in ["CycleState", "ABSTAINED", "TIMED_OUT", "CANCELLED", "CalibrationGate", "ReasoningStage", "ConflictResolver", "EvidenceItem", "TimelineEventV4"]:
        if token not in contracts and token not in read(f"{V4_CORE}/V4Reasoning.kt"):
            problems.append(f"contract token missing: {token}")
    (fail if problems else ok)("contracts-evolution-memory-tools", "; ".join(problems) if problems else "8 memory categories, 12 gates, capability states, skill contracts and V4 contracts present")


def check_required_and_docs() -> None:
    problems: list[str] = []
    for rel in REQUIRED_FILES:
        if not (ROOT / rel).is_file():
            problems.append(f"missing {rel}")
    for name in REQUIRED_DOCS:
        p = ROOT / "fot-v4" / name
        minimum = 600 if name in {"10_FINAL_REPORT.md", "11_DELIVERY_RECORD.md"} else 400
        if not p.is_file() or p.stat().st_size < minimum:
            problems.append(f"missing or too small: fot-v4/{name}")
    for png in ["v4_command_center_desktop.png", "v4_command_center_phone.png"]:
        p = ROOT / "fot-v4" / "visual" / png
        if not p.is_file() or p.stat().st_size < 10_000:
            problems.append(f"missing or too small screenshot: fot-v4/visual/{png}")
    scan = read("tools/phase24/scan_phase24.py")
    if "check_no_duplicate_engines" not in scan:
        problems.append("scan script self-check failed")
    (fail if problems else ok)("required-files-docs-visual", "; ".join(problems) if problems else f"{len(REQUIRED_FILES)} required files, {len(REQUIRED_DOCS)} V4 docs and desktop/phone screenshots present")


def check_ui_and_workflow() -> None:
    ui = read(f"{FEATURE}/V4QuantScreens.kt")
    controller = read(f"{FEATURE}/AutonomousController.kt")
    workflow = read(".github/workflows/android-ci.yml")
    problems: list[str] = []
    for token in [
        "V4 Agent Command Center", "Activity Timeline", "Trace Explorer", "Specialist Workspace",
        "Strategy Evolution Studio", "Memory Explorer", "Profile A/B Comparison",
        "v4_run_cycle", "v4_run_research_loop", "v4_timeline_filter", "v4_trace_filter", "v4_specialist_filter",
        "v4_memory_filter", "v4_memory_symbol_filter", "v4_memory_timeframe_filter", "v4_memory_regime_filter",
        "v4_memory_strategy_filter", "v4_memory_verification_filter", "v4_memory_search_input",
        "v4_promotion_gates", "v4_profile_comparison",
    ]:
        if token not in ui:
            problems.append(f"UI missing view/control: {token}")
    if '"LIVE"' in ui:
        problems.append("V4 UI contains exact LIVE label")
    if "never auto" in ui.lower() or "no auto" in ui.lower() or "not promoted" in ui.lower():
        pass
    lines = ui.splitlines()
    for idx, line in enumerate(lines):
        if 'Text("LIVE"' in line or 'FotBadge("LIVE"' in line:
            problems.append(f"V4 UI exact LIVE label at line {idx + 1}")
    if "V4IntelligenceSections(controller, runAction)" not in read(f"{FEATURE}/QuantScreens.kt"):
        problems.append("V4 views not integrated into AiIntelligenceDestination")
    enum_match = re.search(r"enum class QuantDestination\([^)]*\)\s*\{(.*?)\n\}", controller, re.S)
    if not enum_match:
        problems.append("QuantDestination enum not found")
    else:
        # Phase 11 replaced the ten destinations by sections. V5-DEC-10 put them on the Research screen, in the areas Master AI, Research and Memory.
        entries = re.findall(r"^\s*[A-Z_]+\(\"[^\"]+\", \"([a-z_]+)\", DestinationGroup\.([A-Z_]+)[,)]", enum_match.group(1), re.M)
        if {hub for _, hub in entries} != {"MASTER_AI", "RESEARCH", "MEMORY"}:
            problems.append(f"every section must stand on Master AI, Research or Memory, found {entries}")
        missing = {"ai_intelligence", "backtest_lab", "strategy_lab", "template_studio", "learning_center", "paper_trading", "history_reports", "research_data"} - {tag for tag, _ in entries}
        if missing:
            problems.append(f"sections lost: {sorted(missing)}")
    for token in ["tools/phase24/scan_phase24.py", "tools/phase24/verify_artifacts.py", ":core:p23:test", "fot-v4/"]:
        if token not in workflow:
            problems.append(f"CI workflow missing {token}")
    (fail if problems else ok)("ui-destinations-workflow", "; ".join(problems) if problems else "V4 views stand on the screens they belong to, no section lost, CI wired")


def check_no_placeholders() -> None:
    hits: list[str] = []
    for path in sorted((ROOT / V4_CORE).glob("*.kt")) + [ROOT / FEATURE / "V4QuantScreens.kt"]:
        text = path.read_text(errors="ignore")
        if "TODO(" in text or "NotImplementedError" in text or 'error("Not implemented' in text:
            hits.append(path.relative_to(ROOT).as_posix())
    (fail if hits else ok)("no-placeholders", ", ".join(hits) if hits else "no TODO()/NotImplementedError placeholders in V4 production sources")


def main() -> int:
    for check in [
        check_secrets, check_no_live_execution, check_no_duplicate_engines, check_risk_fail_closed,
        check_probability_and_ai, check_contracts_evolution_memory_tools, check_required_and_docs,
        check_ui_and_workflow, check_no_placeholders,
    ]:
        check()
    print()
    print(f"RESULT: {'PASS' if not FAILURES else 'FAIL'} ({len(PASSES)} passed, {len(FAILURES)} failed)")
    return 0 if not FAILURES else 1


if __name__ == "__main__":
    sys.exit(main())
