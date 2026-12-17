#!/usr/bin/env python3
"""Phase 2.3 delivery guard scan (quant research, multi-agent intelligence & market data).

Checks:
  1. Secret patterns absent from P2.3 production sources, services, Gradle and workflows.
  2. No broker/live order execution entry points or Bitfinex private/account endpoints.
  3. Status honesty: CONNECTED/VERIFIED require live evidence; seed statuses never claim them.
  4. OpenRouter key stays in the gateway (never read in Android/core/feature sources).
  5. New Android UI has no exact "LIVE" label and shows honest configuration states.
  6. Service security/honesty guards (license gate, public-data boundary, parity limitation).
  7. Required modules, services, files and test sources exist.
  8. Required docs (13), README Phase 2.3 section and CI workflow wiring exist.
  9. No TODO/NotImplementedError placeholders in P2.3 production sources.

Exit code 0 = all checks PASS.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
FAILURES: list[str] = []
PASSES: list[str] = []

CORE_P23 = "core/p23/src/main/kotlin/com/fot/core/p23"
FEATURE_DIR = "feature/autonomous/src/main/java/com/fot/feature/autonomous"
GATEWAY_DIR = "services/gateway/src/main/kotlin/com/fot/services/gateway"

REQUIRED_DOCS = [
    "00_CANONICAL_STATE.md",
    "01_INTEGRATION_ARCHITECTURE.md",
    "02_VIBE_TRADING_ARCHITECTURE_REVIEW.md",
    "03_VECTORBT_RESEARCH_ADAPTER.md",
    "04_BITFINEX_GO_ADAPTER.md",
    "05_OPENROUTER_GATEWAY.md",
    "06_DUKASCOPY_INTEGRATION.md",
    "07_SHARED_MARKET_DATA_CONTRACT.md",
    "08_AGENT_TOOL_AND_SKILL_REGISTRY.md",
    "09_SECURITY_AND_INTEGRITY.md",
    "10_TEST_AND_ACCEPTANCE_EVIDENCE.md",
    "11_LIMITATIONS_AND_NOT_CONFIGURED.md",
    "12_DELIVERY_RECORD.md",
]


def ok(name: str, detail: str = "") -> None:
    PASSES.append(f"{name}{': ' + detail if detail else ''}")
    print(f"PASS  {name}{' – ' + detail if detail else ''}")


def fail(name: str, detail: str) -> None:
    FAILURES.append(f"{name}: {detail}")
    print(f"FAIL  {name} – {detail}")


def p23_production_files() -> list[Path]:
    files: list[Path] = []
    for pattern in [
        f"{CORE_P23}/**/*.kt",
        f"{FEATURE_DIR}/*.kt",
        "app/src/main/**/*",
        f"{GATEWAY_DIR}/*.kt",
        "services/dukascopy_ingestor/dukascopy_ingestor/**/*.py",
        "services/vectorbt_worker/vectorbt_worker/**/*.py",
        "services/bitfinex_adapter/*.go",
        "gradle/libs.versions.toml",
        "settings.gradle.kts",
        "build.gradle.kts",
        "app/build.gradle.kts",
        "core/p23/build.gradle.kts",
        "feature/autonomous/build.gradle.kts",
        "services/gateway/build.gradle.kts",
        ".github/workflows/*.yml",
    ]:
        for path in ROOT.glob(pattern):
            if not path.is_file():
                continue
            rel = path.relative_to(ROOT).as_posix()
            if path.name.endswith("_test.go") or "/tests/" in rel or "__pycache__" in rel:
                continue
            if rel.endswith("lightweight-charts.standalone.production.js") or rel.endswith("THIRD_PARTY_NOTICES.md") or rel.endswith("LICENSE.txt"):
                continue
            files.append(path)
    return sorted(set(files))


def service_main_files() -> list[Path]:
    files: list[Path] = []
    for pattern in [
        f"{CORE_P23}/**/*.kt",
        f"{FEATURE_DIR}/*.kt",
        "app/src/main/**/*.kt",
        f"{GATEWAY_DIR}/*.kt",
        "services/dukascopy_ingestor/dukascopy_ingestor/**/*.py",
        "services/vectorbt_worker/vectorbt_worker/**/*.py",
        "services/bitfinex_adapter/*.go",
    ]:
        for path in ROOT.glob(pattern):
            if not path.is_file():
                continue
            if path.name.endswith("_test.go") or "__pycache__" in path.as_posix():
                continue
            files.append(path)
    return sorted(set(files))


def check_secrets() -> None:
    patterns = {
        "stripe-live-key": re.compile(r"sk_live_[A-Za-z0-9]{8,}"),
        "openrouter-key": re.compile(r"sk-or-v1-[A-Za-z0-9]{16,}"),
        "aws-access-key": re.compile(r"AKIA[0-9A-Z]{16}"),
        "private-key-block": re.compile(r"-----BEGIN (RSA |EC |DSA |OPENSSH )?PRIVATE KEY-----"),
        "github-token": re.compile(r"gh[pousr]_[A-Za-z0-9]{36}"),
        "google-api-key": re.compile(r"AIza[0-9A-Za-z_\-]{35}"),
        "hardcoded-client-secret": re.compile(r"(?i)client[_-]?secret\s*[:=]\s*[\"'][A-Za-z0-9_\-]{16,}[\"']"),
        "hardcoded-api-key": re.compile(r"(?i)(api[_-]?key|access[_-]?token|bearer[_-]?token)\s*[:=]\s*[\"'][A-Za-z0-9_\-]{16,}[\"']"),
    }
    hits: list[str] = []
    for path in p23_production_files():
        if path.suffix not in {".kt", ".kts", ".xml", ".json", ".properties", ".toml", ".yml", ".yaml", ".go", ".py"}:
            continue
        text = path.read_text(errors="ignore")
        for name, pattern in patterns.items():
            if pattern.search(text):
                hits.append(f"{path.relative_to(ROOT).as_posix()} [{name}]")
    if hits:
        fail("secret-scan", "; ".join(hits))
    else:
        ok("secret-scan", "no key/token/private-key literals in P2.3 production sources, services, Gradle or workflows")


def check_no_live_execution() -> None:
    forbidden_gradle = [
        "alpaca", "ctrader", "oanda", "binance", "coinbase", "kraken", "ccxt",
        "ibkr", "interactivebrokers", "metatrader", "mt4", "mt5", "tradier", "ig-markets",
    ]
    offenders: list[str] = []
    for rel in ["gradle/libs.versions.toml", "settings.gradle.kts", "app/build.gradle.kts", "services/gateway/build.gradle.kts"]:
        low = (ROOT / rel).read_text().lower()
        for word in forbidden_gradle:
            if word in low:
                offenders.append(f"{rel}:{word}")
    execution = re.compile(r"\b(placeOrder|submitOrder|executeOrder|sendOrder|withdrawFunds|liveExecute|brokerClient)\s*\(")
    for path in service_main_files():
        text = path.read_text(errors="ignore")
        for match in execution.finditer(text):
            line_start = text.rfind("\n", 0, match.start()) + 1
            line = text[line_start:text.find("\n", match.start())]
            if line.lstrip().startswith(("*", "//", "#")):
                continue
            offenders.append(f"{path.relative_to(ROOT).as_posix()}:{match.group(1)}")
    bitfinex_private = [
        "/auth/", "order/new", "order/submit", "order/cancel", "order/update",
        "active-orders", "wallets", "NewAuthenticatedClient",
    ]
    for path in sorted((ROOT / "services/bitfinex_adapter").glob("*.go")):
        if path.name.endswith("_test.go"):
            continue
        text = path.read_text(errors="ignore")
        for token in bitfinex_private:
            if token in text:
                offenders.append(f"{path.relative_to(ROOT).as_posix()}:{token}")
    if offenders:
        fail("no-live-execution", ", ".join(offenders))
    else:
        ok("no-live-execution", "no order-execution entry points or Bitfinex private/account endpoints in P2.3 production sources")


def check_status_honesty() -> None:
    problems: list[str] = []
    status = (ROOT / f"{CORE_P23}/common/Status.kt").read_text()
    for token in ["requiresLiveEvidence", "liveEvidence", "evidenceRef", "ACCEPTED_LIMITATION"]:
        if token not in status:
            problems.append(f"Status.kt missing {token}")
    facade = (ROOT / f"{CORE_P23}/P23Facade.kt").read_text()
    if "private fun seedStatuses()" not in facade:
        problems.append("P23Facade seedStatuses missing")
    else:
        seed = facade.split("private fun seedStatuses()", 1)[1].split("// ------------------------------------------------------------------ status / config", 1)[0]
        if "IntegrationStatus.CONNECTED" in seed or "IntegrationStatus.VERIFIED" in seed:
            problems.append("seedStatuses must not claim CONNECTED or VERIFIED")
    if "OPENROUTER_API_KEY" in facade:
        problems.append("P23Facade must not read or reference the OpenRouter key environment variable")
    main = (ROOT / f"{GATEWAY_DIR}/Main.kt").read_text()
    if 'System.getenv("OPENROUTER_API_KEY")' not in main:
        problems.append("gateway Main.kt must read OPENROUTER_API_KEY from server environment")
    openrouter = (ROOT / f"{GATEWAY_DIR}/OpenRouterClient.kt").read_text()
    for token in ["data_collection", "zdr"]:
        if token not in openrouter:
            problems.append(f"OpenRouterClient.kt missing privacy token {token}")
    if problems:
        fail("status-and-secret-boundary", "; ".join(problems))
    else:
        ok("status-and-secret-boundary", "CONNECTED/VERIFIED require live evidence; seeds stay honest; OpenRouter key is read only in gateway Main.kt")


def check_no_openrouter_key_in_app_sources() -> None:
    hits: list[str] = []
    for path in service_main_files():
        rel = path.relative_to(ROOT).as_posix()
        if rel.startswith("services/"):
            continue
        if "OPENROUTER_API_KEY" in path.read_text(errors="ignore"):
            hits.append(rel)
    if hits:
        fail("no-openrouter-key-in-app", ", ".join(hits))
    else:
        ok("no-openrouter-key-in-app", "Android app, feature and core P2.3 sources never reference the server-side OpenRouter key variable")


def check_ui_honesty() -> None:
    problems: list[str] = []
    ui_files = [
        f"{FEATURE_DIR}/P23Screens.kt",
        f"{FEATURE_DIR}/AutonomousController.kt",
        f"{FEATURE_DIR}/QuantOsScreen.kt",
    ]
    for rel in ui_files:
        path = ROOT / rel
        if not path.is_file():
            problems.append(f"missing {rel}")
            continue
        text = path.read_text()
        if re.search(r'"LIVE"', text):
            problems.append(f"{rel} contains an exact LIVE label literal")
        if "TODO(" in text or "NotImplementedError" in text:
            problems.append(f"{rel} contains a placeholder")
    p23 = (ROOT / f"{FEATURE_DIR}/P23Screens.kt").read_text()
    for token in ["NOT CONFIGURED", "BLOCKED", "memory only", "simulated", "p23_honesty_strip", "p23_run_master_cycle"]:
        if token not in p23:
            problems.append(f"P23Screens.kt missing honesty/UI token: {token}")
    if problems:
        fail("ui-honesty", "; ".join(problems))
    else:
        ok("ui-honesty", "Research & Data UI has no exact LIVE label, shows honest statuses, memory-only token text and simulated-only wording")


def check_service_guards() -> None:
    problems: list[str] = []
    bitfinex_model = (ROOT / "services/bitfinex_adapter/model.go").read_text()
    if "public market data only" not in bitfinex_model:
        problems.append("Bitfinex model.go must state the public market-data-only boundary")
    bitfinex_readme = (ROOT / "services/bitfinex_adapter/README.md").read_text()
    if "NOT CONFIGURED" not in bitfinex_readme or "NOT TESTED" not in bitfinex_readme:
        problems.append("Bitfinex README must record NOT CONFIGURED / NOT TESTED live status")
    ingestor = (ROOT / "services/dukascopy_ingestor/dukascopy_ingestor/ingestor.py").read_text()
    for token in ["FOT_DUKASCOPY_LICENSE_CONFIRMED", "No request was made", "normalized_csv_path", "Parquet normalization NOT_CONFIGURED"]:
        if token not in ingestor:
            problems.append(f"Dukascopy ingestor missing {token}")
    worker = (ROOT / "services/vectorbt_worker/vectorbt_worker/worker.py").read_text()
    if "INCONCLUSIVE" not in worker:
        problems.append("VectorBT worker must mark real-mode parity INCONCLUSIVE")
    research = (ROOT / f"{CORE_P23}/research/ResearchContracts.kt").read_text()
    if "UNSUPPORTED" not in research:
        problems.append("VectorBT adapter contracts must expose UNSUPPORTED status")
    if problems:
        fail("service-guards", "; ".join(problems))
    else:
        ok("service-guards", "Dukascopy license gate and CSV/Parquet honesty, Bitfinex public-only boundary, VectorBT UNSUPPORTED/INCONCLUSIVE guards present")


def check_required_files() -> None:
    settings = (ROOT / "settings.gradle.kts").read_text()
    problems: list[str] = []
    for module in [":core:p23", ":services:gateway"]:
        if f'include("{module}")' not in settings:
            problems.append(f"settings.gradle.kts missing include({module})")
    required = [
        f"{CORE_P23}/P23Facade.kt",
        f"{CORE_P23}/marketdata/MarketDataContracts.kt",
        f"{CORE_P23}/marketdata/MarketDataRouter.kt",
        f"{CORE_P23}/marketdata/DataQualityEngine.kt",
        f"{CORE_P23}/ai/AiContracts.kt",
        f"{CORE_P23}/ai/GatewayTransport.kt",
        f"{CORE_P23}/ai/ModelRouter.kt",
        f"{CORE_P23}/ai/CostAndAudit.kt",
        f"{CORE_P23}/research/ResearchContracts.kt",
        f"{CORE_P23}/agent/ToolRegistry.kt",
        f"{CORE_P23}/agent/Skills.kt",
        f"{CORE_P23}/agent/RunCards.kt",
        f"{CORE_P23}/agent/MasterTrader.kt",
        f"{CORE_P23}/integrity/IntegrityGuardian.kt",
        f"{CORE_P23}/storage/P23JsonStore.kt",
        f"{CORE_P23}/common/Status.kt",
        f"{GATEWAY_DIR}/OpenRouterClient.kt",
        f"{GATEWAY_DIR}/GatewayService.kt",
        f"{GATEWAY_DIR}/GatewayHttpServer.kt",
        f"{GATEWAY_DIR}/Main.kt",
        "services/gateway/src/test/kotlin/com/fot/services/gateway/GatewayServiceTest.kt",
        f"{FEATURE_DIR}/P23Screens.kt",
        "app/src/test/java/com/fot/app/P23ControllerTest.kt",
        "app/src/test/java/com/fot/app/P23UiTest.kt",
        "services/dukascopy_ingestor/dukascopy_ingestor/bi5.py",
        "services/dukascopy_ingestor/dukascopy_ingestor/ingestor.py",
        "services/dukascopy_ingestor/tests/test_bi5.py",
        "services/dukascopy_ingestor/tests/test_ingestor.py",
        "services/vectorbt_worker/vectorbt_worker/worker.py",
        "services/vectorbt_worker/vectorbt_worker/__main__.py",
        "services/vectorbt_worker/tests/test_worker.py",
        "services/bitfinex_adapter/go.mod",
        "services/bitfinex_adapter/model.go",
        "services/bitfinex_adapter/quality.go",
        "services/bitfinex_adapter/book.go",
        "services/bitfinex_adapter/rest_client.go",
        "services/bitfinex_adapter/ws.go",
        "services/bitfinex_adapter/adapter_test.go",
        "core/p23/src/test/kotlin/com/fot/core/p23/MarketDataContractTest.kt",
        "core/p23/src/test/kotlin/com/fot/core/p23/AiGatewayCoreTest.kt",
        "core/p23/src/test/kotlin/com/fot/core/p23/AgentToolRegistryTest.kt",
        "core/p23/src/test/kotlin/com/fot/core/p23/ResearchContractsTest.kt",
        "core/p23/src/test/kotlin/com/fot/core/p23/MasterTraderTest.kt",
        "core/p23/src/test/kotlin/com/fot/core/p23/IntegrityGuardianTest.kt",
    ]
    for rel in required:
        if not (ROOT / rel).is_file():
            problems.append(f"missing {rel}")
    if problems:
        fail("required-files", "; ".join(problems))
    else:
        ok("required-files", "core:p23, gateway, Dukascopy ingestor, VectorBT worker, Bitfinex adapter, Android integration and tests present")


def check_docs_and_workflow() -> None:
    problems: list[str] = []
    for name in REQUIRED_DOCS:
        path = ROOT / "fot-p2.3" / name
        if not path.is_file() or path.stat().st_size < 300:
            problems.append(f"missing or too small: fot-p2.3/{name}")
    readme = (ROOT / "README.md").read_text()
    if "Phase 2.3" not in readme or "fot-p2.3" not in readme:
        problems.append("README missing Phase 2.3 section or fot-p2.3 link")
    workflow = (ROOT / ".github/workflows/android-ci.yml").read_text()
    for token in [
        "feat/p2-3-quant-ai-market-data-infrastructure",
        "tools/phase23/scan_phase23.py",
        "tools/phase23/verify_artifacts.py",
        ":core:p23:test",
        ":services:gateway:test",
        "services/dukascopy_ingestor",
        "services/vectorbt_worker",
        "services/bitfinex_adapter",
        "go test ./...",
        "fot-p2.3/",
    ]:
        if token not in workflow:
            problems.append(f"workflow missing {token}")
    if problems:
        fail("docs-and-workflow", "; ".join(problems))
    else:
        ok("docs-and-workflow", "13 P2.3 docs, README section and CI wiring for P2.3 services/guards present")


def check_no_placeholders() -> None:
    offenders: list[str] = []
    for path in service_main_files():
        text = path.read_text(errors="ignore")
        if "TODO(" in text or "NotImplementedError" in text or 'error("Not implemented' in text:
            offenders.append(path.relative_to(ROOT).as_posix())
    if offenders:
        fail("no-placeholders", ", ".join(offenders))
    else:
        ok("no-placeholders", "no TODO()/NotImplementedError placeholders in P2.3 production sources")


def main() -> int:
    for check in [
        check_secrets,
        check_no_live_execution,
        check_status_honesty,
        check_no_openrouter_key_in_app_sources,
        check_ui_honesty,
        check_service_guards,
        check_required_files,
        check_docs_and_workflow,
        check_no_placeholders,
    ]:
        check()
    print()
    print(f"RESULT: {'PASS' if not FAILURES else 'FAIL'} ({len(PASSES)} passed, {len(FAILURES)} failed)")
    return 0 if not FAILURES else 1


if __name__ == "__main__":
    sys.exit(main())
