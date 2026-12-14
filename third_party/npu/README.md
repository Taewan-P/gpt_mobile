# Bundled Tensor NPU library

The same APK is used for GitHub releases and F-Droid. It supports CPU and GPU local inference, plus NPU acceleration on supported Tensor devices. Qualcomm and MediaTek NPU support and vendor SDK inputs are not included.

Run `python3 scripts/prepare_npu_runtime.py` with Python 3.12+ and NDK r28c (28.2.13676358) before assembling. The script obtains pinned Bazel and builds the Tensor dispatch from the Litert-LM 0.17.0 LiteRT revision `9fe5be45564c868408e6514c8aabb83e211a0911`. The same NDK revision is used for Gradle packaging. The staged library and its upstream Apache-2.0 notices are included in the APK; the Tensor driver comes from the device. The stage does not download SDKs from Qualcomm or MediaTek.

The Gradle build checks that only the Tensor dispatch is staged and verifies its SHA-256. A successful build does not establish NPU execution on a device; compatible firmware and models are still required.

For local Android Studio debugging without Tensor NPU acceleration, put your installed NDK version in `local-debug-ndk-version.txt` at the project root and sync Gradle. When `third_party/npu/jni/arm64-v8a/libnpu_dispatch_google_tensor.so` is not staged, debug builds can assemble without running the native preparation script, and CPU and GPU inference remain available. If the Tensor dispatch library is already staged on disk, debug builds still verify and package it even when `local-debug-ndk-version.txt` is present. Remove the file to return to the pinned build configuration.

The License screen credits LiteRT, Abseil C++, and FlatBuffers separately.
`notices/npu-licenses/` retains the upstream LICENSE files for the LiteRT
revision above and its Bazel-pinned Abseil C++ `20260526.0` and FlatBuffers
`25.9.23` inputs. When changing the source pins, review these notices and
the corresponding entries in `app/aboutlibraries/libraries/`.
