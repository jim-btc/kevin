#!/usr/bin/env python3
"""Check STRML/kevin (upstream/main) for new commits and sync cmux_host_loop.py.

Usage:
  python3 android/scripts/sync-upstream.py --check
  python3 android/scripts/sync-upstream.py --extract-cmux
"""
import argparse
import pathlib
import re
import subprocess
import sys

REPO_ROOT = pathlib.Path(__file__).resolve().parents[2]
SWIFT_LOOP = REPO_ROOT / "Sources/Heeler/Transport/Cmux/CmuxHostLoop+Script.swift"
ANDROID_LOOP = REPO_ROOT / "android/app/src/main/assets/cmux_host_loop.py"

WATCH_PATHS = [
    "Sources/Heeler/Transport/Cmux/",
    "plugin/helper/",
    "Sources/Heeler/Chat/",
    "Sources/Heeler/Usage/",
    "Sources/Heeler/Swarm",
]


def extract_cmux_loop() -> int:
    src = SWIFT_LOOP.read_text(encoding="utf-8")
    m = re.search(r'#"""\n(.*?)\n"""#', src, re.S)
    if not m:
        print(f"ERROR: Could not locate #\"\"\"...\"\"\"# in {SWIFT_LOOP}", file=sys.stderr)
        return 1
    body = m.group(1) + "\n"
    old = ANDROID_LOOP.read_text(encoding="utf-8") if ANDROID_LOOP.exists() else ""
    ANDROID_LOOP.write_text(body, encoding="utf-8")
    compile(body, ANDROID_LOOP.name, "exec")
    line_count = body.count("\n")
    status = "unchanged" if old == body else "updated"
    print(f"cmux_host_loop.py {status} ({line_count} lines, syntax verified)")
    return 0


def check_upstream(no_fetch: bool = False) -> int:
    if not no_fetch:
        subprocess.run(
            ["git", "fetch", "upstream", "main", "--quiet"],
            cwd=REPO_ROOT,
            check=False,
        )
    res = subprocess.run(
        ["git", "log", "HEAD..upstream/main", "--oneline"],
        cwd=REPO_ROOT,
        capture_output=True,
        text=True,
        check=False,
    )
    commits = [line for line in res.stdout.splitlines() if line.strip()]
    if not commits:
        print("Up to date with upstream/main.")
        return 0

    print(f"{len(commits)} new commit(s) on upstream/main not yet merged into HEAD:\n")
    for line in commits:
        print(f"  {line}")

    print("\nHigh-priority shared-protocol / Android-relevant path changes:")
    for path in WATCH_PATHS:
        diff = subprocess.run(
            ["git", "log", "HEAD..upstream/main", "--oneline", "--", path],
            cwd=REPO_ROOT,
            capture_output=True,
            text=True,
            check=False,
        )
        hits = [l for l in diff.stdout.splitlines() if l.strip()]
        if hits:
            print(f"\n  [{path}] ({len(hits)} commits)")
            for h in hits[:8]:
                print(f"    {h}")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="List unmerged commits on upstream/main")
    parser.add_argument("--no-fetch", action="store_true", help="Skip git fetch upstream main")
    parser.add_argument("--extract-cmux", action="store_true", help="Re-extract cmux_host_loop.py from Swift source")
    args = parser.parse_args()

    if not args.check and not args.extract_cmux:
        args.check = True

    rc = 0
    if args.extract_cmux:
        rc = extract_cmux_loop() or rc
    if args.check:
        rc = check_upstream(no_fetch=args.no_fetch) or rc
    return rc


if __name__ == "__main__":
    sys.exit(main())
