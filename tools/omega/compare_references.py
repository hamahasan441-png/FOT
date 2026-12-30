#!/usr/bin/env python3
"""Development-only synthetic reference checks. Never used by the app.

The default path uses only the standard library. --trusted-refs runs selected
functions from the reviewed local donor checkouts. See OMEGA_DONOR_COMPARISON.
"""
import argparse
from datetime import date, timedelta
from decimal import Decimal
import json
import lzma
from pathlib import Path
import struct
import subprocess
import sys


PINS = {
    "Alfa": "af0fa8bf6eed46499cc02441965133434dab1068",
    "forge": "733d4fcab442d5dd42910740329a74511859eeee",
    "ThanosAi": "03fedd596fc0045c76b50f9e0f4ce4dff238660e",
    "Foxtrader": "64a81eab74331dbc9be9bb1d7b8c5a7482060651",
    "Ai": "d1ddab523cec77a3c9877b2513b9f184acd3f809",
    "Nds": "0c5df66818e589f560ca594bb0c6da0b413f54ed",
}


def check(case, expected, actual):
    if expected != actual:
        raise AssertionError(f"{case} expected {expected!r}, observed {actual!r}")
    print(f"PASS {case} = {actual}")


def quote_case(sign):
    # Milliseconds and hundredths of one price unit. Same synthetic stream as LevelReplayTest.
    return [(299999, 15000, 15020), (300249, 11000, 11020), (300250, 10000, 10020),
            (300251, 10000 - sign * 120, 10020 - sign * 120)]


def hand_checks():
    for sign in (1, -1):
        executable = [q for q in quote_case(sign) if q[0] >= 300000 + 250]
        t, bid, ask = executable[0]
        _, end_bid, end_ask = executable[1]
        entry, exit_price = (ask, end_bid) if sign > 0 else (bid, end_ask)
        size = 10
        # Side prices already include the spread. Reconcile with the midpoint P&L.
        gross = sign * size * (end_bid + end_ask - bid - ask) // 2
        spread = size * (ask - bid + end_ask - end_bid) // 2
        fees = 2 * size
        net = sign * size * (exit_price - entry) - fees
        check(f"quote {sign:+} reconciliation in cents", gross - spread - fees, net)
        check(f"quote {sign:+} time, cost components, net, R",
              (300250, -1200, 200, 20, -1420, Decimal("-1.42")),
              (t, gross, spread, fees, net, Decimal(net) / 1000))

    start = date(2025, 12, 1)
    first = date(2025, 12, 31) + timedelta(days=1)
    check("exposed days and earliest twelve-month interval from this report alone",
          (31, "2026-01-01", "2027-01-01"),
          ((first - start).days, first.isoformat(), first.replace(year=first.year + 1).isoformat()))


def verify_revisions(root):
    for name, revision in PINS.items():
        git = ["git", "--no-optional-locks", "-c", "core.fsmonitor=false", "-C", str(root / name)]
        head = subprocess.check_output(git + ["rev-parse", "HEAD"], text=True).strip()
        check(name, revision, head)
        if subprocess.check_output(git + ["status", "--porcelain", "--ignored"]):
            raise RuntimeError(f"Use a clean, trusted {name} checkout including untracked and ignored files")


