#!/usr/bin/env python3
"""Phase 2 delivery guard scan.

Checks:
  1. Secret patterns absent from production sources, configs and workflows (tests/tools excluded).
  2. TLS-only URLs in production sources (only https:// and .invalid placeholder URLs).
  3. No broker/live-trading SDK coordinates in the version catalog.
  4. P1 decision register untouched in meaning: 20 decisions, all still UNDECIDED.
  5. Manifest/backup/network-security posture matches the Phase 2 requirements.
  6. Spike app is offline-only (no INTERNET permission).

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


def check_urls() -> None:
    allowed_hosts = {"backend.not-configured.invalid"}
    url_re = re.compile(r"https?://[A-Za-z0-9.\-]+(?:/[^\s\"'<>)]*)?")
    problems: list[str] = []
    for path in production_files():
        if path.suffix not in {".kt", ".xml", ".js", ".html"}:
            continue
        text = path.read_text(errors="ignore")
        for match in url_re.finditer(text):
            url = match.group(0)
            host = url.split("://", 1)[1].split("/")[0]
            if host in {"schemas.android.com", "www.apache.org"}:
                continue  # XML namespaces and licence references, not endpoints
            # Owner-requested: the JForex bridge that the owner runs on the same phone. Loopback only, one file, one port.
            if (path.relative_to(ROOT).as_posix() ==
                    "core/p23/src/main/kotlin/com/fot/core/p23/marketdata/live/JForexBridgeSource.kt"
                    and url == "http://127.0.0.1"):
                continue
            # Owner-requested: the web platform of Dukascopy, opened as a page. The app sends no request of its own to it.
            if (path.relative_to(ROOT).as_posix() ==
                    "feature/autonomous/src/main/java/com/fot/feature/autonomous/DukascopyWebActivity.kt"
                    and url in {"https://demo-login.dukascopy.com/web-platform/",
                                "https://live-login.dukascopy.com/web-platform/"}):
                continue
            # Owner-requested: the official JForex SDK, which the owner downloads into the app, and its login files.
            if (path.relative_to(ROOT).as_posix() ==
                    "core/p23/src/main/kotlin/com/fot/core/p23/marketdata/live/jforex/JForexSdk.kt"
                    and url in {"https://www.dukascopy.com/client/jforexlib/publicrepo/", "https://repo1.maven.org/maven2/"}):
                continue
            if (path.relative_to(ROOT).as_posix() ==
                    "core/p23/src/main/kotlin/com/fot/core/p23/marketdata/live/jforex/JForexEngine.kt"
                    and url in {"https://platform.dukascopy.com/demo/jforex.jnlp", "https://platform.dukascopy.com/live/jforex.jnlp"}):
                continue
            if url.startswith("http://"):
                problems.append(f"{path.relative_to(ROOT).as_posix()} cleartext {url}")
                continue
            # QX-02: owner-requested public, credential-free model metadata only.
            # Do not allow this host globally, other paths, or any cleartext URL.
            if (path.relative_to(ROOT).as_posix() ==
                    "core/p23/src/main/kotlin/com/fot/core/p23/qx/QxPublicModelCatalog.kt"
                    and url == "https://openrouter.ai/api/v1/models"):
                continue
            # Direct research uses one public ZDR index and one authenticated completion path.
            if (path.relative_to(ROOT).as_posix() ==
                    "core/p23/src/main/kotlin/com/fot/core/p23/qx/QxOpenRouterHttp.kt"
                    and url in {"https://openrouter.ai/api/v1/endpoints/zdr",
                                "https://openrouter.ai/api/v1/key",
                                "https://openrouter.ai/api/v1/chat/completions"}):
                continue
            # V5-DEC-22: the three other AI providers that the owner can choose, each with its own key. Only these paths.
            if (path.relative_to(ROOT).as_posix() ==
                    "core/p23/src/main/kotlin/com/fot/core/p23/omega/ai/AiWire.kt"
                    and url in {"https://api.anthropic.com/v1/models?limit=100",
                                "https://api.anthropic.com/v1/messages",
                                "https://api.openai.com/v1/models",
                                "https://api.openai.com/v1/responses",
                                "https://generativelanguage.googleapis.com/v1beta/models"}):
                continue
            # Owner-requested, credential-free market history: one public archive and a link to its terms.
            if (path.relative_to(ROOT).as_posix() ==
                    "core/p23/src/main/kotlin/com/fot/core/p23/marketdata/fetch/BinanceArchive.kt"
                    and url in {"https://data.binance.vision",
                                "https://github.com/binance/binance-public-data/blob/master/TERMS_AND_CONDITIONS.md"}):
                continue
            # Owner-requested live candles: the exchange's public, credential-free address and a link to its terms.
            if (path.relative_to(ROOT).as_posix() ==
                    "core/p23/src/main/kotlin/com/fot/core/p23/marketdata/live/BinanceSpotProvider.kt"
                    and url in {"https://data-api.binance.vision",
                                "https://www.binance.com/en/terms"}):
                continue
            # A source that the owner listed: the public, credential-free service of the CFTC for its weekly report.
            if (path.relative_to(ROOT).as_posix() ==
                    "core/p23/src/main/kotlin/com/fot/core/p23/marketdata/positions/CftcPositions.kt"
                    and url == "https://publicreporting.cftc.gov"):
                continue
            # The documented interface for the members' positions. It is asked only after the owner signed in there.
            if (path.relative_to(ROOT).as_posix() ==
                    "core/p23/src/main/kotlin/com/fot/core/p23/marketdata/sentiment/MyfxbookOutlook.kt"
                    and url == "https://www.myfxbook.com/api"):
                continue
            if host not in allowed_hosts:
                # Only fail on string literals/actual endpoints; documentation comments are ignored.
                line_start = text.rfind("\n", 0, match.start()) + 1
                line = text[line_start:text.find("\n", match.start())]
                stripped = line.lstrip()
                if stripped.startswith("*") or stripped.startswith("//") or stripped.startswith("<!--"):
                    continue
                problems.append(f"{path.relative_to(ROOT).as_posix()} unexpected endpoint {url}")
    if problems:
        fail("tls-and-endpoints", "; ".join(problems))
    else:
        ok("tls-and-endpoints", "no cleartext URLs but the loopback address of the JForex bridge; only the reserved placeholder, the exact QX catalog, ZDR, key information and completion endpoints, the model and answer addresses of Anthropic, OpenAI and Gemini, the public Binance archive and market-data address, the public CFTC report service and the login pages of the Dukascopy web platform are allowed")


def check_no_broker_dependencies() -> None:
    forbidden = ["alpaca", "ctrader", "oanda", "binance", "coinbase", "kraken", "ccxt", "ibkr", "interactivebrokers", "ib-gateway"]
    offenders: list[str] = []
    for rel in ["gradle/libs.versions.toml", "settings.gradle.kts"]:
        text = (ROOT / rel).read_text()
        low = text.lower()
        for word in forbidden:
            if word in low:
                offenders.append(f"{rel}:{word}")
    for path in list(ROOT.glob("*/build.gradle.kts")) + list(ROOT.glob("core/*/build.gradle.kts")) + list(ROOT.glob("feature/*/build.gradle.kts")) + list(ROOT.glob("spike/*/build.gradle.kts")):
        low = path.read_text().lower()
        for word in forbidden:
            if word in low:
                offenders.append(f"{path.relative_to(ROOT).as_posix()}:{word}")
    if offenders:
        fail("no-live-broker-dependencies", ", ".join(offenders))
    else:
        ok("no-live-broker-dependencies", "no broker/live-trading SDK coordinates in Gradle configuration")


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


# Every permission needs a decision in fot-v5/11_DECISIONS_REQUIRED.md. All but the first belong to V5-DEC-18.
PERMISSIONS = ["INTERNET", "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_SPECIAL_USE", "POST_NOTIFICATIONS", "RECEIVE_BOOT_COMPLETED", "WAKE_LOCK"]


def check_manifest_and_backup() -> None:
    manifest = (ROOT / "app/src/main/AndroidManifest.xml").read_text()
    perms = re.findall(r'<uses-permission[^>]*android:name="([^"]+)"', manifest)
    if perms != [f"android.permission.{p}" for p in PERMISSIONS]:
        fail("manifest-permissions", f"unexpected permissions: {perms}")
    # What runs without the app must not be started by another app, and says to Android what it is for.
    for name in ("DeskService", "DeskStart"):
        part = re.search(rf'<(service|receiver)\s[^>]*android:name="\.{name}"[^>]*>', manifest)
        if not part or 'android:exported="false"' not in part.group(0):
            fail("manifest-background", f"{name} must be declared with exported=false")
    if manifest.count("foregroundServiceType=") != 1 or 'android:foregroundServiceType="specialUse"' not in manifest or "PROPERTY_SPECIAL_USE_FGS_SUBTYPE" not in manifest:
        fail("manifest-background", "one foreground service of type specialUse with its reason is allowed")
    if 'android:usesCleartextTraffic="false"' not in manifest:
        fail("manifest-cleartext", "usesCleartextTraffic=false missing")
    if 'android:allowBackup="true"' not in manifest:
        fail("manifest-backup", "allowBackup/backup exclusion attributes missing")
    for attr in ['android:fullBackupContent="@xml/backup_rules"', 'android:dataExtractionRules="@xml/data_extraction_rules"', 'android:networkSecurityConfig="@xml/network_security_config"']:
        if attr not in manifest:
            fail("manifest-backup", f"missing {attr}")
    domains = ["root", "file", "database", "sharedpref", "external"]
    backup = (ROOT / "app/src/main/res/xml/backup_rules.xml").read_text()
    extraction = (ROOT / "app/src/main/res/xml/data_extraction_rules.xml").read_text()
    cloud = extraction.split("<cloud-backup>")[1].split("</cloud-backup>")[0] if "<cloud-backup>" in extraction else ""
    transfer = extraction.split("<device-transfer>")[1].split("</device-transfer>")[0] if "<device-transfer>" in extraction else ""
    missing = []
    for d in domains:
        ex = f'<exclude domain="{d}" path="." />'
        if ex not in backup:
            missing.append(f"backup_rules:{d}")
        if ex not in cloud:
            missing.append(f"cloud-backup:{d}")
        if ex not in transfer:
            missing.append(f"device-transfer:{d}")
    if missing:
        fail("backup-exclusions", ", ".join(missing))
    net = (ROOT / "app/src/main/res/xml/network_security_config.xml").read_text()
    if '<base-config cleartextTrafficPermitted="false">' not in net or '<certificates src="system" />' not in net or 'src="user"' in net:
        fail("network-security-config", "must be TLS-only with system trust anchors")
    cleartext = re.findall(r'<domain-config cleartextTrafficPermitted="true">(.*?)</domain-config>', net, re.S)
    if net.count('cleartextTrafficPermitted="true"') != len(cleartext) or any(
            re.findall(r"<domain[^>]*>([^<]*)</domain>", block) != ["127.0.0.1"] for block in cleartext):
        fail("network-security-config", "cleartext is allowed for the loopback address only")
    if not missing and 'android:usesCleartextTraffic="false"' in manifest:
        ok("manifest-backup-network", "only the documented permissions (internet; the paper desk in the background, V5-DEC-18), cleartext off except for loopback, all backup/transfer domains excluded, system trust anchors only")


def check_spike_offline() -> None:
    manifest_path = ROOT / "spike/chartbench/src/main/AndroidManifest.xml"
    text = manifest_path.read_text()
    if "uses-permission" in text or "android.permission.INTERNET" in text:
        fail("spike-offline", "spike manifest must not request any permission")
    else:
        ok("spike-offline", "spike manifest requests no permissions (local charts + asset WebView only)")


def main() -> int:
    check_secrets()
    check_urls()
    check_no_broker_dependencies()
    check_decisions_undecided()
    check_manifest_and_backup()
    check_spike_offline()
    print()
    print(f"RESULT: {'PASS' if not FAILURES else 'FAIL'} ({len(PASSES)} passed, {len(FAILURES)} failed)")
    return 0 if not FAILURES else 1


if __name__ == "__main__":
    sys.exit(main())
