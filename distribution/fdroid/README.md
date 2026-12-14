# F-Droid build

Build and publish **one APK** for both GitHub and F-Droid. It supports CPU, GPU, and Tensor NPU; no Qualcomm or MediaTek NPU files are shipped. Keep the application ID, version, and authorized signing key the same for both channels.

For the next version in fdroiddata, keep the existing `Binaries` pattern pointing to the normal GitHub release APK. Use a full release commit SHA, not a branch or a tag:

```yaml
subdir: app
gradle:
  - yes
ndk: r28c
prebuild: bash ../distribution/fdroid/build-steps.sh prebuild "$$SDK$$" "$$NDK$$" "$$COMMIT$$"
build: bash ../distribution/fdroid/build-steps.sh build "$$SDK$$" "$$NDK$$" "$$COMMIT$$"
```

Use a Linux x86_64 builder with Python 3.12+, `curl`, `sdkmanager` and a
Java 17+ bootstrap JDK for Gradle. The prebuild hook provisions Android
platforms 35 (LiteRT) and 37.0 (app), Build Tools 37.0.0, and
checksum-pinned Temurin 17.0.21.1+2. F-Droid's `ndk: r28c` selects NDK
28.2.13676358. The debug and release workflows use the same SDK packages and JDK and NDK
revisions as the F-Droid recipe. Use the checked-in Gradle wrapper version.

The prebuild hook fetches the checksum-pinned LiteRT sources and Bazel
and analyzes the Tensor target to prefetch its Bazel dependencies without
compiling. The cache is outside the app checkout; don't add source scan
exclusions. F-Droid scans the app sources before the build hook compiles
and stages the Tensor library. This hook uses the prefetched cache and
disables new Bazel repository fetches.
This does **not** make the entire F-Droid build offline: tool provisioning,
dependency prefetch and Gradle/Maven resolution can require network
access. Bazel's repository options do not sandbox arbitrary commands.

Before publication, run F-Droid's source and APK scans and verify the
signature copy against the matching, normally signed GitHub release APK
from that same commit and version. A local scan or a test-key signature
comparison does not replace that final check. No alternate flavor, APK
name, or signing key is needed.
