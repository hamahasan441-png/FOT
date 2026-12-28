import copy
import json
import subprocess
import sys
import unittest
from pathlib import Path

from vectorbt_worker import worker

WORKER_DIR = Path(__file__).resolve().parents[1]


def base_request(n=40):
    start = 1700000000000
    ts = [start + i * 3_600_000 for i in range(n)]
    op = [100.0 + i * 0.1 for i in range(n)]
    hi = [p + 1.0 for p in op]
    lo = [p - 1.0 for p in op]
    cl = [p + 0.05 for p in op]
    vol = [10.0] * n
    long_e = [False] * n
    long_x = [False] * n
    if n > 5:
        long_e[5] = True
    if n > 12:
        long_x[12] = True
    return {
        "protocolVersion": 1,
        "requestId": "req-1",
        "strategyId": "stg",
        "strategyVersion": "1.0.0",
        "symbol": "EURUSD",
        "timeframeMinutes": 60,
        "timestampsMs": ts,
        "open": op, "high": hi, "low": lo, "close": cl, "volume": vol,
        "longEntrySignals": long_e, "longExitSignals": long_x,
        "shortEntrySignals": [False] * n, "shortExitSignals": [False] * n,
        "initialEquity": 100000.0,
        "riskPerTradePct": 1.0,
        "feesPerTradePct": 0.0,
        "fixedFees": 0.0,
        "slippagePct": 0.0,
        "stopFractionByBar": [0.05 if i == 5 else None for i in range(n)],
        "targetFractionByBar": [0.10 if i == 5 else None for i in range(n)],
        "warmUpBars": 0,
        "startIndex": 0,
        "endIndex": None,
        "costsNote": "test",
        "limitations": [],
    }


