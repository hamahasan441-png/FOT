#!/usr/bin/env python3
"""V5 G03 — static enforcement of design tokens (fot-v5/prompts/G_governance_and_qa.md §G03).

Counts design-token bypasses per file in feature modules and in core/designsystem outside its
theme files, and compares them with tools/v5/token_allowlist.json. The allowlist can only shrink:

* a file whose count of any kind goes up            -> FAIL
* a file with violations that is not in the allowlist -> FAIL
* a count that goes down                             -> PASS, the reduction is printed
* an allowlisted file that no longer exists          -> ignored (noted)

Kinds: literal ``.sp``; literal ``.dp`` (except ``0.dp`` and the hairline ``1.dp``); ``Color(0x``;
``screenWidthDp``; system fonts (``FontFamily.SansSerif`` / ``FontFamily.Monospace``). Comments and
string literals are not counted. Test sources and generated sources (``build/``) are not scanned.

Usage:
  python3 tools/v5/scan_tokens.py            # check against the allowlist (CI)
  python3 tools/v5/scan_tokens.py --update   # rewrite the allowlist from current counts (ratchet)
  python3 tools/v5/scan_tokens.py --root DIR --allowlist FILE   # tests

Reads files only; no network.
"""
from __future__ import annotations

import argparse
import json
import re
import sys
import time
from pathlib import Path

KINDS = ("sp", "dp", "color", "screenWidthDp", "systemFont")

ALTERNATIVES = {
    "sp": "a type token (FotTheme.tokens.type.* / MaterialTheme.typography.*)",
    "dp": "a space, radius or layout token (FotTheme.tokens.space.* / .radius.* / .layout.*)",
    "color": "a colour token (FotTheme.tokens.colors.* / FotTheme.tokens.chart.*)",
    "screenWidthDp": "the window class (currentFotWindowClass() / FotWidthClass.forWidth)",
    "systemFont": "the type tokens' font family (FotTheme.tokens.type.*)",
}

_NUM = r"(?<![\w.])\d+(?:\.\d+)?[fF]?"
PATTERNS = {
    "sp": re.compile(_NUM + r"\.sp\b"),
    "dp": re.compile(r"(?<![\w.])(\d+(?:\.\d+)?)[fF]?\.dp\b"),
    "color": re.compile(r"\bColor\(\s*0x"),
    "screenWidthDp": re.compile(r"\bscreenWidthDp\b"),
    "systemFont": re.compile(r"\bFontFamily\.(?:SansSerif|Monospace)\b"),
}

ALLOWED_DP = {0.0, 1.0}
THEME_DIR = "core/designsystem/src/main/java/com/fot/core/designsystem/theme/"
DEFAULT_ALLOWLIST = Path(__file__).resolve().parent / "token_allowlist.json"


def strip_comments_and_strings(src: str) -> str:
    """Blanks Kotlin comments and string literals (keeping line breaks) so they are not counted."""
    out: list[str] = []
    i, n = 0, len(src)
    while i < n:
        c = src[i]
        nxt = src[i + 1] if i + 1 < n else ""
        if c == "/" and nxt == "/":
            j = src.find("\n", i)
            j = n if j < 0 else j
            i = j
        elif c == "/" and nxt == "*":
            j = src.find("*/", i + 2)
            j = n if j < 0 else j + 2
            out.append("\n" * src.count("\n", i, j))
            i = j
        elif src.startswith('"""', i):
            j = src.find('"""', i + 3)
            j = n if j < 0 else j + 3
            out.append('""' + "\n" * src.count("\n", i, j))
            i = j
        elif c == '"':
            j = i + 1
            while j < n and src[j] != '"' and src[j] != "\n":
                j += 2 if src[j] == "\\" else 1
            i = min(j + 1, n)
            out.append('""')
        elif c == "'":
            j = i + 1
            while j < n and src[j] != "'" and src[j] != "\n":
                j += 2 if src[j] == "\\" else 1
            i = min(j + 1, n)
            out.append("' '")
        else:
            out.append(c)
            i += 1
    return "".join(out)


def count_violations(text: str) -> dict[str, int]:
    code = strip_comments_and_strings(text.replace("\r\n", "\n").replace("\r", "\n"))
    counts = {k: 0 for k in KINDS}
    counts["sp"] = len(PATTERNS["sp"].findall(code))
    counts["dp"] = sum(1 for m in PATTERNS["dp"].finditer(code) if float(m.group(1)) not in ALLOWED_DP)
    counts["color"] = len(PATTERNS["color"].findall(code))
    counts["screenWidthDp"] = len(PATTERNS["screenWidthDp"].findall(code))
    counts["systemFont"] = len(PATTERNS["systemFont"].findall(code))
    return counts


