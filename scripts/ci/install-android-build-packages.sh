#!/usr/bin/env bash
# Install the pinned Android platforms, build-tools, and NDK used by CI.
# Platforms/build-tools still go through sdkmanager. The NDK zip is large and
# sdkmanager has failed mid-download with a corrupt zip
# ("Error reading Zip content from a SeekableByteChannel"); install it from the
# official URL with size + SHA-1 verification instead.
set -euo pipefail

sdk_root=${ANDROID_SDK_ROOT:-${ANDROID_HOME:?Set ANDROID_SDK_ROOT or ANDROID_HOME}}
build_tools=${ANDROID_BUILD_TOOLS:-37.0.0}
# GitHub-hosted runners export ANDROID_NDK as the preinstalled NDK path
# (/usr/local/lib/android/sdk/ndk/27.3.13750724). The revision, URL, size, and
# SHA-1 below are one pinned tuple for NDK r28c.
# Install destination is always $sdk_root/ndk/28.2.13676358.
ndk_revision=28.2.13676358
ndk_url=${ANDROID_NDK_URL:-https://dl.google.com/android/repository/android-ndk-r28c-linux.zip}
# Official values from https://dl.google.com/android/repository/repository2-3.xml
# (remotePackage path="ndk;28.2.13676358", host-os linux) and the NDK wiki.
ndk_sha1=${ANDROID_NDK_SHA1:-a7b54a5de87fecd125a17d54f73c446199e72a64}
ndk_bytes=${ANDROID_NDK_BYTES:-722261334}

sdkmanager=${SDKMANAGER:-}
if [[ -z "$sdkmanager" ]]; then
    if command -v sdkmanager >/dev/null 2>&1; then
        sdkmanager=$(command -v sdkmanager)
    else
        sdkmanager="$sdk_root/cmdline-tools/latest/bin/sdkmanager"
    fi
fi
test -x "$sdkmanager"

"$sdkmanager" "platforms;android-35" "platforms;android-37.0" "build-tools;$build_tools"

ndk_home="$sdk_root/ndk/$ndk_revision"
if [[ -s "$ndk_home/source.properties" ]] &&
    grep -Eq "^Pkg\\.Revision[[:space:]]*=[[:space:]]*${ndk_revision//./\\.}[[:space:]]*$" "$ndk_home/source.properties"; then
    echo "Using existing NDK at $ndk_home"
    exit 0
fi

work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
archive="$work/android-ndk.zip"

curl_args=(--fail --location --output "$archive")
case "$ndk_url" in
    https://*)
        curl_args+=(--proto '=https' --proto-redir '=https')
        ;;
    file://*)
        # Allowed for unit tests with a local fixture zip.
        ;;
    *)
        echo "NDK URL must be https:// (or file:// for tests): $ndk_url" >&2
        exit 1
        ;;
esac
curl "${curl_args[@]}" "$ndk_url"

actual_bytes=$(wc -c < "$archive")
if [[ "$actual_bytes" -ne "$ndk_bytes" ]]; then
    echo "NDK zip size mismatch: expected $ndk_bytes bytes, got $actual_bytes" >&2
    exit 1
fi

actual_sha1=$(sha1sum -- "$archive" | awk '{print $1}')
if [[ "$actual_sha1" != "$ndk_sha1" ]]; then
    echo "NDK zip SHA-1 mismatch: expected $ndk_sha1, got $actual_sha1" >&2
    exit 1
fi

mkdir -p "$work/extract" "$sdk_root/ndk"
unzip -q "$archive" -d "$work/extract"
mapfile -t extracted_dirs < <(find "$work/extract" -mindepth 1 -maxdepth 1 -type d)
if (( ${#extracted_dirs[@]} != 1 )); then
    echo "Expected one top-level directory in the NDK zip, found ${#extracted_dirs[@]}" >&2
    exit 1
fi
extracted=${extracted_dirs[0]}
if [[ ! -s "$extracted/source.properties" ]]; then
    echo "NDK zip is missing source.properties" >&2
    exit 1
fi
if ! grep -Eq "^Pkg\\.Revision[[:space:]]*=[[:space:]]*${ndk_revision//./\\.}[[:space:]]*$" \
    "$extracted/source.properties"; then
    echo "NDK zip revision does not match $ndk_revision" >&2
    exit 1
fi

rm -rf -- "$ndk_home"
mv -T -- "$extracted" "$ndk_home"
echo "Installed NDK $ndk_revision at $ndk_home"
