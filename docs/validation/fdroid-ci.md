# F-Droid compatibility check

Use **F-Droid verification gate** as the required status check. The F-Droid
source and APK scans run in one job; the standard unsigned release APK builds
on a separate runner in parallel. Both use the workflow's exact commit (the
test merge commit for pull requests) and the same Android NDK r28c. Neither
build uses an APK or build-output cache.

Gradle checks Google's Maven Central mirror before the Central fallback
to reduce HTTP 429 errors on shared GitHub runners. Hilt resolves directly
to its Gradle plugin module. The Plugin Portal precedes the Central fallback
for portal-only plugins. The app has no JitPack dependencies. CI runs Gradle
without a retry wrapper.

## F-Droid scanner

Both the rebuild and signature verification jobs install the unmodified
[fdroidserver revision used by F-Droid on 2026-12-15](https://gitlab.com/fdroid/fdroidserver/-/tree/e9dcaa11bccec6c0376563055756f7d96eb45ce5).
The full commit URL and SHA-256 of its source archive are pinned in
`scripts/ci/fdroid-requirements.txt`. Both jobs install the hashed build
requirements first and disable build isolation when installing the runtime
lock. The archive identifies the source even when upstream's package version
does not match a release tag.

[Upstream !1878](https://gitlab.com/fdroid/fdroidserver/-/merge_requests/1878)
allows `maven-central.storage-download.googleapis.com/maven2`. PyPI 2.4.6
rejects that host. The rebuild job checks the installed scanner against both
the project's settings and a temporary copy with an unapproved host before
the full source scan. When updating the pin, compare the
[official build revision](https://f-droid.org/repo/status/build.json)
with the new source and verify the archive digest and both dependency locks.

## Build and verification

The CI recipe in `scripts/ci/fdroid-build.sh` follows the proposed
[release recipe](../../distribution/fdroid/README.md). It builds from `app`
and runs the pinned Tensor native build in the `build` hook **after** source
scanning. A Tensor-only manifest and notice check runs before
any native dependencies are downloaded. The F-Droid build has no scan
exclusions, forced builds, or scan skips. Keep it in sync with the production fdroiddata recipe
when changing Android tools or release inputs. The APK audit fails on an
unexpected native library or NPU notice; review explicit allowlist updates
when changing native dependencies.

The final job requires both builds and audits to pass. It signs only the
standard APK using a temporary key, then uses F-Droid's own
`fdroidserver.common.verify_apks` to transplant that signature onto the
rebuilt APK and verify it. The unsigned files must also match byte-for-byte.
No production credentials are used, and no APK is published. This exercises
the release compatibility check, but does not replace F-Droid's official
build, policy review, or signature verification against the published APK.
