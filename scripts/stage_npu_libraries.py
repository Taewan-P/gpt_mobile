"""Stage source-built Tensor LiteRT dispatch libraries for the APK."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import tempfile

ROOT = Path(__file__).resolve().parents[1]
BASE = ROOT / "third_party/npu"
PACKAGED_DISPATCH = "libnpu_dispatch_google_tensor.so"
PACKAGED_NOTICES = {"LiteRT-LICENSE", "ABSEIL-LICENSE", "FLATBUFFERS-LICENSE"}


def verify_digest(path: Path, expected: str):
    with path.open("rb") as source:
        actual = hashlib.file_digest(source, "sha256").hexdigest()
    if actual != expected:
        raise ValueError(
            f"{path} failed SHA-256 verification: expected {expected}, got {actual}. "
            "Use the pinned Linux x86_64 build toolchain; do not regenerate the reviewed manifest."
        )


def stage(vendors: Path):
    manifest = json.loads((BASE / "native-sha256.json").read_text())
    if (
        not isinstance(manifest, dict)
        or set(manifest) != {PACKAGED_DISPATCH}
        or not isinstance(manifest[PACKAGED_DISPATCH], str)
        or not re.fullmatch(r"[0-9a-f]{64}", manifest[PACKAGED_DISPATCH])
    ):
        raise ValueError("Invalid native SHA-256 manifest: expected only the approved Tensor dispatch")
    expected = manifest[PACKAGED_DISPATCH]
    source = vendors / "google_tensor/dispatch/libLiteRtDispatch_GoogleTensor.so"
    verify_digest(source, expected)
    jni = BASE / "jni"
    destination = jni / "arm64-v8a"
    destination.mkdir(parents=True, exist_ok=True)
    library = destination / PACKAGED_DISPATCH
    with tempfile.NamedTemporaryFile(dir=destination, suffix=".tmp", delete=False) as output:
        pending = Path(output.name)
    try:
        shutil.copyfile(source, pending)
        verify_digest(pending, expected)
        pending.chmod(0o644)
        pending.replace(library)
    finally:
        pending.unlink(missing_ok=True)
    for old in jni.rglob("*.so"):
        if old != library and (old.is_file() or old.is_symlink()):
            old.unlink()
    notices = BASE / "notices/npu-licenses"
    if notices.is_dir():
        for old in notices.iterdir():
            if old.is_file() and old.name not in PACKAGED_NOTICES:
                old.unlink()
    print(f"Staged verified {library.name}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("vendors", type=Path)
    args = parser.parse_args()
    stage(args.vendors)
