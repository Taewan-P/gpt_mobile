"""Regression checks for static inputs to the Android release package."""
import importlib.util
import json
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[2]
ANDROID_NAME = "{http://schemas.android.com/apk/res/android}name"
checker_spec = importlib.util.spec_from_file_location(
    "check_license_texts", ROOT / "scripts/ci/check-license-texts.py"
)
checker = importlib.util.module_from_spec(checker_spec)
checker_spec.loader.exec_module(checker)
NATIVE_LICENSES = checker.NATIVE_NOTICES


class ReleasePackagingTests(unittest.TestCase):
    def test_manifest_uses_tensor_and_opencl_not_mediatek(self):
        manifest = ET.parse(ROOT / "app/src/main/AndroidManifest.xml")
        names = {element.attrib[ANDROID_NAME] for element in manifest.iter("uses-native-library")}
        self.assertTrue({"libedgetpu_litert.so", "libOpenCL.so"} <= names)
        self.assertFalse({name for name in names if name.startswith("libneuron")})

    def test_bsd_does_not_show_spdx_template_markup(self):
        bsd = ROOT / "app/aboutlibraries/licenses/BSD-3-Clause.json"
        body = json.loads(bsd.read_bytes())["content"]
        self.assertNotIn("<<var;", body)
        self.assertIn("Redistributions in binary form", body)
        self.assertIn('"AS IS"', body)

    def test_native_credits_have_license_references_and_notices(self):
        config = ROOT / "app/aboutlibraries/libraries"
        entries = [json.loads(path.read_bytes()) for path in config.glob("*.json")]
        libraries = {entry["uniqueId"]: entry for entry in entries}
        self.assertTrue(NATIVE_LICENSES.keys() <= libraries.keys())
        for name, filename in NATIVE_LICENSES.items():
            self.assertEqual(libraries[name]["licenses"], ["Apache-2.0"])
            notice = ROOT / "third_party/npu/notices/npu-licenses" / filename
            self.assertIn("Apache License", notice.read_text())

    def test_apk_catalog_guard_rejects_missing_or_unlicensed_native_credits(self):
        license_id = "Apache-2.0"
        catalog = {
            "licenses": {license_id: {"content": "example body"}},
            "libraries": [{"uniqueId": key, "licenses": [license_id]} for key in NATIVE_LICENSES],
        }
        checker.verify(catalog)
        catalog["libraries"][0]["licenses"] = []
        with self.assertRaisesRegex(ValueError, "native:litert"):
            checker.verify(catalog)
        catalog["libraries"].pop(0)
        with self.assertRaisesRegex(ValueError, "native:litert"):
            checker.verify(catalog)

    def test_apk_catalog_guard_rejects_spdx_template_markup(self):
        library = {"uniqueId": "example:bsd", "licenses": ["BSD-3-Clause"]}
        catalog = {
            "libraries": [library] + [
                {"uniqueId": key, "licenses": ["Apache-2.0"]} for key in NATIVE_LICENSES
            ],
            "licenses": {
                "BSD-3-Clause": {"content": "Copyright <<var;name=copyright>>"},
                "Apache-2.0": {"content": "example body"},
            },
        }
        with self.assertRaisesRegex(ValueError, "BSD-3-Clause"):
            checker.verify(catalog)
