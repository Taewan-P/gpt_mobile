#!/usr/bin/env bash
# Run from F-Droid metadata on a Linux x86_64 builder.
set -euo pipefail
phase=${1:?Expected prebuild or build}
sdk=${2:?Pass the F-Droid SDK path}
ndk=${3:?Pass the F-Droid NDK path}
commit=${4:?Pass the exact release commit}
repo=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd -P)
if [[ ! "$commit" =~ ^[a-f0-9]{40}$ ]] || [[ $(git -C "$repo" rev-parse HEAD) != "$commit" ]]; then
    echo 'The F-Droid recipe must use this exact release commit.' >&2
    exit 1
fi

# Sibling of the app checkout; the F-Droid scanner sees the full app source.
work="$(dirname -- "$repo")/.gptmobile-build-$commit"
export ANDROID_HOME="$sdk" ANDROID_SDK_ROOT="$sdk" ANDROID_NDK_HOME="$ndk"
export NPU_CACHE_DIR="$work/native"
export JAVA_HOME="$work/temurin-17.0.21.1+2"
export PATH="$JAVA_HOME/bin:$PATH"
export JAVA_TOOL_OPTIONS=-XX:-UseContainerSupport
export LD_LIBRARY_PATH=""

check_sdk() {
    test -s "$sdk/platforms/android-35/android.jar" &&
        test -s "$sdk/platforms/android-37.0/android.jar" &&
        test -x "$sdk/build-tools/37.0.0/apksigner"
}

check_tools() {
    test -x "$JAVA_HOME/bin/javac"
    grep -Fqx 'JAVA_RUNTIME_VERSION="17.0.21.1+2"' "$JAVA_HOME/release"
    check_sdk
    grep -Eq '^Pkg\.Revision[[:space:]]*=[[:space:]]*28\.2\.13676358[[:space:]]*$' "$ndk/source.properties"
}

sdk_help() {
    echo 'Install the required Android SDK packages in the specified SDK root.' >&2
    echo 'If the SDK licenses are not accepted, review them interactively with sdkmanager --licenses first.' >&2
}

pin_assembly_jdk() {
    local properties="$repo/gradle.properties"
    local pinned="org.gradle.java.home=$JAVA_HOME"
    local existing status
    if existing=$(grep -E '^[[:space:]]*org\.gradle\.java\.home([[:space:]=:]|$)' "$properties"); then
        if [[ "$existing" != "$pinned" ]]; then
            echo "Conflicting org.gradle.java.home in $properties" >&2
            return 1
        fi
    else
        status=$?
        if (( status != 1 )); then
            return "$status"
        fi
        printf '\n%s\n' "$pinned" >> "$properties"
    fi
}

case "$phase" in
    prebuild)
        checkout=${5:?Pass the LiteRT srclib checkout to prebuild}
        test -d "$checkout"
        [[ "$(uname -s):$(uname -m)" == Linux:x86_64 ]]
        python3 -c 'import sys; assert sys.version_info >= (3, 12), "Python 3.12+ is required"'
        mkdir -p "$work"
        if [[ ! -x "$JAVA_HOME/bin/javac" ]]; then
            temp=$(mktemp -d "$work/jdk-download.XXXXXXXX")
            trap 'rm -rf -- "$temp"' EXIT
            curl --fail --location --retry 3 --proto '=https' --proto-redir '=https' \
                'https://github.com/adoptium/temurin17-binaries/releases/download/jdk-17.0.21.1%2B2/OpenJDK17U-jdk_x64_linux_hotspot_17.0.21.1_2.tar.gz' \
                --output "$temp/jdk.tar.gz"
            (
                cd -- "$temp"
                echo '0b0ac5eab6db6abaec68c9913bcddb31321e5da411c45073d520d9c125e6f7b4  jdk.tar.gz' | sha256sum --check --strict
            )
            mkdir "$temp/jdk"
            tar -xf "$temp/jdk.tar.gz" --strip-components=1 -C "$temp/jdk"
            mv -T -- "$temp/jdk" "$JAVA_HOME"
        fi
        if ! check_sdk; then
            # These three packages use the standard Android SDK license.
            # Some sdkmanager implementations do not check it on install.
            if [[ ! -s "$sdk/licenses/android-sdk-license" ]]; then
                sdk_help
                exit 1
            fi
            if sdkmanager --sdk_root="$sdk" --install \
                "platforms;android-35" "platforms;android-37.0" "build-tools;37.0.0" </dev/null; then
                if ! check_sdk; then
                    sdk_help
                    exit 1
                fi
            else
                status=$?
                sdk_help
                exit "$status"
            fi
        fi
        check_tools
        python3 "$repo/scripts/prepare_npu_runtime.py" --fetch-only --litert-checkout "$checkout"
        ;;
    build)
        check_tools
        # F-Droid has already cleaned and scanned the source. Its later
        # assembly runs in a new process that won't inherit this JAVA_HOME.
        pin_assembly_jdk
        python3 "$repo/scripts/prepare_npu_runtime.py" --offline
        ;;
    *)
        echo "Unrecognized F-Droid build phase: $phase" >&2
        exit 2
        ;;
esac
