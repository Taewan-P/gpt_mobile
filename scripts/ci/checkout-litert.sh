#!/usr/bin/env bash
# Seed a fresh checkout outside the app tree, including for fdroid --no-refresh.
set -euo pipefail
checkout=${1:?Provide a new LiteRT checkout path}
scripts=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
ref=$(cd "$scripts" && python3 -B -c 'from prepare_npu_runtime import LITERT_REF; print(LITERT_REF)')
mkdir -- "$checkout"
git -C "$checkout" init -q
git -C "$checkout" remote add origin https://github.com/google-ai-edge/LiteRT
git -C "$checkout" fetch --no-tags --depth=1 origin "$ref"
GIT_LFS_SKIP_SMUDGE=1 git -C "$checkout" checkout -q --detach "$ref"
