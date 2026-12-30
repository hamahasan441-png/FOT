#!/usr/bin/env python3
"""V5 N02 — static guard: every route renders inside the app shell with its one provenance badge.

Replaces per-screen honesty *strings* with a check on the honesty *components* (prompt N02 §6.5).
The rule is not weakened: the older phase scans still run, and this scan fails when

1. ``FotTopBar`` (core/designsystem/.../components/Shell.kt) does not render ``FotProvenanceBadge``
   unconditionally (missing, commented out, or inside an ``if``/``when``);
2. ``FotTopBar`` does not render ``FotRiskStateChip`` unconditionally;
3. ``FotApp.kt`` does not call ``ShellTopBar(`` and ``ShellStatusBar(`` exactly once each, outside any
   ``if`` but the one of the full chart (V5-DEC-10) and of the OMEGA Lab, whose own line must name the source of the prices, in the composable that hosts the app's only ``NavHost(``;
4. ``FotApp.kt`` has more than one ``NavHost(`` (a route outside the shell), or a ``composable(`` route
   registered after the shell's closing status bar;
5. the shell's provenance is not taken from ``ShellPresentation.provenance(status.provenance)``, i.e.
   from ``ShellProvenancePolicy``;
6. ``ShellProvenancePolicy`` no longer maps SYNTHETIC to SYNTHETIC and FIXTURE to FIXTURE;
7. any feature or app source outside the shell mapping hard-codes ``FotProvenance.LIVE`` /
   ``FotProvenance.DELAYED`` or renders a second ``FotProvenanceBadge``.

Usage:
  python3 tools/v5/scan_shell.py              # CI
  python3 tools/v5/scan_shell.py --root DIR   # tests (proof runs on a mutated copy)

Reads files only; no network.
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

SHELL = "core/designsystem/src/main/java/com/fot/core/designsystem/components/Shell.kt"
APP = "app/src/main/java/com/fot/app/FotApp.kt"
POLICY = "core/model/src/main/kotlin/com/fot/core/model/shell/FotShell.kt"
MAPPING = "app/src/main/java/com/fot/app/shell/ShellStatusSource.kt"


def strip_comments(text: str) -> str:
    """Drops comments and blanks string/char literals (their braces must not count)."""
    text = re.sub(r'"""(?:.|\n)*?"""|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\'\\])\'', '""', text)
    text = re.sub(r"/\*.*?\*/", lambda m: "\n" * m.group(0).count("\n"), text, flags=re.S)
    return "\n".join(re.sub(r"//.*$", "", line) for line in text.splitlines())


def function_body(text: str, name: str) -> str | None:
    """The brace-balanced body of `fun name(`; None when absent."""
    m = re.search(r"\bfun\s+(?:\w+\.)?" + re.escape(name) + r"\s*\(", text)
    if not m:
        return None
    # skip the parameter list: find the '{' that follows the closing ')' of the signature
    depth_paren = 0
    j = m.end() - 1
    while j < len(text):
        c = text[j]
        if c == "(":
            depth_paren += 1
        elif c == ")":
            depth_paren -= 1
            if depth_paren == 0:
                break
        j += 1
    i = text.find("{", j)
    if i < 0:
        return None
    depth = 0
    for k in range(i, len(text)):
        if text[k] == "{":
            depth += 1
        elif text[k] == "}":
            depth -= 1
            if depth == 0:
                return text[i + 1:k]
    return None


def conditional_depth(body: str, index: int) -> int:
    """How many open blocks introduced by if/when/else/?.let enclose `index` in `body`."""
    stack: list[bool] = []
    for m in re.finditer(r"[{}]", body[:index]):
        if m.group(0) == "{":
            head = body[max(0, m.start() - 80):m.start()]
            stack.append(bool(re.search(r"(\bif\s*\(.*\)|\bwhen\b.*|\belse|\?\.let|->)\s*$", head.splitlines()[-1] if head.splitlines() else "")))
        elif stack:
            stack.pop()
    braced = sum(1 for s in stack if s)
    # A brace-less guard on the same statement or the line before: `if (x) Call(`, `x?.let { Call(`.
    line_start = body.rfind("\n", 0, index) + 1
    prefix = body[line_start:index]
    prev = body[:line_start].rstrip("\n").splitlines()[-1:] or [""]
    inline = bool(re.search(r"\bif\s*\(|\belse\b|->|\?\.let|&&|\|\||\?:", prefix)) or bool(
        re.match(r"^\s*(if\s*\(.*\)|else)\s*$", prev[0]))
    return braced + (1 if inline else 0)


# V5-DEC-10: the full chart hides the bars, and so does the Lab, which the OMEGA contract (section 2) asks for on the whole
# screen. These are the only two cases, and in both a line above the chart still names the source of the prices.
FULL_CHART = re.compile(r"\bval wholeChart = terminalController\.immersive && currentRoute == TERMINAL_ROUTE\b")
FULL_SCREEN = re.compile(r"\bval fullChart = wholeChart \|\| currentRoute == FotDestinations\.LAB_ROUTE\s*$", re.M)
CHART = "feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartTerminalScreen.kt"
LAB_CHART = "feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartTerminalBody.kt"
LAB = "feature/autonomous/src/main/java/com/fot/feature/autonomous/OmegaLabScreen.kt"
LAB_MARKET = str(Path(LAB).with_name("LabChart.kt"))
LAB_REPLAY = str(Path(LAB).with_name("LabLevelReplay.kt"))


def full_chart_problems(root: Path, host: str) -> list[str]:
    """Checks the two cases in which the bars may be hidden; empty when the bars are never hidden."""
    if "if (!fullChart)" not in host:
        return []
    problems = []
    if not FULL_CHART.search(host) or not FULL_SCREEN.search(host):
        problems.append(f"{APP}: only the full chart of the terminal route and the Lab may hide the bars")

    # The label is a string, so only the comments go here.
    def read(rel: str) -> str:
        path = root / rel
        return re.sub(r"^\s*//.*$", "", path.read_text(encoding="utf-8"), flags=re.M) if path.is_file() else ""

    chart = read(CHART)
    source = re.search(r"fun PriceSource\(.*?^\)", chart, re.S | re.M)
    names = source is not None and "isSynthetic) \"SYNTHETIC DEMO\" else controller.feedBadge(" in source.group(0)
    if not names or "if (immersive) FullChartLine(" not in chart or not always(chart, "FullChartLine", "PriceSource("):
        problems.append(f"{CHART}: the line of the full chart must name the source of the prices")
    # A mission and a campaign give their chart to one frame, which places it in both orientations. Every one of them,
    # and the recorded replay, must go through the shared chart with the unconditional provenance label. None may drive
    # the live terminal.
    source_lab = strip_comments(read(LAB))
    lab = function_body(source_lab, "OmegaLabScreen") or ""
    campaign = function_body(source_lab, "CampaignLab") or ""
    frame = function_body(source_lab, "LabFrame") or ""
    market = function_body(strip_comments(read(LAB_MARKET)), "LabChart") or ""
    replay = function_body(strip_comments(read(LAB_REPLAY)), "LabLevelReplay") or ""
    if (not names or not always(read(LAB_CHART), "ResearchChart", "PriceSource(")
            or any(body.count("LabChart(controller, m,") != 1 or body.count("LabFrame(") != 1 for body in (lab, campaign))
            or len(re.findall(r"\bchart\(Modifier", frame)) != 2 or "LabLevelReplay(controller," not in lab
            or "val pane = controller.labTerminal" not in market or "ResearchChart(pane," not in market
            or "controller.newPlaybackPane()" not in replay or "ResearchChart(terminal," not in replay
            or any("FotChartPane(" in body or "controller.terminal" in body for body in (lab, campaign, frame, market, replay))):
        problems.append(f"{LAB}: the chart of the Lab must name the source of the prices")
    return problems


def always(source: str, function: str, call: str) -> bool:
    """True when [function] makes [call] and no condition stands before it."""
    body = function_body(source, function) or ""
    at = body.find(call)
    return at >= 0 and conditional_depth(body, at) == 0


def check(root: Path) -> list[str]:
    problems: list[str] = []
    try:
        shell = strip_comments((root / SHELL).read_text(encoding="utf-8"))
        app = strip_comments((root / APP).read_text(encoding="utf-8"))
        policy = strip_comments((root / POLICY).read_text(encoding="utf-8"))
    except OSError as e:
        return [f"missing shell source: {e}"]

    top = function_body(shell, "FotTopBar")
    if top is None:
        problems.append(f"{SHELL}: fun FotTopBar not found")
    else:
        for comp in ("FotProvenanceBadge(", "FotRiskStateChip("):
            idx = top.find(comp)
            if idx < 0:
                problems.append(f"{SHELL}: FotTopBar must render {comp[:-1]}")
            elif conditional_depth(top, idx) > 0:
                problems.append(f"{SHELL}: FotTopBar renders {comp[:-1]} conditionally; it must always be shown")
        line = next((ln for ln in top.splitlines() if "FotProvenanceBadge(" in ln), "")
        if line and re.search(r"\bif\s*\(", line):
            problems.append(f"{SHELL}: FotTopBar renders FotProvenanceBadge conditionally; it must always be shown")

    if len(re.findall(r"\bNavHost\s*\(", app)) != 1:
        problems.append(f"{APP}: exactly one NavHost( is allowed so every route renders inside the shell")
    host = function_body(app, "FotApp") or ""
    full_chart = full_chart_problems(root, host)
    problems += full_chart
    if not full_chart:
        host = re.sub(r"if \(!fullChart\) (?=Shell(?:TopBar|StatusBar)\()", "", host)
    for call in ("ShellTopBar(", "ShellStatusBar("):
        n = len(re.findall(r"\b" + re.escape(call), host))
        if n != 1:
            problems.append(f"{APP}: FotApp must call {call[:-1]} exactly once (found {n})")
            continue
        if conditional_depth(host, host.find(call)) > 0:
            problems.append(f"{APP}: {call[:-1]} is called conditionally; it must render on every route")
    nav_i, status_i = host.find("NavHost("), host.find("ShellStatusBar(")
    top_i = host.find("ShellTopBar(")
    if nav_i >= 0 and top_i >= 0 and status_i >= 0 and not (top_i < nav_i < status_i):
        problems.append(f"{APP}: the NavHost must sit between ShellTopBar and ShellStatusBar")
    if status_i >= 0 and re.search(r"\bcomposable\s*\(", host[status_i:]):
        problems.append(f"{APP}: a composable( route is registered outside the shell")

    bar = function_body(app, "ShellTopBar")
    if bar is None or "ShellPresentation.provenance(status.provenance)" not in bar:
        problems.append(f"{APP}: the top bar's provenance must come from ShellPresentation.provenance(status.provenance)")

    for src in ("ShellDataSource.SYNTHETIC -> ShellProvenance.SYNTHETIC", "ShellDataSource.FIXTURE -> ShellProvenance.FIXTURE"):
        if src not in policy:
            problems.append(f"{POLICY}: ShellProvenancePolicy must keep '{src}'")

    for base in ("feature", "app/src/main"):
        for path in sorted((root / base).rglob("*.kt")):
            rel = path.relative_to(root).as_posix()
            if "/build/" in rel or "/src/test/" in rel or rel == MAPPING:
                continue
            text = strip_comments(path.read_text(encoding="utf-8", errors="replace"))
            if re.search(r"FotProvenance\.(LIVE|DELAYED)\b", text):
                problems.append(f"{rel}: hard-coded FotProvenance.LIVE/DELAYED outside the shell mapping")
            if "FotProvenanceBadge(" in text:
                problems.append(f"{rel}: renders a second FotProvenanceBadge; the shell owns the one badge")
    return problems


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[2])
    args = parser.parse_args(argv)
    problems = check(args.root)
    if problems:
        print("FAIL shell guard:")
        for p in problems:
            print(f"  - {p}")
        return 1
    print("PASS shell guard: every route renders inside the shell with one provenance badge, risk chip and status bar")
    return 0


if __name__ == "__main__":
    sys.exit(main())
