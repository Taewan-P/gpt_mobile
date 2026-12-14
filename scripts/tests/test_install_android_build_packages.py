import os
from pathlib import Path
import subprocess
import tempfile
import unittest
import zipfile


SCRIPT = Path(__file__).resolve().parents[1] / "ci" / "install-android-build-packages.sh"


class InstallAndroidBuildPackagesTest(unittest.TestCase):
    def test_rejects_wrong_ndk_checksum_before_install(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            sdk = root / "sdk"
            (sdk / "cmdline-tools" / "latest" / "bin").mkdir(parents=True)
            sdkmanager = sdk / "cmdline-tools" / "latest" / "bin" / "sdkmanager"
            sdkmanager.write_text(
                "#!/bin/bash\n"
                'printf "%s\\n" "$@" >> "$CALLS"\n'
                "exit 0\n"
            )
            sdkmanager.chmod(0o755)

            fake_ndk = root / "fake-ndk.zip"
            fake_ndk.write_bytes(b"not-a-real-ndk")
            calls = root / "calls"

            result = subprocess.run(
                ["bash", str(SCRIPT)],
                env={
                    **os.environ,
                    "ANDROID_SDK_ROOT": str(sdk),
                    "ANDROID_HOME": str(sdk),
                    "SDKMANAGER": str(sdkmanager),
                    # GitHub-hosted runners export ANDROID_NDK as a path.
                    "ANDROID_NDK": "/usr/local/lib/android/sdk/ndk/27.3.13750724",
                    "ANDROID_NDK_URL": fake_ndk.as_uri(),
                    "ANDROID_NDK_SHA1": "deadbeef",
                    "ANDROID_NDK_BYTES": str(fake_ndk.stat().st_size),
                    "CALLS": str(calls),
                    "TMPDIR": str(root),
                },
                capture_output=True,
                text=True,
                timeout=10,
            )
            self.assertNotEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertIn("SHA-1 mismatch", result.stderr)
            self.assertFalse((sdk / "ndk").exists())
            self.assertEqual(
                calls.read_text().splitlines(),
                [
                    "platforms;android-35",
                    "platforms;android-37.0",
                    "build-tools;37.0.0",
                ],
            )

    def test_installs_verified_ndk_zip(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            sdk = root / "sdk"
            (sdk / "cmdline-tools" / "latest" / "bin").mkdir(parents=True)
            sdkmanager = sdk / "cmdline-tools" / "latest" / "bin" / "sdkmanager"
            sdkmanager.write_text("#!/bin/bash\nexit 0\n")
            sdkmanager.chmod(0o755)

            payload = root / "android-ndk-r28c"
            payload.mkdir()
            (payload / "source.properties").write_text(
                "Pkg.Desc = Android NDK\nPkg.Revision = 28.2.13676358\n"
            )
            (payload / "ndk-build").write_text("#!/bin/bash\n")
            archive = root / "ndk.zip"
            with zipfile.ZipFile(archive, "w") as zf:
                for path in payload.rglob("*"):
                    zf.write(path, path.relative_to(root).as_posix())

            import hashlib

            digest = hashlib.sha1(archive.read_bytes()).hexdigest()
            result = subprocess.run(
                ["bash", str(SCRIPT)],
                env={
                    **os.environ,
                    "ANDROID_SDK_ROOT": str(sdk),
                    "ANDROID_HOME": str(sdk),
                    "SDKMANAGER": str(sdkmanager),
                    # GitHub-hosted runners export ANDROID_NDK as a path.
                    "ANDROID_NDK": "/usr/local/lib/android/sdk/ndk/27.3.13750724",
                    "ANDROID_NDK_URL": archive.as_uri(),
                    "ANDROID_NDK_SHA1": digest,
                    "ANDROID_NDK_BYTES": str(archive.stat().st_size),
                    "TMPDIR": str(root),
                },
                capture_output=True,
                text=True,
                timeout=10,
            )
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            installed = sdk / "ndk" / "28.2.13676358" / "source.properties"
            self.assertTrue(installed.is_file())
            self.assertIn("28.2.13676358", installed.read_text())


if __name__ == "__main__":
    unittest.main()
