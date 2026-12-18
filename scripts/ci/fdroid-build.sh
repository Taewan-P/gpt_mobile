#!/usr/bin/env bash
# Run the local F-Droid build from a fresh, identical copy of the checked-out commit.
set -euo pipefail

output=$(realpath -m "${1:?Provide an output APK path}")
source_dir=$(git rev-parse --show-toplevel)
commit=$(git -C "$source_dir" rev-parse HEAD)
test "$commit" = "${GITHUB_SHA:-$commit}"
app=dev.chungjungsoo.gptmobile
sdk=${ANDROID_HOME:?Set ANDROID_HOME}
# The runner image sets ANDROID_NDK to a preinstalled NDK path. The F-Droid
# workflow overrides it with the pinned revision; a path must not select the NDK.
ndk_revision=28.2.13676358
if [[ "${ANDROID_NDK:-}" =~ ^[0-9]+(\.[0-9]+)+$ ]]; then
    ndk_revision=$ANDROID_NDK
fi
ndk="$sdk/ndk/$ndk_revision"
test -s "$ndk/source.properties"

work=$(mktemp -d)
cleanup() {
    local status=$?
    local native="$work/build/.gptmobile-build-$commit/native"
    local bazel="$native/bazel-7.7.0-linux-x86_64"
    local server workspace
    for server in "$native"/bazel-root/*/server/server.pid.txt; do
        [[ -s "$server" ]] || continue
        # The launcher computes the output base from its workspace directory.
        # Wait for shutdown before deleting either that workspace or its cache.
        local stopped=false
        for workspace in "$native"/LiteRT-*; do
            [[ -d "$workspace" ]] || continue
            if (cd -- "$workspace" &&
                timeout 30s "$bazel" "--output_user_root=$native/bazel-root" shutdown); then
                stopped=true
            fi
            break
        done
        if [[ "$stopped" != true ]]; then
            echo "Could not stop Bazel; preserving its temporary tree: $work" >&2
            exit "$status"
        fi
        break
    done
    rm -rf -- "$work" || echo "Could not remove temporary F-Droid tree: $work" >&2
    exit "$status"
}
trap cleanup EXIT
export GRADLE_USER_HOME="$work/gradle-home"
# F-Droid removes the wrapper before scanning. Install its checksum-pinned
# distribution outside the source directory before letting F-Droid use it.
(cd "$source_dir" && ./gradlew --version)
mapfile -t gradles < <(find "$GRADLE_USER_HOME/wrapper/dists" -path '*/bin/gradle' -type f)
test "${#gradles[@]}" -eq 1
ln -s -- "${gradles[0]}" "$work/gradle"

cd "$work"
mkdir -p metadata srclibs build/srclib
bash "$source_dir/scripts/ci/checkout-litert.sh" build/srclib/LiteRT
litert_repo=$(git -C build/srclib/LiteRT remote get-url origin)
printf 'git %s\n' "$litert_repo" > build/srclib/.fdroidvcs-LiteRT
printf 'RepoType: git\nRepo: %s\n' "$litert_repo" > srclibs/LiteRT.yml
# Seed F-Droid's VCS checkout with the exact merge/ref SHA. Fetching origin
# again could select a newer ref (or not find the synthetic PR merge commit).
git clone --quiet --local --no-hardlinks -- "$source_dir" "build/$app"
git -C "build/$app" checkout --quiet --detach "$commit"
printf 'git %s\n' "$source_dir" > "build/.fdroidvcs-$app"

version_code=$(python3 -B - "$source_dir" "$commit" "$app" "$sdk" "$ndk" <<'PY'
from pathlib import Path
import re
import sys

import yaml

repo, commit, app, sdk, ndk = sys.argv[1:]
sys.path.insert(0, str(Path(repo) / "scripts"))
from prepare_npu_runtime import LITERT_REF

gradle = (Path(repo) / "app/build.gradle.kts").read_text()
codes = re.findall(r"^\s*versionCode\s*=\s*([1-9][0-9]*)\s*$", gradle, re.M)
versions = re.findall(r'^\s*versionName\s*=\s*"([^"\n]+)"\s*$', gradle, re.M)
if len(codes) != 1 or len(versions) != 1:
    raise SystemExit("Expected one literal versionCode and versionName in app/build.gradle.kts")
Path("config.yml").write_text(yaml.safe_dump({
    "sdk_path": sdk,
    "ndk_paths": {"r28c": ndk},
    "gradle": str(Path("gradle").resolve()),
    "cachedir": str(Path("cache").resolve()),
}))
Path(f"metadata/{app}.yml").write_text(yaml.safe_dump({
    "RepoType": "git",
    "Repo": repo,
    "Builds": [{
        "versionName": versions[0],
        "versionCode": int(codes[0]),
        "commit": commit,
        "subdir": "app",
        "gradle": ["yes"],
        "ndk": "r28c",
        "srclibs": [f"LiteRT@{LITERT_REF}"],
        # Exercise the same release hooks and F-Droid scan order as fdroiddata.
        "prebuild": [
            "python3 ../scripts/ci/fdroid-audit.py source ..",
            'bash ../distribution/fdroid/build-steps.sh prebuild "$$SDK$$" "$$NDK$$" "$$COMMIT$$" "$$LiteRT$$"',
        ],
        "build": [
            'bash ../distribution/fdroid/build-steps.sh build "$$SDK$$" "$$NDK$$" "$$COMMIT$$"',
        ],
    }],
}))
print(codes[0])
PY
)

# F-Droid checks out the srclib again before prebuild. Keep LFS pointers intact.
GIT_LFS_SKIP_SMUDGE=1 fdroid build --test --stop --no-tarball --no-refresh --scan-binary --verbose "$app:$version_code"
test "$(git -C "build/$app" rev-parse HEAD)" = "$commit"
apk="tmp/${app}_${version_code}.apk"
test -s "$apk"
cp -- "$apk" "$output"
