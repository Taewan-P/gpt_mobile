# F-Droid compatibility check

Use **F-Droid verification gate** as the required status check. The F-Droid
source and APK scans run in one job; the standard unsigned release APK builds
on a separate runner in parallel. Both use the workflow's exact commit (the
test merge commit for pull requests) and the same Android NDK r28c. Neither
build uses an APK or build-output cache.

Gradle dependency and plugin resolution prefers Google's Maven Central mirror
in `settings.gradle.kts`, with `mavenCentral()` last. That keeps builds off
`repo.maven.apache.org` on GitHub-hosted runners that share egress IPs and
receive HTTP 429 from Sonatype. There is no Gradle retry wrapper: resolution
must succeed on the first attempt.

## Scanner allowlist (CI vs production)

`fdroidserver` **2.4.6** (PyPI / latest tagged release, 2026-11-25) does **not**
allow `maven-central.storage-download.googleapis.com`. Upstream **master** does,
via MR `!1880` (merged 2026-12-09). F-Droid's own docs recommend running
`fdroidserver` from a git checkout on the build server.

After installing the hash-pinned 2.4.6 requirements, this CI runs
`scripts/ci/patch-fdroid-maven-central-mirrors.py` so the source scan matches
master's allowlist. That patch is **CI-only**; it is not shipped to F-Droid's
build server.

- Production on **master** (or any revision after `4fec67d28e`): source scan
  accepts the mirror URL in `settings.gradle.kts`.
- Production still on **2.4.6** without that allowlist: source scan fails with
  `unknown maven repo 'https://maven-central.storage-download.googleapis.com/maven2/'`.
- There is **no** alternate Central mirror host already allowlisted in 2.4.6;
  the only Central hosts there are `repo.maven.apache.org` /
  `repo1.maven.org`, which are exactly what GitHub Actions rate-limits.

Drop the CI patch once this repo pins an `fdroidserver` release that includes
`!1880`.

The CI recipe in `scripts/ci/fdroid-build.sh` follows the F-Droid recipe for this
app: Gradle release build from `app`, with the pinned Tensor native build in
the `build` hook **after** source scanning. A Tensor-only manifest and notice check runs before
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
