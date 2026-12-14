"""Stage source-built Tensor LiteRT dispatch libraries for the APK."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil

ROOT = Path(__file__).resolve().parents[1]
BASE = ROOT / "third_party/npu"
PACKAGED_DISPATCH = "libnpu_dispatch_google_tensor.so"


def stage(vendors: Path):
    destination = BASE / "jni/arm64-v8a"
    destination.mkdir(parents=True, exist_ok=True)
    library = destination / PACKAGED_DISPATCH
    shutil.copyfile(vendors / "google_tensor/dispatch/libLiteRtDispatch_GoogleTensor.so", library)
    for old in destination.glob("*.so"):
        if old != library:
            old.unlink()
    notices = BASE / "notices/npu-licenses"
    if notices.is_dir():
        for old in notices.iterdir():
            if old.is_file() and old.name != "LiteRT-LICENSE":
                old.unlink()
    hashes = {library.name: hashlib.sha256(library.read_bytes()).hexdigest()}
    (BASE / "native-sha256.json").write_text(json.dumps(hashes, indent=2) + "\n")
    print(f"Staged {len(hashes)} native libraries")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("vendors", type=Path)
    args = parser.parse_args()
    stage(args.vendors)
