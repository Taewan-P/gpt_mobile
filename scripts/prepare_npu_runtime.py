"""Fetch pinned native build inputs, then build and stage the Tensor dispatch."""
import argparse
import hashlib
import http.client
import os
from pathlib import Path
import platform
import shutil
import subprocess
import tarfile
import tempfile
import time
import urllib.error
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
CACHE = ROOT / "third_party/npu/cache"


LITERT_REF = "9fe5be45564c868408e6514c8aabb83e211a0911"
LITERT_DIGEST = "5dbb113744e103f899c7b1b7c5479126b36a0b7414c3d971185c1f02041bfa39"
RETRY_DELAYS = (0, 10, 20, 40, 60, 90)


def sha256(path):
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def fetch(name, url, digest, *, cache=None, offline=False):
    cache = CACHE if cache is None else cache
    target = cache / name
    if target.is_file() and sha256(target) == digest:
        return target
    if offline:
        raise ValueError(f"Missing or invalid cached {name}; run --fetch-only before --offline")
    if target.exists() or target.is_symlink():
        print(f"Discarding invalid cached {name}", flush=True)
        target.unlink(missing_ok=True)
    cache.mkdir(parents=True, exist_ok=True)
    request = urllib.request.Request(url, headers={"User-Agent": "gpt-mobile-npu-build"})
    for attempt, delay in enumerate(RETRY_DELAYS, start=1):
        if delay:
            time.sleep(delay)
        # Unique temporary paths prevent two downloads sharing a partial file.
        with tempfile.NamedTemporaryFile(dir=cache, prefix=f".{name}.", suffix=".part", delete=False) as output:
            partial = Path(output.name)
        try:
            with urllib.request.urlopen(request, timeout=120) as response, partial.open("wb") as output:
                shutil.copyfileobj(response, output)
            actual = sha256(partial)
            if actual != digest:
                raise ValueError(f"SHA-256 mismatch for {name}: expected {digest}, got {actual}")
            partial.replace(target)
            return target
        except urllib.error.HTTPError as error:
            if error.code not in {429, 500, 502, 503, 504} or attempt == len(RETRY_DELAYS):
                raise
            print(f"Download returned HTTP {error.code} for {name}; retrying", flush=True)
        except (urllib.error.URLError, http.client.HTTPException, TimeoutError, ConnectionError, ValueError) as error:
            if attempt == len(RETRY_DELAYS):
                raise
            print(f"Download failed for {name} ({error}); retrying", flush=True)
        finally:
            partial.unlink(missing_ok=True)


def archive_litert_checkout(checkout, cache):
    """Archive the pinned Git object, ignoring uncommitted worktree changes."""
    if not checkout.is_dir() or not (checkout / ".git").exists():
        raise ValueError(f"Expected a LiteRT Git checkout at {checkout}")
    git = ["git", "--no-replace-objects", "-C", str(checkout)]
    head = subprocess.check_output([*git, "rev-parse", "HEAD"], text=True).strip()
    if head != LITERT_REF:
        raise ValueError(f"LiteRT HEAD mismatch: expected {LITERT_REF}, got {head}")

    cache.mkdir(parents=True, exist_ok=True)
    target = cache / f"litert-{LITERT_REF}.tar.gz"
    # GitHub's tarball uses GNU gzip -n. Check both commands before publishing.
    with tempfile.TemporaryDirectory(dir=cache) as scratch:
        partial = Path(scratch) / target.name
        command = [*git, "archive", "--format=tar", f"--prefix=LiteRT-{LITERT_REF}/", LITERT_REF]
        # GitHub's pinned source archive contains LFS pointers. git archive
        # can otherwise smudge them into prebuilt binaries on LFS-enabled hosts.
        env = {**os.environ, "GIT_LFS_SKIP_SMUDGE": "1"}
        with partial.open("wb") as output, subprocess.Popen(command, stdout=subprocess.PIPE, env=env) as archive:
            subprocess.run(["gzip", "-n", "-6"], stdin=archive.stdout, stdout=output, check=True)
        if archive.returncode:
            raise subprocess.CalledProcessError(archive.returncode, command)
        actual = sha256(partial)
        if actual != LITERT_DIGEST:
            raise ValueError(f"LiteRT SHA-256 mismatch: expected {LITERT_DIGEST}, got {actual}")
        partial.replace(target)
    return target


