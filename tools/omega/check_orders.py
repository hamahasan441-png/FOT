#!/usr/bin/env python3
"""Who may send an order. Reads the production Kotlin and Java files and fails when a rule of docs/OMEGA_ORDERS.md is broken.

1. Only JForexDemoBroker.kt names an order call of a broker, and it is locked.
2. Only the orders page and its controller use the order desk; no AI tool, research or replay reaches it.
3. Nobody but the owner's button calls send, changes the limits or allows orders again.
4. There is no mode for real money.
"""
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ORDERS = "core/p23/src/main/kotlin/com/fot/core/p23/omega/orders/"
ADAPTER = ORDERS + "JForexDemoBroker.kt"
UI = "feature/autonomous/src/main/java/com/fot/feature/autonomous/"
CONTROLLER = UI + "OrdersController.kt"
SECTION = UI + "OrdersSection.kt"
OWNER = {CONTROLLER, SECTION}
BROKER_CALL = re.compile(r"\b(submitOrder(?:Async)?|placeOrder|executeOrder|sendOrder|withdrawFunds)\b|/api/v3/(?:order|account|openOrders)\b|/sapi/|/fapi/v\d/order\b")
DESK_USE = re.compile(r"\bomega\.orders\b|\bOrderDesk\b|\bPaperBroker\b|\bJForexDemoBroker\b|\bOrderBroker\b")
# What only a button may do. The page calls the controller, and nobody else does.
OWNER_ACT = re.compile(r"\borders\s*(?:\.|::)\s*(send|check|change|allowAgain|countFromNow|newAccount|close|cancel)\b")
DESK_ACT = re.compile(r"\b(?:desk|it)\.(send|change|allowAgain|countFromNow)\(")


def code_of(text: str) -> str:
    """Without comments. Strings stay, because reflection names its calls in strings."""
    text = re.sub(r"/\*.*?\*/", lambda m: "\n" * m.group().count("\n"), text, flags=re.S)
    return re.sub(r"(?m)(?<!:)//.*$", "", text)


def problems(files: dict[str, str]) -> list[str]:
    out = []
    code = {p: code_of(t) for p, t in files.items()}
    for path, text in sorted(code.items()):
        def hit(rx, what):
            for m in rx.finditer(text):
                out.append(f"{path}:{text.count(chr(10), 0, m.start()) + 1}: {what}: {m.group().strip()}")
        if path != ADAPTER:
            hit(BROKER_CALL, "names an order call of a broker")
        if not path.startswith(ORDERS) and path not in OWNER:
            hit(DESK_USE, "uses the order desk")
        if path != SECTION:
            hit(OWNER_ACT, "does what only a button of the owner may do")
        if path != CONTROLLER and path.startswith(UI) and "omega.orders" in text:
            hit(DESK_ACT, "calls the order desk past its controller")
    adapter = code.get(ADAPTER, "")
    if not re.search(r"const val LOCKED = true\b", adapter):
        out.append(f"{ADAPTER}: the adapter of demo orders is not locked")
    if "\"DEMO\"" not in adapter:
        out.append(f"{ADAPTER}: the adapter does not ask whether the account is a demo")
    for path, text in sorted(code.items()):
        if path != ADAPTER and re.search(r"\bJForexDemoBroker\s*\(", text):
            out.append(f"{path}: opens the locked adapter")
    modes = re.search(r"enum class TradeMode[^{]*\{(.*?)\n\}", code.get(ORDERS + "OrderModels.kt", ""), re.S)
    names = re.findall(r"\b([A-Z]{3,})\s*\(", modes.group(1)) if modes else []
    if names != ["PAPER", "DEMO"]:
        out.append(f"{ORDERS}OrderModels.kt: the modes are {names}, expected PAPER and DEMO")
    return out


def production() -> dict[str, str]:
    listed = subprocess.run(["git", "ls-files", "-co", "--exclude-standard", "*.kt", "*.java"], cwd=ROOT, capture_output=True, text=True, check=True).stdout
    return {p: (ROOT / p).read_text(encoding="utf-8") for p in listed.splitlines() if ("/src/main/" in p or p.startswith("services/") and "/test" not in p) and (ROOT / p).exists()}


def main() -> int:
    files = production()
    found = problems(files)
    for p in found:
        print("FAIL", p)
    print(f"{'FAIL' if found else 'PASS'} orders: {len(files)} production files, {len(found)} problem(s)")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
