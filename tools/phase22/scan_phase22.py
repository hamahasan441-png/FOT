#!/usr/bin/env python3
"""Phase 2.2 delivery guard scan (autonomous quant intelligence & strategy evolution).

Checks:
  1. Secret patterns absent from production sources, configs and workflows.
  2. No broker / live-trading SDK coordinates or order-execution entry points in P2.2 code.
  3. The 20 D13 decisions remain UNDECIDED.
  4. New core/feature modules exist, are registered and contain the required real components.
  5. Synthetic/unconfigured feeds can never be labelled LIVE; external AI is NOT CONFIGURED.
  6. Paper trading is simulated-only and pausable; no real-money execution path exists.
  7. Strategy promotion requires explicit human approval + confirmation phrase; pipelines never promote.
  8. P2.2 docs 00..09, README section, screenshots and preserved P2.1 artifacts exist.
  9. No placeholder/TODO implementations in P2.2 production sources.

Exit code 0 = all checks PASS.
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
FAILURES: list[str] = []
PASSES: list[str] = []

CORE_DIR = "core/autonomous/src/main/kotlin/com/fot/core/autonomous"
FEATURE_DIR = "feature/autonomous/src/main/java/com/fot/feature/autonomous"


def ok(name: str, detail: str = "") -> None:
    PASSES.append(f"{name}{': ' + detail if detail else ''}")
    print(f"PASS  {name}{' – ' + detail if detail else ''}")


def fail(name: str, detail: str) -> None:
    FAILURES.append(f"{name}: {detail}")
    print(f"FAIL  {name} – {detail}")


def production_files() -> list[Path]:
    files: list[Path] = []
    for pattern in [
        "app/src/main/**/*",
        "core/*/src/main/**/*",
        "feature/*/src/main/**/*",
        "spike/chartbench/src/main/**/*",
        "gradle/libs.versions.toml",
        "settings.gradle.kts",
        "build.gradle.kts",
        "app/build.gradle.kts",
        "core/*/build.gradle.kts",
        "feature/*/build.gradle.kts",
        "spike/*/build.gradle.kts",
        ".github/workflows/*.yml",
    ]:
        for path in ROOT.glob(pattern):
            if not path.is_file():
                continue
            rel = path.relative_to(ROOT).as_posix()
            if rel.endswith("lightweight-charts.standalone.production.js"):
                continue
            if rel.endswith("THIRD_PARTY_NOTICES.md") or rel.endswith("LICENSE.txt"):
                continue
            files.append(path)
    return files


def p22_sources() -> list[Path]:
    files: list[Path] = []
    for pattern in [f"{CORE_DIR}/**/*.kt", f"{FEATURE_DIR}/**/*.kt"]:
        for path in ROOT.glob(pattern):
            if path.is_file():
                files.append(path)
    return sorted(set(files))


def check_secrets() -> None:
    patterns = {
        "stripe-live-key": re.compile(r"sk_live_[A-Za-z0-9]{8,}"),
        "aws-access-key": re.compile(r"AKIA[0-9A-Z]{16}"),
        "private-key-block": re.compile(r"-----BEGIN (RSA |EC |DSA |OPENSSH )?PRIVATE KEY-----"),
        "hardcoded-client-secret": re.compile(r"(?i)client[_-]?secret\s*[:=]\s*[\"'][A-Za-z0-9_\-]{12,}[\"']"),
        "hardcoded-api-key": re.compile(r"(?i)api[_-]?key\s*[:=]\s*[\"'][A-Za-z0-9_\-]{16,}[\"']"),
        "google-api-key": re.compile(r"AIza[0-9A-Za-z_\-]{35}"),
        "github-token": re.compile(r"gh[pousr]_[A-Za-z0-9]{36}"),
    }
    hits: list[str] = []
    for path in production_files():
        if path.suffix not in {".kt", ".kts", ".xml", ".json", ".properties", ".html", ".js", ".toml", ".yml", ".yaml"}:
            continue
        text = path.read_text(errors="ignore")
        for name, pattern in patterns.items():
            if pattern.search(text):
                hits.append(f"{path.relative_to(ROOT).as_posix()} [{name}]")
    if hits:
        fail("secret-scan", "; ".join(hits))
    else:
        ok("secret-scan", "no key/token/private-key patterns in production sources, resources or workflows")


def check_no_live_trading() -> None:
    forbidden_gradle = [
        "alpaca", "ctrader", "oanda", "binance", "coinbase", "kraken", "ccxt",
        "ibkr", "interactivebrokers", "metatrader", "mt4", "mt5", "tradier", "ig-markets",
    ]
    offenders: list[str] = []
    for rel in ["gradle/libs.versions.toml", "settings.gradle.kts"]:
        low = (ROOT / rel).read_text().lower()
        for word in forbidden_gradle:
            if word in low:
                offenders.append(f"{rel}:{word}")
    for path in list(ROOT.glob("*/build.gradle.kts")) + list(ROOT.glob("core/*/build.gradle.kts")) + list(ROOT.glob("feature/*/build.gradle.kts")) + list(ROOT.glob("spike/*/build.gradle.kts")):
        low = path.read_text().lower()
        for word in forbidden_gradle:
            if word in low:
                offenders.append(f"{path.relative_to(ROOT).as_posix()}:{word}")
    execution = re.compile(r"\b(placeOrder|submitOrder|executeOrder|sendOrder|withdrawFunds|liveExecute|brokerClient)\s*\(")
    for path in p22_sources():
        text = path.read_text(errors="ignore")
        for match in execution.finditer(text):
            line_start = text.rfind("\n", 0, match.start()) + 1
            line = text[line_start:text.find("\n", match.start())]
            stripped = line.lstrip()
            if stripped.startswith("*") or stripped.startswith("//"):
                continue
            offenders.append(f"{path.relative_to(ROOT).as_posix()}:{match.group(1)}")
    if offenders:
        fail("no-live-trading", ", ".join(offenders))
    else:
        ok("no-live-trading", "no broker/live-trading SDK coordinates; no order-execution entry points in P2.2 production code")


def check_decisions_undecided() -> None:
    register = json.loads((ROOT / "fot-p1/registers/decision_register.json").read_text())
    if len(register) != 20:
        fail("d13-decisions-undecided", f"expected 20 decisions, found {len(register)}")
        return
    not_undecided = [f"{d['id']}={d['status']}" for d in register if d.get("status") != "UNDECIDED"]
    if not_undecided:
        fail("d13-decisions-undecided", ", ".join(not_undecided))
    else:
        ok("d13-decisions-undecided", "20/20 decisions remain UNDECIDED in fot-p1/registers/decision_register.json")


def check_modules_and_components() -> None:
    settings = (ROOT / "settings.gradle.kts").read_text()
    missing_modules = [m for m in [":core:autonomous", ":feature:autonomous"] if f'include("{m}")' not in settings]
    required_files = [
        f"{CORE_DIR}/execution/SharedExecutionEngine.kt",
        f"{CORE_DIR}/execution/PointInTime.kt",
        f"{CORE_DIR}/execution/ReplayStrategySession.kt",
        f"{CORE_DIR}/execution/BacktestLab.kt",
        f"{CORE_DIR}/execution/Metrics.kt",
        f"{CORE_DIR}/execution/WalkForwardOptimizer.kt",
        f"{CORE_DIR}/observer/MarketObserver.kt",
        f"{CORE_DIR}/research/HypothesisEngine.kt",
        f"{CORE_DIR}/research/ExperimentStore.kt",
        f"{CORE_DIR}/research/FailureIntelligence.kt",
        f"{CORE_DIR}/research/SuccessIntelligence.kt",
        f"{CORE_DIR}/evolution/ContinuousLearningPipeline.kt",
        f"{CORE_DIR}/evolution/LearningStore.kt",
        f"{CORE_DIR}/evolution/StrategyVersionStore.kt",
        f"{CORE_DIR}/ai/AiRoles.kt",
        f"{CORE_DIR}/ai/AiEngine.kt",
        f"{CORE_DIR}/ai/AdversarialCritic.kt",
        f"{CORE_DIR}/ai/RiskEngine.kt",
        f"{CORE_DIR}/paper/PaperTradingEngine.kt",
        f"{CORE_DIR}/template/TemplateOs.kt",
        f"{CORE_DIR}/orchestration/AutonomousOrchestrator.kt",
        f"{FEATURE_DIR}/AutonomousController.kt",
        f"{FEATURE_DIR}/QuantOsScreen.kt",
        f"{FEATURE_DIR}/QuantScreens.kt",
        f"{FEATURE_DIR}/QuantScreens2.kt",
    ]
    missing_files = [f for f in required_files if not (ROOT / f).is_file()]
    problems = []
    if missing_modules:
        problems.append("missing modules: " + ", ".join(missing_modules))
    if missing_files:
        problems.append("missing files: " + ", ".join(missing_files))
    if problems:
        fail("p22-modules-and-components", "; ".join(problems))
    else:
        ok("p22-modules-and-components", "core:autonomous and feature:autonomous exist with all required components")


def check_honesty_and_safety() -> None:
    problems: list[str] = []
    observer = (ROOT / f"{CORE_DIR}/observer/MarketObserver.kt").read_text()
    orchestrator = (ROOT / f"{CORE_DIR}/orchestration/AutonomousOrchestrator.kt").read_text()
    paper = (ROOT / f"{CORE_DIR}/paper/PaperTradingEngine.kt").read_text()
    versions = (ROOT / f"{CORE_DIR}/evolution/StrategyVersionStore.kt").read_text()
    pipeline = (ROOT / f"{CORE_DIR}/evolution/ContinuousLearningPipeline.kt").read_text()
    ui = "\n".join((ROOT / f"{FEATURE_DIR}/{name}").read_text() for name in ["QuantOsScreen.kt", "QuantScreens.kt", "QuantScreens2.kt", "SettingsCategories.kt", "AutonomousController.kt"])

    if "sanitizeFeedStatus" not in observer:
        problems.append("MarketObserver must sanitize feed status so synthetic data can never be LIVE")
    if "LIVE was requested" not in observer:
        problems.append("MarketObserver must warn when LIVE is requested for synthetic/unconfigured data")
    if "NOT CONFIGURED" not in orchestrator or "externalProviderStatus" not in orchestrator:
        problems.append("orchestrator must report external AI provider NOT CONFIGURED")
    if "simulatedOnly" not in paper or "fun pause(" not in paper or "fun resume(" not in paper:
        problems.append("paper engine must be simulated-only and pausable")
    if "PROMOTE_CONFIRMATION" not in versions or "promoteApprovedVersion" not in versions:
        problems.append("strategy version store must require explicit promotion confirmation")
    pipeline_calls = [ln for ln in pipeline.splitlines() if "promoteApprovedVersion" in ln and not ln.lstrip().startswith(("*", "//"))]
    if pipeline_calls:
        problems.append("continuous learning pipeline must never call promoteApprovedVersion")
    if "autoPromoted = true" in pipeline or "autoPromoted=true" in pipeline:
        problems.append("pipeline must never auto-promote")
    # Phase 11: the shell shows the one provenance badge on every screen (scan_shell.py), so the sections carry no second one.
    if "No order can reach a broker" not in ui or "NOT CONFIGURED" not in ui:
        problems.append("the sections must say that no order reaches a broker and which provider is NOT CONFIGURED")
    if re.search(r'"LIVE"', ui):
        problems.append("Quant OS UI must not contain a hardcoded LIVE label")
    if "terminal_open_quant_os" not in (ROOT / "feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartToolbox.kt").read_text():
        problems.append("chart terminal must expose the Quant OS entry button")
    app = (ROOT / "app/src/main/java/com/fot/app/FotApp.kt").read_text()
    if 'composable("quant-os")' not in app:
        problems.append("FotApp must register the quant-os route")
    if problems:
        fail("honesty-and-safety", "; ".join(problems))
    else:
        ok("honesty-and-safety", "synthetic feed honesty, NOT CONFIGURED external AI, simulated-only pausable paper trading, human-approval promotion guard and Quant OS entry are present")


def check_docs_and_artifacts() -> None:
    problems: list[str] = []
    required_docs = [
        "fot-p2.2/00_DISCOVERY_REPORT.md",
        "fot-p2.2/01_ARCHITECTURE.md",
        "fot-p2.2/02_IMPLEMENTATION_REPORT.md",
        "fot-p2.2/03_BACKTEST_AND_WALK_FORWARD.md",
        "fot-p2.2/04_AI_LEARNING_AND_FAILURE_ANALYSIS.md",
        "fot-p2.2/05_TEMPLATE_INTELLIGENCE.md",
        "fot-p2.2/06_TEST_AND_VERIFICATION_REPORT.md",
        "fot-p2.2/07_TRACEABILITY_MATRIX.md",
        "fot-p2.2/08_KNOWN_LIMITATIONS.md",
        "fot-p2.2/09_DELIVERY_RECORD.md",
    ]
    for rel in required_docs:
        if not (ROOT / rel).is_file():
            problems.append(f"missing doc {rel}")
    readme = (ROOT / "README.md").read_text()
    if "Phase 2.2" not in readme or "fot-p2.2" not in readme:
        problems.append("README does not document Phase 2.2")
    visual = list((ROOT / "fot-p2.2/visual").glob("p22_*.png"))
    if len(visual) < 13:
        problems.append(f"expected at least 13 P2.2 screenshots, found {len(visual)}")
    screens = json.loads((ROOT / "fot-p1/registers/screens.json").read_text())
    if len(screens) != 25:
        problems.append(f"expected 25 canonical screens, found {len(screens)}")
    for rel in ["fot-p2.1/README.md", "fot-p2.1/08_DELIVERY_RECORD.md", "fot-p2/README.md"]:
        if not (ROOT / rel).is_file():
            problems.append(f"missing preserved artifact {rel}")
    if problems:
        fail("docs-and-artifacts", "; ".join(problems))
    else:
        ok("docs-and-artifacts", "P2.2 docs 00..09, README section, 13+ screenshots and preserved P2/P2.1 artifacts present")


def check_no_placeholders() -> None:
    offenders: list[str] = []
    for path in p22_sources():
        text = path.read_text(errors="ignore")
        if "TODO(" in text or "NotImplementedError" in text or "error(\"Not implemented" in text:
            offenders.append(path.relative_to(ROOT).as_posix())
    if offenders:
        fail("no-placeholders", ", ".join(offenders))
    else:
        ok("no-placeholders", "no TODO()/NotImplementedError placeholders in P2.2 production sources")


def main() -> int:
    for check in [
        check_secrets,
        check_no_live_trading,
        check_decisions_undecided,
        check_modules_and_components,
        check_honesty_and_safety,
        check_docs_and_artifacts,
        check_no_placeholders,
    ]:
        check()
    print()
    print(f"RESULT: {'PASS' if not FAILURES else 'FAIL'} ({len(PASSES)} passed, {len(FAILURES)} failed)")
    return 0 if not FAILURES else 1


if __name__ == "__main__":
    sys.exit(main())
