import importlib.util
import tempfile
import unittest
from pathlib import Path


SCRIPT = Path(__file__).resolve().parents[1] / "ci" / "patch-fdroid-maven-central-mirrors.py"


def load_patch_module():
    spec = importlib.util.spec_from_file_location("patch_fdroid_mirrors", SCRIPT)
    module = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    spec.loader.exec_module(module)
    return module


class PatchFdroidMavenCentralMirrorsTest(unittest.TestCase):
    def setUp(self):
        self.patch = load_patch_module()

    def test_inserts_google_mirrors_after_maven_central(self):
        source = (
            "    allowed_repos = [\n"
            "        re.compile(r'^https://' + re.escape(repo) + r'/*')\n"
            "        for repo in [\n"
            "            'repo1.maven.org/maven2',\n"
            "            'repo.maven.apache.org/maven2',\n"
            "            'plugins.gradle.org/m2',\n"
            "        ]\n"
            "    ]\n"
        )
        patched = self.patch.patch_text(source)
        for mirror in self.patch.MIRRORS:
            self.assertIn(f"'{mirror}',", patched)
        apache = patched.index("'repo.maven.apache.org/maven2',")
        first_mirror = patched.index(f"'{self.patch.MIRRORS[0]}',")
        self.assertLess(apache, first_mirror)

    def test_idempotent(self):
        source = (
            "            'repo.maven.apache.org/maven2',\n"
            + "".join(f"            '{mirror}',\n" for mirror in self.patch.MIRRORS)
        )
        self.assertEqual(self.patch.patch_text(source), source)

    def test_missing_anchor_fails(self):
        with self.assertRaises(SystemExit):
            self.patch.patch_text("no maven central allowlist here\n")

    def test_writes_scanner_file(self):
        with tempfile.TemporaryDirectory() as temp:
            scanner = Path(temp) / "scanner.py"
            scanner.write_text(
                "            'repo.maven.apache.org/maven2',\n"
                "            'plugins.gradle.org/m2',\n",
                encoding="utf-8",
            )
            scanner.write_text(
                self.patch.patch_text(scanner.read_text(encoding="utf-8")),
                encoding="utf-8",
            )
            text = scanner.read_text(encoding="utf-8")
            for mirror in self.patch.MIRRORS:
                self.assertIn(mirror, text)


if __name__ == "__main__":
    unittest.main()