def prepare_litert_source(archive, cache, digest, *, offline=False):
    """Preserve repository inputs and filesystem identity across the two phases."""
    workspace = cache / f"LiteRT-{LITERT_REF}"
    marker_name = ".gptmobile-verified-archive"
    marker = workspace / marker_name

    def valid_workspace(path):
        return path.is_dir() and not path.is_symlink() and all(
            (path / name).is_file() and not (path / name).is_symlink()
            for name in ("WORKSPACE", ".bazelrc", "LICENSE")
        )

    if (
        valid_workspace(workspace)
        and marker.is_file()
        and not marker.is_symlink()
        and marker.read_text(encoding="ascii", errors="replace").strip() == digest
    ):
        return workspace
    if offline:
        raise ValueError("Missing or invalid extracted LiteRT workspace; run --fetch-only before --offline")

    # The caller has already validated the archive against the pinned SHA-256.
    # Extract in a sibling temporary directory and write the marker only once
    # extraction succeeds. Never replace a usable source tree between phases.
    with tempfile.TemporaryDirectory(dir=cache) as scratch:
        with tarfile.open(archive) as tar:
            tar.extractall(scratch, filter="data")
        pending = Path(scratch) / workspace.name
        if not valid_workspace(pending):
            raise ValueError("Verified LiteRT archive lacks the expected workspace files")
        (pending / marker_name).write_text(digest + "\n", encoding="ascii")
        if workspace.is_symlink() or (workspace.exists() and not workspace.is_dir()):
            workspace.unlink()
        elif workspace.is_dir():
            shutil.rmtree(workspace)
        pending.replace(workspace)
    return workspace


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--fetch-only", action="store_true", help="Cache build inputs and Bazel repositories; do not compile")
    modes.add_argument("--offline", action="store_true", help="Build using verified cached inputs; disable Bazel downloads")
    parser.add_argument("--litert-checkout", help="Use this pinned Git checkout with --fetch-only")
    args = parser.parse_args()
    if args.litert_checkout is not None and (not args.fetch_only or not args.litert_checkout):
        parser.error("--litert-checkout requires a nonempty path and --fetch-only")
    env = os.environ.copy()
    cache = Path(env.get("NPU_CACHE_DIR", CACHE)).resolve()
    env["NPU_CACHE_DIR"] = str(cache)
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
        binary = fetch(
            name, "https://github.com/bazelbuild/bazel/releases/download/7.7.0/" + name,
            digest, cache=cache, offline=args.offline,
        )
        binary.chmod(0o755)
        env["BAZEL"] = str(binary)
    env.pop("LITERT_QAIRT_SDK", None)
    env.pop("LITERT_NEURO_PILOT_SDK", None)
    if args.litert_checkout is not None:
        archive = archive_litert_checkout(Path(args.litert_checkout), cache)
    else:
        archive = fetch(
            f"litert-{LITERT_REF}.tar.gz", f"https://github.com/google-ai-edge/LiteRT/archive/{LITERT_REF}.tar.gz",
            LITERT_DIGEST, cache=cache, offline=args.offline,
        )
    workspace = prepare_litert_source(archive, cache, LITERT_DIGEST, offline=args.offline)
    command = [str(ROOT / "scripts/build_npu_dispatch.sh"), str(workspace)]
    if args.fetch_only:
        command.append("--fetch-only")
    if args.offline:
        command.append("--offline")
    subprocess.run(command, env=env, check=True)


if __name__ == "__main__":
    main()