def python_checks(root):
    sys.dont_write_bytecode = True
    sys.path.extend(str(root / repo) for repo in ("ThanosAi", "Nds"))
    import pandas as pd
    from research.market_data.dukascopy import INSTRUMENTS, decode_bi5_ticks
    from research.quant.instruments import provider_symbol
    from research.quant.providers import Chunk, DukascopyTicksProvider, RequestOptions, ticks_to_minutes
    from research.trading.contracts import SymbolSpec
    from research.trading.simulator import ExecutionAssumptions, fill_quote
    from smc_engine import detect_fair_value_gaps

    # Two synthetic records straddle the five-minute boundary within a UTC hour.
    raw = b"".join(struct.pack(">IIIff", at, bid + 200, bid, 1, 1)
                   for at, bid in [(299999, 100123), (300000, 101127)])
    tick = decode_bi5_ticks(raw, 0, INSTRUMENTS["XAUUSD"]["point"])
    m1 = ticks_to_minutes(tick.ms, tick.ask, tick.bid)
    check("Thanos raw ms, M1 seconds and unrounded bid",
          ([299999, 300000], [240, 300], [100.123, 101.127]),
          (tick.ms.tolist(), m1["t"].tolist(), m1["open"].tolist()))
    provider = DukascopyTicksProvider()
    parsed = provider.parse(lzma.compress(raw, format=lzma.FORMAT_ALONE),
                            provider_symbol("XAUUSD", provider.id), "M1",
                            Chunk(0, 0, 3600, "synthetic"), RequestOptions())
    check("Thanos request cap, TF and rounded M1 bid", (31, ("M1",), [100.12, 101.13]),
          (provider.max_days, provider.timeframes, parsed.open))
    spec = SymbolSpec("XAUUSD", "synthetic", 0, digits=2, point=0.01,
                      volume_min=1., volume_max=10., volume_step=1.)
    for sign in (1, -1):
        quotes = [(t, bid / 100, ask / 100) for t, bid, ask in quote_case(sign)]
        fill = fill_quote(sign, 10, quotes, 300000, spec, ExecutionAssumptions("observed", .01, 0, 250))
        check(f"Thanos {sign:+} time, entry and one-side fee",
              (300250, 100.2 if sign > 0 else 100.0, 0.1),
              (fill["time"], fill["price"], fill["commission"]))

    for name, closes in (("bullish", [10, 11, 12]), ("bearish", [21, 20, 19])):
        bars = pd.DataFrame({"high": [x + 0.5 for x in closes], "low": [x - 0.5 for x in closes]})
        check(f"Nds {name} two bars", [], detect_fair_value_gaps(bars.iloc[:2]))
        gap, = detect_fair_value_gaps(bars)
        check(f"Nds {name} detector and source index", (name + "_fvg", 1), (gap["type"], gap["index"]))


def node_checks(root):
    def run(program):
        return json.loads(subprocess.check_output(
            ["node", "--permission", f"--allow-fs-read={root}", "--input-type=module-typescript", "-"],
            cwd=root, input=program, text=True))

    routing = run("""
        import { applyRoutePolicy as newer } from './Alfa/caproute.js'
        import { applyRoutePolicy as older } from './forge/forge/caproute.js'
        import { createGoalContract } from './Alfa/goal-contract.js'
        import { planHorizonRecovery } from './Alfa/horizon-recovery.js'
        const mcpKept = [{name:'mcp__test__write',readOnly:false},{name:'mcp__test__read',readOnly:true}]
        const allowed = route => route({action:'INSPECT',mcpKept}).mcpKept.map(tool => tool.name)
        const g = createGoalContract('study')
        g.revise('study M5')
        const stale = planHorizonRecovery({evidence:[{stale:true}]})
        console.log(JSON.stringify([allowed(newer),allowed(older),g.original().text,g.current().version,stale.action]))
    """)
    check("Alfa and forge INSPECT, Alfa original, revision, stale action",
          [["mcp__test__read"], ["mcp__test__read"], "study", 2, "REPLAN"], routing)

    # The donor package declares CommonJS. Feed this standalone ES module on stdin.
    engine = (root / "Ai/src/chat/StrategyEngine.ts").read_text(encoding="utf-8")
    selection = run(engine + """
        const engine = new StrategyEngine({walkForwardWindows:2, commissionRate:0.0005, slippageBps:5})
        const grid = {lookbackPeriod:{min:6,max:18,step:6}}
        const series = Array.from({length:360}, (_, i) => 100 + i%8 + (i<120 ? 0 : (i%19)/2))
        const run = prices => engine.optimize('breakout', prices, grid)
        const full = run(series)
        const winners = [0,120].map(i => run(series.slice(i,i+120)).bestParameters.lookbackPeriod)
        console.log(JSON.stringify([full.bestParameters.lookbackPeriod, winners,
                                    full.walkForwardResults.map(w => w.outSampleSharpe)]))
    """)
    check("Ai full grid, local grid winners, reported OOS Sharpe",
          [6, [12, 6], [-5.3766, -2.5724]], selection)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--trusted-refs", type=Path, help="execute donor checks from trusted pinned local repos")
    root = parser.parse_args().trusted_refs
    hand_checks()
    if root is None:
        print("SKIP donor checks (no --trusted-refs)")
        return
    root = root.resolve(strict=True)
    verify_revisions(root)
    report = (root / "Foxtrader/SNR_OMEGA_VALIDATION.md").read_text(encoding="utf-8")
    for fact in ("2024-07-01 to 2025-12-31", "70 trades", "−0.039 R", "−0.355 to +0.291 R",
                 "No rolling walk-forward was run"):
        check(f"Foxtrader report contains {fact!r}", True, fact in report)
    python_checks(root)
    node_checks(root)


if __name__ == "__main__":
    main()
