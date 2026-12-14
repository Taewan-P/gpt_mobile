#!/usr/bin/env python3
"""Verify that release-license text and native attributions are usable offline."""
import argparse
import json
from pathlib import Path
from zipfile import ZipFile


NATIVE_NOTICES = {
    "native:litert": "LiteRT-LICENSE",
    "native:abseil": "ABSEIL-LICENSE",
    "native:flatbuffers": "FLATBUFFERS-LICENSE",
}


def read_catalog(path):
    if path.suffix != ".apk":
        return json.loads(path.read_bytes())
    catalogs = []
    with ZipFile(path) as apk:
        for notice in NATIVE_NOTICES.values():
            name = f"assets/npu-licenses/{notice}"
            if name not in apk.namelist() or b"Apache License" not in apk.read(name):
                raise ValueError(f"missing native license notice: {notice}")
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
    template = {key for key, license in licenses.items() if "<<var;" in (license.get("content") or "")}
    if template:
        raise ValueError(f"raw SPDX template markers: {', '.join(sorted(template))}")
    by_id = {library["uniqueId"]: library.get("licenses", []) for library in catalog["libraries"]}
    missing_native = {key for key in NATIVE_NOTICES if "Apache-2.0" not in by_id.get(key, [])}
    if missing_native:
        raise ValueError(f"missing native library attributions: {', '.join(sorted(missing_native))}")
    print(f"Verified {len(licenses)} license texts and {len(NATIVE_NOTICES)} native attributions.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("catalog", type=Path, help="generated AboutLibraries JSON or release APK")
    args = parser.parse_args()
    try:
        verify(read_catalog(args.catalog))
    except (KeyError, ValueError) as error:
        parser.exit(1, f"{error}\n")
