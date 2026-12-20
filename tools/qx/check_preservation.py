#!/usr/bin/env python3
"""Check that the QX planning branch preserves all tracked baseline files.

For later implementation, an explicitly reviewed path may be passed with
--allow-modify; deletion or renaming of a baseline path always fails.
This is a source-integrity check, not a behavioral regression test.
"""
import argparse
import json
import subprocess
import sys


def git(*args):
    return subprocess.check_output(["git", *args])


def tracked(ref):
    records = git("ls-tree", "-r", "-z", ref).split(b"\0")
    result = {}
    for record in records:
        if record:
            metadata, path = record.split(b"\t", 1)
            mode, kind, oid = metadata.decode("ascii").split()
            result[path.decode("utf-8", "surrogateescape")] = (mode, kind, oid)
    return result


def compare(base, head, allow=()):
    allowed = set(allow)
    removed = sorted(base.keys() - head.keys())
    changed = sorted(p for p in base.keys() & head.keys() if base[p] != head[p])
    added = sorted(head.keys() - base.keys())
    unexpected = sorted(set(changed) - allowed)
    unused = sorted(allowed - set(changed))
    return {
        "baseline_files": len(base),
        "head_files": len(head),
        "unchanged": len(base) - len(removed) - len(changed),
        "removed": removed,
        "changed": changed,
        "added": added,
        "unexpected_changes": unexpected,
        "unused_allowlist": unused,
        "pass": not (removed or unexpected or unused),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", required=True, help="Reviewed baseline commit")
    parser.add_argument("--head", default="HEAD")
    parser.add_argument("--allow-modify", action="append", default=[],
                        help="Exact reviewed baseline path; never permits deletion")
    args = parser.parse_args()
    try:
        base_sha = git("rev-parse", "--verify", args.base + "^{commit}").decode().strip()
        head_sha = git("rev-parse", "--verify", args.head + "^{commit}").decode().strip()
        subprocess.check_call(["git", "merge-base", "--is-ancestor", base_sha, head_sha])
        report = compare(tracked(base_sha), tracked(head_sha), args.allow_modify)
        report.update(base=base_sha, head=head_sha)
        print(json.dumps(report, indent=2))
        return 0 if report["pass"] else 1
    except (subprocess.CalledProcessError, ValueError, UnicodeError) as exc:
        print("Preservation check could not establish a valid baseline: " + str(exc), file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
