#!/usr/bin/env bash
# Build dispatch libraries from the exact LiteRT revision used by LiteRT-LM 0.17.0.
set -euo pipefail
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to NDK r28c}"
repo=$(cd "$(dirname "$0")/.." && pwd)
cache="${NPU_CACHE_DIR:?Run scripts/prepare_npu_runtime.py to verify the native build inputs}"
workspace="${1:?Missing verified LiteRT workspace}"
mode="${2:-}"
cd "$workspace"
bazel=("${BAZEL:-bazel}" "--output_user_root=$cache/bazel-root")
# Host tools (flatbuffers) must be compiled with the same SDK the Bazel
# toolchain recorded. Forcing Command Line Tools on a GitHub macOS runner
# selects Xcode headers the toolchain does not treat as builtin includes.
if [[ "$(uname)" == Darwin ]]; then
    if [[ -z "${DEVELOPER_DIR:-}" ]]; then
        export DEVELOPER_DIR="$(xcode-select -p)"
    fi
    unset SDKROOT
    export SDKROOT="$(xcrun --sdk macosx --show-sdk-path)"
    export BAZEL_USE_CPP_ONLY_TOOLCHAIN=1
fi
host_toolchain_args=()
if [[ "$(uname)" == Darwin ]]; then
    "${bazel[@]}" shutdown >/dev/null 2>&1 || true
    host_toolchain_args=(
        --repo_env="DEVELOPER_DIR=${DEVELOPER_DIR}"
        --repo_env="SDKROOT=${SDKROOT}"
        --action_env=DEVELOPER_DIR
        --host_action_env=DEVELOPER_DIR
        --action_env=SDKROOT
        --host_action_env=SDKROOT
    )
fi
target=//litert/vendors/google_tensor/dispatch:dispatch_api_so
mode_args=(--jobs=6)
case "$mode" in
    --fetch-only) mode_args+=(--nobuild) ;;
    --offline) mode_args+=(--nofetch --repository_disable_download) ;;
    "") ;;
    *) echo "Unexpected native build mode: $mode" >&2; exit 2 ;;
esac
"${bazel[@]}" build --config=android_arm64 \
    --repository_cache="$cache/bazel-repository" \
    --repo_env=BAZEL_USE_CPP_ONLY_TOOLCHAIN="${BAZEL_USE_CPP_ONLY_TOOLCHAIN:-0}" \
    "${mode_args[@]}" "${host_toolchain_args[@]}" \
    "$target"
if [[ "$mode" == --fetch-only ]]; then
    exit 0
fi
python3 "$repo/scripts/stage_npu_libraries.py" "$PWD/bazel-bin/litert/vendors"
mkdir -p "$repo/third_party/npu/notices/npu-licenses"
cp LICENSE "$repo/third_party/npu/notices/npu-licenses/LiteRT-LICENSE"