def scanned_files(root: Path) -> list[Path]:
    files: list[Path] = []
    for base in sorted(root.glob("feature/*/src/main")) + [root / "core/designsystem/src/main"]:
        if not base.is_dir():
            continue
        for p in sorted(base.rglob("*.kt")):
            rel = p.relative_to(root).as_posix()
            if "/build/" in rel or rel.startswith(THEME_DIR):
                continue
            files.append(p)
    return files


def scan(root: Path) -> dict[str, dict[str, int]]:
    result: dict[str, dict[str, int]] = {}
    for p in scanned_files(root):
        counts = count_violations(p.read_text(encoding="utf-8", errors="replace"))
        if any(counts.values()):
            result[p.relative_to(root).as_posix()] = counts
    return result


def load_allowlist(path: Path) -> dict[str, dict[str, int]]:
    data = json.loads(path.read_text(encoding="utf-8"))
    if data.get("version") != 1:
        raise SystemExit(f"Unsupported allowlist version in {path}: {data.get('version')}")
    return {f: {k: int(v.get(k, 0)) for k in KINDS} for f, v in data.get("files", {}).items()}


def write_allowlist(path: Path, current: dict[str, dict[str, int]]) -> None:
    data = {"version": 1, "files": {f: current[f] for f in sorted(current)}}
    path.write_text(json.dumps(data, indent=2, sort_keys=False) + "\n", encoding="utf-8")


def compare(current: dict[str, dict[str, int]], allowed: dict[str, dict[str, int]], root: Path) -> tuple[list[str], list[str], list[str]]:
    failures: list[str] = []
    reductions: list[str] = []
    notes: list[str] = []
    for f in sorted(current):
        counts = current[f]
        if f not in allowed:
            kinds = ", ".join(f"{k}={v}" for k, v in counts.items() if v)
            hints = "; ".join(f"{k}: use {ALTERNATIVES[k]}" for k, v in counts.items() if v)
            failures.append(f"NEW FILE WITH VIOLATIONS {f}: {kinds}. Replace with tokens ({hints}).")
            continue
        for k in KINDS:
            now, was = counts[k], allowed[f][k]
            if now > was:
                failures.append(f"INCREASE {f}: {k} {was} -> {now} (+{now - was}). Use {ALTERNATIVES[k]} instead.")
            elif now < was:
                reductions.append(f"reduced {f}: {k} {was} -> {now}")
    for f in sorted(allowed):
        if f in current:
            continue
        if not (root / f).exists():
            notes.append(f"allowlisted file no longer exists (ignored): {f}")
        else:
            for k in KINDS:
                if allowed[f][k]:
                    reductions.append(f"reduced {f}: {k} {allowed[f][k]} -> 0")
    return failures, reductions, notes


def totals(counts: dict[str, dict[str, int]]) -> dict[str, int]:
    return {k: sum(c[k] for c in counts.values()) for k in KINDS}


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[2])
    ap.add_argument("--allowlist", type=Path, default=DEFAULT_ALLOWLIST)
    ap.add_argument("--update", action="store_true", help="rewrite the allowlist from current counts")
    args = ap.parse_args(argv)

    started = time.monotonic()
    current = scan(args.root)
    if args.update:
        write_allowlist(args.allowlist, current)
        t = totals(current)
        print(f"Allowlist written: {args.allowlist} ({len(current)} files; " + ", ".join(f"{k}={v}" for k, v in t.items()) + ")")
        return 0
    if not args.allowlist.exists():
        print(f"RESULT: FAIL — allowlist missing: {args.allowlist} (run with --update once)")
        return 1
    allowed = load_allowlist(args.allowlist)
    failures, reductions, notes = compare(current, allowed, args.root)
    t_now, t_allowed = totals(current), totals({f: v for f, v in allowed.items() if (args.root / f).exists()})
    print("V5 G03 token scan — kinds: " + ", ".join(KINDS))
    print("  current : " + ", ".join(f"{k}={t_now[k]}" for k in KINDS) + f" in {len(current)} files")
    print("  allowed : " + ", ".join(f"{k}={t_allowed[k]}" for k in KINDS))
    for line in notes:
        print("  note: " + line)
    for line in reductions:
        print("  " + line)
    if reductions:
        print("  Counts dropped: run `python3 tools/v5/scan_tokens.py --update` to ratchet the allowlist down.")
    for line in failures:
        print("  " + line)
    print(f"  scanned in {time.monotonic() - started:.2f}s")
    if failures:
        print(f"RESULT: FAIL ({len(failures)} violation increase(s))")
        return 1
    print("RESULT: PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
