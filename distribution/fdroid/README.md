# F-Droid build

Build and publish **one APK** for both GitHub and F-Droid. It supports CPU, GPU, and Tensor NPU; no Qualcomm or MediaTek NPU files are shipped. Keep the application ID, version, and authorized signing key the same for both channels.

For the next version in fdroiddata, keep the existing `Binaries` pattern pointing to the normal GitHub release APK. Use a full release commit SHA, not a branch or a tag. **Replace** the old
fdroiddata `prebuild: sed ... kotlinOptions.jvmTarget ...` hook with the new
`prebuild` below; do not keep or combine the old command:

```yaml
subdir: app
gradle:
  - yes
ndk: r28c
srclibs:
  - LiteRT@9fe5be45564c868408e6514c8aabb83e211a0911
prebuild: bash ../distribution/fdroid/build-steps.sh prebuild "$$SDK$$" "$$NDK$$" "$$COMMIT$$" "$$LiteRT$$"
build: bash ../distribution/fdroid/build-steps.sh build "$$SDK$$" "$$NDK$$" "$$COMMIT$$"
```

Define `srclibs/LiteRT.yml` in fdroiddata if it does not already exist:

```yaml
RepoType: git
Repo: https://github.com/google-ai-edge/LiteRT
```

Keep the srclib revision in sync with `LITERT_REF` in
`scripts/prepare_npu_runtime.py`. This recipe applies to releases containing
the checkout argument. Leave the v0.10.0 recipe unchanged.

Use a Linux x86_64 builder with Git, GNU gzip, Python 3.12+, `curl`, `sdkmanager` and a
Java 17+ bootstrap JDK for F-Droid's initial Gradle `clean`. That initial
step doesn't compile the app. The prebuild hook provisions Android
platforms 35 (LiteRT) and 37.0 (app), Build Tools 37.0.0, and
checksum-pinned Temurin 17.0.21.1+2. F-Droid's `ndk: r28c` selects NDK
28.2.13676358. The debug and release workflows use the same SDK packages
and JDK/NDK revisions as F-Droid's final assembly. Use the checked-in
Gradle wrapper version.

The SDK operator must review any required SDK license terms. The recipe
does not accept terms or answer prompts: provide a fully provisioned SDK,
or, where necessary, run `sdkmanager --sdk_root=/path/to/sdk --licenses`
interactively before starting the build. Installer failures stop the build.

The prebuild hook requires the F-Droid LiteRT checkout, even with a warm
cache. It verifies HEAD, archives the committed files only, and verifies
the pinned archive SHA-256 before replacing the cached archive. There is
no fallback download of LiteRT. It provisions checksum-pinned Bazel and
analyzes the Tensor target to prefetch its Bazel dependencies without
compiling. The cache is outside the app checkout; don't add source scan
exclusions. The tracked Gradle properties remain unchanged during prebuild
and the scan. After the scan, the build hook pins Temurin for Gradle
assembly and compiles and stages the Tensor library. This hook uses the prefetched cache and
disables new Bazel repository fetches.
This does **not** make the entire F-Droid build offline: tool provisioning,
dependency prefetch and Gradle/Maven resolution can require network
access. Bazel's repository options do not sandbox arbitrary commands.

Before publication, run F-Droid's source and APK scans and verify the
signature copy against the matching, normally signed GitHub release APK
from that same commit and version. A local scan or a test-key signature
comparison does not replace that final check. No alternate flavor, APK
name, or signing key is needed.
