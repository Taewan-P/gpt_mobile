#!/usr/bin/env python3
"""Fail if the application license catalog contains an empty or missing body."""
import argparse
import json
from pathlib import Path
from zipfile import ZipFile


def read_catalog(path):
    if path.suffix != ".apk":
        return json.loads(path.read_bytes())
    catalogs = []
    with ZipFile(path) as apk:
        for name in apk.namelist():
            if not name.startswith(("res/", "assets/")) or not name.endswith(".json"):
                continue
            try:
                data = json.loads(apk.read(name))
            except (ValueError, UnicodeError):
                continue
            if isinstance(data, dict) and {"libraries", "licenses"} <= data.keys():
                catalogs.append(data)
    if len(catalogs) != 1:
        raise ValueError(f"expected one AboutLibraries catalog, found {len(catalogs)}")
    return catalogs[0]


def verify(catalog):
    licenses = catalog["licenses"]
    if not licenses:
        raise ValueError("AboutLibraries catalog has no license entries")
    expected = {ref for library in catalog["libraries"] for ref in library.get("licenses", [])}
    missing = expected - licenses.keys()
    empty = {key for key, license in licenses.items() if not (license.get("content") or "").strip()}
    if missing or empty:
        raise ValueError(f"missing license texts: {', '.join(sorted(missing | empty))}")
    print(f"Verified nonempty bodies for {len(licenses)} license entries.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("catalog", type=Path, help="generated AboutLibraries JSON or release APK")
    args = parser.parse_args()
    try:
        verify(read_catalog(args.catalog))
    except (KeyError, ValueError) as error:
        parser.exit(1, f"{error}\n")