class WorkerTest(unittest.TestCase):
    def test_mock_is_deterministic_and_returns_valid_response(self):
        req = base_request()
        code1, resp1, text1 = worker.process(json.dumps(req), "mock")
        code2, resp2, text2 = worker.process(json.dumps(req), "mock")
        self.assertEqual(0, code1)
        self.assertEqual(text1, text2)
        self.assertEqual("OK", resp1["status"])
        self.assertEqual("fot-vectorbt-mock-reference", resp1["engine"])
        self.assertEqual("req-1", resp1["requestId"])
        self.assertGreaterEqual(len(resp1["trades"]), 1)
        for key in ("totalReturnPct", "netReturnPct", "maxDrawdownPct", "tradeCount", "expectancyR", "exposurePct", "feesTotal"):
            self.assertIn(key, resp1["metrics"])
        self.assertTrue(any("VectorBT community" in w for w in resp1["warnings"]))
        self.assertEqual([], resp1["errors"])

    def test_mock_supported_long_target_and_stop_accounting(self):
        req = base_request(n=6)
        # Signal at bar 1 -> entry at bar 2 open 100.0, stop 5% (95), target 10% (110).
        req["open"] = [100.0, 100.0, 100.0, 101.0, 101.0, 101.0]
        req["high"] = [100.2, 100.2, 101.0, 111.0, 101.0, 101.0]
        req["low"] = [99.8, 99.8, 99.0, 99.5, 99.0, 99.0]
        req["close"] = [100.0, 100.0, 100.5, 110.0, 100.0, 100.0]
        req["longEntrySignals"] = [False, True, False, False, False, False]
        req["longExitSignals"] = [False] * 6
        req["stopFractionByBar"] = [None, 0.05, None, None, None, None]
        req["targetFractionByBar"] = [None, 0.10, None, None, None, None]
        _, resp, _ = worker.process(json.dumps(req), "mock")
        self.assertEqual("OK", resp["status"])
        self.assertEqual(1, len(resp["trades"]))
        t = resp["trades"][0]
        self.assertEqual("long", t["direction"])
        self.assertEqual(2, t["entryIndex"])
        self.assertEqual(3, t["exitIndex"])
        self.assertEqual("take_profit", t["exitReason"])
        self.assertAlmostEqual(100.0, t["entryPrice"], places=6)
        self.assertAlmostEqual(110.0, t["exitPrice"], places=6)
        self.assertAlmostEqual(200.0, t["quantity"], places=4)  # 100000 * 1% / 5
        self.assertAlmostEqual(2000.0, t["netPnl"], places=4)
        self.assertAlmostEqual(2.0, t["rMultiple"], places=4)
        self.assertEqual(1, resp["metrics"]["tradeCount"])
        self.assertAlmostEqual(2.0, resp["metrics"]["netReturnPct"], places=6)

    def test_stop_first_conservative_when_both_levels_touched_in_same_bar(self):
        req = base_request(n=6)
        req["open"] = [100.0, 100.0, 100.0, 101.0, 101.0, 101.0]
        req["high"] = [100.2, 100.2, 101.0, 111.0, 101.0, 101.0]
        req["low"] = [99.8, 99.8, 99.0, 90.0, 99.0, 99.0]
        req["close"] = [100.0, 100.0, 100.5, 100.0, 100.0, 100.0]
        req["longEntrySignals"] = [False, True, False, False, False, False]
        req["longExitSignals"] = [False] * 6
        req["stopFractionByBar"] = [None, 0.05, None, None, None, None]
        req["targetFractionByBar"] = [None, 0.10, None, None, None, None]
        _, resp, _ = worker.process(json.dumps(req), "mock")
        t = resp["trades"][0]
        self.assertEqual("stop_loss", t["exitReason"])
        self.assertAlmostEqual(95.0, t["exitPrice"], places=6)
        self.assertAlmostEqual(-1000.0, t["netPnl"], places=4)
        self.assertAlmostEqual(-1.0, t["rMultiple"], places=4)

    def test_slippage_and_fees_are_deducted(self):
        req = base_request(n=6)
        req["open"] = [100.0, 100.0, 100.0, 101.0, 101.0, 101.0]
        req["high"] = [100.2, 100.2, 101.0, 111.0, 101.0, 101.0]
        req["low"] = [99.8, 99.8, 99.0, 99.5, 99.0, 99.0]
        req["close"] = [100.0, 100.0, 100.5, 110.0, 100.0, 100.0]
        req["longEntrySignals"] = [False, True, False, False, False, False]
        req["longExitSignals"] = [False] * 6
        req["stopFractionByBar"] = [None, 0.05, None, None, None, None]
        req["targetFractionByBar"] = [None, 0.10, None, None, None, None]
        req["slippagePct"] = 0.1
        req["feesPerTradePct"] = 0.05
        req["fixedFees"] = 1.0
        _, resp, _ = worker.process(json.dumps(req), "mock")
        t = resp["trades"][0]
        self.assertGreater(t["entryPrice"], 100.0)  # long entry pays slippage
        self.assertLess(t["exitPrice"], 110.0)  # long exit receives less
        self.assertGreater(t["fees"], 0.0)
        self.assertGreater(t["slippageCost"], 0.0)
        self.assertLess(t["netPnl"], 2000.0)
        self.assertEqual("OK", resp["status"])

    def test_each_cost_is_counted_once(self):
        for direction in ("long", "short"):
            with self.subTest(direction=direction):
                n = 6
                req = base_request(n=n)
                entry, exit_ = (100.0, 110.0) if direction == "long" else (110.0, 100.0)
                req["open"] = [entry] * 3 + [exit_] * 3
                req["high"] = [p + 0.5 for p in req["open"]]
                req["low"] = [p - 0.5 for p in req["open"]]
                req["close"] = list(req["open"])
                for side in ("long", "short"):
                    req[f"{side}EntrySignals"] = [side == direction and i == 0 for i in range(n)]
                    req[f"{side}ExitSignals"] = [side == direction and i == 3 for i in range(n)]
                req["stopFractionByBar"] = [0.05] * n
                req["targetFractionByBar"] = [0.5] * n
                req["slippagePct"] = 0.5
                req["halfSpread"] = 0.1
                req["feesPerTradePct"] = 0.05
                req["fixedFees"] = 1.0
                req["commissionPerUnit"] = 0.01
                _, resp, _ = worker.process(json.dumps(req), "mock")
                self.assertEqual(1, len(resp["trades"]))
                t = resp["trades"][0]
                self.assertEqual("exit_signal", t["exitReason"])
                self.assertGreater(t["slippageCost"], 0.0)
                self.assertGreater(t["spreadCost"], 0.0)
                sign = 1 if direction == "long" else -1
                # The money that changes hands: the way between the two fills, less the cash fees.
                self.assertAlmostEqual(sign * (t["exitPrice"] - t["entryPrice"]) * t["quantity"] - t["fees"], t["netPnl"], places=4)
                # The same from the prices of the bars, less every cost once.
                before_costs = sign * (exit_ - entry) * t["quantity"]
                self.assertAlmostEqual(before_costs - t["fees"] - t["slippageCost"] - t["spreadCost"], t["netPnl"], places=4)
                self.assertAlmostEqual(req["initialEquity"] + t["netPnl"], resp["metrics"]["finalEquity"], places=4)

    def test_real_vectorbt_mode_if_installed_runs_or_reports_failure_honestly(self):
        req = base_request()
        code, resp, text = worker.process(json.dumps(req), "real")
        if resp["engine"] == "vectorbt" and resp["status"] == "OK":
            self.assertTrue(any("Parity must be treated as INCONCLUSIVE" in w for w in resp["warnings"]))
            self.assertEqual(0, code)
        else:
            # Environment without vectorbt must report failure explicitly, never fake success.
            self.assertEqual(1, code)
            self.assertEqual("FAILED", resp["status"])
            self.assertTrue(resp["errors"])

    def test_invalid_requests_are_rejected_without_execution(self):
        good = base_request()
        cases = []
        cases.append("{not json")
        bad = copy.deepcopy(good); bad["protocolVersion"] = 99; cases.append(json.dumps(bad))
        bad = copy.deepcopy(good); bad["requestId"] = ""; cases.append(json.dumps(bad))
        bad = copy.deepcopy(good); bad["close"] = bad["close"][:-1]; cases.append(json.dumps(bad))
        bad = copy.deepcopy(good); bad["timestampsMs"] = [0] * len(good["timestampsMs"]); cases.append(json.dumps(bad))
        bad = copy.deepcopy(good); bad["longEntrySignals"] = [1] * len(good["longEntrySignals"]); cases.append(json.dumps(bad))
        bad = copy.deepcopy(good); bad["close"][0] = float("nan"); cases.append(json.dumps(bad))
        bad = copy.deepcopy(good); bad["initialEquity"] = -1; cases.append(json.dumps(bad))
        bad = copy.deepcopy(good); bad["riskPerTradePct"] = 0; cases.append(json.dumps(bad))
        bad = copy.deepcopy(good); bad["slippagePct"] = -1; cases.append(json.dumps(bad))
        bad = copy.deepcopy(good); bad["warmUpBars"] = -1; cases.append(json.dumps(bad))
        bad = copy.deepcopy(good); bad["startIndex"] = len(good["open"]); cases.append(json.dumps(bad))
        bad = copy.deepcopy(good); bad["endIndex"] = 999; cases.append(json.dumps(bad))
        bad = copy.deepcopy(good); bad["stopFractionByBar"][0] = -0.1; cases.append(json.dumps(bad))
        bad = copy.deepcopy(good); bad["timestampsMs"] = [1] * (worker.MAX_BARS + 1); cases.append(json.dumps(bad))
        for text in cases:
            code, resp, _ = worker.process(text, "mock")
            self.assertEqual(2, code, text[:80])
            self.assertEqual("FAILED", resp["status"])
            self.assertTrue(resp["errors"][0].startswith("INVALID_REQUEST"))

    def test_cli_stdin_stdout_and_file_request(self):
        req = base_request(n=8)
        proc = subprocess.run([sys.executable, "-m", "vectorbt_worker.worker", "--mode", "mock"], input=json.dumps(req), text=True, capture_output=True, cwd=str(WORKER_DIR), timeout=30)
        self.assertEqual(0, proc.returncode, proc.stderr)
        payload = json.loads(proc.stdout)
        self.assertEqual("OK", payload["status"])
        self.assertIsInstance(payload["trades"], list)
        proc_bad = subprocess.run([sys.executable, "-m", "vectorbt_worker.worker", "--mode", "mock"], input="nonsense", text=True, capture_output=True, cwd=str(WORKER_DIR), timeout=30)
        self.assertEqual(2, proc_bad.returncode)
        self.assertEqual("FAILED", json.loads(proc_bad.stdout)["status"])


if __name__ == "__main__":
    unittest.main()
