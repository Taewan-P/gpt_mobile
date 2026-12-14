"""Require a Tensor-only native manifest and APK payload."""

import argparse
import json
from pathlib import Path
import re
from zipfile import BadZipFile, ZipFile

ABIS = ("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
ALLOWED_LIBRARIES = {
    f"lib/{abi}/{name}"
    for abi in ABIS
    for name in ("libandroidx.graphics.path.so", "libdatastore_shared_counter.so")
} | {
    "lib/arm64-v8a/liblitertlm_jni.so",
    "lib/x86_64/liblitertlm_jni.so",
    "lib/arm64-v8a/libnpu_dispatch_google_tensor.so",
}
TENSOR_DISPATCH = "lib/arm64-v8a/libnpu_dispatch_google_tensor.so"
LITERT_LICENSE = "assets/npu-licenses/LiteRT-LICENSE"
# Also reject recognizable vendor payloads if placed outside lib/ or npu-licenses/.
FORBIDDEN = re.compile(r"qualcomm|qnn|qairt|mediatek|neuro.?pilot|libneuron", re.I)


def audit_source(repo):
    npu = repo / "third_party/npu"
    manifest = json.loads((npu / "native-sha256.json").read_text())
    expected = {Path(TENSOR_DISPATCH).name}
    if set(manifest) != expected:
        raise ValueError(f"Expected only Tensor in the NPU manifest; found {sorted(manifest)}")
    licenses = {path.name for path in (npu / "notices/npu-licenses").iterdir()}
    if licenses != {Path(LITERT_LICENSE).name}:
        raise ValueError(f"Expected only the LiteRT notice; found {sorted(licenses)}")


def audit_apk(path):
    with ZipFile(path) as apk:
        bad_entry = apk.testzip()
        if bad_entry is not None:
            raise ValueError(f"Corrupt ZIP member: {bad_entry}")
        names = apk.namelist()
        if len(set(names)) != len(names):
            raise ValueError("Duplicate ZIP members")
        files = {entry.filename for entry in apk.infolist() if not entry.is_dir()}
        unexpected = {
            name
            for name in files
            if (
                ((name.startswith("lib/") or name.lower().endswith(".so")) and
                 name not in ALLOWED_LIBRARIES)
                or (name.startswith("assets/npu-licenses/") and name != LITERT_LICENSE)
                or FORBIDDEN.search(name)
            )
        }
        if unexpected:
            raise ValueError(f"Unexpected native libraries or vendor files: {sorted(unexpected)}")
        for name in (TENSOR_DISPATCH, LITERT_LICENSE):
            if name not in files or apk.getinfo(name).file_size == 0:
                raise ValueError(f"Missing or empty required Tensor file: {name}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("kind", choices=("source", "apk"))
    parser.add_argument("path", type=Path)
    args = parser.parse_args()
    try:
        (audit_source if args.kind == "source" else audit_apk)(args.path)
    except (OSError, ValueError, BadZipFile) as error:
        raise SystemExit(f"F-Droid {args.kind} audit failed: {error}") from error
    print(f"F-Droid {args.kind} audit passed: expected Tensor dispatch and LiteRT notice only.")
