import contextlib
import hashlib
import io
import json
import os
from pathlib import Path
import sys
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
            (notices / "LiteRT-LICENSE").write_text("keep")
            (native / "libnpu_dispatch_mediatek.so").write_bytes(b"stale")
            expected = {}
            for vendor, name in (("google_tensor", "GoogleTensor"),):
                file = vendors / vendor / "dispatch" / f"libLiteRtDispatch_{name}.so"
                file.parent.mkdir(parents=True)
                file.write_bytes(name.encode())
                expected[f"libnpu_dispatch_{vendor}.so"] = hashlib.sha256(name.encode()).hexdigest()

            with (
                patch.object(stage_npu_libraries, "BASE", base),
                patch("urllib.request.urlopen", side_effect=AssertionError("staging must not use the network")),
                contextlib.redirect_stdout(io.StringIO()),
            ):
                stage_npu_libraries.stage(vendors)

            self.assertEqual({p.name for p in native.iterdir()}, set(expected))
            self.assertEqual(json.loads((base / "native-sha256.json").read_text()), expected)
            self.assertEqual({p.name for p in notices.iterdir()}, {"LiteRT-LICENSE"})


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
                patch.object(prepare_npu_runtime, "fetch", side_effect=AssertionError("unexpected fetch")),
                patch.object(prepare_npu_runtime.subprocess, "run") as run,
            ):
                prepare_npu_runtime.main()
            command = run.call_args.args[0]
            passed_env = run.call_args.kwargs["env"]
            self.assertEqual(command[1:], [])
            self.assertNotIn("LITERT_QAIRT_SDK", passed_env)
            self.assertNotIn("LITERT_NEURO_PILOT_SDK", passed_env)


if __name__ == "__main__":
    unittest.main()
