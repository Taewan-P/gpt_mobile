"""Fetch pinned native build inputs, then build and stage all supported NPU vendors."""
import argparse
import hashlib
import os
from pathlib import Path
import platform
import shutil
import subprocess
import time
import urllib.error
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
CACHE = ROOT / "third_party/npu/cache"


def download_with_retry(url, destination):
    delays = (0, 10, 20, 40, 60, 90)
    request = urllib.request.Request(url, headers={"User-Agent": "gpt-mobile-npu-build"})
    for attempt, delay in enumerate(delays, start=1):
        if delay:
            time.sleep(delay)
        try:
            with urllib.request.urlopen(request, timeout=120) as response, destination.open("wb") as output:
                shutil.copyfileobj(response, output)
            return
        except urllib.error.HTTPError as error:
            retryable = error.code in {429, 500, 502, 503, 504}
            if not retryable or attempt == len(delays):
                raise
            print(f"Download returned HTTP {error.code}; retry {attempt} of {len(delays) - 1}", flush=True)
        except urllib.error.URLError:
            if attempt == len(delays):
                raise
            print(f"Download failed; retry {attempt} of {len(delays) - 1}", flush=True)


def fetch(name, url, digest):
    CACHE.mkdir(parents=True, exist_ok=True)
    target = CACHE / name
    if not target.exists():
        partial = target.with_suffix(target.suffix + ".part")
        partial.unlink(missing_ok=True)
        download_with_retry(url, partial)
        partial.replace(target)
    with target.open("rb") as source:
        actual = hashlib.file_digest(source, "sha256").hexdigest()
    if actual != digest:
        raise ValueError(f"Checksum mismatch: {name}")
    return target


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.parse_args()
    env = os.environ.copy()
    sdk = env.get("ANDROID_HOME") or env.get("ANDROID_SDK_ROOT")
    ndk = Path(env.get("ANDROID_NDK_HOME", str(Path(sdk or "") / "ndk/28.2.13676358")))
    revision_file = ndk / "source.properties"
    if not revision_file.is_file() or not any(
        line.partition("=")[0].strip() == "Pkg.Revision"
        and line.partition("=")[2].strip() == "28.2.13676358"
        for line in revision_file.read_text().splitlines()
    ):
        raise SystemExit('Install NDK r28c: sdkmanager "ndk;28.2.13676358" (and use it as ANDROID_NDK_HOME)')
    env["ANDROID_NDK_HOME"] = str(ndk.resolve())
    host = (platform.system(), platform.machine())
    bazel_files = {
        ("Darwin", "arm64"): ("darwin-arm64", "2533ddc8628a96d1da3c5e99f45442d30fec93ee724316fd9687c78e56a84049"),
        ("Linux", "x86_64"): ("linux-x86_64", "fe7e799cbc9140f986b063e06800a3d4c790525075c877d00a7112669824acbf"),
    }
    if "BAZEL" not in env:
        if host not in bazel_files:
            raise SystemExit("Set BAZEL to a Bazel 7.7.0 binary for this host")
        suffix, digest = bazel_files[host]
        name = "bazel-7.7.0-" + suffix
        binary = fetch(name, "https://github.com/bazelbuild/bazel/releases/download/7.7.0/" + name, digest)
        binary.chmod(0o755)
        env["BAZEL"] = str(binary)
    env.pop("LITERT_QAIRT_SDK", None)
    env.pop("LITERT_NEURO_PILOT_SDK", None)
    subprocess.run([str(ROOT / "scripts/build_npu_dispatch.sh")], env=env, check=True)


if __name__ == "__main__":
    main()
