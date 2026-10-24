"""Host tests for fail-closed transformations; no APK execution or ADB."""
import importlib.util
from pathlib import Path
import tempfile
import unittest
import warnings
import zipfile
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("legacy", Path(__file__).with_name("build_legacy.py"))
legacy = importlib.util.module_from_spec(spec)
spec.loader.exec_module(legacy)


class LegacyPatchTests(unittest.TestCase):
    def test_replacement_requires_exact_count(self):
        with self.assertRaisesRegex(ValueError, "Unexpected count"):
            legacy.checked_replace(b"old old", "old", "new", 1)

    def test_replacement_rejects_prepatched_input(self):
        with self.assertRaisesRegex(ValueError, "already present"):
            legacy.checked_replace(b"old new", "old", "new", 1)

    def test_replacement_preserves_surroundings(self):
        self.assertEqual(legacy.checked_replace(b"first old last", "old", "new", 1), b"first new last")

    def test_core_rejects_unknown_bytes(self):
        with self.assertRaisesRegex(ValueError, "Unknown core"):
            legacy.patch_core(b"/data/local/tmp/binderbridge.dex")

    def test_core_changes_only_expected_span(self):
        before = b"a" * legacy.CORE_PATH_OFFSET + b"/data/local/tmp/binderbridge.dex" + b"suffix"
        with patch.object(legacy, "CORE_SHA256", legacy.digest(before)):
            after = legacy.patch_core(before)
        self.assertEqual(len(before), len(after))
        self.assertEqual(after, b"a" * legacy.CORE_PATH_OFFSET + b"/data/local/tmp/legacybridge.dex" + b"suffix")

    def test_core_rejects_wrong_offset_even_with_valid_hash(self):
        before = b"/data/local/tmp/binderbridge.dex" + b"suffix"
        with patch.object(legacy, "CORE_SHA256", legacy.digest(before)):
            with self.assertRaisesRegex(ValueError, "offset"):
                legacy.patch_core(before)

    def test_core_rejects_duplicate_path_even_with_valid_hash(self):
        before = b"a" * legacy.CORE_PATH_OFFSET + b"/data/local/tmp/binderbridge.dex" * 2
        with patch.object(legacy, "CORE_SHA256", legacy.digest(before)):
            with self.assertRaisesRegex(ValueError, "exactly once"):
                legacy.patch_core(before)

    def test_patch_tree_rejects_unknown_xml_before_mutation(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            target = root / "AndroidManifest.xml"
            target.write_bytes(b"unexpected")
            before = legacy.file_map(root)
            with self.assertRaisesRegex(ValueError, "Unknown decoded XML"):
                legacy.patch_tree(root)
            self.assertEqual(legacy.file_map(root), before)

    def test_signer_accepts_real_success_format(self):
        legacy.verify_signer_output("- zipalign verified\n- signature verified [v3]\nSuccessfully processed 1 APKs and 0 errors in 0.06 seconds.")

    def test_signer_rejects_partial_success(self):
        with self.assertRaisesRegex(ValueError, "Signer did not confirm"):
            legacy.verify_signer_output("- signature verified [v3]\nSuccessfully processed 1 APKs and 1 errors")

    def test_archive_rejects_duplicate_entries(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "duplicate.apk"
            with warnings.catch_warnings():
                warnings.simplefilter("ignore", UserWarning)
                with zipfile.ZipFile(path, "w") as archive:
                    archive.writestr("assets/wifi1core", b"one")
                    archive.writestr("assets/wifi1core", b"two")
            with self.assertRaisesRegex(ValueError, "Duplicate ZIP"):
                legacy.verify_archive(path)

    def test_archive_rejects_old_asset_name(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "old.apk"
            with zipfile.ZipFile(path, "w") as archive:
                archive.writestr("assets/wifi7core", b"old")
            with self.assertRaisesRegex(ValueError, "inventory"):
                legacy.verify_archive(path)


if __name__ == "__main__":
    unittest.main()
