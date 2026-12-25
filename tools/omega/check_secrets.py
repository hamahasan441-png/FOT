#!/usr/bin/env python3
"""Looks for keys and passwords in every file that Git tracks. It prints the place and the kind, never the text it found."""
import re
import subprocess
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
KINDS = {
    "private key": r"-----BEGIN (?:RSA |EC |DSA |OPENSSH |PGP |ENCRYPTED )?PRIVATE KEY",
    "AWS key": r"\b(?:AKIA|ASIA)[0-9A-Z]{16}\b",
    "Google key": r"\bAIza[0-9A-Za-z_\-]{35}\b",
    "GitHub token": r"\b(?:gh[pousr]_[0-9A-Za-z]{36,}|github_pat_[0-9A-Za-z_]{60,})\b",
    "Slack token": r"\bxox[abprs]-[0-9A-Za-z\-]{20,}",
    "AI provider key": r"\bsk-(?:ant-|or-|proj-)?[0-9A-Za-z_\-]{32,}",
    "Hugging Face token": r"\bhf_[0-9A-Za-z]{34,}\b",
    "web token": r"\beyJ[0-9A-Za-z_\-]{15,}\.eyJ[0-9A-Za-z_\-]{15,}\.[0-9A-Za-z_\-]{15,}",
    "signing password": r"(?i)\b(?:storePassword|keyPassword)\b\s*[=:]\s*[\"'][^\"'$\s]{4,}[\"']",
}
PATTERNS = {kind: re.compile(p) for kind, p in KINDS.items()}
# A key store or a settings file of one computer does not belong into the repository, whatever is in it.
FILES = re.compile(r"(?:\.(?:jks|keystore|p12|pfx|pem|key)|(?:^|/)(?:local\.properties|\.env(?:\..+)?|google-services\.json|credentials\.json))$")
ALLOWED_FILES = re.compile(r"\.env\.example$")
MAX_BYTES = 60_000_000
# Made-up samples in the tests of the code that removes secrets from logs and backups: so many lines of this kind in this file.
SAMPLES = {
    ("core/common/src/test/kotlin/com/fot/core/common/LogRedactorTest.kt", "web token"): 1,
    ("core/common/src/test/kotlin/com/fot/core/common/LogRedactorTest.kt", "private key"): 1,
    ("core/common/src/test/kotlin/com/fot/core/common/StructuredLoggerTest.kt", "web token"): 1,
    ("core/database/src/test/java/com/fot/core/database/OutboxRepositoryTest.kt", "private key"): 1,
    ("core/p23/src/test/kotlin/com/fot/core/p23/backup/AppBackupTest.kt", "AI provider key"): 1,
}


def in_text(text):
    """(line, kind) of everything that looks like a secret."""
    return [(n, kind) for n, line in enumerate(text.splitlines(), 1) for kind, p in PATTERNS.items() if p.search(line)]


def unknown(path, places):
    """The findings of one file without its known samples. One line more than known shows all of them."""
    count = Counter(kind for _, kind in places)
    return [(n, kind) for n, kind in places if count[kind] != SAMPLES.get((path, kind), 0)]


def in_name(path):
    return bool(FILES.search(path)) and not ALLOWED_FILES.search(path)


def tracked():
    out = subprocess.run(["git", "ls-files", "-z"], cwd=ROOT, check=True, capture_output=True).stdout
    return [p for p in out.decode().split("\0") if p]


def main():
    found, read = [], 0
    for path in tracked():
        if in_name(path):
            found.append(f"{path}: this file must not be in the repository")
        file = ROOT / path
        if file.is_symlink() or not file.is_file():
            continue
        if file.stat().st_size > MAX_BYTES:
            found.append(f"{path}: too large to be read")
            continue
        read += 1
        # Latin 1 reads every byte, so a key inside a binary file is found as well.
        found += [f"{path}:{n}: {kind}" for n, kind in unknown(path, in_text(file.read_bytes().decode("latin-1")))]
    print("\n".join(found + [f"{'FAIL' if found else 'PASS'} secrets: {read} files read, {len(found)} finding(s)"]))
    return 1 if found or not read else 0


if __name__ == "__main__":
    sys.exit(main())
