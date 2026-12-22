"""Write golden values for FOT's factor library from the reviewed Vibe-Trading checkout.

Runs only the numerical upstream modules (`factors/base.py` and one module per factor) on a
deterministic panel that `FactorPanels.kt` generates with the same integer arithmetic. Three
operators are wrapped, because upstream orders equal values by rounding noise there: both ranks
count values closer than 2**-36 of the largest one as equal, as FOT does, and the correlation is
computed for each window by itself. It must agree with the upstream running calculation.
Needs numpy and pandas. Usage: python -I tools/qx/factor_golden.py CHECKOUT [--full OUT.npz]
"""

import argparse
import importlib.util
from pathlib import Path
import re
import subprocess
import sys
import types
import warnings

import numpy as np
import pandas as pd

REVISION = "ec6b67afcb0d5fd0f18d05ad55aadd3632888b2c"
ROOT = Path(__file__).resolve().parents[2]
LIBRARY = ROOT / "core/indicators/src/main/kotlin/com/fot/core/indicators/factor/FactorLibrary.kt"
OUTPUT = ROOT / "core/p23/src/test/resources/qx/factor-golden.tsv"
INSTRUMENTS, BARS = 12, 330
# Two instruments at bars before, near and after the usual warm-up lengths.
ROWS, COLUMNS = (0, 7), (25, 90, 180, 260, 300, 329)


def panel():
    state = 20260518
    frames = {name: np.empty((BARS, INSTRUMENTS)) for name in ("open", "high", "low", "close", "volume", "vwap")}

    def draw(n):
        nonlocal state
        state = (state * 1103515245 + 12345) % 2147483648
        return (state >> 16) % n

    for k in range(INSTRUMENTS):
        close = 10000 + 3 * k
        for i in range(BARS):
            open_ = close + draw(11) - 5
            close = open_ + draw(121) - 60
            high = max(open_, close) + draw(40)
            low = min(open_, close) - draw(40)
            # Binary fractions, so that sums and differences of prices are exact.
            values = (open_ / 128.0, high / 128.0, low / 128.0, close / 128.0, float(1000 + draw(9000)),
                      (low * 128 + (high - low) * draw(129)) / 16384.0)
            for name, value in zip(frames, values):
                frames[name][i, k] = value
    index = pd.date_range("2020-01-01", periods=BARS)
    result = {name: pd.DataFrame(value, index=index) for name, value in frames.items()}
    result["amount"] = result["vwap"] * result["volume"]
    return result


def load(path, name):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    sys.modules[name] = module
    spec.loader.exec_module(module)
    return module


def with_ties(base):
    """Give both rank operators FOT's rule for equal values."""
    rank, ts_rank, tie = base.rank, base.ts_rank, 2.0 ** -36

    def keys(values, largest):
        return np.where(largest > 0, np.rint(values / np.where(largest > 0, largest * tie, 1.0)), np.where(np.isnan(values), np.nan, 0.0))

    def rank_with_ties(df):
        values = df.to_numpy(dtype=float)
        return rank(pd.DataFrame(keys(values, np.nanmax(np.abs(values), axis=1, keepdims=True)), index=df.index, columns=df.columns))

    def ts_rank_with_ties(df, n):
        result = pd.DataFrame(np.nan, index=df.index, columns=df.columns)
        values = df.to_numpy(dtype=float)
        for end in range(n, len(values) + 1):
            window = values[end - n:end]
            scaled = pd.DataFrame(keys(window, np.nanmax(np.abs(window), axis=0, keepdims=True)))
            result.iloc[end - 1] = ts_rank(scaled, n).iloc[-1].to_numpy()
        return result

    ts_corr = base.ts_corr

    def exact_corr(x, y, n):
        result = pd.DataFrame(np.nan, index=x.index, columns=x.columns)
        a, b = x.to_numpy(dtype=float), y.to_numpy(dtype=float)
        for end in range(n, len(a) + 1):
            u, v = a[end - n:end], b[end - n:end]
            varies = (u != u[0]).any(axis=0) & (v != v[0]).any(axis=0)
            u, v = u - u.mean(axis=0), v - v.mean(axis=0)
            size = np.sqrt((u * u).sum(axis=0)) * np.sqrt((v * v).sum(axis=0))
            result.iloc[end - 1] = np.where(varies, np.clip((u * v).sum(axis=0) / size, -1.0, 1.0), np.nan)
        running = ts_corr(x, y, n).to_numpy()
        both = np.isfinite(running) & np.isfinite(result.to_numpy())
        if both.any() and np.abs(running - result.to_numpy())[both].max() > 1e-5:
            raise SystemExit("The correlation does not agree with upstream")
        return result

    base.rank, base.ts_rank, base.ts_corr = rank_with_ties, ts_rank_with_ties, exact_corr


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("checkout", type=Path)
    parser.add_argument("--full", type=Path)
    args = parser.parse_args()
    revision = subprocess.check_output(["git", "-C", str(args.checkout), "rev-parse", "HEAD"], text=True).strip()
    if revision != REVISION or subprocess.check_output(["git", "-C", str(args.checkout), "status", "--porcelain"], text=True):
        raise SystemExit(f"Expected a clean checkout of {REVISION}")
    source = args.checkout / "agent/src/factors"
    for name in ("src", "src.factors"):
        sys.modules[name] = types.ModuleType(name)
    # The optional bottleneck back end is left out; the pandas path is the reference.
    backend = types.ModuleType("src.factors._backend")
    backend.HAS_BOTTLENECK, backend.bn = False, None
    backend.sliding_window_view = np.lib.stride_tricks.sliding_window_view
    sys.modules["src.factors._backend"] = backend
    with_ties(load(source / "base.py", "src.factors.base"))

    ids = re.findall(r"^((?:academic|alpha101|gtja191)_\w+): ", LIBRARY.read_text(encoding="utf-8"), re.M)
    files = {}
    for family in ("academic", "alpha101", "gtja191", "qlib158"):
        for path in sorted((source / "zoo" / family).glob("*.py")):
            found = re.search(r"""["']id["']:\s*["'](\w+)["']""", path.read_text(encoding="utf-8"))
            if found:
                files[found.group(1)] = path
    ids += [name for name in files if name.startswith("qlib158_")]
    warnings.simplefilter("ignore")
    data, full, lines = panel(), {}, ["id\t" + "\t".join(f"{r}:{c}" for r in ROWS for c in COLUMNS)]
    for name in sorted(ids):
        with np.errstate(all="ignore"):
            values = load(files[name], "factor_" + name).compute({k: v.copy() for k, v in data.items()})
        full[name] = values.to_numpy(dtype=float)
        lines.append(name + "\t" + "\t".join(
            "undefined" if not np.isfinite(full[name][c, r]) else f"{full[name][c, r]:.12g}" for r in ROWS for c in COLUMNS))
    OUTPUT.write_text("\n".join(lines) + "\n", encoding="utf-8")
    if args.full:
        np.savez_compressed(args.full, **full)
    print(f"{len(ids)} factors")


if __name__ == "__main__":
    main()
