#!/usr/bin/env python3
"""Asks the open vulnerability database (osv.dev) about every library that is inside the app.

Usage:
    ./gradlew :app:dependencies --configuration releaseRuntimeClasspath --console=plain > deps.txt
    python3 tools/omega/check_dependencies.py deps.txt

Exit code 0: every library was looked up and none has a known problem that is not explained in known_vulnerabilities.json.
Exit code 1: a problem without an explanation. Exit code 2: not checked, which is never a pass.
"""
import json
import re
import sys
import time
import urllib.request
from pathlib import Path

URL = "https://api.osv.dev/v1/querybatch"
EXPLAINED = Path(__file__).with_name("known_vulnerabilities.json")
LINE = re.compile(r"[+\\]--- (?P<group>[\w.\-]+):(?P<name>[\w.\-]+)(?::(?P<asked>\{[^}]*\}|[^\s]+))?(?: -> (?P<got>[^\s]+))?(?P<rest>.*)$")
BATCH = 500


def libraries(text):
    """The resolved libraries of a Gradle dependency tree as (group:name, version)."""
    found = set()
    for line in text.splitlines():
        m = LINE.search(line)
        if not m or "(n)" in m["rest"]:
            continue
        name, version = f"{m['group']}:{m['name']}", m["got"] or m["asked"]
        if not version or version.startswith("{"):
            continue
        if version.count(":") == 2:  # another library took its place
            group, artifact, version = version.split(":")
            name = f"{group}:{artifact}"
        found.add((name, version))
    return sorted(found)


def ask(body, tries=3):
    request = urllib.request.Request(URL, json.dumps(body).encode(), {"Content-Type": "application/json", "User-Agent": "dependency-check"})
    for n in range(tries):
        try:
            with urllib.request.urlopen(request, timeout=30) as answer:
                return json.load(answer)
        except OSError:
            if n == tries - 1:
                raise
            time.sleep(2 ** n)


def problems(libs, ask=ask):
    """(library, version, ID) of every known vulnerability. Raises when an answer is not complete."""
    found = []
    for start in range(0, len(libs), BATCH):
        part = libs[start:start + BATCH]
        queries = [{"package": {"ecosystem": "Maven", "name": n}, "version": v} for n, v in part]
        while queries:
            results = ask({"queries": queries}).get("results")
            if not isinstance(results, list) or len(results) != len(queries):
                raise ValueError("the answer does not belong to the question")
            more = []
            for q, r in zip(queries, results):
                r = r or {}
                found += [(q["package"]["name"], q["version"], v["id"]) for v in r.get("vulns", [])]
                if r.get("next_page_token"):
                    more.append({**q, "page_token": r["next_page_token"]})
            queries = more
    return sorted(set(found))


def unexplained(found, explained):
    """An explanation counts for one library, one version and one ID, and it needs a reason."""
    ok = {(e["library"], e["version"], e["id"]) for e in explained if e.get("reason", "").strip()}
    return [f for f in found if f not in ok]


def main(path, ask=ask):
    libs = libraries(Path(path).read_text(encoding="utf-8"))
    if not libs:
        print("NOT CHECKED: the file names no library")
        return 2
    try:
        found = problems(libs, ask)
    except (OSError, ValueError, KeyError, TypeError) as e:
        print(f"NOT CHECKED: {len(libs)} libraries, the database gave no usable answer ({type(e).__name__}: {e})")
        return 2
    explained = json.loads(EXPLAINED.read_text(encoding="utf-8")) if EXPLAINED.exists() else []
    bad = unexplained(found, explained)
    for name, version, vuln in found:
        print(f"{'PROBLEM' if (name, version, vuln) in bad else 'explained'} {name}:{version} {vuln} https://osv.dev/vulnerability/{vuln}")
    print(f"{'FAIL' if bad else 'PASS'} dependencies: {len(libs)} libraries, {len(found)} known problem(s), {len(bad)} without an explanation")
    return 1 if bad else 0


if __name__ == "__main__":
    if len(sys.argv) != 2:
        print(__doc__)
        sys.exit(2)
    sys.exit(main(sys.argv[1]))
