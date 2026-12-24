"""Rebuild FOT's read-only Alpha Zoo metadata from the reviewed Vibe-Trading checkout. The rows of the app's own formulas stay."""

import argparse
import ast
import json
from pathlib import Path
import subprocess

REVISION = "ec6b67afcb0d5fd0f18d05ad55aadd3632888b2c"
FAMILIES = {"academic": 12, "alpha101": 101, "fundamental": 20, "gtja191": 191, "qlib158": 154}
OUTPUT = Path(__file__).resolve().parents[2] / "feature/autonomous/src/main/assets/qx/zoo/factors.json"


def export(checkout):
    revision = subprocess.check_output(["git", "-C", str(checkout), "rev-parse", "HEAD"], text=True).strip()
    if revision != REVISION:
        raise ValueError(f"Expected {REVISION}, found {revision}")
    source = "agent/src/factors/zoo"
    rows = []
    # Read committed source blobs even if the checkout contains local edits.
    paths = subprocess.check_output(["git", "-C", str(checkout), "ls-tree", "-r", "--name-only",
                                     REVISION, source], text=True).splitlines()
    for path in paths:
        file = Path(path)
        if file.suffix != ".py" or file.parent.name not in FAMILIES:
            continue
        blob = subprocess.check_output(["git", "-C", str(checkout), "show", f"{REVISION}:{path}"], text=True)
        for node in ast.parse(blob).body:
            if isinstance(node, ast.Assign) and any(getattr(t, "id", None) == "__alpha_meta__" for t in node.targets):
                meta = ast.literal_eval(node.value)
                rows.append(dict(id=meta["id"], family=file.parent.name, inputs=meta["columns_required"],
                                 extras=meta.get("extras_required", []), sector=meta.get("requires_sector", False),
                                 markets=meta["universe"], frequency=meta["frequency"],
                                 warmup=meta["min_warmup_bars"], themes=meta["theme"]))
    counts = {family: sum(row["family"] == family for row in rows) for family in FAMILIES}
    if counts != FAMILIES or len({row["id"] for row in rows}) != len(rows):
        raise ValueError("Missing or repeated catalog entries")
    rows += [row for row in json.loads(OUTPUT.read_text(encoding="utf-8")) if row["family"] == "futures"]
    lines = [json.dumps(row, separators=(",", ":"), ensure_ascii=False) for row in sorted(rows, key=lambda x: x["id"])]
    OUTPUT.write_text("[\n" + ",\n".join(lines) + "\n]\n", encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("checkout", type=Path)
    export(parser.parse_args().checkout)
