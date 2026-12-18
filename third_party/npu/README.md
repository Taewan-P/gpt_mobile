# Bundled Tensor NPU library

The same APK is used for GitHub releases and F-Droid. It supports CPU and GPU local inference, plus NPU acceleration on supported Tensor devices. Qualcomm and MediaTek NPU support and vendor SDK inputs are not included.

Run `python3 scripts/prepare_npu_runtime.py` with Python 3.12+ and NDK r28c (28.2.13676358) before assembling. The script obtains pinned Bazel and builds the Tensor dispatch from the Litert-LM 0.17.0 LiteRT revision `9fe5be45564c868408e6514c8aabb83e211a0911`. The same NDK revision is used for Gradle packaging. The staged library and its upstream Apache-2.0 notices are included in the APK; the Tensor driver comes from the device. The stage does not download SDKs from Qualcomm or MediaTek.

CI and F-Droid use `python3 scripts/prepare_npu_runtime.py --fetch-only --litert-checkout /path/to/LiteRT`
with Git and GNU gzip. This validates the exact commit and archive digest.
Run `python3 scripts/prepare_npu_runtime.py --offline` with the same cache
to build without the checkout. Local builds without the checkout option
retain the pinned archive download.

The Gradle build checks that only the Tensor dispatch is staged and verifies its SHA-256. A successful build does not establish NPU execution on a device; compatible firmware and models are still required.

## Android Studio debug builds

Debug and release APKs both require the Tensor dispatch. `local-debug-ndk-version.txt` only selects the installed NDK. A missing or invalid library fails the build. Prefer staging from source on Linux x86_64 with the pinned toolchain above.

For local debugging on macOS, where the native build can produce a different digest, download and unpack the project's [debug APK from GitHub Actions](https://github.com/Taewan-P/gpt_mobile/actions/runs/49310810758/artifacts/16764601419). From the repository root, run the following once, then sync Gradle and run the app normally.

```sh
mkdir -p third_party/npu/cache/debug-jni/arm64-v8a
unzip -p /path/to/app-debug.apk lib/arm64-v8a/libnpu_dispatch_google_tensor.so > third_party/npu/cache/debug-jni/arm64-v8a/libnpu_dispatch_google_tensor.so
```

Gradle verifies the packaged library against `debug-apk-sha256.json` (from PR #378, GitHub Actions artifact 16764601419). It is used only for debug builds when the source-built library is absent. Release builds always require the original `native-sha256.json` check. Review both hashes when updating LiteRT or the build toolchain.

The License screen credits LiteRT, Abseil C++, and FlatBuffers separately.
`notices/npu-licenses/` retains the upstream LICENSE files for the LiteRT
revision above and its Bazel-pinned Abseil C++ `20260526.0` and FlatBuffers
`25.9.23` inputs. When changing the source pins, review these notices and
the corresponding entries in `app/aboutlibraries/libraries/`.
