#!/usr/bin/env python3
"""Allow Google's Maven Central mirrors in a pinned fdroidserver 2.4.6 install.

fdroidserver 2.4.6 (PyPI) rejects unknown maven { url = ... } hosts during source
scans. Google's Maven Central mirrors were added upstream in fdroidserver !1880
but are not in the 2.4.6 release yet. This project declares that mirror in
settings.gradle.kts so Gradle can resolve deterministically on GitHub-hosted
runners that get HTTP 429 from repo.maven.apache.org.

Patch the installed scanner's allowlist to match upstream master. Idempotent.
"""

from __future__ import annotations

import argparse
import importlib
import pathlib
import sys


MIRRORS = (
    "maven-central.storage-download.googleapis.com/maven2",
    "maven-central-asia.storage-download.googleapis.com/maven2",
    "maven-central-eu.storage-download.googleapis.com/maven2",
)

ANCHOR = "            'repo.maven.apache.org/maven2',\n"


def patch_text(text: str) -> str:
    if all(mirror in text for mirror in MIRRORS):
        return text
    if ANCHOR not in text:
        raise SystemExit(
            "Could not find the Maven Central allowlist anchor in fdroidserver.scanner"
        )
    insertion = ANCHOR + "".join(f"            '{mirror}',\n" for mirror in MIRRORS)
    return text.replace(ANCHOR, insertion, 1)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--scanner",
        type=pathlib.Path,
        help="Optional path to scanner.py (defaults to the importable fdroidserver.scanner)",
    )
    args = parser.parse_args()

    if args.scanner is not None:
        path = args.scanner
    else:
        scanner = importlib.import_module("fdroidserver.scanner")
        path = pathlib.Path(scanner.__file__).resolve()

    original = path.read_text(encoding="utf-8")
    patched = patch_text(original)
    if patched == original:
        print(f"Already allowed Google Maven Central mirrors in {path}")
        return 0

    path.write_text(patched, encoding="utf-8")
    print(f"Allowed Google Maven Central mirrors in {path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
