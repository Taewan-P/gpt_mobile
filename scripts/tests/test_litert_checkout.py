import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import prepare_npu_runtime as runtime


class LiteRTCheckoutTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root = Path(temp.name)
        self.checkout = root / "LiteRT with spaces"
        self.cache = root / "cache"
        self.git = ["git", "-C", str(self.checkout)]
        self.checkout.mkdir()
        subprocess.run(self.git + ["init", "-q"], check=True)
        for name in ("WORKSPACE", ".bazelrc", "LICENSE"):
            (self.checkout / name).write_text("committed")
        subprocess.run(self.git + ["add", "."], check=True)
        self.commit()
        self.ref = subprocess.check_output(self.git + ["rev-parse", "HEAD"], text=True).strip()
        tar = subprocess.check_output(self.git + ["archive", f"--prefix=LiteRT-{self.ref}/", self.ref])
        self.expected = subprocess.check_output(["gzip", "-n"], input=tar)
        self.target = self.cache / f"litert-{self.ref}.tar.gz"
        (root / "source.properties").write_text("Pkg.Revision = 28.2.13676358")
        (root / "scripts").mkdir()
        dispatch = root / "scripts/build_npu_dispatch.sh"
        dispatch.write_text('#!/bin/sh\necho "$2" >> "$NPU_CACHE_DIR/modes"\n')
        dispatch.chmod(0o755)
        self.enterContext(patch.multiple(runtime, ROOT=root, LITERT_REF=self.ref,
                                         LITERT_DIGEST=hashlib.sha256(self.expected).hexdigest()))
        self.enterContext(patch.dict(os.environ, ANDROID_NDK_HOME=str(root),
                                     NPU_CACHE_DIR=str(self.cache), BAZEL="bazel"))
        self.enterContext(patch("urllib.request.urlopen", side_effect=AssertionError("unexpected download")))

    def commit(self):
        subprocess.run(self.git + ["-c", "user.name=Test", "-c", "user.email=test@example.org",
                                   "commit", "-qm", "fixture", "--allow-empty"], check=True)

    def invoke(self, *args):
        with patch.object(sys, "argv", ["prepare", *args]):
            runtime.main()

    def prepare(self):
        self.invoke("--fetch-only", "--litert-checkout", str(self.checkout))

    def test_committed_files_only_then_offline_without_checkout(self):
        (self.checkout / "LICENSE").write_text("dirty")
        (self.checkout / "extra").touch()
        self.prepare()
        self.assertEqual(self.target.read_bytes(), self.expected)
        workspace = self.cache / f"LiteRT-{self.ref}"
        self.assertEqual((workspace / "LICENSE").read_text(), "committed")
        self.assertFalse((workspace / "extra").exists())
        self.checkout.rename(self.checkout.with_suffix(".gone"))
        self.invoke("--offline")
        self.assertEqual((self.cache / "modes").read_text().splitlines(), ["--fetch-only", "--offline"])

    @unittest.skipUnless(shutil.which("git-lfs"), "requires Git LFS")
    def test_archive_keeps_pointers_with_lfs_smudge_enabled(self):
        subprocess.run(self.git + ["lfs", "install", "--local", "--skip-repo"], check=True)
        (self.checkout / ".gitattributes").write_text("vendor.so filter=lfs -text\n")
        (self.checkout / "vendor.so").write_bytes(b"expanded binary")
        subprocess.run(self.git + ["add", ".gitattributes", "vendor.so"], check=True)
        self.commit()
        ref = subprocess.check_output(self.git + ["rev-parse", "HEAD"], text=True).strip()
        pointer = subprocess.check_output(self.git + ["show", "HEAD:vendor.so"])
        self.assertIn(b"oid sha256:", pointer)
        command = self.git + ["archive", f"--prefix=LiteRT-{ref}/", ref]
        with patch.dict(os.environ, GIT_LFS_SKIP_SMUDGE="1"):
            tar = subprocess.check_output(command)
        digest = hashlib.sha256(subprocess.check_output(["gzip", "-n"], input=tar)).hexdigest()
        with patch.dict(os.environ, GIT_LFS_SKIP_SMUDGE="0"), patch.multiple(
            runtime, LITERT_REF=ref, LITERT_DIGEST=digest
        ):
            self.assertNotEqual(subprocess.check_output(command), tar)
            self.prepare()
        self.assertEqual((self.cache / f"LiteRT-{ref}/vendor.so").read_bytes(), pointer)

    def test_missing_checkout_even_with_valid_cache(self):
        self.prepare()
        self.checkout.rename(self.checkout.with_suffix(".gone"))
        with self.assertRaisesRegex(ValueError, "checkout"):
            self.prepare()

    def test_wrong_commit_even_with_valid_cache(self):
        self.prepare()
        self.commit()
        with self.assertRaisesRegex(ValueError, "HEAD"):
            self.prepare()

    def test_corrupt_archive_preserves_valid_cache(self):
        self.prepare()
        # Change committed export semantics without changing HEAD.
        (self.checkout / ".git/info/attributes").write_text("LICENSE export-ignore\n")
        with self.assertRaisesRegex(ValueError, "SHA-256"):
            self.prepare()
        self.assertEqual(self.target.read_bytes(), self.expected)
        self.assertEqual((self.cache / "modes").read_text().splitlines(), ["--fetch-only"])

    def test_failed_staging_preserves_valid_cache(self):
        self.prepare()
        before = set(self.cache.iterdir())
        with patch.object(Path, "replace", side_effect=OSError("staging failed")):
            with self.assertRaisesRegex(OSError, "staging failed"):
                self.prepare()
        self.assertEqual(set(self.cache.iterdir()), before)
        self.assertEqual(self.target.read_bytes(), self.expected)

    def test_offline_cache_miss_never_downloads(self):
        with self.assertRaisesRegex(ValueError, "cached"):
            self.invoke("--offline")
