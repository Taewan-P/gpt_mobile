import contextlib
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import tarfile
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import prepare_npu_runtime
import stage_npu_libraries


class StageNpuLibrariesTest(unittest.TestCase):
    def test_default_stages_only_tensor_and_removes_stale_vendor_artifacts(self):
        with tempfile.TemporaryDirectory() as root:
            root = Path(root)
            base, vendors = root / "npu", root / "vendors"
            native = base / "jni/arm64-v8a"
            native.mkdir(parents=True)
            (native / "libQnnHtp.so").write_bytes(b"stale")
            (native / "libnpu_dispatch_qualcomm.so").write_bytes(b"stale")
            notices = base / "notices/npu-licenses"
            notices.mkdir(parents=True)
            (notices / "qualcomm-NOTICE.txt").write_text("stale")
            (notices / "MediaTek-LICENSE.pdf").write_bytes(b"stale")
            retained_notices = {"LiteRT-LICENSE", "ABSEIL-LICENSE", "FLATBUFFERS-LICENSE"}
            for name in retained_notices:
                (notices / name).write_text(f"keep {name}")
            (native / "libnpu_dispatch_mediatek.so").write_bytes(b"stale")
            expected = {}
            for vendor, name in (("google_tensor", "GoogleTensor"),):
                file = vendors / vendor / "dispatch" / f"libLiteRtDispatch_{name}.so"
                file.parent.mkdir(parents=True)
                file.write_bytes(name.encode())
                expected[f"libnpu_dispatch_{vendor}.so"] = hashlib.sha256(name.encode()).hexdigest()

            manifest = base / "native-sha256.json"
            manifest_contents = json.dumps(expected) + "\n"
            manifest.write_text(manifest_contents)
            foreign_abi = base / "jni/x86_64"
            foreign_abi.mkdir()
            (foreign_abi / "libunexpected.so").write_bytes(b"stale")

            with (
                patch.object(stage_npu_libraries, "BASE", base),
                patch("urllib.request.urlopen", side_effect=AssertionError("staging must not use the network")),
                contextlib.redirect_stdout(io.StringIO()),
            ):
                stage_npu_libraries.stage(vendors)

            self.assertEqual({p.name for p in native.iterdir()}, set(expected))
            self.assertEqual(manifest.read_text(), manifest_contents)
            self.assertFalse((foreign_abi / "libunexpected.so").exists())
            self.assertEqual({p.name for p in notices.iterdir()}, retained_notices)
            for name in retained_notices:
                self.assertEqual((notices / name).read_text(), f"keep {name}")


    def test_invalid_source_is_not_staged_or_blessed(self):
        self._assert_invalid_input_does_not_replace_existing(corrupt_copy=False)

    def test_invalid_staged_copy_is_not_published_or_blessed(self):
        self._assert_invalid_input_does_not_replace_existing(corrupt_copy=True)

    def _assert_invalid_input_does_not_replace_existing(self, corrupt_copy):
        with tempfile.TemporaryDirectory() as root:
            root = Path(root)
            base, vendors = root / "npu", root / "vendors"
            name = stage_npu_libraries.PACKAGED_DISPATCH
            native = base / "jni/arm64-v8a" / name
            native.parent.mkdir(parents=True)
            native.write_bytes(b"previous")
            good = b"approved build"
            manifest = base / "native-sha256.json"
            manifest_contents = json.dumps({name: hashlib.sha256(good).hexdigest()})
            manifest.write_text(manifest_contents)
            source = vendors / "google_tensor/dispatch/libLiteRtDispatch_GoogleTensor.so"
            source.parent.mkdir(parents=True)
            source.write_bytes(good if corrupt_copy else b"different")
            with patch.object(stage_npu_libraries, "BASE", base), contextlib.ExitStack() as stack:
                if corrupt_copy:
                    stack.enter_context(patch.object(stage_npu_libraries.shutil, "copyfile",
                        side_effect=lambda src, dst: Path(dst).write_bytes(b"corrupted copy")))
                with self.assertRaisesRegex(ValueError, "SHA-256"):
                    stage_npu_libraries.stage(vendors)
            self.assertEqual(manifest.read_text(), manifest_contents)
            self.assertEqual(native.read_bytes(), b"previous")
            self.assertEqual(list(native.parent.iterdir()), [native])


