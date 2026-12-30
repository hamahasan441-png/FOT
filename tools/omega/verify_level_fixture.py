#!/usr/bin/env python3
"""Independent offline check of the LevelFixture ZIP. No extraction or market access."""
import csv
import hashlib
import io
import json
import math
from pathlib import Path
import sys
import zipfile


def require(condition, message):
    if not condition:
        raise ValueError(message)


def same(a, b):
    require(math.isfinite(a) and math.isfinite(b) and math.isclose(a, b, rel_tol=1e-10, abs_tol=1e-8),
            f"Unreconciled values {a} and {b}")


def verify(path):
    with zipfile.ZipFile(path) as archive:
        def rows(name):
            return csv.DictReader(io.StringIO(archive.read(name).decode()))

        names = archive.namelist()
        require(len(names) == len(set(names)) and sum(f.file_size for f in archive.infolist()) < 128 << 20,
                "Invalid archive directory")
        manifest = json.loads(archive.read("manifest.json"))
        hashes = manifest["files"]
        require(set(names) == set(hashes) | {"manifest.json"}, "Manifest and archive disagree")
        for name, digest in hashes.items():
            require(hashlib.sha256(archive.read(name)).hexdigest() == digest, f"Bad checksum for {name}")
        mission = json.loads(archive.read("mission.json"))
        study = mission["levelRun"]
        plan = study["plan"]
        require(plan["synthetic"] and mission["id"] == manifest["missionId"] and mission["state"] == "COMPLETE",
                "Expected completed engineering fixture")
        require(mission["holdout"] is None and study["final"] is None and not mission["aiRequests"],
                "Unexpected final access or provider usage")
        require(mission["report"] == archive.read("report.md").decode(), "Report differs from checkpoint")
        reserve = plan["schedule"]["reserve"]
        require(reserve == {"from": 1764547200000, "until": 1796083200000}, "Wrong UTC reserve")
        require(len(study["receipts"]) == len(study["choices"]) == 8, "Missing a window")
        daily = {}
        last_exit = previous = 0
        seen = set()
        events = count = all_trades = 0
        for i, receipt in enumerate(study["receipts"]):
            prefix = f"levels/window-{i + 1}"
            key = prefix + "/record.json"
            require(hashes[key] == receipt["sha256"], "Stored receipt differs from exported record")
            record = json.loads(archive.read(key))
            choice = record["choice"]
            require(record["mission"] == mission["id"] and record["synthetic"] and choice["seal"] == receipt["choice"]
                    and choice["seal"] == study["choices"][i]["seal"], "Different selection")
            w = choice["window"]
            a, b = w["test"]["from"], w["test"]["until"]
            require(len(w["checks"]) == 4 and w["checks"][-1]["until"] == a and
                    previous <= a < b <= reserve["from"], "Fold overlap")
            previous = b
            for day in record["days"]:
                require(a <= day < b and day not in daily, "Duplicate or out-of-scope day")
                daily[day] = 0.0
            for p in record["predictions"]:
                require(p["formed"] <= p["activated"] <= p["predictedAt"] <= p["outcomeAt"] <= b and
                        a <= p["predictedAt"] < b, "Prediction outside its decision window")
                if p.get("touchClose") is not None:
                    require(p["predictedAt"] < p["touchClose"] <= p["outcomeAt"], "Touch before prediction")
                same(sum(p["probabilities"]), 1.0)
                events += 1
            csv_trades = list(rows(prefix + "/trades.csv"))
            trades = [(rule, t) for rule, ledger in record["ledgers"].items() for t in ledger["trades"]]
            require(len(csv_trades) == len(trades), "Missing trade")
            total = 0.0
            n = 0
            for (name, trade), row in zip(trades, csv_trades):
                require(row["mission"] == mission["id"] and row["synthetic"] == "true" and row["rule"] == name
                        and row["event"] == trade["event"], "Wrong source or event")
                require(a <= trade["decisionMs"] <= trade["orderMs"] <= trade["entryMs"] <= trade["exitMs"] <= b,
                        "Invalid order timeline")
                same(trade["gross"] - trade["spread"] - trade["slippage"] - trade["fees"], trade["net"])
                same(trade["net"], float(row["net"]))
                same(trade["net"] / trade["risk"], float(row["net_r"]))
                all_trades += 1
                require((name == choice["rule"]) == (row["chosen"] == "true"), "Selection changed")
                if name != choice["rule"]:
                    continue
                require(trade["event"] not in seen and trade["entryMs"] >= last_exit, "Duplicate or overlapping entry")
                seen.add(trade["event"])
                last_exit = trade["exitMs"]
                value = trade["net"] / trade["risk"]
                daily[trade["entryMs"] // 86400000 * 86400000] += value
                total += value
                n += 1
            same(total, receipt["netR"])
            require(n == receipt["trades"], "Wrong trade count")
            count += n
        equity = list(rows("levels/equity.csv"))
        require(len(equity) == len(daily) and events and all_trades, "Missing days or empty test")
        running = 0.0
        for row, value in zip(equity, daily.values()):
            running += value
            same(value, float(row["net_r"]))
            same(running, float(row["equity_r"]))
        same(running, study["validation"]["comparisons"][0]["metrics"]["totalR"])
        print(f"PASS synthetic only. {len(hashes)} verified files, {events} forecasts, {all_trades} ledger trades,"
              f" {count} selected across {len(equity)} days. Reserve closed.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]) if len(sys.argv) > 1 else Path("core/p23/build/reports/levelFixture/synthetic-levels.zip"))
