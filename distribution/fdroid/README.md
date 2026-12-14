# F-Droid build

Build and publish **one APK** for both GitHub and F-Droid. It supports CPU, GPU, and Tensor NPU; no Qualcomm or MediaTek NPU files are shipped. Keep the application ID, version, and authorized signing key the same for both channels.

For the next version in fdroiddata, keep the existing `Binaries` pattern pointing to the normal GitHub release APK. Use the exact release commit and put the source build in the `build` hook: the clean checkout must be scanned before the Tensor library is generated.

```yaml
subdir: app
gradle:
  - yes
ndk: r28c
build: ANDROID_NDK_HOME="$$NDK$$" python3 ../scripts/prepare_npu_runtime.py
```

Use NDK r28c (28.2.13676358) for both native compilation and Gradle packaging. The F-Droid builder needs Python 3.12+ and Android platform 35 for the LiteRT native build, in addition to the app's Android SDK. Use the same checked-in Gradle wrapper and SDK versions as the GitHub release build. No alternate flavor, APK name, or signing key is needed.

Before publication, run F-Droid's source and APK scans and verify the signature copy against the matching, normally signed GitHub release APK from that same commit and version. A local scan or a test-key signature comparison does not replace that final check.
