#!/usr/bin/env python3
"""Phase 2.1 delivery guard scan (chart-first quant terminal).

Checks:
  1. Secret patterns absent from production sources, configs and workflows.
  2. No broker / live-trading SDK coordinates or order-execution entry points in new P2.1 code.
  3. The 20 D13 decisions remain UNDECIDED.
  4. New core engine modules and the chart terminal UI exist and are wired into settings.gradle.kts.
  5. Synthetic/demo labelling is present in the chart terminal; no hardcoded "LIVE" label in the terminal UI.
  6. Synthetic / unconfigured feeds can never produce a LIVE badge (feed identity + connection gating).
  7. No conventional login screen; app starts at the chart terminal route.
  8. P1 and P2 artifacts are preserved (decision register, P2 docs, P1 validator, 25-screen route catalogue).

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

TERMINAL_DIR = "feature/workspace/src/main/java/com/fot/feature/workspace/terminal"

P21_SOURCE_GLOBS = [
    "core/indicators/src/main/**/*",
    "core/strategy/src/main/**/*",
    "core/marketdata/src/main/**/*",
    "core/intelligence/src/main/**/*",
    "core/charts/src/main/kotlin/com/fot/core/charts/engine/**/*",
    "core/charts/src/main/kotlin/com/fot/core/charts/drawing/**/*",
    "core/charts/src/main/kotlin/com/fot/core/charts/orderflow/**/*",
    "core/charts/src/main/kotlin/com/fot/core/charts/template/**/*",
    f"{TERMINAL_DIR}/**/*",
]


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


def p21_sources() -> list[Path]:
    files: list[Path] = []
    for pattern in P21_SOURCE_GLOBS:
        for path in ROOT.glob(pattern):
            if path.is_file() and path.suffix in {".kt", ".kts"}:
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
    for path in p21_sources():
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
        ok("no-live-trading", "no broker/live-trading SDK coordinates; no order-execution entry points in P2.1 production code")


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


def check_modules_and_ui() -> None:
    settings = (ROOT / "settings.gradle.kts").read_text()
    missing_modules = [m for m in [":core:indicators", ":core:strategy", ":core:marketdata", ":core:intelligence"] if f'include("{m}")' not in settings]
    required_files = [
        "core/indicators/src/main/kotlin/com/fot/core/indicators/IndicatorRegistry.kt",
        "core/strategy/src/main/kotlin/com/fot/core/strategy/catalog/StrategyCatalog.kt",
        # The first backtest engine and walk-forward runner are gone. The screens run the shared engine through the adapter.
        "core/strategy/src/main/kotlin/com/fot/core/strategy/backtest/BacktestReport.kt",
        "core/strategy/src/main/kotlin/com/fot/core/strategy/walkforward/WalkForwardReport.kt",
        "core/autonomous/src/main/kotlin/com/fot/core/autonomous/execution/SharedExecutionEngine.kt",
        f"{TERMINAL_DIR}/SharedBacktestAdapter.kt",
        "core/marketdata/src/main/kotlin/com/fot/core/marketdata/MarketDataPipeline.kt",
        "core/marketdata/src/main/kotlin/com/fot/core/marketdata/MarketDataService.kt",
        "core/intelligence/src/main/kotlin/com/fot/core/intelligence/DeterministicEngine.kt",
        "core/intelligence/src/main/kotlin/com/fot/core/intelligence/AiRoles.kt",
        "core/charts/src/main/kotlin/com/fot/core/charts/engine/ChartEngine.kt",
        "core/charts/src/main/kotlin/com/fot/core/charts/drawing/ChartDrawings.kt",
        "core/charts/src/main/kotlin/com/fot/core/charts/orderflow/OrderFlow.kt",
        "core/charts/src/main/kotlin/com/fot/core/charts/template/ChartTemplates.kt",
        f"{TERMINAL_DIR}/TerminalController.kt",
        f"{TERMINAL_DIR}/ChartPaneView.kt",
        f"{TERMINAL_DIR}/ChartTerminalScreen.kt",
        f"{TERMINAL_DIR}/TerminalPanels.kt",
        f"{TERMINAL_DIR}/ChartTemplatesScreen.kt",
        f"{TERMINAL_DIR}/StrategyBuilderScreen.kt",
    ]
    missing_files = [f for f in required_files if not (ROOT / f).is_file()]
    problems = []
    if missing_modules:
        problems.append("missing modules: " + ", ".join(missing_modules))
    if missing_files:
        problems.append("missing files: " + ", ".join(missing_files))
    if problems:
        fail("p21-modules-and-ui", "; ".join(problems))
    else:
        ok("p21-modules-and-ui", "4 new core modules and chart terminal UI files exist and are registered")


def check_synthetic_labels() -> None:
    screen = (ROOT / f"{TERMINAL_DIR}/ChartTerminalScreen.kt").read_text()
    watchlist = (ROOT / f"{TERMINAL_DIR}/WatchlistPanel.kt").read_text()
    panels = watchlist + "".join((ROOT / f"{TERMINAL_DIR}/{name}.kt").read_text() for name in ("TerminalPanels", "TerminalPanelsExtra"))
    feed = (ROOT / "core/marketdata/src/main/kotlin/com/fot/core/marketdata/FeedModels.kt").read_text()
    problems: list[str] = []
    if "terminal_feed_badge" not in screen or ("statusBadge" not in screen and "feedBadge" not in screen):
        problems.append("chart terminal header does not render the feed badge")
    if "SYNTHETIC" not in screen:
        problems.append("chart terminal does not label synthetic/demo mode")
    if "NOT CONFIGURED" not in panels:
        problems.append("panels do not show NOT CONFIGURED for unavailable integrations")
    if '"DEMO"' not in watchlist or "made up" not in watchlist:
        problems.append("the watchlist does not label made-up prices")
    if re.search(r'"LIVE"', screen) or re.search(r'"LIVE"', panels):
        problems.append("hardcoded LIVE label in terminal UI")
    if '"SYNTHETIC DEMO FEED"' not in feed or '"NOT CONFIGURED"' not in feed:
        problems.append("feed badge labels missing")
    if problems:
        fail("synthetic-demo-labels", "; ".join(problems))
    else:
        ok("synthetic-demo-labels", "terminal shows feed badge (SYNTHETIC DEMO FEED), synthetic labels and NOT CONFIGURED for unavailable feeds")


def check_live_label_gating() -> None:
    feed = (ROOT / "core/marketdata/src/main/kotlin/com/fot/core/marketdata/FeedModels.kt").read_text()
    connection = (ROOT / "core/marketdata/src/main/kotlin/com/fot/core/marketdata/Connection.kt").read_text()
    service = (ROOT / "core/marketdata/src/main/kotlin/com/fot/core/marketdata/MarketDataService.kt").read_text()
    synth = (ROOT / "core/marketdata/src/main/kotlin/com/fot/core/marketdata/MarketDataProviders.kt").read_text()
    problems: list[str] = []
    if "sourceKind == DataSourceKind.LIVE_LICENSED && !isSynthetic" not in feed:
        problems.append("isLiveCapable must require a non-synthetic licensed feed")
    if "liveLabelAllowed(freshness: DataFreshness, connection: MarketConnectionState?)" not in feed:
        problems.append("liveLabelAllowed gating missing")
    if "state == MarketConnectionState.CONNECTED" not in connection:
        problems.append("connection LIVE gating missing")
    if "DataSourceKind.SYNTHETIC_DEMO" not in synth:
        problems.append("synthetic provider identity missing")
    if "liveLabelAllowed" not in service and "badgeFor" not in service:
        problems.append("service does not gate LIVE labels")
    text = feed + connection + synth
    if "CONNECTED" in synth and "DataSourceKind.NOT_CONFIGURED" not in synth:
        problems.append("unconfigured provider may be able to connect")
    if problems:
        fail("live-label-gating", "; ".join(problems))
    else:
        ok("live-label-gating", "LIVE label requires licensed non-synthetic identity + CONNECTED + fresh; synthetic/unconfigured feeds cannot show LIVE")


def check_no_login_and_start() -> None:
    app = (ROOT / "app/src/main/java/com/fot/app/FotApp.kt").read_text()
    problems: list[str] = []
    if "startDestination = TERMINAL_ROUTE" not in app:
        problems.append("app does not start on the chart terminal route")
    if re.search(r'composable\("(login|signin|sign_in|auth)"', app, re.I):
        problems.append("conventional login route present")
    if problems:
        fail("no-login-chart-first-start", "; ".join(problems))
    else:
        ok("no-login-chart-first-start", "no conventional login route; app starts at the chart terminal (TERMINAL_ROUTE)")


def check_preserved_artifacts() -> None:
    problems: list[str] = []
    p1_validator = ROOT / "fot-p1/tools/validate_p1.py"
    if not p1_validator.is_file():
        problems.append("P1 validator missing")
    screens = json.loads((ROOT / "fot-p1/registers/screens.json").read_text())
    if len(screens) != 25:
        problems.append(f"expected 25 canonical screens, found {len(screens)}")
    for rel in [
        "fot-p2/README.md",
        "fot-p2/01_P2_IMPLEMENTATION_REPORT.md",
        "fot-p2/10_DELIVERY_RECORD.md",
        "fot-p2/visual/screens/phone/scr02_workspace.png",
        "fot-p2/visual/screens/tablet/scr03_chart.png",
    ]:
        if not (ROOT / rel).is_file():
            problems.append(f"missing P2 artifact {rel}")
    app = (ROOT / "app/src/main/java/com/fot/app/FotApp.kt").read_text()
    for route in ["workspace", "chart", "terminal", "chart-templates", "strategy-builder"]:
        if f'"{route}"' not in app:
            problems.append(f"route '{route}' missing from FotApp.kt")
    if problems:
        fail("p1-p2-preserved", "; ".join(problems))
    else:
        ok("p1-p2-preserved", "P1 validator, decision/screen registers, P2 docs/screenshots and preserved workspace/chart routes present")


def main() -> int:
    for check in [
        check_secrets,
        check_no_live_trading,
        check_decisions_undecided,
        check_modules_and_ui,
        check_synthetic_labels,
        check_live_label_gating,
        check_no_login_and_start,
        check_preserved_artifacts,
    ]:
        check()
    print()
    print(f"RESULT: {'PASS' if not FAILURES else 'FAIL'} ({len(PASSES)} passed, {len(FAILURES)} failed)")
    return 0 if not FAILURES else 1


if __name__ == "__main__":
    sys.exit(main())