class PrepareNpuRuntimeTest(unittest.TestCase):
    def test_bad_existing_cache_is_replaced_only_after_valid_download(self):
        with tempfile.TemporaryDirectory() as root:
            root = Path(root)
            digest = hashlib.sha256(b"approved").hexdigest()
            target = root / "input"
            target.write_bytes(b"poisoned")

            def response(_request, **_kwargs):
                self.assertFalse(target.exists(), "Do not expose a bad cache entry")
                return io.BytesIO(b"approved")

            with (
                patch.object(prepare_npu_runtime, "CACHE", root),
                patch("urllib.request.urlopen", side_effect=response) as open_url,
            ):
                self.assertEqual(prepare_npu_runtime.fetch("input", "https://example.test/input", digest), target)
                self.assertEqual(prepare_npu_runtime.fetch("input", "https://example.test/input", digest), target)
            self.assertEqual(open_url.call_count, 1)
            self.assertEqual(target.read_bytes(), b"approved")
            self.assertEqual(list(root.iterdir()), [target])

    def test_digest_mismatch_retries_without_publishing(self):
        with tempfile.TemporaryDirectory() as root:
            root = Path(root)
            digest = hashlib.sha256(b"approved").hexdigest()
            target = root / "input"
            downloads = iter([b"truncated", b"approved"])

            def response(_request, **_kwargs):
                self.assertFalse(target.exists(), "Do not expose a partial download")
                return io.BytesIO(next(downloads))

            with (
                patch.object(prepare_npu_runtime, "CACHE", root),
                patch.object(prepare_npu_runtime.time, "sleep"),
                patch("urllib.request.urlopen", side_effect=response) as open_url,
            ):
                prepare_npu_runtime.fetch("input", "https://example.test/input", digest)
            self.assertEqual(open_url.call_count, 2)
            self.assertEqual(target.read_bytes(), b"approved")
            self.assertEqual(list(root.iterdir()), [target])

    def test_offline_cache_miss_never_uses_network(self):
        with tempfile.TemporaryDirectory() as root:
            root = Path(root)
            digest = hashlib.sha256(b"approved").hexdigest()
            with (
                patch.object(prepare_npu_runtime, "CACHE", root),
                patch("urllib.request.urlopen", side_effect=AssertionError("no offline network")),
                self.assertRaisesRegex(ValueError, "--fetch-only"),
            ):
                prepare_npu_runtime.fetch("input", "https://example.test/input", digest, offline=True)
            self.assertEqual(list(root.iterdir()), [])

    def test_exhausted_bad_download_does_not_leave_cache_entry(self):
        with tempfile.TemporaryDirectory() as root:
            root = Path(root)
            digest = hashlib.sha256(b"approved").hexdigest()
            with (
                patch.object(prepare_npu_runtime, "CACHE", root),
                patch.object(prepare_npu_runtime, "RETRY_DELAYS", (0, 0)),
                patch("urllib.request.urlopen", side_effect=lambda *args, **kwargs: io.BytesIO(b"truncated")),
                self.assertRaisesRegex(ValueError, "SHA-256"),
            ):
                prepare_npu_runtime.fetch("input", "https://example.test/input", digest)
            self.assertEqual(list(root.iterdir()), [])

    def _new_litert_archive(self, cache):
        ref = prepare_npu_runtime.LITERT_REF
        archive = cache / f"litert-{ref}.tar.gz"
        with tarfile.open(archive, "w:gz") as tar:
            for filename in ("WORKSPACE", ".bazelrc", "LICENSE"):
                name = tarfile.TarInfo(f"LiteRT-{ref}/{filename}")
                name.size = len(b"test")
                tar.addfile(name, io.BytesIO(b"test"))
        return archive

    def test_offline_reuses_extracted_litert_without_replacing_files(self):
        with tempfile.TemporaryDirectory() as root:
            cache = Path(root)
            archive = self._new_litert_archive(cache)
            digest = prepare_npu_runtime.sha256(archive)
            workspace = prepare_npu_runtime.prepare_litert_source(archive, cache, digest)
            source = workspace / "WORKSPACE"
            initial_stat = source.stat()
            with patch.object(tarfile, "open", side_effect=AssertionError("offline must not re-extract")):
                self.assertEqual(prepare_npu_runtime.prepare_litert_source(
                    archive, cache, digest, offline=True
                ), workspace)
            self.assertEqual(source.stat(), initial_stat)

    def test_offline_requires_matching_extraction_marker_and_workspace(self):
        with tempfile.TemporaryDirectory() as root:
            cache = Path(root)
            archive = self._new_litert_archive(cache)
            digest = prepare_npu_runtime.sha256(archive)
            with self.assertRaisesRegex(ValueError, "--fetch-only"):
                prepare_npu_runtime.prepare_litert_source(archive, cache, digest, offline=True)
            workspace = prepare_npu_runtime.prepare_litert_source(archive, cache, digest)
            with self.assertRaisesRegex(ValueError, "--fetch-only"):
                prepare_npu_runtime.prepare_litert_source(archive, cache, "wrong marker", offline=True)
            (workspace / ".bazelrc").unlink()
            with self.assertRaisesRegex(ValueError, "--fetch-only"):
                prepare_npu_runtime.prepare_litert_source(archive, cache, digest, offline=True)
            prepare_npu_runtime.prepare_litert_source(archive, cache, digest)
            self.assertTrue((workspace / ".bazelrc").is_file())

    @unittest.skipUnless(sys.platform.startswith("linux"), "Linux release build contract")
    def test_prefetch_analyzes_same_target_and_offline_disables_fetch(self):
        with tempfile.TemporaryDirectory() as root:
            root = Path(root)
            cache = root / "external cache"
            cache.mkdir()
            archive = self._new_litert_archive(cache)
            digest = prepare_npu_runtime.sha256(archive)
            workspace = prepare_npu_runtime.prepare_litert_source(archive, cache, digest)
            fake_bazel = root / "fake-bazel"
            log = root / "bazel-arguments"
            fake_bazel.write_text('#!/usr/bin/env bash\nprintf "%s\\n" "$@" > "$BAZEL_ARGUMENT_LOG"\n')
            fake_bazel.chmod(0o755)
            env = {
                **os.environ,
                "ANDROID_NDK_HOME": str(root),
                "BAZEL": str(fake_bazel),
                "BAZEL_ARGUMENT_LOG": str(log),
                "NPU_CACHE_DIR": str(cache),
            }
            script = prepare_npu_runtime.ROOT / "scripts/build_npu_dispatch.sh"
            command = [str(script), str(workspace)]
            subprocess.run([*command, "--fetch-only"], env=env, check=True)
            arguments = log.read_text().splitlines()
            self.assertIn("build", arguments)
            self.assertIn("--nobuild", arguments)
            self.assertIn("--config=android_arm64", arguments)
            self.assertIn(f"--output_user_root={cache / 'bazel-root'}", arguments)
            self.assertIn(f"--repository_cache={cache / 'bazel-repository'}", arguments)
            self.assertIn("//litert/vendors/google_tensor/dispatch:dispatch_api_so", arguments)

            # Terminate at fake Bazel after recording flags; this test has no .so to stage.
            with fake_bazel.open("a") as script_file:
                script_file.write("exit 42\n")
            result = subprocess.run([*command, "--offline"], env=env, check=False)
            self.assertEqual(result.returncode, 42)
            offline = log.read_text().splitlines()
            self.assertNotIn("--nobuild", offline)
            self.assertIn("--repository_disable_download", offline)
            self.assertIn("--nofetch", offline)
            self.assertEqual(
                [arg for arg in offline if arg not in {"--repository_disable_download", "--nofetch"}],
                [arg for arg in arguments if arg != "--nobuild"],
            )

    def test_tensor_preparation_does_not_fetch_or_pass_vendor_sdks(self):
        with tempfile.TemporaryDirectory() as root:
            ndk = Path(root)
            (ndk / "source.properties").write_text("Pkg.Revision = 28.2.13676358")
            env = {
                "ANDROID_NDK_HOME": str(ndk),
                "BAZEL": "/pinned/bazel",
                "LITERT_QAIRT_SDK": "/unused/qairt",
                "LITERT_NEURO_PILOT_SDK": "/unused/neuro-pilot",
            }
            with (
                patch.dict(os.environ, env, clear=True),
                patch.object(sys, "argv", ["prepare_npu_runtime.py"]),
                patch.object(prepare_npu_runtime, "fetch", return_value=ndk / "pinned-litert") as fetch,
                patch.object(prepare_npu_runtime, "prepare_litert_source", return_value=ndk / "source"),
                patch.object(prepare_npu_runtime.subprocess, "run") as run,
            ):
                prepare_npu_runtime.main()
            command = run.call_args.args[0]
            passed_env = run.call_args.kwargs["env"]
            self.assertEqual(command[1:], [str(ndk / "source")])
            self.assertEqual(fetch.call_count, 1)
            self.assertTrue(fetch.call_args.args[0].startswith("litert-"))
            self.assertNotIn("LITERT_QAIRT_SDK", passed_env)
            self.assertNotIn("LITERT_NEURO_PILOT_SDK", passed_env)


if __name__ == "__main__":
    unittest.main()
