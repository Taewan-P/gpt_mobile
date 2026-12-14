#!/usr/bin/env bash
# Retry Gradle dependency resolution in CI, not the F-Droid scans or build hooks.
set -uo pipefail

gradle=${1:?Pass the pinned Gradle executable}
shift
log=$(mktemp) || exit $?
trap 'rm -f -- "$log"' EXIT

retryable() {
    # Gradle sometimes reports this known Maven Central artifact as missing
    # without printing the underlying HTTP status (including on main at ff2616b).
    grep -Eq "^ *Plugin \\[id: 'com\\.google\\.dagger\\.hilt\\.android'.* was not found in any of the following sources:" "$log" ||
        grep -Eq "Could not (GET|HEAD) 'https://repo\\.maven\\.apache\\.org/maven2/[^']+'.*Received status code (408|429|5[0-9]{2}) from server:" "$log"
}

for delay in 15 30 0; do
    "$gradle" --no-daemon --no-build-cache --console plain "$@" 2>&1 | tee -- "$log"
    result=("${PIPESTATUS[@]}")
    status=${result[0]}
    if (( result[1] != 0 )); then
        (( status != 0 )) || status=${result[1]}
        exit "$status"
    fi
    if (( status == 0 || status >= 128 || delay == 0 )) || ! retryable; then
        exit "$status"
    fi
    printf 'Gradle could not resolve a Maven Central dependency; retrying in %ss.\n' "$delay" >&2
    sleep "$delay" || exit $?
done
